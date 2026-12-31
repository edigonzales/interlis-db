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

    @Test void syntaxesShareTargetsAndSelectionsButKeepDefaultsAndOrder() throws Exception {
        String[] args = {"--models", "B;A", "--dbfile", "data.gpkg", "--export", "--baskets", "second;first",
                "--exportTid=false", "output.xtf"};
        var compatible = Ili2dbCli.parse(Profile.ILI2GPKG, args).resolve(CancellationToken.none());
        var nativeRequest = Main.resolve("export", "--gpkg", "data.gpkg", "--model", "B", "--model", "A",
                "--basket", "second", "--basket", "first", "output.xtf");
        assertEquals(nativeRequest.target(), compatible.target());
        assertEquals(nativeRequest.models(), compatible.models());
        var query = assertInstanceOf(ExportData.class, compatible.command()).query();
        var original = assertInstanceOf(ExportData.class, nativeRequest.command()).query();
        assertEquals(original.baskets(), query.baskets());
        assertEquals(List.of(args), compatible.arguments());
        assertEquals(IdPolicy.ROW_ID, query.ids());
        assertTrue(query.validate());
        assertFalse(original.validate());
        assertEquals(IdPolicy.NATIVE, original.ids());
        assertThrows(IllegalArgumentException.class, () -> Main.resolve("export", "--gpkg", "x", "--model", "M",
                "--topic", "M.Data", "--basket", "b", "out"));
        var combined = Ili2dbCli.parse(Profile.ILI2GPKG,
                "--export", "--dbfile", "x", "--topics", "M.Data", "--baskets", "b", "out").resolve(CancellationToken.none());
        var filters = assertInstanceOf(ExportData.class, combined.command()).query();
        assertTrue(filters.hasCombinedFilters());
        assertFalse(filters.primarySelection().hasCombinedFilters());
        assertEquals(List.of("M.Data"), filters.topics());
        assertEquals(List.of("b"), filters.primarySelection().baskets());
        assertTrue(filters.primarySelection().topics().isEmpty());
    }

    @Test void importDefaultsAreAnExplicitMigrationDecision() throws Exception {
        var file = Files.writeString(work.resolve("delivery.xtf"), "");
        var direct = Main.resolve("import", "--gpkg", "data.gpkg", "--model", "M", "--basket", "b", file.toString());
        var b = assertInstanceOf(ImportData.class, direct.command()).delivery();
        assertEquals(Origin.COMMAND_LINE, direct.modelOrigin());
        assertEquals(List.of("M"), direct.models());
        assertEquals(new ImportSession.InputSelection(java.util.Set.of("b"), java.util.Set.of()), b.selection());
        assertEquals(List.of(true, true, false, false), List.of(b.importTid(), b.importBid(), b.validate(), b.round()));
        for (var profile : List.of(Profile.ILI2GPKG, Profile.ILI2PG, Profile.ILI2DUCKDB, Profile.ILI2FILEGDB)) {
            var args = new java.util.ArrayList<>(profile == Profile.ILI2PG
                    ? List.of("--dbdatabase", "gis", "--dbusr", "editor") : List.of("--dbfile", "data.gdb"));
            args.addAll(List.of("--import", "--models", "M", "--baskets", "b", file.toString()));
            var legacy = Ili2dbCli.parse(profile, args.toArray(String[]::new)).resolve(CancellationToken.none());
            var a = assertInstanceOf(ImportData.class, legacy.command()).delivery();
            assertEquals(direct.modelOrigin(), legacy.modelOrigin());
            assertEquals(direct.models(), legacy.models());
            assertEquals(a.selection(), b.selection());
            assertEquals(List.of(false, false, true, true), List.of(a.importTid(), a.importBid(), a.validate(), a.round()));
        }
    }

    @Test void nativeMutationsKeepTheirOwnRequirements() {
        for (String operation : List.of("update", "replace", "import")) {
            var command = Main.resolve(operation, "--gpkg", "file", "--model", "M", "--dataset", "d", "a", "b").command();
            var delivery = switch (operation) {
                case "update" -> assertInstanceOf(UpdateBaskets.class, command).delivery();
                case "replace" -> assertInstanceOf(ReplaceDataset.class, command).delivery();
                default -> assertInstanceOf(ImportData.class, command).delivery();
            };
            assertEquals(List.of("a", "b"), delivery.files().stream().map(DbTransfer.InputFile::argument).toList());
            assertTrue(delivery.importTid() && delivery.importBid());
            assertFalse(delivery.validate() || delivery.round());
        }
        assertInstanceOf(DeleteDataset.class, Main.resolve("delete", "--gpkg", "x", "--model", "M", "--dataset", "d").command());
        var error = new StringWriter();
        assertEquals(2, Main.run(new String[]{"update", "--gpkg", "x", "--model", "M", "input.xtf"},
                new PrintWriter(new StringWriter()), new PrintWriter(error), null, CancellationToken.none()));
        assertTrue(error.toString().startsWith("update and replace require --dataset\nUsage: interlis-db"));
    }

    @Test void invalidCallsKeepProfileSpecificExitCodesAndDiagnostics() {
        record Invalid(String nativeArgs, String compatibleArgs, String nativeError, String compatibleError) { }
        var conflicts = "Choose one of --dataset, --basket or --topic";
        var cases = List.of(
                new Invalid("export --model M --basket b --dataset d out", "--validate --models M --baskets b --dataset d",
                        conflicts, "Choose one of --dataset, --baskets or --topics"),
                new Invalid("export --model M --topic M.T --basket b out", "--validate --models M --topics M.T --baskets b",
                        conflicts, "Choose one of --dataset, --baskets or --topics"),
                new Invalid("export out", "--export out", "An XTF path and --model are required", "no models given"),
                new Invalid("update --model M in", "--update --models M in", "update and replace require --dataset",
                        "Update requires --dataset"),
                new Invalid("schemaimport", "--schemaimport", "An .ili path and --model are required", "no models given"),
                new Invalid("import --model M --create-tid-col in", "--import --models M --createFk in",
                        "--create-tid-col is only valid with schemaimport", "--createFk is unsupported with --import"),
                new Invalid("import --model M --model M in", "--import --models M;M in",
                        "Repeated model M", "Expected distinct non-empty list entries"),
                new Invalid("import --model M --dataset", "--import --models M --dataset",
                        "Missing value for --dataset", "Missing value for --dataset"));
        for (var invalid : cases) {
            var err = new StringWriter();
            var out = new StringWriter();
            String[] nativeArgs = invalid.nativeArgs().replaceFirst(" ", " --gpkg x ").split(" ");
            if (nativeArgs.length == 1) nativeArgs = new String[]{nativeArgs[0], "--gpkg", "x"};
            assertEquals(2, Main.run(nativeArgs, new PrintWriter(out), new PrintWriter(err), null, CancellationToken.none()));
            assertEquals("", out.toString());
            assertEquals(invalid.nativeError(), err.toString().lines().findFirst().orElseThrow());
            assertTrue(err.toString().contains("Usage: interlis-db"));
            var diagnostic = new StringWriter();
            assertEquals(1, Ili2dbCli.run(Profile.ILI2GPKG, ("--dbfile x " + invalid.compatibleArgs()).split(" "),
                    new PrintWriter(diagnostic), CancellationToken.none()));
            assertEquals("Error: " + invalid.compatibleError(), diagnostic.toString().strip());
        }
    }

    @Test void fileProvidersOwnSchemaDefaultsAndDiagnostics() throws Exception {
        var token = CancellationToken.none();
        for (var profile : List.of(Profile.ILI2GPKG, Profile.ILI2DUCKDB)) {
            var target = Ili2dbCli.parse(profile, "--validate", "--models", "Places", "--dbfile", "missing").resolve(token).target();
            boolean duck = profile == Profile.ILI2DUCKDB;
            assertEquals(duck ? "DuckDB" : "GeoPackage", target.provider().displayName());
            assertEquals(duck ? "main" : null, target.options().schema());
            assertFalse(target.provider().existingDatabase(work));
            assertThrows(DbException.class, () -> Ili2dbCli.parse(profile, "--validate", "--models", "Places", "--dbfile", "data",
                    "--dbhost", "localhost").resolve(token));
        }
        String[] custom = {"--validate", "--models", "Places", "--dbfile", "data", "--dbschema", "custom"};
        assertEquals("custom", Ili2dbCli.parse(Profile.ILI2DUCKDB, custom).resolve(token).target().options().schema());
        assertThrows(DbException.class, () -> Ili2dbCli.parse(Profile.ILI2GPKG, custom).resolve(token));
    }

    @Test void passwordsAreNotRetainedInRequest() throws Exception {
        var request = Ili2dbCli.parse(Profile.ILI2PG, "--dbpwd", "secret", "--dbusr", "tester", "--dbdatabase", "gis",
                "--dbschema", "main", "--validate", "--dataset", "d").resolve(CancellationToken.none());
        assertFalse(request.arguments().contains("secret"));
        assertFalse(request.toString().contains("secret"));
        assertEquals("jdbc:postgresql://localhost:5432/gis", request.target().options().url());
        assertEquals(Origin.STORED, request.modelOrigin());
    }

    @Test void logCannotTruncateTheDatabaseOrOutput() throws Exception {
        Path file = Files.writeString(work.resolve("test.gpkg"), "database");
        Path output = Files.writeString(work.resolve("out.xtf"), "output");
        for (var log : List.of(file, output)) {
            var err = new StringWriter();
            assertEquals(1, Ili2dbCli.run(Profile.ILI2GPKG, new String[]{"--export", "--models", "M",
                    "--dbfile", file.toString(), "--log", log.toString(), output.toString()},
                    new PrintWriter(err), CancellationToken.none()));
            assertTrue(err.toString().contains("Log must be separate"));
            assertEquals("database", Files.readString(file));
            assertEquals("output", Files.readString(output));
        }
    }

    @Test void unsupportedArgumentsNeverOpenTargets() throws Exception {
        var file = work.resolve("new.gpkg");
        for (String bad : List.of("--unknown", "--dbhost", "--exportTid", "--importTid", "--sqlEnableNull=maybe")) {
            var err = new StringWriter();
            assertEquals(1, Ili2dbCli.run(Profile.ILI2GPKG, new String[]{"--schemaimport", "--dbfile", file.toString(),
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
        var cli = Ili2dbCli.parse(Profile.ILI2GPKG, "--schemaimport", "--dbfile", "a.gpkg", "--models", "Survey",
                "--sqlEnableNull=false", "--metaConfig", config.toString(), "--noSmartMapping", "--smart2Inheritance",
                "--coalesceMultiSurface", "--createDatasetCol", "--createFk", "--createFkIdx", "--createMetaInfo",
                "--createEnumTabs", "--createEnumTxtCol", "--createGeomIdx", "--gpkgMultiGeomPerTable", file.toString());
        var schema = assertInstanceOf(EnsureSchema.class, cli.resolve(CancellationToken.none()).command()).create();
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
        for (var key : List.of("--dataset", "--models", "--dbfile", "--log", "--attachmentsPath")) {
            assertThrows(DbException.class, () -> Ili2dbCli.parse(Profile.ILI2GPKG, "--import", key, "one", key, "two", "in.xtf"));
        }
        assertThrows(DbException.class, () -> Ili2dbCli.parse(Profile.ILI2GPKG, "--delete", "--dataset", "a", "--dataset", "b"));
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
            assertThrows(DbException.class, () -> Ili2dbCli.parse(Profile.ILI2GPKG, cli.toArray(String[]::new))
                    .resolve(CancellationToken.none()));
            assertFalse(Files.exists(target));
        }
    }
}
