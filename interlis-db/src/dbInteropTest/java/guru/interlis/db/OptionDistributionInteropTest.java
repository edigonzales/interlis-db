package guru.interlis.db;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import static guru.interlis.db.DbTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;

/** Exercise options on installed distributions. Each job owns an isolated file or server schema. */
final class OptionDistributionInteropTest {
    private static final PostgisTestServer SERVER = new PostgisTestServer();
    @AfterAll static void close() { SERVER.close(); }

    @TempDir Path work;
    private TestDatabase db;
    private int sequence;
    private String name;

    @Test void geoPackage() throws Exception { exercise(false); }
    @Test void postgis() throws Exception { exercise(true); }

    private void exercise(boolean pg) throws Exception {
        name = (pg ? "ili2pg" : "ili2gpkg") + "-" + System.getProperty("ili2db.reference.version");
        db = new TestDatabase(work, pg ? SERVER.container() : null, "options");
        Files.writeString(work.resolve("jdbc.properties"), pg
                ? "ApplicationName=interlis-test\nuser=invalid\npassword=not-the-password\nconnectTimeout=10\n"
                : "busy_timeout=4000\n");
        for (var dist : List.of("reference", "replacement")) DistributionInteropTest.unpack(work, name, dist);
        for (var fixture : List.of("Assoc1.ili", "MultipleGeomAttrsExtendedClass.ili")) {
            try (var in = getClass().getResourceAsStream("/ili2db-5.5.2/" + fixture)) { Files.copy(in, work.resolve(fixture)); }
        }
        for (boolean original : List.of(true, false)) {
            orderAndValidation(original);
            areaValidation(original);
            settings(original);
            repository(original);
            if (pg) sequence(original);
            for (int version : List.of(23, 24)) validation(original, version);
        }
    }

    private void areaValidation(boolean original) throws Exception {
        db = db.peer("area" + original);
        var f = new ProfileFixtures(work, 23);
        f.source("AreaJob", """
                DOMAIN Position = COORD 0.00 .. 100.00, 0.00 .. 100.00;
                CLASS Item = Shape : AREA WITH (STRAIGHTS) VERTEX Position WITHOUT OVERLAPS > 0.01; END Item;
                """);
        var objects = new StringBuilder();
        for (int start : List.of(1, 3)) {
            int end = start + 7;
            var polyline = new StringBuilder("<Shape><SURFACE><BOUNDARY><POLYLINE>");
            for (var xy : List.of(List.of(start, start), List.of(end, start), List.of(end, end),
                    List.of(start, end), List.of(start, start))) {
                polyline.append("<COORD><C1>").append(xy.getFirst()).append("</C1><C2>")
                        .append(xy.getLast()).append("</C2></COORD>");
            }
            objects.append(f.object("AreaJob", "Item", "t" + start,
                    polyline + "</POLYLINE></BOUNDARY></SURFACE></Shape>"));
        }
        f.data("AreaJob", "squares", objects.toString());
        run(original, 0, "--schemaimport", "--defaultSrsCode", "2056", "AreaJob.ili");
        run(original, 1, "--import", "squares.xtf");
        try (var sql = db.connect()) {
            assertEquals("0", scalar(sql, "SELECT count(*) FROM " + db.table("item")));
            run(original, 0, "--import", "--disableAreaValidation", "squares.xtf");
            assertEquals("2", scalar(sql, "SELECT count(shape) FROM " + db.table("item")));
        }
        run(!original, 0, "--export", "--models", "AreaJob", "--disableAreaValidation", "squares" + original + ".xtf");
    }

    private void orderAndValidation(boolean original) throws Exception {
        db = db.peer("order" + original);
        var fixture = new ProfileFixtures(work, 23);
        fixture.source("Amounts", "CLASS Entry = Amount : 0 .. 10; END Entry;");
        fixture.data("Amounts", "badvalue", fixture.object("Amounts", "Entry", "item", "<Amount>11</Amount>"));
        fixture.data("Amounts", "goodvalue", fixture.object("Amounts", "Entry", "ok", "<Amount>3</Amount>"));
        run(original, 1, "--import", "--doSchemaImport", "--ver4-noSchemaImport", "goodvalue.xtf");
        db = db.peer("ordered" + original);
        run(original, 0, "--import", "--ver4-noSchemaImport", "--doSchemaImport", "goodvalue.xtf");
        Files.writeString(work.resolve("limits.ini"), """
                [PARAMETER]
                allowOnlyMultiplicityReduction=on
                [Amounts.Data.Entry.Amount]
                type=off
                """);
        run(original, 1, "--import", "--validConfig", "limits.ini", "--forceTypeValidation", "badvalue.xtf");
        run(original, 0, "--import", "--validConfig", "limits.ini", "badvalue.xtf");
        try (var sql = db.connect()) {
            assertEquals("2", scalar(sql, "SELECT count(*) FROM " + db.table("entry")));
            assertEquals("14", scalar(sql, "SELECT sum(amount) FROM " + db.table("entry")));
        }
    }

