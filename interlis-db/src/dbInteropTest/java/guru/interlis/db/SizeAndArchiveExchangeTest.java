package guru.interlis.db;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static guru.interlis.db.DbTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;

final class SizeAndArchiveExchangeTest extends DistributionJob {
    private static final PostgisTestServer SERVER = new PostgisTestServer();
    SizeAndArchiveExchangeTest() { super(SERVER); }
    @AfterAll static void close() { SERVER.close(); }

    @Test void geoPackage() throws Exception { exercise(false); }
    @Test void postgis() throws Exception { exercise(true); }

    private void exercise(boolean pg) throws Exception {
        setup(pg, "size", "Simple23.ili", "Simple23a.xtf", "SimpleCoord23.ili", "SimpleCoord23a.xtf");
        zip("simple.zip", "Simple23a.xtf");
        zip("double.zip", "first.xtf", "second.xtf");
        zip("extra.zip", "Simple23a.xtf", "other.txt");
        zip("unsafe.zip", "../Simple23a.xtf");
        Files.writeString(work.resolve("fail.sql"), "UPDATE missing_table SET n=1;\n");
        for (boolean original : List.of(true, false)) {
            db = db.peer("size" + sequence);
            run(true, 0, "--schemaimport", "--createTidCol", "--createBasketCol", "--models", "Simple23", "Simple23.ili");
            for (String size : List.of("0", "1", "-1")) {
                int code = size.equals("-1") && !original ? 2 : 0;
                run(original, code, "--import", "--importTid", "--importBid", "--dataset", "main",
                        "--importBatchSize", size, "Simple23a.xtf");
                if (code == 0) {
                    verify();
                    run(original, 0, "--export", "--exportTid", "--models", "Simple23", "--exportFetchSize", size, "out.xtf");
                    checkFile();
                    run(!original, 0, "--delete", "--dataset", "main");
                } else {
                    run(false, 2, "--export", "--exportTid", "--models", "Simple23", "--exportFetchSize", size, "out.xtf");
                }
                empty();
            }
            if (!original) {
                for (String zip : List.of("double.zip", "extra.zip", "unsafe.zip")) {
                    run(false, zip.equals("extra.zip") ? 2 : 1, "--import", "--importTid", "--importBid", "--dataset", "main", zip);
                    empty();
                }
                assertTrue(run(false, 3, "--import", "--postScript", "fail.sql", "simple.zip").contains("SQL code"));
                empty();
            }
            run(original, 0, "--import", "--importTid", "--importBid", "--dataset", "main", "simple.zip");
            verify();
            try (var sql = db.connect()) {
                assertEquals("1", scalar(sql, "SELECT count(*) FROM " + db.table("t_ili2db_basket")
                        + " WHERE attachmentkey='Simple23a.xtf-'||t_id"));
            }
            run(!original, 0, "--export", "--exportTid", "--models", "Simple23", "out.xtf");
            checkFile();
            String denied = run(false, 1, "--export", "--exportTid", "--models", "Simple23",
                    "--dataset", "main", "--baskets", "absent", "out.xtf");
            assertTrue(denied.contains("widen"), denied);
            checkFile();
            run(original, 0, "--export", "--exportTid", "--models", "Simple23", "--dataset", "main",
                    "--topics", "Simple23.TestA", "out.xtf");
            checkFile();

            db = db.peer("auth" + sequence);
            run(original, 0, "--schemaimport", "--createTidCol", "--createBasketCol", "--models", "Simple23",
                    "--defaultSrsAuth", "epsg", "Simple23.ili");
            try (var sql = db.connect()) {
                assertEquals("epsg", scalar(sql, "SELECT setting FROM " + db.table("t_ili2db_settings")
                        + " WHERE tag='ch.ehi.ili2db.defaultSrsAuthority'"));
            }
            run(!original, 0, "--import", "--importTid", "--importBid", "--dataset", "main", "Simple23a.xtf");
            verify();
            run(original, 0, "--export", "--exportTid", "--models", "Simple23", "out.xtf");
            checkFile();
            assertTrue(run(false, 1, "--schemaimport", "--defaultSrsAuth", "EPSG", "Simple23.ili")
                    .contains("conflict with the existing ili2db SETTINGS (DEFAULT_SRS_AUTH)"));
            String config = "auth" + sequence + ".ini";
            run(false, 0, "--exportMetaConfig", "--models", "Simple23", "--metaConfig", config);
            assertTrue(Files.readString(work.resolve(config)).contains("defaultSrsAuth=epsg"));
            coordinate(pg, original);
        }
    }

    private void coordinate(boolean pg, boolean original) throws Exception {
        db = db.peer("lower" + sequence);
        run(original, 1, "--schemaimport", "--createTidCol", "--createBasketCol", "--models", "SimpleCoord23",
                "--defaultSrsAuth", "epsg", "--defaultSrsCode", "2056", "SimpleCoord23.ili");
        db = db.peer("upper" + sequence);
        run(original, 0, "--schemaimport", "--createTidCol", "--createBasketCol", "--models", "SimpleCoord23",
                "--defaultSrsAuth", "EPSG", "--defaultSrsCode", "2056", "SimpleCoord23.ili");
        run(!original, 0, "--import", "--importTid", "--importBid", "SimpleCoord23a.xtf");
        try (var sql = db.connect()) {
            assertEquals("2056", scalar(sql, pg ? "SELECT ST_SRID(attr2) FROM " + db.table("classa1") + " WHERE t_ili_tid='o1'"
                    : "SELECT srs_id FROM gpkg_geometry_columns WHERE lower(table_name)='classa1'"));
        }
        run(original, 0, "--export", "--exportTid", "--models", "SimpleCoord23", "coord.xtf");
        String xml = Files.readString(work.resolve("coord.xtf"));
        assertTrue(xml.contains("2460001") && xml.contains("1045002"), xml);
        try (var sql = db.connect()) {
            execute(sql, "UPDATE " + db.table("t_ili2db_settings")
                    + " SET setting='epsg' WHERE tag='ch.ehi.ili2db.defaultSrsAuthority'");
        }
        assertTrue(run(false, 1, "--exportMetaConfig", "--models", "SimpleCoord23", "--metaConfig", "bad.ini")
                .contains("Geometry columns require"));
    }

    private void zip(String file, String... entries) throws Exception {
        try (var zip = new ZipOutputStream(Files.newOutputStream(work.resolve(file)))) {
            for (String entry : entries) {
                zip.putNextEntry(new ZipEntry(entry));
                zip.write(Files.readAllBytes(work.resolve("Simple23a.xtf")));
                zip.closeEntry();
            }
        }
    }

    private void verify() throws Exception {
        try (var sql = db.connect()) {
            assertEquals("gugus", scalar(sql, "SELECT attr1 FROM " + db.table("classa1") + " WHERE t_ili_tid='o1'"));
        }
    }

    private void empty() throws Exception {
        try (var sql = db.connect()) {
            for (String table : List.of("classa1", "t_ili2db_dataset", "t_ili2db_basket")) {
                assertEquals("0", scalar(sql, "SELECT count(*) FROM " + db.table(table)), table);
            }
        }
    }

    private void checkFile() throws Exception {
        var basket = children(readDataSection(work.resolve("out.xtf"), 23)).getFirst();
        assertEquals("b1", id(basket, 23, "bid"));
        assertEquals("o1", id(children(basket).getFirst(), 23, "tid"));
        assertEquals("gugus", text(children(basket).getFirst(), "attr1"));
    }
}
