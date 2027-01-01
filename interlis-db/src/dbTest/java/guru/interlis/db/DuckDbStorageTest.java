package guru.interlis.db;

import guru.interlis.execution.CancellationToken;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static guru.interlis.db.BackendProfile.Access.*;
import static org.junit.jupiter.api.Assertions.*;

/** Uses isolated databases with the matching Spatial extension. */
@EnabledIfSystemProperty(named = "duckdbSpatial", matches = "true")
@org.junit.jupiter.api.Tag("duckdb")
final class DuckDbStorageTest {
    @TempDir Path work;

    @Test void offlineCreationWithEmptyCacheDoesNotDownloadOrPublish() throws Exception {
        Path cache = Files.createDirectory(work.resolve("extensions"));
        Path file = work.resolve("offline.duckdb");
        var options = new BackendRegistry.ConnectionOptions(file, null, "survey", null,
                java.util.Map.of("extension_directory", cache.toString()), false, true);
        var failure = assertThrows(DbException.Operational.class, () -> new DuckDbBackend().create(
                options, null, false, null, CancellationToken.none(), null));
        assertTrue(failure.getMessage().contains("Run once online"));
        assertFalse(Files.exists(file));
        try (var paths = Files.walk(cache)) {
            assertFalse(paths.anyMatch(Files::isRegularFile));
        }
    }

    private String run(int expected, String... arguments) {
        var cli = new ArrayList<>(List.of("--dbfile", work.resolve("places.duckdb").toString(), "--dbschema", "survey",
                "--modeldir", work.toString(), "--models", "Places"));
        cli.addAll(List.of(arguments));
        var diagnostic = new StringWriter();
        assertEquals(expected, FixtureArguments.run("duckdb", cli.toArray(String[]::new),
                new PrintWriter(diagnostic), CancellationToken.none()), diagnostic::toString);
        return diagnostic.toString();
    }

    private Path copy(String name) throws Exception {
        var file = work.resolve(name);
        try (var input = getClass().getResourceAsStream("/" + name)) {
            Files.copy(java.util.Objects.requireNonNull(input), file);
        }
        return file;
    }

    private List<String> snapshot() throws Exception {
        var results = new ArrayList<String>();
        try (var db = BackendTestFactory.duckdb(work).open(EXPORT, null);
             var statement = db.connection().createStatement()) {
            for (var table : List.of("item", "site", "T_ILI2DB_BASKET", "T_ILI2DB_DATASET", "T_ILI2DB_IMPORT",
                    "T_ILI2DB_IMPORT_BASKET", "T_ILI2DB_SETTINGS")) {
                try (var rows = statement.executeQuery("SELECT * FROM survey." + table + " ORDER BY ALL")) {
                    while (rows.next()) {
                        for (int field = 1; field <= rows.getMetaData().getColumnCount(); field++) results.add(rows.getString(field));
                    }
                }
            }
        }
        return results;
    }

    @Test void transactionsAndIsolatedMutations() throws Exception {
        Path input = copy("Places.xtf");
        Path model = copy("Places.ili");
        Path broken = Files.writeString(work.resolve("late.xtf"), Files.readString(input).replace(">3<", ">33<"));
        run(1, "--import", "--doSchemaImport", "--noSmartMapping", "--strokeArcs", "--defaultSrsCode", "2056", broken.toString());
        assertFalse(Files.exists(work.resolve("places.duckdb")));
        run(0, "--schemaimport", "--noSmartMapping", "--sqlEnableNull", "--strokeArcs", "--defaultSrsCode", "2056",
                "--createTidCol", "--createBasketCol", "--createImportTabs", model.toString());
        var target = BackendTestFactory.duckdb(work);
        try (var first = target.open(IMPORT, null)) {
            assertThrows(DbException.class, () -> target.open(DELETE, null));
            assertThrows(DbException.class, () -> target.open(EXTEND, null));
            assertFalse(first.connection().getAutoCommit());
        }
        Path control = Files.writeString(work.resolve("control.xtf"), Files.readString(input)
                .replace("BID=\"b", "BID=\"ctrl").replace("TID=\"", "TID=\"c"));
        run(0, "--import", "--dataset", "control", "--importTid", "--importBid", control.toString());
        var before = snapshot();
        assertTrue(run(1, "--import", "--dataset", "failed", broken.toString()).contains("Validation failed"));
        assertEquals(before, snapshot());
        Path changed = Files.writeString(work.resolve("updated.xtf"), Files.readString(input).replace("Bern", "Thun"));
        run(0, "--import", "--dataset", "selected", "--importTid", "--importBid", input.toString());
        run(0, "--update", "--dataset", "selected", "--importTid", "--importBid", changed.toString());
        run(0, "--validate", "--dataset", "selected");
        Path output = work.resolve("out.xtf");
        run(0, "--export", "--dataset", "selected", "--exportTid", output.toString());
        String xml = Files.readString(output);
        assertTrue(xml.contains("Thun") && xml.contains("2600000.25") && xml.contains("1200000.125"), xml);
        run(0, "--replace", "--dataset", "selected", "--importTid", "--importBid", input.toString());
        run(0, "--delete", "--dataset", "selected");
        run(0, "--export", "--dataset", "control", "--exportTid", output.toString());
        assertTrue(Files.readString(output).contains("Bern"));
        assertFalse(snapshot().contains("selected"));
    }

