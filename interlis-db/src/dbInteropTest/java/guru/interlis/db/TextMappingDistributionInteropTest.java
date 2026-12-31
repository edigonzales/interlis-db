package guru.interlis.db;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

import static guru.interlis.db.DbTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;

/** Smart defaults and enumeration metadata must not change the actual SQL text code. */
final class TextMappingDistributionInteropTest extends DistributionJob {
    private static final PostgisTestServer SERVER = new PostgisTestServer();
    TextMappingDistributionInteropTest() { super(SERVER); }
    @AfterAll static void close() { SERVER.close(); }

    @Test void geoPackage() throws Exception { exchange(false); }
    @Test void postgis() throws Exception { exchange(true); }

    private void exchange(boolean pg) throws Exception {
        setup(pg, "text", "Simple23.ili", "Simple23a.xtf", "Enum23b.ili", "Enum23b.xtf",
                "ExpandStruct24.ili", "ExpandStruct24a.xtf");
        Files.writeString(work.resolve("late.xtf"), Files.readString(work.resolve("Enum23b.xtf"))
                .replace("</DATASECTION>", "<broken></DATASECTION>"));
        for (boolean smart : List.of(true, false)) {
            for (String flag : List.of("", "--createEnumTabsWithId", "--createEnumTabs",
                    "--createSingleEnumTab", "--createEnumColAsItfCode", "--createEnumTxtCol")) {
                boolean simple = flag.isEmpty();
                String model = simple ? "Simple23" : "Enum23b";
                String source = simple ? "Simple23a.xtf" : "Enum23b.xtf";
                var args = new ArrayList<>(List.of("--schemaimport", "--createTidCol", "--createBasketCol"));
                if (!smart) args.add("--noSmartMapping");
                args.add("--sqlColsAsText");
                if (!simple) args.add(flag);
                args.add(model + ".ili");
                for (boolean original : List.of(true, false)) {
                    db = db.peer("text" + sequence);
                    run(original, 0, args.toArray(String[]::new));
                    if (original && flag.equals("--createEnumTabsWithId")) {
                        run(false, 1, "--import", "--importTid", "--importBid", "late.xtf");
                        try (var sql = db.connect()) {
                            for (var table : List.of("classa1", "t_ili2db_basket", "t_ili2db_dataset")) {
                                assertEquals("0", scalar(sql, "SELECT count(*) FROM " + db.table(table)));
                            }
                        }
                    }
                    boolean brokenWriter = pg && !original && flag.equals("--createEnumTxtCol");
                    String log = run(!original, brokenWriter ? 1 : 0, "--import", "--importTid", "--importBid", source);
                    if (brokenWriter) {
                        assertTrue(log.contains("No value specified for parameter"), log);
                        run(false, 0, "--import", "--importTid", "--importBid", source);
                    }
                    String code = simple ? "gugus" : "Test2.Test2a";
                    // ili2gpkg 5.5.2 shifts values into label columns and loses attr1b.
                    boolean lost = !pg && !original && flag.equals("--createEnumTxtCol");
                    String field = simple ? "attr1" : "attr1a";
                    String tid = simple ? "o1" : "2";
                    try (var sql = db.connect()) {
                        assertEquals(code, scalar(sql, "SELECT " + field + " FROM " + db.table("classa1")
                                + " WHERE t_ili_tid='" + tid + "'"));
                        if (!simple) {
                            assertEquals(lost ? null : code, scalar(sql, "SELECT attr1b FROM " + db.table("classa1")
                                    + " WHERE t_ili_tid='2'"), args.toString());
                        }
                        String lookup = switch (flag) {
                            case "--createEnumTabsWithId" -> "enum1";
                            case "--createEnumTabs" -> "enum1b";
                            case "--createSingleEnumTab" -> "t_ili2db_enum";
                            default -> null;
                        };
                        if (lookup != null) assertEquals(code, scalar(sql, "SELECT DISTINCT ilicode FROM "
                                + db.table(lookup) + " WHERE ilicode='" + code + "'"));
                    }
                    for (boolean reader : List.of(true, false)) {
                        String out = "out" + sequence + ".xtf";
                        run(reader, 0, "--export", "--models", model, "--exportTid", out);
                        var basket = children(readDataSection(work.resolve(out), 23)).getFirst();
                        var obj = children(basket).stream().filter(e -> tid.equals(e.getAttribute("TID"))).findFirst().orElseThrow();
                        assertEquals(code, text(obj, field));
                        if (lost) assertTrue(children(obj).stream().noneMatch(e -> e.getLocalName().equals("attr1b")));
                        else if (!simple) assertEquals(code, text(obj, "attr1b"));
                    }
                }
            }
        }

        db = db.peer("expand");
        assertTrue(run(false, 1, "--schemaimport", "--expandStruct", "--sqlColsAsText", "ExpandStruct24.ili")
                .contains("expanded structures at ExpandStruct24"));
        run(true, 0, "--schemaimport", "--expandStruct", "--sqlColsAsText", "ExpandStruct24.ili");
        assertTrue(run(true, 1, "--import", "ExpandStruct24a.xtf").contains("getDomainResolvingAll"));
        Files.writeString(work.resolve("keep.xtf"), "keep");
        assertTrue(run(false, 1, "--export", "--models", "ExpandStruct24", "keep.xtf").contains("expanded structures"));
        assertEquals("keep", Files.readString(work.resolve("keep.xtf")));
    }
}
