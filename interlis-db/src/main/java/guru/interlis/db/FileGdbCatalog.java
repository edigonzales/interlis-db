package guru.interlis.db;

import java.sql.SQLException;
import java.util.*;

/** Checks logical identity independently of the system-managed OBJECTID. */
final class FileGdbCatalog implements CatalogReader {
    @Override
    public String metadataTable(Database db, String name) throws SQLException {
        try (var rows = db.connection().getMetaData().getTables(null, db.schema(), "%", null)) {
            while (rows.next()) {
                var stored = rows.getString("TABLE_NAME");
                if (stored.equalsIgnoreCase(name)) return stored;
            }
        }
        return name;
    }

    @Override
    public void requireRowId(Database db, String table) throws SQLException {
        String id = db.rowId();
        var columns = CatalogFacts.readPhysicalColumns(db, table);
        String key = db.profile().names().key(db.rowIdColumn());
        if (!"bigint".equals(columns.types().get(key)) || !columns.notNull().contains(key))
            throw new DbException("Expected non-null INT64 identifier in " + table);
        try (var s = db.connection().createStatement();
                var rows =
                        s.executeQuery(
                                "SELECT "
                                        + id
                                        + " FROM "
                                        + db.table(table)
                                        + " GROUP BY "
                                        + id
                                        + " HAVING COUNT(*) > 1 LIMIT 1")) {
            if (rows.next()) throw new DbException("Duplicate identifier in " + table);
        }
    }

    @Override
    public Set<String> immediateForeignKeys(Database db, String table) {
        return Set.of();
    }

    @Override
    public Map<String, Set<String>> mandatoryCheckColumns(
            Database db, List<DbMapping.Table> tables) {
        return Map.of();
    }

    @Override
    public String jsonType() {
        return "character varying";
    }

    @Override
    public String arrayType(DbArray binding) {
        return "character varying";
    }

    @Override
    public String uuidType() {
        return "character varying";
    }

    @Override
    public String geometryType(DbMapping.Column column) {
        return "binary varying";
    }

    @Override
    public boolean accepts(DbMapping.Kind kind, String type) {
        if (kind == DbMapping.Kind.BOOLEAN) return type.equals("smallint");
        return CatalogReader.super.accepts(
                kind, type.equals("character varying") ? "varchar" : type);
    }

    @Override
    public boolean acceptsStorageType(DbMapping.Kind kind, String type) {
        return switch (kind) {
            case BIGINT -> type.equals("bigint");
            case DATETIME -> type.equals("timestamp");
            case DECIMAL, XML, UUID -> type.equals("varchar");
            case BINARY -> type.equals("binary varying");
            default -> false;
        };
    }
}
