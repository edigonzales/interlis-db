package guru.interlis.db;

import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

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

    String run(boolean original, int expected, ToolCall call) throws Exception {
        return run(original, expected, call.arguments(original));
    }

    String run(boolean original, int expected, String... args) throws Exception {
        var dist = original ? "reference" : "replacement";
        var command = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-XX:TieredStopAtLevel=1", "--enable-native-access=ALL-UNNAMED", "-Duser.home=" + work,
                "-jar", "installed/" + name + ".jar", "--modeldir", String.join(";", search)));
        command.addAll(connectionOptions());
        command.addAll(List.of(args));
        var log = work.resolve(++sequence + ".log");
        var stdout = work.resolve(sequence + ".stdout");
        int code;
        Path installed = Files.move(work.resolve(dist), work.resolve("installed"));
        try {
            var process = InstalledTool.process(original, command, work).directory(work.toFile())
                    .redirectError(log.toFile()).redirectOutput(stdout.toFile()).start();
            try {
                assertTrue(process.waitFor(timeoutSeconds(), java.util.concurrent.TimeUnit.SECONDS), log.toString());
                code = process.exitValue();
            } finally {
                if (process.isAlive()) process.destroyForcibly().waitFor();
            }
        } finally {
            Files.move(installed, work.resolve(dist));
        }
        assertTrue(Files.readString(stdout).isBlank(), () -> "Unexpected stdout from " + dist + " " + List.of(args));
        var text = logText(log, db.password);
        // 5.5.2 leaves an invalid sequence argument to Long.parseLong in the launcher.
        if (!(original && expected == 1 && List.of(args).contains("--idSeqMin")
                && text.contains("NumberFormatException"))) assertFalse(text.contains("Exception in thread"), text);
        assertEquals(expected, code, () -> dist + " " + List.of(args) + " " + text);
        return text;
    }

    int timeoutSeconds() { return 90; }

    /** Compare all user and metadata table counts before and after failed writes. */
    Map<String, String> rowCounts() throws Exception {
        if (!db.postgis() && !Files.exists(db.file)) return Map.of();
        try (var sql = db.connect()) {
            var counts = new TreeMap<String, String>();
            var tables = catalogKeys(sql, db.postgis()
                    ? "SELECT tablename FROM pg_tables WHERE schemaname='" + db.schema() + "'"
                    : "SELECT name FROM sqlite_schema WHERE type='table' AND name NOT LIKE 'sqlite_%'");
            for (String table : tables) {
                var name = Database.qualified(db.postgis() ? db.schema() : "main", table);
                counts.put(table, scalar(sql, "SELECT count(*) FROM " + name));
            }
            return counts;
        }
    }

    DbSchemaCatalog catalog() throws Exception {
        try (var sql = db.connect()) { return DbSchemaCatalog.physical(sql, db.postgis(), db.schema()); }
    }

}
