package guru.interlis.db;

import guru.interlis.db.DbMapping.Column;
import guru.interlis.db.DbMapping.Table;
import guru.interlis.execution.CancellationToken;
import guru.interlis.model.SymbolKind;
import guru.interlis.model.SymbolRef;
import guru.interlis.transfer.RoleSlot;
import guru.interlis.transfer.TransferIdentity;
import guru.interlis.transfer.TransferIdentity.BasketId;
import guru.interlis.transfer.TransferIdentity.ObjectOid;
import guru.interlis.transfer.TransferIdentity.TransferId;
import guru.interlis.transfer.TransferValue;
import guru.interlis.transfer.TransferValue.Oid;
import guru.interlis.transfer.TransferValue.Reference;
import guru.interlis.transfer.TransferValue.Repeated;
import guru.interlis.transfer.TransferValue.Structured;
import guru.interlis.transfer.TransferValue.Text;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static guru.interlis.db.DbScalarValues.readBigInt;
import static guru.interlis.db.DbScalarValues.readEnumeration;
import static guru.interlis.db.DbScalarValues.readInteger;
import static guru.interlis.db.IdentityMapping.canonicalUuid;
import static guru.interlis.db.IdentityMapping.hasWireOid;
import static guru.interlis.db.IdentityMapping.identifier;
import static guru.interlis.db.IdentityMapping.readExternalTextReference;
import static guru.interlis.db.IdentityMapping.storedBid;
import static guru.interlis.db.IdentityMapping.storedTid;
import static guru.interlis.db.Ili2dbLayout.BASKET;
import static guru.interlis.db.Ili2dbLayout.T_BASKET;
import static guru.interlis.db.JdbcIdentity.basketField;
import static guru.interlis.db.JdbcIdentity.topicNames;

/** Decode only the current row, using the same projection that constructed its SELECT. */
final class RowValues {
    private final Database db;
    private final DbMapping mapping;
    private final ReadProjection layout;
    private final CancellationToken token;

    RowValues(Database db, DbMapping mapping, ReadProjection layout, CancellationToken token) {
        this.db = db;
        this.mapping = mapping;
        this.layout = layout;
        this.token = token;
    }

    Map<SymbolRef, TransferValue> readFields(ResultSet rows, int index, Table table, String ownerTid) throws SQLException {
        return readFields(rows, index, table, ownerTid, GeometrySelection.ALL);
    }

    Map<SymbolRef, TransferValue> readFields(ResultSet rows, int index, Table table, String ownerTid,
                                             GeometrySelection selection) throws SQLException {
        return readFields(rows, index, table, ownerTid, selection, table.object().symbol());
    }

    Map<SymbolRef, TransferValue> readFields(ResultSet rows, int index, Table table, String ownerTid,
                                             GeometrySelection selection, SymbolRef actual) throws SQLException {
        var values = new LinkedHashMap<SymbolRef, TransferValue>();
        for (var column : table.columns()) {
            if (!mapping.applies(column, actual)) {
                int width = column.physicalWidth();
                for (int offset = 0; offset < width; offset++) {
                    if (rows.getObject(index + offset) != null) {
                        throw new DbException("Column " + column.name() + " does not apply to object " + ownerTid);
                    }
                }
                index += layout.width(column);
                continue;
            }
            var binding = column;
            if (column.enumeration().isPresent()) {
                var slot = column.slot().symbol();
                binding = mapping.effectiveEnumeration(column, mapping.extendedFields(actual).getOrDefault(slot, slot));
            }
            var value = checkGeometrySelection(rows, index, column, ownerTid, selection)
                    ? readValue(rows, index, binding, ownerTid) : null;
            value = wrapSingleCollection(mapping, column, value);
            if (value != null && values.putIfAbsent(column.slot().symbol(), value) != null) {
                throw new DbException("Multiple stored values for " + column.slot().name().declared() + " of object " + ownerTid);
            }
            index += layout.width(column);
        }
        if (table.object().kind() == SymbolKind.ASSOCIATION) {
            for (var column : table.columns()) {
                if (column.slot() instanceof RoleSlot && !values.containsKey(column.slot().symbol())) {
                    throw new DbException("Missing link endpoint at " + column.slot().name().declared());
                }
            }
        }
        for (var geometry : table.secondaryGeometries()) {
            boolean sameBasket = rows.getBoolean(index++);
            var column = geometry.column();
            if (!mapping.applies(column, actual)) {
                if (!rows.wasNull()) {
                    throw new DbException("Unexpected secondary geometry row for " + column.slot().name().declared()
                            + " of object " + ownerTid);
                }
                index++;
                continue;
            }
            if (!sameBasket) {
                String problem = rows.wasNull() ? "Missing secondary geometry row" : "Secondary geometry belongs to a different basket";
                throw new DbException(problem + " for " + geometry.column().slot().name().declared()
                        + " of object " + ownerTid);
            }
            if (checkGeometrySelection(rows, index, column, ownerTid, selection)) {
                var value = wrapSingleCollection(mapping, column, readGeometry(rows, index, column));
                if (value != null) values.put(column.slot().symbol(), value);
            }
            index++;
        }
        return values;
    }

