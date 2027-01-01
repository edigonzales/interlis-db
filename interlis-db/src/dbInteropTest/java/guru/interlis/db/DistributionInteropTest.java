package guru.interlis.db;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.zip.ZipInputStream;

import static guru.interlis.db.DbTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;

/** Run the original JAR and the installed product from the same directory, switching installations between steps. */
final class DistributionInteropTest {
    // reset() drops schemas. Keep those DDL operations out of concurrent geometry_columns scans.
    private final PostgisTestServer postgres = new PostgisTestServer();
    @TempDir Path work;
    private String name;
    private TestDatabase db;
    private int runs;
    private final Map<List<String>, Channels> reference = new HashMap<>();
    private final Map<List<String>, Channels> replacement = new HashMap<>();

    private record Channels(String stderr, String file) { }

    /** Compare the terminal signal and fault class, ignoring timings, product banners and object counts. */
    private static String signal(String text) {
        if (text.contains("Unknown command") || text.contains("unknown option")) return "unknown option";
        if (text.contains("function not supported")) return "function not supported";
        var last = text.lines().filter(line -> line.contains("...")).reduce((a, b) -> b).orElseThrow();
        String terminal = last.substring(last.indexOf("...")).strip().replace("...schemaimport ", "...");
        if (!text.contains("Error:")) return terminal;
        if (text.contains("TID export requires")) return terminal + " missing TID column";
        if (text.contains("dangling references") || text.contains("a1x")) return terminal + " missing target";
        if (text.contains("has to have an OID") || text.contains("Missing TID")) return terminal + " missing ID";
        throw new AssertionError("Unclassified error: " + text);
    }

    @AfterEach void shutdown() { postgres.close(); }
    @Test void geoPackage() throws Exception { compare(false); }
    @Test void postgis() throws Exception { compare(true); }

    @Test void geoPackageSchema() throws Exception { schema(false); }
    @Test void postgisSchema() throws Exception { schema(true); }

    @Test void geoPackageBlockedSchemas() throws Exception { blockedSchemas(false); }
    @Test void postgisBlockedSchemas() throws Exception { blockedSchemas(true); }

    @Test void geoPackageTransfer() throws Exception { transfer(false); }
    @Test void postgisTransfer() throws Exception { transfer(true); }

    private void transfer(boolean pg) throws Exception {
        name = (pg ? "ili2pg" : "ili2gpkg") + "-" + System.getProperty("ili2db.reference.version");
        db = new TestDatabase(work, pg ? postgres.container() : null, "transfer");
        var tools = List.of("reference", "replacement");
        for (var tool : tools) unpack(tool);
        for (var file : List.of("Update.ili", "UpdateWithRef.xtf", "Assoc4.ili", "Assoc4a.xtf")) {
            try (var input = getClass().getResourceAsStream("/ili2db-5.5.2/" + file)) {
                Files.copy(java.util.Objects.requireNonNull(input), work.resolve(file));
            }
        }
        for (var creator : tools) {
            String writer = creator.equals("reference") ? "replacement" : "reference";
            run(creator, 0, "--schemaimport", "--modeldir", ".", "--models", "Update", "Update.ili");
            run(writer, 0, "--import", "--models", "Update", "UpdateWithRef.xtf");
            try (var sql = db.connect()) {
                var join = "SELECT a.attra1 FROM " + db.table("classa2") + " b JOIN "
                        + db.table("classa1") + " a ON a.t_id=b.classa1 WHERE b.attra2=";
                assertEquals("FIRAFORE", scalar(sql, join + "'MENSIDAN'"));
                assertEquals("MACHARDU", scalar(sql, join + "'CRECONGT'"));
            }
            for (var reader : tools) {
                run(reader, 0, "--export", "--models", "Update", "out.xtf");
                var basket = child(readDataSection(work.resolve("out.xtf"), 23), "Update.TestA");
                var targets = new HashMap<String, String>();
                var refs = new HashMap<String, String>();
                for (var row : children(basket)) {
                    if (row.getLocalName().equals("Update.TestA.ClassA1")) {
                        targets.put(row.getAttribute("TID"), child(row, "attrA1").getTextContent());
                    } else {
                        refs.put(child(row, "attrA2").getTextContent(), child(row, "ClassA1").getAttribute("REF"));
                    }
                }
                assertEquals("FIRAFORE", targets.get(refs.get("MENSIDAN")));
                assertEquals("MACHARDU", targets.get(refs.get("CRECONGT")));
            }
            reset();
            run(creator, 0, "--schemaimport", "--modeldir", ".", "--models", "Assoc4", "Assoc4.ili");
            run(writer, 0, "--import", "--models", "Assoc4", "Assoc4a.xtf");
            try (var sql = db.connect()) {
                assertEquals("b2_attrA2", scalar(sql, "SELECT attra2 FROM " + db.table("assocab2")
                        + " WHERE t_type='assocab2p'"));
            }
            for (var reader : tools) {
                run(reader, 0, "--export", "--models", "Assoc4", "out.xtf");
                var data = readDataSection(work.resolve("out.xtf"), 23);
                var payload = data.getElementsByTagNameNS("*", "Assoc4.Test.assocab2p");
                assertEquals(1, payload.getLength());
                assertEquals("b2_attrA2", payload.item(0).getTextContent().strip());
            }
            reset();
        }
    }

