package guru.interlis.db;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/** Launch the unpacked scripts on real stores. DuckDB populates the runner cache before dbTest. */
final class VendorSmokeTest {
    @TempDir Path work;

    @Test @Tag("gpkg") void gpkg() throws Exception { roundTrip("gpkg", null); }
    @Test @Tag("filegdb") void filegdb() throws Exception { roundTrip("filegdb", null); }
    @Test @Tag("duckdb") void duckdb() throws Exception { roundTrip("duckdb", null); }

    @Test @Tag("postgis") void postgis() throws Exception {
        try (var server = new PostgisTestServer()) {
            roundTrip("postgis", new TestDatabase(work, server.container(), "smoke"));
        }
    }

    private void roundTrip(String id, TestDatabase db) throws Exception {
        for (var file : List.of("Simple23.ili", "Simple23a.xtf")) {
            try (var in = getClass().getResourceAsStream("/ili2db-5.5.2/" + file)) {
                Files.copy(Objects.requireNonNull(in), work.resolve(file));
            }
        }
        var target = db == null ? List.of("--db-file", id.equals("filegdb") ? "data.gdb" : "data." + id)
                : db.productOptions();
        for (var action : List.of("schemaimport", "import", "export")) {
            var args = new ArrayList<>(List.of(action, "--model", "Simple23", "--repository", "."));
            args.addAll(target);
            if (action.equals("schemaimport")) {
                if (id.equals("duckdb")) args.add("--stroke-arcs");
                args.addAll(List.of("--create-basket-col", "--create-tid-col", "Simple23.ili"));
            } else {
                args.addAll(List.of("--offline", "--dataset", "demo"));
                if (action.equals("import")) args.addAll(List.of("--import-bid", "--import-tid", "Simple23a.xtf"));
                else args.addAll(List.of("--export-id", "transfer", "--output", "out.xtf"));
            }
            var log = work.resolve(action + ".log");
            var job = new FixtureArguments.Invocation(args, db == null ? null : db.password);
            var process = InstalledTool.product(work, id, job).directory(work.toFile())
                    .redirectErrorStream(true).redirectOutput(log.toFile()).start();
            try {
                assertTrue(process.waitFor(180, TimeUnit.SECONDS), action);
                assertEquals(0, process.exitValue(), Files.readString(log));
            } finally {
                if (process.isAlive()) process.destroyForcibly();
            }
        }
        var result = Files.readString(work.resolve("out.xtf"));
        assertTrue(result.contains("TID=\"o1\"") && result.contains("BID=\"b1\"")
                && result.contains("<attr1>gugus</attr1>"), result);
    }
}
