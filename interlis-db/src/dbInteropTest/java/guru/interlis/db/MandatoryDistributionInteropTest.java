package guru.interlis.db;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.util.List;

import static guru.interlis.db.DbTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;

final class MandatoryDistributionInteropTest extends DistributionJob {
    private static final PostgisTestServer SERVER = new PostgisTestServer();
    MandatoryDistributionInteropTest() { super(SERVER); }
    @AfterAll static void close() { SERVER.close(); }

    @Test void geoPackage() throws Exception { checks(false); }
    @Test void postgis() throws Exception { checks(true); }

    private void checks(boolean pg) throws Exception {
        setup(pg, "mandatory", "Assoc1.ili", "Assoc1b.xtf");
        Files.writeString(work.resolve("broken.xtf"), Files.readString(work.resolve("Assoc1b.xtf"))
                .replace("REF=\"a1b\"", "REF=\"missing\""));
        for (String profile : List.of("--smart2Inheritance", "--smart1Inheritance", "--noSmartMapping")) {
            boolean split = profile.equals("--smart2Inheritance");
            for (boolean original : List.of(true, false)) {
                db = db.peer("mandatory" + sequence);
                run(original, 0, "--schemaimport", profile, "--createMandatoryChecks", "--createTidCol",
                        "--createBasketCol", "Assoc1.ili");
                if (original) {
                    run(false, 1, "--import", "--importTid", "--importBid", "broken.xtf");
                    try (var sql = db.connect()) {
                        assertEquals("0", scalar(sql, "SELECT count(*) FROM " + db.table("t_ili2db_basket")));
                    }
                }
                run(!original, 0, "--import", "--importTid", "--importBid", "Assoc1b.xtf");
                try (var sql = db.connect()) {
                    assertEquals("2", scalar(sql, "SELECT count(*) FROM " + db.table("t_ili2db_attrname")
                            + " WHERE iliname='Assoc1.Test.StructA2.refa2'"));
                    assertEquals("a2", scalar(sql, "SELECT a.t_ili_tid FROM " + db.table("classa2") + " a JOIN "
                            + db.table("structa2") + " s ON s.refa2=a.t_id JOIN " + db.table("classb2")
                            + " b ON b.t_id=s.classb2_stra2 AND b.a2=a.t_id"));
                    if (split) {
                        assertEquals("1", scalar(sql, "SELECT count(*) FROM " + db.table("a2b1")
                                + " WHERE a1_classa1b IS NOT NULL AND a1_classa1 IS NULL"));
                        if (pg) assertThrows(java.sql.SQLException.class, () -> execute(sql,
                                "UPDATE " + db.table("a2b1") + " SET a1_classa1=NULL,a1_classa1b=NULL"));
                    }
                    if (pg) assertThrows(java.sql.SQLException.class, () -> execute(sql,
                            "UPDATE " + db.table("structa2") + " SET refa2=NULL"));
                }
                for (boolean reader : List.of(false, true)) {
                    String out = "roles" + sequence + ".xtf";
                    run(reader, 0, "--export", "--models", "Assoc1", "--exportTid", out);
                    var rows = children(children(readDataSection(work.resolve(out), 23)).getFirst());
                    assertEquals(List.of("a1", "a1b"), rows.stream().filter(e -> e.getLocalName().equals("Assoc1.Test.a2b1"))
                            .map(e -> child(e, "a1").getAttribute("REF")).sorted().toList());
                }
                if (split && !original) {
                    // The original SQL check permits two populated alternatives. Export must reject ambiguity.
                    try (var sql = db.connect()) {
                        execute(sql, "UPDATE " + db.table("a2b1") + " SET a1_classa1=(SELECT t_id FROM "
                                + db.table("classa1") + ") WHERE a1_classa1b IS NOT NULL");
                    }
                    assertTrue(run(false, 1, "--export", "--models", "Assoc1", "ambiguous.xtf").contains("Multiple stored values"));
                }
                if (original) {
                    try (var sql = db.connect()) {
                        execute(sql, "DELETE FROM " + db.table("t_ili2db_attrname")
                                + " WHERE iliname='Assoc1.Test.StructA2.refa2' AND target IS NULL");
                    }
                    assertTrue(run(false, 1, "--export", "--models", "Assoc1", "invalid.xtf").contains("ATTRNAME"));
                }
            }
        }
    }

