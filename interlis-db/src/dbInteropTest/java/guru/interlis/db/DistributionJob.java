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
    List<String> search = List.of(".", "%ILI_FROM_DB");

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

    List<String> connectionOptions() { return db.referenceOptions(); }

    String run(boolean original, int expected, String... args) throws Exception {
        var dist = original ? "reference" : "replacement";
        var command = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-XX:TieredStopAtLevel=1", "--enable-native-access=ALL-UNNAMED", "-Duser.home=" + work,
                "-jar", dist + "/" + name + ".jar", "--modeldir", String.join(";", search)));
        command.addAll(connectionOptions());
        command.addAll(List.of(args));
        var log = work.resolve(++sequence + ".log");
        var stdout = work.resolve(sequence + ".stdout");
        var process = new ProcessBuilder(command).directory(work.toFile())
                .redirectError(log.toFile()).redirectOutput(stdout.toFile()).start();
        try {
            assertTrue(process.waitFor(timeoutSeconds(), java.util.concurrent.TimeUnit.SECONDS), log.toString());
        } finally {
            if (process.isAlive()) process.destroyForcibly();
        }
        int code = process.exitValue();
        assertTrue(Files.readString(stdout).isBlank(), () -> "Unexpected stdout from " + dist + " " + List.of(args));
        var text = logText(log, db.password);
        // 5.5.2 leaves an invalid sequence argument to Long.parseLong in the launcher.
        if (!(original && expected == 1 && List.of(args).contains("--idSeqMin")
                && text.contains("NumberFormatException"))) assertFalse(text.contains("Exception in thread"), text);
        assertEquals(expected, code, () -> dist + " " + List.of(args) + " " + text);
        return text;
    }

    int timeoutSeconds() { return 90; }

    DbSchemaCatalog catalog() throws Exception {
        try (var sql = db.connect()) { return DbSchemaCatalog.physical(sql, db.postgis(), db.schema()); }
    }

}
