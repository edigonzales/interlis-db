package guru.interlis.db;

import static guru.interlis.db.DbTestSupport.*;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.*;
import java.util.*;

@EnabledIfSystemProperty(named = "filegdb", matches = "true")
final class FileGdbMappingTest {
    @TempDir Path work;

    private Path roundTrip(FileGdbJob j, String model, Path input, String... options)
            throws Exception {
        var create =
                new ArrayList<>(
                        List.of(
                                "--schemaimport",
                                "--models",
                                model,
                                "--noSmartMapping",
                                "--createTidCol",
                                "--createBasketCol",
                                "--sqlEnableNull"));
        create.addAll(List.of(options));
        create.add(model + ".ili");
        j.run(0, create.toArray(String[]::new));
        // This fixture deliberately references an undelivered external catalogue.
        String validation = "--disableValidation=" + model.equals("JsonReferenceCollections24");
        j.run(
                0,
                "--import",
                "--models",
                model,
                validation,
                "--importTid",
                "--importBid",
                input.toString());
        j.run(0, "--export", "--models", model, validation, "--exportTid", "out.xtf");
        return j.work.resolve("out.xtf");
    }

    @Test
    void nestedJson() throws Exception {
        for (int version : List.of(23, 24)) {
            var j = new FileGdbJob(work.resolve("nested" + version));
            var f = JsonCollectionFixture.nested(j.work, version);
            var output = roundTrip(j, f.model(), f.input(), "--coalesceJson");
            JsonCollectionInteropTest.assertNested(output, f.model(), version);
        }
    }

    @Test
    void jsonValues() throws Exception {
        for (boolean refs : List.of(false, true)) {
            var j = new FileGdbJob(work.resolve("json" + refs));
            var f =
                    refs
                            ? JsonCollectionFixture.references(j.work)
                            : JsonCollectionFixture.scalars(j.work);
            var output =
                    roundTrip(j, f.model(), f.input(), "--coalesceJson", "--sqlExtRefCols=" + refs);
            JsonCollectionInteropTest.assertValues(output, refs);
        }
    }

    @Test
    void expand() throws Exception {
        var j = new FileGdbJob(work);
        var f = ExpandedCollectionFixture.create(work);
        var output =
                roundTrip(
                        j,
                        ExpandedCollectionFixture.MODEL,
                        f.delivery(),
                        "--expandStruct",
                        "--createFk");
        ExpandedCollectionInteropTest.assertValues(output);
    }

    @Test
    void catalogue() throws Exception {
        for (int v : List.of(23, 24)) {
            var j = new FileGdbJob(work.resolve("catalog" + v));
            var f = new CatalogueFixtures(j.work, "CatalogueSurvey" + v, v);
            j.run(
                    0,
                    "--schemaimport",
                    "--models",
                    f.model,
                    "--noSmartMapping",
                    "--sqlEnableNull",
                    "--createTidCol",
                    "--createBasketCol",
                    "--coalesceCatalogueRef",
                    f.model + ".ili");
            j.run(
                    0,
                    "--import",
                    "--dataset",
                    "catalog",
                    "--importTid",
                    "--importBid",
                    f.catalogue.toString());
            j.run(
                    0,
                    "--import",
                    "--dataset",
                    "survey",
                    "--importTid",
                    "--importBid",
                    f.survey.toString());
            j.run(
                    0,
                    "--export",
                    "--dataset",
                    "survey",
                    "--models",
                    f.model,
                    "--exportTid",
                    "out.xtf");
            f.assertSurvey(j.work.resolve("out.xtf"), "survey", "material-a");
        }
    }

    @Test
    void arrays() throws Exception {
        var j = new FileGdbJob(work, "Array24.ili", "Array24a.xtf");
        String xml =
                Files.readString(
                        roundTrip(j, "Array24", work.resolve("Array24a.xtf"), "--coalesceArray"));
        assertTrue(xml.contains(">Rot<") && xml.contains(">Blau<"), xml);
        assertTrue(
                xml.contains("ref=\"200\"")
                        && xml.indexOf("ref=\"202\"") > xml.indexOf("ref=\"200\""),
                xml);
        assertTrue(j.scalar("SELECT farben FROM auto WHERE t_ili_tid='13'").startsWith("["));
    }

