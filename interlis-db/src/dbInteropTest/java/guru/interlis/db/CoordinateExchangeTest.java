package guru.interlis.db;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

import static guru.interlis.db.DbTestSupport.scalar;
import static org.junit.jupiter.api.Assertions.*;

final class CoordinateExchangeTest extends DistributionJob {
    private static final PostgisTestServer SERVER = new PostgisTestServer();
    @AfterAll static void close() { SERVER.close(); }
    CoordinateExchangeTest() { super(SERVER); }

    @Test void geoPackage() throws Exception { exchange(false); }
    @Test void postgis() throws Exception { exchange(true); }

    private void exchange(boolean pg) throws Exception {
        setup(pg, "coordinates", "JsonCoordinates24.ili", "JsonCoordinates24.xtf");
        String input = Files.readString(work.resolve("JsonCoordinates24.xtf"));
        Files.writeString(work.resolve("change.xtf"), input.replace("42.875", "43.625"));
        Files.writeString(work.resolve("empty.xtf"), input.replaceFirst("(?s)<Anchor>.*</Marks>", ""));
        for (boolean original : List.of(true, false)) {
            db = db.peer("job" + sequence);
            var flags = new ArrayList<>(List.of("--schemaimport", "--models", "JsonCoordinates24",
                    "--createTidCol", "--createBasketCol", "--defaultSrsCode", "2056"));
            if (!pg) flags.add("--gpkgMultiGeomPerTable");
            flags.add("JsonCoordinates24.ili");
            run(original, 0, flags.toArray(String[]::new));
            run(!original, 0, "--import", "--dataset", "survey", "--importTid", "--importBid", "JsonCoordinates24.xtf");
            verify("42.875");
            run(original, 0, "--replace", "--dataset", "survey", "--importTid", "--importBid", "change.xtf");
            verify("43.625");
            run(!original, 0, "--update", "--dataset", "survey", "--importTid", "--importBid", "empty.xtf");
            try (var sql = db.connect()) {
                assertEquals("1", scalar(sql, "SELECT count(*) FROM " + db.table("site")
                        + " WHERE anchor IS NULL AND surveyed IS NULL AND marks IS NULL"));
            }
            verify(null);
            try (var sql = db.connect(); var stmt = sql.createStatement()) {
                stmt.executeUpdate("UPDATE " + db.table("site") + " SET surveyed='{\"@type\":\"COORD\",\"C1\":1,\"C2\":2}'");
            }
            Files.writeString(work.resolve("previous.xtf"), "keep");
            assertTrue(run(false, 1, "--export", "--models", "JsonCoordinates24", "previous.xtf")
                    .contains("Incomplete COORD"));
            assertEquals("keep", Files.readString(work.resolve("previous.xtf")));
        }
    }

    private void verify(String height) throws Exception {
        for (boolean reader : List.of(true, false)) {
            String output = "result" + sequence + ".xtf";
            run(reader, 0, "--export", "--models", "JsonCoordinates24", "--exportTid", output);
            var xml = Files.readString(work.resolve(output));
            assertTrue(xml.contains("present"), xml);
            if (height == null) {
                assertFalse(xml.contains("Anchor") || xml.contains("Surveyed") || xml.contains("Marks"), xml);
            } else {
                for (String token : List.of("2600100.125", "1200200.375", "2600300.25", "1200400.5", height,
                        "600000.25", "200000.5", "600010.375", "200040.75")) assertTrue(xml.contains(token), xml);
                assertTrue(xml.indexOf("600000.25") < xml.indexOf("600010.375"), xml);
            }
        }
    }
}