    private void sequence(boolean original) throws Exception {
        db = db.peer("bounds" + original);
        run(original, 0, "--schemaimport", "--idSeqMin", "101", "--idSeqMax", "9999", "Assoc1.ili");
        try (var sql = db.connect()) {
            String query = "SELECT min_value || ':' || max_value FROM pg_sequences WHERE schemaname='"
                    + db.schema + "' AND sequencename='t_ili2db_seq'";
            assertEquals("101:9999", scalar(sql, query));
            assertEquals("101", scalar(sql, "SELECT nextval('" + db.table("t_ili2db_seq") + "')"));
        }
    }

    private void repository(boolean original) throws Exception {
        db = db.peer("proxy" + original);
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var index = """
                <?xml version="1.0" encoding="UTF-8"?>
                <TRANSFER xmlns="http://www.interlis.ch/INTERLIS2.3">
                <HEADERSECTION SENDER="test" VERSION="2.3"><MODELS>
                <MODEL NAME="IliRepository20" VERSION="2020-01-15" URI="http://models.interlis.ch/core"/>
                </MODELS></HEADERSECTION><DATASECTION><IliRepository20.RepositoryIndex BID="b1">
                <IliRepository20.RepositoryIndex.ModelMetadata TID="1">
                <Name>Assoc1</Name><SchemaLanguage>ili2_3</SchemaLanguage><File>sub/fixture.ili</File>
                <Version>2015-09-23</Version><publishingDate>2015-09-23</publishingDate>
                <Issuer>mailto:ce@eisenhutinformatik.ch</Issuer><browseOnly>false</browseOnly>
                </IliRepository20.RepositoryIndex.ModelMetadata></IliRepository20.RepositoryIndex></DATASECTION></TRANSFER>
                """;
        var paths = java.util.concurrent.ConcurrentHashMap.<String>newKeySet();
        server.createContext("/", exchange -> {
            try (exchange) {
                var path = exchange.getRequestURI().getPath();
                paths.add(path);
                var bytes = switch (path) {
                    case "/repo/ilimodels.xml" -> index.getBytes(StandardCharsets.UTF_8);
                    case "/repo/sub/fixture.ili" -> Files.readAllBytes(work.resolve("Assoc1.ili"));
                    default -> null;
                };
                if (bytes == null) exchange.sendResponseHeaders(404, -1);
                else {
                    exchange.sendResponseHeaders(200, bytes.length);
                    exchange.getResponseBody().write(bytes);
                }
            }
        });
        server.start();
        try {
            run(original, 0, "--schemaimport", "--modeldir", "http://repository.invalid/repo/",
                    "--proxy", "127.0.0.1", "--proxyPort", Integer.toString(server.getAddress().getPort()), "--models", "Assoc1");
            assertTrue(paths.containsAll(Set.of("/repo/ilimodels.xml", "/repo/sub/fixture.ili")), paths::toString);
            try (var sql = db.connect()) {
                assertEquals("fixture.ili", scalar(sql, "SELECT filename FROM " + db.table("t_ili2db_model")
                        + " WHERE modelname LIKE 'Assoc1%'"));
            }
        } finally {
            server.stop(0);
        }
    }

