package guru.interlis.db;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static guru.interlis.db.DbTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;

/** Run the same lifecycle and volume checks with the original JAR and the installed product script. */
@EnabledIfEnvironmentVariable(named = "ILI2DB_JOB_REPORT", matches = ".+")
@Execution(ExecutionMode.SAME_THREAD)
final class JobExchangeTest {
    private static final String ORIGINAL = "reference";
    private static final String REPLACEMENT = "replacement";
    private static final List<String> ALIGNED = List.of("--noSmartMapping", "--sqlEnableNull",
            "--defaultSrsAuth", "EPSG", "--defaultSrsCode", "2056");

    @TempDir Path work;
    private final List<String> report = new ArrayList<>();
    private TestDatabase db;
    private String launcher;
    private String creator;
    private List<String> mapping;

    @Test void geoPackageDefaults() throws Exception { qualify("ili2gpkg", false); }
    @Test void geoPackageAligned() throws Exception { qualify("ili2gpkg", true); }
    @Test void postgisDefaults() throws Exception { qualify("ili2pg", false); }
    @Test void postgisAligned() throws Exception { qualify("ili2pg", true); }

    private void qualify(String tool, boolean aligned) throws Exception {
        var profile = aligned ? "aligned" : "default";
        mapping = aligned ? ALIGNED : List.of();
        launcher = tool + "-" + System.getProperty("ili2db.reference.version");
        DistributionInteropTest.unpack(work, launcher, ORIGINAL);
        DistributionInteropTest.unpack(work, launcher, REPLACEMENT);
        report.add("job,creator,launcher,operation,file,exit,elapsed_ms,max_rss_bytes,version,arguments");
        try (var server = new PostgisTestServer()) {
            var postgres = tool.equals("ili2pg") ? server.container() : null;
            for (int version : List.of(23, 24)) {
                var fixture = new ProfileFixtures(work, version);
                fixture.linkedModel("Lifecycle");
                var first = Files.readString(fixture.linkedData("Lifecycle", "live"));
                Files.writeString(work.resolve("update.xtf"), first.replace(">linked<", ">updated<"));
                Files.writeString(work.resolve("retry.xtf"), first.replace(">linked<", ">retried<"));
                Files.writeString(work.resolve("bad.xtf"), first.replace(">linked<", ">wrong<")
                        .replace(fixture.reference("RefAsset", "live-target"), fixture.reference("RefAsset", "missing-target-42")));
                for (var writer : List.of(ORIGINAL, REPLACEMENT)) {
                    creator = writer;
                    db = new TestDatabase(work, postgres, "life" + version + writer);
                    lifecycle(fixture, version, writer.equals(ORIGINAL) ? REPLACEMENT : ORIGINAL);
                }
            }
            VolumeJob.generate(work);
            for (var writer : List.of(ORIGINAL, REPLACEMENT)) {
                creator = writer;
                db = new TestDatabase(work, postgres, "bulk" + writer);
                run("bulk", writer, 0, "--import", "--doSchemaImport", "bulk.xtf");
                long[] keys = VolumeJob.verifyStorage(db);
                for (var reader : List.of(ORIGINAL, REPLACEMENT)) {
                    Files.deleteIfExists(work.resolve("out.xtf"));
                    run("bulk", reader, 0, "--export", "--models", "Ledger", "out.xtf");
                    VolumeJob.verifyExport(work.resolve("out.xtf"), keys);
                }
            }
        }
        assertEquals(1 + 4 * 10 + 2 * 3, report.size());
        var directory = Path.of(System.getenv("ILI2DB_JOB_REPORT"));
        Files.write(directory.resolve(tool + "-" + profile + ".csv"), report, StandardOpenOption.CREATE_NEW);
    }

    private void lifecycle(ProfileFixtures fixture, int version, String peer) throws Exception {
        String job = "life" + version;
        run(job, creator, 0, "--import", "--doSchemaImport", "--createBasketCol", "--createTidCol",
                "--createImportTabs", "--dataset", "main", "--importTid", "--importBid", "live.xtf");
        var ids = stored("linked", 1);
        var schema = catalog();
        export(job, peer, fixture, version, "linked");
        for (int i = 2; i <= 3; i++) {
            update(job, peer, 0, "update.xtf");
            assertEquals(ids, stored("updated", i));
        }
        run(job, peer, 0, "--validate", "--dataset", "main");
        schema.assertSameAs(catalog());
        var before = snapshot();
        update(job, peer, 1, "bad.xtf");
        assertEquals(before, snapshot());
        assertEquals(ids, stored("updated", 3));
        export(job, creator, fixture, version, "updated");
        update(job, creator, 0, "retry.xtf");
        assertEquals(ids, stored("retried", 4));
        run(job, creator, 0, "--validate", "--dataset", "main");
        export(job, peer, fixture, version, "retried");
        schema.assertSameAs(catalog());
    }

    private DbSchemaCatalog catalog() throws Exception {
        try (var sql = db.connect()) {
            return DbSchemaCatalog.physical(sql, db.postgis, db.schema);
        }
    }

