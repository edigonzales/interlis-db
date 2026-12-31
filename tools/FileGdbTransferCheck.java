import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Element;

/** Generates an unsorted DbMutation24 fixture and verifies its complete TID to value mapping. */
public class FileGdbTransferCheck {
    public static void main(String[] args) throws Exception {
        switch (args[0]) {
            case "generate" -> generate();
            case "verify" -> {
                var before = read(Path.of("input.xtf"));
                var after = read(Path.of("output.xtf"));
                if (before.size() != 10000 || !before.equals(after)) throw new AssertionError("Transfer mismatch");
                System.out.println("Verified " + after.size() + " TID and label pairs");
            }
            default -> throw new IllegalArgumentException("Use generate or verify in a fresh directory");
        }
    }

    private static void generate() throws Exception {
        try (var out = Files.newBufferedWriter(Path.of("input.xtf"), java.nio.file.StandardOpenOption.CREATE_NEW)) {
            out.write("""
                    <i:transfer xmlns:i="http://www.interlis.ch/xtf/2.4/INTERLIS" xmlns="http://www.interlis.ch/xtf/2.4/DbMutation24">
                      <i:headersection><i:models><i:model>DbMutation24</i:model></i:models>
                      <i:sender>FileGdbTransferCheck</i:sender></i:headersection>
                      <i:datasection><Data i:bid="batch">
                    """);
            for (int i = 0; i < 10000; i++) {
                int id = i * 7919 % 10000;
                out.write("<MutationItem i:tid=\"item-" + id + "\"><Label>Brücke " + i + "</Label></MutationItem>\n");
            }
            out.write("</Data></i:datasection></i:transfer>\n");
        }
    }

    private static Map<String, String> read(Path file) throws Exception {
        var factory = DocumentBuilderFactory.newDefaultNSInstance();
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        var xml = factory.newDocumentBuilder().parse(file.toFile());
        String ili = "http://www.interlis.ch/xtf/2.4/INTERLIS";
        var baskets = xml.getElementsByTagNameNS("*", "Data");
        if (baskets.getLength() != 1 || !"batch".equals(((Element) baskets.item(0)).getAttributeNS(ili, "bid"))) {
            throw new AssertionError("Basket mismatch");
        }
        var result = new HashMap<String, String>();
        var objects = xml.getElementsByTagNameNS("*", "MutationItem");
        for (int i = 0; i < objects.getLength(); i++) {
            var object = (Element) objects.item(i);
            var tid = object.getAttributeNS(ili, "tid");
            String label = object.getElementsByTagNameNS("*", "Label").item(0).getTextContent();
            if (tid.isBlank() || result.put(tid, label) != null) throw new AssertionError("Missing or duplicate TID " + tid);
        }
        return result;
    }
}