    private static boolean checkGeometrySelection(ResultSet rows, int index, Column column, String ownerTid,
                                                  GeometrySelection selection) throws SQLException {
        if (selection.active(column)) return true;
        if (rows.getBytes(index) != null) {
            throw new DbException("Value in inactive EPSG:" + column.epsgCode() + " column at "
                    + column.slot().name().declared() + " of object " + ownerTid);
        }
        return false;
    }

    TransferValue readValue(ResultSet rows, int index,
                            Column column, String ownerTid) throws SQLException {
        if (column.scalarText(mapping.schemaOptions())) {
            String context = column.slot().name().declared() + " of object " + ownerTid;
            return DbScalarText.read(column.kind(), rows.getString(index), context);
        }
        if (column.expandedStructure().isPresent()) {
            return readExpanded(rows, index, column.expandedStructure().orElseThrow(), ownerTid);
        }
        if (column.jsonValue().isPresent()) {
            return column.jsonValue().orElseThrow().decode(rows.getString(index), column.slot().name().declared() + " of object " + ownerTid);
        }
        if (column.array().isPresent()) {
            var array = column.array().orElseThrow();
            String context = column.slot().name().declared() + " of object " + ownerTid;
            if (array.directText(mapping.schemaOptions()) && db.profile().arrays() == BackendProfile.ArrayStorage.JSON_TEXT) {
                return array.readSingleText(rows.getString(index), context);
            }
            var values = db.values().readArray(rows, index, array, context);
            if (array.idTarget().isPresent()) {
                values = readArrayReferences(mapping.table(array.target().orElseThrow()),
                        rows.getLong(index + 1), array.external(), values, context);
            } else if (array.kind() == DbMapping.Kind.REFERENCE_TEXT) {
                var references = new ArrayList<Reference>(values.size());
                for (var value : values) {
                    if (!(value instanceof String tid)) throw new DbException("Invalid text reference in array at " + context);
                    references.add(readExternalTextReference(mapping, array.target().orElseThrow(), tid));
                }
                values = references;
            }
            return array.assemble(values, context);
        }
        return switch (column.kind()) {
            case POINT, POLYLINE, SURFACE, MULTIPOINT, MULTICURVE, MULTISURFACE -> readGeometry(rows, index, column);
            case BOOLEAN, INTEGER, BIGINT, DECIMAL, DATE, TIME, DATETIME, FORMATTED, UUID, OID_TEXT,
                    CLASS_NAME, ATTRIBUTE_PATH, BINARY, XML, ENUMERATION ->
                    readScalar(rows, index, column);
            case TEXT -> {
                if (column.textExpansion().isPresent()) {
                    var expansion = column.textExpansion().orElseThrow();
                    var values = new String[expansion.width()];
                    for (int offset = 0; offset < values.length; offset++) values[offset] = rows.getString(index + offset);
                    yield expansion.assemble(values);
                }
                yield readScalar(rows, index, column);
            }
            case REFERENCE_TEXT -> {
                String tid = rows.getString(index);
                if (tid == null) yield null;
                var reference = readExternalTextReference(mapping, column.target().orElseThrow(), tid);
                yield column.catalogueReference().<TransferValue>map(binding ->
                        new Structured(binding.structure(), Map.of(binding.field().symbol(), reference))).orElse(reference);
            }
            case REFERENCE -> {
                String path = column.slot().name().declared().toString();
                String context = ownerTid == null ? path : path + " of object " + ownerTid;
                var target = mapping.referenceBinding(column).read(rows, index, context);
                if (target == null) yield null;
                String tid = identifier(target.tid(), column.external()
                        ? "same-dataset reference target TID" : "same-basket reference target TID", context);
                SymbolRef declared = column.target().orElseThrow();
                Table root = mapping.referenceRoot(column);
                if (root.hasDiscriminator()) {
                    var actual = mapping.concreteType(root, target.type(), target.id());
                    if (!mapping.isAssignableTo(actual.object().symbol(), declared)) {
                        throw new DbException("Unexpected reference type " + actual.discriminator() + " at " + context);
                    }
                }
                var bid = storedBid(target.bid()).map(value -> new BasketId(value, layout.origin(value)));
                String value = storedTid(root, tid);
                TransferIdentity.ObjectKey key = hasWireOid(mapping, root)
                        ? new ObjectOid(value) : new TransferId(value, layout.origin(value));
                var reference = new Reference(key, bid, column.external(), target.position());
                var catalogue = column.catalogueReference();
                yield catalogue.<TransferValue>map(binding ->
                        new Structured(binding.structure(), Map.of(binding.field().symbol(), reference))).orElse(reference);
            }
        };
    }