    private void blockedSchemas(boolean pg) throws Exception {
        name = (pg ? "ili2pg" : "ili2gpkg") + "-" + System.getProperty("ili2db.reference.version");
        db = new TestDatabase(work, pg ? postgres.container() : null, "blocked");
        var tools = List.of("reference", "replacement");
        for (var dist : tools) unpack(dist);
        for (var file : List.of("AssocNtoN_OR.ili", "AssocNtoN_OR.xtf", "MultiPoint2.ili")) {
            try (var input = getClass().getResourceAsStream("/ili2db-5.5.2/" + file)) {
                Files.copy(java.util.Objects.requireNonNull(input), work.resolve(file));
            }
        }
        try (var input = getClass().getResourceAsStream("/ili2db-5.5.2/View/View23.ili")) {
            Files.copy(java.util.Objects.requireNonNull(input), work.resolve("View23.ili"));
        }
        for (var creator : tools) {
            var peer = creator.equals("reference") ? "replacement" : "reference";
            run(creator, 0, "--schemaimport", "--modeldir", ".", "--models", "View23",
                    "--defaultSrsCode", "2056", "--createTidCol", "View23.ili");
            assertRequired("viewb", "attrb11");
            try (var sql = db.connect()) {
                assertEquals("0", scalar(sql, "SELECT count(t_ili_tid) FROM " + db.table("viewb")));
            }
            run(peer, 0, "--export", "--models", "View23", creator + "-view.xtf");
            reset();
            run(creator, 0, "--schemaimport", "--modeldir", ".", "--models", "MultiPoint2", "MultiPoint2.ili");
            assertRequired("classa1", "geom");
            reset();
            run(creator, 0, "--schemaimport", "--modeldir", ".", "--models", "AssocNtoN_OR", "AssocNtoN_OR.ili");
            assertRequired("a2b", "a");
            run(peer, 0, "--import", "--models", "AssocNtoN_OR", "AssocNtoN_OR.xtf");
            try (var sql = db.connect()) {
                assertEquals("2", scalar(sql, "SELECT count(*) FROM " + db.table("a2b")));
                for (var target : List.of("classb1", "classb2")) {
                    assertEquals("1", scalar(sql, "SELECT count(*) FROM " + db.table("a2b")
                            + " l JOIN " + db.table("classa") + " a ON l.a=a.t_id JOIN "
                            + db.table(target) + " b ON l.b_" + target + "=b.t_id"));
                }
            }
            run(creator, 0, "--export", "--models", "AssocNtoN_OR", creator + ".xtf");
            reset();
        }
    }

    private void assertRequired(String table, String column) throws Exception {
        try (var sql = db.connect(); var statement = sql.createStatement()) {
            var error = assertThrows(java.sql.SQLException.class, () ->
                    statement.executeUpdate("INSERT INTO " + db.table(table) + " (t_id) VALUES (100)"));
            if (db.postgis) assertEquals("23502", error.getSQLState());
            else assertTrue(error.getMessage().contains("SQLITE_CONSTRAINT_NOTNULL"), error::getMessage);
            assertTrue(error.getMessage().contains(db.postgis ? "\"" + column + "\"" : "." + column), error::getMessage);
            assertEquals("0", scalar(sql, "SELECT count(*) FROM " + db.table(table)));
        }
    }

    @Test void geoPackageMappingOptions() throws Exception { mappingOptions(false); }
    @Test void postgisMappingOptions() throws Exception { mappingOptions(true); }

