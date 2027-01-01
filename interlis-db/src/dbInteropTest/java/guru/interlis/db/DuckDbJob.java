package guru.interlis.db;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/** Exchange the launcher at a fixed path and close each JDBC inspection before the next process. */
abstract class DuckDbJob {
    @TempDir Path work;
    private final String name = "ili2duckdb-" + System.getProperty("ili2db.reference.version");

    static final List<String> TOOLS = List.of("reference", "replacement");
    static final String FILE = "exchange.ddb";

    @BeforeEach void prepare() throws Exception {
        for (String dist : TOOLS) {
            DistributionInteropTest.unpack(work, name, dist);
            assertTrue(Files.isRegularFile(dist.equals("reference")
                    ? work.resolve(dist + "/libs/duckdb_jdbc-1.5.2.1.jar")
                    : InstalledTool.script("duckdb").getParent().getParent().resolve("lib/duckdb_jdbc-1.5.2.1.jar")));
        }
        fixtures();
    }

    abstract void fixtures() throws Exception;

    void copy(String... files) throws Exception {
        for (var file : files) {
            try (var stream = getClass().getResourceAsStream("/" + file)) {
                Files.copy(java.util.Objects.requireNonNull(stream), work.resolve(Path.of(file).getFileName()));
            }
        }
    }

    String process(String installation, int expected, ToolCall call) throws Exception {
        return process(installation, expected, call.arguments(installation.equals("reference")));
    }

    String process(String installation, int expected, String... args) throws Exception {
        var command = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-XX:TieredStopAtLevel=1", "-jar", "installed/" + name + ".jar"));
        Files.move(work.resolve(installation), work.resolve("installed"));
        command.addAll(List.of(args));
        var log = work.resolve("log.txt");
        try {
            var builder = InstalledTool.process(installation.equals("reference"), command, work).directory(work.toFile()).redirectErrorStream(true)
                    .redirectOutput(log.toFile());
            // The original repository client otherwise reuses downloads across independent test runs.
            builder.environment().put("ILI_CACHE", work.resolve(installation + "-cache").toString());
            var process = builder.start();
            if (!process.waitFor(90, TimeUnit.SECONDS)) {
                process.destroyForcibly().waitFor();
                fail(command.toString());
            }
            String output = Files.readString(log);
            assertEquals(expected, process.exitValue(), installation + " " + command + output);
            String report = System.getenv("ILI2DB_JOB_REPORT");
            if (report != null) {
                // Keep option names only. Values may include local paths and connection details.
                var evidence = java.util.Arrays.stream(args).filter(arg -> arg.startsWith("--"))
                        .filter(arg -> !arg.contains("=") || arg.endsWith("=true"))
                        .map(arg -> installation + "\t" + arg.split("=", 2)[0] + "\t" + expected + "\t" + getClass().getSimpleName())
                        .toList();
                Files.write(Files.createTempFile(Path.of(report), "duckdb-", ".tsv"), evidence);
            }
            return output;
        } finally {
            Files.move(work.resolve("installed"), work.resolve(installation));
        }
    }

    Connection open() throws Exception {
        assertTrue(Files.isRegularFile(work.resolve(FILE)));
        var connection = DriverManager.getConnection("jdbc:duckdb:" + work.resolve(FILE));
        try (var statement = connection.createStatement()) {
            statement.execute("LOAD spatial");
            return connection;
        } catch (Exception failure) {
            connection.close();
            throw failure;
        }
    }

    void assertLocked(String tool, String model, String action, String... args) throws Exception {
        try (var held = open()) {
            assertFalse(held.isClosed());
            String log = job(tool, 1, "survey", model, action, args);
            assertTrue(log.contains(tool.equals("reference")
                    ? "Could not set lock on file" : "DuckDB file is locked by another process"), log);
        }
    }

    String job(String tool, int expected, String schema, String model, String action, String... args) throws Exception {
        var all = new ArrayList<>(List.of(action, "--dbfile", FILE, "--modeldir", ".", "--models", model));
        if (schema != null) all.addAll(List.of("--dbschema", schema));
        all.addAll(List.of(args));
        return process(tool, expected, all.toArray(String[]::new));
    }
}
