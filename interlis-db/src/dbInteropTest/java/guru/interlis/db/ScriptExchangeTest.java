package guru.interlis.db;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

import static guru.interlis.db.DbTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;

/** The same command lines, working directory and local configuration for both ZIPs. */
final class ScriptExchangeTest extends DistributionJob {
    private static final PostgisTestServer SERVER = new PostgisTestServer();
    @AfterAll static void close() { SERVER.close(); }
    ScriptExchangeTest() { super(SERVER); }

    @Test void geoPackage() throws Exception { exchange(false); }
    @Test void postgis() throws Exception { exchange(true); }

    private boolean omitSchema;

    @Override List<String> connectionOptions() {
        var args = new ArrayList<>(super.connectionOptions());
        if (omitSchema) {
            int index = args.indexOf("--dbschema");
            args.subList(index, index + 2).clear();
        }
        return args;
    }

    @Test void currentSchema() throws Exception {
        setup(true, "searchpath", "Simple23.ili", "Simple23a.xtf");
        omitSchema = true;
        try (var sql = db.connect()) {
            assertEquals("public", scalar(sql, "SELECT current_schema()"));
            run(false, 0, "--schemaimport", "--createTidCol", "--createBasketCol", "Simple23.ili");
            run(true, 0, "--import", "--importTid", "--importBid", "Simple23a.xtf");
            assertEquals("gugus", scalar(sql, "SELECT attr1 FROM public.classa1 WHERE t_ili_tid='o1'"));
            run(false, 0, "--export", "--models", "Simple23", "--exportTid", "public.xtf");
            assertTrue(Files.readString(work.resolve("public.xtf")).contains("gugus"));
            // The default search path starts with "$user". Create that namespace in this private container.
            String local = Database.quote(db.user);
            execute(sql, "CREATE SCHEMA " + local);
            assertEquals(db.user, scalar(sql, "SELECT current_schema()"));
            run(false, 0, "--schemaimport", "--createTidCol", "--createBasketCol", "Simple23.ili");
            run(false, 0, "--import", "--importTid", "--importBid", "Simple23a.xtf");
            assertEquals("gugus", scalar(sql, "SELECT attr1 FROM " + local + ".classa1 WHERE t_ili_tid='o1'"));
            assertEquals("1", scalar(sql, "SELECT count(*) FROM public.classa1"));
        }
    }

    @Test void explicitIdSpelling() throws Exception {
        setup(false, "caseid", "Simple23.ili", "Enum23b.ili");
        for (String name : List.of("T_ID", "t_id")) {
            for (boolean creator : List.of(true, false)) {
                db = db.peer("caseid" + sequence);
                run(creator, 0, "--schemaimport", "--t_id_Name", name, "Simple23.ili");
                run(!creator, 0, "--schemaimport", "Enum23b.ili");
                try (var sql = db.connect()) {
                    for (String table : List.of("classa1", "enum23btesta_classa1")) {
                        assertEquals(name, scalar(sql, "SELECT name FROM pragma_table_info('" + table + "') WHERE pk=1"));
                    }
                }
            }
        }
    }

    private void exchange(boolean pg) throws Exception {
        setup(pg, "scripts", "Simple23.ili", "Simple23a.xtf");
        Files.writeString(work.resolve("settings.ini"), "[ch.ehi.ili2db]\ncreateTidCol=false\ncreateBasketCol=true\n");
        Files.writeString(work.resolve("valid.ini"), "[\"Simple23.TestA.ClassA1.attr1\"]\nmultiplicity=\"off\"\n");
        Files.writeString(work.resolve("jdbc.properties"), pg ? "ApplicationName=script-test\n" : "busy_timeout=7500\n");
        for (boolean creator : List.of(true, false)) {
            db = db.peer("job" + sequence);
            // ili2db retains enabled switches even when followed by an explicit false.
            // Request the resulting settings once in the CLI 2 fixture.
            if (!creator) run(false, 0, "--schemaimport", "--dbparams", "jdbc.properties", "--metaConfig", "settings.ini",
                    "--createTidCol", "--noSmartMapping", "--smart1Inheritance", "--coalesceJson", "--expandStruct",
                    "--createUnique", "Simple23.ili");
            else run(true, 0, "--schemaimport", "--dbparams", "jdbc.properties", "--metaConfig", "settings.ini",
                    "--createTidCol", "--createTidCol=false", "--noSmartMapping", "--smart1Inheritance",
                    "--smart1Inheritance", "--coalesceJson", "--coalesceJson=false", "--expandStruct",
                    "--expandStruct=false", "--createUnique", "--createUnique=false", "Simple23.ili");
            try (var sql = db.connect()) {
                String settings = db.table("t_ili2db_settings");
                assertEquals("coalesce", scalar(sql, "SELECT setting FROM " + settings + " WHERE tag='ch.ehi.ili2db.jsonTrafo'"));
                assertEquals("expand", scalar(sql, "SELECT setting FROM " + settings + " WHERE tag='ch.ehi.ili2db.structTrafo'"));
            }
            String text = "import" + sequence + ".log";
            String log = "log" + sequence + ".xtf";
            String err = run(!creator, 0, "--import", "--dbparams", "jdbc.properties", "--importBid", "--importTid",
                    "--validConfig", "valid.ini", "--disableValidation=false", "--log", text, "--xtflog", log, "Simple23a.xtf");
            assertTrue(err.contains("...import done"), err);
            for (String path : List.of(text, log)) assertTrue(Files.readString(work.resolve(path)).contains("...import done"));
            for (boolean reader : List.of(true, false)) {
                String ini = "out" + sequence + ".ini";
                run(reader, 0, "--exportMetaConfig", "--models", "Simple23", "--dbparams", "jdbc.properties",
                        "--validConfig", "valid.ini", "--metaConfig", ini);
                var config = Files.readAllLines(work.resolve(ini));
                assertTrue(config.containsAll(List.of("createBasketCol=true", "createTidCol=true",
                        "org.interlis2.validator.config=\"valid.ini\"")), config.toString());
                var saved = db;
                db = db.peer("replay" + sequence);
                run(!reader, 0, "--schemaimport", "--createTidCol", "--createBasketCol", "Simple23.ili");
                run(!reader, 0, "--import", "--metaConfig", ini, "--disableValidation=false", "Simple23a.xtf");
                try (var sql = db.connect()) {
                    assertEquals("gugus", scalar(sql, "SELECT attr1 FROM " + db.table("classa1")));
                }
                db = saved;
                String out = "out" + sequence + ".xtf";
                if (reader) run(true, 0, "--export", "--models", "Simple23", "--exportTid", "--exportTid=false", "--exportTid", out);
                else run(false, 0, "--export", "--models", "Simple23", "--exportTid", out);
                var basket = children(readDataSection(work.resolve(out), 23)).getFirst();
                var item = children(basket).getFirst();
                assertEquals("o1", id(item, 23, "tid"));
                assertEquals("gugus", text(item, "attr1"));
            }
            String before = Files.readString(work.resolve("valid.ini"));
            run(false, 2, "--exportMetaConfig", "--models", "Simple23", "--validConfig", "valid.ini", "--metaConfig", "valid.ini");
            assertEquals(before, Files.readString(work.resolve("valid.ini")));
        }
    }
}
