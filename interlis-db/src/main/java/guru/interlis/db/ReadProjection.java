package guru.interlis.db;

import guru.interlis.db.DbMapping.Column;
import guru.interlis.db.DbMapping.DirectCollection;
import guru.interlis.db.DbMapping.Table;
import guru.interlis.execution.CancellationToken;
import guru.interlis.model.SymbolRef;
import guru.interlis.transfer.TopicDescriptor;
import guru.interlis.transfer.TransferIdentity.IdOrigin;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;

import static guru.interlis.db.Database.quote;
import static guru.interlis.db.Ili2dbLayout.BASKET;
import static guru.interlis.db.Ili2dbLayout.T_ILI_TID;
import static guru.interlis.db.JdbcIdentity.basketField;
import static guru.interlis.db.JdbcIdentity.tidExpression;
import static guru.interlis.db.JdbcIdentity.topicNames;

/** Per-export SQL projections. Record offsets from the actual expressions emitted by the bindings. */
final class ReadProjection {
    private final Database db;
    private final DbMapping mapping;
    private final String prefix;
    private final DatabaseCommand.IdPolicy ids;
    private final Map<Table, Integer> tableWidths = new IdentityHashMap<>();
    private final Map<Column, Integer> widths = new IdentityHashMap<>();

    private ReadProjection(Database db, DbMapping mapping, String prefix, DatabaseCommand.IdPolicy ids) {
        this.ids = ids;
        this.db = db;
        this.mapping = mapping;
        this.prefix = prefix;
    }

    static ReadProjection prepare(Database db, DbMapping mapping, CancellationToken token,
                                  DatabaseCommand.IdPolicy ids) throws SQLException {
        if (ids != DatabaseCommand.IdPolicy.NATIVE) return new ReadProjection(db, mapping, null, ids);
        var reserved = new HashSet<String>();
        var tables = new ArrayList<String>();
        if (mapping.hasBasketColumn()) tables.add(db.technicalTable(BASKET));
        mapping.tables().stream().filter(table -> table.hasTidColumn() && table.carriesObjectId() && !table.uuidIdentity())
                .map(table -> db.table(table.name())).forEach(tables::add);
        for (var table : tables) {
            token.throwIfCancellationRequested();
            try (var statement = db.connection().prepareStatement("SELECT " + T_ILI_TID + " FROM " + table
                    + " WHERE " + T_ILI_TID + " LIKE 'dbid%'")) {
                db.fetchInPages(statement);
                try (var rows = statement.executeQuery()) {
                    while (rows.next()) {
                        token.throwIfCancellationRequested();
                        var value = rows.getString(1);
                        int dot = value.indexOf('.');
                        if (dot > 0) reserved.add(value.substring(0, dot + 1));
                    }
                }
            }
        }
        int index = 0;
        while (reserved.contains("dbid" + index + ".")) index++;
        return new ReadProjection(db, mapping, "dbid" + index + ".", ids);
    }

    String basket(TopicDescriptor topic) {
        return (prefix == null ? "" : prefix + "b.") + topic.name().declared();
    }

    IdOrigin origin(String id) {
        if (ids != DatabaseCommand.IdPolicy.NATIVE) return IdOrigin.SOURCE;
        return id != null && id.startsWith(prefix) ? IdOrigin.SYNTHETIC : IdOrigin.SOURCE;
    }

