package guru.interlis.db;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.w3c.dom.Element;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;

import static guru.interlis.db.DbSchemaCatalog.orderedRows;
import static guru.interlis.db.DbTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;

/** Same file format, class path installation and process arguments for both implementations. */
@EnabledIfSystemProperty(named = "duckdbSpatial", matches = "true")
final class DuckDbDistributionInteropTest {
    @TempDir Path work;
    private final String name = "ili2duckdb-" + System.getProperty("ili2db.reference.version");

    private static final List<String> TOOLS = List.of("reference", "replacement");
    private static final String FILE = "exchange.ddb";

    @BeforeEach void prepare() throws Exception {
        for (String dist : TOOLS) {
            DistributionInteropTest.unpack(work, name, dist);
            assertTrue(Files.isRegularFile(work.resolve(dist + "/libs/duckdb_jdbc-1.5.2.1.jar")));
        }
        for (var file : List.of("Places.ili", "Places.xtf", "Linear23.ili", "Linear23.xtf",
                "ili2db-5.5.2/Assoc1.ili", "ili2db-5.5.2/Assoc1a.xtf", "ili2db-5.5.2/Assoc1b.xtf",
                "ili2db-5.5.2/Rounding24.ili", "ili2db-5.5.2/Rounding24.xtf")) {
            try (var stream = getClass().getResourceAsStream("/" + file)) {
                Files.copy(java.util.Objects.requireNonNull(stream), work.resolve(Path.of(file).getFileName()));
            }
        }
    }

    private void run(String installation, String action, String... args) throws Exception {
        var all = new ArrayList<>(List.of(action, "--dbfile", "places.duckdb", "--dbschema", "survey",
                "--models", "Places", "--modeldir", "."));
        all.addAll(List.of(args));
        process(installation, 0, all.toArray(String[]::new));
    }

