package guru.interlis.db;

import guru.interlis.db.DbMapping.Column;
import guru.interlis.db.DbMapping.Kind;
import guru.interlis.db.DbMapping.Table;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Vendor catalog facts, independent of the mapping of INTERLIS declarations. */
interface CatalogReader {
    default void requireRowId(Database db, String table) throws SQLException {
        CatalogFacts.requireJdbcPrimaryKey(db, table);
    }
    // Return false only if the provider can install the layout in the open transaction.
    default boolean hasLayout(Database db) throws SQLException { return true; }
    /** Some drivers omit sequences from JDBC getTables. Never advance the allocator to check it. */
    default boolean hasAllocator(Database db, Set<String> relations) throws SQLException {
        return relations.contains(db.sql().allocatorName());
    }

    Set<String> immediateForeignKeys(Database db, String table) throws SQLException;
    Map<String, Set<String>> mandatoryCheckColumns(Database db, List<Table> tables) throws SQLException;
    default String metadataTable(Database db, String table) throws SQLException { return table; }
    String jsonType();
    String arrayType(DbArray binding);
    String uuidType();
    String geometryType(Column column);
    default boolean accepts(Kind kind, String type) {
        return switch (kind) {
            case TEXT, OID_TEXT, CLASS_NAME, ATTRIBUTE_PATH, FORMATTED, ENUMERATION, REFERENCE_TEXT ->
                    type.equals("text") || type.equals("varchar");
            case BOOLEAN -> type.equals("boolean") || type.equals("bool");
            case INTEGER -> type.equals("integer") || type.equals("int4") || type.equals("int2")
                    || type.equals("smallint");
            case DATE -> type.equals("date");
            case TIME -> type.equals("time");
            case REFERENCE -> type.equals("integer") || type.equals("int4") || type.equals("int8")
                    || type.equals("bigint") || type.equals("bigserial") || type.equals("serial");
            default -> acceptsStorageType(kind, type);
        };
    }

    boolean acceptsStorageType(Kind kind, String type);

    default String registeredColumns() { return ""; }
}
