package guru.interlis.db;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import static guru.interlis.db.DbTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;

/** Post-AE controls and reference failures, using the original model and transfer files. */
@EnabledIfEnvironmentVariable(named = "ILI2DB_U_SOURCES", matches = ".+")
final class ControlExchangeTest extends DistributionJob {
    private static final PostgisTestServer SERVER = new PostgisTestServer();
    ControlExchangeTest() { super(SERVER); }
    @AfterAll static void close() { SERVER.close(); }
    @Test void geoPackage() throws Exception { exercise(false); }
    @Test void postgis() throws Exception { exercise(true); }

    private void exercise(boolean pg) throws Exception {
        setup(pg, "controls", "Simple23.ili", "Simple23a.xtf");
        for (boolean original : List.of(true, false)) {
            db = db.peer("controls" + sequence);
            run(original, 0, "--schemaimport", "--createTidCol", "--createBasketCol", "--models", "Simple23",
                    "--createImportTabs", "Simple23.ili");
            run(!original, 0, "--import", "--importTid", "--importBid", "--dataset", "main", "Simple23a.xtf");
            Files.deleteIfExists(work.resolve("out.xtf"));
            run(original, 1, "--export", "--exportTid", "--models", "Simple23", "--models", "%XTF", "out.xtf");
            // CLI 2 rejects an unqualified export while resolving the request.
            var missingSelection = run(original, original ? 1 : 2, "--export", "--exportTid", "out.xtf");
            if (!original) assertTrue(missingSelection.contains("Expected a model or selection"), missingSelection);
            assertFalse(Files.exists(work.resolve("out.xtf")));
            run(original, 0, "--export", "--exportTid", "--models", "Simple23", "out.xtf");
            verify("Simple23");
        }

        var cases = Set.of("m3", "m4", "m5", "m8", "m9", "m11");
        var seen = new TreeSet<String>();
        var input = getClass().getResourceAsStream("/after-ae/mapping.csv");
        try (var csv = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8))) {
            for (String line : csv.lines().skip(1).toList()) {
                var row = line.split(",", -1);
                String name = row[3];
                if (!cases.contains(name) || !row[2].equals(pg ? "ili2pg" : "ili2gpkg")) continue;
                assertTrue(seen.add(name));
                var schema = arguments(row[4]);
                var delivery = arguments(row[5]);
                search = List.of(Path.of(schema[schema.length - 1]).getParent().toString(), "%ILI_FROM_DB");
                boolean success = name.equals("m4") || name.equals("m11");
                for (boolean original : List.of(true, false)) {
                    db = db.peer("profile" + sequence);
                    boolean created = original || success || name.equals("m9");
                    var message = run(original, created ? 0 : 1, schema);
                    if (!created) {
                        assertTrue(message.contains("Error:"), message);
                        assertEquals(java.util.Map.of(), rowCounts(), name);
                        continue;
                    }
                    try (var sql = db.connect()) {
                        assertNotEquals("0", scalar(sql, "SELECT count(*) FROM " + db.table("t_ili2db_classname")));
                    }
                    if (!success) {
                        var schemaBefore = catalog();
                        var rowsBefore = rowCounts();
                        for (boolean writer : List.of(true, false)) {
                            run(writer, 1, delivery);
                            schemaBefore.assertSameAs(catalog());
                            assertEquals(rowsBefore, rowCounts(), name);
                        }
                        continue;
                    }
                    run(!original, 0, delivery);
                    for (boolean reader : List.of(true, false)) {
                        Files.deleteIfExists(work.resolve("out.xtf"));
                        run(reader, 0, row[6].split(" "));
                        verify(name.equals("m4") ? "Enum23b" : "Simple23");
                    }
                }
            }
        }
        assertEquals(cases, seen);
    }

    private static String[] arguments(String command) {
        String[] args = command.split(" ");
        String file = args[args.length - 1];
        assertTrue(file.startsWith("test/data/"));
        args[args.length - 1] = Path.of(System.getenv("ILI2DB_U_SOURCES")).resolve(file.substring(10)).toString();
        return args;
    }

    private void verify(String model) throws Exception {
        var basket = children(readDataSection(work.resolve("out.xtf"), 23)).getFirst();
        assertEquals("b1", id(basket, 23, "bid"));
        var objects = children(basket);
        if (model.equals("Simple23")) {
            assertEquals("o1", id(objects.getFirst(), 23, "tid"));
            assertEquals("gugus", text(objects.getFirst(), "attr1"));
        } else {
            assertEquals(2, objects.size());
            assertEquals(Set.of("1", "2"), Set.of(id(objects.getFirst(), 23, "tid"), id(objects.getLast(), 23, "tid")));
            for (var obj : objects) {
                assertEquals("Test2", text(obj, "attr1"));
                assertEquals(id(obj, 23, "tid").equals("1") ? "Test2" : "Test2.Test2a", text(obj, "attr1a"));
            }
        }
    }
}
