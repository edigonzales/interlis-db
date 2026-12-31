package guru.interlis.db;

import guru.interlis.db.CommandLineParser.Action;
import guru.interlis.db.DatabaseCommand.*;
import guru.interlis.execution.CancellationToken;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static guru.interlis.db.CommandLineParser.parse;
import static org.junit.jupiter.api.Assertions.*;

class CommandResolverTest {
    @TempDir Path work;

    private Path copy(String source) throws IOException {
        try (var stream = getClass().getResourceAsStream("/" + source)) {
            var path = work.resolve(source);
            Files.copy(Objects.requireNonNull(stream), path);
            return path;
        }
    }

    private CommandResolver.Resolved resolve(String... args) throws IOException {
        return CommandResolver.resolve(parse(args), null, CancellationToken.none());
    }

    private Request job(String action, String... rest) throws IOException {
        var args = new ArrayList<>(List.of(action, "--backend", "gpkg", "--db-file", work.resolve("test.gpkg").toString()));
        args.addAll(List.of(rest));
        try (var resolved = resolve(args.toArray(String[]::new))) {
            return resolved.request();
        }
    }

    @Test void grammarMatchesEveryMigrationTargetWithoutHostIo() throws Exception {
        var names = new HashSet<String>();
        for (var action : Action.values()) {
            String help = CommandLineParser.help(action);
            help.lines().filter(l -> l.startsWith("--")).map(l -> l.split("[ \\[]")[0]).forEach(names::add);
            assertEquals(Action.HELP, parse("help", action.command()).action());
        }
        try (var input = getClass().getResourceAsStream("/cli-migration.csv")) {
            for (var row : new String(input.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).lines().skip(1).toList()) {
                String target = row.split(",", 5)[3].split("[ =]")[0];
                if (target.startsWith("--")) assertTrue(names.contains(target), target);
            }
        }
        assertEquals(Action.VERSION, parse("--version", "--json").action());
        assertEquals(Action.HELP, parse("import", "--help").action());
        assertEquals(List.of("-one;two.xtf"), parse("import", "--backend", "gpkg", "--", "-one;two.xtf").inputs());
        assertEquals(Action.IMPORT, parse("import", "--backend", "unknown", "--db-params", "missing").action());
        for (var command : List.of("schemaimport --createBasketCol", "import --model M --model M", "export --model M",
                "validate --clear-data", "delete --dataset a --topic M.T", "update --dataset a --dataset b",
                "replace --with-schema", "export-job-profile --job-profile x --output y", "import --dbpwd secret",
                "schemaimport --mapping none --mapping smart", "delete", "import --import-tid=1",
                "schemaimport --disable-name-optimization --name-by-topic")) {
            assertThrows(DbException.class, () -> parse((command + " --backend gpkg").split(" ")), command);
        }
        assertThrows(DbException.class, () -> parse("import", "--gpkg", "old.gpkg", "test.xtf"));
        assertThrows(DbException.class, () -> parse("--import", "--dbfile", "old.gpkg"));
    }

    @Test void allActionsAndDefaultsResolveBeforeDatabaseAccess() throws Exception {
        var file = copy("Assoc1.ili").toString();
        var transfer = copy("Assoc1a.xtf").toString();
        var ensure = job("schemaimport", file);
        assertEquals(Origin.ILI, ensure.modelOrigin());
        var schema = assertInstanceOf(EnsureSchema.class, ensure.command()).create();
        assertEquals(DbInheritance.Profile.SMART1, schema.inheritance());
        assertEquals(9, schema.transformations().size());
        assertEquals(Nullability.MODEL, schema.nullability());
        assertInstanceOf(ExtendSchema.class, job("schemaimport", "--schema-mode", "extend", file).command());
        var imported = job("import", transfer);
        assertEquals(Origin.HEADER, imported.modelOrigin());
        assertEquals(List.of("Assoc1"), imported.models());
        var delivery = assertInstanceOf(ImportData.class, imported.command()).delivery();
        assertTrue(delivery.validate() && delivery.round());
        assertFalse(delivery.importBid() || delivery.importTid());
        assertInstanceOf(UpdateBaskets.class, job("update", "--dataset", "d", transfer).command());
        assertInstanceOf(ReplaceDataset.class, job("replace", "--dataset", "d", transfer).command());
        assertInstanceOf(DeleteDataset.class, job("delete", "--dataset", "d").command());
        assertInstanceOf(ValidateData.class, job("validate", "--dataset", "d").command());
        var out = job("export", "--dataset", "b", "--dataset", "a", "--output", "out.xtf");
        assertEquals(Origin.STORED, out.modelOrigin());
        var query = assertInstanceOf(ExportData.class, out.command()).query();
        assertEquals(List.of("b", "a"), query.datasets());
        assertEquals(IdPolicy.ROW_ID, query.ids());
        assertInstanceOf(ExportMetaConfig.class, job("export-job-profile", "--output", "job.ini").command());
        assertFalse(Files.exists(work.resolve("test.gpkg")));
    }

