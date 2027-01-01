package guru.interlis.db;

import guru.interlis.db.DatabaseCommand.*;
import guru.interlis.execution.CancellationToken;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class DatabaseCommandTest {
    @TempDir Path work;

    @Test void defaultsAndExplicitPoliciesKeepSelectionsAndOrder() throws Exception {
        var compatible = FixtureArguments.request("export", "--backend", "gpkg", "--db-file", "data.gpkg",
                "--model", "B", "--model", "A", "--basket", "second", "--basket", "first", "--output", "output.xtf");
        var nativeRequest = FixtureArguments.request("export", "--backend", "gpkg", "--db-file", "data.gpkg",
                "--model", "B", "--model", "A", "--basket", "second", "--basket", "first", "--output", "output.xtf",
                "--export-id", "auto", "--disable-validation");
        assertEquals(nativeRequest.target(), compatible.target());
        assertEquals(nativeRequest.models(), compatible.models());
        var query = assertInstanceOf(ExportData.class, compatible.command()).query();
        var original = assertInstanceOf(ExportData.class, nativeRequest.command()).query();
        assertEquals(original.baskets(), query.baskets());
        assertEquals(IdPolicy.ROW_ID, query.ids());
        assertTrue(query.validate());
        assertFalse(original.validate());
        assertEquals(IdPolicy.AUTO, original.ids());
        var combined = FixtureArguments.resolve("gpkg",
                "--export", "--dbfile", "x", "--topics", "M.Data", "--baskets", "b", "out");
        var filters = assertInstanceOf(ExportData.class, combined.command()).query();
        assertTrue(filters.hasCombinedFilters());
        assertFalse(filters.primarySelection().hasCombinedFilters());
        assertEquals(List.of("M.Data"), filters.topics());
        assertEquals(List.of("b"), filters.primarySelection().baskets());
        assertTrue(filters.primarySelection().topics().isEmpty());
    }

    @Test void importDefaultsAreAnExplicitMigrationDecision() throws Exception {
        var file = Files.writeString(work.resolve("delivery.xtf"), "");
        var direct = FixtureArguments.request("import", "--backend", "gpkg", "--import-bid", "--import-tid", "--disable-validation", "--disable-rounding", "--db-file", "data.gpkg", "--model", "M", "--basket", "b", file.toString());
        var b = assertInstanceOf(ImportData.class, direct.command()).delivery();
        assertEquals(Origin.COMMAND_LINE, direct.modelOrigin());
        assertEquals(List.of("M"), direct.models());
        assertEquals(new ImportSession.InputSelection(java.util.Set.of("b"), java.util.Set.of()), b.selection());
        assertEquals(List.of(true, true, false, false), List.of(b.importTid(), b.importBid(), b.validate(), b.round()));
        for (var profile : List.of("gpkg", "postgis", "duckdb", "filegdb")) {
            var args = new java.util.ArrayList<>(profile.equals("postgis")
                    ? List.of("--dbdatabase", "gis", "--dbusr", "editor") : List.of("--dbfile", "data.gdb"));
            args.addAll(List.of("--import", "--models", "M", "--baskets", "b", file.toString()));
            var resolved = new java.util.ArrayList<>(FixtureArguments.product(profile, args).args());
            resolved.add("--explain-config");
            var legacy = FixtureArguments.request(resolved.toArray(String[]::new));
            var a = assertInstanceOf(ImportData.class, legacy.command()).delivery();
            assertEquals(direct.modelOrigin(), legacy.modelOrigin());
            assertEquals(direct.models(), legacy.models());
            assertEquals(a.selection(), b.selection());
            assertEquals(List.of(false, false, true, true), List.of(a.importTid(), a.importBid(), a.validate(), a.round()));
        }
    }

    @Test void mutationsKeepTheirOwnRequirements() throws Exception {
        for (String operation : List.of("update", "replace", "import")) {
            var command = FixtureArguments.request(operation, "--backend", "gpkg", "--import-bid", "--import-tid", "--disable-validation", "--disable-rounding", "--db-file", "file", "--model", "M", "--dataset", "d", "a", "b").command();
            var delivery = switch (operation) {
                case "update" -> assertInstanceOf(UpdateBaskets.class, command).delivery();
                case "replace" -> assertInstanceOf(ReplaceDataset.class, command).delivery();
                default -> assertInstanceOf(ImportData.class, command).delivery();
            };
            assertEquals(List.of("a", "b"), delivery.files().stream().map(DbTransfer.InputFile::argument).toList());
            assertTrue(delivery.importTid() && delivery.importBid());
            assertFalse(delivery.validate() || delivery.round());
        }
        assertInstanceOf(DeleteDataset.class, FixtureArguments.request("delete", "--backend", "gpkg", "--db-file", "x", "--model", "M", "--dataset", "d").command());
        var error = new StringWriter();
        assertEquals(2, Main.run(new String[]{"update", "--backend", "gpkg", "--db-file", "x", "--model", "M", "input.xtf"},
                new PrintWriter(new StringWriter()), new PrintWriter(error), null, CancellationToken.none()));
        assertTrue(error.toString().contains("Expected --dataset"));
    }

    @Test void removedEntryPointsCannotOpenTargets() {
        for (var args : List.of(new String[]{"--import", "--dbfile", "test.gpkg", "data.xtf"},
                new String[]{"import", "--gpkg", "test.gpkg", "data.xtf"},
                new String[]{"--schemaimport", "--dbfile", "test.gpkg", "data.ili"})) {
            assertThrows(DbException.class, () -> CommandLineParser.parse(args));
        }
    }

    @Test void fileProvidersOwnSchemaDefaultsAndDiagnostics() throws Exception {
        var token = CancellationToken.none();
        for (var profile : List.of("gpkg", "duckdb")) {
            var target = FixtureArguments.resolve(profile, "--validate", "--models", "Places", "--dbfile", "missing").target();
            boolean duck = profile.equals("duckdb");
            assertEquals(duck ? "DuckDB" : "GeoPackage", target.provider().displayName());
            assertEquals(duck ? "main" : null, target.options().schema());
            assertFalse(target.provider().existingDatabase(work));
            assertThrows(DbException.class, () -> FixtureArguments.resolve(profile, "--validate", "--models", "Places", "--dbfile", "data",
                    "--dbhost", "localhost"));
        }
        String[] custom = {"--validate", "--models", "Places", "--dbfile", "data", "--dbschema", "custom"};
        assertEquals("custom", FixtureArguments.resolve("duckdb", custom).target().options().schema());
        assertThrows(DbException.class, () -> FixtureArguments.resolve("gpkg", custom));
    }

    @Test void passwordsAreNotRetainedInRequest() throws Exception {
        var request = FixtureArguments.resolve("postgis", "--dbpwd", "secret", "--dbusr", "tester", "--dbdatabase", "gis",
                "--dbschema", "main", "--validate", "--dataset", "d");
        assertTrue(java.util.Arrays.stream(Request.class.getRecordComponents()).noneMatch(c -> c.getName().equals("arguments")));
        assertFalse(request.toString().contains("secret"));
        assertEquals("jdbc:postgresql://localhost:5432/gis", request.target().options().url());
        assertEquals(Origin.STORED, request.modelOrigin());
    }

    @Test void logCannotTruncateTheDatabaseOrOutput() throws Exception {
        Path file = Files.writeString(work.resolve("test.gpkg"), "database");
        Path output = Files.writeString(work.resolve("out.xtf"), "output");
        for (var log : List.of(file, output)) {
            var err = new StringWriter();
            assertEquals(2, FixtureArguments.run("gpkg", new String[]{"--export", "--models", "M",
                    "--dbfile", file.toString(), "--log", log.toString(), output.toString()},
                    new PrintWriter(err), CancellationToken.none()));
            assertTrue(err.toString().contains("Output conflicts"));
            assertEquals("database", Files.readString(file));
            assertEquals("output", Files.readString(output));
        }
    }

    @Test void unsupportedArgumentsNeverOpenTargets() throws Exception {
        var file = work.resolve("new.gpkg");
        for (String bad : List.of("--unknown", "--dbhost", "--exportTid", "--importTid", "--sqlEnableNull=maybe")) {
            var err = new StringWriter();
            assertEquals(2, FixtureArguments.run("gpkg", new String[]{"--schemaimport", "--dbfile", file.toString(),
                    bad, "Model.ili"}, new PrintWriter(err), CancellationToken.none()));
            assertFalse(Files.exists(file));
            assertFalse(err.toString().isBlank());
        }
    }

    @Test void schemaOptionsKeepTheirOrderAndCliOverridesLocalDefaults() throws Exception {
        Path config = Files.writeString(work.resolve("config.ini"), """
                [ch.ehi.ili2db]
                sqlEnableNull=true
                defaultSrsCode=2056
                createBasketCol=true
                """);
        var file = Files.writeString(work.resolve("Survey.ili"), "INTERLIS 2.3; MODEL Survey (en) AT \"https://example.org\" VERSION \"1\" = END Survey.");
        var cli = FixtureArguments.resolve("gpkg", "--schemaimport", "--dbfile", "a.gpkg", "--models", "Survey",
                "--sqlEnableNull=false", "--metaConfig", config.toString(), "--noSmartMapping", "--smart2Inheritance",
                "--coalesceMultiSurface", "--createDatasetCol", "--createFk", "--createFkIdx", "--createMetaInfo",
                "--createEnumTabs", "--createEnumTxtCol", "--createGeomIdx", "--gpkgMultiGeomPerTable", file.toString());
        var schema = assertInstanceOf(EnsureSchema.class, cli.command()).create();
        assertTrue(schema.sqlNotNull());
        assertEquals(2056, schema.schema().defaultEpsg());
        assertTrue(schema.schema().createGeometryIndexes());
        assertFalse(schema.schema().splitGeometries());
        assertEquals(DbInheritance.Profile.SMART2, schema.inheritance());
        assertEquals(java.util.Set.of(Ili2dbLayout.AttributeTransformation.MULTISURFACE), schema.transformations());
        assertEquals(new DbEnumOptions(false, true, false, DbEnumOptions.Lookup.PER_DEFINITION), schema.enumOptions());
        assertEquals(java.util.Set.of(Ili2dbLayout.SchemaOption.BASKET_COLUMN, Ili2dbLayout.SchemaOption.DATASET_COLUMN,
                Ili2dbLayout.SchemaOption.FOREIGN_KEY, Ili2dbLayout.SchemaOption.FOREIGN_KEY_INDEX,
                Ili2dbLayout.SchemaOption.META_INFO), schema.schema().schemaOptions());
    }

    @Test void repeatedOptionsCannotRedirectOrChangeSelection() {
        for (var key : List.of("--dataset", "--model", "--db-file", "--log", "--attachments-path")) {
            assertThrows(DbException.class, () -> CommandLineParser.parse("import", "--backend", "gpkg", key, "one", key, "one", "in.xtf"));
        }
        assertThrows(DbException.class, () -> CommandLineParser.parse("delete", "--backend", "gpkg", "--dataset", "a", "--dataset", "b"));
    }

    @Test void ambiguousSourcesAndUnsafeOperationsFailDuringResolution() throws Exception {
        var target = work.resolve("missing.gpkg");
        var config = Files.writeString(work.resolve("meta.ini"), "[ch.ehi.ili2db]\npreScript=untrusted.sql");
        var reset = Files.writeString(work.resolve("reset.ini"), "[ch.ehi.ili2db]\ndeleteData=true");
        var script = Files.writeString(work.resolve("unsafe.sql"), "UPDATE item SET amount=1; COMMIT;");
        for (var arg : List.of("one", "two")) {
            Files.writeString(work.resolve(arg + ".ili"),
                    "INTERLIS 2.3; MODEL Places (en) AT \"https://example.org\" VERSION \"1\" = END Places.");
        }
        for (String[] args : List.of(new String[]{"--delete"}, new String[]{"--delete", "--dataset", "d", "--topics", "Places.Data"},
                new String[]{"--replace", "a.xtf"}, new String[]{"--import", "--preScript", script.toString(), "a.xtf"},
                new String[]{"--import", "--metaConfig", config.toString(), "a.xtf"},
                new String[]{"--import", "--metaConfig", reset.toString(), "a.xtf"},
                new String[]{"--update", "--dataset", "d", "--deleteData", "a.xtf"},
                new String[]{"--export", "--exportFetchSize", "-1", "out.xtf"},
                new String[]{"--import", "--importBatchSize", "-1", "a.xtf"},
                new String[]{"--schemaimport", "--modeldir", work.toString()})) {
            var cli = new java.util.ArrayList<>(List.of("--dbfile", target.toString(), "--models", "Places"));
            cli.addAll(List.of(args));
            assertThrows(DbException.class, () -> FixtureArguments.resolve("gpkg", cli.toArray(String[]::new)));
            assertFalse(Files.exists(target));
        }
    }
}
