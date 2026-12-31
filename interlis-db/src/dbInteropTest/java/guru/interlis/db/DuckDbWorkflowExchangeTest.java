package guru.interlis.db;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static guru.interlis.db.DbSchemaCatalog.orderedRows;
import static guru.interlis.db.DbTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;

/** DuckDB reopens the same file after each installation change, failure and DDL operation. */
@EnabledIfSystemProperty(named = "duckdbSpatial", matches = "true")
final class DuckDbWorkflowExchangeTest extends DuckDbJob {
    @Override void fixtures() throws Exception {
        for (String file : List.of("Simple23.ili", "Simple23a.xtf", "Assoc1.ili", "Assoc1a.xtf",
                "Array24.ili", "Array24a.xtf")) copy("ili2db-5.5.2/" + file);
        Files.writeString(work.resolve("fail.sql"), "UPDATE survey.missing SET n=1;\n");
    }

    private static String other(String installation) {
        return installation.equals("reference") ? "replacement" : "reference";
    }

    private Map<String, List<List<String>>> snapshot() throws Exception {
        try (var db = open()) {
            var state = new LinkedHashMap<>(DuckDbCatalogSnapshot.read(db, 0));
            for (var table : orderedRows(db, "SELECT table_name FROM duckdb_tables() WHERE schema_name='survey'")) {
                var name = table.getFirst();
                state.put("data." + name, orderedRows(db, "SELECT * FROM survey.\"" + name.replace("\"", "\"\"") + "\" ORDER BY ALL"));
            }
            return state;
        }
    }

    @Test void discriminatorAndReferences() throws Exception {
        Files.writeString(work.resolve("changed.xtf"), Files.readString(work.resolve("Assoc1a.xtf"))
                .replace("=\"a2\"", "=\"new-id\""));
        for (var creator : TOOLS) {
            String writer = other(creator);
            job(creator, 0, "survey", "Assoc1", "--schemaimport", "--strokeArcs", "--smart2Inheritance",
                    "--createMandatoryChecks", "--createTypeDiscriminator", "--createTypeConstraint",
                    "--createFk", "--createFkIdx", "--createTidCol", "--createBasketCol", "Assoc1.ili");
            try (var db = open()) {
                assertEquals("0", scalar(db, "SELECT count(*) FROM duckdb_constraints() "
                        + "WHERE schema_name='survey' AND constraint_type='FOREIGN KEY'"));
            }
            job(writer, 0, "survey", "Assoc1", "--import", "--dataset", "main", "--importBid", "--importTid", "Assoc1a.xtf");
            try (var db = open()) {
                assertEquals("a2", scalar(db, "SELECT a.t_ili_tid FROM survey.structa2 s "
                        + "JOIN survey.classa2 a ON a.t_id=s.refa2 WHERE s.t_type IS NOT NULL"));
            }
            var before = snapshot();
            var failure = job("replacement", 1, "survey", "Assoc1", "--update", "--dataset", "main", "--importBid", "--importTid",
                    "--postScript", "fail.sql", "changed.xtf");
            assertTrue(failure.contains("SQL code"), failure);
            assertEquals(before, snapshot());
            job(creator, 0, "survey", "Assoc1", "--export", "--dataset", "main", "--exportTid", "out.xtf");
            DistributionInteropTest.assertAssoc1Output(work.resolve("out.xtf"), true);
            Files.delete(work.resolve("out.xtf"));
            Files.delete(work.resolve(FILE));
        }
    }

    @Test void statisticsWithoutBasketColumn() throws Exception {
        for (var creator : TOOLS) {
            job(creator, 0, "survey", "Simple23", "--schemaimport", "--strokeArcs", "--createImportTabs", "--createTidCol",
                    "--defaultSrsAuth", "epsg", "--disableValidation", "--importTid", "Simple23.ili");
            try (var db = open()) {
                assertEquals("epsg", scalar(db, "SELECT setting FROM survey.t_ili2db_settings WHERE tag='ch.ehi.ili2db.defaultSrsAuthority'"));
                assertEquals("0", scalar(db, "SELECT count(*) FROM information_schema.columns WHERE table_schema='survey'"
                        + " AND lower(table_name)='classa1' AND lower(column_name)='t_basket'"));
            }
            job(other(creator), 0, "survey", "Simple23", "--import", "--importTid", "--importBatchSize", "0", "Simple23a.xtf");
            try (var db = open()) {
                assertEquals("1", scalar(db, """
                        SELECT count(*) FROM survey.t_ili2db_import_basket s
                        JOIN survey.t_ili2db_import i ON i.t_id=s.importrun
                        JOIN survey.t_ili2db_basket b ON b.t_id=s.basket
                        JOIN survey.t_ili2db_dataset d ON d.t_id=b.dataset AND d.t_id=i.dataset
                        WHERE b.topic='Simple23.TestA' AND s.objectcount=1"""));
            }
            job(creator, 0, "survey", "Simple23", "--export", "--exportFetchSize", "0", "--exportTid", "out.xtf");
            checkSimple("Simple23.TestA");
            Files.delete(work.resolve(FILE));
        }
    }

