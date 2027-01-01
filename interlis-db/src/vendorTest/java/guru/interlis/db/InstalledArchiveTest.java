package guru.interlis.db;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.jar.JarFile;

import static guru.interlis.db.DbTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;

/** Product archive and mutation boundary of the single public entry point. */
final class InstalledArchiveTest {
    @TempDir Path work;

    @Test @Tag("gpkg") void gpkgArchive() throws Exception { oneEntryPointInTheExtractedZip("gpkg"); }
    @Test @Tag("postgis") void postgisArchive() throws Exception { oneEntryPointInTheExtractedZip("postgis"); }
    @Test @Tag("filegdb") void filegdbArchive() throws Exception { oneEntryPointInTheExtractedZip("filegdb"); }
    @Test @Tag("duckdb") void duckdbArchive() throws Exception { oneEntryPointInTheExtractedZip("duckdb"); }

    private void oneEntryPointInTheExtractedZip(String id) throws Exception {
        Path bin = InstalledTool.script(id).getParent();
        try (var files = Files.list(bin)) {
            assertEquals(List.of("interlis-db-" + id, "interlis-db-" + id + ".bat"),
                    files.map(p -> p.getFileName().toString()).sorted().toList());
        }
        Path root = bin.getParent();
        try (var files = Files.walk(root)) {
            assertFalse(files.anyMatch(p -> p.getFileName().toString().matches("ili2(gpkg|pg|duckdb|filegdb)(-.*)?\\.jar")));
        }
        Path lib = root.resolve("lib");
        try (var files = Files.list(lib)) {
            var jars = files.map(p -> p.getFileName().toString()).toList();
            var drivers = java.util.Map.of("gpkg", "sqlite-jdbc-", "postgis", "postgresql-", "duckdb", "duckdb_jdbc-");
            drivers.forEach((vendor, prefix) -> assertEquals(id.equals(vendor) ? 1 : 0,
                    jars.stream().filter(name -> name.startsWith(prefix)).count(), prefix));
            for (var module : List.of("filegdb4j-jdbc", "filegdb4j-core", "filegdb4j-geometry", "h2")) {
                assertEquals(id.equals("filegdb") ? 1 : 0, jars.stream().filter(name -> name.startsWith(module + "-")).count(), module);
            }
        }
        String name = "interlis-db-" + System.getProperty("interlis.db.version") + ".jar";
        try (var archive = new JarFile(lib.resolve(name).toFile())) {
            assertNotNull(archive.getJarEntry("guru/interlis/db/Main.class"));
            assertFalse(archive.stream().anyMatch(entry -> entry.getName().matches(
                    "guru/interlis/db/(Ili2dbCli|Ili2gpkg|Ili2pg|Ili2duckdb|Ili2filegdb|CommandHost|Main\\$NativeOptions|DatabaseCommand\\$Profile)(\\$.*)?\\.class")));
        }
    }

    @Test @Tag("gpkg") void geoPackageRejectsOldDeletes() throws Exception {
        verify(new TestDatabase(work, null, "existing"));
    }

    @Test @Tag("postgis") void postgisRejectsOldDeletes() throws Exception {
        try (var server = new PostgisTestServer()) {
            verify(new TestDatabase(work, server.container(), "existing"));
        }
    }

    private void verify(TestDatabase db) throws Exception {
        for (String file : List.of("Simple23.ili", "Simple23a.xtf")) {
            try (var input = getClass().getResourceAsStream("/ili2db-5.5.2/" + file)) {
                Files.copy(java.util.Objects.requireNonNull(input), work.resolve(file));
            }
        }
        assertSchemaWithIdentityColumns(db, "Simple23", work.resolve("Simple23.ili"));
        assertCliSuccess(db, "import", "Simple23", "existing", work.resolve("Simple23a.xtf"));
        var nativeTarget = db.postgis ? List.of("--pg-url", db.url, "--schema", db.schema, "--user", db.user)
                : List.of("--gpkg", db.file.toString());
        var previous = new ArrayList<>(List.of("delete", "--model", "Simple23", "--dataset", "existing"));
        previous.addAll(nativeTarget);
        var reference = new ArrayList<>(List.of("--delete", "--models", "Simple23", "--dataset", "existing"));
        var connection = db.referenceOptions();
        reference.addAll(db.postgis ? connection.subList(0, connection.indexOf("--dbpwd")) : connection);
        try (var sql = db.connect()) {
            String query = "SELECT t_id FROM " + db.table("classa1") + " WHERE t_ili_tid='o1' AND attr1='gugus'";
            String id = scalar(sql, query);
            assertNotNull(id);
            var cli2 = new ArrayList<>(List.of("delete", "--backend", db.postgis ? "postgis" : "gpkg",
                    "--model", "Simple23", "--dataset", "existing"));
            cli2.addAll(db.productOptions());
            for (var args : List.of(previous, reference, cli2)) {
                var before = db.postgis ? null : Files.readAllBytes(db.file);
                var rejected = InstalledTool.run(db, args);
                assertEquals(2, rejected.code(), rejected::diagnostics);
                assertEquals(id, scalar(sql, query));
                if (!db.postgis) assertArrayEquals(before, Files.readAllBytes(db.file));
            }
        }
    }
}
