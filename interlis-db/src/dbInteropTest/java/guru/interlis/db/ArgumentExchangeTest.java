package guru.interlis.db;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import static guru.interlis.db.DbTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;

/** Replays the original script arguments. Only the trailing diagnostics in cli.csv may contain commas. */
final class ArgumentExchangeTest extends DistributionJob {
    private static final PostgisTestServer SERVER = new PostgisTestServer();
    ArgumentExchangeTest() { super(SERVER); }
    @AfterAll static void close() { SERVER.close(); }
    @Test void geoPackage() throws Exception { exercise(false); }
    @Test void postgis() throws Exception { exercise(true); }

    private void exercise(boolean pg) throws Exception {
        setup(pg, "args", "Simple23.ili", "Simple23a.xtf");
        var seen = new TreeSet<String>();
        var input = getClass().getResourceAsStream("/after-ae/cli.csv");
        try (var csv = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8))) {
            for (String line : csv.lines().skip(1).toList()) {
                var fields = line.split(",", 6);
                if (!fields[0].equals("AJ") || !fields[2].equals(pg ? "ili2pg" : "ili2gpkg")) continue;
                String job = fields[3];
                assertTrue(seen.add(job), job);
                for (boolean original : List.of(true, false)) exercise(job, fields[4].split(" "), original);
            }
        }
        assertEquals(Set.of("read2", "read4", "read5", "read8", "read9", "read10", "schema0", "schema1",
                "schema2", "schema3", "schema4", "write0", "write1", "write3", "write6"), seen);
        for (boolean original : List.of(true, false)) {
            db = db.peer("paired" + sequence);
            run(original, 0, "--import", "--doSchemaImport", "--models", "Simple23", "--createTidCol", "--createBasketCol",
                    "--exportTid", "--importTid", "--importBid", "Simple23a.xtf");
            String target = sequence + ".xtf";
            run(!original, 0, "--export", "--models", "Simple23", "--importTid", "--importBid", "--createTidCol",
                    "--createBasketCol", "--exportTid", target);
            var basket = children(readDataSection(work.resolve(target), 23)).getFirst();
            assertEquals("b1", id(basket, 23, "bid"));
            assertEquals("o1", id(children(basket).getFirst(), 23, "tid"));
        }
        modelSearch();
    }

    private void exercise(String job, String[] args, boolean original) throws Exception {
        db = db.peer("args" + sequence);
        var file = work.resolve("out.xtf");
        Files.deleteIfExists(file);
        if (!job.startsWith("schema")) {
            run(true, 0, "--schemaimport", "--createTidCol", "--createBasketCol", "--models", "Simple23", "Simple23.ili");
        }
        if (job.startsWith("read")) write(true);
        var log = run(original, 0, args);
        if (!original) assertTrue(log.contains("done") && !log.contains("Error:"), log);
        assertEquals(job.startsWith("read"), Files.exists(file));
        if (job.startsWith("schema")) {
            try (var sql = db.connect()) {
                assertEquals("0", scalar(sql, "SELECT count(*) FROM " + db.table("t_ili2db_dataset")));
                assertEquals("0", scalar(sql, "SELECT count(*) FROM " + db.table("t_ili2db_settings")
                        + " WHERE lower(tag) LIKE '%disablevalidation' OR lower(tag) LIKE '%importbid' OR lower(tag) LIKE '%importtid'"));
            }
            write(!original);
        }
        try (var sql = db.connect()) {
            assertEquals("main:b1:o1:gugus", scalar(sql, "SELECT d.datasetname||':'||b.t_ili_tid||':'||a.t_ili_tid||':'||a.attr1 FROM "
                    + db.table("classa1") + " a JOIN " + db.table("t_ili2db_basket") + " b ON b.t_id=a.t_basket JOIN "
                    + db.table("t_ili2db_dataset") + " d ON d.t_id=b.dataset"));
        }
        if (!job.startsWith("read")) run(!original, 0, "--export", "--models", "Simple23", "--exportTid", "out.xtf");
        var basket = children(readDataSection(file, 23)).getFirst();
        var item = children(basket).getFirst();
        assertEquals("b1", id(basket, 23, "bid"));
        assertEquals("o1", id(item, 23, "tid"));
        assertEquals("gugus", text(item, "attr1"));
    }

    private void write(boolean original) throws Exception {
        run(original, 0, "--import", "--importTid", "--importBid", "--dataset", "main", "Simple23a.xtf");
    }

    private void modelSearch() throws Exception {
        var model = Files.readString(work.resolve("Simple23.ili"));
        Files.writeString(Files.createDirectory(work.resolve("old")).resolve("Simple23.ili"), model);
        Files.writeString(Files.createDirectory(work.resolve("new")).resolve("Simple23.ili"),
                model.replace("2016-12-21", "2024-12-21").replace("attr1", "attr2"));
        for (String first : List.of("old", "new")) {
            search = List.of(first);
            for (boolean original : List.of(true, false)) {
                db = db.peer("source" + sequence);
                run(original, 0, "--schemaimport", "--models", "Simple23", "--modeldir", first.equals("old") ? "new" : "old");
                try (var sql = db.connect()) {
                    String field = first.equals("old") ? "attr2" : "attr1";
                    assertEquals("0", scalar(sql, "SELECT count(" + field + ") FROM " + db.table("classa1")));
                }
            }
        }
    }
}
