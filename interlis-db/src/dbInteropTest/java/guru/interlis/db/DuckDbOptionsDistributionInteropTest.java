package guru.interlis.db;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static guru.interlis.db.DbTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfSystemProperty(named = "duckdbSpatial", matches = "true")
final class DuckDbOptionsDistributionInteropTest extends DuckDbJob {
    @Override void fixtures() throws Exception {
        for (String file : List.of("Simple23.ili", "Simple23a.xtf", "Assoc1.ili", "Assoc1b.xtf", "Enum23b.ili",
                "Enum23b.xtf", "MultiCrs23.ili", "MultiCrs23.xtf", "MultiCrs24.ili", "MultiCrs24.xtf",
                "LongNames.ili", "LongNames.toml", "EnumOk.ili", "EnumOka.xtf")) copy("ili2db-5.5.2/" + file);
    }

    private void schema(String tool, String model, String source, String... options) throws Exception {
        var flags = new ArrayList<>(List.of("--strokeArcs", "--createTidCol", "--createBasketCol", "--defaultSrsCode", "2056"));
        flags.addAll(List.of(options));
        flags.add(source + ".ili");
        job(tool, 0, "survey", model, "--schemaimport", flags.toArray(String[]::new));
    }

    private String export(String tool, String model, String... options) throws Exception {
        var flags = new ArrayList<>(List.of("--exportTid"));
        flags.addAll(List.of(options));
        flags.add("out.xtf");
        Files.deleteIfExists(work.resolve("out.xtf"));
        job(tool, 0, "survey", model, "--export", flags.toArray(String[]::new));
        return Files.readString(work.resolve("out.xtf"));
    }

    @Test void namesAndScripts() throws Exception {
        Files.writeString(work.resolve("db.properties"), "threads=2\n");
        Files.writeString(work.resolve("threads.sql"),
                "UPDATE survey.testa_classa1 SET attr1 = attr1 || current_setting('threads')::VARCHAR;\n");
        for (String invalid : List.of("allow_unsigned_extensions=true", "threads=2147483648", "threads=0")) {
            Files.writeString(work.resolve("bad.properties"), invalid);
            String error = job("replacement", 1, "survey", "Simple23", "--schemaimport", "--strokeArcs",
                    "--dbparams", "bad.properties", "Simple23.ili");
            assertTrue(error.contains("Unsupported or invalid JDBC property"), error);
            assertFalse(Files.exists(work.resolve(FILE)));
        }
        Map<String, List<List<String>>> expected = null;
        for (String tool : TOOLS) {
            String other = other(tool);
            schema(tool, "Simple23", "Simple23", "--nameByTopic", "--t_id_Name", "RowKey", "--dbparams", "db.properties",
                    "--createscript", "create.sql", "--dropscript", "drop.sql");
            String create = Files.readString(work.resolve("create.sql"));
            String drop = Files.readString(work.resolve("drop.sql"));
            assertTrue(create.contains("RowKey") && create.contains("testa_classa1"));
            assertTrue(drop.contains("testa_classa1"));
            try (var db = open()) {
                var actual = DuckDbCatalogSnapshot.read(db, 0);
                if (expected == null) expected = actual;
                else assertEquals(expected, actual);
                if (tool.equals("replacement")) {
                    try (var sql = db.createStatement()) {
                        sql.execute(drop);
                        assertEquals("0", scalar(db, "SELECT count(*) FROM duckdb_tables() WHERE schema_name='survey'"));
                    }
                }
            }
            if (tool.equals("replacement")) {
                try (var db = open(); var sql = db.createStatement()) {
                    sql.execute(create);
                    assertEquals(expected, DuckDbCatalogSnapshot.read(db, 0));
                }
            }
            job(other, 0, "survey", "Simple23", "--import", "--importTid", "--importBid",
                    "--dbparams", "db.properties", "--postScript", "threads.sql", "Simple23a.xtf");
            for (String reader : TOOLS) {
                String ini = reader + ".ini";
                job(reader, 0, "survey", "Simple23", "--exportMetaConfig", "--metaConfig", ini);
                assertTrue(Files.readAllLines(work.resolve(ini)).containsAll(List.of("nameByTopic=true", "t_id_Name=RowKey")));
                assertTrue(export(reader, "Simple23").contains("<attr1>gugus2</attr1>"));
            }
            Files.delete(work.resolve(FILE));
            for (String reader : TOOLS) {
                String ini = reader + ".ini";
                job(other(reader), 0, "survey", "Simple23", "--schemaimport", "--metaConfig", ini, "Simple23.ili");
                try (var db = open()) {
                    assertEquals("0", scalar(db, "SELECT count(RowKey) FROM survey.testa_classa1"));
                }
                Files.delete(work.resolve(FILE));
                Files.delete(work.resolve(ini));
            }
            Files.delete(work.resolve("create.sql"));
            Files.delete(work.resolve("drop.sql"));
        }
    }

