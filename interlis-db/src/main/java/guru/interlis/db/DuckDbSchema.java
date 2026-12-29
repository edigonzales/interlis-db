package guru.interlis.db;

import guru.interlis.model.TypeDescriptor;

import java.util.List;
import java.util.stream.Collectors;

import static guru.interlis.db.Database.quote;

/** Like GeneratorDuckDB 5.5.2, record createFk in settings without adding physical foreign keys. */
final class DuckDbSchema extends SchemaDialect {
    private final SchemaPlan.SequenceBounds sequence;

    DuckDbSchema(String schema, SchemaPlan plan) {
        super(schema, DuckDbBackend.FORMAT, plan.enumOptions());
        sequence = plan.sequence();
    }

    @Override ForeignKeys foreignKeys() { return ForeignKeys.METADATA_ONLY; }
    @Override boolean mandatoryChecks() { return false; }
    @Override String primary() { return " PRIMARY KEY"; }
    @Override String idType() { return "BIGINT"; }
    @Override String text(int length) { return "VARCHAR"; }
    @Override String timestamp() { return "TIMESTAMP"; }
    @Override String tidType(boolean uuid) { return uuid ? "UUID DEFAULT uuid()" : text(200); }
    @Override String sequenceDefault() { return " DEFAULT " + DuckDbBackend.nextId(table(Ili2dbLayout.SEQUENCE)); }
    @Override String uniqueConstraint(String name, String columns) { return ""; }
    @Override void addUniqueKey(DbMapping.Table table, List<String> key, List<String> columns, List<String> indexes) {
        indexes.add(uniqueIndex(table.name() + "_" + String.join("_", key) + "_key", table.name(),
                key.stream().map(Database::quote).collect(Collectors.joining(", "))));
    }
    @Override String index(String table, String column) {
        return "CREATE INDEX " + quote(Ili2dbLayout.foldedName(table + "_" + column + "_idx"))
                + " ON " + table(table) + " (" + quote(column) + ")";
    }
    @Override String references(String target) { return "REFERENCES " + table(target); }
    @Override String arrayType(DbArray array) { throw new DbException("DuckDB arrays are unsupported"); }
    @Override String jsonType() { return "VARCHAR"; }
    @Override String uuidType() { return "UUID"; }
    @Override String binaryType() { return "BLOB"; }
    @Override String xmlType() { return "VARCHAR"; }
    @Override String decimalType(TypeDescriptor type) { return numericType(type); }
    @Override String geometryType(DbMapping.Column column) { return "GEOMETRY"; }
    @Override void addAllocator(List<String> commands) { addSequence(commands, sequence); }
    @Override String modelKeyColumns() { return "iliversion, modelName"; }
    @Override void addMetadata(List<String> ddl) {
        addMetadataIndexes(ddl, Ili2dbLayout.MODEL + "_iliversion_modelName_key");
    }
    @Override void addSpatialIndexes(List<String> commands, SchemaPlan plan) {
        for (String table : plan.addedStorageTables()) {
            for (var geometry : plan.geometryColumns().getOrDefault(table, List.of())) {
                String column = geometry.column().name();
                commands.add("CREATE INDEX " + quote(table + "_" + column + "_idx") + " ON " + table(table)
                        + " USING RTREE (" + quote(column) + ")");
            }
        }
    }
}