    @Test void extensionReservesExistingIndexNamesAndBoundsSuffixes() throws Exception {
        var places = copy("Places.ili");
        run(0, "--schemaimport", "--strokeArcs", "--createGeomIdx", "--defaultSrsCode", "2056",
                "--maxNameLength", "19", places.toString());
        var target = BackendTestFactory.duckdb(work);
        // Six characters per component, plus separators and "idx". Three digits require shortening.
        String base = "sensor_coords_idx";
        try (var db = target.open(EXTEND, null); var sql = db.connection().createStatement()) {
            for (int n = 0; n < 100; n++) {
                String name = n == 0 ? "SENSOR_COORDS_IDX" : base + n;
                sql.execute("CREATE INDEX " + name + " ON survey.site(label)");
            }
            db.commit();
        }
        var sensors = Files.writeString(work.resolve("Sensors.ili"), """
                INTERLIS 2.3;
                MODEL Sensors (en) AT "https://example.org" VERSION "1" =
                  TOPIC Data =
                    CLASS Sensor = Coords : COORD 0.00..100.00, 0.00..100.00; END Sensor;
                  END Data;
                END Sensors.
                """);
        var diagnostic = new StringWriter();
        assertEquals(0, FixtureArguments.run("duckdb", new String[]{
                "--dbfile", work.resolve("places.duckdb").toString(), "--dbschema", "survey",
                "--modeldir", work.toString(), "--models", "Sensors", "--schemaimport", "--strokeArcs",
                sensors.toString()}, new PrintWriter(diagnostic), CancellationToken.none()), diagnostic::toString);
        try (var db = target.open(EXPORT, null)) {
            assertEquals("100", DbTestSupport.scalar(db.connection(), """
                    SELECT count(*) FROM duckdb_indexes() WHERE schema_name='survey' AND table_name='site'
                    AND starts_with(lower(index_name), 'sensor_coords_idx')
                    """));
            var name = DbTestSupport.scalar(db.connection(), """
                    SELECT index_name FROM duckdb_indexes() WHERE schema_name='survey' AND table_name='sensor'
                    """);
            assertNotNull(name);
            assertTrue(name.endsWith("100") && name.length() <= 19, name);
        }
    }

    @Test void allocatorMustBeASequenceInTheSelectedSchema() throws Exception {
        try (var db = BackendTestFactory.duckdb(work).open(CREATE, null);
             var sql = db.connection().createStatement()) {
            sql.execute("CREATE SCHEMA survey");
            sql.execute("CREATE SEQUENCE main.t_ili2db_seq");
            sql.execute("CREATE TABLE survey.t_ili2db_seq(n INTEGER)");
            var tables = java.util.Set.of("t_ili2db_seq");
            assertFalse(db.catalog().hasAllocator(db, tables));
            sql.execute("DROP TABLE survey.t_ili2db_seq");
            sql.execute("CREATE SEQUENCE survey.T_ILI2DB_SEQ START 42");
            assertTrue(db.catalog().hasAllocator(db, java.util.Set.of()));
            assertEquals("42", DbTestSupport.scalar(db.connection(), "SELECT nextval('survey.t_ili2db_seq')"));
        }
    }

    @Test void refusesForeignTablesInTargetSchema() throws Exception {
        var model = copy("Places.ili");
        try (var db = BackendTestFactory.duckdb(work).open(CREATE, null);
             var sql = db.connection().createStatement()) {
            sql.execute("CREATE SCHEMA survey");
            sql.execute("CREATE TABLE survey.notes AS SELECT 42 AS n");
            sql.execute("CREATE VIEW survey.t_ili2db_settings AS SELECT n FROM survey.notes");
            db.commit();
        }
        assertTrue(run(1, "--schemaimport", "--strokeArcs", "--defaultSrsCode", "2056", model.toString())
                .contains("empty DuckDB schema"));
        try (var db = BackendTestFactory.duckdb(work).open(EXPORT, null)) {
            assertEquals("42", DbTestSupport.scalar(db.connection(), "SELECT n FROM survey.notes"));
            assertEquals("1", DbTestSupport.scalar(db.connection(),
                    "SELECT count(*) FROM duckdb_tables() WHERE schema_name='survey'"));
        }
    }

