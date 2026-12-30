package guru.interlis.db;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static guru.interlis.db.DbTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;

/** Additional release jobs using the pinned test/data tree, with no network model lookup. */
@EnabledIfEnvironmentVariable(named = "ILI2DB_U_SOURCES", matches = ".+")
final class CorpusExchangeTest extends DistributionJob {
    private static final PostgisTestServer SERVER = new PostgisTestServer();
    private final Path inputs = Path.of(System.getenv("ILI2DB_U_SOURCES"));

    CorpusExchangeTest() { super(SERVER); }
    @AfterAll static void close() { SERVER.close(); }

    @Test void geoPackage() throws Exception { exchange(false); }
    @Test void postgis() throws Exception { exchange(true); }

    private void exchange(boolean pg) throws Exception {
        setup(pg, "corpus");
        for (boolean creator : List.of(true, false)) {
            schema(creator, "Dataset23Smart1/Dataset2.ili", "Dataset2");
            load(!creator, "Dataset23Smart1/Dataset2a.xtf");
            load(!creator, "Dataset23Smart1/Dataset2b.xtf");
            var result = export(creator, "Dataset2");
            assertEquals(4, children(readDataSection(result, 23)).size());
            try (var sql = db.connect()) {
                var rows = DbSchemaCatalog.orderedRows(sql, "SELECT b.t_ili_tid,a.t_ili_tid,a.attr1 FROM "
                        + db.table("classa1") + " a JOIN " + db.table("t_ili2db_basket")
                        + " b ON a.t_basket=b.t_id ORDER BY a.t_ili_tid");
                assertEquals(8, rows.size());
                var expected = new ArrayList<List<String>>();
                for (String file : List.of("Dataset2a.xtf", "Dataset2b.xtf")) {
                    expected.addAll(values(inputs.resolve("Dataset23Smart1").resolve(file)));
                }
                assertEquals(expected.size(), rows.size());
                assertTrue(rows.containsAll(expected));
                assertEquals(rows, values(result));
            }

            schema(creator, "Enum23/Enum23.ili", "Enum23");
            load(!creator, "Enum23/Enum23a.xtf");
            var entries = children(children(readDataSection(export(creator, "Enum23"), 23)).getFirst());
            assertEquals(3, entries.size());
            var second = entries.stream().filter(e -> "2".equals(id(e, 23, "tid"))).findFirst().orElseThrow();
            assertEquals("Test3.ele_2", text(second, "attr3"));
            assertEquals("true", text(second, "attr4"));

            schema(creator, "XtfHeader/Simple23.ili", "SimpleA;SimpleB");
            load(!creator, "XtfHeader/Simple23a.xtf");
            var row = children(children(readDataSection(export(creator, "SimpleA;SimpleB"), 23)).getFirst()).getFirst();
            assertEquals("o1", id(row, 23, "tid"));
            assertEquals("a23", text(row, "attr23"));

            schema(creator, "Assoc23/AssocNtoN_Extended.ili", "AssocNtoN_Extended");
            load(!creator, "Assoc23/AssocNtoN_Extended.xtf");
            var baskets = children(readDataSection(export(creator, "AssocNtoN_Extended"), 23));
            assertEquals(2, baskets.size());
            for (int i : List.of(1, 2)) {
                String topic = "AssocNtoN_Extended." + (i == 1 ? "Konstruktionen" : "ExtendedKonst");
                var basket = baskets.stream().filter(b -> topic.equals(id(b, 23, "bid"))).findFirst().orElseThrow();
                var link = child(basket, topic + ".Gebaeude_BesitzerIn");
                assertEquals("p" + i, id(child(link, "BesitzerIn"), 23, "ref"));
                assertEquals("g" + i, id(child(link, "Gebaeude"), 23, "ref"));
            }

            schema(creator, "Rounder/Rounding23.ili", "Rounding23");
            load(!creator, "FetchSize/FetchSize.xtf");
            var rounded = child(readDataSection(export(creator, "Rounding23"), 23), "Rounding23.Topic");
            var attr = child(rounded, "Rounding23.Topic.ClassAttr");
            assertEquals("Attr.1", id(attr, 23, "tid"));
            assertEquals(1.0, Double.parseDouble(text(attr, "numericDec")));
            var point = child(rounded, "Rounding23.Topic.ClassKoord2");
            assertEquals("Coord2.1", id(point, 23, "tid"));
            var coord = child(child(point, "lcoord"), "COORD");
            assertEquals(2460001.0, Double.parseDouble(text(coord, "C1")));
            assertEquals(1045001.0, Double.parseDouble(text(coord, "C2")));
        }
    }

    @Test void splitOidGeoPackage() throws Exception { splitOid(false); }
    @Test void splitOidPostgis() throws Exception { splitOid(true); }