    private TransferValue readExpanded(ResultSet rows, int index, DbExpandedStructure expanded,
                                       String ownerTid) throws SQLException {
        var items = new ArrayList<TransferValue>();
        boolean gap = false;
        for (var group : expanded.groups()) {
            if (expanded.direct()) {
                var field = group.fields().getFirst();
                var value = readValue(rows, index, field, ownerTid);
                index += layout.width(field);
                if (value == null) {
                    gap = true;
                } else {
                    if (gap) throw new DbException("Missing earlier expanded position at " + group.path());
                    items.add(value);
                }
                continue;
            }
            String type = rows.getString(index++);
            String context = group.path() + " of object " + ownerTid;
            if (type != null && !expanded.typeName().equals(type)) {
                throw new DbException("Unexpected expanded structure type " + type + " at " + context);
            }
            var values = new LinkedHashMap<SymbolRef, TransferValue>();
            for (var field : group.fields()) {
                var value = field.expandedStructure().isPresent()
                        ? readExpanded(rows, index, field.expandedStructure().orElseThrow(), ownerTid)
                        : readScalar(rows, index, field);
                index += field.physicalWidth();
                if (value != null) values.put(field.slot().symbol(), value);
            }
            if (type == null) {
                if (!values.isEmpty()) throw new DbException("Missing expanded structure type at " + context);
                gap = true;
            } else {
                if (gap) throw new DbException("Missing earlier expanded structure position at " + context);
                items.add(new Structured(expanded.structure().orElseThrow(), values));
            }
        }
        if (items.isEmpty()) return null;
        return expanded.collection().<TransferValue>map(kind -> new Repeated(kind, items)).orElseGet(items::getFirst);
    }