    private void settings(boolean original) throws Exception {
        db = db.peer("settings" + original);
        run(original, 0, "--schemaimport", "--models", "Assoc1", "--noSmartMapping",
                "--createDatasetCol", "--createBasketCol", "--createStdCols", "--createMetaInfo", "--createUnique",
                "--createNumChecks", "--createTextChecks", "--createDateTimeChecks", "--createMandatoryChecks",
                "--sqlExtRefCols", "--createGeomIdx", "--defaultSrsCode", "2056", "--coalesceCatalogueRef",
                "--coalesceMultiLine", "--coalesceMultiSurface", "--coalesceJson", "--expandStruct",
                "--expandLocalised", "--expandMultilingual", "--ver4-translation", "--strokeArcs");
        try (var sql = db.connect()) {
            assertEquals("expand", scalar(sql, "SELECT setting FROM " + db.table("t_ili2db_settings")
                    + " WHERE tag='ch.ehi.ili2db.structTrafo'"));
        }
        var ini = compareConfig("Assoc1");
        for (var key : List.of("createDatasetCol", "createStdCols", "createMetaInfo", "createUnique", "createNumChecks",
                "createTextChecks", "createDateTimeChecks", "createMandatoryChecks", "sqlExtRefCols", "createGeomIdx",
                "coalesceCatalogueRef", "coalesceMultiLine", "coalesceMultiSurface", "coalesceJson", "expandLocalised",
                "expandMultilingual", "strokeArcs")) assertTrue(ini.contains(key + "=true"), key);
        db = db.peer("enum" + original);
        new ProfileFixtures(work, 23).source("Labels", "CLASS Entry = Shade : (light_blue, dark_red); END Entry;");
        run(original, 0, "--schemaimport", "--models", "Labels", "--createSingleEnumTab",
                "--createEnumColAsItfCode", "--beautifyEnumDispName");
        var enums = compareConfig("Labels");
        for (var key : List.of("createSingleEnumTab", "createEnumColAsItfCode", "beautifyEnumDispName")) {
            assertTrue(enums.contains(key + "=true"), key);
        }
        db = db.peer("text" + original);
        run(original, 0, "--schemaimport", "--models", "Assoc1", "--noSmartMapping", "--sqlColsAsText");
        assertTrue(compareConfig("Assoc1").contains("sqlColsAsText=true"));
        db = db.peer("geometry" + original);
        run(original, 0, "--schemaimport", db.postgis() ? "--oneGeomPerTable" : "--gpkgMultiGeomPerTable",
                "--defaultSrsCode", "2056", "MultipleGeomAttrsExtendedClass.ili");
        try (var sql = db.connect()) {
            String query = db.postgis() ? "SELECT count(DISTINCT f_table_name) FROM geometry_columns WHERE f_table_schema='" + db.schema + "'"
                    : "SELECT count(DISTINCT table_name) FROM gpkg_geometry_columns";
            var tables = Integer.parseInt(scalar(sql, query));
            assertTrue(tables > 0);
            var columns = Integer.parseInt(scalar(sql, query.replace("count(DISTINCT f_table_name)", "count(*)")
                    .replace("count(DISTINCT table_name)", "count(*)")));
            if (db.postgis()) assertEquals(columns, tables);
            else assertTrue(columns > tables, "expected multiple geometry columns per table");
        }
        run(!original, 0, "--export", "--models", "MultipleGeomAttrsExtendedClass", "geometry" + original + ".xtf");
    }

    private Set<String> compareConfig(String model) throws Exception {
        Set<String> expected = null;
        for (boolean original : List.of(true, false)) {
            var file = "settings" + sequence + ".ini";
            run(original, 0, "--exportMetaConfig", "--models", model, "--metaConfig", file);
            var lines = new TreeSet<>(Files.readAllLines(work.resolve(file)));
            if (expected == null) expected = lines;
            else assertEquals(expected, lines);
        }
        return expected;
    }