    private void splitOid(boolean pg) throws Exception {
        setup(pg, "uuid");
        var dir = inputs.resolve("Oid23");
        for (boolean creator : List.of(true, false)) {
            db = db.peer("oid" + sequence);
            search = List.of(dir.toString());
            run(creator, 0, "--schemaimport", "--models", "Oid2", "--createTidCol", "--createBasketCol",
                    "--defaultSrsCode", "2056", dir.resolve("Oid2.ili").toString());
            search = List.of("%ILI_FROM_DB");
            load(!creator, "Oid23/Oid2a.xtf");
            run(!creator, 0, "--import", "--disableValidation", "--importTid", "--importBid",
                    dir.resolve("Oid2b.xtf").toString());
            String target = "c34c86ec-2a75-4a89-a194-f9ebc422f8bc";
            String source = "a7284ca2-5c41-4479-ba69-66c05bff8fbd";
            try (var sql = db.connect()) {
                assertEquals(target, scalar(sql, "SELECT t.t_ili_tid FROM " + db.table("classdb")
                        + " s JOIN " + db.table("classda") + " t ON t.t_id=s.a AND t.t_basket<>s.t_basket"
                        + " WHERE s.t_ili_tid='" + source + "'"));
            }
            var baskets = children(readDataSection(export(creator, "Oid2"), 23));
            assertEquals(2, baskets.size());
            var row = baskets.stream().flatMap(b -> children(b).stream())
                    .filter(r -> source.equals(id(r, 23, "tid"))).findFirst().orElseThrow();
            assertEquals(target, id(child(row, "a"), 23, "ref"));
        }
    }

    @Test void multipleModelsGeoPackage() throws Exception { multipleModels(false); }
    @Test void multipleModelsPostgis() throws Exception { multipleModels(true); }

    private void multipleModels(boolean pg) throws Exception {
        setup(pg, "models");
        for (boolean creator : List.of(true, false)) {
            String models = "BaseModel;ExtendedModel";
            schema(creator, "ExtendedModel/ExtendedModel.ili", models);
            load(!creator, "ExtendedModel/ExtendedModel1.xtf");
            var data = readDataSection(export(creator, models), 23);
            assertEquals(4, children(data).size());
            var row = child(child(data, "ExtendedModel.TestAp"), "ExtendedModel.TestAp.ClassA2");
            assertEquals("32", id(row, 23, "tid"));
            assertEquals("rot.dunkel", text(row, "farbe"));
            assertEquals("33", id(child(row, "a3"), 23, "ref"));
            assertEquals("34", id(child(row, "ap1"), 23, "ref"));

            models = "EnumOkA;EnumOkB";
            schema(creator, "Translation/EnumOk.ili", models);
            load(!creator, "Translation/EnumOkb.xtf");
            var basket = child(readDataSection(export(creator, models), 23), "EnumOkB.TopicB");
            assertEquals("EnumOkB.Test1", id(basket, 23, "bid"));
            var enumRow = children(basket).stream().filter(e -> "x2".equals(id(e, 23, "tid"))).findFirst().orElseThrow();
            assertEquals("b2.b21", text(enumRow, "attrB"));
            assertEquals("x3", id(child(enumRow, "n_1B_B2"), 23, "ref"));
        }
    }

    @Test void versionsGeoPackage() throws Exception { versions(false); }
    @Test void versionsPostgis() throws Exception { versions(true); }

    private void versions(boolean pg) throws Exception {
        setup(pg, "versions");
        for (int version : List.of(23, 24)) {
            // Simple and Basis have the same names across three language versions in the repository.
            var dir = Files.createDirectory(work.resolve("xtf" + version));
            for (String model : List.of("Simple", "Basis")) {
                Files.copy(inputs.resolve("XtfVersion/repos/" + model + version + "-202003" + version + ".ili"),
                        dir.resolve(model + ".ili"));
            }
            for (boolean creator : List.of(true, false)) {
                schema(creator, dir.resolve("Simple.ili").toString(), "Simple");
                var original = inputs.resolve("XtfVersion/Simple" + version + "a.xtf");
                if (version == 24 && creator) {
                    // This 2.4 input carries a 2.3 header. Record the SDK boundary before the positive case.
                    String log = run(false, 1, "--import", "--importTid", "--importBid", original.toString());
                    assertTrue(log.contains("XTF 2.4 wire profile"), log);
                    try (var sql = db.connect()) {
                        assertEquals("0", scalar(sql, "SELECT count(*) FROM " + db.table("classa1")));
                        assertEquals("0", scalar(sql, "SELECT count(*) FROM " + db.table("t_ili2db_basket")));
                    }
                    var corrected = Files.writeString(dir.resolve("corrected.xtf"), Files.readString(original)
                            .replace("<ili:headersection SENDER=\"ili2c-4.5.22-20160520\" VERSION=\"2.3\">", "<ili:headersection>")
                            .replace("</ili:models>", "</ili:models><ili:sender>ili2c-4.5.22-20160520</ili:sender>"));
                    load(false, corrected.toString());
                } else {
                    load(!creator, original.toString());
                }
                var basket = children(readDataSection(export(creator, "Simple"), version)).getFirst();
                assertEquals("b1", id(basket, version, "bid"));
                var row = children(basket).getFirst();
                assertEquals("o1", id(row, version, "tid"));
                assertEquals("a" + version, text(row, "attr" + version));
            }
        }
    }

    @Test void projectionGeoPackage() throws Exception { projection(false); }
    @Test void projectionPostgis() throws Exception { projection(true); }