    private String process(String installation, int expected, String... args) throws Exception {
        var command = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-XX:TieredStopAtLevel=1", "-jar", "installed/" + name + ".jar"));
        Files.move(work.resolve(installation), work.resolve("installed"));
        command.addAll(List.of(args));
        var log = work.resolve("log.txt");
        try {
            var process = new ProcessBuilder(command).directory(work.toFile()).redirectErrorStream(true)
                    .redirectOutput(log.toFile()).start();
            if (!process.waitFor(90, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                fail(command.toString());
            }
            String output = Files.readString(log);
            assertEquals(expected, process.exitValue(), installation + " " + command + output);
            return output;
        } finally {
            Files.move(work.resolve("installed"), work.resolve(installation));
        }
    }

    private List<String> catalog() throws Exception {
        var columns = new ArrayList<String>();
        try (var db = BackendTestFactory.duckdb(work).open(BackendProfile.Access.EXPORT, null);
             var sql = db.connection().createStatement();
             var rows = sql.executeQuery("""
                     SELECT lower(table_name), lower(column_name), data_type FROM information_schema.columns
                     WHERE table_schema='survey' AND table_name IN ('site', 'item') ORDER BY table_name, ordinal_position
                     """)) {
            while (rows.next()) columns.add(rows.getString(1) + "." + rows.getString(2) + " " + rows.getString(3));
        }
        return columns;
    }

    @Test void createWriteAndExportWithBothInstallations() throws Exception {
        for (var creator : TOOLS) {
            run(creator, "--schemaimport", "--strokeArcs", "--noSmartMapping", "--sqlEnableNull",
                    "--defaultSrsCode", "2056", "Places.ili");
            assertEquals(List.of("item.t_id BIGINT", "item.aname VARCHAR", "item.amount INTEGER",
                    "site.t_id BIGINT", "site.label VARCHAR", "site.location GEOMETRY"), catalog());
            var file = work.resolve("places.duckdb");
            var empty = Files.move(file, work.resolve(creator + ".duckdb"));
            for (var writer : TOOLS) {
                Files.copy(empty, file);
                run(writer, "--import", "Places.xtf");
                for (var reader : TOOLS) {
                    run(reader, "--export", "out.xtf");
                    Path out = work.resolve("out.xtf");
                    String xml = Files.readString(out);
                    assertTrue(xml.contains(">Bern<") && xml.contains(">foo<") && xml.contains(">3<")
                            && xml.contains(">2600000.25") && xml.contains(">1200000.125"), xml);
                    Files.delete(out);
                }
                Files.delete(file);
            }
        }
    }
    private Connection open() throws Exception {
        assertTrue(Files.isRegularFile(work.resolve(FILE)));
        var connection = DriverManager.getConnection("jdbc:duckdb:" + work.resolve(FILE));
        try (var statement = connection.createStatement()) {
            statement.execute("LOAD spatial");
            return connection;
        } catch (Exception failure) {
            connection.close();
            throw failure;
        }
    }

    private String job(String tool, int expected, String schema, String model, String action, String... args) throws Exception {
        var all = new ArrayList<>(List.of(action, "--dbfile", FILE, "--modeldir", ".", "--models", model));
        if (schema != null) all.addAll(List.of("--dbschema", schema));
        all.addAll(List.of(args));
        return process(tool, expected, all.toArray(String[]::new));
    }

    private static void geometry(Element node, List<String> values) {
        var children = children(node);
        String tag = node.getLocalName();
        values.add(tag);
        if (children.isEmpty()) {
            assertTrue(tag.matches("[cC][12]"), tag);
            values.add(new BigDecimal(node.getTextContent()).setScale(3, RoundingMode.HALF_UP).toPlainString());
        }
        for (var child : children) geometry(child, values);
        values.add("/" + tag);
    }

    private Map<String, List<String>> geometries(Path path, int version) throws Exception {
        var baskets = children(readDataSection(path, version));
        assertEquals(1, baskets.size());
        var result = new TreeMap<String, List<String>>();
        for (var object : children(baskets.getFirst())) {
            var values = new ArrayList<String>();
            geometry(object, values);
            assertNull(result.put(object.getLocalName(), values));
        }
        return result;
    }

    @Test void linear23() throws Exception { exchange("Linear23", 23, 2, false); }
    @Test void linear23Aligned() throws Exception { exchange("Linear23", 23, 2, true); }
    @Test void strokedCollections24() throws Exception { exchange("Rounding24", 24, 3, false); }
    @Test void strokedCollections24Aligned() throws Exception { exchange("Rounding24", 24, 3, true); }

    private void exchange(String model, int version, int trees, boolean aligned) throws Exception {
        Map<String, List<List<String>>> reference = null;
        Map<String, List<String>> expected = null;
        var file = work.resolve(FILE);
        for (String creator : TOOLS) {
            var options = new ArrayList<>(List.of("--strokeArcs", "--createGeomIdx"));
            if (aligned) options.addAll(List.of("--noSmartMapping", "--sqlEnableNull",
                    "--defaultSrsAuth", "EPSG", "--defaultSrsCode", "2056"));
            options.add(model + ".ili");
            job(creator, 0, "survey", model, "--schemaimport", options.toArray(String[]::new));
            try (var db = open()) {
                var actual = DuckDbCatalogSnapshot.read(db, trees);
                if (reference == null) reference = actual;
                else assertEquals(reference, actual);
            }
            var empty = Files.move(file, work.resolve(creator + ".duckdb"));
            for (String writer : TOOLS) {
                Files.copy(empty, file);
                job(writer, 0, "survey", model, "--import", model + ".xtf");
                try (var db = open()) {
                    if (version == 23) {
                        stored(db, "track", "trace", "LINESTRING", 2);
                        stored(db, "plot", "outline", "POLYGON", 4);
                    } else {
                        stored(db, "classmultikoord2", "lcoord", "MULTIPOINT", 2);
                        stored(db, "multiline2", "straightsarcs2d", "MULTILINESTRING", 34);
                        stored(db, "multisurface2", "surfacearcs2d", "MULTIPOLYGON", 64);
                    }
                }
                for (String reader : TOOLS) {
                    job(reader, 0, "survey", model, "--export", "out.xtf");
                    var output = work.resolve("out.xtf");
                    var actual = geometries(output, version);
                    if (expected == null) {
                        expected = actual;
                        assertEquals(trees, expected.size());
                        assertEquals(version == 23 ? 6 : 100, expected.values().stream().flatMap(List::stream)
                                .filter(axis -> axis.equalsIgnoreCase("c1")).count());
                    }
                    assertEquals(expected, actual, creator + "/" + writer + "/" + reader);
                    Files.delete(output);
                }
                Files.delete(file);
            }
        }
    }

    private static void stored(Connection db, String table, String column, String type, int count) throws Exception {
        assertEquals(List.of(List.of(type, Integer.toString(count), "false")), orderedRows(db,
                "SELECT ST_GeometryType(" + column + "), ST_NPoints(" + column + "), ST_HasZ(" + column + ") FROM survey." + table));
    }

    private List<List<String>> links() throws Exception {
        try (var db = open()) {
            var identities = new ArrayList<List<String>>();
            for (String table : List.of("classa1", "classb1", "classa2", "classb2", "classa3", "classb3", "t_ili2db_basket")) {
                identities.addAll(orderedRows(db, "SELECT T_Id, T_Ili_Tid FROM survey." + table + " ORDER BY T_Id"));
            }
            assertEquals(8, identities.size());
            assertEquals(List.of(List.of("a1", "b1"), List.of("a1b", "b1")), orderedRows(db, """
                    SELECT a.T_Ili_Tid, b.T_Ili_Tid FROM survey.a2b1 l
                    JOIN survey.classa1 a ON a.T_Id=l.a1 AND a.T_basket=l.T_basket
                    JOIN survey.classb1 b ON b.T_Id=l.b1 AND b.T_basket=l.T_basket ORDER BY ALL
                    """));
            return identities;
        }
    }

    @Test void referencesAndIdentitiesSurviveToolChange() throws Exception {
        Map<String, List<List<String>>> reference = null;
        var file = work.resolve(FILE);
        for (String creator : TOOLS) {
            job(creator, 0, "survey", "Assoc1", "--schemaimport", "--strokeArcs", "--createBasketCol",
                    "--createTidCol", "--createFkIdx", "Assoc1.ili");
            try (var db = open()) {
                var actual = DuckDbCatalogSnapshot.read(db, 0);
                if (reference == null) reference = actual;
                else assertEquals(reference, actual);
            }
            var empty = Files.move(file, work.resolve(creator + ".duckdb"));
            for (String writer : TOOLS) {
                Files.copy(empty, file);
                job(writer, 0, "survey", "Assoc1", "--import", "--dataset", "test", "--importTid", "--importBid", "Assoc1a.xtf");
                var before = links();
                for (String reader : TOOLS) {
                    job(reader, 0, "survey", "Assoc1", "--export", "--dataset", "test", "--exportTid", "out.xtf");
                    DistributionInteropTest.assertAssoc1Output(work.resolve("out.xtf"), true);
                    Files.delete(work.resolve("out.xtf"));
                }
                String other = writer.equals("reference") ? "replacement" : "reference";
                job(other, 0, "survey", "Assoc1", "--update", "--dataset", "test", "--importTid", "--importBid", "Assoc1b.xtf");
                assertEquals(before, links());
                Files.delete(file);
            }
        }
    }

    @Test void indexedCatalogAndSequence() throws Exception {
        var model = work.resolve("Places.ili");
        Files.writeString(model, Files.readString(model).replace("Location : Position;", "Location : Position; UNIQUE Label;"));
        Map<String, List<List<String>>> reference = null;
        for (String creator : TOOLS) {
            job(creator, 0, "survey", "Places", "--schemaimport", "--strokeArcs", "--defaultSrsCode", "2056",
                    "--createTidCol", "--createBasketCol", "--createImportTabs", "--createFkIdx", "--createFk",
                    "--idSeqMin", "101", "--idSeqMax", "9999", "--createGeomIdx", "--createUnique", "Places.ili");
            try (var db = open()) {
                var actual = DuckDbCatalogSnapshot.read(db, 1);
                assertEquals(11, actual.get("indexes").size());
                assertEquals("true", scalar(db, "SELECT is_unique FROM duckdb_indexes() WHERE index_name='site_label_key'"));
                assertEquals("0", scalar(db, "SELECT count(*) FROM duckdb_constraints() "
                        + "WHERE schema_name='survey' AND constraint_type IN ('FOREIGN KEY', 'UNIQUE')"));
                assertEquals("101", scalar(db, "SELECT nextval('survey.t_ili2db_seq')"));
                assertEquals("9999", scalar(db, "SELECT max_value FROM duckdb_sequences() WHERE schema_name='survey'"));
                if (reference == null) reference = actual;
                else assertEquals(reference, actual);
            }
            Files.delete(work.resolve(FILE));
        }
    }

    @Test void installedHelpAndVersion() throws Exception {
        for (var tool : TOOLS) {
            var help = process(tool, 0, "--help");
            assertTrue(help.contains("--dbfile") && help.contains("--dbschema") && help.contains("--strokeArcs"));
            assertTrue(process(tool, 0, "--version").contains("5.5.2"));
            if (tool.equals("reference")) {
                assertEquals(109, help.lines().filter(line -> line.startsWith("--")).count());
                assertTrue(help.contains("--createTypeConstraints"));
            } else assertTrue(help.contains("interlis-db"));
        }
    }

    @Test void rejectsLossyZAndMissingStroke() throws Exception {
        for (String tool : TOOLS) {
            job(tool, 1, "survey", "Places", "--schemaimport", "--defaultSrsCode", "2056", "Places.ili");
            Files.deleteIfExists(work.resolve(FILE));
        }
        var model = work.resolve("Places.ili");
        Files.writeString(model, Files.readString(model).replace("1310000.000;", "1310000.000, 0.000 .. 1000.000;"));
        var input = work.resolve("Places.xtf");
        Files.writeString(input, Files.readString(input).replace("</C2>", "</C2><C3>500.125</C3>"));
        job("replacement", 1, "survey", "Places", "--schemaimport", "--strokeArcs", "--defaultSrsCode", "2056", "Places.ili");
        assertFalse(Files.exists(work.resolve(FILE)));
        job("reference", 0, "survey", "Places", "--schemaimport", "--strokeArcs", "--defaultSrsCode", "2056", "Places.ili");
        job("reference", 0, "survey", "Places", "--import", "Places.xtf");
        try (var db = open()) {
            assertEquals("3", scalar(db, "SELECT setting FROM survey.t_ili2db_column_prop WHERE tag='ch.ehi.ili2db.coordDimension'"));
            assertEquals("false", scalar(db, "SELECT ST_HasZ(location) FROM survey.site"));
        }
        var log = job("reference", 1, "survey", "Places", "--export", "lossy.xtf");
        assertTrue(log.contains("C3 expected"), log);
        try (var db = open(); var sql = db.createStatement()) {
            sql.execute("UPDATE survey.site SET location=ST_GeomFromText('POINT Z (2600000.25 1200000.125 500.125)')");
            assertEquals("500.125", scalar(db, "SELECT ST_Z(location) FROM survey.site"));
        }
        assertTrue(job("replacement", 1, "survey", "Places", "--import", "Places.xtf").contains("3D POINT"));
        assertTrue(job("replacement", 1, "survey", "Places", "--export", "rejected.xtf").contains("3D POINT"));
        assertFalse(Files.exists(work.resolve("rejected.xtf")));
    }

    private List<List<String>> snapshot() throws Exception {
        var rows = new ArrayList<List<String>>();
        try (var db = open()) {
            for (var table : List.of("site", "item", "t_ili2db_basket", "t_ili2db_dataset", "t_ili2db_import",
                    "t_ili2db_import_basket", "t_ili2db_settings")) {
                rows.add(List.of(table));
                rows.addAll(orderedRows(db, "SELECT * FROM survey." + table + " ORDER BY ALL"));
            }
        }
        return rows;
    }

    private List<String> identities(String dataset, String label) throws Exception {
        try (var db = open()) {
            var rows = orderedRows(db, """
                    SELECT d.T_Id, b.T_Id, s.T_Id, i.T_Id, b.T_Ili_Tid, s.T_Ili_Tid, i.T_Ili_Tid,
                           s.label, ST_X(s.location), ST_Y(s.location), i.aname, i.amount
                    FROM survey.t_ili2db_dataset d
                    JOIN survey.t_ili2db_basket b ON b.dataset=d.T_Id
                    JOIN survey.site s ON s.T_basket=b.T_Id
                    JOIN survey.item i ON i.T_basket=b.T_Id
                    WHERE d.datasetName='""" + dataset + "'");
            assertEquals(1, rows.size());
            var values = rows.getFirst();
            var prefix = dataset.equals("control") ? "c" : "";
            assertEquals(List.of(prefix + "b", prefix + "1", prefix + "2", label, "2600000.25", "1200000.125", "foo", "3"),
                    values.subList(4, values.size()));
            return values.subList(0, 4);
        }
    }

    @Test void mixedMutationsAndFileLocks() throws Exception {
        String original = Files.readString(work.resolve("Places.xtf"));
        Files.writeString(work.resolve("change.xtf"), original.replace("Bern", "Thun"));
        Files.writeString(work.resolve("bad.xtf"), original.replace(">3<", ">33<"));
        Files.writeString(work.resolve("control.xtf"), original.replace("BID=\"", "BID=\"c").replace("TID=\"", "TID=\"c"));
        for (String creator : TOOLS) {
            String other = creator.equals("reference") ? "replacement" : "reference";
            job(creator, 0, "survey", "Places", "--schemaimport", "--strokeArcs", "--defaultSrsCode", "2056",
                    "--createTidCol", "--createBasketCol", "--createImportTabs", "--createGeomIdx", "Places.ili");
            job(creator, 0, "survey", "Places", "--import", "--dataset", "control", "--importTid", "--importBid", "control.xtf");
            var control = identities("control", "Bern");
            try (var db = open()) {
                assertEquals("Bern", scalar(db, """
                        SELECT label FROM survey.site WHERE ST_Intersects(location,
                            ST_MakeEnvelope(2600000,1200000,2600001,1200001))
                        """));
            }
            var before = snapshot();
            try (var held = open()) {
                assertFalse(held.isClosed());
                job(other, 1, "survey", "Places", "--import", "--dataset", "selected", "--importTid", "--importBid", "Places.xtf");
            }
            assertEquals(before, snapshot());
            job(other, 0, "survey", "Places", "--import", "--dataset", "selected", "--importTid", "--importBid", "Places.xtf");
            var selected = identities("selected", "Bern");
            job(creator, 0, "survey", "Places", "--update", "--dataset", "selected", "--importTid", "--importBid", "change.xtf");
            assertEquals(selected, identities("selected", "Thun"));
            job(other, 0, "survey", "Places", "--validate", "--dataset", "selected");
            job(other, 0, "survey", "Places", "--export", "--dataset", "selected", "--exportTid", "selected.xtf");
            var output = work.resolve("selected.xtf");
            var basket = children(readDataSection(output, 23)).getFirst();
            assertEquals("b", id(basket, 23, "bid"));
            assertEquals("1", id(child(basket, "Places.Data.Site"), 23, "tid"));
            assertTrue(basket.getTextContent().contains("Thun"));
            Files.delete(output);
            before = snapshot();
            var log = job(other, 1, "survey", "Places", "--replace", "--dataset", "selected", "--importTid", "--importBid", "bad.xtf");
            assertTrue(log.contains("...replace failed"), log);
            assertEquals(before, snapshot());
            job(other, 0, "survey", "Places", "--replace", "--dataset", "selected", "--importTid", "--importBid", "Places.xtf");
            identities("selected", "Bern");
            job(creator, 0, "survey", "Places", "--delete", "--dataset", "selected");
            assertEquals(control, identities("control", "Bern"));
            try (var db = open()) {
                assertEquals("1", scalar(db, "SELECT count(*) FROM survey.site"));
                assertEquals("1", scalar(db, "SELECT count(*) FROM survey.item"));
                assertEquals("1", scalar(db, "SELECT count(*) FROM survey.t_ili2db_basket"));
                assertEquals("0", scalar(db, "SELECT count(*) FROM survey.t_ili2db_dataset WHERE datasetName='selected'"));
            }
            Files.delete(work.resolve(FILE));
        }
    }

    @Test void extendFileAndRollbackCombinedImport() throws Exception {
        Files.writeString(work.resolve("bad.xtf"), Files.readString(work.resolve("Places.xtf")).replace(">3<", ">33<"));
        for (String creator : TOOLS) {
            String other = creator.equals("reference") ? "replacement" : "reference";
            job(creator, 0, null, "Places", "--schemaimport", "--strokeArcs", "--defaultSrsCode", "2056", "Places.ili");
            job(creator, 0, null, "Places", "--import", "Places.xtf");
            String log = job(other, 1, "survey", "Places", "--import", "--doSchemaImport", "--strokeArcs",
                    "--defaultSrsCode", "2056", "bad.xtf");
            assertTrue(log.contains("...import failed"), log);
            try (var db = open()) {
                assertEquals("Bern", scalar(db, "SELECT label FROM main.site"));
                assertEquals("0", scalar(db, "SELECT count(*) FROM duckdb_schemas() WHERE schema_name='survey'"));
            }
            job(other, 0, "survey", "Places", "--import", "--doSchemaImport", "--strokeArcs",
                    "--defaultSrsCode", "2056", "Places.xtf");
            job(creator, 0, "survey", "Places", "--schemaimport", "--strokeArcs", "--defaultSrsCode", "2056", "Places.ili");
            job(creator, 0, "Survey", "Places", "--validate");
            try (var db = open()) {
                assertEquals(List.of(List.of("Bern")), orderedRows(db, "SELECT label FROM main.site"));
                assertEquals(List.of(List.of("Bern")), orderedRows(db, "SELECT label FROM survey.site"));
            }
            Files.delete(work.resolve(FILE));
        }
    }
}
