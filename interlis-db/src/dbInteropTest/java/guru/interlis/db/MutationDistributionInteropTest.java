package guru.interlis.db;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static guru.interlis.db.DbTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;

/** Alternate the installed launchers after every write, including the first import and the next key allocation. */
final class MutationDistributionInteropTest {
    private static final PostgisTestServer POSTGIS = new PostgisTestServer();
    @AfterAll static void close() { POSTGIS.close(); }
    @TempDir Path work;
    private TestDatabase db;
    private String name;
    private int sequence;
    private int version;

    @Test void geoPackage23() throws Exception { exchange(false, 23); }
    @Test void postgis23() throws Exception { exchange(true, 23); }
    @Test void geoPackage24() throws Exception { exchange(false, 24); }
    @Test void postgis24() throws Exception { exchange(true, 24); }

    private void exchange(boolean pg, int version) throws Exception {
        this.version = version;
        name = (pg ? "ili2pg" : "ili2gpkg") + "-" + System.getProperty("ili2db.reference.version");
        for (var tool : List.of("reference", "replacement")) DistributionInteropTest.unpack(work, name, tool);
        var fixture = new ProfileFixtures(work, version);
        fixture.linkedModel("Lifecycle");
        var first = Files.readString(fixture.linkedData("Lifecycle", "live"));
        var keep = Files.readString(fixture.linkedData("Lifecycle", "keep"));
        var end = version == 23 ? "</DATASECTION>" : "</i:datasection>";
        var start = version == 23 ? "<DATASECTION>" : "<i:datasection>";
        var both = first.replace(end, keep.substring(keep.indexOf(start) + start.length(), keep.indexOf(end)) + end);
        Files.writeString(work.resolve("both.xtf"), both);
        Files.writeString(work.resolve("changed.xtf"), both.replace(">linked<", ">updated<"));
        fixture.linkedData("Lifecycle", "control");
        fixture.linkedData("Lifecycle", "next");
        for (var original : List.of(true, false)) {
            db = new TestDatabase(work, pg ? POSTGIS.container() : null, "life" + version + original);
            if (pg && version == 24) {
                try (var sql = db.connect()) { execute(sql, "CREATE SCHEMA " + db.schema); }
            }
            lifecycle(original);
            compareProtection(original);
        }
        stableIdentities(fixture);
        partialModelReset();
    }

    private void partialModelReset() throws Exception {
        var models = new MultiModelFixtures(work, version);
        for (boolean original : List.of(true, false)) {
            db = db.peer("partial" + version + original);
            run(!original, "--import", "--doSchemaImport", "--models", models.warehouse + ";" + models.workshop,
                    "--createBasketCol", "--createTidCol", "--dataset", "old", "--importTid", "--importBid",
                    models.mixed.getFileName().toString());
            var tables = models.tables(db);
            var before = models.storedIds(db, tables, "old", "mixed", "warehouse");
            invoke(original, original ? 0 : 1, "--import", "--deleteData", "--models", models.warehouse,
                    "--dataset", "next", "--importTid", "--importBid", models.singleWarehouse.getFileName().toString());
            if (!original) {
                assertEquals(before, models.storedIds(db, tables, "old", "mixed", "warehouse"));
            } else {
                // 5.5.2 clears the shared basket registry even for models whose rows survive.
                try (var sql = db.connect()) {
                    assertEquals("1", scalar(sql, "SELECT count(*) FROM " + db.table(tables.workshop())
                            + " e LEFT JOIN " + db.table("t_ili2db_basket") + " b ON b.t_id=e.t_basket WHERE b.t_id IS NULL"));
                }
            }
        }
    }

    private void stableIdentities(ProfileFixtures fixture) throws Exception {
        var model = "DbMutStable" + version;
        ModelFixtures.fixture(work, model + ".ili");
        String bid = "72098762-3694-4c89-a663-d0af6687720e";
        String tid = "65cc81e6-72a7-477b-a51f-792fc4f28a15";
        var data = referenceDatasetFixture(model, version, bid,
                fixture.object(model, "MutationItem", tid, "<Label>first</Label>"));
        Files.writeString(work.resolve("stable.xtf"), data);
        Files.writeString(work.resolve("second.xtf"), data.replace(">first<", ">second<"));
        for (boolean original : List.of(true, false)) {
            db = db.peer("stable" + version + original);
            run(original, "--import", "--doSchemaImport", "--createBasketCol", "--dataset", "stable", "stable.xtf");
            try (var sql = db.connect()) {
                String query = "SELECT t_id || ':' || t_basket FROM " + db.table("mutationitem");
                var before = scalar(sql, query);
                assertNotNull(before);
                run(!original, "--update", "--dataset", "stable", "second.xtf");
                assertEquals(before, scalar(sql, query + " WHERE label='second'"));
                Files.deleteIfExists(work.resolve("stable-out.xtf"));
                run(original, "--export", "--dataset", "stable", "stable-out.xtf");
                var rows = fixture.basketRows(work.resolve("stable-out.xtf"), bid, 1);
                assertEquals(tid, id(rows.getFirst(), version, "tid"));
                assertEquals("second", child(rows.getFirst(), "Label").getTextContent());
            }
        }
    }

