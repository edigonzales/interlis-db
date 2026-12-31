package guru.interlis.db;

import guru.interlis.execution.CancellationToken;

import java.io.IOException;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;

import static guru.interlis.db.Database.quote;
import static guru.interlis.db.SchemaSql.literal;

/** Reuse the installer's DDL and read its fresh metadata before any user data or post-script runs. */
record SchemaScripts(String create, String drop) {
    static SchemaScripts render(Database db, SchemaPlan plan, boolean indexes, CancellationToken token)
            throws SQLException, IOException {
        boolean fileGdb = db.profile() == FileGdbBackend.PROFILE;
        boolean pg = db.profile() == PostgisBackend.PROFILE;
        boolean duck = db.profile() == DuckDbBackend.PROFILE;
        SchemaDialect dialect = pg
                ? new SchemaDialect.Postgres(db.schema(), db.sql(), plan.enumOptions(), plan.sequence())
                : duck ? new DuckDbSchema(db.schema(), plan, java.util.Set.of())
                : fileGdb ? new FileGdbSchema(plan, indexes, ((FileGdbBackend.Sql) db.sql()).measurements)
                : new SchemaDialect.GeoPackage(plan.enumOptions());
        var create = new ArrayList<String>();
        var drop = new ArrayList<String>();
        if (pg || duck) {
            if (pg) create.add("SET LOCAL standard_conforming_strings = on");
            create.add("CREATE SCHEMA IF NOT EXISTS " + quote(db.schema()));
        } else if (!fileGdb) {
            create.add(GeoPackageSchema.bootstrapSql(plan.splitGeometries()).strip().replaceFirst(";$", ""));
        }
        create.addAll(SchemaSql.ddl(plan, dialect, true, indexes));
        var tables = dialect.createdTables();
        for (var name : tables) {
            token.throwIfCancellationRequested();
            // Enum insertion can advance the FileGDB allocator during schema creation.
            if (fileGdb && name.equals(Ili2dbLayout.KEY_OBJECT)) create.add("DELETE FROM " + dialect.table(name));
            if (!plan.addedStorageTables().contains(name)) {
                rows(db, dialect.table(name), "", create, token);
            }
        }
        if (pg) {
            create.addAll(PostgisSchema.commentSql(db, plan, token));
            // A single DROP handles mutual references, but fails if unrelated objects depend on the layout.
            drop.add("DROP TABLE " + String.join(", ", tables.stream().map(dialect::table).toList()));
            drop.add("DROP SEQUENCE " + dialect.table(Ili2dbLayout.SEQUENCE));
        } else if (duck || fileGdb) {
            for (var table : tables.reversed()) drop.add("DROP TABLE " + dialect.table(table));
            if (duck) drop.add("DROP SEQUENCE " + dialect.table(Ili2dbLayout.SEQUENCE));
        } else {
            if (indexes) {
                for (var table : plan.geometryColumns().entrySet()) {
                    for (var geometry : table.getValue()) {
                        String column = geometry.column().name();
                        var index = GeoPackageRtree.indexName(table.getKey(), column);
                        create.add(GeoPackageRtree.createIndex(index));
                        create.addAll(new TreeMap<>(GeoPackageRtree.triggers(table.getKey(), column, plan.names().rowId())).values());
                        drop.add("DROP TABLE " + quote(index));
                    }
                }
            }
            for (var name : tables) {
                var condition = " WHERE table_name=" + literal(name);
                for (var catalog : List.of("gpkg_contents", "gpkg_geometry_columns", "gpkg_extensions")) {
                    rows(db, catalog, condition, create, token);
                    drop.addFirst("DELETE FROM " + catalog + condition);
                }
            }
            for (var table : tables.reversed()) drop.add("DROP TABLE " + dialect.table(table));
        }
        return new SchemaScripts(transaction(create), transaction(drop));
    }

    private static String transaction(List<String> commands) {
        return "BEGIN;\n" + String.join(";\n", commands) + ";\nCOMMIT;\n";
    }

    private static void rows(Database db, String table, String condition, List<String> commands, CancellationToken token)
            throws SQLException {
        try (var sql = db.connection().createStatement();
             var rows = sql.executeQuery("SELECT * FROM " + table + condition)) {
            int count = rows.getMetaData().getColumnCount();
            int first = db.profile() == FileGdbBackend.PROFILE ? 2 : 1;
            String columns = "";
            if (first == 2) {
                var names = new ArrayList<String>();
                for (int i = first; i <= count; i++) names.add(quote(rows.getMetaData().getColumnName(i)));
                columns = " (" + String.join(", ", names) + ")";
            }
            while (rows.next()) {
                token.throwIfCancellationRequested();
                var values = new ArrayList<String>(count);
                for (int i = first; i <= count; i++) {
                    String value = rows.getString(i);
                    values.add(value == null ? "NULL" : literal(value));
                }
                commands.add("INSERT INTO " + table + columns + " VALUES (" + String.join(", ", values) + ")");
            }
        }
    }
}
