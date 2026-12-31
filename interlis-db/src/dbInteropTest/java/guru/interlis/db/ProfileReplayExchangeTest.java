package guru.interlis.db;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.util.List;

import static guru.interlis.db.DbTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;

final class ProfileReplayExchangeTest extends DistributionJob {
    private static final PostgisTestServer SERVER = new PostgisTestServer();
    ProfileReplayExchangeTest() { super(SERVER); }
    @AfterAll static void close() { SERVER.close(); }

    @Test void geoPackage() throws Exception { exercise(false); }
    @Test void postgis() throws Exception { exercise(true); }

    @Test void mixedMappingGeoPackage() throws Exception { mixedMapping(false); }
    @Test void mixedMappingPostgis() throws Exception { mixedMapping(true); }

    private void mixedMapping(boolean pg) throws Exception {
        setup(pg, "mixed", "Assoc1.ili", "Assoc1a.xtf");
        var direct = db;
        createMixedSchema(false);
        var expected = catalog();
        for (boolean original : List.of(false, true)) {
            if (original) {
                db = direct.peer("reference");
                createMixedSchema(true);
                // 5.5.2 varies the column order of composite metadata keys, even across identical jobs.
                try (var own = direct.connect(); var reference = db.connect()) {
                    DbSchemaCatalog.read(own, pg, direct.schema()).assertSameAs(DbSchemaCatalog.read(reference, pg, db.schema()));
                }
                run(true, 0, "--exportMetaConfig", "--models", "Assoc1", "--metaConfig", "legacy.ini");
            }
            String ini = original ? "corrected.ini" : "own.ini";
            run(false, 0, "--exportMetaConfig", "--models", "Assoc1", "--metaConfig", ini);
            var lines = Files.readAllLines(work.resolve(ini));
            assertTrue(lines.containsAll(List.of("noSmartMapping=true", "coalesceJson=true", "expandStruct=true")));
            db = db.peer("replay" + sequence);
            run(false, 0, "--schemaimport", "--metaConfig", ini, "Assoc1.ili");
            expected.assertSameAs(catalog());
            run(original, 0, "--import", "--models", "Assoc1", "--importTid", "--importBid", "Assoc1a.xtf");
            try (var sql = db.connect()) {
                assertEquals("a1b", scalar(sql, "SELECT a.t_ili_tid FROM " + db.table("classa1")
                        + " a JOIN " + db.table("classa1b") + " b ON a.t_id=b.t_id"));
            }
            String out = sequence + ".xtf";
            run(!original, 0, "--export", "--models", "Assoc1", "--exportTid", out);
            assertTrue(Files.readString(work.resolve(out)).contains("TID=\"a1b\""));
        }
        // A 5.5.2 reader or an old export still loses the newClass strategy. Do not guess missing switches.
        db = direct.peer("oldreader");
        run(true, 0, "--schemaimport", "--metaConfig", "corrected.ini", "Assoc1.ili");
        var oldReader = catalog().relations();
        db = direct.peer("oldprofile");
        run(false, 0, "--schemaimport", "--metaConfig", "legacy.ini", "Assoc1.ili");
        var oldProfile = catalog().relations();
        assertTrue(oldProfile.get("trafo").contains(List.of("Assoc1.Test.ClassA1b", "ch.ehi.ili2db.inheritance", "superClass")));
        for (String relation : List.of("columns", "trafo", "attrname", "classname", "inheritance")) {
            assertEquals(oldReader.get(relation), oldProfile.get(relation), relation);
        }
    }

    private void createMixedSchema(boolean original) throws Exception {
        run(original, 0, new ToolCall(
                List.of("--schemaimport", "--noSmartMapping", "--coalesceJson", "--expandStruct",
                        "--createBasketCol", "--createTidCol", "Assoc1.ili"),
                List.of("--schemaimport", "--models", "Assoc1", "--createBasketCol", "--createTidCol", "--noSmartMapping",
                        "--coalesceJson", "--expandStruct", "Assoc1.ili")));
    }

    private void exercise(boolean pg) throws Exception {
        setup(pg, "replay", "Simple23.ili", "Simple23a.xtf");
        for (boolean original : List.of(true, false)) {
            db = db.peer("seed" + sequence);
            run(original, 0, "--schemaimport", "--createTidCol", "--createBasketCol", "Simple23.ili");
            String ini = sequence + ".ini";
            run(original, 0, "--exportMetaConfig", "--models", "Simple23", "--metaConfig", ini);
            assertTrue(Files.readString(work.resolve(ini)).contains("disableValidation=true"));
            db = db.peer("read" + sequence);
            run(!original, 0, "--schemaimport", "--metaConfig", ini, "Simple23.ili");
            String log = run(!original, 0, "--import", "--importTid", "--importBid", "--dataset", "main",
                    "--metaConfig", ini, "Simple23a.xtf");
            if (original) assertTrue(log.contains("Validation disabled by job profile"), log);
            String file = sequence + ".xtf";
            log = run(!original, 0, "--export", "--exportTid", "--models", "Simple23", "--metaConfig", ini, file);
            if (original) assertTrue(log.contains("Validation disabled by job profile"), log);
            String xml = Files.readString(work.resolve(file));
            assertTrue(xml.contains("TID=\"o1\"") && xml.contains(">gugus<"), xml);
            run(original, 0, "--export", "--models", "Simple23", "--exportTid", "back.xtf");
            String back = Files.readString(work.resolve("back.xtf"));
            assertTrue(back.contains("TID=\"o1\"") && back.contains(">gugus<"), back);
            log = run(!original, 0, "--validate", "--models", "Simple23", "--metaConfig", ini);
            if (original) assertTrue(log.contains("ignores disableValidation=true"), log);
            run(!original, 0, "--validate", "--models", "Simple23", "--disableValidation=false");
            if (!pg) invalidText(ini, file);
        }
    }

    private void invalidText(String ini, String file) throws Exception {
        String tooLong = "x".repeat(61);
        try (var sql = db.connect()) {
            execute(sql, "UPDATE " + db.table("classa1") + " SET attr1='" + tooLong + "'");
        }
        run(true, 0, "--validate", "--models", "Simple23", "--metaConfig", ini);
        String error = run(false, 1, "--validate", "--models", "Simple23", "--metaConfig", ini);
        assertTrue(error.contains("ignores disableValidation=true") && error.contains("Validation failed"), error);
        for (boolean reader : List.of(true, false)) {
            run(reader, 1, "--validate", "--models", "Simple23", "--metaConfig", ini, "--disableValidation=false");
        }
        String previous = Files.readString(work.resolve(file));
        error = run(false, 1, "--export", "--models", "Simple23", "--metaConfig", ini, "--disableValidation=false", file);
        assertTrue(error.contains("Validation failed") && !error.contains("Validation disabled by job profile"), error);
        assertEquals(previous, Files.readString(work.resolve(file)));
        String log = run(false, 0, "--export", "--models", "Simple23", "--metaConfig", ini, file);
        assertTrue(log.contains("Validation disabled by job profile"), log);
        assertTrue(Files.readString(work.resolve(file)).contains(tooLong));
    }
}
