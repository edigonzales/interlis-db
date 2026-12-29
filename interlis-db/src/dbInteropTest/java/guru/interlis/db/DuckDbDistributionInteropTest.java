package guru.interlis.db;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/** Same file format, class path installation and process arguments for both implementations. */
@EnabledIfSystemProperty(named = "duckdbSpatial", matches = "true")
final class DuckDbDistributionInteropTest {
    @TempDir Path work;
    private final String name = "ili2duckdb-" + System.getProperty("ili2db.reference.version");

    private void run(String installation, String action, String... args) throws Exception {
        var command = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-jar", installation + "/" + name + ".jar", action, "--dbfile", "places.duckdb", "--dbschema", "survey",
                "--models", "Places", "--modeldir", "."));
        command.addAll(List.of(args));
        var log = work.resolve("log.txt");
        var process = new ProcessBuilder(command).directory(work.toFile()).redirectErrorStream(true)
                .redirectOutput(log.toFile()).start();
        try {
            assertTrue(process.waitFor(60, TimeUnit.SECONDS), action);
            assertEquals(0, process.exitValue(), installation + " " + action + Files.readString(log));
        } finally {
            process.destroyForcibly();
        }
    }

    private List<String> catalog() throws Exception {
        var columns = new ArrayList<String>();
        try (var db = BackendTestFactory.duckdb(work).open(BackendProfile.Access.EXPORT, null);
             var sql = db.connection().createStatement();
             var rows = sql.executeQuery("""
                     SELECT lower(table_name), lower(column_name), data_type FROM information_schema.columns
                     WHERE table_schema='survey' AND table_name IN ('site', 'item') ORDER BY table_name, ordinal_position
                     """)) {
            while (rows.next()) columns.add(rows.getString(1) + "." + rows.getString(2) + " " + rows.getString(3));
        }
        return columns;
    }

    @Test void createWriteAndExportWithBothInstallations() throws Exception {
        for (var file : List.of("Places.ili", "Places.xtf")) {
            try (var stream = getClass().getResourceAsStream("/" + file)) {
                Files.copy(java.util.Objects.requireNonNull(stream), work.resolve(file));
            }
        }
        var installations = List.of("reference", "replacement");
        for (var dist : installations) DistributionInteropTest.unpack(work, name, dist);
        for (var creator : installations) {
            run(creator, "--schemaimport", "--strokeArcs", "--noSmartMapping", "--sqlEnableNull",
                    "--defaultSrsCode", "2056", "Places.ili");
            assertEquals(List.of("item.t_id BIGINT", "item.aname VARCHAR", "item.amount INTEGER",
                    "site.t_id BIGINT", "site.label VARCHAR", "site.location GEOMETRY"), catalog());
            var file = work.resolve("places.duckdb");
            var empty = Files.move(file, work.resolve(creator + ".duckdb"));
            for (var writer : installations) {
                Files.copy(empty, file);
                run(writer, "--import", "Places.xtf");
                for (var reader : installations) {
                    run(reader, "--export", "out.xtf");
                    Path out = work.resolve("out.xtf");
                    String xml = Files.readString(out);
                    assertTrue(xml.contains(">Bern<") && xml.contains(">foo<") && xml.contains(">3<")
                            && xml.contains(">2600000.25") && xml.contains(">1200000.125"), xml);
                    Files.delete(out);
                }
                Files.delete(file);
            }
        }
    }
}