    private void mappingOptions(boolean pg) throws Exception {
        name = (pg ? "ili2pg" : "ili2gpkg") + "-" + System.getProperty("ili2db.reference.version");
        db = new TestDatabase(work, pg ? postgres.container() : null, "mapping");
        var tools = List.of("reference", "replacement");
        for (var dist : tools) unpack(dist);
        for (var file : List.of("Assoc1.ili", "Assoc1b.xtf", "Enum23b.ili", "Enum23b.xtf",
                "MultiPoint2.ili", "Inheritance1.ili", "Docu23.ili")) {
            try (var input = getClass().getResourceAsStream("/ili2db-5.5.2/" + file)) {
                Files.copy(java.util.Objects.requireNonNull(input), work.resolve(file));
            }
        }
        for (var creator : tools) {
            var peer = creator.equals("reference") ? "replacement" : "reference";
            run(creator, 0, "--schemaimport", "--modeldir", ".", "--models", "Assoc1", "--nameByTopic",
                    "--t_id_Name", "RowKey", "--createBasketCol", "--createTidCol", "--createFk",
                    "--createFkIdx", "Assoc1.ili");
            run(peer, 0, "--import", "--models", "Assoc1", "--importTid", "--importBid", "--dataset", "data", "Assoc1b.xtf");
            try (var sql = db.connect()) {
                var table = db.table("test_classa1");
                if (!pg) execute(sql, "PRAGMA foreign_keys=ON");
                assertEquals("2", scalar(sql, "SELECT count(distinct RowKey) FROM " + table));
                var before = DbSchemaCatalog.physical(sql, pg, db.schema);
                assertThrows(java.sql.SQLException.class, () -> execute(sql,
                        "UPDATE " + table + " SET t_basket=-1"));
                assertEquals("0", scalar(sql, "SELECT count(*) FROM " + table + " WHERE t_basket=-1"));
                before.assertSameAs(DbSchemaCatalog.physical(sql, pg, db.schema));
            }
            for (var reader : tools) {
                run(reader, 0, "--export", "--models", "Assoc1", "--dataset", "data", "--exportTid", "out.xtf");
                assertOutput(true);
            }
            reset();

            run(creator, 0, "--schemaimport", "--modeldir", ".", "--models", "Enum23b",
                    "--createEnumTabsWithId", "Enum23b.ili");
            run(peer, 0, "--import", "--models", "Enum23b", "Enum23b.xtf");
            try (var sql = db.connect()) {
                for (var suffix : List.of("a", "b")) {
                    assertEquals("Enum23b.Enum1" + suffix, scalar(sql, "SELECT e.thisclass FROM "
                            + db.table("classa1") + " c JOIN " + db.table("enum1")
                            + " e ON c.attr1" + suffix + "=e.t_id WHERE c.t_type='classa2'"));
                }
            }
            for (var reader : tools) {
                run(reader, 0, "--export", "--models", "Enum23b", "out.xtf");
                var basket = child(readDataSection(work.resolve("out.xtf"), 23), "Enum23b.TestA");
                assertEquals("Test2.Test2a", child(child(basket, "Enum23b.TestA.ClassA2"), "attr1a").getTextContent());
            }
            reset();

            for (boolean coalesce : List.of(false, true)) {
                run(creator, 0, "--schemaimport", "--modeldir", ".", "--models", "MultiPoint2", "--sqlEnableNull",
                        coalesce ? "--noSmartMapping" : "--coalesceMultiPoint",
                        coalesce ? "--coalesceMultiPoint" : "--noSmartMapping", "MultiPoint2.ili");
                try (var sql = db.connect()) {
                    var facts = DbSchemaCatalog.physical(sql, pg, db.schema);
                    assertEquals(coalesce, facts.relations().get("columns").stream().anyMatch(row ->
                            row.get(0).equals("classa1") && row.get(2).equals("geom")));
                }
                run(peer, 0, "--export", "--models", "MultiPoint2", "out.xtf");
                reset();
            }
            run(creator, 0, "--schemaimport", "--modeldir", ".", "--models", "Inheritance1",
                    "--smart2Inheritance", "--sqlEnableNull", "Inheritance1.ili");
            run(peer, 0, "--export", "--models", "Inheritance1", "out.xtf");
            if (creator.equals("replacement")) {
                // Before stage I, Smart2 kept the base path and added owner columns below concrete descendants.
                try (var sql = db.connect()) {
                    var attributes = db.table("t_ili2db_attrname");
                    execute(sql, "UPDATE " + attributes + " SET iliname='Inheritance1.TestA.ClassA3.attrA3'"
                            + " WHERE colowner='classa3b' AND sqlname='attra3'");
                    execute(sql, "ALTER TABLE " + db.table("structc3bb")
                            + " ADD COLUMN classc3a_s3 " + (pg ? "BIGINT" : "INTEGER"));
                    execute(sql, "INSERT INTO " + attributes + " (iliname, sqlname, colowner, target) VALUES"
                            + " ('Inheritance1.TestC.ClassC3.s3','classc3a_s3','structc3bb','classc3a')");
                }
                run(creator, 0, "--export", "--models", "Inheritance1", "out.xtf");
            }
            reset();
            run(creator, 0, "--schemaimport", "--modeldir", ".", "--models", "Docu23", "Docu23.ili");
            try (var sql = db.connect()) {
                assertEquals("Docu of 'ClassA'", scalar(sql, pg
                        ? "SELECT obj_description('" + db.schema + ".classa'::regclass)"
                        : "SELECT description FROM gpkg_contents WHERE table_name='classa'"));
            }
            reset();
        }
    }