    @Test void schemaChoicesAreOrderIndependentAndExplicitFalseSurvives() throws Exception {
        var file = copy("Assoc1.ili").toString();
        var first = job("schemaimport", "--schema-mode", "create", "--expand-struct", "--mapping", "none",
                "--sql-nullability", "strict", "--inheritance", "smart2", "--coalesce-json=false", file);
        var other = job("schemaimport", "--coalesce-json=false", "--inheritance", "smart2", "--mapping", "none",
                file, "--schema-mode", "create", "--expand-struct", "--sql-nullability", "strict");
        var schema = assertInstanceOf(CreateSchema.class, first.command());
        assertEquals(schema, other.command());
        assertEquals(Nullability.STRICT, schema.nullability());
        assertEquals(DbInheritance.Profile.SMART2, schema.inheritance());
        assertEquals(Set.of(Ili2dbLayout.AttributeTransformation.EXPANDED_STRUCTURE), schema.transformations());
        assertTrue(schema.specified().contains(JobOption.COALESCE_JSON));
        var profile = Files.writeString(work.resolve("job.ini"), """
                [ch.ehi.ili2db]
                models=Assoc1
                noSmartMapping=true
                expandStruct=true
                coalesceJson=true
                disableValidation=true
                doSchemaImport=true
                """).toString();
        var xtf = copy("Assoc1a.xtf").toString();
        var combined = job("import", "--job-profile", profile, "--repository", work.toString(),
                "--coalesce-json=false", "--disable-validation=false", xtf);
        var command = assertInstanceOf(ImportWithSchema.class, combined.command());
        assertTrue(command.data().delivery().validate());
        assertEquals(schema.transformations(), command.create().transformations());
        assertThrows(DbException.class, () -> job("import", "--job-profile", profile, "--config", "missing.ini", xtf));
        var data = job("import", "--with-schema=false", "--job-profile", profile, xtf);
        assertFalse(assertInstanceOf(ImportData.class, data.command()).delivery().validate());
        assertThrows(DbException.class, () -> job("import", "--mapping", "none", xtf));
    }

