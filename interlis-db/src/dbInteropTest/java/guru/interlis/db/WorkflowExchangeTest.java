package guru.interlis.db;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static guru.interlis.db.DbTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;

/** Synthetic recurring jobs, with a switch back to the first installation. */
final class WorkflowExchangeTest extends DistributionJob {
    private static final PostgisTestServer SERVER = new PostgisTestServer();
    WorkflowExchangeTest() { super(SERVER); }
    @AfterAll static void close() { SERVER.close(); }
    @Test void geoPackage() throws Exception { exercise(false); }
    @Test void postgis() throws Exception { exercise(true); }

    private void exercise(boolean pg) throws Exception {
        setup(pg, "jobs", "ExtRef23.ili", "ExtRef23base.xtf", "ExtRef23a.xtf", "Simple23.ili", "Simple23a.xtf",
                "Enum23b.ili", "Enum23b.xtf");
        Files.writeString(work.resolve("job.ini"), "[ch.ehi.ili2db]\ncreateTidCol=true\ncreateBasketCol=true\n");
        for (boolean original : List.of(true, false)) {
            extend(original);
            retry(original);
            references(original);
        }
    }

    private void extend(boolean original) throws Exception {
        db = db.peer("extended" + sequence);
        run(original, 0, "--schemaimport", "--createTidCol", "--createBasketCol", "Simple23.ili");
        run(original, 0, "--import", "--dataset", "first", "--importTid", "--importBid", "Simple23a.xtf");
        String query = "SELECT t_id||':'||t_basket||':'||attr1 FROM " + db.table("classa1") + " WHERE t_ili_tid='o1'";
        String before;
        try (var sql = db.connect()) { before = scalar(sql, query); }
        assertTrue(before.endsWith(":gugus"));
        Files.writeString(work.resolve("enum.xtf"), Files.readString(work.resolve("Enum23b.xtf"))
                .replace("BID=\"b1\"", "BID=\"b2\""));
        run(!original, 0, "--schemaimport", "Enum23b.ili");
        run(!original, 0, "--import", "--dataset", "second", "--importBid", "--importTid", "enum.xtf");
        try (var sql = db.connect()) { assertEquals(before, scalar(sql, query)); }
        run(original, 0, "--export", "--exportTid", "--models", "Simple23;Enum23b", "extended.xtf");
        String xml = Files.readString(work.resolve("extended.xtf"));
        assertTrue(xml.contains("gugus") && xml.contains("Test2.Test2a"), xml);
    }

    private void retry(boolean original) throws Exception {
        db = db.peer("retry" + sequence);
        run(original, 0, "--schemaimport", "--metaConfig", "job.ini", "Simple23.ili");
        String xml = Files.readString(work.resolve("Simple23a.xtf"));
        var schemaBefore = catalog();
        var rowsBefore = rowCounts();
        String[] args = {"--import", "--metaConfig", "job.ini", "--log", "job.log", "--xtflog", "job.xtf",
                "--importBid", "--importTid", "--dataset", "main", "job.zip"};
        for (boolean valid : List.of(false, true)) {
            try (var zip = new ZipOutputStream(Files.newOutputStream(work.resolve("job.zip")))) {
                zip.putNextEntry(new ZipEntry("Simple23a.xtf"));
                zip.write((valid ? xml : xml.replace("gugus", "x".repeat(61))).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            }
            if (valid && original) {
                Files.writeString(work.resolve("fail.sql"), "UPDATE missing_table SET n=1;\n");
                assertTrue(run(false, 3, "--import", "--metaConfig", "job.ini", "--postScript", "fail.sql",
                        "--importTid", "--importBid", "--dataset", "main", "job.zip").contains("SQL code"));
                assertEquals(rowsBefore, rowCounts());
                schemaBefore.assertSameAs(catalog());
            }
            run(!original, valid ? 0 : 1, args);
            if (!valid) {
                assertEquals(rowsBefore, rowCounts());
                schemaBefore.assertSameAs(catalog());
            }
            String message = valid ? "...import done" : "...import failed";
            assertTrue(Files.readString(work.resolve("job.log")).contains(message));
            var log = children(readDataSection(work.resolve("job.xtf"), 23)).getFirst();
            assertTrue(children(log).stream().anyMatch(e -> message.equals(text(e, "Message"))));
            try (var sql = db.connect()) {
                for (String table : List.of("classa1", "t_ili2db_dataset", "t_ili2db_basket")) {
                    assertEquals(valid ? "1" : "0", scalar(sql, "SELECT count(*) FROM " + db.table(table)));
                }
            }
        }
        run(original, 0, "--export", "--exportTid", "--models", "Simple23", "result.xtf");
        var basket = children(readDataSection(work.resolve("result.xtf"), 23)).getFirst();
        assertEquals("b1", id(basket, 23, "bid"));
        assertEquals("o1", id(children(basket).getFirst(), 23, "tid"));
        assertEquals("gugus", text(children(basket).getFirst(), "attr1"));
    }

    private void references(boolean original) throws Exception {
        db = db.peer("refs" + sequence);
        run(original, 0, "--schemaimport", "--createBasketCol", "ExtRef23.ili");
        run(original, 0, "--import", "--dataset", "base", "ExtRef23base.xtf");
        run(original, 0, "--import", "--dataset", "dependent", "ExtRef23a.xtf");
        String key = link();
        Files.writeString(work.resolve("edit.xtf"), Files.readString(work.resolve("ExtRef23a.xtf"))
                .replace(">test<", ">changed<"));
        Files.writeString(work.resolve("base-edit.xtf"), Files.readString(work.resolve("ExtRef23base.xtf"))
                .replace("</ExtRef23.TestA>", """
                        <ExtRef23.TestA.ClassA2 TID="644b3619-952a-4e03-8efa-f7e69bcadf39">
                          <attrA2>added</attrA2>
                        </ExtRef23.TestA.ClassA2>
                        </ExtRef23.TestA>"""));
        run(!original, 0, "--update", "--dataset", "base", "base-edit.xtf");
        assertEquals(key, link());
        run(!original, 0, "--update", "--dataset", "dependent", "edit.xtf");
        assertEquals(key, link());
        run(original, 0, "--export", "--models", "ExtRef23", "all.xtf");
        var output = Files.readString(work.resolve("all.xtf"));
        assertTrue(output.contains(">added<") && output.contains(">changed<") && output.contains("REF=\"2f1774b2-8427-4d49-9810-27acb08a7839\""), output);
    }

    private String link() throws Exception {
        try (var sql = db.connect()) {
            var table = db.table("classa1");
            String value = scalar(sql, "SELECT x.t_id||':'||x.t_basket||':'||y.t_id||':'||y.t_basket FROM "
                    + table + " x JOIN " + table + " y ON x.a=y.t_id WHERE x.t_basket<>y.t_basket"
                    + " AND x.t_ili_tid='d3663025-735d-4d13-b0f3-fed3496820b7' AND y.t_ili_tid='2f1774b2-8427-4d49-9810-27acb08a7839'");
            assertNotNull(value);
            return value;
        }
    }
}
