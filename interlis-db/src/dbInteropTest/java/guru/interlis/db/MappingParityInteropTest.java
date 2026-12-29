package guru.interlis.db;

import guru.interlis.execution.CancellationToken;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Unmodified reference deliveries. A new database per direction prevents accidental self-roundtrips. */
final class MappingParityInteropTest {
    private static final PostgisTestServer POSTGIS = new PostgisTestServer();
    @TempDir Path work;

    @AfterAll static void shutdown() { POSTGIS.close(); }
    @Test void geoPackage() throws Exception { compare(null); }
    @Test void postgis() throws Exception { compare(POSTGIS.container()); }

    private record Case(String model, String delivery, String marker) { }

    private void compare(PostgreSQLContainer postgres) throws Exception {
        var reference = new ReferenceTool(work, postgres != null);
        int number = 0;
        for (var example : List.of(
                new Case("AssocUpdate1", "AssocUpdate1a.xtf", "REF=\"c34c86ec-2a75-4a89-a194-f9ebc422f8bc\""),
                new Case("RefAttr1", "RefAttr1a.xtf", "<RefAttr1.TopicA.StructA1>"),
                new Case("Oid1", "Oid1a.xtf", "TID=\"81fc3941-01ec-4c51-b1ba-46b6295d9b4e\""),
                new Case("RefAttr23", "RefAttr23a.xtf", "<attra2 REF="),
                new Case("MultipleGeomAttrsExtendedClass", "MultipleGeomAttrsExtendedClass_a.xtf", ">2460001."),
                new Case("SurveyBag", "SurveyBag.xtf", ">2600100.125<"),
                new Case("View23", null, "View23.Topic"))) {
            var model = example.model();
            var ili = copy(model + ".ili");
            var input = example.delivery() == null ? null : copy(example.delivery());
            var options = new ArrayList<>(List.of("--schemaimport", "--models", model, "--noSmartMapping"));
            if (!model.equals("RefAttr23")) options.add("--sqlEnableNull");
            options.addAll(List.of("--defaultSrsCode", "2056", ili.toString()));
            var creation = options.toArray(String[]::new);
            for (boolean ownSchema : List.of(false, true)) {
                var db = new TestDatabase(work, postgres, "exchange" + ++number);
                if (ownSchema) run(db, creation);
                else reference.run(db, work.toString(), creation);
                var out = work.resolve("out" + number + ".xtf");
                String[] export = {"--export", "--models", model, out.toString()};
                if (input != null) {
                    var args = new String[]{"--import", "--models", model, input.toString()};
                    if (ownSchema) reference.run(db, "%ILI_FROM_DB", args);
                    else run(db, args);
                }
                run(db, export);
                check(example, out);
                Files.delete(out);
                reference.run(db, "%ILI_FROM_DB", export);
                check(example, out);
            }
        }
    }

    private void check(Case example, Path out) throws Exception {
        String xml = Files.readString(out);
        assertTrue(xml.contains(example.marker()), xml);
        if (example.model().equals("MultipleGeomAttrsExtendedClass")) {
            var derived = xml.substring(xml.indexOf("<MultipleGeomAttrsExtendedClass.Topic.ClassAx "));
            assertTrue(derived.substring(0, derived.indexOf("</MultipleGeomAttrsExtendedClass.Topic.ClassAx>"))
                    .contains(">2460002."), xml);
        }
        if (example.model().equals("RefAttr1")) assertEquals(6, xml.split("<ref REF=", -1).length - 1);
    }

    private Path copy(String name) throws Exception {
        var file = work.resolve(name);
        String directory = name.startsWith("SurveyBag.") ? "/" : "/ili2db-5.5.2/";
        try (var input = getClass().getResourceAsStream(directory + name)) {
            Files.copy(java.util.Objects.requireNonNull(input), file);
        }
        return file;
    }

    private void run(TestDatabase db, String... args) {
        var options = new ArrayList<>(db.referenceOptions());
        options.addAll(List.of("--modeldir", work.toString()));
        options.addAll(List.of(args));
        var error = new StringWriter();
        var profile = db.postgis ? DatabaseCommand.Profile.ILI2PG : DatabaseCommand.Profile.ILI2GPKG;
        assertEquals(0, Ili2dbCli.run(profile, options.toArray(String[]::new), new PrintWriter(error),
                CancellationToken.none()), () -> args[0] + " " + args[2] + " " + error);
    }
}