    private TransferValue readScalar(ResultSet rows, int index, Column column) throws SQLException {
        return switch (column.kind()) {
            case BOOLEAN -> db.values().readBoolean(rows, index, column);
            case INTEGER -> readInteger(rows.getString(index), column);
            case BIGINT -> readBigInt(rows.getString(index), column.slot().name().declared().toString());
            case DECIMAL -> db.values().readDecimal(rows, index, column.slot().name().declared().toString());
            case DATE -> db.values().readDate(rows, index, column.slot().name().declared().toString());
            case TIME -> db.values().readTime(rows, index, column.slot().name().declared().toString());
            case DATETIME -> db.values().readTimestamp(rows, index, column.slot().name().declared().toString());
            case ENUMERATION -> {
                String value = rows.getString(index);
                yield column.enumeration().isPresent()
                        ? column.enumeration().orElseThrow().read(value, column.slot().name().declared().toString())
                        : readEnumeration(value, column);
            }
            case CLASS_NAME, ATTRIBUTE_PATH -> DbScalarText.read(column.kind(), rows.getString(index),
                    column.slot().name().declared().toString());
            case BINARY -> db.values().readBinary(rows, index, column.slot().name().declared().toString());
            case XML -> db.values().readXml(rows, index, column.slot().name().declared().toString());
            case UUID -> {
                String value = rows.getString(index);
                yield value == null ? null : new Oid(canonicalUuid(value, column.slot().name().declared().toString()));
            }
            case OID_TEXT -> {
                String value = rows.getString(index);
                if (value != null && value.isBlank()) {
                    throw new DbException("Missing OID value at " + column.slot().name().declared());
                }
                yield value == null ? null : new Oid(value);
            }
            case TEXT, FORMATTED -> {
                String value = rows.getString(index);
                yield value == null ? null : new Text(value);
            }
            default -> throw new IllegalArgumentException("Expected a scalar column");
        };
    }

    private TransferValue readGeometry(ResultSet rows, int index, Column column) throws SQLException {
        var stored = db.geometry().readGeometry(rows, index, column);
        return column.wrappedGeometry().isPresent() ? column.wrappedGeometry().orElseThrow().wrap(stored) : stored;
    }

    private static TransferValue wrapSingleCollection(DbMapping mapping, Column column, TransferValue value) {
        var kind = mapping.singleCollection(column);
        return value == null || kind == null ? value : new Repeated(kind, List.of(value));
    }

    private List<Reference> readArrayReferences(Table target, long basket,
                                                boolean external, List<?> values, String context) throws SQLException {
        var distinct = new HashSet<Long>();
        for (var value : values) {
            if (!(value instanceof Long id)) throw new DbException("Missing or invalid array reference ID at " + context);
            distinct.add(id);
        }
        var targetIds = new ArrayList<>(distinct);
        var references = new HashMap<Long, Reference>();
        final int batchSize = 256;
        for (int offset = 0; offset < targetIds.size(); offset += batchSize) {
            token.throwIfCancellationRequested();
            int size = Math.min(batchSize, targetIds.size() - offset);
            String targetBasketScope = external ? " JOIN " + db.technicalTable(BASKET) + " basket ON basket." + db.rowId()
                    + " = obj." + T_BASKET + " WHERE basket.topic IN " + topicNames(mapping, target)
                    : " WHERE " + basketField(mapping, "obj") + " = ?";
            String sql = "SELECT obj." + db.rowId() + ", " + layout.tid(target, "obj") + " FROM " + db.table(target.name()) + " obj"
                    + targetBasketScope + " AND obj." + db.rowId() + " IN ("
                    + String.join(", ", Collections.nCopies(size, "?")) + ")";
            try (var statement = db.connection().prepareStatement(sql)) {
                int parameter = 1;
                if (!external) statement.setLong(parameter++, basket);
                for (int i = 0; i < size; i++) statement.setLong(parameter++, targetIds.get(offset + i));
                try (var rows = statement.executeQuery()) {
                    while (rows.next()) {
                        String tid = storedTid(target, identifier(rows.getString(2), "array reference target TID", context));
                        TransferIdentity.ObjectKey key = hasWireOid(mapping, target)
                                ? new ObjectOid(tid) : new TransferId(tid, layout.origin(tid));
                        references.put(rows.getLong(1), new Reference(key, Optional.empty(), external, Optional.empty()));
                    }
                }
            }
        }
        var result = new ArrayList<Reference>(values.size());
        for (var id : values) {
            var reference = references.get(id);
            if (reference == null) {
                throw new DbException("Missing " + (external ? "external" : "same-basket") + " array target T_Id " + id + " at " + context);
            }
            result.add(reference);
        }
        return result;
    }
}
