package guru.interlis.db;

import guru.interlis.db.PostgisTestServer.Backend;
import guru.interlis.execution.CancellationToken;
import guru.interlis.transfer.TransferEvent;
import guru.interlis.transfer.TransferReader;
import guru.interlis.validation.*;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static guru.interlis.db.DbTestSupport.scalar;
import static org.junit.jupiter.api.Assertions.*;

class ValidationStorageTest {
    private static final PostgisTestServer SERVER = new PostgisTestServer();
    @TempDir Path work;
    private DbTestSupport.Target db;

    @AfterAll static void close() { SERVER.close(); }

    @ParameterizedTest
    @CsvSource({"GEOPACKAGE,23", "GEOPACKAGE,24", "POSTGIS,23", "POSTGIS,24"})
    void rollbackAcrossFilesAndBeforePublication(Backend backend, int version) throws Exception {
        db = SERVER.target(work.resolve("check.gpkg"), backend);
        var f = new ProfileFixtures(work, version);
        var source = f.source("Checks", """
                CLASS Item =
                  assetcode : MANDATORY TEXT*10;
                  amount : 0 .. 10;
                  UNIQUE assetcode;
                END Item;
                """);
        var a = item(f, "one", "x", 2);
        var b = item(f, "two", "x", 4);
        var bad = item(f, "three", "z", 99);
        var broken = item(f, "four", "y", 5);
        Files.writeString(broken, Files.readString(broken) + "<tail/>");
        run(0, "--schemaimport", "--createBasketCol", "--createTidCol", "--createImportTabs", source.toString());
        var empty = counts();
        assertTrue(run(1, "--import", bad.toString()).contains("Validation failed"));
        assertEquals(empty, counts());
        assertTrue(run(1, "--import", a + ";" + b).contains("UNIQUE"));
        assertEquals(empty, counts());
        assertTrue(run(5, "--import", "--baskets", "one-basket", a + ";" + b).contains("Incomplete validation scope"));
        assertEquals(empty, counts());
        run(1, "--import", a + ";" + broken);
        assertEquals(empty, counts());

        // Force a JDBC failure in the synchronous observer after the first insert.
        try (var connection = db.connect(); var sql = connection.createStatement()) {
            sql.execute("CREATE UNIQUE INDEX reject_duplicates ON " + db.table("item") + " (assetcode)");
        }
        assertTrue(run(1, "--import", a + ";" + b).contains("SQL code"));
        assertEquals(empty, counts());
        run(0, "--import", "--dataset", "good", a.toString());
        var committed = counts();
        assertEquals(List.of("1", "1", "1", "1"), committed);
        run(0, "--validate", "--dataset", "good");
        assertEquals(committed, counts());
        run(1, "--import", "--dataset", "invalid", bad.toString());
        assertEquals(committed, counts());
        run(0, "--import", "--disableValidation", "--dataset", "invalid", bad.toString());
        var invalid = counts();
        compareCursorAndEvents();
        var output = Files.writeString(work.resolve("result.xtf"), "prior");
        assertTrue(run(1, "--validate", "--dataset", "invalid").contains("Validation failed"));
        run(1, "--export", "--dataset", "invalid", output.toString());
        assertEquals("prior", Files.readString(output));
        assertEquals(invalid, counts());
        run(0, "--export", "--dataset", "invalid", "--disableValidation", output.toString());
        assertTrue(Files.readString(output).contains(">99<"));
    }

    @ParameterizedTest
    @CsvSource({"GEOPACKAGE,23", "POSTGIS,24"})
    void failedCombinedImportLeavesNoSchema(Backend backend, int version) throws Exception {
        db = SERVER.target(work.resolve("failed.gpkg"), backend);
        var f = new ProfileFixtures(work, version);
        f.source("Checks", "CLASS Item = assetcode : TEXT*10; amount : 0 .. 10; END Item;");
        assertTrue(run(1, "--import", "--doSchemaImport", item(f, "fail", "bad", 99).toString()).contains("Validation failed"));
        if (db.postgis) {
            try (var connection = db.connect()) {
                assertEquals("0", scalar(connection, "SELECT count(*) FROM pg_namespace WHERE nspname='" + db.schema + "'"));
            }
        } else assertFalse(Files.exists(db.file));
    }

    @ParameterizedTest
    @CsvSource({"GEOPACKAGE,23", "POSTGIS,24"})
    void missingExternalObjectRollsBackStatistics(Backend backend, int version) throws Exception {
        db = SERVER.target(work.resolve("external.gpkg"), backend);
        var f = new ProfileFixtures(work, version);
        var source = f.source("ExternalData", """
                CLASS Target = END Target;
                CLASS Item = END Item;
                ASSOCIATION Link =
                  Items -- {0..*} Item;
                  Site (EXTERNAL) -- {0..1} Target;
                END Link;
                """);
        var data = f.data("ExternalData", "owner", f.object("ExternalData", "Item", "one", f.reference("Site", "missing")));
        run(0, "--schemaimport", "--sqlEnableNull", "--createBasketCol", "--createTidCol", "--createImportTabs", source.toString());
        var before = counts();
        String message = run(1, "--import", "--importTid", "--importBid", data.toString());
        assertTrue(message.contains("missing") || message.contains("TARGET_MISSING"), message);
        assertEquals(before, counts());
    }

