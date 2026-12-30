package guru.interlis.db;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static guru.interlis.db.DbSchemaCatalog.orderedRows;
import static guru.interlis.db.DbTestSupport.scalar;
import static org.junit.jupiter.api.Assertions.*;

/** Compare the engine's own DDL (including column order, defaults and constraints) and stored mapping. */
final class DuckDbCatalogSnapshot {
    private DuckDbCatalogSnapshot() { }

    static Map<String, List<List<String>>> read(Connection db, int trees) throws SQLException {
        assertEquals("v1.5.2", scalar(db, "SELECT version()"));
        assertEquals("true", scalar(db, "SELECT loaded AND installed FROM duckdb_extensions() WHERE extension_name='spatial'"));
        var result = new LinkedHashMap<String, List<List<String>>>();
        // The replacement also quotes the two identifiers inside nextval's string literal.
        result.put("tables", orderedRows(db, """
                SELECT replace(sql, '"survey"."t_ili2db_seq"', 'survey.t_ili2db_seq')
                FROM duckdb_tables() WHERE schema_name='survey' ORDER BY table_name
                """));
        // The reference enumerates composite key columns in either order, even across JVM launches.
        System.out.println(orderedRows(db, """
                SELECT table_name, constraint_column_names FROM duckdb_constraints()
                WHERE schema_name='survey' AND constraint_type='PRIMARY KEY'
                AND table_name IN ('T_ILI2DB_ATTRNAME', 'T_ILI2DB_MODEL') ORDER BY table_name
                """));
        result.get("tables").forEach(row -> row.set(0, row.getFirst()
                .replace("PRIMARY KEY(SqlName, ColOwner)", "PRIMARY KEY(ColOwner, SqlName)")
                .replace("PRIMARY KEY(modelName, iliversion)", "PRIMARY KEY(iliversion, modelName)")));
        var indexes = orderedRows(db, "SELECT lower(sql) FROM duckdb_indexes() WHERE schema_name='survey' ORDER BY 1");
        indexes.forEach(row -> row.set(0, row.getFirst()
                // The same two composite keys under --maxNameLength 20.
                .replace("t_me_sqme_coer_key on survey.t_ili2db_attrname", "t_me_coer_sqme_key on survey.t_ili2db_attrname")
                .replace("t_el_mome_ilon_key on survey.t_ili2db_model", "t_el_ilon_mome_key on survey.t_ili2db_model")
                .replace("attrname_sqlname_colowner_key", "attrname_colowner_sqlname_key")
                .replace("attrname(sqlname, colowner)", "attrname(colowner, sqlname)")
                .replace("model_modelname_iliversion_key", "model_iliversion_modelname_key")
                .replace("model(modelname, iliversion)", "model(iliversion, modelname)")
                .replaceAll("(t_ili2db_[a-z_]+)\\(\\(\\1\\.([a-z_]+)\\)\\)", "$1($2)")));
        assertEquals(trees, indexes.stream().filter(row -> row.getFirst().contains(" using rtree ")).count());
        result.put("indexes", indexes);
        result.put("sequence", orderedRows(db, "SELECT sql FROM duckdb_sequences() WHERE schema_name='survey' ORDER BY 1"));
        for (String table : List.of("classname", "attrname", "inheritance", "trafo", "table_prop", "column_prop")) {
            result.put(table, orderedRows(db, "SELECT * FROM survey.t_ili2db_" + table + " ORDER BY ALL"));
        }
        result.put("model", orderedRows(db, "SELECT * EXCLUDE(importDate) FROM survey.t_ili2db_model ORDER BY ALL"));
        result.put("settings", orderedRows(db, """
                SELECT * FROM survey.t_ili2db_settings
                WHERE tag NOT IN ('ch.ehi.ili2db.sender', 'ch.interlis.ili2c.ilidirs') ORDER BY ALL
                """));
        return result;
    }
}
