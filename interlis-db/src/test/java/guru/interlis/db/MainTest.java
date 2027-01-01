package guru.interlis.db;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import guru.interlis.execution.CancellationToken;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class MainTest {
    @TempDir Path work;

    private JsonObject run(int code, String backend, String... args) {
        var argv = new ArrayList<>(List.of(args));
        argv.add("--json");
        var stdout = new StringWriter();
        var stderr = new StringWriter();
        int actual = Main.run(backend, argv.toArray(String[]::new), new PrintWriter(stdout), new PrintWriter(stderr),
                "secret-key", () -> code == 4);
        assertEquals(code, actual, stderr::toString);
        assertFalse((stdout.toString() + stderr).contains("secret-key"));
        var result = JsonParser.parseString(stdout.toString()).getAsJsonObject();
        assertEquals(code, result.get("exitCode").getAsInt());
        return result;
    }

    @Test void versionUsageIoAndCancellation() {
        var version = run(0, "gpkg", "version");
        assertEquals(3, version.get("cliVersion").getAsInt());
        assertEquals(1, version.get("formatVersion").getAsInt());
        run(2, "gpkg", "help");
        run(2, "gpkg", "validate", "--backend", "gpkg", "--db-file", "missing.gpkg", "--model", "Places");
        run(2, "gpkg", "import", "--dbpwd", "secret-key");
        run(2, "postgis", "validate", "--db-url", "jdbc:postgresql://secret-key@host/db", "--db-user", "u");
        run(2, "gpkg", "validate", "--db-file", "missing.gpkg");
        run(3, "gpkg", "validate", "--db-file", "missing.gpkg", "--model", "Places",
                "--job-profile", work.resolve("missing.ini").toString());
        run(4, "gpkg", "validate", "--db-file", "missing.gpkg", "--model", "Places");
        var help = new StringWriter();
        assertEquals(0, Main.run("gpkg", new String[]{"help", "export"}, new PrintWriter(help),
                new PrintWriter(Writer.nullWriter()), null, CancellationToken.none()));
        assertTrue(help.toString().contains("--export-id"));
        var closed = new PrintWriter(new StringWriter());
        closed.close();
        assertEquals(3, Main.run("gpkg", new String[]{"version", "--json"}, closed,
                new PrintWriter(Writer.nullWriter()), null, CancellationToken.none()));
    }

    @Test void explainWithoutNetworkOrDatabase() throws Exception {
        var profile = Files.writeString(work.resolve("schema.ini"), "[ch.ehi.ili2db]\ndisableValidation=true\n");
        var log = work.resolve("job.log");
        try (var server = new java.net.ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress())) {
            server.setSoTimeout(100);
            explain(profile, log, server.getLocalPort());
            assertThrows(java.net.SocketTimeoutException.class, server::accept);
        }
    }

    @Test void logsCannotTruncateInputsOrShareTargets() throws Exception {
        var file = Files.writeString(work.resolve("protected.gpkg"), "keep");
        var log = work.resolve("collision");
        run(2, "gpkg", "validate", "--db-file", file.toString(), "--model", "Places",
                "--log", file.toString());
        run(2, "gpkg", "validate", "--db-file", file.toString(), "--model", "Places",
                "--log", log.toString(), "--xtflog", log.toString());
        assertEquals("keep", Files.readString(file));
        assertFalse(Files.exists(log));
    }

    private void explain(Path profile, Path log, int port) {
        for (boolean override : List.of(true, false)) {
            var args = new ArrayList<>(List.of("import", "--db-name", "missing",
                    "--db-host", "localhost", "--db-port", "1", "--db-user", "tester", "--job-profile", profile.toString(),
                    "--repository", "http://localhost:" + port + "/", "--offline", "--explain-config", "--log", log.toString(),
                    "--post-script", "missing.sql", "ilidata:missing"));
            if (override) args.add("--disable-validation=false");
            var config = run(0, "postgis", args.toArray(String[]::new)).getAsJsonObject("configuration");
            assertEquals(override ? "on" : "off", config.get("validation").getAsString());
            var setting = config.getAsJsonObject("settings").getAsJsonObject("disable-validation");
            assertEquals("schema.ini", setting.get("source").getAsString());
            assertEquals("true", setting.get("profileValue").getAsString());
            assertEquals(override ? "cli" : "profile", setting.get("origin").getAsString());
            assertFalse(Files.exists(log));
        }
    }
}