    @ParameterizedTest
    @CsvSource({"GEOPACKAGE,23", "GEOPACKAGE,24", "POSTGIS,23", "POSTGIS,24"})
    void mandatoryExternalRoleChecksTheDeliveredAndStoredTargets(Backend backend, int version) throws Exception {
        db = SERVER.target(work.resolve("required.gpkg"), backend);
        var f = new ProfileFixtures(work, version);
        var model = "RequiredTarget";
        var source = f.source(model, """
                CLASS Site = END Site;
                CLASS Item = END Item;
                ASSOCIATION Assignment =
                  Destination (EXTERNAL) -- {1} Site;
                  Items -- {0..*} Item;
                END Assignment;
                """);
        run(0, "--schemaimport", "--createBasketCol", "--createTidCol", "--createImportTabs", source.toString());
        String target = version == 23 ? "<Destination REF='s' BID='sites'/>" : f.reference("Destination", "s");
        var owners = f.data(model, "owners", f.object(model, "Item", "i1", target)
                + f.object(model, "Item", "i2", target));
        String end = version == 23 ? "</DATASECTION>" : "</i:datasection>";
        String sites = (version == 23 ? "<RequiredTarget.Data BID='sites'>" : "<Data i:bid='sites'>")
                + f.object(model, "Site", "s", "") + (version == 23 ? "</RequiredTarget.Data>" : "</Data>");
        var together = Files.writeString(work.resolve("together.xtf"), Files.readString(owners).replace(end, sites + end));
        var before = counts();
        assertTrue(run(1, "--import", "--importTid", owners.toString()).contains("Cannot encode reference"));
        assertEquals(before, counts());
        if (version == 23) {
            var wrong = Files.writeString(work.resolve("wrong.xtf"),
                    Files.readString(together).replace("REF='s' BID='sites'", "REF='s' BID='other'"));
            assertTrue(run(1, "--import", "--importTid", "--importBid", wrong.toString()).contains("Wrong target BID"));
            assertEquals(before, counts());
        }
        run(0, "--import", "--importTid", "--importBid", together.toString());
        try (var sql = db.connect()) {
            assertEquals("2", scalar(sql, "SELECT count(*) FROM " + db.table("item") + " i JOIN "
                    + db.table("site") + " s ON i.destination=s.t_id WHERE s.t_ili_tid='s' AND i.t_basket<>s.t_basket"));
            DbTestSupport.execute(sql, "INSERT INTO " + db.table("site")
                    + " (t_id, t_basket, t_ili_tid) SELECT 9999, t_basket, t_ili_tid FROM " + db.table("site"));
        }
        var committed = counts();
        var another = f.data(model, "other", f.object(model, "Item", "i3", f.reference("Destination", "s")));
        assertTrue(run(1, "--import", "--importTid", another.toString()).contains("Ambiguous stored reference target"));
        assertEquals(committed, counts());
    }

    /** A test-only materialized cursor gives an independent readInput baseline for the same SQL snapshot. */
    private void compareCursorAndEvents() throws Exception {
        var token = CancellationToken.none();
        var models = List.of("Checks");
        try (var read = db.open(BackendProfile.Access.EXPORT)) {
            var mapping = DbSchemaReader.read(read, models, token);
            var plan = assertInstanceOf(ValidationPlanningResult.Ready.class,
                    ValidationPlanner.plan(mapping.plan(), ValidationProfile.DATASET)).plan();
            var descriptor = new InputDescriptor(new InputId("comparison"), InputRole.PRIMARY);
            var events = new ArrayList<TransferEvent>();
            new DbEventSource(read, mapping, events::add, token).emit(models, List.of(), List.of(), List.of(), List.of());
            ValidationReport expected;
            try (var storage = new InMemoryValidationStorage();
                 var session = DatasetValidator.session(plan, DatasetOptions.defaults(), storage);
                 var cursor = new TransferReader(mapping.plan()) {
                     private final java.util.Iterator<TransferEvent> rows = events.iterator();
                     @Override protected Optional<TransferEvent> readEvent(CancellationToken cancellation) {
                         return rows.hasNext() ? Optional.of(rows.next()) : Optional.empty();
                     }
                     @Override protected void release() { }
                 }) {
                session.readInput(descriptor, cursor, token);
                expected = session.finish(token);
                assertEquals(1, expected.detectedViolations());
            }
            try (var storage = new InMemoryValidationStorage();
                 var session = DatasetValidator.session(plan, DatasetOptions.defaults(), storage)) {
                session.<java.sql.SQLException>readEvents(descriptor, mapping.plan(), basket -> true,
                        receiver -> new DbEventSource(read, mapping, receiver::accept, token)
                                .emit(models, List.of(), List.of(), List.of(), List.of()), token);
                assertEquals(expected, session.finish(token));
            }
        }
    }