    String tid(Table table, String alias) {
        if (table.oidDomain().isPresent()) return tidExpression(table, alias);
        if (prefix == null) {
            String rowId = "CAST(" + alias + "." + db.rowId() + " AS text)";
            if (table.storesTransferTid() && !mapping.storesTransferTids()) {
                return "COALESCE(" + tidExpression(table, alias) + ", " + rowId + ")";
            }
            return ids == DatabaseCommand.IdPolicy.TRANSFER && table.hasTidColumn()
                    ? tidExpression(table, alias) : rowId;
        }
        String name = java.util.HexFormat.of().formatHex(table.name().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        String generated = "'" + prefix + "o." + name + ".' || CAST(" + alias + "." + db.rowId() + " AS text)";
        return table.hasTidColumn() ? "COALESCE(NULLIF(" + tidExpression(table, alias) + ", ''), " + generated + ")"
                : generated;
    }

    int width(Table table) { return tableWidths.get(table); }
    int width(Column column) { return widths.get(column); }

    void append(Table table, String alias, StringJoiner fields, StringBuilder from) {
        var projections = new ArrayList<String>();
        appendFields(table.columns(), alias, projections, from);
        for (var geometry : table.secondaryGeometries()) {
            String field = "fragment." + quote(geometry.column().name());
            String lookup = " FROM " + db.table(geometry.table()) + " fragment WHERE fragment." + db.rowId()
                    + " = " + alias + "." + db.rowId();
            projections.add("(SELECT " + basketField(mapping, "fragment") + " = " + basketField(mapping, alias) + lookup + ")");
            projections.add("(SELECT " + db.geometry().geometryProjection(field, geometry.column()) + lookup + ")");
        }
        tableWidths.put(table, projections.size());
        projections.forEach(fields::add);
    }

    void append(DirectCollection collection, StringJoiner fields, StringBuilder from) {
        var projections = new ArrayList<String>();
        appendFields(collection.columns(), "item", projections, from);
        projections.forEach(fields::add);
    }

    private void appendFields(List<Column> columns, String alias, List<String> projections, StringBuilder from) {
        for (var column : columns) {
            int start = projections.size();
            var direct = column.expandedStructure().filter(DbExpandedStructure::direct);
            if (direct.isPresent()) {
                for (var group : direct.orElseThrow().groups()) appendFields(group.fields(), alias, projections, from);
            } else {
                appendField(column, alias, projections, from);
            }
            widths.put(column, projections.size() - start);
        }
    }

    private void appendField(Column column, String alias, List<String> projections, StringBuilder from) {
        String field = alias + "." + quote(column.name());
        switch (column.kind()) {
            case POINT, POLYLINE, SURFACE, MULTIPOINT, MULTICURVE, MULTISURFACE ->
                    projections.add(db.geometry().geometryProjection(field, column));
            case BINARY -> projections.add(binaryProjection(db, mapping, column, field));
            case XML -> projections.add(db.sql().xmlProjection(field));
            case REFERENCE ->
                    appendReference(column, alias, alias + "ref" + projections.size(), projections, from);
            default -> {
                if (column.jsonValue().isPresent() || (db.profile().arrays() == BackendProfile.ArrayStorage.JSON_TEXT && column.array().isPresent())) {
                    projections.add(db.sql().jsonProjection(field));
                } else if (column.array().filter(DbArray::temporal).isPresent()) {
                    projections.add("CAST(" + field + " AS text[])");
                } else {
                    column.physicalNames().forEach(name -> projections.add(alias + "." + quote(name)));
                }
                if (column.array().flatMap(DbArray::idTarget).isPresent()) projections.add(basketField(mapping, alias));
            }
        }
    }

    private static String binaryProjection(Database db, DbMapping mapping, Column column, String field) {
        return column.scalarText(mapping.schemaOptions()) ? db.sql().xmlProjection(field) : db.sql().binaryProjection(field);
    }

    private void appendReference(Column column, String alias, String ref, List<String> projections, StringBuilder from) {
        String field = alias + "." + quote(column.name());
        SymbolRef declared = column.target().orElseThrow();
        var target = mapping.table(column.targetRelation());
        var root = mapping.referenceRoot(column);
        from.append(" LEFT JOIN ").append(db.table(root.name())).append(' ').append(ref)
                .append(" ON ").append(ref).append('.').append(db.rowId()).append(" = ").append(field);
        String targetBasket = basketField(mapping, ref);
        String sourceBasket = basketField(mapping, alias);
        String baskets = db.technicalTable(BASKET);
        if (column.external() && mapping.hasBasketColumn()) {
            from.append(" AND EXISTS (SELECT 1 FROM ").append(baskets).append(" dst WHERE dst.")
                    .append(db.rowId()).append(" = ").append(targetBasket);
            from.append(" AND dst.topic IN ").append(topicNames(mapping, declared)).append(')');
        } else {
            from.append(" AND ").append(targetBasket).append(" = ").append(sourceBasket);
        }
        if (!target.equals(root)) {
            // Keep one outer join per reference within SQLite's join limit.
            String fragment = ref + "part";
            from.append(" AND EXISTS (SELECT 1 FROM ").append(db.table(target.name())).append(' ').append(fragment)
                    .append(" WHERE ").append(fragment).append('.').append(db.rowId()).append(" = ")
                    .append(ref).append('.').append(db.rowId())
                    .append(" AND ").append(basketField(mapping, fragment)).append(" = ")
                    .append(targetBasket).append(')');
        }
        var binding = mapping.referenceBinding(column);
        String bid = null;
        if (binding.projectsTargetBid()) {
            if (mapping.hasBasketColumn()) {
                bid = "CASE WHEN " + targetBasket + " <> " + sourceBasket + " THEN (SELECT basket."
                        + T_ILI_TID + " FROM " + baskets + " basket WHERE basket." + db.rowId() + " = "
                        + targetBasket + ") END";
            } else {
                var topic = root.object().topic().flatMap(mapping.plan()::topic).orElseThrow();
                bid = "'" + basket(topic) + "'";
            }
        }
        binding.appendProjection(projections, alias, ref, tid(root, ref), bid);
    }
}
