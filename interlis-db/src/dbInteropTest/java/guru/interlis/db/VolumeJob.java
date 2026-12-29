package guru.interlis.db;

import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.BitSet;
import java.util.List;
import java.util.regex.Pattern;

import static guru.interlis.db.DbTestSupport.referenceDatasetFixture;
import static org.junit.jupiter.api.Assertions.*;

/** A reproducible XTF 2.3 transfer with unique business values and generated technical keys. */
final class VolumeJob {
    private static final int SIZE = 100_000;
    private static final String TYPE = "Ledger.Data.Entry";
    private static final boolean MAC = System.getProperty("os.name").startsWith("Mac");

    private VolumeJob() { }

    static List<String> timer() {
        return MAC ? List.of("/usr/bin/time", "-l") : List.of("/usr/bin/time", "-f", "%M maximum resident set size");
    }

    static long rss(String log) {
        var match = Pattern.compile("(?m)^\\s*([0-9]+) +maximum resident set size$").matcher(log);
        assertTrue(match.find(), "Missing process RSS");
        long bytes = Long.parseLong(match.group(1)) * (MAC ? 1 : 1024);
        assertTrue(bytes > 0);
        return bytes;
    }

    static void generate(Path work) throws Exception {
        var fixture = new ProfileFixtures(work, 23);
        fixture.source("Ledger", """
                CLASS Entry =
                  SerialNo : MANDATORY 1..100000;
                  Label : MANDATORY TEXT*40;
                END Entry;
                """);
        var envelope = referenceDatasetFixture("Ledger", 23, "bulk", "@entries@").split("@entries@");
        try (var writer = Files.newBufferedWriter(work.resolve("bulk.xtf"))) {
            writer.write(envelope[0]);
            for (int i = 1; i <= SIZE; i++) {
                writer.write(fixture.object("Ledger", "Entry", "row" + i,
                        "<SerialNo>" + i + "</SerialNo><Label>record-" + i + "</Label>"));
                writer.newLine();
            }
            writer.write(envelope[1]);
        }
    }

    static long[] verifyStorage(TestDatabase db) throws Exception {
        var keys = new long[SIZE];
        try (var sql = db.connect(); var stmt = sql.createStatement();
             var rows = stmt.executeQuery("SELECT serialno,label,t_id FROM " + db.table("entry") + " ORDER BY serialno")) {
            for (int i = 1; i <= SIZE; i++) {
                assertTrue(rows.next());
                assertEquals(i, rows.getInt(1));
                assertEquals("record-" + i, rows.getString(2));
                keys[i - 1] = rows.getLong(3);
                assertFalse(rows.wasNull());
            }
            assertFalse(rows.next());
        }
        return keys;
    }

    private static void start(XMLStreamReader xml, String name) throws Exception {
        assertEquals(XMLStreamConstants.START_ELEMENT, xml.nextTag());
        assertEquals("http://www.interlis.ch/INTERLIS2.3", xml.getNamespaceURI());
        assertEquals(name, xml.getLocalName());
    }

    static void verifyExport(Path output, long[] keys) throws Exception {
        var seen = new BitSet(SIZE);
        var factory = XMLInputFactory.newDefaultFactory();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        try (var input = Files.newInputStream(output)) {
            var xml = factory.createXMLStreamReader(input);
            try {
                start(xml, "TRANSFER");
                start(xml, "HEADERSECTION");
                while (xml.hasNext()) {
                    if (xml.next() == XMLStreamConstants.END_ELEMENT && xml.getLocalName().equals("HEADERSECTION")) break;
                }
                start(xml, "DATASECTION");
                start(xml, "Ledger.Data");
                assertFalse(xml.getAttributeValue(null, "BID").isBlank());
                while (xml.nextTag() == XMLStreamConstants.START_ELEMENT) {
                    assertEquals("http://www.interlis.ch/INTERLIS2.3", xml.getNamespaceURI());
                    assertEquals(TYPE, xml.getLocalName());
                    String id = xml.getAttributeValue(null, "TID");
                    start(xml, "SerialNo");
                    int serial = Integer.parseInt(xml.getElementText());
                    assertTrue(serial >= 1 && serial <= SIZE);
                    assertEquals(Long.toString(keys[serial - 1]), id);
                    assertFalse(seen.get(serial - 1));
                    seen.set(serial - 1);
                    start(xml, "Label");
                    assertEquals("record-" + serial, xml.getElementText());
                    assertEquals(XMLStreamConstants.END_ELEMENT, xml.nextTag());
                }
                assertEquals("Ledger.Data", xml.getLocalName());
                assertEquals(XMLStreamConstants.END_ELEMENT, xml.nextTag());
                assertEquals("DATASECTION", xml.getLocalName());
                assertEquals(XMLStreamConstants.END_ELEMENT, xml.nextTag());
                assertEquals("TRANSFER", xml.getLocalName());
                while (xml.hasNext()) xml.next();
            } finally {
                xml.close();
            }
        }
        assertEquals(SIZE, seen.cardinality());
    }
}
