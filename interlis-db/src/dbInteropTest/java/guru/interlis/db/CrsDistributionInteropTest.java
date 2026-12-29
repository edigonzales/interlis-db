package guru.interlis.db;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static guru.interlis.db.DbTestSupport.scalar;
import static org.junit.jupiter.api.Assertions.*;

final class CrsDistributionInteropTest extends DistributionJob {
    private static final PostgisTestServer SERVER = new PostgisTestServer();
    @AfterAll static void close() { SERVER.close(); }
    CrsDistributionInteropTest() { super(SERVER); }

    @Test void geoPackage() throws Exception { exchange(false); }
    @Test void postgis() throws Exception { exchange(true); }

    private void exchange(boolean pg) throws Exception {
        setup(pg, "crs", "CrsCoord23.ili", "CrsCoord23a.xtf", "MultiCrs23.ili", "MultiCrs23.xtf",
                "MultiCrs24.ili", "MultiCrs24.xtf", "GenericValueRanges24.ili", "GenericValueRanges24.xtf");
        for (String file : List.of("CrsCoord23", "MultiCrs23", "MultiCrs24", "GenericValueRanges24")) {
            boolean ranges = file.equals("GenericValueRanges24");
            boolean pair = file.equals("MultiCrs23");
            String model = ranges ? "ModelA" : pair ? "MultiCrs23_LV95" : file;
            Set<List<String>> geometry = null;
            for (boolean original : List.of(true, false)) {
                db = db.peer("case" + sequence);
                var flags = new ArrayList<>(List.of("--schemaimport", "--models", model, "--multiSrs", "--noSmartMapping",
                        "--defaultSrsCode", "2056", "--sqlEnableNull", "--createTidCol", "--createBasketCol"));
                if (!pg) flags.add("--gpkgMultiGeomPerTable");
                if (pair) flags.addAll(List.of("--altSrsModel", "MultiCrs23_LV95=MultiCrs23_LV03"));
                if (file.equals("CrsCoord23")) flags.addAll(List.of("--modelSrsCode", "CrsCoord23=4326"));
                flags.add(file + ".ili");
                run(original, 0, flags.toArray(String[]::new));
                var catalog = catalog().relations().get(pg ? "PostGIS geometry_columns" : "gpkg_geometry_columns");
                if (original) geometry = catalog;
                else assertEquals(geometry, catalog);
                var input = file.equals("CrsCoord23") ? "CrsCoord23a.xtf" : file + ".xtf";
                var args = new ArrayList<>(List.of("--import", "--importTid", "--importBid"));
                if (ranges) args.add("--disableValidation");
                args.add(input);
                run(!original, 0, args.toArray(String[]::new));
                for (boolean reader : List.of(true, false)) {
                    String destination = "result" + sequence + ".xtf";
                    var export = new ArrayList<>(List.of("--export", "--exportTid", "--models", pair ? "MultiCrs23_LV95;MultiCrs23_LV03" : model));
                    if (pair) export.addAll(List.of("--baskets", "MultiCrs23_LV03.TestA", "--exportCrsModels", "MultiCrs23_LV03"));
                    if (file.equals("MultiCrs24")) export.addAll(List.of("--baskets", "3", "--domains",
                            "MultiCrs24.Coord=MultiCrs24.Coord_LV95"));
                    if (ranges) export.addAll(List.of("--disableValidation", "--domains",
                            "Geometry_V2.Coord2=Geometry_V2.Coord2_LV95 Geometry_V2.MultiCoord2=Geometry_V2.MultiCoord2_LV95"));
                    export.add(destination);
                    run(reader, 0, export.toArray(String[]::new));
                    String xml = Files.readString(work.resolve(destination));
                    var markers = switch (file) {
                        case "MultiCrs23" -> List.of("NAME=\"MultiCrs23_LV95\"", "NAME=\"MultiCrs23_LV03\"",
                                "MultiCrs23_LV03.TestA", "460002", "45002");
                        case "MultiCrs24" -> List.of("MultiCrs24.Coord=MultiCrs24.Coord_LV95", "2460001", "1045001");
                        case "CrsCoord23" -> List.of("460001", "2460003", "attrWGS84");
                        default -> List.of("ModelA", "2530001", "1150002", "2740003");
                    };
                    for (String marker : markers) assertTrue(xml.contains(marker), xml);
                }
                try (var sql = db.connect()) {
                    if (pair) {
                        assertEquals("1", scalar(sql, "SELECT count(attr2_21781) FROM " + db.table("classa1")));
                        assertEquals("1", scalar(sql, "SELECT count(attr2_2056) FROM " + db.table("classa1")));
                        reject("--models", model, "--exportCrsModels", "MultiCrs23_LV03");
                    } else if (file.equals("MultiCrs24")) {
                        assertEquals("MultiCrs24.Coord=MultiCrs24.Coord_LV95", scalar(sql, "SELECT domains FROM "
                                + db.table("t_ili2db_basket") + " WHERE t_ili_tid='3'"));
                        reject("--models", model, "--baskets", "3", "--domains", "MultiCrs24.Coord=MultiCrs24.Coord_LV03");
                        reject("--models", model, "--domains", "Bad=Unknown");
                    } else if (ranges) {
                        assertTrue(scalar(sql, "SELECT content FROM " + db.table("t_ili2db_model")).contains("TYPE MODEL Geometry_V2"));
                    } else {
                        assertTrue(catalog.stream().anyMatch(row -> row.contains("attrwgs84_4326") && row.contains("4326")));
                        var before = catalog();
                        run(false, 1, "--schemaimport", "--modelSrsCode", "CrsCoord23=4326;CrsCoord23=2056", "CrsCoord23.ili");
                        assertEquals(before, catalog());
                    }
                }
            }
        }
    }

    private void reject(String... options) throws Exception {
        var dest = work.resolve("protected.xtf");
        Files.writeString(dest, "keep");
        var args = new ArrayList<>(List.of("--export"));
        args.addAll(List.of(options));
        args.add(dest.toString());
        run(false, 1, args.toArray(String[]::new));
        assertEquals("keep", Files.readString(dest));
    }
}
