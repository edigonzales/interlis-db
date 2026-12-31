package guru.interlis.db;

import static guru.interlis.db.Database.quote;

import guru.interlis.model.TypeDescriptor;

import java.util.List;

/** FileGDB metadata and typed columns. Physical OBJECTIDs are separate from logical IDs. */
final class FileGdbSchema extends SchemaDialect {
    private final SchemaPlan.SequenceBounds sequence;

    private final boolean spatialIndexes;
    private final boolean measurements;

    FileGdbSchema(SchemaPlan plan, boolean spatialIndexes, boolean measurements) {
        super("PUBLIC", FileGdbBackend.FORMAT, plan.enumOptions());
        sequence = plan.sequence();
        this.spatialIndexes = spatialIndexes;
        this.measurements = measurements;
    }

    @Override
    ForeignKeys foreignKeys() {
        return ForeignKeys.METADATA_ONLY;
    }

    @Override
    boolean deferredColumnChecks() {
        return true;
    }

    @Override
    String compositePrimary(String columns) {
        return "";
    }

    @Override
    String primary() {
        return " NOT NULL";
    }

    @Override
    String idType() {
        return "BIGINT";
    }

    @Override
    String text(int length) {
        return "VARCHAR(" + length + ")";
    }

    @Override
    String timestamp() {
        return "TIMESTAMP(3)";
    }

    @Override
    String tidType(boolean uuid) {
        return text(uuid ? 36 : 200);
    }

    @Override
    String booleanType() {
        return "SMALLINT";
    }

    @Override
    String enumIdExpression() {
        return "(" + allocatorQuery(table(Ili2dbLayout.KEY_OBJECT)) + ")";
    }

    static String allocatorQuery(String table) {
        return "SELECT current_id FROM FINAL TABLE (UPDATE "
                + table
                + " SET current_id=current_id+1 WHERE current_id < max_id)";
    }

    @Override
    String sequenceDefault() {
        return "";
    }

    @Override
    String uniqueConstraint(String name, String columns) {
        return "";
    }

    @Override
    String index(String table, String column) {
        String name = "ix_" + Integer.toUnsignedString((table + "." + column).hashCode(), 36);
        return "CREATE INDEX " + quote(name) + " ON " + table(table) + " (" + quote(column) + ")";
    }

    @Override
    String references(String target) {
        throw new DbException("FileGDB uses reference metadata");
    }

    @Override
    String arrayType(DbArray array) {
        return "VARCHAR";
    }

    @Override
    String jsonType() {
        return "VARCHAR";
    }

    @Override
    String uuidType() {
        return text(36);
    }

    @Override
    String binaryType() {
        return "VARBINARY";
    }

    @Override
    String xmlType() {
        return "VARCHAR";
    }

    @Override
    String decimalType(TypeDescriptor type) {
        return "VARCHAR";
    }

    static String geometryPrefix(DbMapping.Column column) {
        return "FILEGDB:"
                + column.geometryType()
                + ":"
                + column.epsgCode()
                + ":"
                + column.dimensions()
                + ":";
    }

    @Override
    String geometryType(DbMapping.Column column) {
        return "VARBINARY COMMENT '"
                + geometryPrefix(column)
                + measurements
                + ":"
                + spatialIndexes
                + (column.geometryType().endsWith("POLYGON") || column.geometryType().equals("MULTISURFACE")
                        ? ":rings" : "")
                + "'";
    }

    @Override
    void addAllocator(List<String> commands) {
        long minimum = sequence.minimum() == null ? 1 : sequence.minimum();
        long maximum = sequence.maximum() == null ? Long.MAX_VALUE : sequence.maximum();
        commands.add(
                create(
                        Ili2dbLayout.KEY_OBJECT,
                        "layout_version INTEGER NOT NULL, current_id BIGINT NOT NULL, max_id BIGINT"
                                + " NOT NULL"));
        commands.add(
                "INSERT INTO "
                        + table(Ili2dbLayout.KEY_OBJECT)
                        + " (layout_version,current_id,max_id) VALUES (1,"
                        + Math.subtractExact(minimum, 1)
                        + ","
                        + maximum
                        + ")");
    }

    @Override
    void addMetadata(List<String> ddl) {
        ddl.add(
                create(
                        FileGdbIntegrity.TABLE,
                        "rule_kind VARCHAR(16) NOT NULL, source_table VARCHAR(160) NOT NULL,"
                                + " key_columns VARCHAR NOT NULL, target_table VARCHAR(160),"
                                + " discriminator VARCHAR(160), rule_values VARCHAR"));
    }

    @Override
    void addUniqueKey(
            DbMapping.Table table, List<String> key, List<String> columns, List<String> indexes) {
        // FileGdbIntegrity persists these constraints and checks them at transaction end.
    }

    @Override
    void addLookupIndexes(List<String> commands, SchemaPlan plan, boolean newSchema) {
        // FileGDB only indexes its physical OBJECTID automatically.
        String id = plan.names().rowId();
        if (newSchema) {
            commands.add(index(Ili2dbLayout.BASKET, id));
            commands.add(index(Ili2dbLayout.DATASET, id));
        }
        for (var table : plan.addedStorageTables()) commands.add(index(table, id));
        for (var table : plan.addedTables()) {
            if (table.hasTidColumn()) commands.add(index(table.name(), Ili2dbLayout.TID_COLUMN));
        }
    }

    @Override
    void addSpatialIndexes(List<String> commands, SchemaPlan plan) {}

    @Override
    String columnType(DbMapping.Column column, int index) {
        return switch (column.kind()) {
            case TIME -> "TIME(3)";
            default -> super.columnType(column, index);
        };
    }
}