    @Test void extendGeoPackage() throws Exception { extend(false); }
    @Test void extendPostgis() throws Exception { extend(true); }

    private void extend(boolean pg) throws Exception {
        setup(pg, "extend", "Simple23.ili", "Simple23a.xtf", "Enum23b.ili", "Enum23b.xtf");
        String xml = Files.readString(work.resolve("Enum23b.xtf")).replace("BID=\"b1\"", "BID=\"b2\"");
        Files.writeString(work.resolve("enum.xtf"), xml);
        Files.writeString(work.resolve("bad.xtf"), xml.replace("</DATASECTION>", "<bad></DATASECTION>"));
        for (String profile : List.of("RowKey", "--smart1Inheritance", "--smart2Inheritance", "--noSmartMapping")) {
            boolean custom = profile.equals("RowKey");
            String key = custom ? profile : "t_id";
            for (boolean combined : List.of(true, false)) {
                db = db.peer("extend" + sequence);
                run(combined, 0, "--schemaimport", "--createTidCol", "--createBasketCol",
                        custom ? "--t_id_Name" : "--createMandatoryChecks", profile, "Simple23.ili");
                run(!combined, 0, "--import", "--dataset", "first", "--importTid", "--importBid", "Simple23a.xtf");
                String old = "SELECT " + key + " FROM " + db.table("classa1") + " WHERE t_ili_tid='o1' AND attr1='gugus'";
                String id;
                try (var sql = db.connect()) { id = scalar(sql, old); }
                assertNotNull(id);
                var before = catalog();
                run(false, 1, "--schemaimport", "--t_id_Name", "OtherKey", "Enum23b.ili");
                run(false, 1, "--import", "--doSchemaImport", "--models", "Enum23b", "--dataset", "second", "--importTid", "--importBid", "bad.xtf");
                before.assertSameAs(catalog());
                try (var sql = db.connect()) {
                    assertEquals(id, scalar(sql, old));
                    assertEquals("1", scalar(sql, "SELECT count(*) FROM " + db.table("t_ili2db_basket")));
                }
                if (combined) {
                    run(false, 0, "--import", "--doSchemaImport", "--models", "Enum23b", "--dataset", "second", "--importTid", "--importBid", "enum.xtf");
                } else {
                    run(false, 0, "--schemaimport", "Enum23b.ili");
                    run(true, 0, "--import", "--dataset", "second", "--importTid", "--importBid", "enum.xtf");
                }
                var extended = catalog();
                run(false, 0, "--schemaimport", "Enum23b.ili");
                extended.assertSameAs(catalog());
                try (var sql = db.connect()) {
                    assertEquals(id, scalar(sql, old));
                    String table = db.table(profile.equals("--smart2Inheritance") ? "classa2" : "enum23btesta_classa1");
                    assertEquals("Test2.Test2a", scalar(sql, "SELECT attr1b FROM " + table
                            + " WHERE t_ili_tid='2' AND " + key + " IS NOT NULL"), profile + " combined=" + combined);
                }
                if (custom || profile.equals("--smart1Inheritance")) {
                    try (var sql = db.connect();
                         var keys = sql.getMetaData().getPrimaryKeys(null, pg ? db.schema() : null, "enum23btesta_classa1")) {
                        assertTrue(keys.next());
                        assertTrue(key.equalsIgnoreCase(keys.getString("COLUMN_NAME")));
                        assertFalse(keys.next());
                    }
                    run(combined, 0, "--update", "--dataset", "first", "--importTid", "--importBid", "Simple23a.xtf");
                    run(!combined, 0, "--update", "--dataset", "second", "--importTid", "--importBid", "enum.xtf");
                    try (var sql = db.connect()) { assertEquals(id, scalar(sql, old)); }
                }
                for (boolean reader : List.of(true, false)) {
                    String out = "extended" + sequence + ".xtf";
                    run(reader, 0, "--export", "--exportTid", "--models", "Simple23;Enum23b", out);
                    var content = Files.readString(work.resolve(out));
                    assertTrue(content.contains("gugus") && content.contains("Test2.Test2a"), content);
                }
            }
        }
    }
}