    private void validation(boolean original, int version) throws Exception {
        db = db.peer("jobs" + version + original);
        var fixture = new ProfileFixtures(work, version);
        String model = "Job" + version;
        fixture.source(model, "CLASS Entry = Label : MANDATORY TEXT*12; END Entry;");
        fixture.data(model, "missing", fixture.object(model, "Entry", "id", ""));
        Files.writeString(work.resolve("base.ini"), "[ch.ehi.ili2db]\ncreateTidCol=true\ncreateBasketCol=true\n");
        Files.writeString(work.resolve("settings.ini"), "[CONFIGURATION]\nbaseConfig=base.ini\n[ch.ehi.ili2db]\nsqlEnableNull=true\n");
        Files.writeString(work.resolve("rules.ini"), "[\"" + model + ".Data.Entry.Label\"]\nmultiplicity=\"off\"\n");
        Files.writeString(work.resolve("ilidata.xml"), catalogue());
        run(original, 0, "--schemaimport", "--models", model, "--metaConfig", "ilidata:settings");
        String fail = "failed" + sequence + ".xtf";
        var error = run(original, 1, "--import", "--log", "job.log", "--xtflog", fail, "--dataset", "bad", "missing.xtf");
        assertTrue(error.contains("Error:"), error);
        assertTrue(Files.readString(work.resolve("job.log")).contains("Error:"));
        checkLog(fail, "Error", "...import failed");
        String success = "success" + sequence + ".xtf";
        run(original, 0, "--import", "--ver4-noSchemaImport", "--validConfig", "ilidata:rules",
                "--disableAreaValidation", "--forceTypeValidation",
                version == 23 ? "--skipGeometryErrors" : "--skipPolygonBuildingErrors",
                "--xtflog", success, "--trace", "--log", "job.log", "--logtime", "--importTid", "--importBid",
                "--dataset", "good", "ilidata:delivery");
        checkLog(success, "Info", "...import done");
        assertTrue(Files.readString(work.resolve("job.log")).contains("...import done"));
        try (var sql = db.connect()) {
            assertEquals("good", scalar(sql, "SELECT datasetname FROM " + db.table("t_ili2db_dataset")));
            assertEquals("id", scalar(sql, "SELECT t_ili_tid FROM " + db.table("entry") + " WHERE label IS NULL"));
        }
        var out = "result" + sequence + ".xtf";
        run(!original, 0, "--export", "--models", model, "--exportModels", model, "--validConfig", "rules.ini", out);
        assertEquals(1, children(readDataSection(work.resolve(out), version)).size());
    }

    private static String catalogue() {
        StringBuilder body = new StringBuilder();
        for (String id : List.of("settings", "rules", "delivery")) {
            boolean xtf = id.equals("delivery");
            body.append("""
                    <DatasetIdx16.DataIndex.DatasetMetadata TID="%s"><id>%s</id><version>1</version>
                    <owner>mailto:test@example.org</owner><files><DatasetIdx16.DataFile><fileFormat>%s</fileFormat>
                    <file><DatasetIdx16.File><path>%s</path></DatasetIdx16.File></file>
                    </DatasetIdx16.DataFile></files></DatasetIdx16.DataIndex.DatasetMetadata>
                    """.formatted(id, id, xtf ? "application/interlis+xml" : "text/plain", xtf ? "missing.xtf" : id + ".ini"));
        }
        return """
                <?xml version="1.0" encoding="UTF-8"?>
                <TRANSFER xmlns="http://www.interlis.ch/INTERLIS2.3"><HEADERSECTION SENDER="test" VERSION="2.3">
                <MODELS><MODEL NAME="DatasetIdx16" VERSION="2018-11-21" URI="mailto:ce@eisenhutinformatik.ch"/></MODELS>
                </HEADERSECTION><DATASECTION><DatasetIdx16.DataIndex BID="b1">%s</DatasetIdx16.DataIndex></DATASECTION></TRANSFER>
                """.formatted(body);
    }

    private void checkLog(String file, String type, String message) throws Exception {
        var baskets = children(readDataSection(work.resolve(file), 23));
        assertEquals(1, baskets.size());
        assertEquals("IliVErrors.ErrorLog", baskets.getFirst().getLocalName());
        assertTrue(children(baskets.getFirst()).stream().anyMatch(e -> e.getLocalName().equals("IliVErrors.ErrorLog.Error")
                && child(e, "Type").getTextContent().equals(type) && child(e, "Message").getTextContent().equals(message)), message);
    }

    private String run(boolean original, int expected, String... args) throws Exception {
        var dist = original ? "reference" : "replacement";
        var command = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-XX:TieredStopAtLevel=1", "--enable-native-access=ALL-UNNAMED", "-Duser.home=" + work,
                "-jar", dist + "/" + name + ".jar", "--dbparams", "jdbc.properties"));
        if (!List.of(args).contains("--modeldir")) command.addAll(List.of("--modeldir", ".;%ILI_FROM_DB"));
        command.addAll(db.referenceOptions());
        command.addAll(List.of(args));
        var log = work.resolve(++sequence + ".log");
        int code = SchemaReplayTest.launch(work, log, command);
        var text = logText(log, db.password);
        assertEquals(expected, code, () -> dist + " " + List.of(args) + " " + text);
        assertFalse(text.contains("not-the-password"));
        return text;
    }
}
