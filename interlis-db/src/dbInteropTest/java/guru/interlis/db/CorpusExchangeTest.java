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

    @Test void externalRolesGeoPackage() throws Exception { externalRoles(false); }
    @Test void externalRolesPostgis() throws Exception { externalRoles(true); }

    private void externalRoles(boolean pg) throws Exception {
        setup(pg, "external");
        String models = "Assoc2_0;Assoc2";
        var dir = inputs.resolve("Assoc23");
        for (String variant : List.of("a", "b", "c")) {
            for (boolean creator : List.of(true, false)) {
                defaultSchema(creator, "Assoc23/Assoc2.ili", models);
                if (variant.equals("b")) load(creator, "Assoc23/Assoc2b1.xtf");
                var file = dir.resolve("Assoc2" + (variant.equals("b") ? "b2" : variant) + ".xtf");
                run(!creator, 0, "--import", "--dataset", "roles", "--importTid", "--importBid", file.toString());
                run(false, 0, "--update", "--dataset", "roles", "--importTid", "--importBid", file.toString());
                try (var sql = db.connect()) {
                    assertEquals("a2", scalar(sql, "SELECT t.t_ili_tid FROM " + db.table("classb2") + " s JOIN "
                            + db.table("classa2") + " t ON s.a2=t.t_id WHERE s.t_ili_tid='b2'"));
                }
                for (boolean reader : List.of(false, true)) {
                    var data = readDataSection(export(reader, models), 23);
                    var item = child(child(data, "Assoc2.TestB"), "Assoc2.TestB.ClassB2");
                    assertEquals("a2", id(child(item, "a2"), 23, "ref"));
                    assertEquals("a2", id(child(children(child(item, "strA2")).getFirst(), "refa2"), 23, "ref"));
                }
            }
        }
    }

    @Test void translatedReferencesGeoPackage() throws Exception { translatedReferences(false); }
    @Test void translatedReferencesPostgis() throws Exception { translatedReferences(true); }

    private void translatedReferences(boolean pg) throws Exception {
        setup(pg, "translated");
        String models = "Translation23_de;Translation23_fr";
        for (String kind : List.of("refattr", "assoc")) {
            for (String variant : List.of("root2translated", "translated2root", "translated2translated", "root2root")) {
                String file = "Translation/" + kind + "_" + variant + "_Ok.xtf";
                for (boolean creator : List.of(true, false)) {
                    defaultSchema(creator, "Translation/Translation23.ili", models);
                    run(!creator, 0, "--import", "--dataset", "test", "--importTid", "--importBid", inputs.resolve(file).toString());
                    run(false, 0, "--update", "--dataset", "test", "--importTid", "--importBid", inputs.resolve(file).toString());
                    for (boolean reader : List.of(true, false)) {
                        var data = readDataSection(export(reader, models), 23);
                        var input = readDataSection(inputs.resolve(file), 23);
                        assertEquals(2, children(data).size());
                        for (var basket : children(input)) {
                            var result = child(data, basket.getLocalName());
                            assertEquals(id(basket, 23, "bid"), id(result, 23, "bid"));
                            var item = children(result).getFirst();
                            assertEquals(id(children(basket).getFirst(), 23, "tid"), id(item, 23, "tid"));
                            if (!basket.getLocalName().contains("TestB")) continue;
                            String lang = basket.getLocalName().endsWith("_fr") ? "_fr" : "_de";
                            var ref = kind.equals("assoc") ? child(item, "a" + lang)
                                    : child(children(child(item, "attrRef" + lang)).getFirst(), "refA" + lang);
                            assertEquals("f72512fe-6813-4f00-9564-8682cdc8d5e6", id(ref, 23, "ref"));
                        }
                    }
                }
            }
        }
    }

    private void defaultSchema(boolean creator, String source, String models) throws Exception {
        var model = inputs.resolve(source);
        search = List.of(model.getParent().toString());
        db = db.peer("job" + sequence);
        run(creator, 0, "--schemaimport", "--models", models, "--createTidCol", "--createBasketCol",
                "--defaultSrsCode", "2056", model.toString());
        search = List.of("%ILI_FROM_DB");
    }

    @Test void chbaseUuidGeoPackage() throws Exception { uuidCase(false); }
    @Test void chbaseUuidPostgis() throws Exception { uuidCase(true); }

    private void uuidCase(boolean pg) throws Exception {
        setup(pg, "uuidcase");
        var dir = inputs.resolve("ExtRef");
        for (String variant : List.of("b", "bSmart1", "a_refUpperCase", "a_tidUpperCase", "split")) {
            boolean text = variant.startsWith("b");
            for (boolean creator : List.of(true, false)) {
                db = db.peer("job" + sequence);
                search = List.of(dir.toString());
                var args = new ArrayList<>(List.of("--schemaimport", "--models", "ExtRef1", "--createTidCol",
                        "--createBasketCol", variant.equals("bSmart1") ? "--smart1Inheritance" : "--smart2Inheritance",
                        "--coalesceCatalogueRef", "--defaultSrsCode", "2056"));
                if (text) args.add("--sqlExtRefCols");
                args.add(dir.resolve("ExtRef1.ili").toString());
                run(creator, 0, args.toArray(String[]::new));
                search = List.of("%ILI_FROM_DB");
                if (variant.equals("split")) load(!creator, "ExtRef/ExtRef1cat_tidUpperCase.xtf");
                String file = text ? "b" : variant.equals("split") ? "data_tidUpperCase" : variant;
                load(!creator, "ExtRef/ExtRef1" + file + ".xtf");
                try (var sql = db.connect()) {
                    String lookup = text ? "SELECT progref FROM " + db.table("classc")
                            : "SELECT t.t_ili_tid FROM " + db.table("classc") + " c JOIN " + db.table("katalog_programma")
                            + " t ON t.t_id=c.progref_katalog_programma";
                    assertEquals("5880375a-52cd-4b2d-af50-c3a6fc5c5352", scalar(sql, lookup).toLowerCase(java.util.Locale.ROOT));
                }
                for (boolean reader : List.of(false, true)) {
                    String xml = Files.readString(export(reader, "ExtRef1")).toLowerCase(java.util.Locale.ROOT);
                    assertTrue(xml.contains("ref=\"5880375a-52cd-4b2d-af50-c3a6fc5c5352\""));
                    assertTrue(xml.contains("ref=\"9f580d78-1707-4955-9ea5-a67f22d53a41\""));
                }
            }
        }
    }

    @Test void languagesGeoPackage() throws Exception { chbase(false, "lang"); }
    @Test void languagesPostgis() throws Exception { chbase(true, "lang"); }
    @Test void languages24GeoPackage() throws Exception { chbase(false, "lang24"); }
    @Test void languages24Postgis() throws Exception { chbase(true, "lang24"); }
    @Test void languagesCustomGeoPackage() throws Exception { chbase(false, "custom"); }
    @Test void languagesCustomPostgis() throws Exception { chbase(true, "custom"); }
    @Test void chbaseCatalogueGeoPackage() throws Exception { chbase(false, "catobj"); }
    @Test void chbaseCataloguePostgis() throws Exception { chbase(true, "catobj"); }
    @Test void chbaseMandatoryGeoPackage() throws Exception { chbase(false, "catalog"); }
    @Test void chbaseMandatoryPostgis() throws Exception { chbase(true, "catalog"); }
    @Test void chbaseMetaGeoPackage() throws Exception { chbase(false, "meta"); }
    @Test void chbaseMetaPostgis() throws Exception { chbase(true, "meta"); }
    @Test void chbaseExternalGeoPackage() throws Exception { chbase(false, "ext"); }
    @Test void chbaseExternalPostgis() throws Exception { chbase(true, "ext"); }

    private void chbase(boolean pg, String variant) throws Exception {
        setup(pg, variant);
        String path = switch (variant) {
            case "lang" -> "MultilingualText/MultilingualText1";
            case "lang24" -> "MultilingualText/MultilingualText_V2";
            case "custom" -> "MultilingualText/MultilingualTextCustom";
            case "catobj" -> "CatalogueObjects/CatalogueObjects1";
            case "catalog" -> "MandatoryChecks/CatalogRef23";
            case "meta" -> "MetaInfo/MetaInfo23";
            case "ext" -> "ExtRef/ExtRef1";
            default -> throw new AssertionError();
        };
        var source = inputs.resolve(path + ".ili");
        String model = variant.equals("custom") ? "MultilingualTextCustom1" : path.substring(path.lastIndexOf('/') + 1);
        String suffix = switch (variant) { case "custom" -> "-a"; case "lang24" -> ""; default -> "a"; };
        var input = inputs.resolve(path + suffix + ".xtf");
        for (boolean creator : List.of(true, false)) {
            db = db.peer("job" + sequence);
            search = variant.equals("meta") ? List.of(source.getParent().toString(), inputs.toString())
                    : List.of(source.getParent().toString());
            var args = new ArrayList<>(List.of("--schemaimport", "--models", model, "--createTidCol", "--createBasketCol",
                    "--defaultSrsCode", "2056"));
            if (variant.equals("meta")) args.add("--createMetaInfo");
            args.add(source.toString());
            run(creator, 0, args.toArray(String[]::new));
            search = List.of("%ILI_FROM_DB");
            if (variant.equals("custom")) {
                run(!creator, 1, "--import", "--importTid", "--importBid", input.toString());
                run(!creator, 0, "--import", "--importTid", "--importBid", "--models", model, input.toString());
            } else run(!creator, 0, "--import", "--importTid", "--importBid", input.toString());
            try (var sql = db.connect()) {
                if (path.startsWith("MultilingualText")) {
                    for (String field : List.of("atext", "ctext")) {
                        for (String lang : List.of("null", "de", "fr", "rm", "it", "en")) {
                            String column = field + (lang.equals("null") ? "" : "_" + lang);
                            assertEquals("a1.1-" + lang, scalar(sql, "SELECT " + column + " FROM "
                                    + db.table("classa1") + " WHERE t_ili_tid='a1.1'"));
                        }
                    }
                    assertEquals("fr", scalar(sql, "SELECT dtext_lang FROM " + db.table("classb1")));
                    String required = pg ? "SELECT column_name FROM information_schema.columns WHERE table_schema='"
                            + db.schema() + "' AND table_name='classb1' AND is_nullable='NO'"
                            : "SELECT name FROM pragma_table_info('classb1') WHERE \"notnull\"=1";
                    try (var statement = sql.createStatement(); var rows = statement.executeQuery(required)) {
                        var fields = new java.util.HashSet<String>();
                        while (rows.next()) fields.add(rows.getString(1).toLowerCase(java.util.Locale.ROOT));
                        fields.removeIf(field -> field.startsWith("t_"));
                        assertEquals(java.util.Set.of("btext", "dtext"), fields);
                    }
                }
                if (variant.equals("lang24")) assertEquals("http://localhost/uri1.1-fr",
                        scalar(sql, "SELECT multilingual_fr FROM " + db.table("classuri")));
                if (variant.equals("catobj")) {
                    assertEquals("Production bio", scalar(sql, "SELECT p.programm_fr FROM " + db.table("katalog_programm")
                            + " p JOIN " + db.table("nutzung") + " n ON n.programm_1=p.t_id"));
                    assertEquals("2", scalar(sql, "SELECT count(*) FROM " + db.table("katalog_programmref")
                            + " r JOIN " + db.table("nutzung") + " n ON r.nutzung_programm_n=n.t_id"));
                }
                if (variant.equals("catalog")) assertEquals("o1", scalar(sql, "SELECT m.t_ili_tid FROM "
                        + db.table("haus") + " h JOIN " + db.table("materialitem") + " m ON h.material=m.t_id"));
                if (variant.equals("meta")) assertEquals("a2b classa1 classa1b classb1 classc codelist",
                        scalar(sql, "SELECT attr_value FROM " + db.table("t_ili2db_meta_attrs")
                                + " WHERE ilielement='MetaInfo23.TestA' AND attr_name='ili2db.ili.topicClasses'"));
            }
            for (boolean reader : List.of(true, false)) {
                var output = export(reader, model);
                int version = variant.equals("lang24") ? 24 : 23;
                var baskets = children(readDataSection(output, version));
                assertEquals(children(readDataSection(input, version)).size(), baskets.size());
                String xml = Files.readString(output);
                if (path.startsWith("MultilingualText")) {
                    var item = baskets.stream().flatMap(b -> children(b).stream())
                            .filter(row -> "a1.1".equals(id(row, version, "tid"))).findFirst().orElseThrow();
                    for (String field : List.of("atext", "ctext")) {
                        var group = children(child(item, field)).getFirst();
                        // 5.5.2 groups the BAG. XTF 2.4 also accepts a wrapper per entry.
                        var localized = children(group).stream()
                                .filter(wrapper -> wrapper.getLocalName().equals("LocalisedText"))
                                .flatMap(wrapper -> children(wrapper).stream()).toList();
                        assertEquals(6, localized.size());
                        var codes = new java.util.HashSet<String>();
                        for (var entry : localized) {
                            String lang = children(entry).stream().filter(e -> e.getLocalName().equals("Language"))
                                    .map(org.w3c.dom.Element::getTextContent).findFirst().orElse("null");
                            assertTrue(codes.add(lang));
                            assertEquals("a1.1-" + lang, child(entry, "Text").getTextContent());
                        }
                        assertEquals(java.util.Set.of("null", "de", "fr", "rm", "it", "en"), codes);
                    }
                }
                if (variant.equals("catobj")) assertTrue(xml.contains("Bioproduktion"));
                if (variant.equals("catalog")) assertTrue(xml.contains("REF=\"o1\""));
                if (variant.equals("ext")) assertTrue(xml.contains("REF=\"5880375a-52cd-4b2d-af50-c3a6fc5c5352\""));
            }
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
            if (creator) {
                var valid = Files.readString(dir.resolve("Oid2b.xtf"));
                for (String invalid : List.of(valid.replace("<a REF", "<a BID=\"1832a8d4-45be-4ede-ad85-c63940de272e\" REF"),
                        valid.replace("c34c86ec", "c34c86ed"), valid.replace("c34c86ec-2a75-4a89-a194-f9ebc422f8bc",
                        "a7284ca2-5c41-4479-ba69-66c05bff8fbd"))) {
                    var file = Files.writeString(work.resolve("invalid.xtf"), invalid);
                    run(false, 1, "--import", "--importTid", "--importBid", file.toString());
                    try (var sql = db.connect()) {
                        assertEquals("0", scalar(sql, "SELECT count(*) FROM " + db.table("classdb")));
                        assertEquals("1", scalar(sql, "SELECT count(*) FROM " + db.table("t_ili2db_basket")));
                    }
                }
            }
            run(!creator, 0, "--import", "--importTid", "--importBid",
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
        var siblings = inputs.resolve("XtfHeader/Simple23.ili");
        search = List.of(siblings.getParent().toString());
        for (String model : List.of("SimpleA", "SimpleB", "SimpleB")) {
            run(false, 0, "--schemaimport", "--models", model, "--createBasketCol", "--createTidCol", siblings.toString());
        }
        try (var sql = db.connect()) {
            assertEquals("2", scalar(sql, "SELECT count(*) FROM " + db.table("t_ili2db_classname")));
            assertEquals("1", scalar(sql, "SELECT count(*) FROM " + db.table("t_ili2db_model")));
        }
        for (int version : List.of(23, 24)) {
            var original = inputs.resolve("XtfVersion/Simple" + version + "a.xtf");
            for (boolean creator : List.of(true, false)) {
                db = db.peer("mixed" + sequence);
                search = List.of(inputs.resolve("XtfVersion/repos").toString());
                run(creator, 0, "--import", "--doSchemaImport", "--createTidCol", "--createBasketCol",
                        "--importTid", "--importBid", original.toString());
                try (var sql = db.connect()) {
                    assertEquals("a" + version, scalar(sql, "SELECT attr" + version + " FROM " + db.table("classa1")));
                }
                search = List.of("%ILI_FROM_DB");
                var basket = children(readDataSection(export(!creator, "Simple"), version)).getFirst();
                assertEquals("b1", id(basket, version, "bid"));
                var row = children(basket).getFirst();
                assertEquals("o1", id(row, version, "tid"));
                assertEquals("a" + version, text(row, "attr" + version));
            }
        }
    }

    @Test void geometryHeadersGeoPackage() throws Exception { geometryHeaders(false); }
    @Test void geometryHeadersPostgis() throws Exception { geometryHeaders(true); }

    private void geometryHeaders(boolean pg) throws Exception {
        setup(pg, "headers");
        for (String kind : List.of("MultiLine", "MultiSurface")) {
            String model = kind + "1";
            var dir = inputs.resolve(kind);
            for (boolean original : List.of(true, false)) {
                for (String suffix : kind.equals("MultiLine") ? List.of("a") : List.of("a", "null")) {
                    for (boolean explicit : List.of(false, true)) {
                        db = db.peer("headers" + sequence);
                        search = List.of(dir.toString());
                        run(original, 0, "--schemaimport", "--models", model, "--createTidCol", "--createBasketCol",
                                "--defaultSrsCode", "2056", dir.resolve(model + ".ili").toString());
                        search = List.of("%ILI_FROM_DB");
                        var file = dir.resolve(model + suffix + ".xtf");
                        var args = new ArrayList<>(List.of("--import", "--importTid", "--importBid"));
                        if (explicit) args.addAll(List.of("--models", model));
                        if (original && explicit && suffix.equals("a")) {
                            var bad = Files.writeString(work.resolve("wrong.xtf"), Files.readString(file)
                                    .replace("</DATASECTION>", "<Unknown.Topic BID=\"bad\"/></DATASECTION>"));
                            run(false, 1, "--import", "--models", model, "--importTid", "--importBid", bad.toString());
                            try (var sql = db.connect()) {
                                assertEquals("0", scalar(sql, "SELECT count(*) FROM " + db.table("classa1")));
                            }
                        }
                        args.add(file.toString());
                        run(!original, 0, args.toArray(String[]::new));
                        try (var sql = db.connect()) {
                            assertEquals(suffix.equals("null") ? "0" : "1",
                                    scalar(sql, "SELECT count(geom) FROM " + db.table("classa1")));
                        }
                        StrokeFixtures.assertGeometryColumn(db, "classa1", "geom",
                                kind.equals("MultiLine") ? "MULTICURVE" : "MULTISURFACE", 21781);
                        StrokeFixtures.assertGeometryColumn(db, pg ? "classa1" : "classa1_point", "apoint", "POINT", 21781);
                        for (boolean reader : List.of(true, false)) {
                            var out = export(reader, model);
                            assertEquals(coordinates(file), coordinates(out));
                            assertEquals("o1", id(children(children(readDataSection(out, 23)).getFirst()).getFirst(), 23, "tid"));
                        }
                    }
                }
            }
        }
    }

    private static List<List<Double>> coordinates(Path file) throws Exception {
        var data = readDataSection(file, 23);
        var result = new ArrayList<List<Double>>();
        var points = data.getElementsByTagNameNS("*", "COORD");
        for (int i = 0; i < points.getLength(); i++) {
            var point = (org.w3c.dom.Element) points.item(i);
            result.add(List.of(Double.parseDouble(text(point, "C1")), Double.parseDouble(text(point, "C2"))));
        }
        return result;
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
                run(!creator, 0, "--import", "--importBid", "--importTid",
                        "--dataset", "survey", fixture.survey.toString());
                run(!creator, 0, "--validate", "--models", fixture.model);
                fixture.assertStoredReferences(db, false, "survey", "survey");
                var out = work.resolve("catalog" + sequence + ".xtf");
                run(creator, 0, "--export", "--dataset", "survey", "--exportTid", out.toString());
                fixture.assertSurvey(out, "survey", "material-a");
            }
        }
    }
}