    @Test void extendCustomKey() throws Exception {
        for (String creator : TOOLS) {
            schema(creator, "Simple23", "Simple23", "--nameByTopic", "--t_id_Name", "RowKey", "--createMandatoryChecks");
            job(creator, 0, "survey", "Simple23", "--import", "--importTid", "--importBid", "Simple23a.xtf");
            schema(other(creator), "Enum23b", "Enum23b");
            job(other(creator), 0, "survey", "Enum23b", "--import", "--importTid", "--importBid", "Enum23b.xtf");
            try (var db = open()) {
                assertEquals("create", scalar(db, "SELECT setting FROM survey.t_ili2db_settings "
                        + "WHERE tag='ch.ehi.ili2db.mandatoryCheckConstraints'"));
                assertEquals("gugus", scalar(db, "SELECT attr1 FROM survey.testa_classa1 WHERE RowKey IS NOT NULL"));
                assertEquals("1", scalar(db, "SELECT count(RowKey) FROM survey.enum23btesta_classa1 WHERE t_ili_tid='1'"));
            }
            assertTrue(export(creator, "Enum23b").contains("<attr1b>Test2.Test2a</attr1b>"));
            Files.delete(work.resolve(FILE));
        }
    }

    @Test void metadata() throws Exception {
        for (String tool : TOOLS) {
            schema(tool, "LongNames", "LongNames", "--createNlsTab", "--createMetaInfo", "--iliMetaAttrs", "LongNames.toml");
            try (var db = open()) {
                assertEquals("Name des Hauses", scalar(db, "SELECT label FROM survey.t_ili2db_nls WHERE ilielement LIKE '%.Name'"));
                assertEquals("Inline", scalar(db, "SELECT label FROM survey.t_ili2db_nls WHERE ilielement='LongNames.Data.LongAttributeNames'"));
            }
            Files.delete(work.resolve(FILE));
            schema(tool, "BasisC;TranslatedBasisB;EnumOkX;EnumOkA;EnumOkB", "EnumOk", "--noSmartMapping", "--nameLang", "de;it");
            String models = "EnumOkA;EnumOkB";
            job(other(tool), 0, "survey", models, "--import", "--importTid", "--importBid", "EnumOka.xtf");
            try (var db = open()) {
                assertEquals("1", scalar(db, "SELECT count(*) FROM survey.classa WHERE t_ili_tid='o2'"));
            }
            for (String reader : TOOLS) assertTrue(export(reader, models).contains("a2.a21"));
            Files.delete(work.resolve(FILE));
        }
    }

    @Test void crs23() throws Exception { crs(true); }
    @Test void crs24() throws Exception { crs(false); }

    private void crs(boolean pair) throws Exception {
        String base = pair ? "MultiCrs23" : "MultiCrs24";
        String model = pair ? base + "_LV95" : base;
        String models = pair ? model + ";MultiCrs23_LV03" : model;
        for (String tool : TOOLS) {
            var flags = new ArrayList<>(List.of("--noSmartMapping", "--sqlEnableNull", "--multiSrs"));
            if (pair) flags.addAll(List.of("--altSrsModel", "MultiCrs23_LV95=MultiCrs23_LV03"));
            schema(tool, model, base, flags.toArray(String[]::new));
            job(other(tool), 0, "survey", models, "--import", "--importTid", "--importBid", base + ".xtf");
            for (String reader : TOOLS) {
                String xml = pair ? export(reader, models, "--baskets", "MultiCrs23_LV03.TestA", "--exportCrsModels", "MultiCrs23_LV03")
                        : export(reader, models, "--baskets", "3", "--domains", "MultiCrs24.Coord=MultiCrs24.Coord_LV95");
                assertTrue(xml.contains(pair ? ">460002." : ">2460001."), xml);
                assertFalse(xml.contains(pair ? ">2460001." : ">460002."), xml);
            }
            Files.delete(work.resolve(FILE));
        }
    }

