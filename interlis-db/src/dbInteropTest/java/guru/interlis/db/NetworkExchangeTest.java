package guru.interlis.db;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;

import static guru.interlis.db.DbTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;

/** Release job with four baskets, forward references and an invalid final object. */
@EnabledIfEnvironmentVariable(named = "ILI2DB_JOB_REPORT", matches = ".+")
final class NetworkExchangeTest extends DistributionJob {
    private static final PostgisTestServer SERVER = new PostgisTestServer();
    private static final int BASKETS = 4;
    private static final int PAIRS = 1250;

    NetworkExchangeTest() { super(SERVER); }
    @Override int timeoutSeconds() { return 900; }
    @AfterAll static void close() { SERVER.close(); }

    @Test void geoPackage() throws Exception { exchange(false); }
    @Test void postgis() throws Exception { exchange(true); }

    private void exchange(boolean pg) throws Exception {
        setup(pg, "network");
        generate(work);
        for (boolean original : List.of(true, false)) {
            db = db.peer("network" + sequence);
            run(original, 0, "--schemaimport", "--createBasketCol", "--createTidCol", "--createImportTabs",
                    "--defaultSrsCode", "2056", "Network.ili");
            var schema = catalog();
            var log = run(!original, 1, "--import", "--importTid", "--importBid", "--dataset", "survey", "bad.xtf");
            assertTrue(log.contains("...import failed"), log);
            int last = BASKETS * PAIRS;
            assertTrue(log.contains("a" + last) && log.contains("s" + last), log);
            schema.assertSameAs(catalog());
            try (var sql = db.connect()) {
                for (var table : List.of("site", "asset", "t_ili2db_dataset", "t_ili2db_basket",
                        "t_ili2db_import", "t_ili2db_import_basket")) {
                    assertEquals("0", scalar(sql, "SELECT count(*) FROM " + db.table(table)), table);
                }
            }
            run(!original, 0, "--import", "--importTid", "--importBid", "--dataset", "survey", "network.xtf");
            verifyRows();
            String file = "network" + sequence + ".xtf";
            run(original, 0, "--export", "--dataset", "survey", "--exportTid", file);
            verifyTransfer(work, file);
        }
    }

    static void generate(Path work) throws Exception {
        var fixture = new ProfileFixtures(work, 23);
        fixture.source("Network", """
                CLASS Site = Location : MANDATORY COORD 0.000..10000.000, 0.000..10000.000; END Site;
                CLASS Asset = SerialNo : MANDATORY 1..10000; END Asset;
                ASSOCIATION Assignment =
                  RefSite -- {1} Site;
                  Sources -- {0..*} Asset;
                END Assignment;
                """);
        var baskets = new StringBuilder();
        for (int b = 0; b < BASKETS; b++) {
            if (b > 0) baskets.append("</Network.Data><Network.Data BID=\"b").append(b).append("\">");
            for (int i = b * PAIRS + 1; i <= (b + 1) * PAIRS; i++) {
                baskets.append(fixture.object("Network", "Asset", "a" + i,
                        "<SerialNo>" + i + "</SerialNo>" + fixture.reference("RefSite", "s" + i)));
                baskets.append(fixture.object("Network", "Site", "s" + i, "<Location><COORD><C1>" + i
                        + "</C1><C2>" + (i + 1) + "</C2></COORD></Location>"));
            }
        }
        String valid = referenceDatasetFixture("Network", 23, "b0", baskets.toString());
        Files.writeString(work.resolve("network.xtf"), valid);
        String invalid = valid.replace("TID=\"s" + BASKETS * PAIRS + "\"", "TID=\"missing-site\"");
        assertNotEquals(valid, invalid);
        Files.writeString(work.resolve("bad.xtf"), invalid);
    }

    private void verifyRows() throws Exception {
        try (var sql = db.connect(); var query = sql.createStatement();
             var rows = query.executeQuery("SELECT a.serialno, a.t_ili_tid, s.t_ili_tid, b.t_ili_tid FROM "
                     + db.table("asset") + " a JOIN " + db.table("site")
                     + " s ON a.refsite=s.t_id AND s.t_basket=a.t_basket JOIN " + db.table("t_ili2db_basket")
                     + " b ON a.t_basket=b.t_id WHERE s.location IS NOT NULL ORDER BY a.serialno")) {
            for (int i = 1; i <= BASKETS * PAIRS; i++) {
                assertTrue(rows.next());
                assertEquals(i, rows.getInt(1));
                assertEquals("a" + i, rows.getString(2));
                assertEquals("s" + i, rows.getString(3));
                assertEquals("b" + (i - 1) / PAIRS, rows.getString(4));
            }
            assertFalse(rows.next());
        }
    }

    static void verifyTransfer(Path work, String file) throws Exception {
        var baskets = children(readDataSection(work.resolve(file), 23));
        assertEquals(BASKETS, baskets.size());
        var seen = new HashSet<String>();
        for (var basket : baskets) {
            assertEquals(PAIRS * 2, children(basket).size());
            for (var row : children(basket)) {
                var tid = id(row, 23, "tid");
                assertTrue(seen.add(tid), tid);
                int i = Integer.parseInt(tid.substring(1));
                assertTrue(i >= 1 && i <= BASKETS * PAIRS);
                assertEquals("b" + (i - 1) / PAIRS, id(basket, 23, "bid"));
                if (row.getLocalName().equals("Network.Data.Asset")) {
                    assertEquals("a" + i, tid);
                    assertEquals("" + i, text(row, "SerialNo"));
                    assertEquals("s" + i, id(child(row, "RefSite"), 23, "ref"));
                } else {
                    assertEquals("Network.Data.Site", row.getLocalName());
                    assertEquals("s" + i, tid);
                    var coord = child(child(row, "Location"), "COORD");
                    assertEquals(i, Double.parseDouble(text(coord, "C1")));
                    assertEquals(i + 1, Double.parseDouble(text(coord, "C2")));
                }
            }
        }
    }
}