    private void projection(boolean pg) throws Exception {
        setup(pg, "crspair");
        String base = "MultiCrs23woEPSG";
        String lv95 = base + "_LV95";
        String lv03 = base + "_LV03";
        var dir = inputs.resolve("Crs");
        for (boolean creator : List.of(true, false)) {
            db = db.peer("project" + sequence);
            search = List.of(dir.toString());
            var flags = new ArrayList<>(List.of("--schemaimport", "--models", lv95, "--multiSrs", "--noSmartMapping",
                    "--sqlEnableNull", "--defaultSrsCode", "2056", "--createTidCol", "--createBasketCol",
                    "--altSrsModel", lv95 + "=" + lv03, "--modelSrsCode", lv95 + "=2056;" + lv03 + "=21781"));
            if (!pg) flags.add("--gpkgMultiGeomPerTable");
            flags.add(dir.resolve(base + ".ili").toString());
            run(creator, 0, flags.toArray(String[]::new));
            search = List.of("%ILI_FROM_DB");
            load(!creator, "Crs/" + base + ".xtf");
            try (var sql = db.connect()) {
                for (String epsg : List.of("2056", "21781")) {
                    assertEquals("1", scalar(sql, "SELECT count(attr2_" + epsg + ") FROM " + db.table("classa1")));
                }
            }
            for (String model : List.of(lv95, lv03)) {
                String dest = "crs" + sequence + ".xtf";
                run(creator, 0, "--export", "--exportTid", "--models", lv95 + ";" + lv03, "--baskets",
                        model + ".TestA", "--exportCrsModels", model, dest);
                var baskets = children(readDataSection(work.resolve(dest), 23));
                assertEquals(1, baskets.size());
                assertEquals(model + ".TestA", id(baskets.getFirst(), 23, "bid"));
                var row = children(baskets.getFirst()).getFirst();
                assertEquals(model.equals(lv95) ? "1" : "2", id(row, 23, "tid"));
                var coord = child(child(row, "attr2"), "COORD");
                assertEquals(model.equals(lv95) ? 2460001 : 460002, Double.parseDouble(text(coord, "C1")));
                assertEquals(model.equals(lv95) ? 1045001 : 45002, Double.parseDouble(text(coord, "C2")));
            }
        }
    }

    private static List<List<String>> values(Path file) throws Exception {
        var rows = new ArrayList<List<String>>();
        for (var basket : children(readDataSection(file, 23))) {
            for (var row : children(basket)) {
                rows.add(List.of(id(basket, 23, "bid"), id(row, 23, "tid"), text(row, "attr1")));
            }
        }
        rows.sort(java.util.Comparator.comparing(r -> r.get(1)));
        return rows;
    }

    private void schema(boolean creator, String source, String models) throws Exception {
        var model = inputs.resolve(source);
        search = List.of(model.getParent().toString());
        db = db.peer("extra" + sequence);
        run(creator, 0, "--schemaimport", "--models", models, "--createTidCol", "--createBasketCol",
                "--defaultSrsCode", "2056", "--strokeArcs", "--noSmartMapping", "--sqlEnableNull", model.toString());
        search = List.of("%ILI_FROM_DB");
    }

    private void load(boolean writer, String data) throws Exception {
        run(writer, 0, "--import", "--importTid", "--importBid", inputs.resolve(data).toString());
    }

    private Path export(boolean reader, String models) throws Exception {
        String file = "result" + sequence + ".xtf";
        run(reader, 0, "--export", "--models", models, "--exportTid", file);
        return work.resolve(file);
    }

    @Test void cataloguesGeoPackage() throws Exception { catalogue(false); }
    @Test void cataloguesPostgis() throws Exception { catalogue(true); }

    private void catalogue(boolean pg) throws Exception {
        setup(pg, "cat");
        for (int version : List.of(23, 24)) {
            var fixture = new CatalogueFixtures(work, "CatalogueSurvey" + version, version);
            for (boolean creator : List.of(true, false)) {
                db = db.peer("survey" + sequence);
                search = List.of(".");
                run(creator, 0, "--schemaimport", "--models", fixture.model, "--createBasketCol", "--createTidCol",
                        "--sqlEnableNull", "--noSmartMapping", "--coalesceCatalogueRef", "--defaultSrsCode", "2056");
                search = List.of("%ILI_FROM_DB");
                run(creator, 0, "--import", "--importBid", "--importTid", "--dataset", "catalog", fixture.catalogue.toString());
                // The external targets live in a separate dataset. Check the actual SQL targets below.
                run(!creator, 0, "--import", "--disableValidation", "--importBid", "--importTid",
                        "--dataset", "survey", fixture.survey.toString());
                run(!creator, 0, "--validate", "--models", fixture.model);
                fixture.assertStoredReferences(db, false, "survey", "survey");
                var out = work.resolve("catalog" + sequence + ".xtf");
                run(creator, 0, "--export", "--disableValidation", "--dataset", "survey", "--exportTid", out.toString());
                fixture.assertSurvey(out, "survey", "material-a");
            }
        }
    }
}