    private void schema(boolean pg) throws Exception {
        name = (pg ? "ili2pg" : "ili2gpkg") + "-" + System.getProperty("ili2db.reference.version");
        db = new TestDatabase(work, pg ? postgres.container() : null, "catalog");
        var tools = List.of("reference", "replacement");
        for (var dist : tools) unpack(dist);
        for (var file : List.of("Inheritance1.ili", "Enum23b.ili", "Enum23b.xtf")) {
            try (var input = getClass().getResourceAsStream("/ili2db-5.5.2/" + file)) {
                Files.copy(java.util.Objects.requireNonNull(input), work.resolve(file));
            }
        }
        for (var creator : tools) {
            run(creator, 0, "--schemaimport", "--modeldir", ".", "--models", "Inheritance1", "Inheritance1.ili");
            try (var sql = db.connect()) {
                var facts = DbSchemaCatalog.physical(sql, pg, db.schema);
                assertTrue(facts.relations().get("columns").stream().anyMatch(row ->
                        row.get(0).equals("structc2") && row.get(1).equals(pg ? "1" : "0")
                                && row.get(2).equals("classc1a_s1ax")));
                assertPhysicalChecks(sql);
            }
            reset();
        }
        for (boolean smart : List.of(true, false)) {
            for (var creator : tools) {
                for (var writer : tools) {
                    var options = new ArrayList<>(List.of("--schemaimport", "--modeldir", ".", "--models", "Enum23b"));
                    if (!smart) options.addAll(List.of("--noSmartMapping", "--sqlEnableNull",
                            "--defaultSrsAuth", "EPSG", "--defaultSrsCode", "2056"));
                    options.add("Enum23b.ili");
                    run(creator, 0, options.toArray(String[]::new));
                    try (var sql = db.connect()) {
                        var props = DbSchemaCatalog.physical(sql, pg, db.schema).relations().get("column_prop");
                        var domains = props.stream().filter(row -> row.get(3).equals("ch.ehi.ili2db.enumDomain"))
                                .collect(Collectors.toSet());
                        var expected = new java.util.HashSet<List<String>>();
                        for (var type : List.of("classa1", "classa2")) {
                            for (var suffix : List.of("", "a", "b")) {
                                expected.add(List.of("classa1", type, "attr1" + suffix, "ch.ehi.ili2db.enumDomain",
                                        "Enum23b.Enum1" + (type.equals("classa2") ? suffix : "")));
                            }
                        }
                        assertEquals(expected, domains);
                    }
                    run(writer, 0, "--import", "--models", "Enum23b", "Enum23b.xtf");
                    for (var reader : tools) {
                        run(reader, 0, "--export", "--models", "Enum23b", "out.xtf");
                        var basket = child(readDataSection(work.resolve("out.xtf"), 23), "Enum23b.TestA");
                        for (var field : List.of("attr1a", "attr1b")) {
                            assertEquals("Test2", child(child(basket, "Enum23b.TestA.ClassA1"), field).getTextContent());
                            assertEquals("Test2.Test2a", child(child(basket, "Enum23b.TestA.ClassA2"), field).getTextContent());
                        }
                    }
                    reset();
                }
            }
        }
        assertEquals(reference, replacement);
    }

    private void assertPhysicalChecks(java.sql.Connection sql) throws Exception {
        var table = db.table("probe");
        execute(sql, "CREATE TABLE " + table + " (a INTEGER, b INTEGER, PRIMARY KEY(a,b), CHECK(a>0))");
        var before = DbSchemaCatalog.physical(sql, db.postgis, db.schema).relations();
        assertThrows(java.sql.SQLException.class, () -> execute(sql, "INSERT INTO " + table + " VALUES (0,1)"));
        execute(sql, "DROP TABLE " + table);
        execute(sql, "CREATE TABLE " + table + " (a INTEGER, b INTEGER, PRIMARY KEY(b,a), CHECK(a>0))");
        var reversed = DbSchemaCatalog.physical(sql, db.postgis, db.schema).relations();
        assertNotEquals(before.get("indexes"), reversed.get("indexes"));
        execute(sql, "DROP TABLE " + table);
        execute(sql, "CREATE TABLE " + table + " (b INTEGER, a INTEGER, PRIMARY KEY(b,a))");
        var changed = DbSchemaCatalog.physical(sql, db.postgis, db.schema).relations();
        assertNotEquals(reversed.get("columns"), changed.get("columns"));
        String rules = db.postgis ? "constraints" : "rule SQL";
        assertNotEquals(reversed.get(rules), changed.get(rules));
    }

