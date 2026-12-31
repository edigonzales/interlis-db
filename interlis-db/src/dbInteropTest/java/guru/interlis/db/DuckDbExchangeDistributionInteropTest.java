package guru.interlis.db;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.nio.file.Files;
import java.util.List;
import java.util.Map;

import static guru.interlis.db.DbSchemaCatalog.orderedRows;
import static guru.interlis.db.DbTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfSystemProperty(named = "duckdbSpatial", matches = "true")
final class DuckDbExchangeDistributionInteropTest extends DuckDbJob {
    @Override void fixtures() throws Exception {
        copy("Places.ili", "Places.xtf", "ili2db-5.5.2/Simple23.ili", "ili2db-5.5.2/Simple23a.xtf",
                "ili2db-5.5.2/Array23.ili", "ili2db-5.5.2/Array23a.xtf",
                "ili2db-5.5.2/CrsCoord23.ili", "ili2db-5.5.2/CrsCoord23a.xtf");
    }

    private Map<String, List<List<String>>> catalog(int trees) throws Exception {
        try (var db = open()) { return DuckDbCatalogSnapshot.read(db, trees); }
    }

    private List<List<String>> places() throws Exception {
        try (var db = open()) {
            return orderedRows(db, """
                    SELECT s.t_id, b.t_id, b.t_ili_tid, s.t_ili_tid, s.label, ST_X(s.location), ST_Y(s.location)
                    FROM survey.site s JOIN survey.t_ili2db_basket b ON s.t_basket=b.t_id ORDER BY ALL
                    """);
        }
    }

    @Test void addModelOnPopulatedFile() throws Exception {
        Files.writeString(work.resolve("bad.xtf"), Files.readString(work.resolve("Simple23a.xtf"))
                .replace("gugus", "a".repeat(61)));
        Map<String, List<List<String>>> expected = null;
        for (String creator : TOOLS) {
            String other = creator.equals("reference") ? "replacement" : "reference";
            job(creator, 0, "survey", "Places", "--import", "--doSchemaImport", "--strokeArcs",
                    "--createBasketCol", "--createTidCol", "--importTid", "--importBid",
                    "--defaultSrsCode", "2056", "Places.xtf");
            var saved = places();
            assertEquals(List.of("b", "1", "Bern", "2600000.25", "1200000.125"), saved.getFirst().subList(2, 7));
            var before = catalog(0);
            assertLocked(other, "Simple23", "--schemaimport", "--strokeArcs", "Simple23.ili");
            job("replacement", 1, "survey", "Simple23", "--schemaimport", "--strokeArcs",
                    "--defaultSrsCode", "21781", "Simple23.ili");
            job(other, 1, "survey", "Simple23", "--import", "--doSchemaImport", "--strokeArcs",
                    "--defaultSrsCode", "2056", "--importTid", "--importBid", "bad.xtf");
            assertEquals(saved, places());
            assertEquals(before, catalog(0));

            var initial = Files.copy(work.resolve(FILE), work.resolve("base.ddb"));
            job(other, 0, "survey", "Simple23", "--schemaimport", "--strokeArcs", "--defaultSrsCode", "2056", "Simple23.ili");
            var after = catalog(0);
            if (expected == null) expected = after;
            else assertEquals(expected, after);
            job(other, 0, "survey", "Simple23", "--import", "--ver4-noSchemaImport", "--importBatchSize", "2",
                    "--importTid", "--importBid", "Simple23a.xtf");
            job(creator, 0, "survey", "Simple23", "--export", "--exportFetchSize", "2", "--baskets", "b1",
                    "--exportTid", "roundtrip.xtf");
            var output = work.resolve("roundtrip.xtf");
            var basket = children(readDataSection(output, 23)).getFirst();
            assertEquals("b1", id(basket, 23, "bid"));
            var row = child(basket, "Simple23.TestA.ClassA1");
            assertEquals("o1", id(row, 23, "tid"));
            assertEquals("gugus", text(row, "attr1"));
            try (var db = open()) {
                assertEquals(List.of(List.of("b1", "o1", "gugus")), orderedRows(db, """
                        SELECT b.t_ili_tid, c.t_ili_tid, c.attr1 FROM survey.classa1 c
                        JOIN survey.t_ili2db_basket b ON c.t_basket=b.t_id
                        """));
            }
            assertEquals(saved, places());
            Files.delete(output);
            Files.delete(work.resolve(FILE));

            Files.move(initial, work.resolve(FILE));
            job(other, 0, "survey", "Simple23", "--import", "--doSchemaImport", "--strokeArcs",
                    "--defaultSrsCode", "2056", "--importTid", "--importBid", "Simple23a.xtf");
            assertEquals(saved, places());
            try (var db = open()) {
                assertEquals("gugus", scalar(db, "SELECT attr1 FROM survey.classa1 WHERE t_ili_tid='o1'"));
            }
            job(creator, 0, "survey", "Simple23", "--export", "--exportTid", "roundtrip.xtf");
            assertEquals("gugus", text(child(children(readDataSection(output, 23)).getFirst(),
                    "Simple23.TestA.ClassA1"), "attr1"));
            Files.delete(output);
            Files.delete(work.resolve(FILE));
        }
    }

