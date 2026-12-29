package guru.interlis.db;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static guru.interlis.db.DbTestSupport.assertCliFailure;
import static guru.interlis.db.DbTestSupport.assertCliSuccess;
import static guru.interlis.db.DbTestSupport.child;
import static guru.interlis.db.DbTestSupport.children;
import static guru.interlis.db.DbTestSupport.readDataSection;
import static org.junit.jupiter.api.Assertions.assertEquals;

final class Smart1ForwardInteropTest {
    private static final PostgisTestServer POSTGIS = new PostgisTestServer();

    @TempDir Path work;

    @AfterAll static void stopPostgis() { POSTGIS.close(); }

    @Test void geoPackage() throws Exception { exchange(false); }
    @Test void postgis() throws Exception { exchange(true); }

    private void exchange(boolean postgis) throws Exception {
        var reference = new ReferenceTool(work, postgis);
        var db = new TestDatabase(work, postgis ? POSTGIS.container() : null, "smart1_forward");
        var fixture = new ProfileFixtures(work, 23);
        String model = "ForwardLinks";
        var source = fixture.source(model, """
                CLASS Person = END Person;
                CLASS Pilot EXTENDS Person = END Pilot;
                CLASS Club = END Club;
                ASSOCIATION Membership =
                  Participant -- {0..*} Person;
                  Organisation -- {0..*} Club;
                END Membership;
                """);
        String targets = fixture.object(model, "Person", "p", "") + fixture.object(model, "Pilot", "q", "")
                + fixture.object(model, "Club", "c", "");
        String links = """
                <ForwardLinks.Data.Membership><Participant REF="p"/><Organisation REF="c"/></ForwardLinks.Data.Membership>
                <ForwardLinks.Data.Membership><Participant REF="q"/><Organisation REF="c"/></ForwardLinks.Data.Membership>
                """;
        var forward = fixture.data(model, "forward", links + targets);
        var backward = fixture.data(model, "backward", targets + links);
        InteropCommands.defaultSchema(reference, db, model, source);
        reference.run(db, "%ILI_FROM_DB", "--import", "--models", model, forward.toString());
        var output = work.resolve("native.xtf");
        assertCliSuccess(db, "export", model, null, output);
        assertPaths(output, 1);

        assertCliSuccess(db, "import", model, null, backward);
        assertCliSuccess(db, "import", model, null, forward);
        var combined = work.resolve("combined.xtf");
        reference.run(db, "%ILI_FROM_DB", "--export", "--models", model, combined.toString());
        assertPaths(combined, 3);

        var identified = db.peer("smart1_identified");
        reference.run(identified, work.toString(), "--schemaimport", "--models", model,
                "--createBasketCol", "--createTidCol", source.toString());
        assertCliSuccess(identified, "import", model, "existing", forward);
        var before = storedPaths(identified);
        assertEquals(2, before.size());
        assertCliSuccess(identified, "update", model, "existing", forward);
        assertEquals(before, storedPaths(identified));
        for (String replacement : List.of("", fixture.object(model, "Club", "q", ""))) {
            var bad = fixture.data(model, "forward", links + targets.replace(fixture.object(model, "Pilot", "q", ""), replacement));
            assertCliFailure(identified, "update", model, "existing", bad, "to q");
            assertEquals(before, storedPaths(identified));
        }
    }

    private static List<List<String>> storedPaths(TestDatabase db) throws Exception {
        try (var sql = db.connect()) {
            return DbSchemaCatalog.orderedRows(sql, """
                    SELECT p.t_ili_tid, p.t_id, m.organisation, c.t_ili_tid, m.t_basket
                    FROM %s m JOIN %s p ON p.t_id=m.participant JOIN %s c ON c.t_id=m.organisation
                    ORDER BY p.t_ili_tid
                    """.formatted(db.table("membership"), db.table("person"), db.table("club")));
        }
    }

    private static void assertPaths(Path file, int copies) throws Exception {
        var rows = children(readDataSection(file, 23)).stream().flatMap(b -> children(b).stream()).toList();
        // Default schemas generate new TIDs. Resolve both ends within this export.
        Map<String, String> types = rows.stream().filter(row -> row.hasAttribute("TID"))
                .collect(Collectors.toMap(row -> row.getAttribute("TID"), row -> row.getLocalName()));
        var paths = rows.stream().filter(row -> row.getLocalName().endsWith(".Membership"))
                .map(row -> types.get(child(row, "Participant").getAttribute("REF")) + "->"
                        + types.get(child(row, "Organisation").getAttribute("REF"))).sorted().toList();
        assertEquals(java.util.stream.Stream.of("ForwardLinks.Data.Person", "ForwardLinks.Data.Pilot")
                .flatMap(type -> java.util.Collections.nCopies(copies, type + "->ForwardLinks.Data.Club").stream())
                .toList(), paths);
    }
}
