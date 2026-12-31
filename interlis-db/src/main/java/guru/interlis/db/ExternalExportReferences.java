package guru.interlis.db;

import guru.interlis.db.DbMapping.Column;
import guru.interlis.db.ReferenceLookup.Key;
import guru.interlis.execution.CancellationToken;
import guru.interlis.model.LanguageVersion;
import guru.interlis.model.SymbolKind;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static guru.interlis.db.Database.quote;
import static guru.interlis.db.IdentityMapping.identifier;
import static guru.interlis.db.IdentityMapping.storedBid;
import static guru.interlis.db.IdentityMapping.storedTid;
import static guru.interlis.db.Ili2dbLayout.BASKET;
import static guru.interlis.db.Ili2dbLayout.T_BASKET;
import static guru.interlis.db.Ili2dbLayout.T_ILI_TID;
import static guru.interlis.db.JdbcIdentity.tidExpression;
import static guru.interlis.db.JdbcIdentity.topicNames;

/** Check outside targets and collisions with selected identities before emitting the header. */
final class ExternalExportReferences {
    private ExternalExportReferences() { }

    static final int BLOCK_SIZE = 256;

    private record Target(long id, Key key) { }

    static void check(Database db, DbMapping mapping, ExportBaskets selection, CancellationToken token)
            throws SQLException {
        for (var table : mapping.tables()) {
            for (var column : table.columnBindings().toList()) {
                checkExternalExportReference(db, mapping, selection, table.name(), column, token);
            }
            for (var collection : table.directCollections()) {
                for (var element : collection.columns()) {
                    checkExternalExportReference(db, mapping, selection, collection.table(), element, token);
                }
            }
        }
    }

    private static void checkExternalExportReference(Database db, DbMapping mapping, ExportBaskets selection,
                                                     String sourceTable, Column column, CancellationToken token)
            throws SQLException {
        var array = column.array().filter(binding -> binding.external() && binding.idTarget().isPresent());
        if (array.isEmpty() && (column.kind() != DbMapping.Kind.REFERENCE || !column.external())) return;
        token.throwIfCancellationRequested();
        String baskets = db.technicalTable(BASKET);
        var root = array.flatMap(DbArray::idTarget).map(mapping::table).orElseGet(() -> mapping.referenceRoot(column));
        String field = "obj." + quote(column.name());
        String arrayJoin = array.isPresent() ? db.sql().referenceArrayJoin(field, db.table(root.name()), db.rowId()) : "";
        String targetId = array.isPresent() ? db.sql().referenceArrayElement() : field;
        String targetTid = root.hasTidColumn() ? tidExpression(root, "ref") : "NULL";
        String sql = "SELECT DISTINCT ref." + db.rowId() + ", " + targetTid + ", dst." + T_ILI_TID
                + " FROM " + db.table(sourceTable) + " obj JOIN export_baskets src"
                + " ON src." + db.rowId() + " = obj." + T_BASKET + arrayJoin + " JOIN " + db.table(root.name())
                + " ref ON ref." + db.rowId() + " = " + targetId + " JOIN " + baskets
                + " dst ON dst." + db.rowId() + " = ref." + T_BASKET
                + " WHERE dst." + db.rowId() + " NOT IN (SELECT " + db.rowId() + " FROM export_baskets)";
        String context = column.slot().name().declared().toString();
        try (var statement = selection.prepare(db, sql)) {
            db.fetchInPages(statement);
            try (var rows = statement.executeQuery()) {
                var block = new ArrayList<Target>(BLOCK_SIZE);
                while (rows.next()) {
                    token.throwIfCancellationRequested();
                    String tid = storedTid(root, identifier(rows.getString(2), "reference target TID", context));
                    var bid = mapping.version() == LanguageVersion.ILI23
                            ? storedBid(rows.getString(3)) : Optional.<String>empty();
                    block.add(new Target(rows.getLong(1), new Key(tid, bid)));
                    if (block.size() == BLOCK_SIZE) {
                        verify(db, mapping, selection, column, block, context, token);
                        block.clear();
                    }
                }
                if (!block.isEmpty()) verify(db, mapping, selection, column, block, context, token);
            }
        }
    }

    private static void verify(Database db, DbMapping mapping, ExportBaskets selection, Column column,
                               List<Target> block, String context, CancellationToken token) throws SQLException {
        var keys = block.stream().map(Target::key).toList();
        var declared = column.array().flatMap(DbArray::idTarget).orElseGet(() -> column.target().orElseThrow());
        var targets = column.array().isPresent() ? List.of(mapping.table(declared)) : mapping.referenceTables(declared);
        var resolved = ReferenceLookup.resolve(db, mapping, declared, targets, keys, context, token);
        var tids = keys.stream().map(Key::tid).distinct().toList();
        var collisions = exportedTids(db, mapping, selection, tids, token);
        for (int i = 0; i < block.size(); i++) {
            String tid = keys.get(i).tid();
            if (resolved[i] == null || resolved[i].id() != block.get(i).id() || collisions.contains(tid)) {
                throw new DbException("Cannot export external reference to " + tid
                        + " outside the selected baskets at " + context);
            }
        }
    }

    private static Set<String> exportedTids(Database db, DbMapping mapping, ExportBaskets selection,
                                            List<String> tids, CancellationToken token) throws SQLException {
        var result = new HashSet<String>();
        String parameters = String.join(", ", Collections.nCopies(tids.size(), "?"));
        for (var table : mapping.tables()) {
            if (!table.hasTidColumn() || table.object().kind() == SymbolKind.STRUCTURE) continue;
            token.throwIfCancellationRequested();
            String key = tidExpression(table, "obj");
            String sql = "SELECT DISTINCT " + key + " FROM " + db.table(table.name())
                    + " obj JOIN export_baskets basket ON basket." + db.rowId() + " = obj." + T_BASKET
                    + " WHERE basket.topic IN " + topicNames(mapping, table)
                    + " AND " + key + " IN (" + parameters + ")";
            try (var statement = selection.prepare(db, sql, tids.toArray());
                 var rows = statement.executeQuery()) {
                while (rows.next()) result.add(rows.getString(1));
            }
        }
        return result;
    }
}
