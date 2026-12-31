package guru.interlis.db;

import guru.interlis.db.DbMapping.Column;
import guru.interlis.db.DbMapping.Kind;
import guru.interlis.db.DbMapping.Table;

import java.sql.DatabaseMetaData;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class PostgisCatalog implements CatalogReader {
    @Override public boolean hasLayout(Database db) throws SQLException {
        try (var query = db.connection().prepareStatement("""
                SELECT bool_or(c.relname=?) FROM pg_catalog.pg_namespace n JOIN pg_catalog.pg_class c ON c.relnamespace=n.oid
                WHERE n.nspname=? AND c.relkind IN ('r','p','v','m','f')
                  AND NOT EXISTS (SELECT 1 FROM pg_catalog.pg_depend d
                      WHERE d.classid='pg_catalog.pg_class'::regclass AND d.objid=c.oid AND d.deptype='e')
                """)) {
            query.setString(1, Ili2dbLayout.foldedName(Ili2dbLayout.SETTINGS));
            query.setString(2, db.schema());
            try (var rows = query.executeQuery()) {
                rows.next();
                boolean present = rows.getBoolean(1);
                if (!present && !rows.wasNull()) throw new DbException("Nonempty schema without ili2db SETTINGS");
                return present;
            }
        }
    }

    static String elementType(DbArray binding) {
        return switch (binding.kind()) {
            case TEXT -> binding.textLength() == 0 ? "text" : "varchar";
            case ENUMERATION -> binding.enumeration().isPresent() ? "int8" : "varchar";
            case BOOLEAN -> "bool";
            case INTEGER -> "int4";
            case DECIMAL -> "numeric";
            case DATE -> "date";
            case TIME -> "time";
            case DATETIME -> "timestamp";
            case UUID -> "uuid";
            case REFERENCE -> "int8";
            case REFERENCE_TEXT -> "varchar";
            default -> throw new IllegalStateException("Unsupported PostgreSQL array element " + binding.kind());
        };
    }

    @Override public String jsonType() { return "jsonb"; }
    @Override public String arrayType(DbArray binding) { return "_" + elementType(binding); }
    @Override public String uuidType() { return "uuid"; }
    @Override public String geometryType(Column column) { return "geometry"; }

    @Override public boolean acceptsStorageType(Kind kind, String type) {
        return switch (kind) {
            case BINARY -> type.equals("bytea");
            case XML -> type.equals("xml");
            case UUID -> type.equals("uuid");
            case DATETIME -> type.equals("timestamp") || type.equals("timestamp without time zone");
            case DECIMAL -> type.equals("numeric") || type.equals("decimal");
            case BIGINT -> type.equals("int8") || type.equals("bigint");
            case POINT, POLYLINE, SURFACE, MULTIPOINT, MULTICURVE, MULTISURFACE ->
                    type.equals("geometry");
            default -> throw new IllegalArgumentException("Expected a backend storage type: " + kind);
        };
    }

    @Override public Set<String> immediateForeignKeys(Database db, String table) throws SQLException {
        var immediate = new HashSet<String>();
        var metadata = db.connection().getMetaData();
        try (var rows = metadata.getImportedKeys(db.connection().getCatalog(), db.schema(), table)) {
            while (rows.next()) {
                if (rows.getShort("DEFERRABILITY") != DatabaseMetaData.importedKeyInitiallyDeferred) {
                    immediate.add(rows.getString("FKCOLUMN_NAME"));
                }
            }
        }
        return immediate;
    }

    @Override public Map<String, Set<String>> mandatoryCheckColumns(Database db, List<Table> tables) throws SQLException {
        var names = tables.stream().filter(table -> table.columns().stream().anyMatch(c -> c.kind() == Kind.REFERENCE))
                .map(Table::name).toList();
        if (names.isEmpty()) return Map.of();
        String sql = """
                SELECT t.relname, a.attname
                FROM pg_catalog.pg_constraint c
                JOIN pg_catalog.pg_class t ON t.oid=c.conrelid
                JOIN pg_catalog.pg_namespace n ON n.oid=t.relnamespace
                JOIN pg_catalog.pg_attribute a ON a.attrelid=t.oid AND a.attnum = ANY(c.conkey)
                WHERE n.nspname=? AND t.relname = ANY (?) AND c.contype='c'
                  AND pg_catalog.pg_get_expr(c.conbin,c.conrelid) IN (
                      '(' || pg_catalog.quote_ident(a.attname) || ' IS NOT NULL)',
                      '(((t_type)::text <> ' || pg_catalog.quote_literal(t.relname) || '::text) OR ('
                          || pg_catalog.quote_ident(a.attname) || ' IS NOT NULL))')
                """;
        var result = new HashMap<String, Set<String>>();
        try (var statement = db.connection().prepareStatement(sql)) {
            statement.setString(1, db.schema());
            var tableNames = db.connection().createArrayOf("text", names.toArray());
            try {
                statement.setArray(2, tableNames);
            } finally {
                // PostgreSQL JDBC copies the parameter when it is bound.
                tableNames.free();
            }
            try (var rows = statement.executeQuery()) {
                while (rows.next()) {
                    result.computeIfAbsent(rows.getString(1), ignored -> new HashSet<>()).add(rows.getString(2));
                }
            }
        }
        return result;
    }
}