    @Test void unsupportedArrays() throws Exception {
        for (String option : List.of("--sqlColsAsText", "--createEnumTabsWithId")) {
            var message = job("replacement", 1, "survey", "Array24", "--schemaimport", "--strokeArcs",
                    "--createBasketCol", "--createTidCol", option, "Array24.ili");
            assertTrue(message.contains("array"), message);
            assertFalse(Files.exists(work.resolve(FILE)));
            job("reference", 0, "survey", "Array24", "--schemaimport", "--strokeArcs",
                    "--createBasketCol", "--createTidCol", option, "Array24.ili");
            var before = snapshot();
            var rejected = job("replacement", 1, "survey", "Array24", "--import", "--importTid", "--importBid", "Array24a.xtf");
            assertTrue(rejected.contains("array"), rejected);
            assertEquals(before, snapshot());
            Files.delete(work.resolve(FILE));
        }
    }

    @Test void profileZipAndSelection() throws Exception {
        try (var zip = new ZipOutputStream(Files.newOutputStream(work.resolve("data.zip")))) {
            zip.putNextEntry(new ZipEntry("Simple23a.xtf"));
            zip.write(Files.readAllBytes(work.resolve("Simple23a.xtf")));
        }
        for (var creator : TOOLS) {
            var writer = other(creator);
            var ini = creator + ".ini";
            job(creator, 0, "survey", "Simple23", "--schemaimport", "--strokeArcs", "--createBasketCol",
                    "--createTidCol", "--t_id_Name", "objectid", "--createImportTabs", "--createDatasetCol",
                    "--createStdCols", "Simple23.ili");
            job(creator, 0, "survey", "Simple23", "--exportMetaConfig", "--metaConfig", ini);
            var before = snapshot();
            assertLocked(writer, "Simple23", "--import", "--dataset", "main", "data.zip");
            assertEquals(before, snapshot());
            var error = job("replacement", 1, "survey", "Simple23", "--import", "--dataset", "main", "--importTid",
                    "--importBid", "--metaConfig", ini, "--postScript", "fail.sql", "data.zip");
            assertTrue(error.contains("SQL code"), error);
            assertEquals(before, snapshot());
            job(writer, 0, "survey", "Simple23", "--import", "--dataset", "main", "--dataset", "main",
                    "--importTid", "--importBid", "--metaConfig", ini, "data.zip");
            try (var db = open()) {
                assertEquals("o1", scalar(db, """
                        SELECT x.t_ili_tid FROM survey.classa1 x
                        JOIN survey.t_ili2db_basket b ON x.t_basket=b.objectid
                        JOIN survey.t_ili2db_dataset d ON d.objectid=b.dataset
                        WHERE b.t_ili_tid='b1' AND d.datasetname='main' AND b.attachmentkey='Simple23a.xtf-'||b.objectid"""));
            }
            for (var reader : TOOLS) {
                job(reader, 0, "survey", "Simple23", "--export", "--models", "Simple23", "--metaConfig", ini,
                        "--exportTid", "--logtime", "--dataset", "main", "--topics", "Simple23.TestA", "out.xtf");
                checkSimple("b1");
                job(reader, 0, "survey", "Simple23", "--validate", "--metaConfig", ini, "--disableValidation=false");
            }
            var out = work.resolve("out.xtf");
            Files.writeString(out, "old");
            assertTrue(job("replacement", 1, "survey", "Simple23", "--export", "--dataset", "main", "--baskets",
                    "absent", "out.xtf").contains("widen"));
            assertEquals("old", Files.readString(out));
            Files.delete(out);
            Files.delete(work.resolve(FILE));
        }
    }

    private void checkSimple(String bid) throws Exception {
        var file = work.resolve("out.xtf");
        var basket = children(readDataSection(file, 23)).getFirst();
        assertEquals(bid, id(basket, 23, "bid"));
        var row = children(basket).getFirst();
        assertEquals("o1", id(row, 23, "tid"));
        assertEquals("gugus", text(row, "attr1"));
        Files.delete(file);
    }
}
