package guru.interlis.db;

import guru.interlis.execution.CancellationToken;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

final class OptionContractTest {
    @TempDir Path work;

    private List<String[]> inventory(String path) throws Exception {
        try (var input = getClass().getResourceAsStream("/" + path)) {
            return new String(Objects.requireNonNull(input).readAllBytes(), StandardCharsets.UTF_8).lines()
                    .filter(line -> line.startsWith("| `--")).map(line -> line.split(" *\\| *")).toList();
        }
    }

    @Test void migrationInventoryMatchesEvidenceIndependentlyOfTheParser() throws Exception {
        var docs = inventory("ili2db-process.md");
        var duck = new HashSet<String>();
        for (var row : inventory("ili2duckdb-5.5.2.md")) if (row[4].equals("Prozess")) duck.add(row[1]);
        var file = new HashSet<String>();
        for (var row : lines("filegdb-options.md")) {
            if (row.startsWith("| [`--") && row.contains("| Fall |")) file.add("`" + row.split("`")[1] + "`");
        }
        assertEquals(104, file.size());
        var csv = lines("cli-migration.csv");
        assertEquals(127, csv.size());
        assertEquals(120, docs.size());
        for (int i = 0; i < docs.size(); i++) {
            var row = docs.get(i);
            // Only free-text notes in the final field can contain commas.
            var fields = csv.get(i + 1).split(",", 5);
            assertEquals(row[1], "`" + fields[0] + "`");
            var vendors = (row[2].startsWith("[") ? "G" : "") + (row[3].startsWith("[") ? "P" : "")
                    + (duck.remove(row[1]) ? "D" : "") + (file.remove(row[1]) ? "F" : "");
            assertEquals(vendors, fields[2], row[1]);
            assertEquals(vendors.isEmpty(), fields[3].equals("ausgeschlossen"), row[1]);
            assertFalse(fields[3].isBlank());
            if (vendors.isEmpty() || fields[3].equals("entfällt")) assertFalse(fields[4].isBlank());
        }
        assertTrue(file.isEmpty() && duck.isEmpty());
        assertTrue(csv.get(121).startsWith("--disableGeometryFields,,F,--disable-geometry-fields,"));
        var supplemental = new HashMap<String, String>();
        for (var line : csv.subList(122, 127)) {
            var row = line.split(",", 5);
            assertTrue(row[0].isEmpty() && row[2].isEmpty() && !row[4].isBlank());
            supplemental.put(row[1], row[3]);
        }
        assertEquals(Map.of("--pg-url", "--db-url JDBC_URL", "--model-file", "--model-file DATEI",
                "--add-models", "--schema-mode extend", "--sql-not-null", "--sql-nullability strict",
                "--raw-scalar-text", "--raw-scalar-text"), supplemental);
    }

    private List<String> lines(String name) throws Exception {
        try (var input = getClass().getResourceAsStream("/" + name)) {
            return new String(Objects.requireNonNull(input).readAllBytes(), StandardCharsets.UTF_8).lines().toList();
        }
    }

    @Test void productHelpCoversAllMigrationDestinations() throws Exception {
        var names = new TreeSet<String>();
        for (var action : CommandLineParser.Action.values()) {
            var matcher = java.util.regex.Pattern.compile("--[a-z0-9-]+").matcher(CommandLineParser.help(action));
            while (matcher.find()) names.add(matcher.group());
        }
        for (var row : lines("cli-migration.csv").subList(1, 127)) {
            var target = row.split(",", 5)[3].split("[ =]")[0];
            if (target.startsWith("--")) assertTrue(names.contains(target), row);
        }
    }

    @Test void extensionSetupIsAnExplicitPostgresConnectionOption() {
        assertNull(JobOption.find("setupPgExt"));
        for (var backend : List.of("gpkg", "duckdb", "filegdb")) {
            for (String flag : List.of("--setup-pg-extensions", "--setup-pg-extensions=false")) {
                assertThrows(DbException.class, () -> FixtureArguments.request("schemaimport",
                        "--backend", backend, "--db-file", "demo.gdb", flag, "model.ili"));
            }
        }
    }