    @Test void operationsAndLocalConfiguration() throws Exception {
        name = "ili2gpkg-" + System.getProperty("ili2db.reference.version");
        db = new TestDatabase(work, null, "local");
        for (var file : List.of("Places.ili", "Places.xtf")) {
            try (var input = getClass().getResourceAsStream("/" + file)) {
                Files.copy(java.util.Objects.requireNonNull(input), work.resolve(file));
            }
        }
        Files.writeString(work.resolve("profile.ini"), """
                [CONFIGURATION]
                [ch.ehi.ili2db]
                createBasketCol=true
                createTidCol=true
                sqlEnableNull=true
                """);
        Files.writeString(work.resolve("pre.sql"), "UPDATE item SET amount=7 WHERE amount=0;");
        Files.writeString(work.resolve("post.sql"), "UPDATE item SET amount=8 WHERE amount=3;");
        Files.writeString(work.resolve("other.xtf"), Files.readString(work.resolve("Places.xtf"))
                .replace("BID=\"b", "BID=\"other").replace("TID=\"", "TID=\"x"));
        for (var dist : List.of("reference", "replacement")) {
            unpack(dist);
            run(dist, 0, "--schemaimport", "--modeldir", ".", "--models", "Places", "--defaultSrsCode", "2056",
                    "--noSmartMapping", "--metaConfig", "profile.ini", "Places.ili");
            run(dist, 0, "--import", "--models", "Places", "--importTid", "--importBid", "--dataset", "ctrl",
                    "--importBatchSize", "2", "--preScript", "pre.sql", "--postScript", "post.sql", "Places.xtf");
            for (var action : List.of("--import", "--replace")) {
                run(dist, 0, action, "--models", "Places", "--importTid", "--importBid", "--dataset", "other", "other.xtf");
                try (var sql = db.connect()) {
                    assertEquals("11", scalar(sql, "SELECT sum(amount) FROM item"));
                }
            }
            run(dist, 0, "--delete", "--models", "Places", "--dataset", "other");
            try (var sql = db.connect()) {
                assertEquals("8", scalar(sql, "SELECT sum(amount) FROM item"));
                assertEquals("ctrl", scalar(sql, "SELECT datasetname FROM t_ili2db_dataset"));
            }
            run(dist, 0, "--export", "--models", "Places", "--dataset", "ctrl", "--logtime", "--verbose",
                    "--log", "out.log", "--exportFetchSize", "1", "out.xtf");
            assertTrue(Files.readString(work.resolve("out.xtf")).contains(">8<"));
            assertTrue(Files.readString(work.resolve("out.log")).matches("(?s).*\\d{4}-\\d{2}-\\d{2}.*export done.*"));
            Files.delete(work.resolve("out.log"));
            reset();
        }
        assertEquals(reference, replacement);
    }

    @Test void retiredFlagsFailBeforeCreatingTheTarget() throws Exception {
        for (String flag : List.of("--skipReferenceErrors", "--ver4-translation", "--disableBoundaryRecoding")) {
            var target = work.resolve("retired.gpkg");
            var result = InstalledTool.run(new TestDatabase(work, null, "retired"),
                    List.of("schemaimport", "--db-file", target.toString(), flag, "model.ili"));
            assertEquals(2, result.code(), result::diagnostics);
            assertTrue(result.diagnostics().contains("Unsupported option"), result::diagnostics);
            assertFalse(Files.exists(target));
        }
    }

    @Test void boundAndStrictProfilesReadIdenticalBytes() throws Exception {
        name = "ili2gpkg-" + System.getProperty("ili2db.reference.version");
        db = new TestDatabase(work, null, "headers");
        for (var dist : List.of("reference", "replacement")) unpack(dist);
        for (var model : List.of("SimpleStruct23", "Array23")) {
            for (String file : List.of(model + ".ili", model + "a.xtf")) {
                try (var input = getClass().getResourceAsStream("/ili2db-5.5.2/" + file)) {
                    Files.copy(java.util.Objects.requireNonNull(input), work.resolve(file));
                }
            }
            var source = work.resolve(model + "a.xtf");
            var bytes = Files.readAllBytes(source);
            for (var dist : List.of("reference", "replacement")) {
                run(dist, 0, "--schemaimport", "--modeldir", ".", "--models", model, model + ".ili");
                // The SDK still offers strict decoding. CLI 2 always binds to stored model versions.
                var token = guru.interlis.execution.CancellationToken.none();
                var plan = DbModelSources.compile(List.of(model),
                        List.of(SchemaSources.readSource(work.resolve(model + ".ili"))), "model files", token).plan();
                var strict = assertThrows(guru.interlis.xtf23.Xtf23Exception.class, () -> {
                    try (var input = Files.newInputStream(source);
                         var reader = guru.interlis.xtf23.Xtf23Reader.forIli2db(plan, input)) {
                        while (reader.readNext(token).isPresent()) { /* consume the complete strict stream */ }
                    }
                });
                assertTrue(strict.getMessage().contains(model.equals("SimpleStruct23") ? "Repeated" : "version conflicts"),
                        strict::getMessage);
                if (dist.equals("replacement")) {
                    var invalid = Files.writeString(work.resolve("invalid.xtf"), Files.readString(source) + "<trailing/>");
                    var rejected = InstalledTool.run(db, List.of("import",
                            "--db-file", db.file.toString(), "--model", model, invalid.toString()));
                    assertEquals(1, rejected.code(), rejected::diagnostics);
                    try (var sql = db.connect()) {
                        assertEquals("0", scalar(sql, "SELECT count(*) FROM t_ili2db_dataset"));
                    }
                }
                String log = run(dist, 0, "--import", "--modeldir", "%ILI_FROM_DB", source.getFileName().toString());
                if (model.equals("Array23") && dist.equals("replacement")) {
                    assertTrue(log.contains("2015-12-03, bound to 2016-09-17"), log);
                }
                run(dist, 0, "--export", "--models", model, "out.xtf");
                if (model.equals("SimpleStruct23")) {
                    String xml = Files.readString(work.resolve("out.xtf"));
                    assertTrue(xml.indexOf(">me<") >= 0 && xml.indexOf(">do<") > xml.indexOf(">me<"), xml);
                }
                assertArrayEquals(bytes, Files.readAllBytes(source));
                reset();
            }
        }
        assertEquals(reference, replacement);
    }