    @org.junit.jupiter.api.Test
    void sharedValidatorConfiguration() throws Exception {
        Path file = work.resolve("config.gpkg");
        db = SERVER.target(file, Backend.GEOPACKAGE);
        var f = new ProfileFixtures(work, 24);
        var source = f.source("Checks", """
                CLASS Item =
                  amount : MANDATORY 0 .. 10;
                  MANDATORY CONSTRAINT Positive: amount > 0;
                END Item;
                """);
        var data = f.data("Checks", "bad", f.object("Checks", "Item", "one", "<amount>0</amount>"));
        run(0, "--schemaimport", "--createTidCol", "--createBasketCol", "--createImportTabs", source.toString());
        var empty = counts();
        var base = Files.writeString(work.resolve("base.ini"), """
                [ch.ehi.ilivalidator]
                models=Checks
                allObjectsAccessible=true
                [PARAMETER]
                additionalModels=Absent
                [interlis.validator]
                language=de
                """);
        var messages = Files.writeString(work.resolve("messages.ini"), """
                ["Checks.Data.Item.Positive"]
                message_fr="Montant positif requis"
                message_de="Positiver Betrag erforderlich"
                """);
        var config = Files.writeString(work.resolve("checks.ini"), "\ufeff" + """
                !! The same local profile works with the validator and both DB entry points.
                [CONFIGURATION]
                baseConfig=file:base.ini
                org.interlis2.validator.config=file:messages.ini
                [PARAMETER]
                additionalModels=NULL
                validation=on
                [interlis.validator.model.Other]
                additionalModels=Absent
                [interlis.validator]
                language=fr
                """);
        var err = new StringWriter();
        int status = Main.run(new String[]{"import", "--backend", "gpkg", "--db-file", file.toString(), "--config", config.toString(), data.toString()},
                new PrintWriter(err), new PrintWriter(err), null, CancellationToken.none());
        assertEquals(1, status, err.toString());
        assertTrue(err.toString().contains("Montant positif requis"), err.toString());
        assertEquals(empty, counts());
        String log = run(1, "--import", "--validConfig", config.toString(), data.toString());
        assertTrue(log.contains("Montant positif requis"), log);
        var job = Files.writeString(work.resolve("job.ini"), "[CONFIGURATION]\norg.interlis2.validator.config=" + config
                + "\n[ch.ehi.ili2db]\ndisableValidation=true\nmodels=Checks\n");
        log = run(1, "--import", "--metaConfig", job.toString(), "--disableValidation=false", data.toString());
        assertTrue(log.contains("Montant positif requis"), log);
        log = run(1, "--import", "--validConfig", base.toString(), data.toString());
        assertTrue(log.contains("Absent"), log);
        assertEquals(empty, counts());
        String original = Files.readString(messages);
        run(2, "--export", "--validConfig", config.toString(), messages.toString());
        for (var input : List.of(config, messages, base)) {
            String inactive = run(2, "--export", "--metaConfig", job.toString(), input.toString());
            assertTrue(inactive.contains("Output conflicts"), inactive);
        }
        var output = new StringWriter();
        assertEquals(2, Main.run(new String[]{"export", "--backend", "gpkg", "--db-file", file.toString(), "--config", config.toString(), "--output", messages.toString()},
                new PrintWriter(output), new PrintWriter(output), null, CancellationToken.none()));
        assertTrue(output.toString().contains("Output conflicts"), output.toString());
        assertEquals(original, Files.readString(messages));
        run(0, "--import", "--disableValidation", data.toString());
        log = run(1, "--validate", "--metaConfig", job.toString());
        assertTrue(log.contains("Montant positif requis"), log);
    }

    private Path item(ProfileFixtures f, String id, String code, int value) throws Exception {
        return f.data("Checks", id, f.object("Checks", "Item", id, "<assetcode>" + code + "</assetcode><amount>" + value + "</amount>"));
    }

    private List<String> counts() throws Exception {
        var counts = new ArrayList<String>();
        try (var sql = db.connect()) {
            for (var table : List.of("item", "t_ili2db_dataset", "t_ili2db_import", "t_ili2db_import_basket")) {
                counts.add(scalar(sql, "SELECT count(*) FROM " + db.table(table)));
            }
        }
        return counts;
    }

    private String run(int expected, String... arguments) {
        var args = new ArrayList<>(db.referenceOptions());
        args.addAll(List.of(arguments));
        var error = new StringWriter();
        int result = FixtureArguments.run(db.postgis ? "postgis" : "gpkg", args.toArray(String[]::new),
                new PrintWriter(error, true), CancellationToken.none());
        assertEquals(expected, result, () -> arguments[0] + " " + error);
        return error.toString();
    }
}