    @Test void eachReferenceNameHasAnExplicitDecisionAndParameterForm() throws Exception {
        var reference = new LinkedHashMap<String, String>();
        for (var row : inventory("ili2db-5.5.2.md")) {
            if (row[2].matches("[AGP][0-9]+")) assertNull(reference.put(row[1], row[2]));
        }
        assertEquals(120, reference.size());
        var processes = inventory("ili2db-process.md");
        assertEquals(104, processes.stream().filter(row -> row[2].startsWith("[")).count());
        assertEquals(110, processes.stream().filter(row -> row[3].startsWith("[")).count());
        assertEquals(112, processes.stream().filter(row -> row[2].startsWith("[") || row[3].startsWith("[")).count());
        for (var row : processes) {
            String form = row[1];
            var origin = reference.remove(form);
            assertNotNull(origin, form);
            assertFalse(row[4].isBlank(), form);
            assertFalse(row[5].isBlank(), form);
            String key = form.split("[ \\[`]")[1];
            for (var profile : List.of("gpkg", "postgis")) {
                boolean pg = profile.equals("postgis");
                var status = row[pg ? 3 : 2];
                assertEquals(origin.startsWith(pg ? "G" : "P"), status.equals("–"), form);
            }
        }
        assertTrue(reference.isEmpty(), reference::toString);
    }

    @Test void duckDbInventoryCoversCommonAndVendorOptions() throws Exception {
        var reference = new LinkedHashMap<String, String>();
        for (var row : inventory("ili2db-5.5.2.md")) {
            if (row[2].matches("A[0-9]+")) assertNull(reference.put(row[1], row[2]));
        }
        reference.put("`--dbfile DATEI`", "D92");
        reference.put("`--dbschema SCHEMA`", "D96");
        assertEquals(112, reference.size());
        for (var row : inventory("ili2duckdb-5.5.2.md")) {
            String form = row[1];
            String key = form.split("[ \\[`]")[1];
            assertEquals(reference.remove(form), row[2], form);
            assertEquals(Set.of("--export3", "--attachmentsPath", "--skipPolygonBuildingErrors",
                    "--createTypeConstraint").contains(key) ? "nein" : "ja", row[3], form);
            assertTrue(Set.of("Aus", "Prozess").contains(row[4]), form);
        }
        assertTrue(reference.isEmpty(), reference::toString);
    }

    @Test void parametersAndLogsCannotOverrideOrDiscloseCredentials() throws Exception {
        var file = Files.writeString(work.resolve("jdbc.properties"), "user=alice\npassword=redacted-secret\nconnectTimeout=4\n");
        var args = new ArrayList<>(List.of("--validate", "--models", "Places", "--dbdatabase", "gis", "--dbschema", "test",
                "--dbparams", file.toString()));
        var request = FixtureArguments.resolve("postgis", args.toArray(String[]::new));
        assertEquals("alice", request.target().options().user());
        assertEquals(Map.of("connectTimeout", "4"), request.target().options().parameters());
        args.addAll(List.of("--xtflog", file.toString()));
        var err = new StringWriter();
        assertEquals(2, FixtureArguments.run("postgis", args.toArray(String[]::new), new PrintWriter(err), CancellationToken.none()));
        assertTrue(err.toString().contains("Output conflicts"));
        assertTrue(Files.readString(file).contains("redacted-secret"));
        assertFalse(err.toString().contains("redacted-secret"));
        Files.writeString(file, "unknown=redacted-secret\n");
        var failure = assertThrows(DbException.class, () -> FixtureArguments.resolve("postgis",
                args.toArray(String[]::new)));
        assertFalse(failure.getMessage().contains("redacted-secret"));
    }

    @Test void logOpenFailurePreservesBothFilesAndScriptTextIsNeverSilentlyRewritten() throws Exception {
        var log = Files.writeString(work.resolve("previous.log"), "keep");
        var err = new StringWriter();
        assertEquals(3, FixtureArguments.run("gpkg", new String[]{"--validate", "--dbfile", "data.gpkg",
                "--models", "Places", "--log", log.toString(), "--xtflog", work.toString()},
                new PrintWriter(err), CancellationToken.none()));
        assertEquals("keep", Files.readString(log));
        var script = Files.writeString(work.resolve("value.sql"), "UPDATE item SET label='first\n--literal\nlast';");
        assertThrows(DbException.class, () -> ExecutionOptions.script(script.toString()));
        Files.writeString(script, "UPDATE item SET label='first\r\n\r\nlast';");
        assertEquals(List.of("UPDATE item SET label='first\r\n\r\nlast'"), ExecutionOptions.script(script.toString()));
    }