    private void compare(boolean pg) throws Exception {
        name = (pg ? "ili2pg" : "ili2gpkg") + "-" + System.getProperty("ili2db.reference.version");
        db = new TestDatabase(work, pg ? postgres.container() : null, "exchange");
        for (String file : List.of("Assoc1.ili", "Assoc1a.xtf", "Assoc1b.xtf", "Assoc1z.xtf", "Rounding24.ili", "Rounding24.xtf")) {
            try (var stream = getClass().getResourceAsStream("/ili2db-5.5.2/" + file)) {
                Files.copy(java.util.Objects.requireNonNull(stream), work.resolve(file));
            }
        }
        Files.writeString(work.resolve("other.xtf"), Files.readString(work.resolve("Assoc1b.xtf"))
                .replace("BID=\"Assoc1.Test\"", "BID=\"other\"")
                .replace("TID=\"", "TID=\"x").replace("REF=\"", "REF=\"x"));
        for (String dist : List.of("reference", "replacement")) {
            unpack(dist);
            assertTrue(run(dist, 0, "--help").contains(dist.equals("reference") ? "--schemaimport" : "schemaimport"));
            assertTrue(run(dist, 0, "--version").contains(dist.equals("reference") ? "5.5.2" : System.getProperty("interlis.db.version")));
            run(dist, dist.equals("reference") ? 1 : 2, "--unknown");
            run(dist, dist.equals("reference") ? 1 : 2, "--modeldir", ".");
        }
        for (String dist : List.of("reference", "replacement")) {
            String other = dist.equals("reference") ? "replacement" : "reference";
            run(dist, 0, "--schemaimport", "--modeldir", ".", "--createTidCol=false", "Assoc1.ili");
            run(dist, 0, "--import", "--modeldir", "%ILI_FROM_DB", "Assoc1b.xtf");
            assertLinks();
            run(dist, 0, "--export", "--models", "Assoc1", "out.xtf");
            assertOutput(false);
            run(other, 0, "--export", "--models", "Assoc1", "out.xtf");
            assertOutput(false);
            run(other, 1, "--export", "--models", "Assoc1", "--exportTid", "bad.xtf");
            reset();

            run(dist, 0, "--schemaimport", "--models", "Assoc1", "--modeldir", ".", "--createTidCol",
                    "--createBasketCol", "--createImportTabs", "Assoc1.ili");
            run(dist, 0, "--import", "--models", "Assoc1", "--dataset", "test", "--importTid", "--importBid",
                    "--log", "ok.log", "Assoc1b.xtf");
            assertTrue(Files.readString(work.resolve("ok.log")).contains("...import done"));
            Files.delete(work.resolve("ok.log"));
            assertLinks();
            String ids = ids();
            run(dist, 0, "--update", "--dataset", "test", "--importTid", "--importBid", "Assoc1a.xtf");
            assertEquals(ids, ids());
            run(dist, 0, "--export", "--dataset", "test", "--exportTid", "out.xtf");
            assertOutput(true);
            run(other, 0, "--validate", "--dataset", "test");
            run(other, 0, "--update", "--dataset", "test", "--importTid", "--importBid", "Assoc1b.xtf");
            assertEquals(ids, ids());
            run(other, 0, "--export", "--baskets", "Assoc1.Test", "--exportTid", "out.xtf");
            assertOutput(true);
            var before = counts();
            assertTrue(run(dist, 1, "--import", "--dataset", "bad", "--log", "bad.log", "Assoc1z.xtf").contains("Error:"));
            assertTrue(Files.readString(work.resolve("bad.log")).contains("Error:"));
            Files.delete(work.resolve("bad.log"));
            assertEquals(before, counts());
            assertEquals(ids, ids());
            reset();
            run(dist, 0, "--schemaimport", "--createBasketCol", "--createTidCol", "Assoc1.ili");
            run(dist, 0, "--import", "--dataset", "pair", "--importTid", "--importBid",
                    "--log", "pair.log", "Assoc1b.xtf;other.xtf");
            run(dist, 0, "--export", "--baskets", "Assoc1.Test;other", "--exportTid", "--log", "pair.log", "out.xtf");
            assertEquals(2, children(readDataSection(work.resolve("out.xtf"), 23)).size());
            assertTrue(Files.readString(work.resolve("pair.log")).contains("...export done"));
            run(dist, 0, "--import", "--dataset", "anonymous", "--importTid=false", "--importBid=false", "Assoc1a.xtf");
            run(dist, 0, "--export", "--dataset", "anonymous", "--exportTid=false", "out.xtf");
            var anonymous = child(readDataSection(work.resolve("out.xtf"), 23), "Assoc1.Test");
            assertTrue(anonymous.getAttribute("BID").matches("[0-9]+"));
            assertTrue(child(anonymous, "Assoc1.Test.ClassA1").getAttribute("TID").matches("[0-9]+"));
            run(dist, 1, "--export", "--dataset", "anonymous", "--exportTid", "bad.xtf");
            reset();
            for (boolean disabled : List.of(false, true)) {
                run(dist, 0, "--import", "--modeldir", ".", "--doSchemaImport", "--disableRounding=" + disabled, "Rounding24.xtf");
                var output = work.resolve("round.xtf");
                assertCliSuccess(db, "export", "Rounding24", null, output);
                String xml = Files.readString(output);
                assertTrue(xml.contains(disabled ? ">2460001.00049<" : ">2460001.0<"), xml);
                assertTrue(xml.contains(disabled ? ">2460002.0005<" : ">2460002.001<"), xml);
                assertTrue(xml.contains(disabled ? ">2460005.00049<" : ">2460005.0<"), xml);
                reset();
            }
        }
        assertEquals(reference, replacement);
    }

