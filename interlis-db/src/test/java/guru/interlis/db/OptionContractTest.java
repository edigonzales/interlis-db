package guru.interlis.db;

import guru.interlis.db.DatabaseCommand.Profile;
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

    @Test void nativeHelpHasAnIndependentMigrationDecision() throws Exception {
        var help = new StringWriter();
        assertEquals(0, Main.run(new String[]{"--help"}, new PrintWriter(help),
                new PrintWriter(new StringWriter()), null, CancellationToken.none()));
        var flags = java.util.regex.Pattern.compile("--[a-z][-a-z0-9]*");
        var decisions = new HashSet<String>();
        for (var row : lines("cli-migration.csv")) {
            flags.matcher(row.split(",", 5)[1]).results().forEach(m -> decisions.add(m.group()));
        }
        var commands = new HashSet<String>();
        for (var line : lines("cli-migration.csv").subList(1, 121)) {
            String name = line.split(",", 5)[1];
            if (!name.isBlank() && !name.startsWith("--")) commands.add(name);
        }
        var names = java.util.regex.Pattern.compile("interlis-db ([a-z]+) ").matcher(help.toString());
        assertEquals(6, commands.size());
        assertEquals(commands, names.results().map(m -> m.group(1)).collect(java.util.stream.Collectors.toSet()));
        // The old native help request succeeds above but does not list itself.
        var advertised = new HashSet<>(Set.of("--help"));
        flags.matcher(help.toString()).results().forEach(m -> advertised.add(m.group()));
        assertEquals(56, decisions.size());
        assertEquals(advertised, decisions);
    }

    @Test void extensionSetupIsAnExplicitPostgresConnectionOption() {
        assertFalse(Ili2dbCli.configurable("--setupPgExt", "true"));
        for (var profile : List.of(Profile.ILI2GPKG, Profile.ILI2DUCKDB)) {
            for (String flag : List.of("--setupPgExt", "--setupPgExt=false")) {
                assertThrows(DbException.class, () -> Ili2dbCli.parse(profile, "--schemaimport", flag));
            }
        }
        for (var profile : List.of(Profile.ILI2PG, Profile.ILI2GPKG, Profile.ILI2DUCKDB)) {
            var help = new StringWriter();
            assertEquals(0, Ili2dbCli.run(profile, new String[]{"--help"}, new PrintWriter(help), CancellationToken.none()));
            assertEquals(profile == Profile.ILI2PG, help.toString().contains("--setupPgExt"));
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
            for (var profile : List.of(Profile.ILI2GPKG, Profile.ILI2PG)) {
                boolean pg = profile == Profile.ILI2PG;
                var status = row[pg ? 3 : 2];
                assertEquals(origin.startsWith(pg ? "G" : "P"), status.equals("–"), form);
            }
        }
        assertTrue(reference.isEmpty(), reference::toString);
    }

    @Test void legacyStartersImplementTheRecordedForms() throws Exception {
        for (var row : inventory("ili2db-process.md")) {
            String form = row[1];
            String key = form.split("[ \\[`]")[1];
            for (var profile : List.of(Profile.ILI2GPKG, Profile.ILI2PG)) {
                var status = row[profile == Profile.ILI2PG ? 3 : 2];
                if (status.equals("–")) continue;
                var args = new ArrayList<String>();
                if (!Set.of("--schemaimport", "--import", "--update", "--replace", "--delete", "--export",
                        "--validate", "--exportMetaConfig", "--help", "--version").contains(key)) args.add("--schemaimport");
                args.add(key);
                if (form.contains(" ")) args.add("10");
                if (status.equals("Aus")) {
                    var error = assertThrows(DbException.class, () -> Ili2dbCli.parse(profile, args.toArray(String[]::new))
                            .resolve(CancellationToken.none()), form);
                    assertTrue(error.getMessage().contains(key), error::getMessage);
                } else {
                    assertTrue(status.startsWith("["), form);
                    if (key.equals("--help") || key.equals("--version")) {
                        assertEquals(0, Ili2dbCli.run(profile, new String[]{key}, new PrintWriter(new StringWriter()), CancellationToken.none()));
                    } else {
                        assertDoesNotThrow(() -> Ili2dbCli.parse(profile, args.toArray(String[]::new)), form);
                        if (form.contains("[=B]")) {
                            args.set(args.size() - 1, key + "=TRUE");
                            assertDoesNotThrow(() -> Ili2dbCli.parse(profile, args.toArray(String[]::new)), form);
                            args.set(args.size() - 1, key + "=invalid");
                            assertThrows(DbException.class, () -> Ili2dbCli.parse(profile, args.toArray(String[]::new)), form);
                        }
                    }
                }
            }
        }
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

    @Test void legacyDuckDbStarterImplementsRecordedForms() throws Exception {
        var help = new StringWriter();
        var profile = Profile.ILI2DUCKDB;
        assertEquals(0, Ili2dbCli.run(profile, new String[]{"--help"}, new PrintWriter(help), CancellationToken.none()));
        var advertised = new HashSet<>(Arrays.asList(help.toString().split("\\s+")));
        advertised.removeIf(token -> !token.startsWith("--"));
        for (var row : inventory("ili2duckdb-5.5.2.md")) {
            String form = row[1];
            String key = form.split("[ \\[`]")[1];
            boolean excluded = row[4].equals("Aus");
            assertEquals(!excluded, advertised.remove(key), form);
            if (Set.of("--help", "--version").contains(key)) continue;
            var args = new ArrayList<String>();
            if (!Set.of("--schemaimport", "--import", "--update", "--replace", "--delete", "--export",
                    "--validate", "--exportMetaConfig").contains(key)) {
                args.add(key.equals("--importBatchSize") ? "--import" : "--schemaimport");
            }
            args.add(key);
            if (form.contains(" ")) args.add("10");
            if (excluded) {
                var error = assertThrows(DbException.class, () -> Ili2dbCli.parse(profile, args.toArray(String[]::new))
                        .resolve(CancellationToken.none()), form);
                assertTrue(error.getMessage().contains(key), error::getMessage);
            } else {
                assertDoesNotThrow(() -> Ili2dbCli.parse(profile, args.toArray(String[]::new)), form);
            }
        }
        assertTrue(advertised.isEmpty(), advertised::toString);
    }

    @Test void parametersAndLogsCannotOverrideOrDiscloseCredentials() throws Exception {
        var file = Files.writeString(work.resolve("jdbc.properties"), "user=alice\npassword=redacted-secret\nconnectTimeout=4\n");
        var args = new ArrayList<>(List.of("--validate", "--models", "Places", "--dbdatabase", "gis", "--dbschema", "test",
                "--dbparams", file.toString()));
        var request = Ili2dbCli.parse(Profile.ILI2PG, args.toArray(String[]::new)).resolve(CancellationToken.none());
        assertEquals("alice", request.target().options().user());
        assertEquals(Map.of("connectTimeout", "4"), request.target().options().parameters());
        args.addAll(List.of("--xtflog", file.toString()));
        var err = new StringWriter();
        assertEquals(1, Ili2dbCli.run(Profile.ILI2PG, args.toArray(String[]::new), new PrintWriter(err), CancellationToken.none()));
        assertTrue(err.toString().contains("Log must be separate"));
        assertTrue(Files.readString(file).contains("redacted-secret"));
        assertFalse(err.toString().contains("redacted-secret"));
        Files.writeString(file, "unknown=redacted-secret\n");
        var failure = assertThrows(DbException.class, () -> Ili2dbCli.parse(Profile.ILI2PG,
                args.toArray(String[]::new)).resolve(CancellationToken.none()));
        assertFalse(failure.getMessage().contains("redacted-secret"));
    }

    @Test void logOpenFailurePreservesBothFilesAndScriptTextIsNeverSilentlyRewritten() throws Exception {
        var log = Files.writeString(work.resolve("previous.log"), "keep");
        var err = new StringWriter();
        assertEquals(1, Ili2dbCli.run(Profile.ILI2GPKG, new String[]{"--validate", "--dbfile", "data.gpkg",
                "--models", "Places", "--log", log.toString(), "--xtflog", work.toString()},
                new PrintWriter(err), CancellationToken.none()));
        assertEquals("keep", Files.readString(log));
        var script = Files.writeString(work.resolve("value.sql"), "UPDATE item SET label='first\n--literal\nlast';");
        var options = Map.of("--preScript", script.toString());
        assertThrows(DbException.class, () -> ExecutionOptions.resolve(options, new ArrayList<>()));
        Files.writeString(script, "UPDATE item SET label='first\r\n\r\nlast';");
        assertEquals(List.of("UPDATE item SET label='first\r\n\r\nlast'"), ExecutionOptions.resolve(options, new ArrayList<>()).before());
    }

    @Test void namingPolicyAndExternalAttributeBoundaries() throws Exception {
        var model = Files.writeString(work.resolve("Places.ili"),
                "INTERLIS 2.3; MODEL Places (en) AT \"https://example.org\" VERSION \"1\" = END Places.");
        var config = Files.writeString(work.resolve("names.ini"),
                "[ch.ehi.ili2db]\nmaxNameLength=20\nnameLang=fr;de\ncreateNlsTab=true\n");
        var target = work.resolve("places.gpkg");
        var request = Ili2dbCli.parse(Profile.ILI2GPKG, "--schemaimport", "--metaConfig", config.toString(),
                "--nameLang", "de;it", "--disableNameOptimization", "--dbfile", target.toString(), model.toString())
                .resolve(CancellationToken.none());
        var create = ((DatabaseCommand.EnsureSchema) request.command()).create();
        assertEquals(new SqlNames.Naming(20, true, List.of("de", "it"), true), create.names().naming());
        for (var length : List.of("0", "x", "2147483648")) {
            assertThrows(DbException.class, () -> Ili2dbCli.parse(Profile.ILI2GPKG, "--schemaimport",
                    "--maxNameLength", length, "--dbfile", target.toString(), model.toString())
                    .resolve(CancellationToken.none()));
        }
        var metadata = work.resolve("attributes.toml");
        for (var text : List.of("CRS=EPSG:2056", "ili2db.mapping=JSON", "ili2db.oid=INTERLIS.UUIDOID", "a=one\na=two")) {
            Files.writeString(metadata, "[Places]\n" + text);
            var log = new StringWriter();
            assertEquals(1, Ili2dbCli.run(Profile.ILI2GPKG, new String[]{"--schemaimport", "--dbfile", target.toString(),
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
        var request = Ili2dbCli.parse(Profile.ILI2GPKG, "--export", "--metaConfig", config.toString(),
                "--dbfile", "out.gpkg", "out.xtf").resolve(CancellationToken.none());
        assertTrue(((DatabaseCommand.ExportData) request.command()).query().validate());
        assertEquals(List.of("Places"), request.models());
        for (var key : List.of("disableValidaton=false", "deleteData=false", "postScript=bad.sql", "dbfile=other.gpkg",
                "setupPgExt=true", "dbhost=other", "modeldir=https://example.invalid/", "validConfig=https://example.invalid/test")) {
            Files.writeString(config, "[ch.ehi.ili2db]\n" + key);
            assertThrows(DbException.class, () -> Ili2dbCli.parse(Profile.ILI2GPKG, "--validate", "--models", "Places",
                    "--dbfile", "out.gpkg", "--metaConfig", config.toString()).resolve(CancellationToken.none()), key);
        }
        for (String option : List.of("--disableValidation", "--createTidCol=false")) {
            assertThrows(DbException.class, () -> Ili2dbCli.parse(Profile.ILI2GPKG, "--validate", "--models", "Places",
                    "--dbfile", "out.gpkg", option).resolve(CancellationToken.none()));
        }
    }

    @Test void validatorAliasesAndProfilePrecedence() throws Exception {
        var rules = work.resolve("rules.ini");
        var job = work.resolve("job.ini");
        Files.writeString(job, "[ch.ehi.ilivalidator]\nconfig=file:rules.ini\n[ch.ehi.ili2db]\ndisableValidation=true\n");
        Files.writeString(rules, "[ch.ehi.ilivalidator]\nmodels=Other\n[interlis.validator]\nlanguage=fr\n");
        var request = Ili2dbCli.parse(Profile.ILI2GPKG, "--validate", "--models", "Places", "--dbfile", "out.gpkg",
                "--metaConfig", job.toString()).resolve(CancellationToken.none());
        assertEquals(List.of("Places"), request.models());
        assertEquals("fr", request.execution().validation().config().orElseThrow().language());
        for (String text : List.of("[PARAMETER]\nvalidation=off", "[interlis.validator]\nvalidation=off",
                "[interlis.validator.model.X]\ntype=off", "[Unknown]\ntype=off",
                "[interlis.validator]\nlanguage=fr\n[Places.Data.Entry.Amount]\ntype=off", "[PARAMETER]\nmultiplicity=off\n[interlis.validator]\nlanguage=fr")) {
            Files.writeString(rules, text);
            assertThrows(DbException.class, () -> Ili2dbCli.parse(Profile.ILI2GPKG, "--validate", "--models", "Places",
                    "--dbfile", "out.gpkg", "--metaConfig", job.toString()).resolve(CancellationToken.none()), text);
        }
        Files.writeString(job, "[ch.ehi.ili2db]\ndataset=main\n");
        assertThrows(DbException.class, () -> Ili2dbCli.parse(Profile.ILI2GPKG, "--delete", "--dbfile", "out.gpkg",
                "--metaConfig", job.toString()).resolve(CancellationToken.none()));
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
        assertEquals(1, Ili2dbCli.run(Profile.ILI2GPKG, new String[]{"--export", "--metaConfig", job.toString(),
                "--dbfile", "data.gpkg", base.toString()}, new PrintWriter(log), token));
        assertTrue(log.toString().contains("separate from"), log::toString);
        assertEquals("[PARAMETER]\nvalidation=off\n", Files.readString(base));
        Files.writeString(work.resolve("Places.ili"), "INTERLIS 2.3; MODEL Places (en) AT \"https://example.org\" VERSION \"1\" = END Places.");
        var schema = Ili2dbCli.parse(Profile.ILI2GPKG, "--schemaimport", "--metaConfig", job.toString(),
                "--modeldir", work.toString(), "--dbfile", "data.gpkg").resolve(token);
        assertTrue(schema.execution().validation().config().isEmpty());
        var export = Ili2dbCli.parse(Profile.ILI2GPKG, "--export", "--metaConfig", job.toString(),
                "--dbfile", "data.gpkg", "out.xtf").resolve(token);
        assertFalse(((DatabaseCommand.ExportData) export.command()).query().validate());
        assertThrows(DbException.class, () -> Ili2dbCli.parse(Profile.ILI2GPKG, "--validate", "--metaConfig",
                job.toString(), "--dbfile", "data.gpkg").resolve(token));
    }

    @Test void profileDefaultsAreNotExplicitSwitches() throws Exception {
        var file = work.resolve("profile.ini");
        var token = CancellationToken.none();
        for (String setting : List.of("ILIGML20", "keepAreaRef", "ver3-translation")) {
            String[] args = {"--export", "--models", "Places", "--dbfile", "data.gpkg", "--metaConfig", file.toString(), "out.xtf"};
            Files.writeString(file, "[ch.ehi.ili2db]\n" + setting + "=false\n");
            assertDoesNotThrow(() -> Ili2dbCli.parse(Profile.ILI2GPKG, args).resolve(token));
            Files.writeString(file, "[ch.ehi.ili2db]\n" + setting + "=true\n");
            assertThrows(DbException.class, () -> Ili2dbCli.parse(Profile.ILI2GPKG, args).resolve(token));
        }
        Files.writeString(file, "[ch.ehi.ili2db]\ndisableBoundaryRecoding=true\nskipReferenceErrors=false\n");
        assertDoesNotThrow(() -> Ili2dbCli.parse(Profile.ILI2GPKG, "--delete", "--dataset", "x",
                "--dbfile", "data.gpkg", "--metaConfig", file.toString()).resolve(token));
        assertThrows(DbException.class, () -> Ili2dbCli.parse(Profile.ILI2GPKG, "--delete", "--dataset", "x",
                "--dbfile", "data.gpkg", "--metaConfig", file.toString(), "--disableBoundaryRecoding").resolve(token));
    }

    @Test void nativeValidatorProfileHasOneEntryPoint() throws Exception {
        var config = work.resolve("profile.ini");
        for (var content : List.of("[CONFIGURATION]\nbaseConfig=file:profile.ini", "[PARAMETER]\nvalidation=off",
                "[interlis.validator]\nlanguage=de\nlanguage=fr", "[interlis.validator]\nrefdata=file:other.xtf",
                "[CONFIGURATION]\nbaseConfig=https://example.invalid/base.ini", "[ch.ehi.ili2db]\ndeleteData=true")) {
            Files.writeString(config, content);
            assertThrows(DbException.class, () -> Main.resolve("import", "--model", "Checks", "--gpkg", "out.gpkg",
                    "--config", config.toString(), "in.xtf"), content);
        }
        Files.writeString(config, "[ch.ehi.ilivalidator]\nmodels=Other\n[interlis.validator]\nscope=449\n");
        var request = Main.resolve("export", "--model", "Checks", "--gpkg", "out.gpkg",
                "--config", config.toString(), "out.xtf");
        assertEquals(List.of("Checks"), request.models());
        assertEquals("449", request.execution().validation().config().orElseThrow().scope().orElseThrow());
        assertThrows(IllegalArgumentException.class, () -> Main.resolve("export", "--model", "Checks", "--gpkg",
                "out.gpkg", "--metaConfig", config.toString(), "out.xtf"));
    }

    @Test void configurationAndJobBoundaries() throws Exception {
        var base = Files.writeString(work.resolve("base.ini"), "[ch.ehi.ili2db]\nmodels=Other\ncreateTidCol=true\n");
        var meta = Files.writeString(work.resolve("meta.ini"), "[CONFIGURATION]\nbaseConfig=" + base
                + "\n[ch.ehi.ili2db]\nmodels=Places\ncreateTidCol=false\n");
        Files.writeString(work.resolve("Places.ili"), "INTERLIS 2.3; MODEL Places (en) AT \"https://example.org\" VERSION \"1\" = END Places.");
        var request = Ili2dbCli.parse(Profile.ILI2GPKG, "--schemaimport", "--metaConfig", meta.toString(),
                "--modeldir", work.toString(), "--dbfile", "out.gpkg", "--createTidCol").resolve(CancellationToken.none());
        assertEquals(List.of("Places"), request.models());
        assertTrue(((DatabaseCommand.EnsureSchema) request.command()).create().schema().schemaOptions().contains(Ili2dbLayout.SchemaOption.TID_COLUMN));
        assertDoesNotThrow(() -> Ili2dbCli.parse(Profile.ILI2GPKG, "--import", "--models", "Places", "--dbfile",
                "out.gpkg", "--skipGeometryErrors", "--skipPolygonBuildingErrors=false", "in.xtf").resolve(CancellationToken.none()));
        var invalid = Files.writeString(work.resolve("rules.ini"), "[PARAMETER]\nadditionalModels=invalid.name\n");
        for (var options : List.of(List.of("--validConfig", invalid.toString()), List.of("--proxyPort", "1234"),
                List.of("--disableValidation", "--forceTypeValidation"), List.of("--models", "Repeated"))) {
            var args = new ArrayList<>(List.of("--import", "--models", "Places", "--dbfile", "out.gpkg", "in.xtf"));
            args.addAll(options);
            assertThrows(DbException.class, () -> Ili2dbCli.parse(Profile.ILI2GPKG, args.toArray(String[]::new)).resolve(CancellationToken.none()));
        }
    }
}