    private Map<String, List<List<String>>> snapshot() throws Exception {
        var data = new LinkedHashMap<String, List<List<String>>>();
        try (var sql = db.connect()) {
            for (var table : List.of("asset", "target", "note", "t_ili2db_dataset", "t_ili2db_basket",
                    "t_ili2db_import", "t_ili2db_import_basket")) {
                data.put(table, DbSchemaCatalog.orderedRows(sql, "SELECT * FROM " + db.table(table) + " ORDER BY t_id"));
            }
        }
        return data;
    }

    private void update(String job, String tool, int status, String source) throws Exception {
        run(job, tool, status, "--update", "--dataset", "main", "--importTid", "--importBid", source);
    }

    private String stored(String label, int imports) throws Exception {
        try (var sql = db.connect()) {
            for (var table : List.of("asset", "target", "note", "t_ili2db_basket", "t_ili2db_dataset")) {
                assertEquals("1", scalar(sql, "SELECT count(*) FROM " + db.table(table)), table);
            }
            for (var table : List.of("t_ili2db_import", "t_ili2db_import_basket")) {
                assertEquals("" + imports, scalar(sql, "SELECT count(*) FROM " + db.table(table)), table);
            }
            var identity = scalar(sql, "SELECT b.dataset || ':' || b.t_id || ':' || a.t_id || ':' || t.t_id FROM "
                    + db.table("asset") + " a JOIN " + db.table("target") + " t ON a.refasset=t.t_id AND t.t_basket=a.t_basket JOIN "
                    + db.table("note") + " n ON n.asset_notes=a.t_id AND n.t_basket=a.t_basket JOIN "
                    + db.table("t_ili2db_basket") + " b ON b.t_id=a.t_basket JOIN " + db.table("t_ili2db_dataset")
                    + " d ON d.t_id=b.dataset WHERE d.datasetname='main' AND b.t_ili_tid='live-basket'"
                    + " AND a.t_ili_tid='live-asset' AND t.t_ili_tid='live-target' AND t.label='target'"
                    + " AND n.message='present' AND a.label='" + label + "'");
            assertNotNull(identity, label);
            return identity;
        }
    }

    private void export(String job, String tool, ProfileFixtures fixture, int version, String label) throws Exception {
        var path = work.resolve("out.xtf");
        Files.deleteIfExists(path);
        run(job, tool, 0, "--export", "--dataset", "main", "--exportTid", "out.xtf");
        var objects = fixture.rows(path, "live", 2);
        fixture.assertLink(objects.getFirst(), "live");
        assertEquals(label, text(objects.getFirst(), "Label"));
        assertEquals("live-target", id(objects.getLast(), version, "tid"));
        assertEquals("target", text(objects.getLast(), "Label"));
    }

    private void run(String job, String tool, int expected, String... args) throws Exception {
        boolean bulk = job.equals("bulk");
        var command = new ArrayList<String>();
        if (bulk) command.addAll(VolumeJob.timer());
        command.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
        command.addAll(List.of("-Xmx1g", "-Duser.home=" + work, "-jar", "installed/" + launcher + ".jar"));
        command.addAll(db.referenceOptions());
        int firstOption = command.size();
        boolean create = args[0].equals("--import");
        command.addAll(List.of("--modeldir", create ? "." : "%ILI_FROM_DB"));
        if (create) command.addAll(mapping);
        command.addAll(List.of(args));
        var out = work.resolve("stdout");
        var err = work.resolve("stderr");
        var builder = InstalledTool.process(tool.equals(ORIGINAL), command, work).directory(work.toFile()).redirectOutput(out.toFile()).redirectError(err.toFile());
        builder.environment().put("LC_ALL", "C");
        var installed = Files.move(work.resolve(tool), work.resolve("installed"));
        try {
            long start = System.nanoTime();
            var process = builder.start();
            try {
                assertTrue(process.waitFor(bulk ? 900 : 90, TimeUnit.SECONDS), job + " " + args[0]);
            } finally {
                if (process.isAlive()) {
                    process.descendants().forEach(ProcessHandle::destroyForcibly);
                    process.destroyForcibly().waitFor();
                }
            }
            long elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
            String log = logText(err, db.password);
            assertEquals(expected, process.exitValue(), () -> job + " " + tool + " " + args[0] + " " + log);
            assertEquals(0, Files.size(out));
            String action = args[0].substring(2);
            assertTrue(log.contains("..." + action + (expected == 0 ? " done" : " failed")), log);
            assertEquals(expected != 0, log.contains("Error:"), log);
            if (expected != 0) assertTrue(log.contains("missing-target-42"), log);
            String file = action.equals("validate") ? "" : args[args.length - 1];
            var options = command.subList(firstOption, command.size());
            if (tool.equals(REPLACEMENT)) options = FixtureArguments.product(db.postgis ? "postgis" : "gpkg", options).args();
            report.add(String.join(",", job, creator, tool, action, file, Integer.toString(process.exitValue()),
                    Long.toString(elapsed), bulk ? Long.toString(VolumeJob.rss(log)) : "",
                    System.getProperty(tool.equals(ORIGINAL) ? "ili2db.reference.version" : "interlis.db.version"),
                    String.join(" ", options)));
        } finally {
            Files.move(installed, work.resolve(tool));
        }
    }
}