    @Test
    void numericCodesAndLabels() throws Exception {
        var j = new FileGdbJob(work);
        var f = new ProfileFixtures(work, 23);
        f.source("Labels", "CLASS Entry = Shade : (light_blue, dark_red); END Entry;");
        var data =
                f.data(
                        "Labels",
                        "labels",
                        f.object("Labels", "Entry", "one", "<Shade>dark_red</Shade>"));
        var out =
                roundTrip(
                        j,
                        "Labels",
                        data,
                        "--createEnumTabs",
                        "--createEnumColAsItfCode",
                        "--createEnumTxtCol",
                        "--beautifyEnumDispName");
        assertEquals("1", j.scalar("SELECT shade FROM entry"));
        assertEquals("dark red", j.scalar("SELECT shade_txt FROM entry"));
        assertTrue(Files.readString(out).contains(">dark_red<"));
    }

    @Test
    void rounding() throws Exception {
        for (boolean disabled : List.of(false, true)) {
            var j =
                    new FileGdbJob(
                            work.resolve("round" + disabled), "Rounding24.ili", "Rounding24.xtf");
            j.run(
                    0,
                    "--import",
                    "--doSchemaImport",
                    "--disableRounding=" + disabled,
                    "Rounding24.xtf");
            j.run(0, "--export", "--models", "Rounding24", "out.xtf");
            String xml = Files.readString(j.work.resolve("out.xtf"));
            assertTrue(xml.contains(disabled ? ">2460001.00049<" : ">2460001.0<"), xml);
            assertTrue(xml.contains(disabled ? ">2460002.0005<" : ">2460002.001<"), xml);
            assertTrue(xml.contains(disabled ? ">2460005.00049<" : ">2460005.0<"), xml);
        }
    }

    @Test
    void sequenceAndStatistics() throws Exception {
        var j = new FileGdbJob(work, "Simple23.ili", "Simple23a.xtf");
        j.run(
                0,
                "--schemaimport",
                "--idSeqMin",
                "101",
                "--idSeqMax",
                "105",
                "--createImportTabs",
                "--createTidCol",
                "--createBasketCol",
                "Simple23.ili");
        j.run(0, "--import", "--importTid", "--importBid", "--dataset", "a", "Simple23a.xtf");
        assertEquals("101", j.scalar("SELECT t_id FROM t_ili2db_dataset"));
        assertEquals(
                "1",
                j.scalar(
                        "SELECT sum(s.objectcount) FROM t_ili2db_import_basket s JOIN"
                            + " t_ili2db_import i ON i.t_id=s.importrun JOIN t_ili2db_basket b ON"
                            + " b.t_id=s.basket JOIN t_ili2db_dataset d ON d.t_id=b.dataset AND"
                            + " d.t_id=i.dataset WHERE b.topic='Simple23.TestA'"));
        assertEquals("105", j.scalar("SELECT current_id FROM t_key_object"));
        j.run(1, "--import", "--dataset", "b", "Simple23a.xtf");
        assertEquals("105", j.scalar("SELECT current_id FROM t_key_object"));
        assertEquals("1", j.scalar("SELECT count(*) FROM t_ili2db_dataset"));
    }

