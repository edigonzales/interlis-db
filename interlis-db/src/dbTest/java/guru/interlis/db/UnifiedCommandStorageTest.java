package guru.interlis.db;

import guru.interlis.db.DbTestSupport.Target;
import guru.interlis.db.PostgisTestServer.Backend;
import guru.interlis.execution.CancellationToken;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static guru.interlis.db.DbTestSupport.scalar;
import static org.junit.jupiter.api.Assertions.*;

final class UnifiedCommandStorageTest {
    private static final PostgisTestServer SERVER = new PostgisTestServer();
    @TempDir Path work;
    @AfterAll static void shutdown() { SERVER.close(); }

    private void run(Target db, String action, String... options) throws Exception {
        var args = new ArrayList<>(List.of(action, "--offline", "--repository", work.toString()));
        args.addAll(db.postgis ? List.of("--backend", "postgis", "--db-host", db.postgres.getHost(),
                "--db-port", db.postgres.getFirstMappedPort().toString(), "--db-name", db.postgres.getDatabaseName(),
                "--db-schema", db.schema, "--db-user", db.user)
                : List.of("--backend", "gpkg", "--db-file", db.file.toString()));
        args.addAll(List.of(options));
        var token = CancellationToken.none();
        try (var job = CommandResolver.resolve(CommandLineParser.parse(args.toArray(String[]::new)), db.password, token)) {
            job.execute(new PrintWriter(new StringWriter()), token, new JobResult());
        }
    }

    @ParameterizedTest @EnumSource(Backend.class)
    void lifecycle(Backend backend) throws Exception {
        var db = SERVER.target(work.resolve("test.gpkg"), backend);
        var fixtures = new ProfileFixtures(work, 23);
        var source = fixtures.source("Places", "CLASS Item = Label : MANDATORY TEXT*32; END Item;").toString();
        var data = fixtures.data("Places", "example",
                fixtures.object("Places", "Item", "o1", "<Label>test</Label>")).toString();
        assertThrows(DbException.class, () -> run(db, "schemaimport", "--schema-mode", "extend", source));
        if (!db.postgis) assertFalse(Files.exists(db.file));
        run(db, "schemaimport", "--schema-mode", "create", "--create-basket-col", "--create-tid-col", source);
        run(db, "schemaimport", "--schema-mode", "ensure", source);
        run(db, "schemaimport", "--schema-mode", "extend", source);
        assertThrows(DbException.class, () -> run(db, "schemaimport", "--create-tid-col=false", source));
        var profile = work.resolve("job.ini").toString();
        run(db, "export-job-profile", "--output", profile);
        var replay = SERVER.target(work.resolve("replay.gpkg"), backend);
        run(replay, "schemaimport", "--job-profile", profile, source);
        for (var action : List.of("import", "update", "replace")) {
            run(db, action, "--dataset", "demo", "--import-tid", "--import-bid", data);
        }
        run(db, "validate", "--dataset", "demo");
        var out = work.resolve("out.xtf");
        run(db, "export", "--dataset", "demo", "--output", out.toString(), "--export-id", "transfer");
        assertTrue(Files.readString(out).contains("o1"));
        run(replay, "import", "--import-tid", "--import-bid", out.toString());
        run(replay, "validate", "--model", "Places");
        var after = Files.writeString(work.resolve("after.sql"), "DELETE FROM nonexistent_table;").toString();
        var old = Files.readAllBytes(out);
        assertThrows(DbException.class, () -> run(db, "export", "--model", "Nonexistent",
                "--output", out.toString()));
        assertArrayEquals(old, Files.readAllBytes(out));
        var combined = SERVER.target(work.resolve("combined.gpkg"), backend);
        assertThrows(java.sql.SQLException.class, () -> run(combined, "import", "--with-schema",
                "--post-script", after, data));
        if (!combined.postgis) assertFalse(Files.exists(combined.file));
        run(combined, "import", "--with-schema", data);
        String id;
        try (var sql = db.connect()) {
            id = scalar(sql, "SELECT t_id || ':' || t_basket || ':' || label FROM " + db.table("item"));
        }
        assertThrows(java.sql.SQLException.class, () -> run(db, "delete", "--dataset", "demo", "--post-script", after));
        var bad = Files.writeString(work.resolve("broken.xtf"), "<broken/>");
        assertThrows(DbException.class, () -> run(db, "import", "--clear-data", data, bad.toString()));
        try (var sql = db.connect()) {
            assertEquals(id, scalar(sql, "SELECT t_id || ':' || t_basket || ':' || label FROM " + db.table("item")));
        }
        run(db, "delete", "--dataset", "demo");
        try (var sql = db.connect()) {
            assertEquals("0", scalar(sql, "SELECT count(*) FROM " + db.table("item")));
        }
    }
}
