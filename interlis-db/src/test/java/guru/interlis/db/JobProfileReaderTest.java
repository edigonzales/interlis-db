package guru.interlis.db;

import guru.interlis.db.Ili2dbLayout.AttributeTransformation;
import guru.interlis.execution.CancellationToken;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class JobProfileReaderTest {
    @TempDir Path work;

    @Test void allGlobalMappingCombinationsReplayInProfileOrder() throws Exception {
        var global = EnumSet.allOf(AttributeTransformation.class);
        global.remove(AttributeTransformation.EXPANDED_ARRAY);
        assertEquals(9, global.size());
        var file = work.resolve("schema.ini");
        try (var resources = new JobResources(List.of(), null, null, null, false, CancellationToken.none())) {
            for (var inheritance : DbInheritance.Profile.values()) {
                for (int mask = 0; mask < (1 << global.size()); mask++) {
                    var selected = EnumSet.noneOf(AttributeTransformation.class);
                    int bit = 1;
                    for (var transform : global) {
                        if ((mask & bit) != 0) selected.add(transform);
                        bit <<= 1;
                    }
                    var text = new StringBuilder("[ch.ehi.ili2db]\n");
                    MetaConfigExport.appendSettings(text, new TreeMap<>(), inheritance, selected);
                    Files.writeString(file, text);
                    var profile = JobProfileReader.read(file.toString(), resources, new ArrayList<>());
                    var actual = Ili2dbSchemaOptions.mapping(profile.active());
                    assertEquals(inheritance, actual.inheritance(), text::toString);
                    assertEquals(selected, actual.transformations(), text::toString);
                }
            }
        }
    }

    @Test void onlyThePhysicalNullabilitySurvivesInSettings() throws Exception {
        var file = Files.writeString(work.resolve("Survey.ili"),
                "INTERLIS 2.3; MODEL Survey (en) AT \"https://example.org\" VERSION \"1\" = END Survey.");
        var nativeArgs = new ArrayList<>(List.of("schemaimport", "--model", "Survey", "--backend", "gpkg", "--db-file", "empty.gpkg", "--schema-mode", "create", "--sql-nullability", "nullable", file.toString()));
        var loose = (DatabaseCommand.CreateSchema) FixtureArguments.request(nativeArgs.toArray(String[]::new)).command();
        nativeArgs.set(nativeArgs.indexOf("nullable"), "strict");
        var strict = (DatabaseCommand.CreateSchema) FixtureArguments.request(nativeArgs.toArray(String[]::new)).command();
        var request = FixtureArguments.resolve("gpkg",
                "--schemaimport", "--dbfile", "empty.gpkg", file.toString());
        var model = ((DatabaseCommand.EnsureSchema) request.command()).create();
        assertEquals(DatabaseCommand.Nullability.NULLABLE, loose.nullability());
        assertEquals(DatabaseCommand.Nullability.MODEL, model.nullability());
        assertEquals(DatabaseCommand.Nullability.STRICT, strict.nullability());
        assertFalse(loose.sqlNotNull());
        assertTrue(model.sqlNotNull() && strict.sqlNotNull());
    }

    @Test void explicitSwitchFollowsInheritedResetAndNullBlocksValidatorReference() throws Exception {
        Files.writeString(work.resolve("base.ini"), "[CONFIGURATION]\norg.interlis2.validator.config=file:missing.ini");
        var job = Files.writeString(work.resolve("job.ini"), """
                [CONFIGURATION]
                baseConfig=file:base.ini
                [ch.ehi.ilivalidator]
                config=NULL
                [ch.ehi.ili2db]
                coalesceJson=true
                noSmartMapping=true
                """);
        var file = Files.writeString(work.resolve("Survey.ili"),
                "INTERLIS 2.3; MODEL Survey (en) AT \"https://example.org\" VERSION \"1\" = END Survey.");
        var token = CancellationToken.none();
        try (var resources = new JobResources(List.of(), null, null, null, false, token)) {
            var profile = JobProfileReader.read(job.toString(), resources, new ArrayList<>());
            assertTrue(profile.values().get(JobOption.VALID_CONFIG).reset());
            assertFalse(profile.active().containsKey(JobOption.VALID_CONFIG));
            assertTrue(Ili2dbSchemaOptions.mapping(profile.active()).transformations().isEmpty());
        }
        var request = FixtureArguments.resolve("gpkg", "--schemaimport", "--dbfile",
                "empty.gpkg", "--metaConfig", job.toString(), "--coalesceJson", file.toString());
        var create = ((DatabaseCommand.EnsureSchema) request.command()).create();
        assertEquals(DbInheritance.Profile.NEW_CLASS, create.inheritance());
        assertEquals(Set.of(AttributeTransformation.JSON_STRUCTURE), create.transformations());
    }

    @Test void resetAndFalseKeepTheirOwnSourceAndBlockBases() throws Exception {
        Path base = Files.writeString(work.resolve("base.ini"), "[ch.ehi.ili2db]\nmodels=M\ncreateFk=true\nimportBid=true");
        Path file = Files.writeString(work.resolve("job.ini"),
                "\ufeff[CONFIGURATION]\nbaseConfig=file:base.ini\n[ch.ehi.ili2db]\nmodels=NULL\ncreateFk=false");
        try (var resources = new JobResources(List.of(), null, null, null, false, CancellationToken.none())) {
            var profile = JobProfileReader.read(file.toString(), resources, new ArrayList<>());
            assertEquals(new JobProfileReader.Value(file.toRealPath(), "NULL"), profile.values().get(JobOption.MODELS));
            assertEquals(base.toRealPath(), profile.values().get(JobOption.IMPORT_BID).source());
            assertEquals(Map.of(JobOption.CREATE_FK, "false", JobOption.IMPORT_BID, "true"), profile.active());
        }
    }
}
