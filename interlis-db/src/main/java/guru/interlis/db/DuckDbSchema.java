package guru.interlis.db;

import guru.interlis.model.TypeDescriptor;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.StringJoiner;
import java.util.stream.Collectors;

import static guru.interlis.db.Database.quote;

/** Like GeneratorDuckDB 5.5.2, record createFk in settings without adding physical foreign keys. */
final class DuckDbSchema extends SchemaDialect {
    private final SchemaPlan.SequenceBounds sequence;
    private final int nameLength;
    private final Set<String> indexNames;

    DuckDbSchema(String schema, SchemaPlan plan, Set<String> existingIndexes) {
        super(schema, DuckDbBackend.FORMAT, plan.enumOptions());
        sequence = plan.sequence();
        nameLength = plan.names().naming().length();
        indexNames = new HashSet<>(existingIndexes);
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
        indexes.add(uniqueIndex(indexName(table.name(), key, "key"), table.name(),
                key.stream().map(Database::quote).collect(Collectors.joining(", "))));
    }
    @Override String index(String table, String column) {
        return "CREATE INDEX " + quote(indexName(table, List.of(column), "idx"))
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
        metadataIndex(ddl, Ili2dbLayout.DATASET, "datasetName");
        metadataIndex(ddl, Ili2dbLayout.MODEL, "iliversion", "modelName");
        metadataIndex(ddl, Ili2dbLayout.ATTRNAME, "ColOwner", "SqlName");
    }

    private void metadataIndex(List<String> ddl, String table, String... columns) {
        ddl.add(uniqueIndex(indexName(table, List.of(columns), "key"), table, String.join(", ", columns)));
    }

    // The reference allocates equal space to each component, reserving one digit for collisions.
    private String indexName(String table, List<String> columns, String suffix) {
        int width = (nameLength - suffix.length() - 2) / (columns.size() + 1) - 1;
        if (width < 1) throw new DbException("Index on " + table + " exceeds --maxNameLength");
        var name = new StringJoiner("_").add(SqlNames.shorten(table, width));
        for (String column : columns) name.add(SqlNames.shorten(column, width));
        String base = Ili2dbLayout.foldedName(name.add(suffix).toString());
        String candidate = base;
        for (int n = 1; !indexNames.add(candidate); n++) {
            String number = Integer.toString(n);
            candidate = SqlNames.shorten(base, nameLength - number.length()) + number;
        }
        return candidate;
    }

    @Override void addSpatialIndexes(List<String> commands, SchemaPlan plan) {
        for (String table : plan.addedStorageTables()) {
            for (var geometry : plan.geometryColumns().getOrDefault(table, List.of())) {
                String column = geometry.column().name();
                commands.add("CREATE INDEX " + quote(indexName(table, List.of(column), "idx")) + " ON " + table(table)
                        + " USING RTREE (" + quote(column) + ")");
            }
        }
    }
}
