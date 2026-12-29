package guru.interlis.db;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static guru.interlis.db.DbTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;

/** Schema operations on populated databases, including return to the other distribution. */
final class SchemaExchangeDistributionInteropTest {
    private static final PostgisTestServer SERVER = new PostgisTestServer();
    @AfterAll static void close() { SERVER.close(); }

    @TempDir Path work;
    private TestDatabase db;
    private String name;
    private int sequence;

    private void setup(boolean pg, String scope, String... files) throws Exception {
        db = new TestDatabase(work, pg ? SERVER.container() : null, scope, scope);
        name = (pg ? "ili2pg" : "ili2gpkg") + "-" + System.getProperty("ili2db.reference.version");
        for (var dist : List.of("reference", "replacement")) DistributionInteropTest.unpack(work, name, dist);
        for (var file : files) {
            String prefix = file.startsWith("Places.") ? "/" : "/ili2db-5.5.2/";
            try (var input = getClass().getResourceAsStream(prefix + file)) {
                Files.copy(java.util.Objects.requireNonNull(input, file), work.resolve(file));
            }
        }
    }

    private String run(boolean original, int expected, String... args) throws Exception {
        var dist = original ? "reference" : "replacement";
        var command = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-XX:TieredStopAtLevel=1", "--enable-native-access=ALL-UNNAMED", "-Duser.home=" + work,
                "-jar", dist + "/" + name + ".jar", "--modeldir", ".;%ILI_FROM_DB"));
        command.addAll(db.referenceOptions());
        command.addAll(List.of(args));
        var log = work.resolve(++sequence + ".log");
        int code = SchemaReplayTest.launch(work, log, command);
        var text = logText(log, db.password);
        assertEquals(expected, code, () -> dist + " " + List.of(args) + " " + text);
        return text;
    }

    private DbSchemaCatalog catalog() throws Exception {
        try (var sql = db.connect()) { return DbSchemaCatalog.physical(sql, db.postgis(), db.schema()); }
    }

    private String bern() throws Exception {
        try (var sql = db.connect()) {
            return scalar(sql, "SELECT t_id FROM " + db.table("site") + " WHERE label='Bern'");
        }
    }

    @Test void extendGeoPackage() throws Exception { extend(false); }
    @Test void extendPostgis() throws Exception { extend(true); }
    private void extend(boolean pg) throws Exception {
        setup(pg, "extend", "Places.ili", "Places.xtf", "Simple23.ili", "Simple23a.xtf");
        // Unmanaged targets must not be adopted.
        try (var sql = db.connect()) {
            if (pg) execute(sql, "CREATE SCHEMA " + db.schema());
            else execute(sql, "PRAGMA application_id=0x47504B47");
            execute(sql, "CREATE TABLE " + db.table("foreign_data") + " (n INTEGER)");
            execute(sql, "INSERT INTO " + db.table("foreign_data") + " VALUES (9)");
        }
        run(false, 1, "--schemaimport", "Simple23.ili");
        try (var sql = db.connect()) {
            assertEquals("9", scalar(sql, "SELECT n FROM " + db.table("foreign_data")));
            assertThrows(java.sql.SQLException.class, () -> scalar(sql, "SELECT count(*) FROM " + db.table("t_ili2db_model")));
        }

        var places = work.resolve("Places.ili");
        var source = Files.readString(places);
        Files.writeString(work.resolve("bad.xtf"), Files.readString(work.resolve("Simple23a.xtf"))
                .replace("</DATASECTION>", "<bad></DATASECTION>"));
        for (boolean original : List.of(true, false)) {
            for (boolean combined : List.of(false, true)) {
                db = db.peer("job" + original + combined);
                run(original, 0, "--schemaimport", "--defaultSrsCode", "2056", "Places.ili");
                run(original, 0, "--import", "--models", "Places", "Places.xtf");
                var id = bern();
                var before = catalog();
                run(!original, 0, "--schemaimport", "--defaultSrsCode", "2056", "Places.ili");
                if (original) {
                    before.assertSameAs(catalog());
                    Files.writeString(places, source.replace("TEXT*32", "TEXT*33"));
                    assertTrue(run(false, 1, "--schemaimport", "Places.ili").contains("source differs"));
                    Files.writeString(places, source);
                    assertTrue(run(false, 1, "--schemaimport", "--defaultSrsCode", "21781", "Simple23.ili")
                            .contains("SETTINGS"));
                    run(false, 1, "--import", "--doSchemaImport", "--models", "Simple23", "--defaultSrsCode", "2056", "bad.xtf");
                    before.assertSameAs(catalog());
                    assertEquals(id, bern());
                }
                if (combined) {
                    run(!original, 0, "--import", "--doSchemaImport", "--models", "Simple23", "--defaultSrsCode",
                            "2056", "Simple23a.xtf");
                } else {
                    run(!original, 0, "--schemaimport", "--defaultSrsCode", "2056", "Simple23.ili");
                    run(original, 0, "--import", "--models", "Simple23", "Simple23a.xtf");
                }
                assertEquals(id, bern());
                try (var sql = db.connect()) {
                    assertEquals("gugus", scalar(sql, "SELECT attr1 FROM " + db.table("classa1")));
                }
                for (var model : List.of("Places", "Simple23")) {
                    String out = "out" + sequence + ".xtf";
                    run(original, 0, "--export", "--models", model, out);
                    assertTrue(Files.readString(work.resolve(out)).contains(model.equals("Places") ? "Bern" : "gugus"));
                }
            }
        }
    }

    @Test void combined24GeoPackage() throws Exception { combined24(false); }
    @Test void combined24Postgis() throws Exception { combined24(true); }

    private void combined24(boolean pg) throws Exception {
        setup(pg, "addition");
        var fixture = new ProfileFixtures(work, 24);
        fixture.source("Base24", "CLASS Record = Name : TEXT*10; END Record;");
        fixture.source("Addition24", "CLASS Reading = Amount : MANDATORY 0 .. 100; END Reading;");
        fixture.data("Addition24", "reading", fixture.object("Addition24", "Reading", "t1", "<Amount>42</Amount>"));
        run(true, 0, "--schemaimport", "--createTidCol", "--createBasketCol", "Base24.ili");
        run(false, 0, "--import", "--doSchemaImport", "--models", "Base24;Addition24",
                "--importTid", "--importBid", "reading.xtf");
        run(true, 0, "--export", "--exportTid", "--models", "Addition24", "back.xtf");
        String out = Files.readString(work.resolve("back.xtf"));
        for (var token : List.of("reading-basket", "t1", ">42<")) assertTrue(out.contains(token), out);
    }
}