    @Test void namingPolicyAndExternalAttributeBoundaries() throws Exception {
        var model = Files.writeString(work.resolve("Places.ili"),
                "INTERLIS 2.3; MODEL Places (en) AT \"https://example.org\" VERSION \"1\" = END Places.");
        var config = Files.writeString(work.resolve("names.ini"),
                "[ch.ehi.ili2db]\nmaxNameLength=20\nnameLang=fr;de\ncreateNlsTab=true\n");
        var target = work.resolve("places.gpkg");
        var request = FixtureArguments.resolve("gpkg", "--schemaimport", "--metaConfig", config.toString(),
                "--nameLang", "de;it", "--disableNameOptimization", "--dbfile", target.toString(), model.toString());
        var create = ((DatabaseCommand.EnsureSchema) request.command()).create();
        assertEquals(new SqlNames.Naming(20, true, List.of("de", "it"), true), create.names().naming());
        for (var length : List.of("0", "x", "2147483648")) {
            assertThrows(DbException.class, () -> FixtureArguments.resolve("gpkg", "--schemaimport",
                    "--maxNameLength", length, "--dbfile", target.toString(), model.toString()));
        }
        var metadata = work.resolve("attributes.toml");
        for (var text : List.of("CRS=EPSG:2056", "ili2db.mapping=JSON", "ili2db.oid=INTERLIS.UUIDOID", "a=one\na=two")) {
            Files.writeString(metadata, "[Places]\n" + text);
            var log = new StringWriter();
            assertEquals(text.startsWith("a=") ? 2 : 1, FixtureArguments.run("gpkg", new String[]{"--schemaimport", "--dbfile", target.toString(),
                    "--iliMetaAttrs", metadata.toString(), model.toString()}, new PrintWriter(log), CancellationToken.none()));
            assertTrue(log.toString().contains("External layout") || log.toString().contains("repeated"), log::toString);
            assertFalse(Files.exists(target));
        }
    }

    @Test void profileDefaultsCannotChangeTargetsOrSuppressValidation() throws Exception {
        var config = work.resolve("profile.ini");
        var base = Files.writeString(work.resolve("base.ini"), "[ch.ehi.ili2db]\nmodels=Other\ndisableValidation=true\n");
        Files.writeString(config, "[CONFIGURATION]\nbaseConfig=" + base
                + "\n[ch.ehi.ili2db]\nmodels=Places\ndisableValidation=false\ncreateTidCol=true\n");
        var request = FixtureArguments.resolve("gpkg", "--export", "--metaConfig", config.toString(),
                "--dbfile", "out.gpkg", "out.xtf");
        assertTrue(((DatabaseCommand.ExportData) request.command()).query().validate());
        assertEquals(List.of("Places"), request.models());
        for (var key : List.of("disableValidaton=false", "deleteData=false", "postScript=bad.sql", "dbfile=other.gpkg",
                "setupPgExt=true", "dbhost=other", "modeldir=https://example.invalid/", "validConfig=https://example.invalid/test")) {
            Files.writeString(config, "[ch.ehi.ili2db]\n" + key);
            assertThrows(DbException.class, () -> FixtureArguments.resolve("gpkg", "--validate", "--models", "Places",
                    "--dbfile", "out.gpkg", "--metaConfig", config.toString()), key);
        }
        for (String option : List.of("--disableValidation", "--createTidCol=false")) {
            assertThrows(DbException.class, () -> FixtureArguments.resolve("gpkg", "--validate", "--models", "Places",
                    "--dbfile", "out.gpkg", option));
        }
    }