    @Test void multipleCoordinateSystems() throws Exception {
        Files.writeString(work.resolve("bad-crs.xtf"), Files.readString(work.resolve("CrsCoord23a.xtf"))
                .replace("<C1>1.0</C1>", "<C1>181.0</C1>"));
        Map<String, List<List<String>>> expected = null;
        for (String creator : TOOLS) {
            String other = creator.equals("reference") ? "replacement" : "reference";
            job(creator, 0, "survey", "CrsCoord23", "--schemaimport", "--strokeArcs", "--multiSrs",
                    "--modelSrsCode", "CrsCoord23=4326", "--defaultSrsCode", "2056", "--noSmartMapping",
                    "--sqlEnableNull", "--createTidCol", "--createBasketCol", "--createGeomIdx", "CrsCoord23.ili");
            var schema = catalog(3);
            if (expected == null) expected = schema;
            else assertEquals(expected, schema);
            assertLocked(other, "CrsCoord23", "--import", "--importTid", "--importBid", "CrsCoord23a.xtf");
            String rejected = job(other, 1, "survey", "CrsCoord23", "--import", "--importTid", "--importBid", "bad-crs.xtf");
            assertTrue(rejected.contains("...import failed"), rejected);
            try (var db = open()) {
                assertEquals("0", scalar(db, "SELECT count(*) FROM survey.classa1"));
                assertEquals("0", scalar(db, "SELECT count(*) FROM survey.t_ili2db_basket"));
            }
            job(other, 0, "survey", "CrsCoord23", "--import", "--importTid", "--importBid",
                    "--disableBoundaryRecoding", "--skipReferenceErrors", "CrsCoord23a.xtf");
            try (var db = open()) {
                assertEquals(List.of(List.of("o1", "460001.0", "45001.0", "2", "0.0"),
                        List.of("o2", "460002.0", "45002.0", "2", "1.0")), orderedRows(db, """
                        SELECT t_ili_tid, ST_X(attrlv03_21781), ST_Y(attrlv03_21781), ST_NPoints(attrlv95_2056),
                        ST_X(attrwgs84_4326) FROM survey.classa1 WHERE attrlv03_21781 IS NOT NULL ORDER BY 1
                        """));
                assertEquals("1", scalar(db, "SELECT count(*) FROM survey.classa1 WHERE attrlv03_21781 IS NULL"
                        + " AND attrlv95_2056 IS NULL AND attrwgs84_4326 IS NULL AND t_ili_tid='o3'"));
            }
            var dest = work.resolve("crs.xtf");
            job(creator, 0, "survey", "CrsCoord23", "--export", "--topics", "CrsCoord23.TestA",
                    "--exportModels", "CrsCoord23", "--exportTid", "crs.xtf");
            var basket = children(readDataSection(dest, 23)).getFirst();
            assertEquals("b1", id(basket, 23, "bid"));
            assertEquals(3, children(basket).size());
            for (var input : children(children(readDataSection(work.resolve("CrsCoord23a.xtf"), 23)).getFirst())) {
                var row = children(basket).stream().filter(r -> id(r, 23, "tid").equals(id(input, 23, "tid")))
                        .findFirst().orElseThrow();
                for (String axis : List.of("C1", "C2")) {
                    var values = row.getElementsByTagNameNS("*", axis);
                    var source = input.getElementsByTagNameNS("*", axis);
                    assertEquals(source.getLength(), values.getLength());
                    for (int i = 0; i < source.getLength(); i++) {
                        assertEquals(Double.parseDouble(source.item(i).getTextContent()), Double.parseDouble(values.item(i).getTextContent()));
                    }
                }
            }
            Files.delete(dest);
            Files.delete(work.resolve(FILE));
        }
    }