    private void reset() throws Exception {
        if (db.postgis) {
            try (var connection = db.connect(); var statement = connection.createStatement()) {
                statement.execute("DROP SCHEMA " + db.schema + " CASCADE");
            }
        } else Files.delete(db.file);
    }

    private void assertLinks() throws Exception {
        try (var connection = db.connect()) {
            String joins = " FROM " + db.table("a2b1") + " l JOIN " + db.table("classa1")
                    + " a ON l.a1=a.t_id JOIN " + db.table("classb1") + " b ON l.b1=b.t_id";
            assertEquals("2", scalar(connection, "SELECT count(*)" + joins));
            assertEquals("2", scalar(connection, "SELECT count(distinct a.t_type)" + joins));
            assertEquals("1", scalar(connection, "SELECT count(*) FROM " + db.table("classb2")
                    + " b JOIN " + db.table("classa2") + " a ON b.a2=a.t_id JOIN " + db.table("structa2") + " s ON s.refa2=a.t_id"));
        }
    }

    private String ids() throws Exception {
        var ids = new ArrayList<String>();
        try (var connection = db.connect(); var statement = connection.createStatement()) {
            for (String table : List.of("classa1", "classb1", "classa2", "classb2", "classa3", "classb3", "t_ili2db_basket")) {
                try (var rows = statement.executeQuery("SELECT t_id,t_ili_tid FROM " + db.table(table) + " ORDER BY t_id")) {
                    while (rows.next()) ids.add(rows.getString(1) + ":" + rows.getString(2));
                }
            }
        }
        assertEquals(8, ids.size());
        return ids.toString();
    }

    private List<String> counts() throws Exception {
        var counts = new ArrayList<String>();
        try (var sql = db.connect()) {
            for (String table : List.of("classa1", "a2b1", "t_ili2db_dataset", "t_ili2db_import", "t_ili2db_import_basket")) {
                counts.add(scalar(sql, "SELECT count(*) FROM " + db.table(table)));
            }
        }
        return counts;
    }

    private void assertOutput(boolean preserved) throws Exception {
        assertAssoc1Output(work.resolve("out.xtf"), preserved);
    }

