package guru.interlis.db;

import guru.interlis.db.DbTestSupport.Target;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.IntStream;

import static guru.interlis.db.DbTestSupport.assertCliSuccess;
import static guru.interlis.db.DbTestSupport.assertExportRejected;
import static guru.interlis.db.DbTestSupport.assertSchemaWithIdentityColumns;
import static guru.interlis.db.DbTestSupport.execute;
import static guru.interlis.db.DbTestSupport.postgisContainer;
import static guru.interlis.db.DbTestSupport.scalar;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Repeat the audit measurement on a dedicated server. Never reset another test's query counters. */
final class ExternalExportQueryTest {
    @org.junit.jupiter.api.Tag("postgis")
    @Test
    void queriesGrowPerBlockOfDistinctTargets(@TempDir Path work) throws Exception {
        try (var postgres = postgisContainer()) {
            postgres.withCommand("postgres", "-c", "shared_preload_libraries=pg_stat_statements");
            postgres.start();
            var db = new Target(work.resolve("unused.gpkg"), postgres, "export_calls");
            var fixture = new MultiFileImportFixtures(work, 24);
            assertSchemaWithIdentityColumns(db, fixture.model, fixture.source);
            var places = IntStream.range(0, 500).mapToObj(i -> fixture.place("p" + i, "Place " + i)).toArray(String[]::new);
            assertCliSuccess(db, "import", fixture.model, "targets",
                    fixture.delivery("places", fixture.basket("places", places)));

            try (var sql = db.connect()) {
                execute(sql, "CREATE EXTENSION IF NOT EXISTS pg_stat_statements");
                int baseline = 0;
                var output = work.resolve("export.xtf");
                for (int size : List.of(1, 10, 100, 500)) {
                    for (boolean distinct : List.of(false, true)) {
                        String name = (distinct ? "distinct" : "shared") + size;
                        var surveys = IntStream.range(0, size).mapToObj(i ->
                                fixture.externalSurvey(name + "s" + i, "p" + (distinct ? i : 0), "places")).toArray(String[]::new);
                        assertCliSuccess(db, "import", fixture.model, name,
                                fixture.delivery(name, fixture.basket(name, surveys)));
                        scalar(sql, "SELECT pg_stat_statements_reset()");
                        assertCliSuccess(db, "export", fixture.model, name, output);
                        int calls = Integer.parseInt(scalar(sql, """
                                SELECT sum(calls) FROM pg_stat_statements
                                WHERE dbid = (SELECT oid FROM pg_database WHERE datname = current_database())
                                AND userid = (SELECT oid FROM pg_roles WHERE rolname = current_user)
                                AND query NOT LIKE '%pg_stat_statements%'
                                """));
                        System.out.println(name + " SQL calls = " + calls);
                        if (size == 1 && !distinct) baseline = calls;
                        assertTrue(baseline > 0);
                        // One Place lookup plus two collision checks (Place and Survey) per block.
                        int extraBlocks = distinct ? (size - 1) / ExternalExportReferences.BLOCK_SIZE : 0;
                        assertEquals(baseline + 3 * extraBlocks, calls, name);
                        assertTrue(Files.readString(output).contains("p" + (distinct ? size - 1 : 0) + "\""));
                    }
                }
                execute(sql, "UPDATE " + db.table("survey") + " SET t_ili_tid='p499' WHERE t_ili_tid='distinct500s0'");
                assertExportRejected(db, fixture.model, "distinct500", output, "Cannot export external reference to p499");
            }
        }
    }
}