    // Deliberately destructive reference controls. Each command operates on its own private fixture.
    private void compareProtection(boolean original) throws Exception {
        int status = original ? 0 : 1;
        for (String operation : List.of("delete", "replace", "import", "update")) {
            db = db.peer("guard_" + version + operation + original);
            run(!original, "--import", "--doSchemaImport", "--createBasketCol", "--createTidCol", "--dataset", "old",
                    "--importBid", "--importTid", "live.xtf");
            switch (operation) {
                case "delete" -> invoke(original, original ? 0 : 2, "--delete", "--dataset", "old", "--baskets", "missing");
                case "replace" -> invoke(original, status, "--replace", "--dataset", "old", "--topics", "Lifecycle.Missing", "next.xtf");
                case "import" -> invoke(original, status, "--import", "--deleteData", "--dataset", "new", "--baskets", "missing", "next.xtf");
                case "update" -> invoke(original, status, "--update", "--dataset", "old", "live.xtf");
            }
            try (var sql = db.connect()) {
                String baskets = db.table("t_ili2db_basket");
                boolean detached = original && operation.equals("update");
                assertEquals(detached ? "1" : "0", scalar(sql, "SELECT count(*) FROM " + baskets + " WHERE dataset IS NULL"));
                assertEquals(original && !detached ? "0" : "1",
                        scalar(sql, "SELECT count(*) FROM " + db.table("asset")));
                if (!original) link(sql, "live", "linked");
            }
        }
    }

    private void lifecycle(boolean original) throws Exception {
        run(original, "--import", "--doSchemaImport", "--noSmartMapping", "--sqlEnableNull",
                "--createBasketCol", "--createTidCol", "--createImportTabs", "--dataset", "main",
                "--importTid", "--importBid", "both.xtf");
        try (var sql = db.connect()) {
            var live = link(sql, "live", "linked");
            var keep = link(sql, "keep", "linked");
            var metadata = metadata(sql);
            stats(sql, 1, 2);
            export(!original, "main", "live", "keep");
            run(!original, "--import", "--doSchemaImport", "--deleteData=false", "--dataset", "control",
                    "--importTid", "--importBid", "control.xtf");
            var control = link(sql, "control", "linked");
            export(original, "control", "control");
            run(original, "--update", "--models", "Lifecycle", "--dataset", "main", "--topics", "Lifecycle.Data",
                    "--baskets", "live-basket", "--importTid", "--importBid", "changed.xtf");
            assertEquals(live, link(sql, "live", "updated"));
            assertEquals(keep, link(sql, "keep", "linked"));
            assertEquals(control, link(sql, "control", "linked"));
            stats(sql, 3, 4);
            export(!original, "main", "live", "keep");
            run(!original, "--update", "--dataset", "main", "--baskets", "missing", "--importTid", "--importBid", "both.xtf");
            assertEquals(live, link(sql, "live", "updated"));
            assertEquals(keep, link(sql, "keep", "linked"));
            stats(sql, 4, 4);
            export(original, "main", "live", "keep");
            run(original, "--replace", "--dataset", "main", "--baskets", "live-basket", "--topics", "Lifecycle.Data",
                    "--importTid", "--importBid", "both.xtf");
            var replaced = link(sql, "live", "linked");
            assertEquals(live.dataset(), replaced.dataset());
            assertNotEquals(live.basket(), replaced.basket());
            assertNotEquals(live.asset(), replaced.asset());
            assertEquals(control, link(sql, "control", "linked"));
            stats(sql, 5, 2);
            export(!original, "main", "live");
            run(!original, "--delete", "--dataset", "main");
            assertEquals(control, link(sql, "control", "linked"));
            stats(sql, 5, 1);
            assertEquals("control", scalar(sql, "SELECT datasetname FROM " + db.table("t_ili2db_dataset")));
            export(original, "control", "control");
            run(original, "--schemaimport", "--deleteData", "Lifecycle.ili");
            assertEquals(control, link(sql, "control", "linked"));
            stats(sql, 5, 1);
            export(!original, "control", "control");
            invoke(!original, 1, "--import", "--deleteData", "--dataset", "control", "next.xtf");
            assertEquals(control, link(sql, "control", "linked"));
            stats(sql, 5, 1);
            run(!original, "--import", "--deleteData", "--models", "Lifecycle", "--dataset", "next",
                    "--importTid", "--importBid", "next.xtf");
            assertTrue(link(sql, "next", "linked").asset() > replaced.asset());
            for (var table : List.of("asset", "note", "target", "t_ili2db_dataset", "t_ili2db_basket")) {
                assertEquals("1", scalar(sql, "SELECT count(*) FROM " + db.table(table)), table);
            }
            stats(sql, 6, 2);
            assertEquals(metadata, metadata(sql));
            export(original, "next", "next");
            run(original, "--import", "--dataset", "again", "--importTid", "--importBid", "control.xtf");
            assertTrue(link(sql, "control", "linked").asset() > link(sql, "next", "linked").asset());
            stats(sql, 7, 3);
            export(!original, "again", "control");
            var additional = new ProfileFixtures(work, version).object("Lifecycle", "Target", "extra", "<Label>extra</Label>");
            String end = version == 23 ? "</Lifecycle.Data>" : "</Data>";
            Files.writeString(work.resolve("extra.xtf"), Files.readString(work.resolve("control.xtf"))
                    .replace(end, additional + end));
            run(!original, "--update", "--dataset", "again", "--importBid", "extra.xtf");
            link(sql, "control", "linked");
            assertEquals("1", scalar(sql, "SELECT count(*) FROM " + db.table("target")
                    + " WHERE label='extra' AND t_ili_tid IS NULL"));
            run(original, "--export", "--dataset", "again", "last-" + original + ".xtf");
        }
    }