    static void assertAssoc1Output(Path output, boolean preserved) throws Exception {
        var basket = child(readDataSection(output, 23), "Assoc1.Test");
        assertEquals("Assoc1.Test", basket.getAttribute("BID"));
        var a = child(basket, "Assoc1.Test.ClassA1").getAttribute("TID");
        var sub = child(basket, "Assoc1.Test.ClassA1b").getAttribute("TID");
        var b = child(basket, "Assoc1.Test.ClassB1").getAttribute("TID");
        if (preserved) assertEquals(List.of("a1", "a1b", "b1"), List.of(a, sub, b));
        else for (String tid : List.of(a, sub, b)) assertTrue(tid.matches("[0-9]+"), tid);
        var links = children(basket).stream().filter(e -> e.getLocalName().endsWith(".a2b1")).toList();
        assertEquals(2, links.size());
        assertEquals(Set.of(a, sub), links.stream().map(l -> child(l, "a1").getAttribute("REF")).collect(Collectors.toSet()));
        for (var link : links) assertEquals(b, child(link, "b1").getAttribute("REF"));
        var owner = child(basket, "Assoc1.Test.ClassB2");
        var target = child(basket, "Assoc1.Test.ClassA2").getAttribute("TID");
        assertEquals(target, child(owner, "a2").getAttribute("REF"));
        assertEquals(target, child(child(child(owner, "strA2"), "Assoc1.Test.StructA2"), "refa2").getAttribute("REF"));
    }

    private void unpack(String dist) throws IOException {
        unpack(work, name, dist);
    }

    static void unpack(Path work, String name, String dist) throws IOException {
        Path directory = Files.createDirectory(work.resolve(dist));
        if (dist.equals("replacement")) {
            assertTrue(Files.isExecutable(InstalledTool.script(name.startsWith("ili2pg-") ? "postgis" : name.startsWith("ili2duckdb-") ? "duckdb" : "gpkg")));
            return;
        }
        var archive = Path.of(System.getProperty("ili2db.reference.dir"), name + ".zip");
        try (var zip = new ZipInputStream(Files.newInputStream(archive))) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                var file = directory.resolve(entry.getName()).normalize();
                if (!file.startsWith(directory)) throw new IOException("Unsafe distribution path");
                if (entry.isDirectory()) continue;
                Files.createDirectories(file.getParent());
                Files.copy(zip, file);
            }
        }
    }

    private String run(String dist, int expected, ToolCall call) throws Exception {
        return run(dist, expected, call.arguments(dist.equals("reference")));
    }

    private String run(String dist, int expected, String... args) throws Exception {
        // Keep the same working directory when switching installations.
        var installed = work.resolve("installed");
        Files.move(work.resolve(dist), installed);
        Files.deleteIfExists(work.resolve("out.xtf"));
        var negativeExport = expected != 0 && args[0].equals("--export");
        var destination = work.resolve("bad.xtf");
        byte[] previous = {1, 7, 9};
        if (negativeExport) Files.write(destination, previous);
        var command = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-Duser.home=" + work, "-jar", "installed/" + name + ".jar"));
        if (!List.of("--version", "--help", "--unknown").contains(args[0])) {
            command.addAll(db.postgis ? db.referenceOptions() : List.of("--dbfile", db.file.getFileName().toString()));
        }
        command.addAll(List.of(args));
        Path stdout = work.resolve(++runs + ".out");
        Path stderr = work.resolve(runs + ".err");
        var process = InstalledTool.process(dist.equals("reference"), command, work).directory(work.toFile()).redirectOutput(stdout.toFile())
                .redirectError(stderr.toFile()).start();
        try {
            assertTrue(process.waitFor(60, TimeUnit.SECONDS), "Timed out: " + args[0]);
            String log = logText(stderr, db.password);
            assertEquals(expected, process.exitValue(), () -> dist + " " + args[0] + " " + log);
            if (dist.equals("replacement") && List.of("--help", "--version").contains(args[0])) {
                assertTrue(log.isBlank(), log);
                return Files.readString(stdout);
            }
            assertEquals(0, Files.size(stdout), () -> dist + " " + args[0]);
            if (negativeExport) {
                if (dist.equals("replacement")) assertArrayEquals(previous, Files.readAllBytes(destination));
                else assertFalse(java.util.Arrays.equals(previous, Files.readAllBytes(destination)),
                        "Revisit the documented 5.5.2 overwrite difference if the reference changes");
            }
            if (args[0].equals("--modeldir") && dist.equals("replacement")) {
                assertTrue(log.contains("Unknown command"), log);
                assertEquals("function not supported", reference.get(List.of(args)).stderr());
                reference.remove(List.of(args));
                return log;
            }
            if (!args[0].equals("--version") && !args[0].equals("--help")) {
                var key = List.of(args);
                int logIndex = key.indexOf("--log");
                var fileSignal = logIndex < 0 ? "" : signal(logText(work.resolve(args[logIndex + 1]), db.password));
                var channels = new Channels(signal(log), fileSignal);
                var prior = (dist.equals("reference") ? reference : replacement).putIfAbsent(key, channels);
                if (prior != null) assertEquals(prior, channels);
            }
            return log;
        } finally {
            process.destroyForcibly();
            Files.move(installed, work.resolve(dist));
        }
    }
}
