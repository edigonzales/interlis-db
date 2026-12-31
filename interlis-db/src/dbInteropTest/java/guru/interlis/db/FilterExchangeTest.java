package guru.interlis.db;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import static guru.interlis.db.DbTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;

final class FilterExchangeTest extends DistributionJob {
    private static final PostgisTestServer SERVER = new PostgisTestServer();
    FilterExchangeTest() { super(SERVER); }
    @AfterAll static void close() { SERVER.close(); }
    @Test void geoPackage() throws Exception { exercise(false); }
    @Test void postgis() throws Exception { exercise(true); }

    private void exercise(boolean pg) throws Exception {
        setup(pg, "filters", "Simple23.ili", "Simple23a.xtf");
        var source = work.resolve("Simple23.ili");
        var model = Files.readString(source);
        String topic = model.substring(model.indexOf("TOPIC"), model.indexOf("END Simple23."));
        Files.writeString(source, model.replace("END Simple23.", topic.replace("TestA", "TestB")
                .replace("ClassA1", "ClassB1") + "END Simple23."));
        String xml = Files.readString(work.resolve("Simple23a.xtf"));
        String basket = xml.substring(xml.indexOf("<Simple23.TestA "), xml.indexOf("</DATASECTION>"));
        xml = xml.replace("</DATASECTION>", basket.replace("TestA", "TestB").replace("ClassA1", "ClassB1")
                .replace("b1", "b2").replace("o1", "o2") + "</DATASECTION>");
        Files.writeString(work.resolve("first.xtf"), xml);
        Files.writeString(work.resolve("second.xtf"), xml.replace("b1", "b3").replace("b2", "b4")
                .replace("o1", "o3").replace("o2", "o4"));
        run(true, 0, "--schemaimport", "--createTidCol", "--createBasketCol", "Simple23.ili");
        run(true, 0, "--import", "--dataset", "main", "--importTid", "--importBid", "first.xtf");
        run(false, 0, "--import", "--dataset", "other", "--importTid", "--importBid", "second.xtf");
        var dataset = "--dataset main";
        var bids = "--baskets b1";
        var topics = "--topics Simple23.TestA";
        var both = Set.of("b1", "b2");
        check(both, false, dataset, bids);
        check(both, false, dataset, "--baskets absent");
        check(both, false, dataset, topics);
        check(both, false, dataset, bids, topics);
        check(both, true, dataset, "--baskets b1;b2", "--topics Simple23.TestA;Simple23.TestB");
        check(Set.of("b1"), true, bids, topics);
        check(Set.of("b1"), false, bids, "--topics Simple23.TestB");
        for (String filter : List.of("--topics", "--baskets")) {
            String value = filter.equals("--topics") ? "Simple23.TestA" : "b1";
            run(false, 1, "--delete", "--dataset", "main", filter, value);
            run(false, 1, "--replace", "--dataset", "main", filter, "absent", "first.xtf");
        }
        for (String extra : List.of("--baskets b1;b2;absent", "--topics Simple23.TestA;Simple23.TestB;Simple23.Unknown")) {
            String[] terms = extra.split(" ");
            assertTrue(run(false, 1, "--export", "--models", "Simple23", "--dataset", "main",
                    terms[0], terms[1], "invalid.xtf").contains("missing from the export selection"));
            assertFalse(Files.exists(work.resolve("invalid.xtf")));
        }
        check(both, true, dataset);
        check(Set.of("b3", "b4"), true, "--dataset other");
    }

    private void check(Set<String> expected, boolean safe, String... filters) throws Exception {
        var terms = List.of(filters);
        for (var ordered : List.of(terms, terms.reversed())) {
            String name = sequence + ".xtf";
            var args = new ArrayList<>(List.of("--export", "--models", "Simple23", "--exportTid"));
            for (String term : ordered) args.addAll(List.of(term.split(" ")));
            args.add(name);
            run(true, 0, args.toArray(String[]::new));
            var file = work.resolve(name);
            assertEquals(expected, bids(file), args.toString());
            Files.writeString(file, "previous");
            var log = run(false, safe ? 0 : 1, args.toArray(String[]::new));
            if (safe) assertEquals(expected, bids(file));
            else {
                assertTrue(log.contains("widen the export"), log);
                assertEquals("previous", Files.readString(file));
            }
            if (filters.length == 1) break;
        }
    }

    private static Set<String> bids(java.nio.file.Path file) throws Exception {
        var ids = new TreeSet<String>();
        for (var basket : children(readDataSection(file, 23))) {
            String bid = id(basket, 23, "bid");
            assertTrue(ids.add(bid));
            assertEquals("o" + bid.substring(1), id(children(basket).getFirst(), 23, "tid"));
        }
        return ids;
    }
}
