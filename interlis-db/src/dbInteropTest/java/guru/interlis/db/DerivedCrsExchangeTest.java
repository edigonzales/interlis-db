package guru.interlis.db;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

final class DerivedCrsExchangeTest extends DistributionJob {
    private static final PostgisTestServer SERVER = new PostgisTestServer();
    @AfterAll static void close() { SERVER.close(); }
    DerivedCrsExchangeTest() { super(SERVER); }

    @Test void geoPackage23() throws Exception { exchange(false, true); }
    @Test void postgis23() throws Exception { exchange(true, true); }
    @Test void geoPackage24() throws Exception { exchange(false, false); }
    @Test void postgis24() throws Exception { exchange(true, false); }

    private void exchange(boolean pg, boolean pair) throws Exception {
        String base = pair ? "DerivedCrs23" : "DerivedCrs24";
        String selected = pair ? base + "_LV95" : base;
        setup(pg, pair ? "crspair" : "crsdomains", base + ".ili", base + ".xtf");
        for (boolean creator : List.of(true, false)) {
            db = db.peer("job" + sequence);
            var schema = new ArrayList<>(List.of("--schemaimport", "--models", selected, "--multiSrs",
                    "--defaultSrsCode", "2056", "--noSmartMapping", "--sqlEnableNull", "--createTidCol", "--createBasketCol"));
            if (pair) schema.addAll(List.of("--altSrsModel", selected + "=" + base + "_LV03"));
            if (!pg) schema.add("--gpkgMultiGeomPerTable");
            schema.add(base + ".ili");
            run(creator, 0, schema.toArray(String[]::new));
            run(!creator, 0, "--import", "--importTid", "--importBid", base + ".xtf");
            for (boolean reader : List.of(true, false)) {
                for (String code : List.of("LV03", "LV95")) {
                    boolean east = code.equals("LV95");
                    String dest = "out" + sequence + ".xtf";
                    run(reader, 0, "--export", "--exportTid", "--models", pair ? selected + ";" + base + "_LV03" : base,
                            "--baskets", pair ? base + "_" + code + ".TestA" : "b" + code,
                            pair ? "--exportCrsModels" : "--domains", pair ? base + "_" + code : base + ".Coord=" + base + ".Coord_" + code,
                            dest);
                    String xml = Files.readString(work.resolve(dest));
                    assertTrue(xml.contains("Child") && xml.contains(east ? ">2460001." : ">460002."), xml);
                    assertFalse(xml.contains(east ? ">460002." : ">2460001."), xml);
                    if (pair) assertTrue(xml.contains(">child<"), xml);
                    else {
                        assertTrue(xml.contains("DerivedCrs24.Coord=DerivedCrs24.Coord_" + code), xml);
                        int first = xml.indexOf(east ? ">2460002.125" : ">460003.125");
                        assertTrue(first >= 0 && first < xml.indexOf(east ? ">2460003.125" : ">460004.125"), xml);
                    }
                }
            }
        }
    }
}
