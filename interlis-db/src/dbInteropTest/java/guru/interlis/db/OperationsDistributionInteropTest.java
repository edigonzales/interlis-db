package guru.interlis.db;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static guru.interlis.db.DbTestSupport.scalar;
import static org.junit.jupiter.api.Assertions.*;

final class OperationsDistributionInteropTest extends DistributionJob {
    private static final PostgisTestServer SERVER = new PostgisTestServer();
    private static final PostgisTestServer REPLAY = new PostgisTestServer();
    @AfterAll static void close() { REPLAY.close(); SERVER.close(); }
    OperationsDistributionInteropTest() { super(SERVER); }

    @Test void geoPackage() throws Exception { jobs(false); }
    @Test void postgis() throws Exception { jobs(true); }

    private void jobs(boolean pg) throws Exception {
        setup(pg, "jobs", "Places.ili", "Places.xtf", "Simple23.ili", "Simple23a.xtf", "ExtRef23.ili",
                "ExtRef23-metaForward.ini", "ExtRef23-ilidata.xml", "ExtRef23base.xtf", "ExtRef23forward.xtf", "ExtRef23a.xtf");
        scripts(pg);
        attachments();
        configuration();
        if (!pg) bounds();
    }

    private void scripts(boolean pg) throws Exception {
        db = db.peer("scripts");
        var create = work.resolve("create.sql");
        var drop = work.resolve("drop.sql");
        Files.writeString(drop, "keep");
        var args = new String[]{"--schemaimport", "--defaultSrsCode", "2056", "--createGeomIdx",
                "--createscript", "create.sql", "--dropscript", "drop.sql", "--log", "schema.log", "Places.ili"};
        run(false, 3, args);
        assertEquals("keep", Files.readString(drop));
        assertFalse(Files.exists(create));
        Files.delete(drop);
        Files.writeString(work.resolve("abort.sql"), "UPDATE nonexistent_table SET value=0;\n");
        run(false, 3, "--schemaimport", "--defaultSrsCode", "2056", "--createscript", "create.sql",
                "--dropscript", "drop.sql", "--postScript", "abort.sql", "Places.ili");
        assertFalse(Files.exists(create));
        assertFalse(Files.exists(drop));
        var log = run(false, 0, args);
        assertTrue(log.contains("...schemaimport done"), log);
        assertTrue(Files.readString(work.resolve("schema.log")).contains("...schemaimport done"));
        String install = Files.readString(create);
        String remove = Files.readString(drop);
        assertTrue(install.contains("MODEL Places"));
        assertFalse(remove.toLowerCase().contains("cascade"));
        assertFalse(remove.contains("DROP SCHEMA"));
        if (pg) assertFalse(install.contains(db.password));
        var second = Files.createDirectory(work.resolve("second"));
        db = new TestDatabase(second, pg ? REPLAY.container() : null, "scripts", "jobs");
        try (var sql = db.connect(); var statement = sql.createStatement()) {
            if (pg) statement.execute(install);
            else statement.executeUpdate(install);
            statement.execute("CREATE TABLE " + db.table("unrelated") + " (n int)");
            statement.execute("INSERT INTO " + db.table("unrelated") + " VALUES (42)");
        }
        run(true, 0, "--import", "--models", "Places", "Places.xtf");
        for (boolean ref : List.of(true, false)) {
            String out = "places" + sequence + ".xtf";
            run(ref, 0, "--export", "--models", "Places", out);
            assertTrue(Files.readString(work.resolve(out)).contains("Bern"));
        }
        try (var sql = db.connect(); var statement = sql.createStatement()) {
            if (pg) statement.execute(remove);
            else statement.executeUpdate(remove);
            assertEquals("42", scalar(sql, "SELECT n FROM " + db.table("unrelated")));
            assertEquals("0", scalar(sql, pg
                    ? "SELECT count(*) FROM information_schema.tables WHERE table_schema='" + db.schema() + "' AND table_name<>'unrelated'"
                    : "SELECT count(*) FROM sqlite_master WHERE name LIKE 'rtree_%' OR name LIKE 'T_ILI2DB_%' OR name='site'"));
            if (!pg) assertEquals("0", scalar(sql, "SELECT count(*) FROM gpkg_contents"));
        }
        db = new TestDatabase(work, pg ? SERVER.container() : null, "orig", "jobs");
        run(true, 0, "--schemaimport", "--defaultSrsCode", "2056", "--createscript", "orig.sql",
                "--dropscript", "remove.sql", "Places.ili");
        assertTrue(Files.readString(work.resolve("orig.sql")).toUpperCase().contains("CREATE TABLE"));
        assertTrue(Files.readString(work.resolve("remove.sql")).toUpperCase().contains("DROP TABLE"));
    }