    @Test void providerBindingAndCredentialsStayOutsideTheRequest() throws Exception {
        for (String id : List.of("gpkg", "filegdb", "duckdb")) {
            var path = work.resolve("demo.gdb").toString();
            try (var result = resolve("validate", "--backend", id, "--db-file", path, "--dataset", "d", "--explain-config")) {
                assertEquals(id, result.request().target().profile().id());
                assertEquals(id.equals("duckdb") ? "main" : null, result.request().target().options().schema());
            }
            assertThrows(DbException.class, () -> resolve("validate", "--backend", id, "--db-file", path,
                    "--db-host", "example.org", "--dataset", "d"));
        }
        var properties = Files.writeString(work.resolve("jdbc.properties"), "user=old\npassword=secret\nssl=true");
        var parsed = parse("validate", "--backend", "postgis", "--db-name", "gis", "--db-user", "editor",
                "--db-params", properties.toString(), "--dataset", "d");
        try (var result = CommandResolver.resolve(parsed, "environment", CancellationToken.none())) {
            assertEquals("environment", result.password());
            var options = result.request().target().options();
            assertEquals("editor", options.user());
            assertEquals(Map.of("ssl", "true"), options.parameters());
            assertEquals("jdbc:postgresql://localhost:5432/gis", options.url());
            assertTrue(result.request().arguments().isEmpty());
            assertFalse(result.toString().contains("environment"));
        }
        var error = assertThrows(DbException.class, () -> resolve("validate", "--backend", "postgis",
                "--db-url", "jdbc:postgresql://db/gis?password=secret", "--db-user", "u", "--model", "M"));
        assertFalse(error.getMessage().contains("secret"));
        assertThrows(DbException.class, () -> resolve("validate", "--backend", "none", "--model", "M"));
        assertThrows(DbException.class, () -> resolve("export", "--backend", "filegdb", "--db-file",
                work.resolve("demo.gdb").toString(), "--model", "M", "--output", work.resolve("demo.gdb/out").toString()));
    }

    @Test void offlineDeliveryUsesLocalCatalogueAndPreservesFileOrder() throws Exception {
        var xtf = copy("Assoc1a.xtf");
        var second = Files.copy(xtf, work.resolve("copy;two.xtf"));
        Files.writeString(work.resolve("ilidata.xml"), """
                <?xml version="1.0" encoding="UTF-8"?>
                <TRANSFER xmlns="http://www.interlis.ch/INTERLIS2.3"><HEADERSECTION SENDER="test" VERSION="2.3">
                <MODELS><MODEL NAME="DatasetIdx16" VERSION="2018-11-21" URI="mailto:ce@eisenhutinformatik.ch"/></MODELS>
                </HEADERSECTION><DATASECTION><DatasetIdx16.DataIndex BID="b1">
                <DatasetIdx16.DataIndex.DatasetMetadata TID="d"><id>delivery</id><version>1</version>
                <owner>mailto:test@example.org</owner><files><DatasetIdx16.DataFile><fileFormat>application/interlis+xml</fileFormat>
                <file><DatasetIdx16.File><path>Assoc1a.xtf</path></DatasetIdx16.File></file>
                </DatasetIdx16.DataFile></files></DatasetIdx16.DataIndex.DatasetMetadata>
                </DatasetIdx16.DataIndex></DATASECTION></TRANSFER>
                """);
        var result = job("import", "--offline", "--repository", "https://example.invalid/",
                "--repository", "%XTF_DIR", "ilidata:delivery", second.toString());
        var files = ((ImportData) result.command()).delivery().files();
        assertEquals(xtf.toRealPath(), files.getFirst().path());
        assertEquals(second, files.getLast().path());
        assertEquals(2, files.size());
        assertThrows(DbException.class, () -> job("import", xtf.toString(), copy("Array24a.xtf").toString()));
        assertThrows(DbException.class, () -> job("import", "--log", xtf.toString(), xtf.toString()));
        assertTrue(Files.size(xtf) > 0);
    }

    @Test void explicitModelsAndValidatorSettingsRespectSourceBoundaries() throws Exception {
        var main = copy("Assoc1.ili");
        var extra = copy("Simple23.ili");
        var create = (EnsureSchema) job("schemaimport", "--model-file", extra.toString(),
                "--model", "Assoc1", main.toString()).command();
        assertEquals(List.of(extra), create.create().schema().modelFiles());
        var checks = Files.writeString(work.resolve("checks.ini"),
                "[ch.ehi.ilivalidator]\nmodels=Assoc1\n[interlis.validator]\nlanguage=fr");
        var profile = Files.writeString(work.resolve("profile.ini"),
                "[CONFIGURATION]\norg.interlis2.validator.config=file:checks.ini\n[ch.ehi.ili2db]\ndisableValidation=true");
        var request = job("validate", "--job-profile", profile.toString());
        assertEquals(List.of("Assoc1"), request.models());
        assertTrue(request.execution().validation().config().isPresent());
        assertThrows(DbException.class, () -> job("export", "--job-profile", profile.toString(),
                "--model", "Assoc1", "--output", checks.toString()));
        assertTrue(Files.readString(checks).contains("language=fr"));
    }

