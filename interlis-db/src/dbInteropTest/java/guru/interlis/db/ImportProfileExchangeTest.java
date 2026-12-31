package guru.interlis.db;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static guru.interlis.db.DbTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;

final class ImportProfileExchangeTest extends DistributionJob {
    private static final PostgisTestServer SERVER = new PostgisTestServer();
    ImportProfileExchangeTest() { super(SERVER); }
    @AfterAll static void close() { SERVER.close(); }

    @Test void geoPackage() throws Exception { exercise(false); }
    @Test void postgis() throws Exception { exercise(true); }

    private void exercise(boolean pg) throws Exception {
        setup(pg, "profile", "Simple23.ili", "Simple23a.xtf", "Enum23b.ili");
        Files.writeString(work.resolve("fail.sql"), "INSERT INTO missing_import_table VALUES (1);\n");
        for (boolean original : List.of(true, false)) {
            statistics(original, true);
            statistics(original, false);
            for (String name : List.of("objectid", "RowKey", "fid", "T_ID", "t_id")) {
                exchangeId(original, name, false);
            }
            exchangeId(original, "objectid", true);
        }
        var model = Files.readString(work.resolve("Simple23.ili"));
        db = db.peer("collisions");
        Files.writeString(work.resolve("Simple23.ili"), model.replace("attr1", "RowKey"));
        // A valid name colliding with a model attribute is a mapping rejection.
        assertTrue(run(false, 1, "--schemaimport", "--t_id_Name", "rowkey", "Simple23.ili").contains("rowkey"));
        for (String name : List.of("t_basket", "bad-name", "select")) {
            assertTrue(run(false, 2, "--schemaimport", "--t_id_Name", name, "Simple23.ili").contains(name));
        }
        Files.writeString(work.resolve("Simple23.ili"), model.replace("attr1", "ObjectId"));
        run(false, 0, "--schemaimport", "--t_id_Name", "objectid", "Simple23.ili");
        assertEquals(List.of("objectid", "aobjectid"), columns("classa1"));
    }

    private void statistics(boolean original, boolean tid) throws Exception {
        db = db.peer("stats" + sequence);
        var args = new ArrayList<>(List.of("--schemaimport", "--createImportTabs"));
        if (tid) args.add("--createTidCol");
        args.add("Simple23.ili");
        run(original, 0, args.toArray(String[]::new));
        assertEquals(tid ? List.of("t_id", "t_ili_tid", "attr1") : List.of("t_id", "attr1"), columns("classa1"));
        if (tid) run(!original, 0, "--import", "--importTid", "Simple23a.xtf");
        else run(!original, 0, "--import", "Simple23a.xtf");
        String id = checkStatistics(1);
        if (tid) {
            for (String operation : List.of("--import", "--replace")) {
                String error = run(false, 1, operation, "--dataset", "main", "--importTid", "Simple23a.xtf");
                assertTrue(error.contains("Dataset operations require"), error);
            }
            String reset = run(false, 3, "--import", "--deleteData", "--postScript", "fail.sql", "Simple23a.xtf");
            assertTrue(reset.contains("SQL code"), reset);
            assertEquals(id, checkStatistics(1));
        }
        run(!original, 0, "--schemaimport", "Enum23b.ili");
        assertEquals(id, checkStatistics(1));
        export(tid);
        var failure = run(false, 3, "--import", "--postScript", "fail.sql", "Simple23a.xtf");
        assertTrue(failure.contains("SQL code"), failure);
        assertEquals(id, checkStatistics(1));
        run(false, 0, "--import", "Simple23a.xtf");
        assertEquals(id, checkStatistics(2));
    }

    private String checkStatistics(int count) throws Exception {
        try (var sql = db.connect()) {
            for (var table : List.of("classa1", "t_ili2db_import", "t_ili2db_import_basket", "t_ili2db_basket", "t_ili2db_dataset")) {
                assertEquals("" + count, scalar(sql, "SELECT count(*) FROM " + db.table(table)), table);
            }
            assertEquals("" + count, scalar(sql, "SELECT count(*) FROM " + db.table("t_ili2db_import_basket")
                    + " s JOIN " + db.table("t_ili2db_import") + " i ON i.t_id=s.importrun JOIN "
                    + db.table("t_ili2db_basket") + " b ON b.t_id=s.basket JOIN " + db.table("t_ili2db_dataset")
                    + " d ON d.t_id=b.dataset AND d.t_id=i.dataset WHERE b.topic='Simple23.TestA' AND s.objectcount=1"));
            return scalar(sql, "SELECT min(t_id) FROM " + db.table("classa1"));
        }
    }

    private void exchangeId(boolean original, String name, boolean audit) throws Exception {
        db = db.peer("key" + sequence);
        var args = new ArrayList<>(List.of("--schemaimport", "--createTidCol", "--createBasketCol", "--t_id_Name", name));
        if (audit) args.addAll(List.of("--createStdCols", "--createDatasetCol", "--createImportTabs"));
        args.add("Simple23.ili");
        run(original, 0, args.toArray(String[]::new));
        run(!original, 0, "--import", "--importBid", "--importTid", "Simple23a.xtf");
        String query = "SELECT a." + name + " FROM " + db.table("classa1") + " a JOIN " + db.table("t_ili2db_basket")
                + " b ON b." + name + "=a.t_basket WHERE b.t_ili_tid='b1' AND a.t_ili_tid='o1'";
        String key;
        try (var sql = db.connect()) { key = scalar(sql, query); }
        run(!original, 0, "--schemaimport", "Enum23b.ili");
        try (var sql = db.connect()) { assertEquals(key, scalar(sql, query)); }
        for (String table : List.of("classa1", "enum23btesta_classa1")) {
            assertEquals(name.toLowerCase(Locale.ROOT), columns(table).getFirst());
        }
        export(true);
    }

    private List<String> columns(String table) throws Exception {
        try (var sql = db.connect(); var statement = sql.createStatement();
             var rows = statement.executeQuery("SELECT * FROM " + db.table(table) + " WHERE 1=0")) {
            var names = new ArrayList<String>();
            var meta = rows.getMetaData();
            for (int i = 1; i <= meta.getColumnCount(); i++) names.add(meta.getColumnName(i).toLowerCase(Locale.ROOT));
            return names;
        }
    }

    private void export(boolean tid) throws Exception {
        for (boolean reader : List.of(true, false)) {
            String file = sequence + ".xtf";
            if (tid) run(reader, 0, "--export", "--models", "Simple23", "--exportTid", file);
            else run(reader, 0, "--export", "--models", "Simple23", file);
            String xml = Files.readString(work.resolve(file));
            assertTrue(xml.contains(">gugus<") && (!tid || xml.contains("TID=\"o1\"")), xml);
        }
    }
}
