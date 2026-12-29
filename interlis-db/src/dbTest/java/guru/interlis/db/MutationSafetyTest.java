package guru.interlis.db;

import guru.interlis.db.DbTestSupport.Target;
import guru.interlis.db.PostgisTestServer.Backend;
import guru.interlis.execution.CancellationToken;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static guru.interlis.db.DbTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;

final class MutationSafetyTest {
    private static final PostgisTestServer SERVER = new PostgisTestServer();
    @AfterAll static void close() { SERVER.close(); }
    @TempDir Path work;
    private Target db;

    private String run(int expected, String... args) {
        return run(CancellationToken.none(), expected, args);
    }

    private String run(CancellationToken token, int expected, String... args) {
        var cli = new ArrayList<>(db.referenceOptions());
        cli.addAll(List.of("--modeldir", "%ILI_FROM_DB"));
        cli.addAll(List.of(args));
        var error = new StringWriter();
        var profile = db.postgis() ? DatabaseCommand.Profile.ILI2PG : DatabaseCommand.Profile.ILI2GPKG;
        assertEquals(expected, Ili2dbCli.run(profile, cli.toArray(String[]::new),
                new PrintWriter(error, true), token), () -> List.of(args) + " " + error);
        return error.toString();
    }

    @ParameterizedTest
    @CsvSource({"GEOPACKAGE,23", "GEOPACKAGE,24", "POSTGIS,23", "POSTGIS,24"})
    void rollbackAfterClearingAndBeforeCommit(Backend backend, int version) throws Exception {
        db = SERVER.target(work.resolve("rollback.gpkg"), backend);
        var fixture = new ProfileFixtures(work, version);
        assertSchemaWithIdentityColumns(db, "Inventory", fixture.linkedModel("Inventory"), "--create-import-tabs");
        var live = fixture.linkedData("Inventory", "live");
        var control = fixture.linkedData("Inventory", "control");
        var next = fixture.linkedData("Inventory", "next");
        run(0, "--import", "--dataset", "live", "--importTid", "--importBid", live.toString());
        run(0, "--import", "--dataset", "control", "--importTid", "--importBid", control.toString());
        try (var sql = db.connect()) {
            execute(sql, "CREATE TABLE " + db.table("unrelated") + " (marker INTEGER)");
            execute(sql, "INSERT INTO " + db.table("unrelated") + " VALUES (42)");
        }
        var original = snapshot();
        if (db.postgis()) {
            try (var writer = db.connect()) {
                writer.setAutoCommit(false);
                execute(writer, "LOCK TABLE " + db.table("asset") + " IN ROW EXCLUSIVE MODE");
                assertTrue(run(1, "--import", "--deleteData", next.toString()).contains("Another writer"));
                writer.rollback();
            }
            assertEquals(original, snapshot());
        }
        var bad = Files.writeString(work.resolve("bad.xtf"), Files.readString(next) + "<unexpected/>");
        run(1, "--import", "--deleteData", "--dataset", "next", live + ";" + bad);
        assertEquals(original, snapshot());
        run(1, "--import", "--deleteData", "--dataset", "live", next.toString());
        run(1, "--import", "--deleteData", "--topics", "Inventory.Unknown", next.toString());
        run(1, "--replace", "--dataset", "live", "--baskets", "unknown", next.toString());
        run(1, "--delete", "--dataset", "live", "--baskets", "unknown");
        run(1, "--update", "--dataset", "live", live.toString());
        assertEquals(original, snapshot());

        String mark = "UPDATE " + db.table("unrelated") + " SET marker=0;";
        var pre = Files.writeString(work.resolve("pre.sql"), mark);
        var post = Files.writeString(work.resolve("post.sql"), mark + "\nDELETE FROM " + db.table("missing") + ";");
        for (String operation : List.of("--replace", "--update", "--delete")) {
            var args = new ArrayList<>(List.of(operation, "--dataset", "live", "--preScript", pre.toString(),
                    "--postScript", post.toString()));
            if (!operation.equals("--delete")) args.addAll(List.of("--importBid", "--importTid", live.toString()));
            assertTrue(run(1, args.toArray(String[]::new)).contains("SQL code"));
            assertEquals(original, snapshot());
        }

        String[] reset = {"--import", "--doSchemaImport", "--deleteData", "--dataset", "next",
                "--importBid", "--importTid", "--postScript", post.toString(), next.toString()};
        // Measure cancellation polls up to the second post-script statement, after all payload writes.
        var polls = new AtomicInteger();
        assertTrue(run(() -> { polls.incrementAndGet(); return false; }, 1, reset).contains("SQL code"));
        assertEquals(original, snapshot());
        var remaining = new AtomicInteger(polls.get());
        run(() -> remaining.decrementAndGet() == 0, 130, reset);
        assertEquals(original, snapshot());

        Files.writeString(post, "");
        run(0, reset);
        try (var sql = db.connect()) {
            assertEquals("42", scalar(sql, "SELECT marker FROM " + db.table("unrelated")));
            assertEquals("next", scalar(sql, "SELECT datasetname FROM " + db.table("t_ili2db_dataset")));
            assertEquals("next-asset", scalar(sql, "SELECT t_ili_tid FROM " + db.table("asset")));
            assertEquals("3", scalar(sql, "SELECT count(*) FROM " + db.table("t_ili2db_import_basket")));
        }
        run(0, "--update", "--dataset", "next", "--importBid", next.toString());
        run(0, "--delete", "--dataset", "next");
        run(1, "--delete", "--dataset", "next");
        run(0, "--import", "--dataset", "empty", "--baskets", "none", next.toString());
        run(0, "--delete", "--dataset", "empty");
    }