    @Test
    void lockAndSettings() throws Exception {
        var j = new FileGdbJob(work, "Simple23.ili", "Simple23a.xtf");
        Path settings = work.resolve("driver.properties");
        Files.writeString(settings, "busy_timeout=-1\n");
        assertTrue(
                j.run(1, "--schemaimport", "--dbparams", "driver.properties", "Simple23.ili")
                        .contains("JDBC property"));
        Files.writeString(settings, "busy_timeout=0\n");
        j.run(1, "--import", "--doSchemaImport", "--ver4-noSchemaImport", "Simple23a.xtf");
        assertFalse(Files.exists(work.resolve("data.gdb")));
        j.run(
                0,
                "--import",
                "--ver4-noSchemaImport",
                "--doSchemaImport",
                "--dbparams",
                "driver.properties",
                "--createBasketCol",
                "--dataset",
                "main",
                "Simple23a.xtf");
        try (var db = j.open();
                var s = db.createStatement()) {
            db.setAutoCommit(false);
            assertEquals(1, s.executeUpdate("UPDATE classa1 SET attr1='uncommitted'"));
            j.run(1, "--delete", "--dataset", "main", "--dbparams", "driver.properties");
            db.rollback();
        }
        assertEquals("gugus", j.scalar("SELECT attr1 FROM classa1"));
    }

    @Test
    void roleChecks() throws Exception {
        var j = new FileGdbJob(work, "Assoc1.ili", "Assoc1b.xtf");
        j.run(
                0,
                "--schemaimport",
                "--smart2Inheritance",
                "--createMandatoryChecks",
                "--createFk",
                "--createTidCol",
                "--createBasketCol",
                "Assoc1.ili");
        assertEquals(
                "2",
                j.scalar(
                        "SELECT count(*) FROM t_ili2db_attrname"
                                + " WHERE iliname='Assoc1.Test.StructA2.refa2'"));
        for (String v : List.of("99999", "NULL")) {
            Files.writeString(work.resolve("invalid.sql"), "UPDATE structa2 SET refa2=" + v + ";");
            String message =
                    j.run(
                            1,
                            "--import",
                            "--dataset",
                            "items",
                            "--importTid",
                            "--importBid",
                            "--postScript",
                            "invalid.sql",
                            "Assoc1b.xtf");
            assertTrue(message.contains(v.equals("NULL") ? "required" : "reference"), message);
            assertEquals("0", j.scalar("SELECT count(*) FROM structa2"));
        }
        j.run(0, "--import", "--dataset", "items", "--importTid", "--importBid", "Assoc1b.xtf");
        assertEquals(
                "a2",
                j.scalar("SELECT a.t_ili_tid FROM classa2 a JOIN structa2 s ON a.t_id=s.refa2"));
    }

    @Test
    void areaValidation() throws Exception {
        var j = new FileGdbJob(work);
        var f = new ProfileFixtures(work, 23);
        f.source(
                "AreaJob",
                """
                DOMAIN Position = COORD 0.00 .. 100.00, 0.00 .. 100.00;
                CLASS Item = Shape : AREA WITH (STRAIGHTS) VERTEX Position WITHOUT OVERLAPS > 0.01; END Item;
                """);
        var objects = new StringBuilder();
        for (int start : List.of(1, 3)) {
            int end = start + 7;
            var polyline = new StringBuilder("<Shape><SURFACE><BOUNDARY><POLYLINE>");
            for (var xy :
                    List.of(
                            List.of(start, start),
                            List.of(end, start),
                            List.of(end, end),
                            List.of(start, end),
                            List.of(start, start))) {
                polyline.append("<COORD><C1>")
                        .append(xy.getFirst())
                        .append("</C1><C2>")
                        .append(xy.getLast())
                        .append("</C2></COORD>");
            }
            objects.append(
                    f.object(
                            "AreaJob",
                            "Item",
                            "t" + start,
                            polyline + "</POLYLINE></BOUNDARY></SURFACE></Shape>"));
        }
        f.data("AreaJob", "squares", objects.toString());
        j.run(0, "--schemaimport", "--defaultSrsCode", "2056", "AreaJob.ili");
        j.run(1, "--import", "squares.xtf");
        assertEquals("0", j.scalar("SELECT count(*) FROM item"));
        j.run(0, "--import", "--disableAreaValidation", "squares.xtf");
        assertEquals("2", j.scalar("SELECT count(shape) FROM item"));
        j.run(0, "--export", "--models", "AreaJob", "--disableAreaValidation", "squares-out.xtf");
    }
}
