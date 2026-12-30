package guru.interlis.db;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static guru.interlis.db.DbSchemaCatalog.orderedRows;
import static guru.interlis.db.DbTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfSystemProperty(named = "duckdbSpatial", matches = "true")
final class DuckDbMappingDistributionInteropTest extends DuckDbJob {
    @Override void fixtures() throws Exception {
        copy("ili2db-5.5.2/Enum23b.ili", "ili2db-5.5.2/Enum23b.xtf",
                "ili2db-5.5.2/AssocNtoN_Extended.ili", "ili2db-5.5.2/AssocNtoN_Extended.xtf");
    }

    @Test void qualifiedNamesAndEnumTables() throws Exception {
        exchange("Enum23b", "Test2.Test2a", "UnknownCode", "--disableNameOptimization", "--maxNameLength", "20",
                "--sqlColsAsText", "--createEnumTabs");
    }

    @Test void inheritedLinks() throws Exception {
        exchange("AssocNtoN_Extended", "REF=\"g2\"", "REF=\"missing\"", "--sqlEnableNull", "--defaultSrsCode", "2056");
    }

    private void exchange(String model, String from, String to, String... options) throws Exception {
        String file = model + ".xtf";
        String input = Files.readString(work.resolve(file));
        assertTrue(input.contains(from));
        Files.writeString(work.resolve("bad.xtf"), input.replace(from, to));
        var flags = new ArrayList<>(List.of("--strokeArcs", "--noSmartMapping", "--createTidCol", "--createBasketCol"));
        flags.addAll(List.of(options));
        flags.add(model + ".ili");
        Map<String, List<List<String>>> expected = null;
        for (String creator : TOOLS) {
            String other = creator.equals("reference") ? "replacement" : "reference";
            job(creator, 0, "survey", model, "--schemaimport", flags.toArray(String[]::new));
            try (var db = open()) {
                var schema = DuckDbCatalogSnapshot.read(db, 0);
                if (expected == null) expected = schema;
                else assertEquals(expected, schema);
            }
            assertLocked(other, model, "--import", "--importTid", "--importBid", file);
            String log = job(other, 1, "survey", model, "--import", "--importTid", "--importBid", "bad.xtf");
            assertTrue(log.contains("...import failed"), log);
            try (var db = open()) {
                assertEquals("0", scalar(db, "SELECT count(*) FROM survey.t_ili2db_basket"));
                assertEquals("0", scalar(db, "SELECT count(*) FROM survey."
                        + (model.equals("Enum23b") ? "en3btesta_classa1" : "gebaeude")));
            }
            job(other, 0, "survey", model, "--import", "--importTid", "--importBid", file);
            job(creator, 0, "survey", model, "--export", "--exportTid", "out.xtf");
            if (model.equals("Enum23b")) checkEnums();
            else checkLinks();
            Files.delete(work.resolve("out.xtf"));
            Files.delete(work.resolve(FILE));
        }
    }

    private void checkEnums() throws Exception {
        try (var db = open()) {
            assertEquals("Test2.Test2a", scalar(db, """
                    SELECT a.attr1b FROM survey.en3btesta_classa1 a JOIN survey.enum23b_enum1b e
                    ON a.attr1b=e.ilicode WHERE a.t_type='en3btesta_classa2' AND a.t_ili_tid='2'
                    """));
        }
        var topic = child(readDataSection(work.resolve("out.xtf"), 23), "Enum23b.TestA");
        assertEquals("b1", id(topic, 23, "bid"));
        assertEquals("Test2", text(child(topic, "Enum23b.TestA.ClassA1"), "attr1b"));
        var row = child(topic, "Enum23b.TestA.ClassA2");
        assertEquals("2", id(row, 23, "tid"));
        assertEquals("Test2.Test2a", text(row, "attr1b"));
    }

    private void checkLinks() throws Exception {
        try (var db = open()) {
            assertEquals(List.of(List.of("g1", "p1"), List.of("g2", "p2")), orderedRows(db, """
                    SELECT g.t_ili_tid, p.t_ili_tid FROM survey.gebaeude_besitzerin l
                    JOIN survey.gebaeude g ON g.t_id=l.gebaeude AND g.t_basket=l.t_basket
                    JOIN survey.besitzerin p ON p.t_id=l.besitzerin AND p.t_basket=l.t_basket ORDER BY 1
                    """));
        }
        var data = readDataSection(work.resolve("out.xtf"), 23);
        for (int i : List.of(1, 2)) {
            String topic = "AssocNtoN_Extended." + (i == 1 ? "Konstruktionen" : "ExtendedKonst");
            var basket = child(data, topic);
            assertEquals(topic, id(basket, 23, "bid"));
            var link = child(basket, topic + ".Gebaeude_BesitzerIn");
            assertEquals("g" + i, id(child(link, "Gebaeude"), 23, "ref"));
            assertEquals("p" + i, id(child(link, "BesitzerIn"), 23, "ref"));
        }
    }
}
