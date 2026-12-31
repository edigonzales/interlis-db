package guru.interlis.db;

import guru.interlis.db.DbTestSupport.Target;
import guru.interlis.db.PostgisTestServer.Backend;
import guru.interlis.execution.CancellationToken;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static guru.interlis.db.DbTestSupport.scalar;
import static org.junit.jupiter.api.Assertions.*;

final class CompatibilityStorageTest {
    private static final PostgisTestServer SERVER = new PostgisTestServer();
    @TempDir Path work;
    @AfterAll static void shutdown() { SERVER.close(); }

    private String run(Target target, int expected, String... args) {
        var cli = new ArrayList<>(target.referenceOptions());
        cli.addAll(List.of("--modeldir", work.toString(), "--models", "Places"));
        cli.addAll(List.of(args));
        var diagnostic = new StringWriter();
        var profile = target.postgis ? DatabaseCommand.Profile.ILI2PG : DatabaseCommand.Profile.ILI2GPKG;
        assertEquals(expected, Ili2dbCli.run(profile, cli.toArray(String[]::new),
                new PrintWriter(diagnostic), CancellationToken.none()), diagnostic::toString);
        return diagnostic.toString();
    }

    private String fixture(String name) throws Exception {
        try (var input = getClass().getResourceAsStream("/" + name)) {
            return new String(java.util.Objects.requireNonNull(input).readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }
    }

    @ParameterizedTest @EnumSource(Backend.class)
    void validationRulesLeaveUnrelatedAndLateViolationsFatal(Backend backend) throws Exception {
        var db = SERVER.target(work.resolve("validation.gpkg"), backend);
        var fixtures = new ProfileFixtures(work, 23);
        var source = fixtures.source("Places", "CLASS Item = Label : MANDATORY TEXT*32; Amount : 0 .. 10; END Item;");
        run(db, 0, "--schemaimport", "--sqlEnableNull", "--createBasketCol", source.toString());
        var relax = Files.writeString(work.resolve("relax.ini"), "[Places.Data.Item.Label]\nmultiplicity=off\n");
        StringBuilder objects = new StringBuilder();
        for (int i = 0; i < 210; i++) objects.append(fixtures.object("Places", "Item", "t" + i, ""));
        objects.append(fixtures.object("Places", "Item", "last", "<Amount>11</Amount>"));
        var data = fixtures.data("Places", "example", objects.toString());
        var result = run(db, 1, "--import", "--validConfig", relax.toString(), data.toString());
        assertTrue(result.contains("VALUE_OUT_OF_RANGE"), result);
        Files.writeString(relax, "[Places.Data.Item.Label]\nmultiplicity=off\n[Places.Data.Item.Amount]\ntype=warning\n");
        assertTrue(run(db, 1, "--import", "--forceTypeValidation", "--validConfig", relax.toString(), data.toString())
                .contains("VALUE_OUT_OF_RANGE"));
        try (var sql = db.connect()) {
            assertEquals("0", scalar(sql, "SELECT count(*) FROM " + db.table("item")));
        }
        assertTrue(run(db, 0, "--import", "--validConfig", relax.toString(), data.toString())
                .contains("Warning: VALUE_OUT_OF_RANGE"));
        run(db, 1, "--validate");
        run(db, 0, "--validate", "--validConfig", relax.toString());
    }

    @ParameterizedTest @EnumSource(Backend.class)
    void partialSmartProfilesPreserveIndependentTransformations(Backend backend) throws Exception {
        var source = new StructureMappingFixtures(work, 24).mixedModel("Places");
        for (String mapping : List.of("--coalesceJson", "--expandStruct")) {
            boolean json = mapping.equals("--coalesceJson");
            String inheritance = json ? "--smart1Inheritance" : "--smart2Inheritance";
            var seed = SERVER.target(work.resolve(mapping + ".gpkg"), backend);
            run(seed, 0, "--schemaimport", "--noSmartMapping", inheritance, mapping, source.toString());
            var config = work.resolve(mapping + ".ini");
            run(seed, 0, "--exportMetaConfig", "--metaConfig", config.toString());
            var lines = Files.readAllLines(config);
            assertTrue(lines.containsAll(List.of("noSmartMapping=true", inheritance.substring(2) + "=true",
                    "coalesceJson=" + json, "expandStruct=" + !json)), lines::toString);
            var copy = SERVER.target(work.resolve(mapping + "-copy.gpkg"), backend);
            run(copy, 0, "--schemaimport", "--metaConfig", config.toString(), source.toString());
            try (var expected = seed.connect(); var actual = copy.connect()) {
                DbSchemaCatalog.physical(expected, seed.postgis(), seed.schema())
                        .assertSameAs(DbSchemaCatalog.physical(actual, copy.postgis(), copy.schema()));
            }
        }
    }

    @ParameterizedTest @EnumSource(Backend.class)
    void metaConfigRoundTripAndScriptBoundaries(Backend backend) throws Exception {
        var db = SERVER.target(work.resolve("source.gpkg"), backend);
        var source = Files.writeString(work.resolve("Places.ili"), fixture("Places.ili"));
        var data = Files.writeString(work.resolve("Places.xtf"), fixture("Places.xtf"));
        run(db, 0, "--schemaimport", "--createBasketCol", "--createTidCol", "--defaultSrsCode", "2056", source.toString());
        Path config = work.resolve("replay.ini");
        run(db, 0, "--exportMetaConfig", "--metaConfig", config.toString());
        var copy = SERVER.target(work.resolve("copy.gpkg"), backend);
        run(copy, 0, "--schemaimport", "--metaConfig", config.toString());
        var script = Files.writeString(work.resolve("change.sql"), "-- modify one item\nUPDATE " + copy.table("item")
                + "\n SET amount=4\n WHERE amount=3;\n");
        run(copy, 0, "--import", "--importTid", "--dataset", "original", "--postScript", script.toString(), data.toString());
        try (var sql = copy.connect()) {
            assertEquals("4", scalar(sql, "SELECT sum(amount) FROM " + copy.table("item") + " WHERE t_ili_tid IS NOT NULL"));
        }
        Files.writeString(script, "UPDATE " + copy.table("item") + " SET amount=7; COMMIT;");
        run(copy, 1, "--delete", "--dataset", "original", "--postScript", script.toString());
        try (var sql = copy.connect()) {
            assertEquals("4", scalar(sql, "SELECT sum(amount) FROM " + copy.table("item")));
        }
    }

    @ParameterizedTest @EnumSource(Backend.class)
    void localRepositoryBatchScriptsAndDatasetIsolation(Backend backend) throws Exception {
        var db = SERVER.target(work.resolve("isolated.gpkg"), backend);
        Files.writeString(work.resolve("delivery-v1.ili"), fixture("Places.ili"));
        String xml = fixture("Places.xtf");
        var file = Files.writeString(work.resolve("input.xtf"), xml);
        var bad = Files.writeString(work.resolve("bad.xtf"), xml.replace(">3<", ">33<"));
        var config = Files.writeString(work.resolve("settings.ini"), """
                [CONFIGURATION]
                [ch.ehi.ili2db]
                noSmartMapping=true
                createBasketCol=true
                createTidCol=true
                createImportTabs=true
                defaultSrsCode=2056
                sqlEnableNull=true
                """);
        var schema = List.of("--import", "--doSchemaImport", "--metaConfig", config.toString(),
                "--importBatchSize", "2", "--dataset", "control", "--importTid", "--importBid");
        var arguments = new ArrayList<>(schema);
        arguments.add(bad.toString());
        assertTrue(run(db, 1, arguments.toArray(String[]::new)).contains("Validation failed"));
        if (db.postgis) {
            try (var sql = db.connect()) {
                assertEquals("0", scalar(sql, "SELECT count(*) FROM pg_namespace WHERE nspname='" + db.schema + "'"));
            }
        } else assertFalse(Files.exists(db.file));
        arguments.set(arguments.size() - 1, file.toString());
        run(db, 0, arguments.toArray(String[]::new));
        String table = db.table("item");
        var pre = Files.writeString(work.resolve("pre.sql"), "UPDATE " + table + " SET amount=7;");
        var post = Files.writeString(work.resolve("post.sql"), "UPDATE " + table + " SET amount=8;\nUPDATE missing_table SET amount=1;");
        var other = Files.writeString(work.resolve("other.xtf"), xml.replace("BID=\"b", "BID=\"other")
                .replace("TID=\"", "TID=\"x").replace("Bern", "Thun"));
        run(db, 1, "--import", "--dataset", "other", "--preScript", pre.toString(), "--postScript", post.toString(), other.toString());
        try (var sql = db.connect()) {
            assertEquals("3", scalar(sql, "SELECT sum(amount) FROM " + table));
            assertEquals("1", scalar(sql, "SELECT count(*) FROM " + db.table("t_ili2db_dataset")));
        }
        Files.writeString(pre, "UPDATE " + table + " SET amount=7 WHERE amount=0;");
        Files.writeString(post, "UPDATE " + table + " SET amount=8 WHERE t_ili_tid='x2';");
        run(db, 0, "--import", "--dataset", "other", "--importTid", "--importBid", "--preScript", pre.toString(),
                "--postScript", post.toString(), other.toString());
        try (var sql = db.connect()) {
            assertEquals("11", scalar(sql, "SELECT sum(amount) FROM " + table));
        }
        run(db, 0, "--replace", "--dataset", "other", "--importTid", "--importBid", other.toString());
        run(db, 0, "--delete", "--dataset", "other");
        try (var sql = db.connect()) {
            assertEquals("3", scalar(sql, "SELECT sum(amount) FROM " + table));
            assertEquals("control", scalar(sql, "SELECT datasetname FROM " + db.table("t_ili2db_dataset")));
        }
        Path log = work.resolve("export.log");
        Path output = work.resolve("result.xtf");
        run(db, 0, "--export", "--dataset", "control", "--exportFetchSize", "1", "--exportTid", "--log",
                log.toString(), "--logtime", "--verbose", output.toString());
        assertTrue(Files.readString(output).contains("Bern"));
        assertTrue(Files.readString(log).matches("(?s).*\\d{4}-\\d{2}-\\d{2} .*export done.*"));
    }

    @ParameterizedTest @EnumSource(Backend.class)
    void strictSchemaRequiresMandatoryTransformedColumns(Backend backend) throws Exception {
        var db = SERVER.target(work.resolve("strict.gpkg"), backend);
        var model = Files.writeString(work.resolve("Places.ili"), """
                INTERLIS 2.4;
                MODEL Places (en) AT "https://example.org" VERSION "1" =
                  TOPIC Data =
                    CLASS Item =
                      !!@ili2db.mapping=ARRAY
                      Labels : LIST {1..*} OF TEXT*10;
                      !!@ili2db.mapping=JSON
                      Notes : LIST {1..*} OF TEXT*10;
                    END Item;
                  END Data;
                END Places.
                """);
        run(db, 0, "--schemaimport", model.toString());
        try (var sql = db.connect()) {
            var columns = new java.util.HashSet<String>();
            var metadata = sql.getMetaData();
            try (var rows = metadata.getColumns(sql.getCatalog(), db.postgis ? db.schema : null, "item", null)) {
                while (rows.next()) {
                    if (rows.getInt("NULLABLE") == java.sql.DatabaseMetaData.columnNoNulls) {
                        columns.add(rows.getString("COLUMN_NAME"));
                    }
                }
            }
            assertTrue(columns.containsAll(List.of("labels", "notes")), columns.toString());
        }
    }
}