    private void attachments() throws Exception {
        String transfer = Files.readString(work.resolve("Simple23a.xtf"));
        zip("data.zip", transfer, "info/file.txt");
        zip("outside.zip", transfer, "../other");
        zip("broken.zip", transfer.replace("gugus", "x".repeat(61)), "info/file.txt");
        for (boolean ref : List.of(true, false)) {
            db = db.peer("att" + ref);
            run(ref, 0, "--schemaimport", "--createBasketCol", "--createTidCol", "--models", "Simple23", "Simple23.ili");
            String base = "attachments" + ref;
            Path root = work.resolve(base);
            if (!ref) {
                run(false, 1, "--import", "--attachmentsPath", base, "outside.zip");
                assertFalse(Files.exists(work.resolve("other")));
                run(false, 1, "--import", "--attachmentsPath", base, "broken.zip");
                assertFalse(Files.exists(root));
                Files.writeString(root, "preserve");
                assertTrue(run(false, 3, "--import", "--attachmentsPath", base, "--log", "failure.log", "data.zip")
                        .contains("...import failed"));
                assertTrue(Files.readString(work.resolve("failure.log")).contains("Error:"));
                assertEquals("preserve", Files.readString(root));
                Files.delete(root);
                try (var sql = db.connect()) {
                    for (String table : List.of("t_ili2db_basket", "classa1")) {
                        assertEquals("0", scalar(sql, "SELECT count(*) FROM " + db.table(table)));
                    }
                }
            }
            assertTrue(run(ref, 0, "--import", "--attachmentsPath", base, "--importTid", "--importBid", "data.zip")
                    .contains("...import done"));
            try (var sql = db.connect()) {
                var key = scalar(sql, "SELECT attachmentKey FROM " + db.table("t_ili2db_basket"));
                assertEquals("Simple23a.xtf-" + scalar(sql, "SELECT t_id FROM " + db.table("t_ili2db_basket")), key);
                assertEquals("Bern", Files.readString(root.resolve(key).resolve("info/file.txt")));
                assertFalse(Files.exists(root.resolve(key).resolve("Simple23a.xtf")));
            }
        }
    }

    private void zip(String name, String transfer, String entry) throws Exception {
        try (var zip = new ZipOutputStream(Files.newOutputStream(work.resolve(name)))) {
            zip.putNextEntry(new ZipEntry("Simple23a.xtf"));
            zip.write(transfer.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            zip.putNextEntry(new ZipEntry(entry));
            zip.write("Bern".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
    }

    private void configuration() throws Exception {
        var catalog = Files.readString(work.resolve("ExtRef23-ilidata.xml"));
        Files.writeString(work.resolve("ilidata.xml"), catalog);
        var fallback = Files.createDirectory(work.resolve("fallback"));
        Files.writeString(fallback.resolve("ilidata.xml"), catalog.replace("ExtRef23base.xtf", "unavailable.xtf"));
        search = List.of(".", "fallback", "%ILI_FROM_DB");
        var delivery = Files.readString(work.resolve("ExtRef23a.xtf"));
        Files.writeString(work.resolve("missing.xtf"), delivery.replace("2f1774b2", "11111111"));
        Files.writeString(work.resolve("invalid.xtf"), delivery.replace("<attrA2>test</attrA2>", ""));
        Files.writeString(work.resolve("ExtRef23-valid.ini"), "[ExtRef23.TestA.ClassA2.attrA2]\nmultiplicity=off\n");
        String rules = "ilidata:70340b5a-248c-4216-86e4-32e6a540d629";
        for (boolean ref : List.of(true, false)) {
            db = db.peer("config" + ref);
            run(ref, 0, "--schemaimport", "--createBasketCol", "--sqlEnableNull", "--models", "ExtRef23", "ExtRef23.ili");
            String ini = "settings" + ref + ".ini";
            run(!ref, 0, "--exportMetaConfig", "--models", "ExtRef23", "--metaConfig", ini);
            String exported = Files.readString(work.resolve(ini));
            assertTrue(exported.contains("disableValidation=true"));
            String references = Files.readAllLines(work.resolve("ExtRef23-metaForward.ini")).get(1);
            Files.writeString(work.resolve(ini), exported.replace("[CONFIGURATION]", "[CONFIGURATION]\n" + references)
                    .replace("[ch.ehi.ili2db]", "[ch.ehi.ili2db]\nidSeqMin=101\nidSeqMax=500"));
            run(ref, 1, "--import", "--metaConfig", "ExtRef23-metaForward.ini", "missing.xtf");
            run(ref, 1, "--import", "--metaConfig", ini, "--disableValidation=false", "invalid.xtf");
            try (var sql = db.connect()) {
                assertEquals("0", scalar(sql, "SELECT count(*) FROM " + db.table("classa1")));
            }
            var log = run(ref, 0, "--import", "--metaConfig", ini, "invalid.xtf");
            if (!ref) assertTrue(log.contains("Validation disabled by job profile"), log);
            try (var sql = db.connect()) {
                assertEquals("3", scalar(sql, "SELECT count(*) FROM " + db.table("classa1")));
                assertEquals("1", scalar(sql, "SELECT count(*) FROM " + db.table("classa2") + " WHERE attra2 IS NULL"));
            }
            db = db.peer("rules" + ref);
            run(!ref, 0, "--schemaimport", "--createBasketCol", "--sqlEnableNull", "--models", "ExtRef23", "ExtRef23.ili");
            run(ref, 0, "--import", "--metaConfig", "ExtRef23-metaForward.ini", "--validConfig", rules, "invalid.xtf");
            try (var sql = db.connect()) {
                assertEquals("2", scalar(sql, "SELECT count(*) FROM " + db.table("classa1") + " x JOIN "
                        + db.table("classa1") + " y ON x.a=y.t_id"));
            }
        }
    }

    private void bounds() throws Exception {
        for (boolean ref : List.of(true, false)) {
            db = db.peer("bounds" + ref);
            for (String bad : List.of("abc", "9223372036854775808")) {
                run(ref, ref ? 1 : 2, "--schemaimport", "--idSeqMin", bad, "Simple23.ili");
                assertFalse(Files.exists(db.file));
            }
            String script = "combined" + ref + ".sql";
            run(ref, 0, "--import", "--doSchemaImport", "--models", "Simple23", "--createscript", script,
                    "--idSeqMin", "99", "--idSeqMax", "-1", "Simple23a.xtf");
            assertTrue(Files.readString(work.resolve(script)).toUpperCase().contains("CREATE TABLE"));
            assertFalse(Files.readString(work.resolve(script)).contains("gugus"));
            try (var sql = db.connect()) {
                assertTrue(Long.parseLong(scalar(sql, "SELECT t_id FROM " + db.table("classa1"))) < 99);
            }
        }
    }
}