    @Test void validatorAliasesAndProfilePrecedence() throws Exception {
        var rules = work.resolve("rules.ini");
        var job = work.resolve("job.ini");
        Files.writeString(job, "[ch.ehi.ilivalidator]\nconfig=file:rules.ini\n[ch.ehi.ili2db]\ndisableValidation=true\n");
        Files.writeString(rules, "[ch.ehi.ilivalidator]\nmodels=Other\n[interlis.validator]\nlanguage=fr\n");
        var request = FixtureArguments.resolve("gpkg", "--validate", "--models", "Places", "--dbfile", "out.gpkg",
                "--metaConfig", job.toString());
        assertEquals(List.of("Places"), request.models());
        assertEquals("fr", request.execution().validation().config().orElseThrow().language());
        for (String text : List.of("[PARAMETER]\nvalidation=off", "[interlis.validator]\nvalidation=off",
                "[interlis.validator.model.X]\ntype=off", "[Unknown]\ntype=off",
                "[interlis.validator]\nlanguage=fr\n[Places.Data.Entry.Amount]\ntype=off", "[PARAMETER]\nmultiplicity=off\n[interlis.validator]\nlanguage=fr")) {
            Files.writeString(rules, text);
            assertThrows(DbException.class, () -> FixtureArguments.resolve("gpkg", "--validate", "--models", "Places",
                    "--dbfile", "out.gpkg", "--metaConfig", job.toString()), text);
        }
        Files.writeString(job, "[ch.ehi.ili2db]\ndataset=main\n");
        assertThrows(DbException.class, () -> FixtureArguments.resolve("gpkg", "--delete", "--dbfile", "out.gpkg",
                "--metaConfig", job.toString()));
    }

    @Test void inactiveValidatorReservesTransitiveInputsWithoutApplyingSettings() throws Exception {
        var base = Files.writeString(work.resolve("base file.ini"), "[PARAMETER]\nvalidation=on\n");
        var child = Files.writeString(work.resolve("child.ini"), "[CONFIGURATION]\nbaseConfig=file:base%20file.ini\n");
        var other = Files.writeString(work.resolve("other.ini"), "[interlis.validator]\nlanguage=fr\n");
        var rules = Files.writeString(work.resolve("rules.ini"),
                "\ufeff[ch.ehi.ilivalidator]\nconfig=child.ini;file:other.ini\n");
        var job = Files.writeString(work.resolve("job.ini"), "[CONFIGURATION]\norg.interlis2.validator.config=file:rules.ini\n"
                + "[ch.ehi.ili2db]\nmodels=Places\ndisableValidation=true\n");
        var token = CancellationToken.none();
        // Compare against the validator SDK itself, with the entire include tree outside the working directory.
        var loaded = ValidatorConfig.load(rules, List.of("Places"), token);
        assertEquals(Set.of(base.toRealPath(), child.toRealPath(), other.toRealPath(), rules.toRealPath()),
                Set.copyOf(loaded.files()));
        assertEquals(Set.copyOf(loaded.files()), ValidatorConfig.inputs(rules, token));
        Files.writeString(base, "[PARAMETER]\nvalidation=off\n");
        var log = new StringWriter();
        assertEquals(2, FixtureArguments.run("gpkg", new String[]{"--export", "--metaConfig", job.toString(),
                "--dbfile", "data.gpkg", base.toString()}, new PrintWriter(log), token));
        assertTrue(log.toString().contains("Output conflicts"), log::toString);
        assertEquals("[PARAMETER]\nvalidation=off\n", Files.readString(base));
        Files.writeString(work.resolve("Places.ili"), "INTERLIS 2.3; MODEL Places (en) AT \"https://example.org\" VERSION \"1\" = END Places.");
        var schema = FixtureArguments.resolve("gpkg", "--schemaimport", "--metaConfig", job.toString(),
                "--modeldir", work.toString(), "--dbfile", "data.gpkg");
        assertTrue(schema.execution().validation().config().isEmpty());
        var export = FixtureArguments.resolve("gpkg", "--export", "--metaConfig", job.toString(),
                "--dbfile", "data.gpkg", "out.xtf");
        assertFalse(((DatabaseCommand.ExportData) export.command()).query().validate());
        assertThrows(DbException.class, () -> FixtureArguments.resolve("gpkg", "--validate", "--metaConfig",
                job.toString(), "--dbfile", "data.gpkg"));
    }

