package guru.interlis.db;

import guru.interlis.model.TypeDescriptor;

import java.util.List;

import static guru.interlis.db.Database.quote;

/** DuckDB uses inline constraints and a shared sequence for technical IDs. */
final class DuckDbSchema extends SchemaDialect {
    DuckDbSchema(String schema, DbEnumOptions options) { super(schema, DuckDbBackend.FORMAT, options); }

    @Override boolean inlineKeys() { return true; }
    @Override boolean mandatoryChecks() { return false; }
    @Override String primary() { return " PRIMARY KEY"; }
    @Override String idType() { return "BIGINT"; }
    @Override String text(int length) { return "VARCHAR"; }
    @Override String timestamp() { return "TIMESTAMP"; }
    @Override String tidType(boolean uuid) { return uuid ? "UUID DEFAULT uuid()" : text(200); }
    @Override String sequenceDefault() { return " DEFAULT " + DuckDbBackend.nextId(table(Ili2dbLayout.SEQUENCE)); }
    @Override String uniqueConstraint(String name, String columns) { return ", UNIQUE (" + columns + ")"; }
    @Override String index(String table, String column) {
        return "CREATE INDEX " + quote(table + "_" + column + "_idx") + " ON " + table(table) + " (" + quote(column) + ")";
    }
    @Override String references(String target) { return "REFERENCES " + table(target); }
    @Override String arrayType(DbArray array) { throw new DbException("DuckDB arrays are unsupported"); }
    @Override String jsonType() { return "VARCHAR"; }
    @Override String uuidType() { return "UUID"; }
    @Override String binaryType() { return "BLOB"; }
    @Override String xmlType() { return "VARCHAR"; }
    @Override String decimalType(TypeDescriptor type) { return numericType(type); }
    @Override String geometryType(DbMapping.Column column) { return "GEOMETRY"; }
    @Override void addAllocator(List<String> commands) { commands.add("CREATE SEQUENCE " + table(Ili2dbLayout.SEQUENCE)); }
    @Override void addMetadata(List<String> ddl) { }
    @Override void addSpatialIndexes(List<String> commands, SchemaPlan plan) {
        throw new DbException("DuckDB spatial indexes are unsupported");
    }
}
