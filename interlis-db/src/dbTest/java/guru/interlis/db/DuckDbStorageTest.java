package guru.interlis.db;

import guru.interlis.execution.CancellationToken;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static guru.interlis.db.BackendProfile.Access.*;
import static org.junit.jupiter.api.Assertions.*;

/** Uses the matching pre-installed spatial extension. All data is private to one test. */
@EnabledIfSystemProperty(named = "duckdbSpatial", matches = "true")
final class DuckDbStorageTest {
    @TempDir Path work;

    private String run(int expected, String... arguments) {
        var cli = new ArrayList<>(List.of("--dbfile", work.resolve("places.duckdb").toString(), "--dbschema", "survey",
                "--modeldir", work.toString(), "--models", "Places"));
        cli.addAll(List.of(arguments));
        var diagnostic = new StringWriter();
        assertEquals(expected, Ili2dbCli.run(DatabaseCommand.Profile.ILI2DUCKDB, cli.toArray(String[]::new),
                new PrintWriter(diagnostic), CancellationToken.none()), diagnostic::toString);
        return diagnostic.toString();
    }

    private Path copy(String name) throws Exception {
        var file = work.resolve(name);
        try (var input = getClass().getResourceAsStream("/" + name)) {
            Files.copy(java.util.Objects.requireNonNull(input), file);
        }
        return file;
    }

    private List<String> snapshot() throws Exception {
        var results = new ArrayList<String>();
        try (var db = BackendTestFactory.duckdb(work).open(EXPORT, null);
             var statement = db.connection().createStatement()) {
            for (var table : List.of("item", "site", "T_ILI2DB_BASKET", "T_ILI2DB_DATASET", "T_ILI2DB_IMPORT",
                    "T_ILI2DB_IMPORT_BASKET", "T_ILI2DB_SETTINGS")) {
                try (var rows = statement.executeQuery("SELECT * FROM survey." + table + " ORDER BY ALL")) {
                    while (rows.next()) {
                        for (int field = 1; field <= rows.getMetaData().getColumnCount(); field++) results.add(rows.getString(field));
                    }
                }
            }
        }
        return results;
    }

    @Test void transactionsAndIsolatedMutations() throws Exception {
        Path input = copy("Places.xtf");
        Path model = copy("Places.ili");
        Path broken = Files.writeString(work.resolve("late.xtf"), Files.readString(input).replace(">3<", ">33<"));
        run(1, "--import", "--doSchemaImport", "--noSmartMapping", "--strokeArcs", "--defaultSrsCode", "2056", broken.toString());
        assertFalse(Files.exists(work.resolve("places.duckdb")));
        run(0, "--schemaimport", "--noSmartMapping", "--sqlEnableNull", "--strokeArcs", "--defaultSrsCode", "2056",
                "--createTidCol", "--createBasketCol", "--createImportTabs", model.toString());
        var target = BackendTestFactory.duckdb(work);
        try (var first = target.open(IMPORT, null)) {
            assertThrows(DbException.class, () -> target.open(DELETE, null));
            assertThrows(DbException.class, () -> target.open(EXTEND, null));
            assertFalse(first.connection().getAutoCommit());
        }
        Path control = Files.writeString(work.resolve("control.xtf"), Files.readString(input)
                .replace("BID=\"b", "BID=\"ctrl").replace("TID=\"", "TID=\"c"));
        run(0, "--import", "--dataset", "control", "--importTid", "--importBid", control.toString());
        var before = snapshot();
        assertTrue(run(1, "--import", "--dataset", "failed", broken.toString()).contains("Validation failed"));
        assertEquals(before, snapshot());
        Path changed = Files.writeString(work.resolve("updated.xtf"), Files.readString(input).replace("Bern", "Thun"));
        run(0, "--import", "--dataset", "selected", "--importTid", "--importBid", input.toString());
        run(0, "--update", "--dataset", "selected", "--importTid", "--importBid", changed.toString());
        run(0, "--validate", "--dataset", "selected");
        Path output = work.resolve("out.xtf");
        run(0, "--export", "--dataset", "selected", "--exportTid", output.toString());
        String xml = Files.readString(output);
        assertTrue(xml.contains("Thun") && xml.contains("2600000.25") && xml.contains("1200000.125"), xml);
        run(0, "--replace", "--dataset", "selected", "--importTid", "--importBid", input.toString());
        run(0, "--delete", "--dataset", "selected");
        run(0, "--export", "--dataset", "control", "--exportTid", output.toString());
        assertTrue(Files.readString(output).contains("Bern"));
        assertFalse(snapshot().contains("selected"));
    }

    @Test void rejectsBadGeometryAndPreservesDestination() throws Exception {
        Path model = copy("Places.ili");
        run(1, "--schemaimport", "--strokeArcs", "--createGeomIdx", "--defaultSrsCode", "2056", model.toString());
        assertFalse(Files.exists(work.resolve("places.duckdb")));
        run(0, "--schemaimport", "--strokeArcs", "--defaultSrsCode", "2056", model.toString());
        try (var db = BackendTestFactory.duckdb(work).open(IMPORT, null);
             var sql = db.connection().createStatement()) {
            sql.executeUpdate("UPDATE survey.T_ILI2DB_COLUMN_PROP SET setting='4326' WHERE tag='ch.ehi.ili2db.srid'");
            db.commit();
        }
        Path destination = Files.writeString(work.resolve("export.xtf"), "keep");
        assertTrue(run(1, "--export", destination.toString()).contains("2056"));
        assertEquals("keep", Files.readString(destination));
    }
}