    @Test void profileDefaultsAreNotExplicitSwitches() throws Exception {
        var file = work.resolve("profile.ini");
        var token = CancellationToken.none();
        for (String setting : List.of("ILIGML20", "keepAreaRef", "ver3-translation")) {
            String[] args = {"--export", "--models", "Places", "--dbfile", "data.gpkg", "--metaConfig", file.toString(), "out.xtf"};
            Files.writeString(file, "[ch.ehi.ili2db]\n" + setting + "=false\n");
            assertDoesNotThrow(() -> FixtureArguments.resolve("gpkg", args));
            Files.writeString(file, "[ch.ehi.ili2db]\n" + setting + "=true\n");
            assertThrows(DbException.class, () -> FixtureArguments.resolve("gpkg", args));
        }
        Files.writeString(file, "[ch.ehi.ili2db]\ndisableBoundaryRecoding=true\nskipReferenceErrors=false\n");
        assertDoesNotThrow(() -> FixtureArguments.resolve("gpkg", "--delete", "--dataset", "x",
                "--dbfile", "data.gpkg", "--metaConfig", file.toString()));
        assertThrows(DbException.class, () -> FixtureArguments.request("delete", "--backend", "gpkg", "--dataset", "x",
                "--db-file", "data.gpkg", "--job-profile", file.toString(), "--disableBoundaryRecoding"));
    }

    @Test void nativeValidatorProfileHasOneEntryPoint() throws Exception {
        var config = work.resolve("profile.ini");
        for (var content : List.of("[CONFIGURATION]\nbaseConfig=file:profile.ini", "[PARAMETER]\nvalidation=off",
                "[interlis.validator]\nlanguage=de\nlanguage=fr", "[interlis.validator]\nrefdata=file:other.xtf",
                "[CONFIGURATION]\nbaseConfig=https://example.invalid/base.ini", "[ch.ehi.ili2db]\ndeleteData=true")) {
            Files.writeString(config, content);
            assertThrows(DbException.class, () -> FixtureArguments.request("import", "--backend", "gpkg", "--model", "Checks", "--db-file", "out.gpkg",
                    "--config", config.toString(), "in.xtf"), content);
        }
        Files.writeString(config, "[ch.ehi.ilivalidator]\nmodels=Other\n[interlis.validator]\nscope=449\n");
        var request = FixtureArguments.request("export", "--backend", "gpkg", "--model", "Checks", "--db-file", "out.gpkg",
                "--config", config.toString(), "--output", "out.xtf");
        assertEquals(List.of("Checks"), request.models());
        assertEquals("449", request.execution().validation().config().orElseThrow().scope().orElseThrow());
        assertThrows(DbException.class, () -> FixtureArguments.request("export", "--backend", "gpkg", "--model", "Checks", "--db-file",
                "out.gpkg", "--metaConfig", config.toString(), "--output", "out.xtf"));
    }

    @Test void configurationAndJobBoundaries() throws Exception {
        var base = Files.writeString(work.resolve("base.ini"), "[ch.ehi.ili2db]\nmodels=Other\ncreateTidCol=true\n");
        var meta = Files.writeString(work.resolve("meta.ini"), "[CONFIGURATION]\nbaseConfig=" + base
                + "\n[ch.ehi.ili2db]\nmodels=Places\ncreateTidCol=false\n");
        Files.writeString(work.resolve("Places.ili"), "INTERLIS 2.3; MODEL Places (en) AT \"https://example.org\" VERSION \"1\" = END Places.");
        var request = FixtureArguments.resolve("gpkg", "--schemaimport", "--metaConfig", meta.toString(),
                "--modeldir", work.toString(), "--dbfile", "out.gpkg", "--createTidCol");
        assertEquals(List.of("Places"), request.models());
        assertTrue(((DatabaseCommand.EnsureSchema) request.command()).create().schema().schemaOptions().contains(Ili2dbLayout.SchemaOption.TID_COLUMN));
        assertDoesNotThrow(() -> FixtureArguments.resolve("gpkg", "--import", "--models", "Places", "--dbfile",
                "out.gpkg", "--skipGeometryErrors", "in.xtf"));
        assertThrows(DbException.class, () -> FixtureArguments.request("import", "--backend", "gpkg",
                "--db-file", "out.gpkg", "--model", "Places", "--model", "Places", "in.xtf"));
        var invalid = Files.writeString(work.resolve("rules.ini"), "[PARAMETER]\nadditionalModels=invalid.name\n");
        for (var options : List.of(List.of("--validConfig", invalid.toString()), List.of("--proxyPort", "1234"),
                List.of("--disableValidation", "--forceTypeValidation"))) {
            var args = new ArrayList<>(List.of("--import", "--models", "Places", "--dbfile", "out.gpkg", "in.xtf"));
            args.addAll(options);
            assertThrows(DbException.class, () -> FixtureArguments.resolve("gpkg", args.toArray(String[]::new)));
        }
    }
}