    private record Identity(long dataset, long basket, long asset, long target) { }

    private Identity link(Connection sql, String prefix, String label) throws Exception {
        String query = "SELECT b.dataset, b.t_id, a.t_id, t.t_id FROM " + db.table("asset") + " a JOIN "
                + db.table("target") + " t ON a.refasset=t.t_id AND t.t_basket=a.t_basket JOIN "
                + db.table("note") + " n ON n.asset_notes=a.t_id AND n.t_basket=a.t_basket JOIN "
                + db.table("t_ili2db_basket") + " b ON b.t_id=a.t_basket WHERE b.t_ili_tid=?"
                + " AND a.t_ili_tid=? AND t.t_ili_tid=? AND a.label=? AND n.message='present'";
        try (var stmt = sql.prepareStatement(query)) {
            stmt.setString(1, prefix + "-basket");
            stmt.setString(2, prefix + "-asset");
            stmt.setString(3, prefix + "-target");
            stmt.setString(4, label);
            try (var rows = stmt.executeQuery()) {
                assertTrue(rows.next(), prefix + " " + label);
                var ids = new Identity(rows.getLong(1), rows.getLong(2), rows.getLong(3), rows.getLong(4));
                assertFalse(rows.next());
                return ids;
            }
        }
    }

    private void stats(Connection sql, int runs, int baskets) throws Exception {
        assertEquals("" + runs, scalar(sql, "SELECT count(*) FROM " + db.table("t_ili2db_import")));
        assertEquals("" + baskets, scalar(sql, "SELECT count(*) FROM " + db.table("t_ili2db_import_basket")
                + " WHERE objectcount=2"));
    }

    private List<String> metadata(Connection sql) throws Exception {
        var result = new ArrayList<String>();
        for (var table : List.of("classname", "attrname", "settings", "model")) {
            try (var stmt = sql.createStatement();
                 var rows = stmt.executeQuery("SELECT * FROM " + db.table("t_ili2db_" + table) + " ORDER BY 1,2")) {
                while (rows.next()) {
                    for (int i = 1; i <= rows.getMetaData().getColumnCount(); i++) result.add(rows.getString(i));
                }
            }
        }
        return result;
    }

    private void export(boolean original, String dataset, String... prefixes) throws Exception {
        var out = work.resolve("out.xtf");
        Files.deleteIfExists(out);
        run(original, "--export", "--dataset", dataset, "--exportTid", "out.xtf");
        var baskets = children(readDataSection(out, version));
        assertEquals(prefixes.length, baskets.size());
        assertEquals(Set.of(prefixes), baskets.stream().map(b -> id(b, version, "bid").replace("-basket", ""))
                .collect(Collectors.toSet()));
        for (var basket : baskets) {
            var objects = children(basket);
            assertEquals(2, objects.size());
            var asset = objects.stream().filter(e -> e.getLocalName().endsWith("Asset")).findFirst().orElseThrow();
            var target = objects.stream().filter(e -> e.getLocalName().endsWith("Target")).findFirst().orElseThrow();
            assertEquals(id(target, version, "tid"), id(child(asset, "RefAsset"), version, "ref"));
        }
    }

    private void run(boolean original, String... args) throws Exception {
        invoke(original, 0, args);
    }

    private void invoke(boolean original, int expected, String... args) throws Exception {
        var tool = original ? "reference" : "replacement";
        var command = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-XX:TieredStopAtLevel=1", "--enable-native-access=ALL-UNNAMED", "-Duser.home=" + work,
                "-jar", tool + "/" + name + ".jar", "--modeldir", ".;%ILI_FROM_DB"));
        command.addAll(db.referenceOptions());
        command.addAll(List.of(args));
        var log = work.resolve(++sequence + ".log");
        int code = SchemaReplayTest.launch(work, log, command, original);
        assertEquals(expected, code, tool + " " + List.of(args) + " " + logText(log, db.password));
    }
}
