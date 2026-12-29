package guru.interlis.db;

import guru.interlis.db.DbMapping.Column;
import guru.interlis.db.DbMapping.Kind;
import guru.interlis.db.DbMapping.Table;

import java.sql.SQLException;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

final class GeoPackageCatalog implements CatalogReader {
    @Override public String jsonType() { return "text"; }
    @Override public String arrayType(DbArray binding) { return "text"; }
    @Override public String uuidType() { return "text"; }
    @Override public String geometryType(Column column) { return column.geometryType(); }
    @Override public String registeredColumns() {
        return " UNION ALL SELECT column_name FROM main.gpkg_geometry_columns WHERE lower(table_name) = ?";
    }

    @Override public Map<String, Set<String>> mandatoryCheckColumns(Database db, List<Table> tables) {
        return Map.of();
    }

    @Override public boolean acceptsStorageType(Kind kind, String type) {
        return switch (kind) {
            case BINARY -> type.equals("blob");
            case XML -> type.equals("text");
            case UUID -> type.equals("text") || type.equals("varchar");
            case DATETIME -> type.equals("datetime");
            case DECIMAL -> type.equals("double");
            case BIGINT -> type.equals("integer");
            case POINT, POLYLINE, SURFACE, MULTIPOINT, MULTICURVE, MULTISURFACE ->
                    type.equalsIgnoreCase(kind.geometryType());
            default -> throw new IllegalArgumentException("Expected a backend storage type: " + kind);
        };
    }

    @Override public Set<String> immediateForeignKeys(Database db, String table) throws SQLException {
        var immediate = new HashSet<String>();
        // SQLite's JDBC driver reports a fixed deferrability. Match the actual table constraint
        // for this source column. Unrecognised declarations are treated as immediate.
        String sql = """
                SELECT fk."from", s.sql, count(*) OVER (PARTITION BY lower(fk."from")),
                       count(*) OVER (PARTITION BY fk.id)
                FROM sqlite_schema s, pragma_foreign_key_list(s.name) fk
                WHERE s.type='table' AND s.name=? COLLATE NOCASE
                """;
        try (var statement = db.connection().prepareStatement(sql)) {
            statement.setString(1, table);
            try (var rows = statement.executeQuery()) {
                while (rows.next()) {
                    String column = rows.getString(1);
                    // Only reserve keys for unambiguous, single-column constraints.
                    if (rows.getInt(3) != 1 || rows.getInt(4) != 1 || !deferredKey(rows.getString(2), column)) {
                        immediate.add(db.profile().names().key(column));
                    }
                }
            }
        }
        return immediate;
    }

    private static boolean deferredKey(String ddl, String column) {
        String identifier = "(?:" + Pattern.quote(Database.quote(column)) + "|" + Pattern.quote(column) + ")";
        String name = "(?:\"(?:\"\"|[^\"])+\"|\\w+)";
        String constraint = "(?:CONSTRAINT\\s+" + name + "\\s+)?";
        String tableKey = constraint + "FOREIGN\\s+KEY\\s*\\(\\s*" + identifier + "\\s*\\)\\s+";
        String inlineKey = identifier + "\\s+INTEGER(?:\\s+NOT\\s+NULL)?\\s+" + constraint;
        String references = "REFERENCES\\s+" + name + "(?:\\s*\\([^)]*\\))?\\s+DEFERRABLE\\s+INITIALLY\\s+DEFERRED\\b";
        return Pattern.compile("(?i)[(,]\\s*(?:" + tableKey + "|" + inlineKey + ")" + references).matcher(ddl).find();
    }
}
