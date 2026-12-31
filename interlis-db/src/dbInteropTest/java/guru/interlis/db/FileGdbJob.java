package guru.interlis.db;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.*;
import java.sql.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Each operation reopens a real directory with the packaged CLI in a separate JVM. */
final class FileGdbJob {
    private static final String NAME =
            "ili2filegdb-" + System.getProperty("ili2db.reference.version");
    final Path work;
    String search = ".;%ILI_FROM_DB";
    int timeoutSeconds = 90;
    private int sequence;

    FileGdbJob(Path work, String... files) throws Exception {
        this.work = Files.createDirectories(work);
        for (String file : files) copy("ili2db-5.5.2/" + file);
    }

    void copy(String resource) throws Exception {
        try (var in = getClass().getResourceAsStream("/" + resource)) {
            Files.copy(
                    Objects.requireNonNull(in, resource),
                    work.resolve(Path.of(resource).getFileName()));
        }
    }

    Connection open() throws Exception {
        return DriverManager.getConnection("jdbc:filegdb:" + work.resolve("data.gdb"));
    }

    String scalar(String query) throws Exception {
        try (var c = open()) {
            return DbTestSupport.scalar(c, query);
        }
    }

    /** Product only. The reference side runs against GeoPackage or PostGIS. */
    String run(int status, ToolCall call) throws Exception {
        return run(status, call.arguments(false));
    }

    String run(int status, String... args) throws Exception {
        var cmd =
                new ArrayList<>(
                        List.of(
                                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                                "-XX:TieredStopAtLevel=1",
                                "-Xmx160m",
                                "-Duser.home=" + work,
                                "-jar",
                                Path.of(System.getProperty("filegdb.install"), NAME + ".jar")
                                        .toString(),
                                "--dbfile",
                                "data.gdb",
                                "--modeldir",
                                search));
        cmd.addAll(List.of(args));
        var log = work.resolve(++sequence + ".log");
        var process =
                new ProcessBuilder(cmd)
                        .directory(work.toFile())
                        .redirectErrorStream(true)
                        .redirectOutput(log.toFile())
                        .start();
        try {
            assertTrue(process.waitFor(timeoutSeconds, TimeUnit.SECONDS), cmd::toString);
            String message = Files.readString(log);
            assertFalse(message.contains("Exception in thread"), message);
            assertEquals(status, process.exitValue(), () -> List.of(args) + " " + message);
            return message;
        } finally {
            if (process.isAlive()) process.destroyForcibly().waitFor();
        }
    }
}
