package guru.interlis.db;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/** Optional corpus measurement driven by tools/replay_ili2db.py. Differences are evidence, not assertions. */
@EnabledIfEnvironmentVariable(named = "ILI2DB_SCHEMA_REPLAY", matches = ".+")
final class SchemaReplayTest {
    private final boolean crossExport = Boolean.parseBoolean(System.getenv("ILI2DB_CROSS_EXPORT"));
    private final Path work = Path.of(System.getenv("ILI2DB_SCHEMA_REPLAY"));
    // A concurrent DROP SCHEMA can invalidate another worker's PostGIS geometry_columns scan.
    private final ConcurrentLinkedQueue<PostgisTestServer> servers = new ConcurrentLinkedQueue<>();
    private final ThreadLocal<PostgisTestServer> server = ThreadLocal.withInitial(() -> {
        var instance = new PostgisTestServer();
        servers.add(instance);
        return instance;
    });

    @Test void measure() throws Exception {
        var inputs = Files.readAllLines(work.resolve("jobs.tsv"));
        try (var pool = Executors.newFixedThreadPool(Integer.parseInt(System.getenv("ILI2DB_WORKERS")));
             var output = Files.newBufferedWriter(work.resolve("comparison.csv"))) {
            boolean transfers = Boolean.parseBoolean(System.getenv("ILI2DB_TRANSFER"));
            if (transfers) output.write("Backend,Profil,XTF,Creator,Writer,Schema,Import,Ref,DB\n");
            else output.write("Backend,Profil,ILI,Ref,Ref2,DB,Referenzvariation,Unterschiede"
                    + (crossExport ? ",RefAusRef,DBAusRef,RefAusDB,DBAusDB" : "") + "\n");
            var jobs = new ArrayList<Callable<String>>();
            for (var backend : List.of("ili2pg", "ili2gpkg")) {
                var name = backend + "-" + System.getProperty("ili2db.reference.version");
                Files.createDirectory(work.resolve(backend));
                for (var dist : List.of("reference", "replacement")) {
                    DistributionInteropTest.unpack(work.resolve(backend), name, dist);
                }
                for (var input : inputs) {
                    int index = jobs.size();
                    jobs.add(() -> {
                        var job = input.split("\\t");
                        if (!transfers) return compare(index, backend, name, job);
                        var directory = Files.createDirectory(work.resolve("case" + index));
                        var db = new TestDatabase(directory, backend.equals("ili2pg") ? server.get().container() : null, "case" + index);
                        return new TransferReplay(directory, db, work.resolve(backend), name, job[2]).measure(job);
                    });
                }
            }
            var futures = jobs.stream().map(pool::submit).toList();
            for (var future : futures) {
                output.write(future.get());
                output.flush();
            }
        } finally {
            servers.forEach(PostgisTestServer::close);
        }
    }

    private String compare(int index, String backend, String name, String[] job) throws Exception {
        var directory = Files.createDirectory(work.resolve("case" + index));
        var pg = backend.equals("ili2pg") ? server.get().container() : null;
        var db = new TestDatabase(directory, pg, "case" + index);
        var results = new ArrayList<DbSchemaCatalog>();
        var exports = new ArrayList<String>();
        var row = new ArrayList<>(List.of(backend, job[0], job[1]));
        for (var dist : List.of("reference", "reference", "replacement")) {
            var log = directory.resolve(results.size() + ".log");
            var command = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                    "-Xmx384m", "-XX:TieredStopAtLevel=1", "--enable-native-access=ALL-UNNAMED",
                    "-Duser.home=" + directory, "-jar", work.resolve(backend).resolve(dist).resolve(name + ".jar").toString(),
                    "--schemaimport"));
            command.addAll(db.referenceOptions());
            command.addAll(List.of("--modeldir", Path.of(job[3]).getParent().toString(), "--models", job[2]));
            command.addAll(List.of(job).subList(4, job.length));
            command.add(job[3]);
            int exit = launch(directory, log, command, dist.equals("reference"));
            row.add(exit == 0 ? "OK" : "Fehler");
            if (crossExport && results.size() != 1) {
                for (var reader : List.of("reference", "replacement")) {
                    String output = results.size() + "-" + reader;
                    if (exit != 0) {
                        exports.add("");
                        continue;
                    }
                    var export = new ArrayList<>(command.subList(0, command.indexOf("-jar") + 1));
                    export.add(work.resolve(backend).resolve(reader).resolve(name + ".jar").toString());
                    export.add("--export");
                    export.addAll(db.referenceOptions());
                    export.addAll(List.of("--models", job[2], "--modeldir", "%ILI_FROM_DB", output + ".xtf"));
                    int status = launch(directory, directory.resolve(output + ".log"), export, reader.equals("reference"));
                    if (status == 0) assertTrue(Files.size(directory.resolve(output + ".xtf")) > 0);
                    exports.add(status == 0 ? "OK" : "Fehler");
                }
            }
            if (db.postgis || exit == 0) {
                try (var sql = db.connect()) {
                    results.add(exit == 0 ? DbSchemaCatalog.physical(sql, db.postgis, db.schema) : null);
                    // Only the private container and the generated schema of this task are used.
                    if (db.postgis) DbTestSupport.execute(sql, "drop schema if exists " + db.schema + " cascade");
                }
            } else results.add(null);
            if (!db.postgis) Files.deleteIfExists(db.file);
        }
        row.add(diff(results.get(0), results.get(1), directory.resolve("repeat.txt")));
        row.add(diff(results.get(0), results.get(2), directory.resolve("differences.txt")));
        row.addAll(exports);
        return String.join(",", row) + "\n";
    }

    static int launch(Path directory, Path log, List<String> command, boolean original) throws Exception {
        var process = InstalledTool.process(original, command, directory).directory(directory.toFile())
                .redirectErrorStream(true).redirectOutput(log.toFile()).start();
        try {
            assertTrue(process.waitFor(90, TimeUnit.SECONDS), log.toString());
            int code = process.exitValue();
            assertTrue(code == 0 || (code == 1 || !original && (code == 2 || code == 3 || code == 5)) && !Files.readString(log).contains("Exception in thread"), log.toString());
            return code;
        } finally {
            process.destroyForcibly();
        }
    }

    private static String render(List<String> row) {
        return row.stream().map(value -> value == null ? "NULL" : "'" + value.replace("'", "''")
                .replace("\\", "\\\\").replace("\r", "\\r").replace("\n", "\\n") + "'").toList().toString();
    }

    private static String diff(DbSchemaCatalog left, DbSchemaCatalog right, Path report) throws IOException {
        if (left == null) return right == null ? "" : "nur rechts erfolgreich";
        if (right == null) return "nur links erfolgreich";
        var changed = new TreeSet<>(left.relations().keySet());
        changed.addAll(right.relations().keySet());
        changed.removeIf(key -> Objects.equals(left.relations().get(key), right.relations().get(key)));
        var lines = new TreeSet<String>();
        for (var key : changed) {
            var reference = left.relations().getOrDefault(key, Set.of());
            var replacement = right.relations().getOrDefault(key, Set.of());
            for (var row : reference) if (!replacement.contains(row)) lines.add(key + " - " + render(row));
            for (var row : replacement) if (!reference.contains(row)) lines.add(key + " + " + render(row));
        }
        Files.write(report, lines);
        return changed.isEmpty() ? "gleich" : String.join("|", changed);
    }
}