    @Test void scriptAndReset() throws Exception {
        Files.writeString(work.resolve("meta.ini"), "[ch.ehi.ili2db]\ncreateBasketCol=true\ncreateTidCol=true\n");
        Files.writeString(work.resolve("pre.sql"), "UPDATE survey.site SET label='before' WHERE label='Bern';\n");
        Files.writeString(work.resolve("post.sql"), "UPDATE survey.site SET label='after' WHERE label='Thun';\n");
        Files.writeString(work.resolve("abort.sql"), "UPDATE survey.missing SET label='fail';\n");
        Files.writeString(work.resolve("next.xtf"), Files.readString(work.resolve("Places.xtf"))
                .replace("Bern", "Thun").replace("BID=\"b\"", "BID=\"next\"").replace("TID=\"", "TID=\"n"));
        Map<String, List<List<String>>> expected = null;
        for (String creator : TOOLS) {
            String other = creator.equals("reference") ? "replacement" : "reference";
            job(creator, 0, "survey", "Places", "--schemaimport", "--strokeArcs", "--defaultSrsCode", "2056",
                    "--metaConfig", "meta.ini", "Places.ili");
            var schema = catalog(0);
            // As with the model directory, do not persist local configuration paths in new databases.
            var origin = List.of("ch.ehi.ili2db.metaConfigFileName", "meta.ini");
            assertEquals(creator.equals("reference"), schema.get("settings").remove(origin));
            if (expected == null) expected = schema;
            else assertEquals(expected, schema);
            job(creator, 0, "survey", "Places", "--import", "--importTid", "--importBid", "Places.xtf");
            var saved = places();
            assertEquals("Bern", saved.getFirst().get(4));
            assertLocked(other, "Places", "--import", "--deleteData", "--importTid", "--importBid", "Places.xtf");
            job(other, other.equals("reference") ? 1 : 3, "survey", "Places", "--import", "--preScript", "pre.sql", "--postScript", "abort.sql",
                    "--importTid", "--importBid", "next.xtf");
            assertEquals(saved, places());
            job(other, 0, "survey", "Places", "--import", "--preScript", "pre.sql", "--postScript", "post.sql",
                    "--importTid", "--importBid", "--log", "import.log", "--logtime", "next.xtf");
            var log = work.resolve("import.log");
            assertTrue(Files.readString(log).contains("...import done"));
            Files.delete(log);
            try (var db = open()) {
                assertEquals(List.of(List.of("after"), List.of("before")), orderedRows(db, "SELECT label FROM survey.site ORDER BY 1"));
            }
            job(creator, 0, "survey", "Places", "--export", "--exportTid", "out.xtf");
            var output = work.resolve("out.xtf");
            assertEquals(2, children(readDataSection(output, 23)).size());
            assertTrue(Files.readString(output).contains(">after<"));
            Files.delete(output);
            job(other, 0, "survey", "Places", "--import", "--deleteData", "--importTid", "--importBid", "Places.xtf");
            var rows = places();
            assertEquals(1, rows.size());
            assertEquals(saved.getFirst().subList(2, 7), rows.getFirst().subList(2, 7));
            job(creator, 0, "survey", "Places", "--export", "--exportTid", "out.xtf");
            assertEquals("Bern", text(child(children(readDataSection(output, 23)).getFirst(), "Places.Data.Site"), "Label"));
            Files.delete(output);
            Files.delete(work.resolve(FILE));
        }
    }

    @Test void rejectLossyArrayLayout() throws Exception {
        var rejected = job("replacement", 1, "survey", "Array23", "--schemaimport", "--strokeArcs", "--coalesceArray", "Array23.ili");
        assertTrue(rejected.contains("missing array storage at Array23.TestA.Auto.Farben"), rejected);
        assertFalse(Files.exists(work.resolve(FILE)));
        job("reference", 0, "survey", "Array23", "--schemaimport", "--strokeArcs",
                "--createTidCol", "--createBasketCol", "--coalesceArray", "Array23.ili");
        job("reference", 0, "survey", "Array23", "--import", "--importTid", "--importBid", "Array23a.xtf");
        try (var db = open()) {
            assertEquals("VARCHAR", scalar(db, "SELECT typeof(farben) FROM survey.auto WHERE farben IS NOT NULL"));
            assertEquals("[Rot, Blau]", scalar(db, "SELECT farben FROM survey.auto WHERE farben IS NOT NULL"));
        }
        String log = job("reference", 1, "survey", "Array23", "--export", "--exportTid", "original.xtf");
        assertTrue(log.contains("cannot be cast to class java.sql.Array"), log);
        Files.writeString(work.resolve("protected.xtf"), "keep");
        var export = job("replacement", 1, "survey", "Array23", "--export", "--exportTid", "protected.xtf");
        assertTrue(export.contains("DuckDB arrays are unsupported"), export);
        assertEquals("keep", Files.readString(work.resolve("protected.xtf")));
    }
}