    @Test void everyCommandAcceptsEachProviderAndRejectsForeignTargetOptions() throws Exception {
        var model = copy("Assoc1.ili").toString();
        var transfer = copy("Assoc1a.xtf").toString();
        for (var backend : List.of("postgis", "gpkg", "duckdb", "filegdb")) {
            boolean pg = backend.equals("postgis");
            for (var command : List.of("schemaimport", "import", "update", "replace", "delete",
                    "export", "validate", "export-job-profile")) {
                var args = new ArrayList<>(List.of(command, "--backend", backend, "--explain-config"));
                args.addAll(pg ? List.of("--db-name", "gis", "--db-user", "editor")
                        : List.of("--db-file", work.resolve("empty.gdb").toString()));
                if (command.equals("schemaimport")) {
                    if (backend.equals("duckdb")) args.add("--stroke-arcs");
                    args.add(model);
                } else if (!command.equals("export-job-profile")) {
                    args.addAll(List.of("--dataset", "d"));
                }
                if (Set.of("import", "update", "replace").contains(command)) args.add(transfer);
                if (command.startsWith("export")) args.addAll(List.of("--output", "result"));
                try (var result = resolve(args.toArray(String[]::new))) {
                    assertEquals(backend, result.request().target().profile().id());
                }
                args.addAll(pg ? List.of("--db-file", "other") : List.of("--db-user", "editor"));
                assertThrows(DbException.class, () -> resolve(args.toArray(String[]::new)), backend + " " + command);
            }
        }
        assertFalse(Files.exists(work.resolve("empty.gdb")));
    }

    @Test void inheritedImportOptionsCannotChangeOtherActions() throws Exception {
        var model = copy("Assoc1.ili");
        var profile = Files.writeString(work.resolve("profile.ini"), """
                [ch.ehi.ili2db]
                doSchemaImport=true
                models=Assoc1
                modeldir=.
                dataset=old
                """).toString();
        assertInstanceOf(EnsureSchema.class, job("schemaimport", "--job-profile", profile, model.toString()).command());
        String first = Files.createDirectory(work.resolve("first;one")).toString();
        String second = Files.createDirectory(work.resolve("second")).toString();
        var parsed = parse("export", "--backend", "gpkg", "--db-file", "test.gpkg", "--job-profile", profile,
                "--dataset", "a;b", "--dataset", "c", "--repository", first, "--repository", second,
                "--output", "out.xtf");
        var settings = new CommandSettings(parsed, new JobProfileReader.Profile(Map.of(), List.of()));
        assertEquals(List.of(first, second), settings.repositories);
        assertEquals(List.of("a;b", "c"), settings.datasets);
        try (var resolved = CommandResolver.resolve(parsed, null, CancellationToken.none())) {
            assertEquals(settings.datasets, ((ExportData) resolved.request().command()).query().datasets());
        }
    }

    @Test void zipExtractionIsOwnedByOneInvocation() throws Exception {
        var zip = work.resolve("delivery.zip");
        try (var output = new ZipOutputStream(Files.newOutputStream(zip))) {
            output.putNextEntry(new ZipEntry("test.xtf"));
            Files.copy(copy("Assoc1a.xtf"), output);
        }
        Path extracted;
        try (var result = resolve("import", "--backend", "gpkg", "--db-file", "tmp.gpkg", zip.toString())) {
            var command = (ImportData) result.request().command();
            extracted = command.delivery().files().getFirst().path();
            assertTrue(Files.exists(extracted));
        }
        assertFalse(Files.exists(extracted));
        assertThrows(DbException.class, () -> job("import", "--log", zip.toString(), zip.toString()));
        assertThrows(DbException.class, () -> job("import", "--attachments-path", zip.toString(), zip.toString()));
        assertThrows(DbException.class, () -> job("import", "--attachments-path", work.resolve("test.gpkg").toString(), zip.toString()));
    }
}
