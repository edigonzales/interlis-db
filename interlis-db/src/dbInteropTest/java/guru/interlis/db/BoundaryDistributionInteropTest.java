package guru.interlis.db;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.util.List;
import java.math.BigDecimal;
import java.io.StringReader;
import java.util.ArrayList;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;

import static guru.interlis.db.DbTestSupport.scalar;
import static org.junit.jupiter.api.Assertions.*;

final class BoundaryDistributionInteropTest extends DistributionJob {
    private static final PostgisTestServer SERVER = new PostgisTestServer();
    @AfterAll static void close() { SERVER.close(); }
    BoundaryDistributionInteropTest() { super(SERVER); }

    @Test void geoPackage() throws Exception { exercise(false); }
    @Test void postgis() throws Exception { exercise(true); }

    private void exercise(boolean pg) throws Exception {
        setup(pg, "boundary", "MultiSurfaceArea24.ili", "MultiSurfaceArea24.xtf", "Update.ili", "UpdateWithRef.xtf");
        var original = Files.readString(work.resolve("MultiSurfaceArea24.xtf"));
        Files.writeString(work.resolve("cross.xtf"), original.replace("70000.666", "70000.777"));
        var links = Files.readString(work.resolve("UpdateWithRef.xtf"));
        Files.writeString(work.resolve("missing.xtf"), links.replace("REF=\"oid_A1_4\"", "REF=\"absent\""));
        Files.writeString(work.resolve("duplicate.xtf"), links.replace("oid_A1_1", "oid_A1_4"));
        for (boolean ref : List.of(true, false)) {
            db = db.peer("surface" + sequence);
            schema(ref);
            run(ref, 1, "--import", "--disableBoundaryRecoding", "cross.xtf");
            empty();
            run(ref, 1, "--import", "--skipGeometryErrors", "--forceTypeValidation", "cross.xtf");
            empty();
            run(ref, 0, "--import", "--disableBoundaryRecoding", "--importTid", "--importBid", "MultiSurfaceArea24.xtf");
            run(false, 0, "--validate", "--models", "MultiSurfaceArea24");
            for (boolean reader : List.of(true, false)) {
                var out = "out" + sequence + ".xtf";
                run(reader, 0, "--export", "--models", "MultiSurfaceArea24", "--exportTid", out);
                assertEquals(coordinates(original), coordinates(Files.readString(work.resolve(out))));
            }
            db = db.peer("skip" + sequence);
            schema(ref);
            run(ref, 0, "--import", "--skipGeometryErrors", "cross.xtf");
            run(false, 1, "--validate", "--models", "MultiSurfaceArea24");

            db = db.peer("roles" + sequence);
            run(ref, 0, "--schemaimport", "--models", "Update", "Update.ili");
            for (String file : List.of("missing.xtf", "duplicate.xtf")) {
                run(ref, 1, "--import", "--models", "Update", "--skipReferenceErrors", file);
                empty();
            }
            var log = run(ref, 0, "--import", "--models", "Update", "--skipReferenceErrors", "UpdateWithRef.xtf");
            if (!ref) assertTrue(log.contains("cannot waive"), log);
            try (var sql = db.connect()) {
                assertEquals("FIRAFORE", scalar(sql, "SELECT a.attra1 FROM " + db.table("classa2")
                        + " b JOIN " + db.table("classa1") + " a ON a.t_id=b.classa1 WHERE b.attra2='MENSIDAN'"));
            }
        }
    }

    private void schema(boolean ref) throws Exception {
        run(ref, 0, "--schemaimport", "--models", "MultiSurfaceArea24", "--sqlEnableNull",
                "--createTidCol", "--createBasketCol", "MultiSurfaceArea24.ili");
    }

    private void empty() throws Exception {
        try (var sql = db.connect()) {
            for (var name : List.of("classa1", "classa2")) {
                assertEquals("0", scalar(sql, "SELECT count(*) FROM " + db.table(name)));
            }
        }
    }

    private static List<BigDecimal> coordinates(String xml) throws Exception {
        var values = new ArrayList<BigDecimal>();
        var parser = XMLInputFactory.newFactory().createXMLStreamReader(new StringReader(xml));
        try {
            while (parser.hasNext()) {
                if (parser.next() == XMLStreamConstants.START_ELEMENT
                        && "http://www.interlis.ch/geometry/1.0".equals(parser.getNamespaceURI())
                        && List.of("c1", "c2", "c3").contains(parser.getLocalName())) {
                    values.add(new BigDecimal(parser.getElementText()).stripTrailingZeros());
                }
            }
        } finally {
            parser.close();
        }
        assertFalse(values.isEmpty());
        return values;
    }
}
