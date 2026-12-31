package guru.interlis.db;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

import static guru.interlis.db.DbTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;

/** Assoc1 after AE, including the controls that isolate the mandatory/discriminator interaction. */
final class DiscriminatorExchangeTest extends DistributionJob {
    private static final PostgisTestServer SERVER = new PostgisTestServer();
    DiscriminatorExchangeTest() { super(SERVER); }
    @AfterAll static void close() { SERVER.close(); }

    @Test void geoPackage() throws Exception { exercise(false); }
    @Test void postgis() throws Exception { exercise(true); }

    private void exercise(boolean pg) throws Exception {
        setup(pg, "discr", "Assoc1.ili", "Assoc1a.xtf", "Assoc1b.xtf");
        Files.writeString(work.resolve("broken.xtf"), Files.readString(work.resolve("Assoc1a.xtf"))
                .replace("refa2 REF=\"a2\"", "refa2 REF=\"missing\""));
        for (int id : List.of(20, 10, 22, 24, 15, 16, 17, 18, 19, 21, 23)) {
            var options = new ArrayList<>(List.of("--schemaimport", "--models", "Assoc1", "--createTidCol",
                    "--createBasketCol", id == 22 ? "--smart1Inheritance" : "--smart2Inheritance"));
            if (List.of(10, 16, 18, 22).contains(id)) options.add("--createFk");
            if (List.of(10, 16, 22).contains(id)) options.add("--createFkIdx");
            boolean mandatory = !List.of(15, 16, 19, 23).contains(id);
            boolean discriminator = List.of(10, 19, 20, 22, 23, 24).contains(id);
            if (mandatory) options.add("--createMandatoryChecks");
            if (discriminator) options.add("--createTypeDiscriminator");
            if (List.of(10, 21, 22, 23, 24).contains(id)) options.add("--createTypeConstraint");
            options.add("Assoc1.ili");
            for (boolean original : List.of(true, false)) {
                db = db.peer("m" + id + (original ? "a" : "b"));
                run(original, 0, options.toArray(String[]::new));
                run(!original, 0, "--import", "--dataset", "main", "--importTid", "--importBid", "Assoc1b.xtf");
                for (boolean reader : List.of(true, false)) verify(reader);
                if (!mandatory || !discriminator) continue;
                String before = target();
                try (var sql = db.connect()) {
                    assertEquals("2", scalar(sql, "SELECT count(*) FROM " + db.table("t_ili2db_attrname")
                            + " WHERE iliname='Assoc1.Test.StructA2.refa2'"));
                    assertThrows(SQLException.class, () -> execute(sql, "UPDATE " + db.table("structa2") + " SET t_type=NULL"));
                    if (pg) {
                        assertEquals("1", scalar(sql, "SELECT count(*) FROM pg_constraint WHERE conname='ili_refa21'"
                                + " AND connamespace='" + db.schema() + "'::regnamespace AND pg_get_constraintdef(oid) LIKE '%t_type%refa2%'"));
                        assertThrows(SQLException.class, () -> execute(sql, "UPDATE " + db.table("structa2") + " SET refa2=NULL"));
                    } else {
                        sql.setAutoCommit(false);
                        execute(sql, "UPDATE " + db.table("structa2") + " SET refa2=NULL");
                        sql.rollback();
                    }
                }
                run(false, 0, "--update", "--dataset", "main", "--importTid", "--importBid", "Assoc1a.xtf");
                assertEquals(before, target());
                var metadata = metadata();
                run(false, 1, "--update", "--dataset", "main", "--importTid", "--importBid", "broken.xtf");
                assertEquals(before, target());
                assertEquals(metadata, metadata());
                verify(true);
                if (original && id == 20) {
                    try (var sql = db.connect()) {
                        execute(sql, "ALTER TABLE " + db.table("structa2") + " ADD COLUMN refa21 INTEGER");
                    }
                    String error = run(false, 1, "--export", "--models", "Assoc1", "ambiguous.xtf");
                    assertTrue(error.contains("Unexpected physical column structa2.refa21"), error);
                }
            }
        }
    }

    private List<List<List<String>>> metadata() throws Exception {
        try (var sql = db.connect()) {
            return List.of(DbSchemaCatalog.orderedRows(sql, "SELECT * FROM " + db.table("t_ili2db_basket") + " ORDER BY t_id"),
                    DbSchemaCatalog.orderedRows(sql, "SELECT * FROM " + db.table("t_ili2db_attrname") + " ORDER BY iliname,sqlname,colowner"));
        }
    }

    private String target() throws Exception {
        try (var sql = db.connect()) {
            return scalar(sql, "SELECT a.t_id FROM " + db.table("classa2") + " a JOIN "
                    + db.table("structa2") + " s ON s.refa2=a.t_id JOIN " + db.table("classb2")
                    + " b ON b.t_id=s.classb2_stra2 AND b.a2=a.t_id WHERE a.t_ili_tid='a2' AND s.t_type='structa2'");
        }
    }

    private void verify(boolean reader) throws Exception {
        String output = sequence + ".xtf";
        run(reader, 0, "--export", "--models", "Assoc1", "--exportTid", output);
        DistributionInteropTest.assertAssoc1Output(work.resolve(output), true);
    }
}