    private List<String> snapshot() throws Exception {
        var result = new ArrayList<String>();
        try (var sql = db.connect(); var stmt = sql.createStatement()) {
            for (var table : List.of("asset", "target", "note", "t_ili2db_dataset", "t_ili2db_basket",
                    "t_ili2db_import", "t_ili2db_import_basket", "t_ili2db_settings", "unrelated")) {
                result.add(table);
                try (var rows = stmt.executeQuery("SELECT * FROM " + db.table(table) + " ORDER BY 1")) {
                    while (rows.next()) {
                        for (int i = 1; i <= rows.getMetaData().getColumnCount(); i++) result.add(rows.getString(i));
                    }
                }
            }
        }
        return result;
    }

    @ParameterizedTest
    @CsvSource({"GEOPACKAGE,23", "GEOPACKAGE,24", "POSTGIS,23", "POSTGIS,24"})
    void resetRequiresCompleteModelCoverage(Backend backend, int version) throws Exception {
        db = SERVER.target(work.resolve("mixed.gpkg"), backend);
        var models = new MultiModelFixtures(work, version);
        models.schema(db);
        models.run(db, "import", "mixed", models.mixed);
        var tables = models.tables(db);
        var before = models.storedIds(db, tables, "mixed", "mixed", "warehouse");
        assertTrue(run(1, "--import", "--deleteData", "--models", models.warehouse,
                models.singleWarehouse.toString()).contains("complete schema model selection"));
        assertTrue(run(1, "--delete", "--dataset", "mixed", "--models", models.warehouse)
                .contains("basket outside the selected model"));
        assertEquals(before, models.storedIds(db, tables, "mixed", "mixed", "warehouse"));
        run(0, "--delete", "--dataset", "mixed");
        try (var sql = db.connect()) {
            assertEquals("0", scalar(sql, "SELECT count(*) FROM " + db.table("t_ili2db_dataset")));
        }
    }

