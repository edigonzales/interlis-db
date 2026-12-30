package guru.interlis.db;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** DuckDB exposes immediate foreign keys in its table function, including composite keys. */
final class DuckDbCatalog implements CatalogReader {
    // Resolve once for JDBC metadata patterns, which unlike DuckDB identifiers are case sensitive.
    static String storedSchema(Connection connection, String requested) throws SQLException {
        try (var query = connection.prepareStatement("""
                SELECT schema_name FROM duckdb_schemas()
                WHERE database_name=current_database() AND lower(schema_name)=lower(?)
                """)) {
            query.setString(1, requested);
            try (var rows = query.executeQuery()) {
                return rows.next() ? rows.getString(1) : requested;
            }
        }
    }

    @Override public boolean hasLayout(Database db) throws SQLException {
        var missing = new HashSet<>(Ili2dbLayout.METADATA_TABLES);
        try (var query = db.connection().prepareStatement("""
                SELECT upper(table_name), table_type FROM information_schema.tables
                WHERE table_catalog=current_database() AND table_schema=?
                """)) {
            query.setString(1, db.schema());
            try (var rows = query.executeQuery()) {
                if (!rows.next()) return false;
                do {
                    if ("BASE TABLE".equals(rows.getString(2))) missing.remove(rows.getString(1));
                } while (rows.next());
            }
        }
        if (!missing.isEmpty()) throw new DbException("Expected an empty DuckDB schema or a complete ili2db layout");
        return true;
    }

    static Set<String> indexNames(Database db) throws SQLException {
        var names = new HashSet<String>();
        try (var query = db.connection().prepareStatement("""
                SELECT index_name FROM duckdb_indexes()
                WHERE database_name = current_database() AND schema_name = ?
                """)) {
            query.setString(1, db.schema());
            try (var rows = query.executeQuery()) {
                while (rows.next()) names.add(Ili2dbLayout.foldedName(rows.getString(1)));
            }
        }
        return names;
    }

    @Override public boolean hasAllocator(Database db, Set<String> relations) throws SQLException {
        try (var query = db.connection().prepareStatement("""
                SELECT 1 FROM duckdb_sequences()
                WHERE database_name = current_database() AND schema_name = ? AND lower(sequence_name) = lower(?)
                """)) {
            query.setString(1, db.schema());
            query.setString(2, db.sql().allocatorName());
            try (var rows = query.executeQuery()) { return rows.next(); }
        }
    }

    // SQL identifiers are case insensitive, JDBC catalog patterns are case sensitive.
    @Override public String metadataTable(Database db, String table) throws SQLException {
        try (var query = db.connection().prepareStatement("""
                SELECT table_name FROM duckdb_tables()
                WHERE database_name = current_database() AND schema_name = ? AND lower(table_name) = lower(?)
                """)) {
            query.setString(1, db.schema());
            query.setString(2, table);
            try (var rows = query.executeQuery()) {
                if (rows.next()) return rows.getString(1);
                throw new DbException("Missing physical table " + table);
            }
        }
    }

    @Override public Set<String> immediateForeignKeys(Database db, String table) throws SQLException {
        var keys = new HashSet<String>();
        try (var query = db.connection().prepareStatement("""
                SELECT unnest(constraint_column_names) FROM duckdb_constraints()
                WHERE database_name = current_database() AND schema_name = ? AND table_name = ?
                AND constraint_type = 'FOREIGN KEY'
                """)) {
            query.setString(1, db.schema());
            query.setString(2, table);
            try (var rows = query.executeQuery()) {
                while (rows.next()) keys.add(db.profile().names().key(rows.getString(1)));
            }
        }
        return keys;
    }

    @Override public Map<String, Set<String>> mandatoryCheckColumns(Database db, List<DbMapping.Table> tables) {
        return Map.of();
    }
    @Override public String jsonType() { return "varchar"; }
    @Override public String arrayType(DbArray binding) { throw new DbException("DuckDB arrays are unsupported"); }
    @Override public String uuidType() { return "uuid"; }
    @Override public String geometryType(DbMapping.Column column) { return "geometry"; }

    @Override public boolean acceptsStorageType(DbMapping.Kind kind, String type) {
        return switch (kind) {
            case BINARY -> type.equals("blob");
            case XML -> type.equals("varchar");
            case UUID -> type.equals("uuid");
            case DATETIME -> type.equals("timestamp");
            case DECIMAL -> type.startsWith("decimal(") || type.equals("decimal");
            case BIGINT -> type.equals("bigint");
            case POINT, POLYLINE, SURFACE, MULTIPOINT, MULTICURVE, MULTISURFACE -> type.equals("geometry");
            default -> false;
        };
    }
}
