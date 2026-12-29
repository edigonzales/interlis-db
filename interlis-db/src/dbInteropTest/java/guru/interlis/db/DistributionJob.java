package guru.interlis.db;

import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static guru.interlis.db.DbTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;

/** Isolated original and replacement installations in one process-test workspace. */
abstract class DistributionJob {
    private final PostgisTestServer server;

    DistributionJob(PostgisTestServer server) { this.server = server; }

    @TempDir Path work;
    TestDatabase db;
    private String name;
    int sequence;

    void setup(boolean pg, String scope, String... files) throws Exception {
        db = new TestDatabase(work, pg ? server.container() : null, scope, scope);
        name = (pg ? "ili2pg" : "ili2gpkg") + "-" + System.getProperty("ili2db.reference.version");
        for (var dist : List.of("reference", "replacement")) DistributionInteropTest.unpack(work, name, dist);
        for (var file : files) {
            String prefix = file.startsWith("Places.") ? "/" : "/ili2db-5.5.2/";
            try (var input = getClass().getResourceAsStream(prefix + file)) {
                Files.copy(java.util.Objects.requireNonNull(input, file), work.resolve(file));
            }
        }
    }

    String run(boolean original, int expected, String... args) throws Exception {
        var dist = original ? "reference" : "replacement";
        var command = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-XX:TieredStopAtLevel=1", "--enable-native-access=ALL-UNNAMED", "-Duser.home=" + work,
                "-jar", dist + "/" + name + ".jar", "--modeldir", ".;%ILI_FROM_DB"));
        command.addAll(db.referenceOptions());
        command.addAll(List.of(args));
        var log = work.resolve(++sequence + ".log");
        int code = SchemaReplayTest.launch(work, log, command);
        var text = logText(log, db.password);
        assertEquals(expected, code, () -> dist + " " + List.of(args) + " " + text);
        return text;
    }

    DbSchemaCatalog catalog() throws Exception {
        try (var sql = db.connect()) { return DbSchemaCatalog.physical(sql, db.postgis(), db.schema()); }
    }

}