    @Test void attachments() throws Exception {
        try (var zip = new ZipOutputStream(Files.newOutputStream(work.resolve("data.zip")))) {
            zip.putNextEntry(new ZipEntry("Simple23a.xtf"));
            Files.copy(work.resolve("Simple23a.xtf"), zip);
            zip.putNextEntry(new ZipEntry("info/file.txt"));
            zip.write(new byte[]{1, 2, 3});
        }
        for (String tool : TOOLS) {
            schema(other(tool), "Simple23", "Simple23");
            job(tool, 0, "survey", "Simple23", "--import", "--attachmentsPath", tool + "-files", "--importTid", "--importBid", "data.zip");
            try (var db = open()) {
                String key = scalar(db, "SELECT attachmentKey FROM survey.t_ili2db_basket");
                assertEquals("Simple23a.xtf-" + scalar(db, "SELECT t_id FROM survey.t_ili2db_basket"), key);
                assertArrayEquals(new byte[]{1, 2, 3}, Files.readAllBytes(work.resolve(tool + "-files").resolve(key).resolve("info/file.txt")));
            }
            assertTrue(export(other(tool), "Simple23").contains("gugus"));
            Files.delete(work.resolve(FILE));
        }
    }

    private static String other(String tool) { return tool.equals("reference") ? "replacement" : "reference"; }

    @Test void smartReferences() throws Exception {
        for (String mode : List.of("--smart1Inheritance", "--smart2Inheritance")) {
            for (String tool : TOOLS) {
                schema(tool, "Assoc1", "Assoc1", mode, "--createMandatoryChecks", "--createFk");
                job(other(tool), 0, "survey", "Assoc1", "--import", "--importTid", "--importBid", "Assoc1b.xtf");
                for (String reader : TOOLS) {
                    export(reader, "Assoc1");
                    DistributionInteropTest.assertAssoc1Output(work.resolve("out.xtf"), true);
                }
                Files.delete(work.resolve(FILE));
            }
        }
    }

    @Test void enumText() throws Exception {
        for (String mode : List.of("--createSingleEnumTab", "--createEnumTabsWithId", "--createEnumColAsItfCode")) {
            for (String tool : TOOLS) {
                schema(tool, "Enum23b", "Enum23b", "--sqlColsAsText", mode);
                job(other(tool), 0, "survey", "Enum23b", "--import", "--importTid", "--importBid", "Enum23b.xtf");
                try (var db = open()) {
                    assertEquals("Test2.Test2a", scalar(db, "SELECT attr1b FROM survey.classa1 WHERE t_ili_tid='2'"));
                }
                for (String reader : TOOLS) assertTrue(export(reader, "Enum23b").contains("<attr1b>Test2.Test2a</attr1b>"));
                Files.delete(work.resolve(FILE));
            }
        }
    }

    @Test void displayNames() throws Exception {
        for (String tool : TOOLS) {
            schema(tool, "Enum23b", "Enum23b", "--createEnumTabs", "--createEnumTxtCol", "--beautifyEnumDispName",
                    "--createscript", "enum.sql", "--dropscript", "drop.sql");
            if (tool.equals("replacement")) {
                try (var db = open(); var sql = db.createStatement()) {
                    sql.execute(Files.readString(work.resolve("drop.sql")));
                }
                try (var db = open(); var sql = db.createStatement()) {
                    sql.execute(Files.readString(work.resolve("enum.sql")));
                }
            }
            Files.delete(work.resolve("enum.sql"));
            Files.delete(work.resolve("drop.sql"));
            job(other(tool), 0, "survey", "Enum23b", "--import", "--importTid", "--importBid", "Enum23b.xtf");
            for (String reader : TOOLS) assertTrue(export(reader, "Enum23b").contains("<attr1b>Test2.Test2a</attr1b>"));
            Files.delete(work.resolve(FILE));
        }
    }

