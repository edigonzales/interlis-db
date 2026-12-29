package guru.interlis.db;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;

import static guru.interlis.db.DbTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;

/** Schema operations on populated databases, including return to the other distribution. */
final class SchemaExchangeDistributionInteropTest {
    private static final PostgisTestServer SERVER = new PostgisTestServer();
    @AfterAll static void close() { SERVER.close(); }

    @TempDir Path work;
    private TestDatabase db;
    private String name;
    private int sequence;

    private void setup(boolean pg, String scope, String... files) throws Exception {
        db = new TestDatabase(work, pg ? SERVER.container() : null, scope, scope);
        name = (pg ? "ili2pg" : "ili2gpkg") + "-" + System.getProperty("ili2db.reference.version");
        for (var dist : List.of("reference", "replacement")) DistributionInteropTest.unpack(work, name, dist);
        for (var file : files) {
            String prefix = file.startsWith("Places.") ? "/" : "/ili2db-5.5.2/";
            try (var input = getClass().getResourceAsStream(prefix + file)) {
                Files.copy(java.util.Objects.requireNonNull(input, file), work.resolve(file));
            }
        }
    }

    private String run(boolean original, int expected, String... args) throws Exception {
        var dist = original ? "reference" : "replacement";
        var command = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-XX:TieredStopAtLevel=1", "--enable-native-access=ALL-UNNAMED", "-Duser.home=" + work,
                "-jar", dist + "/" + name + ".jar", "--modeldir", ".;%ILI_FROM_DB"));
        command.addAll(db.referenceOptions());
        command.addAll(List.of(args));
        var log = work.resolve(++sequence + ".log");
        int code = SchemaReplayTest.launch(work, log, command);
        var text = logText(log, db.password);
        assertEquals(expected, code, () -> dist + " " + List.of(args) + " " + text);
        return text;
    }

    private DbSchemaCatalog catalog() throws Exception {
        try (var sql = db.connect()) { return DbSchemaCatalog.physical(sql, db.postgis(), db.schema()); }
    }

    private String bern() throws Exception {
        try (var sql = db.connect()) {
            return scalar(sql, "SELECT t_id FROM " + db.table("site") + " WHERE label='Bern'");
        }
    }

    @Test void extendGeoPackage() throws Exception { extend(false); }
    @Test void extendPostgis() throws Exception { extend(true); }
    private void extend(boolean pg) throws Exception {
        setup(pg, "extend", "Places.ili", "Places.xtf", "Simple23.ili", "Simple23a.xtf");
        // Unmanaged targets must not be adopted.
        try (var sql = db.connect()) {
            if (pg) execute(sql, "CREATE SCHEMA " + db.schema());
            else execute(sql, "PRAGMA application_id=0x47504B47");
            execute(sql, "CREATE TABLE " + db.table("foreign_data") + " (n INTEGER)");
            execute(sql, "INSERT INTO " + db.table("foreign_data") + " VALUES (9)");
        }
        run(false, 1, "--schemaimport", "Simple23.ili");
        try (var sql = db.connect()) {
            assertEquals("9", scalar(sql, "SELECT n FROM " + db.table("foreign_data")));
            assertThrows(java.sql.SQLException.class, () -> scalar(sql, "SELECT count(*) FROM " + db.table("t_ili2db_model")));
        }

        var places = work.resolve("Places.ili");
        var source = Files.readString(places);
        Files.writeString(work.resolve("bad.xtf"), Files.readString(work.resolve("Simple23a.xtf"))
                .replace("</DATASECTION>", "<bad></DATASECTION>"));
        for (boolean original : List.of(true, false)) {
            for (boolean combined : List.of(false, true)) {
                db = db.peer("job" + original + combined);
                run(original, 0, "--schemaimport", "--defaultSrsCode", "2056", "Places.ili");
                run(original, 0, "--import", "--models", "Places", "Places.xtf");
                var id = bern();
                var before = catalog();
                run(!original, 0, "--schemaimport", "--defaultSrsCode", "2056", "Places.ili");
                if (original) {
                    before.assertSameAs(catalog());
                    Files.writeString(places, source.replace("TEXT*32", "TEXT*33"));
                    assertTrue(run(false, 1, "--schemaimport", "Places.ili").contains("source differs"));
                    Files.writeString(places, source);
                    assertTrue(run(false, 1, "--schemaimport", "--defaultSrsCode", "21781", "Simple23.ili")
                            .contains("SETTINGS"));
                    run(false, 1, "--import", "--doSchemaImport", "--models", "Simple23", "--defaultSrsCode", "2056", "bad.xtf");
                    before.assertSameAs(catalog());
                    assertEquals(id, bern());
                }
                if (combined) {
                    run(!original, 0, "--import", "--doSchemaImport", "--models", "Simple23", "--defaultSrsCode",
                            "2056", "Simple23a.xtf");
                } else {
                    run(!original, 0, "--schemaimport", "--defaultSrsCode", "2056", "Simple23.ili");
                    run(original, 0, "--import", "--models", "Simple23", "Simple23a.xtf");
                }
                assertEquals(id, bern());
                try (var sql = db.connect()) {
                    assertEquals("gugus", scalar(sql, "SELECT attr1 FROM " + db.table("classa1")));
                }
                for (var model : List.of("Places", "Simple23")) {
                    String out = "out" + sequence + ".xtf";
                    run(original, 0, "--export", "--models", model, out);
                    assertTrue(Files.readString(work.resolve(out)).contains(model.equals("Places") ? "Bern" : "gugus"));
                }
            }
        }
    }

    @Test void combined24GeoPackage() throws Exception { combined24(false); }
    @Test void combined24Postgis() throws Exception { combined24(true); }

    private void combined24(boolean pg) throws Exception {
        setup(pg, "addition");
        var fixture = new ProfileFixtures(work, 24);
        fixture.source("Base24", "CLASS Record = Name : TEXT*10; END Record;");
        fixture.source("Addition24", "CLASS Reading = Amount : MANDATORY 0 .. 100; END Reading;");
        fixture.data("Addition24", "reading", fixture.object("Addition24", "Reading", "t1", "<Amount>42</Amount>"));
        run(true, 0, "--schemaimport", "--createTidCol", "--createBasketCol", "Base24.ili");
        run(false, 0, "--import", "--doSchemaImport", "--models", "Base24;Addition24",
                "--importTid", "--importBid", "reading.xtf");
        run(true, 0, "--export", "--exportTid", "--models", "Addition24", "back.xtf");
        String out = Files.readString(work.resolve("back.xtf"));
        for (var token : List.of("reading-basket", "t1", ">42<")) assertTrue(out.contains(token), out);
    }

    @Test void mappingGeoPackage() throws Exception { mapping(false); }
    @Test void mappingPostgis() throws Exception { mapping(true); }

    private void mapping(boolean pg) throws Exception {
        setup(pg, "mapping", "AssocNtoN_Extended.ili", "AssocNtoN_Extended.xtf", "Enum23b.ili", "Enum23b.xtf",
                "EnumOk.ili", "EnumOka.xtf", "UniqueIndex24.ili", "UniqueIndex24.xtf");
        for (boolean original : List.of(true, false)) {
            db = db.peer("link" + original);
            run(original, 0, "--schemaimport", "--models", "AssocNtoN_Extended", "--noSmartMapping", "--sqlEnableNull",
                    "--defaultSrsAuth", "EPSG", "--defaultSrsCode", "2056", "--createTidCol", "--createBasketCol",
                    "AssocNtoN_Extended.ili");
            run(!original, 0, "--import", "--importTid", "--importBid", "AssocNtoN_Extended.xtf");
            try (var sql = db.connect()) {
                String sub = "asscntn_xtndedextendedkonst_gebaeude_besitzerin";
                var join = " FROM " + db.table("gebaeude_besitzerin") + " l JOIN " + db.table("gebaeude")
                        + " g ON g.t_id=l.gebaeude JOIN " + db.table("besitzerin") + " p ON p.t_id=l.besitzerin";
                assertEquals("p1", scalar(sql, "SELECT p.t_ili_tid" + join
                        + " WHERE g.t_ili_tid='g1' AND l.t_type='gebaeude_besitzerin'"));
                assertEquals("p2", scalar(sql, "SELECT p.t_ili_tid" + join + " JOIN " + db.table(sub)
                        + " s ON s.t_id=l.t_id AND s.t_basket=l.t_basket WHERE g.t_ili_tid='g2' AND l.t_type='" + sub + "'"));
            }
            for (boolean reader : List.of(true, false)) {
                String out = "link" + sequence + ".xtf";
                run(reader, 0, "--export", "--models", "AssocNtoN_Extended", "--exportTid", out);
                var data = readDataSection(work.resolve(out), 23);
                var topic = "AssocNtoN_Extended.ExtendedKonst";
                var link = child(child(data, topic), topic + ".Gebaeude_BesitzerIn");
                assertEquals("g2", child(link, "Gebaeude").getAttribute("REF"));
                assertEquals("p2", child(link, "BesitzerIn").getAttribute("REF"));
            }

            db = db.peer("enums" + original);
            run(original, 0, "--schemaimport", "--noSmartMapping", "--sqlColsAsText", "--createEnumTabs", "Enum23b.ili");
            run(!original, 0, "--import", "--models", "Enum23b", "Enum23b.xtf");
            try (var sql = db.connect()) {
                assertEquals("Test2.Test2a", scalar(sql, "SELECT a.attr1b FROM " + db.table("classa1")
                        + " a JOIN " + db.table("enum1b") + " e ON a.attr1b=e.ilicode WHERE a.t_type='classa2'"));
            }
            String out = "enum" + sequence + ".xtf";
            run(original, 0, "--export", "--models", "Enum23b", out);
            assertTrue(Files.readString(work.resolve(out)).contains("Test2.Test2a"));

            db = db.peer("translation" + original);
            run(original, 0, "--schemaimport", "--models", "EnumOkA;EnumOkB", "--noSmartMapping", "--createFk",
                    "--createTidCol", "--createBasketCol", "--createMetaInfo", "EnumOk.ili");
            translated(original);
            if (!original) {
                try (var sql = db.connect()) {
                    // A physical table without the corresponding inheritance entry is not a reservation.
                    execute(sql, "CREATE TABLE " + db.table("struct2") + " (t_id BIGINT PRIMARY KEY)");
                }
                var dest = work.resolve("protected.xtf");
                Files.writeString(dest, "keep");
                assertTrue(run(false, 1, "--export", "--models", "EnumOkA;EnumOkB", "protected.xtf")
                        .contains("INHERITANCE"));
                assertEquals("keep", Files.readString(dest));
            }
            db = db.peer("unique" + original);
            uniqueIndexes(original);
            run(!original, 0, "--import", "--models", "UniqueIndex24", "--importTid", "--importBid", "UniqueIndex24.xtf");
            try (var sql = db.connect()) {
                var table = db.table("classc");
                for (var epsg : List.of("2056", "21781")) {
                    assertEquals("1", scalar(sql, "SELECT count(attr2_" + epsg + ") FROM " + table));
                    assertThrows(java.sql.SQLException.class, () -> execute(sql, "INSERT INTO " + table
                            + " (t_id,t_basket,attr1,attr2_" + epsg + ") SELECT t_id+100,t_basket,attr1,attr2_" + epsg
                            + " FROM " + table + " WHERE attr2_" + epsg + " IS NOT NULL"));
                }
                assertEquals("2", scalar(sql, "SELECT count(*) FROM " + table));
            }
            var geo = "geo" + sequence + ".xtf";
            run(original, 0, "--export", "--models", "UniqueIndex24", "--exportTid", geo);
            var xml = Files.readString(work.resolve(geo));
            for (var marker : List.of("o95", "o03", "Coord2_LV95", "Coord2_LV03", "2600000", "600000")) {
                assertTrue(xml.contains(marker), xml);
            }
        }
    }

    private void translated(boolean original) throws Exception {
        run(original, 0, "--import", "--models", "EnumOkA;EnumOkB", "--importTid", "--importBid", "EnumOka.xtf");
        for (boolean reader : List.of(true, false)) {
            String out = "translated" + sequence + ".xtf";
            run(reader, 0, "--export", "--models", "EnumOkA;EnumOkB", "--exportTid", out);
            var data = readDataSection(work.resolve(out), 23);
            var basket = child(data, "EnumOkA.TopicA");
            assertEquals("EnumOkA.Test1", basket.getAttribute("BID"));
            var obj = children(basket).stream().filter(o -> "o2".equals(o.getAttribute("TID"))).findFirst().orElseThrow();
            assertEquals("a3.a32", child(child(child(obj, "attrA2"), "Basis.Struct"), "attrA2").getTextContent());
            var models = child(child(data.getOwnerDocument().getDocumentElement(), "HEADERSECTION"), "MODELS");
            assertEquals(List.of("EnumOkA", "EnumOkB"), children(models).stream().map(m -> m.getAttribute("NAME")).toList());
        }
    }

    private void uniqueIndexes(boolean original, String... extra) throws Exception {
        var args = new ArrayList<>(List.of("--schemaimport", "--models", "UniqueIndex24", "--noSmartMapping",
                "--createFk", "--createTidCol", "--createBasketCol", "--createUnique", "--defaultSrsAuth", "EPSG",
                "--defaultSrsCode", "21781", "--multiSrs"));
        if (!db.postgis()) args.add("--gpkgMultiGeomPerTable");
        args.addAll(List.of(extra));
        args.add("UniqueIndex24.ili");
        run(original, 0, args.toArray(String[]::new));
        try (var sql = db.connect()) {
            for (var table : List.of("classa", "classb", "classc")) {
                var keys = new HashMap<String, Set<String>>();
                try (var idx = sql.getMetaData().getIndexInfo(null, db.postgis() ? db.schema() : null, table, true, false)) {
                    while (idx.next()) {
                        var col = idx.getString("COLUMN_NAME");
                        if (col != null && !col.equalsIgnoreCase("t_id")) keys.computeIfAbsent(idx.getString("INDEX_NAME"),
                                ignored -> new HashSet<>()).add(col);
                    }
                }
                String lv95 = db.postgis() ? "st_asbinary(attr2_2056)" : "attr2_2056";
                String lv03 = db.postgis() ? "st_asbinary(attr2_21781)" : "attr2_21781";
                var expected = switch (table) {
                    case "classa" -> Set.of(Set.of("attr1"));
                    case "classb" -> Set.of(Set.of(lv95), Set.of(lv03));
                    default -> Set.of(Set.of("attr1", lv95), Set.of("attr1", lv03));
                };
                assertEquals(expected, Set.copyOf(keys.values()), table);
            }
        }
    }

    @Test void profileGeoPackage() throws Exception { profile(false); }
    @Test void profilePostgis() throws Exception { profile(true); }

    private void profile(boolean pg) throws Exception {
        var series = List.of("AssocNtoN_Extended", "MultiCrs24", "Dataset2", "BagOfTopicInheritance", "ExtRef23",
                "BidDomain23", "ClassesInTopics23", "Bid5", "Oid2", "UniqueIndex24");
        setup(pg, "series", series.stream().map(file -> file + ".ili").toArray(String[]::new));
        for (String file : series) {
            var model = file.equals("BagOfTopicInheritance") ? "Model" : file;
            var args = new ArrayList<>(List.of("--schemaimport", "--models", model, "--noSmartMapping", "--sqlEnableNull",
                    "--defaultSrsAuth", "EPSG", "--defaultSrsCode", "2056", "--createTidCol", "--createBasketCol"));
            if (file.equals("MultiCrs24") || file.equals("UniqueIndex24")) args.add("--multiSrs");
            args.add(file + ".ili");
            for (boolean original : List.of(true, false)) {
                db = db.peer("extra" + sequence);
                run(original, 0, args.toArray(String[]::new));
                try (var sql = db.connect()) {
                    assertNotEquals("0", scalar(sql, "SELECT count(*) FROM " + db.table("t_ili2db_model")
                            + " WHERE modelname LIKE '%" + model + "%'"));
                    var classes = scalar(sql, "SELECT count(*) FROM " + db.table("t_ili2db_classname")
                            + " WHERE iliname LIKE '" + model + ".%'");
                    assertEquals(file.equals("BidDomain23"), "0".equals(classes), model);
                }
            }
        }
    }

    @Test void namingGeoPackage() throws Exception { naming(false); }
    @Test void namingPostgis() throws Exception { naming(true); }

    private void naming(boolean pg) throws Exception {
        setup(pg, "naming", "Simple23.ili", "Simple23a.xtf", "UniqueIndex24.ili", "EnumOk.ili", "EnumOka.xtf",
                "LongNames.ili", "LongNames.toml");
        var expected = new HashMap<String, Set<List<String>>>();
        for (boolean original : List.of(true, false)) {
            db = db.peer("plain" + original);
            run(original, 0, "--schemaimport", "--models", "Simple23", "--disableNameOptimization", "Simple23.ili");
            compareNames(expected, "plain", original);
            run(!original, 0, "--import", "--models", "Simple23", "Simple23a.xtf");
            try (var sql = db.connect()) {
                assertEquals("gugus", scalar(sql, "SELECT attr1 FROM " + db.table("simple23testa_classa1")));
            }
            run(true, 0, "--export", "--models", "Simple23", "plain" + sequence + ".xtf");

            db = db.peer("limited" + original);
            uniqueIndexes(original, "--maxNameLength", "20");
            compareNames(expected, "limited", original);

            db = db.peer("custom" + original);
            run(original, 0, "--schemaimport", "--disableNameOptimization", "--maxNameLength", "20",
                    "--createMetaInfo", "--createNlsTab", "--iliMetaAttrs", "LongNames.toml", "LongNames.ili");
            compareNames(expected, "custom", original);
            try (var sql = db.connect()) {
                assertEquals("0", scalar(sql, "SELECT count(*) FROM " + db.table("loesdata_longtbtnmes")
                        + " WHERE characteristicvalone = characteristicvaltwo OR aname IS NULL"));
                var nls = db.table("t_ili2db_nls");
                assertEquals("Inline", scalar(sql, "SELECT label FROM " + nls + " WHERE ilielement='LongNames.Data.LongAttributeNames'"));
                assertEquals("Name des Hauses", scalar(sql, "SELECT label FROM " + nls + " WHERE ilielement LIKE '%.Name'"));
            }
            run(false, 0, "--schemaimport", "Simple23.ili");
            try (var sql = db.connect()) {
                assertEquals("1", scalar(sql, "SELECT count(*) FROM " + db.table("t_ili2db_nls") + " WHERE ilielement='Simple23'"));
                assertEquals("0", scalar(sql, "SELECT count(*) FROM " + db.table("si23testa_classa1")));
            }
            var prior = catalog();
            assertTrue(run(false, 1, "--schemaimport", "--maxNameLength", "40", "Simple23.ili").contains("conflicts"));
            assertEquals(prior, catalog());
        }
    }

    @Test void languageGeoPackage() throws Exception { languages(false); }
    @Test void languagePostgis() throws Exception { languages(true); }

    private void languages(boolean pg) throws Exception {
        setup(pg, "languages", "EnumOk.ili", "EnumOka.xtf", "UseStruct23.ili");
        var expected = new HashMap<String, Set<List<String>>>();
        List<List<String>> labels = null;
        List<List<String>> meta = null;
        for (var lang : List.of("de;it", "fr;de", "")) {
            for (boolean original : List.of(true, false)) {
                db = db.peer("language" + sequence);
                var args = new ArrayList<>(List.of("--schemaimport", "--models", lang.isEmpty() ? "EnumOkA;EnumOkB"
                        : "BasisC;TranslatedBasisB;EnumOkX;EnumOkA;EnumOkB", "--noSmartMapping", "--createFk",
                        "--createTidCol", "--createBasketCol"));
                args.addAll(lang.isEmpty() ? List.of("--createNlsTab", "--createMetaInfo") : List.of("--nameLang", lang));
                args.add("EnumOk.ili");
                run(original, 0, args.toArray(String[]::new));
                compareNames(expected, lang, original);
                if (lang.isEmpty()) {
                    try (var sql = db.connect()) {
                        var rows = DbSchemaCatalog.orderedRows(sql, "SELECT ilielement, lang, uivariant, label, mnemonic, tooltip, descr, symbol FROM "
                                + db.table("t_ili2db_nls") + " ORDER BY ilielement, lang, uivariant");
                        assertEquals(125, rows.size());
                        var metadata = DbSchemaCatalog.orderedRows(sql, "SELECT ilielement, attr_name, attr_value FROM "
                                + db.table("t_ili2db_meta_attrs") + " ORDER BY ilielement, attr_name, attr_value");
                        if (original) { labels = rows; meta = metadata; }
                        else { assertEquals(labels, rows); assertEquals(meta, metadata); }
                    }
                    // The new owner would require a new column on an existing root structure.
                    var prior = catalog();
                    assertTrue(run(false, 1, "--schemaimport", "--models", "UseStruct23", "UseStruct23.ili")
                            .contains("structure owner column"));
                    assertEquals(prior, catalog());
                }
                if (lang.equals("fr;de")) {
                    try (var sql = db.connect()) {
                        assertEquals("0", scalar(sql, "SELECT count(*) FROM " + db.table("classb") + " WHERE attrb IS NULL"));
                    }
                    continue;
                }
                translated(!original);
                String suffix = lang.isEmpty() ? "x" : "a";
                String link = "n_n" + suffix;
                try (var sql = db.connect()) {
                    assertEquals("o1", scalar(sql, "SELECT a.t_ili_tid FROM " + db.table(link) + " l JOIN "
                            + db.table("class" + suffix) + " a ON a.t_id=l." + link + "_" + suffix + " JOIN "
                            + db.table("class" + suffix + "2") + " b ON b.t_id=l." + link + "_" + suffix
                            + "2 WHERE b.t_ili_tid='o3'"));
                }
            }
        }
    }

    private void compareNames(HashMap<String, Set<List<String>>> expected, String scope, boolean original) throws Exception {
        var relations = catalog().relations();
        for (var name : List.of("classname", "attrname", "settings", "unique keys", "primary keys", "inheritance", "trafo")) {
            var key = scope + "/" + name;
            if (original) expected.put(key, relations.get(name));
            else assertEquals(expected.get(key), relations.get(name), key);
        }
        // Compare FK endpoints on every mapped column independently of vendor-generated constraint names.
        var keys = new HashSet<List<String>>();
        try (var sql = db.connect()) {
            for (var row : relations.get("attrname")) {
                if (row.get(3) == null) continue;
                var owner = row.get(2);
                try (var fks = sql.getMetaData().getImportedKeys(null, db.postgis() ? db.schema() : null, owner)) {
                    while (fks.next()) {
                        if (row.get(1).equalsIgnoreCase(fks.getString("FKCOLUMN_NAME"))) {
                            keys.add(List.of(owner, row.get(1), fks.getString("PKTABLE_NAME"), java.util.Objects.toString(fks.getString("PKCOLUMN_NAME"), "T_Id")));
                        }
                    }
                }
            }
        }
        if (scope.isEmpty() || scope.contains(";")) assertEquals(5, keys.size());
        if (original) expected.put(scope + "/keys", keys);
        else assertEquals(expected.get(scope + "/keys"), keys);
    }
}