    @Test void existingEmptySchemaSurvivesRollbackAndRejectsChangedModel() throws Exception {
        var model = copy("Places.ili");
        var input = copy("Places.xtf");
        var valid = Files.readString(input);
        Files.writeString(input, valid.replace(">3<", ">33<"));
        Files.writeString(model, Files.readString(model).replace("Location : Position;", "Location : Position; UNIQUE Label;"));
        var target = BackendTestFactory.duckdb(work);
        try (var db = target.open(CREATE, null); var sql = db.connection().createStatement()) {
            sql.execute("CREATE SCHEMA survey");
            db.commit();
        }
        assertTrue(run(1, "--import", "--doSchemaImport", "--strokeArcs", "--defaultSrsCode", "2056",
                "--createGeomIdx", "--createUnique", "--createBasketCol", "--createFkIdx", input.toString())
                .contains("Validation failed"));
        try (var db = target.open(EXPORT, null)) {
            assertEquals("1", DbTestSupport.scalar(db.connection(), "SELECT count(*) FROM duckdb_schemas() WHERE schema_name='survey'"));
            assertEquals("0", DbTestSupport.scalar(db.connection(), "SELECT count(*) FROM duckdb_tables() WHERE schema_name='survey'"));
            assertEquals("0", DbTestSupport.scalar(db.connection(), "SELECT count(*) FROM duckdb_sequences() WHERE schema_name='survey'"));
            assertEquals("0", DbTestSupport.scalar(db.connection(), "SELECT count(*) FROM duckdb_indexes() WHERE schema_name='survey'"));
        }
        run(0, "--schemaimport", "--strokeArcs", "--defaultSrsCode", "2056", model.toString());
        Files.writeString(input, valid);
        Files.writeString(model, Files.readString(model).replace("TEXT*32", "TEXT*40"));
        assertTrue(run(1, "--import", "--doSchemaImport", "--strokeArcs", "--defaultSrsCode", "2056", input.toString())
                .contains("Stored MODEL source differs"));
        try (var db = target.open(EXPORT, null)) {
            assertEquals("0", DbTestSupport.scalar(db.connection(), "SELECT count(*) FROM survey.site"));
        }
        assertTrue(run(1, "--schemaimport", "--strokeArcs", "--defaultSrsCode", "2056", model.toString())
                .contains("Stored MODEL source differs"));
    }

    @Test void sequenceExhaustionRollsBackDataAndHistory() throws Exception {
        var model = copy("Places.ili");
        var input = copy("Places.xtf");
        run(0, "--schemaimport", "--strokeArcs", "--defaultSrsCode", "2056", "--createTidCol", "--createBasketCol",
                "--createImportTabs", "--idSeqMin", "101", "--idSeqMax", "104", model.toString());
        var before = snapshot();
        run(3, "--import", "--dataset", "selected", "--importTid", "--importBid", input.toString());
        assertEquals(before, snapshot());
        run(1, "--schemaimport", "--strokeArcs", "--idSeqMax", "999", model.toString());
        assertEquals(before, snapshot());
    }

    @Test void rejectsBadGeometryAndPreservesDestination() throws Exception {
        Path model = copy("Places.ili");
        run(2, "--schemaimport", "--createGeomIdx", "--defaultSrsCode", "2056", model.toString());
        assertFalse(Files.exists(work.resolve("places.duckdb")));
        run(0, "--schemaimport", "--strokeArcs", "--createGeomIdx", "--defaultSrsCode", "2056", model.toString());
        run(0, "--import", copy("Places.xtf").toString());
        Path destination = Files.writeString(work.resolve("export.xtf"), "keep");
        for (String change : List.of(
                "UPDATE survey.T_ILI2DB_COLUMN_PROP SET setting='4326' WHERE tag='ch.ehi.ili2db.srid'",
                "UPDATE survey.T_ILI2DB_COLUMN_PROP SET setting='2056' WHERE tag='ch.ehi.ili2db.srid'; "
                        + "INSERT INTO survey.T_ILI2DB_COLUMN_PROP SELECT * FROM survey.T_ILI2DB_COLUMN_PROP "
                        + "WHERE tag='ch.ehi.ili2db.coordDimension'")) {
            try (var db = BackendTestFactory.duckdb(work).open(IMPORT, null);
                 var sql = db.connection().createStatement()) {
                sql.execute(change);
                db.commit();
            }
            assertTrue(run(1, "--export", destination.toString()).contains("2056"));
            assertEquals("keep", Files.readString(destination));
        }
    }
}