    @Test void settings() throws Exception {
        for (String tool : TOOLS) {
            schema(tool, "Simple23", "Simple23", "--noSmartMapping", "--smart2Inheritance",
                    "--createTypeDiscriminator", "--createTypeConstraint", "--createNumChecks", "--createTextChecks",
                    "--createDateTimeChecks", "--createMandatoryChecks", "--createStdCols", "--createDatasetCol",
                    "--sqlExtRefCols", "--coalesceCatalogueRef", "--coalesceMultiSurface", "--coalesceMultiLine",
                    "--coalesceMultiPoint", "--coalesceJson", "--expandStruct", "--expandMultilingual",
                    "--expandLocalised", "--ver4-translation");
            job(other(tool), 0, "survey", "Simple23", "--import", "--importTid", "--importBid",
                    "--forceTypeValidation", "Simple23a.xtf");
            for (String reader : TOOLS) {
                assertTrue(export(reader, "Simple23").contains("gugus"));
                String ini = tool + reader + ".ini";
                job(reader, 0, "survey", "Simple23", "--exportMetaConfig", "--metaConfig", ini);
                var config = Files.readAllLines(work.resolve(ini));
                for (String flag : List.of("createDatasetCol", "createStdCols", "createMandatoryChecks", "createNumChecks",
                        "createTextChecks", "createDateTimeChecks", "sqlExtRefCols", "coalesceCatalogueRef",
                        "coalesceMultiLine", "coalesceMultiSurface", "coalesceMultiPoint", "coalesceJson",
                        "expandLocalised", "expandMultilingual", "strokeArcs")) {
                    assertTrue(config.contains(flag + "=true"), flag + config);
                }
            }
            Files.delete(work.resolve(FILE));
        }
    }

    @Test void validationAndLogs() throws Exception {
        var fixture = new ProfileFixtures(work, 23);
        fixture.source("Amounts", "CLASS Entry = Amount : 0 .. 10; END Entry;");
        fixture.data("Amounts", "bad", fixture.object("Amounts", "Entry", "item", "<Amount>11</Amount>"));
        Files.writeString(work.resolve("rules.ini"), "[Amounts.Data.Entry.Amount]\ntype=off\n");
        for (String tool : TOOLS) {
            schema(other(tool), "Amounts", "Amounts");
            job(tool, 1, "survey", "Amounts", "--import", "--validConfig", "rules.ini", "--forceTypeValidation", "bad.xtf");
            try (var db = open()) {
                assertEquals("0", scalar(db, "SELECT count(*) FROM survey.entry"));
                assertEquals("0", scalar(db, "SELECT count(*) FROM survey.t_ili2db_basket"));
            }
            String file = tool + "-log.xtf";
            job(tool, 0, "survey", "Amounts", "--import", "--importTid", "--importBid", "--validConfig", "rules.ini",
                    "--disableRounding", "--disableAreaValidation", "--skipGeometryErrors", "--verbose", "--trace",
                    "--xtflog", file, "bad.xtf");
            assertTrue(Files.readString(work.resolve(file)).contains("...import done"));
            assertTrue(export(other(tool), "Amounts", "--disableValidation").contains(">11<"));
            assertTrue(export(tool, "Amounts", "--validConfig", "rules.ini", "--skipPolygonBuildingErrors").contains(">11<"));
            Files.delete(work.resolve(FILE));
        }
    }

    @Test void repository() throws Exception {
        for (String tool : TOOLS) {
            RepositoryProxyFixture.verify(work, port -> process(tool, 0, "--schemaimport", "--dbfile", FILE,
                    "--dbschema", "survey", "--strokeArcs", "--modeldir", "http://repository.invalid/repo/",
                    "--proxy", "127.0.0.1", "--proxyPort", port, "--models", "Assoc1"));
            try (var db = open()) {
                assertEquals("fixture.ili", scalar(db, "SELECT filename FROM survey.t_ili2db_model WHERE modelname LIKE 'Assoc1%'"));
            }
            Files.delete(work.resolve(FILE));
        }
    }
}