    @ParameterizedTest
    @CsvSource({"GEOPACKAGE,23", "POSTGIS,23"})
    void sharedStructureTablePreservesObjectIds(Backend backend, int version) throws Exception {
        db = SERVER.target(work.resolve("shared.gpkg"), backend);
        var f = new ProfileFixtures(work, version);
        var source = f.source("Shared", """
                STRUCTURE Detail = Caption : TEXT*30; END Detail;
                CLASS Asset EXTENDS Detail = Items : LIST OF Detail; END Asset;
                """);
        var content = f.object("Shared", "Asset", "item", "<Caption>owner</Caption><Items>"
                + "<Shared.Data.Detail><Caption>before</Caption></Shared.Data.Detail>"
                + "<Shared.Data.Detail><Caption>second</Caption></Shared.Data.Detail></Items>");
        var data = f.data("Shared", "current", content);
        run(0, "--schemaimport", "--createBasketCol", "--createTidCol", source.toString());
        run(0, "--import", "--dataset", "current", "--importTid", "--importBid", data.toString());
        Files.writeString(data, Files.readString(data).replace(">before<", ">after<"));
        try (var sql = db.connect()) {
            String query = "SELECT t_id FROM " + db.table("detail") + " WHERE t_ili_tid='item'";
            var id = scalar(sql, query);
            assertNotNull(id);
            for (int i = 0; i < 2; i++) {
                run(0, "--update", "--dataset", "current", "--importTid", "--importBid", data.toString());
                assertEquals(id, scalar(sql, query));
                assertEquals("3", scalar(sql, "SELECT count(*) FROM " + db.table("detail")));
                assertEquals("2", scalar(sql, "SELECT count(DISTINCT caption) FROM " + db.table("detail")
                        + " WHERE t_ili_tid IS NULL AND caption IN ('after', 'second')"));
            }
        }
    }

    @ParameterizedTest
    @CsvSource({"GEOPACKAGE,23", "POSTGIS,23", "GEOPACKAGE,24", "POSTGIS,24"})
    void resetWithoutBasketColumn(Backend backend, int version) throws Exception {
        db = SERVER.target(work.resolve("flat.gpkg"), backend);
        var fixture = new ProfileFixtures(work, version);
        var source = fixture.source("Flat", "CLASS Entry = Label : TEXT*20; END Entry;");
        run(0, "--schemaimport", source.toString());
        for (var label : List.of("first", "second", "third")) {
            var input = fixture.data("Flat", label, fixture.object("Flat", "Entry", "e", "<Label>" + label + "</Label>"));
            run(0, "--import", "--deleteData", input.toString());
            try (var sql = db.connect()) {
                assertEquals(label, scalar(sql, "SELECT label FROM " + db.table("entry")));
            }
        }
    }

    @Test
    void combinedImportNeverClearsAnExistingUnmanagedTable() throws Exception {
        db = SERVER.target(work.resolve("collision.gpkg"), Backend.POSTGIS);
        var fixture = new ProfileFixtures(work, 23);
        fixture.source("Flat", "CLASS Entry = Label : TEXT*20; END Entry;");
        var input = fixture.data("Flat", "data", fixture.object("Flat", "Entry", "e", "<Label>new</Label>"));
        try (var sql = db.connect()) {
            execute(sql, "CREATE SCHEMA " + db.schema);
            execute(sql, "CREATE TABLE " + db.table("entry") + " (label TEXT)");
            execute(sql, "INSERT INTO " + db.table("entry") + " VALUES ('control')");
            var args = new ArrayList<>(db.referenceOptions());
            args.addAll(List.of("--import", "--doSchemaImport", "--deleteData", "--modeldir", work.toString(), input.toString()));
            var diagnostic = new StringWriter();
            assertEquals(1, Ili2dbCli.run(DatabaseCommand.Profile.ILI2PG, args.toArray(String[]::new),
                    new PrintWriter(diagnostic), CancellationToken.none()), diagnostic::toString);
            assertTrue(diagnostic.toString().contains("Nonempty schema without ili2db SETTINGS"), diagnostic::toString);
            assertEquals("control", scalar(sql, "SELECT label FROM " + db.table("entry")));
            assertEquals("1", scalar(sql, "SELECT count(*) FROM information_schema.tables WHERE table_schema='" + db.schema + "'"));
        }
    }
}
