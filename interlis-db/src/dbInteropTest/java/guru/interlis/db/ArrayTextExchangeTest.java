package guru.interlis.db;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.util.List;

import static guru.interlis.db.DbTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;

final class ArrayTextExchangeTest extends DistributionJob {
    private static final PostgisTestServer SERVER = new PostgisTestServer();
    ArrayTextExchangeTest() { super(SERVER); }
    @AfterAll static void close() { SERVER.close(); }

    @Test void geoPackage() throws Exception { exercise(false); }
    @Test void postgis() throws Exception { exercise(true); }

    private void exercise(boolean pg) throws Exception {
        setup(pg, "arraytext", "Array24.ili", "Array24a.xtf");
        String single = Files.readString(work.resolve("Array24a.xtf")).replace("<Farben>Blau</Farben>", "");
        Files.writeString(work.resolve("single.xtf"), single);
        Files.writeString(work.resolve("empty.xtf"), single.replace("<Farben>Rot</Farben>", "")
                .replaceAll("(?s)<aUuid>.*?</numericDec>", ""));
        String withoutColor = single.replace("<Farben>Rot</Farben>", "");
        Files.writeString(work.resolve("uuids.xtf"), withoutColor.replace("</aUuid>",
                "</aUuid><aUuid>fda86037-86c8-45c4-b8d9-7342ab99800e</aUuid>"));
        Files.writeString(work.resolve("booleans.xtf"), withoutColor.replaceAll("<aUuid>.*?</aUuid>", "")
                .replace("</aBoolean>", "</aBoolean><aBoolean>false</aBoolean>"));
        for (boolean original : List.of(true, false)) {
            schema(original, "--createEnumTabsWithId");
            write(!original, 0, "--import", "Array24a.xtf");
            checkExport(original, true, true);

            schema(original, "--sqlColsAsText");
            for (String operation : List.of("--import", "--update", "--replace")) {
                String error = write(false, 1, operation, "Array24a.xtf");
                assertTrue(error.contains("Array24.TestA.Auto.Farben") && error.toLowerCase(java.util.Locale.ROOT).contains("scalar text"), error);
                if (operation.equals("--import")) {
                    try (var sql = db.connect()) {
                        for (var table : List.of("auto", "t_ili2db_basket", "t_ili2db_dataset")) {
                            assertEquals("0", scalar(sql, "SELECT count(*) FROM " + db.table(table)));
                        }
                    }
                    if (pg) assertTrue(write(false, 1, "--import", "single.xtf").contains("Array24.TestA.Auto.Farben"));
                    write(false, 0, "--import", pg ? "empty.xtf" : "single.xtf");
                }
                checkRows(pg);
            }
            assertTrue(write(false, 1, "--replace", "uuids.xtf").contains("Array24.TestA.Datatypes.aUuid"));
            assertTrue(write(false, 1, "--replace", "booleans.xtf").contains("Array24.TestA.Datatypes.aBoolean"));
            checkRows(pg);
            for (boolean reader : List.of(true, false)) checkExport(reader, !pg, false);
            if (!pg) {
                try (var sql = db.connect()) {
                    execute(sql, "UPDATE " + db.table("auto") + " SET farben='[\"Rot\",\"Blau\"]' WHERE t_ili_tid='13'");
                }
                var file = work.resolve("keep.xtf");
                Files.writeString(file, "previous");
                String error = run(false, 1, "--export", "--models", "Array24", "--exportTid", "keep.xtf");
                assertTrue(error.contains("Array24.TestA.Auto.Farben"), error);
                assertEquals("previous", Files.readString(file));
            }
        }
        if (!pg) {
            for (boolean original : List.of(true, false)) {
                db = db.peer("both" + sequence);
                run(original, 0, "--schemaimport", "--createTidCol", "--createBasketCol", "--sqlColsAsText",
                        "--createEnumTabsWithId", "Array24.ili");
                write(!original, 0, "--import", "single.xtf");
                checkRows(false);
                checkExport(original, true, false);
            }
        }
        schema(true, "--sqlColsAsText");
        write(true, pg ? 1 : 0, "--import", "Array24a.xtf");
        if (!pg) {
            checkRows(false);
            checkExport(false, true, false);
            write(true, 0, "--replace", "uuids.xtf");
            try (var sql = db.connect()) {
                assertEquals("15b6bcce-8772-4595-bf82-f727a665fbf3", scalar(sql,
                        "SELECT auuid FROM " + db.table("datatypes") + " WHERE t_ili_tid='101'"));
            }
            write(true, 0, "--replace", "booleans.xtf");
            try (var sql = db.connect()) {
                assertEquals("true", scalar(sql, "SELECT aboolean FROM " + db.table("datatypes") + " WHERE t_ili_tid='101'"));
            }
            String model = Files.readString(work.resolve("Array24.ili")).replace("OF RGB;", "OF TEXT*60;");
            Files.writeString(work.resolve("Array24.ili"), model);
            schema(true, "--sqlColsAsText");
            write(false, 0, "--import", "single.xtf");
            checkExport(true, true, false);
            Files.writeString(work.resolve("ambiguous.xtf"), single.replace(">Rot<", ">[1,2]<"));
            assertTrue(write(false, 1, "--replace", "ambiguous.xtf").contains("Array24.TestA.Auto.Farben"));
            checkRows(false);
        }
    }

    private void schema(boolean original, String option) throws Exception {
        db = db.peer("array" + sequence);
        run(original, 0, "--schemaimport", "--createTidCol", "--createBasketCol", option, "Array24.ili");
    }

    private String write(boolean original, int expected, String operation, String file) throws Exception {
        return run(original, expected, operation, "--dataset", "main", "--importTid", "--importBid", file);
    }

    private void checkRows(boolean empty) throws Exception {
        try (var sql = db.connect()) {
            assertEquals("2", scalar(sql, "SELECT count(*) FROM " + db.table("auto")));
            assertEquals(empty ? "2" : "1", scalar(sql, "SELECT count(*) FROM " + db.table("auto") + " WHERE farben IS NULL"));
            assertEquals(empty ? "2" : "1", scalar(sql, "SELECT count(*) FROM " + db.table("datatypes")
                    + " WHERE auuid IS NULL AND aboolean IS NULL"));
            if (!empty) {
                assertEquals("Rot", scalar(sql, "SELECT farben FROM " + db.table("auto") + " WHERE t_ili_tid='13'"));
                assertEquals("15b6bcce-8772-4595-bf82-f727a665fbf3:true", scalar(sql, "SELECT auuid||':'||aboolean FROM "
                        + db.table("datatypes") + " WHERE t_ili_tid='101'"));
            }
        }
    }

    private void checkExport(boolean original, boolean values, boolean multi) throws Exception {
        String file = sequence + ".xtf";
        run(original, 0, "--export", "--models", "Array24", "--exportTid", file);
        String xml = Files.readString(work.resolve(file));
        assertEquals(values, xml.contains(">Rot<"), xml);
        assertEquals(multi, xml.contains(">Blau<"), xml);
        assertEquals(values, xml.contains(">true<"), xml);
        assertEquals(values, xml.contains(">15b6bcce-8772-4595-bf82-f727a665fbf3<"), xml);
        assertTrue(xml.contains("ref=\"200\"") && xml.indexOf("ref=\"202\"") > xml.indexOf("ref=\"200\""), xml);
    }
}
