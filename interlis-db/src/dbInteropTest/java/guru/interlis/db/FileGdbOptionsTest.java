package guru.interlis.db;

import static guru.interlis.db.DbTestSupport.*;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.*;
import java.util.*;

/** Exercise option effects after reopening the database, including deliberate failures. */
@EnabledIfSystemProperty(named = "filegdb", matches = "true")
final class FileGdbOptionsTest {
    @TempDir Path work;

    @Test
    void sharedOptions() throws Exception {
        var help = new StringBuilder();
        for (String command : List.of("schemaimport", "import", "export", "validate", "update", "replace",
                "delete", "export-job-profile", "version")) {
            var process = InstalledTool.product(work, "filegdb",
                    new FixtureArguments.Invocation(List.of("help", command), null)).redirectErrorStream(true).start();
            help.append(new String(process.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
            assertEquals(0, process.waitFor(), command);
        }
        var forms = Files.readAllLines(Path.of(System.getProperty("interlis.db.inventory", "../docs/development/cli-migration.csv"))).stream()
                .skip(1).map(line -> line.split(",", 5)).filter(row -> row[2].contains("F")).toList();
        assertEquals(105, forms.size());
        for (var form : forms) {
            var option = form[3].split("[ =]")[0];
            if (option.startsWith("--")) assertTrue(help.toString().contains(option), form[0] + " " + option);
        }
        for (String flag : List.of("--gpkg-multi-geom-per-table", "--setup-pg-extensions", "--db-schema",
                "--db-host", "--db-port", "--db-name", "--db-user", "--db-url")) {
            var args = new ArrayList<>(List.of("schemaimport", "--backend", "filegdb", "--db-file", "empty.gdb", flag));
            if (flag.startsWith("--db-")) args.add("target");
            args.add("model.ili");
            var process = InstalledTool.product(work, "filegdb", new FixtureArguments.Invocation(args, null))
                    .directory(work.toFile()).redirectErrorStream(true).start();
            var error = new String(process.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            assertEquals(2, process.waitFor(), error);
            assertTrue(error.contains("unsupported for this backend") || error.contains("Unexpected " + flag), error);
            assertFalse(Files.exists(work.resolve("empty.gdb")));
        }
        for (String flag :
                List.of(
                        "--dbpwd",
                        "--gui",
                        "--ver3-translation",
                        "--ILIGML20",
                        "--skipPolygonBuilding",
                        "--keepAreaRef",
                        "--plugins",
                        "--translation",
                        "--export3")) {
            var data = work.resolve("empty.gdb");
            var invocation = new FixtureArguments.Invocation(List.of("schemaimport", "--backend", "filegdb",
                    "--db-file", data.toString(), flag, "model.ili"), null);
            var process = InstalledTool.product(work, "filegdb", invocation).redirectErrorStream(true).start();
            var error = new String(process.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            assertEquals(2, process.waitFor(), flag + " " + error);
            assertTrue(error.contains("Unsupported option"), error);
            assertFalse(Files.exists(data));
        }
    }

    @Test
    void crs23() throws Exception {
        var j = new FileGdbJob(work, "MultiCrs23.ili", "MultiCrs23.xtf");
        j.run(
                0,
                "--schemaimport",
                "--models",
                "MultiCrs23_LV95",
                "--multiSrs",
                "--noSmartMapping",
                "--defaultSrsCode",
                "2056",
                "--sqlEnableNull",
                "--createTidCol",
                "--createBasketCol",
                "--altSrsModel",
                "MultiCrs23_LV95=MultiCrs23_LV03",
                "MultiCrs23.ili");
        j.run(0, "--import", "--importTid", "--importBid", "MultiCrs23.xtf");
        j.run(
                0,
                "--export",
                "--exportTid",
                "--models",
                "MultiCrs23_LV95;MultiCrs23_LV03",
                "--baskets",
                "MultiCrs23_LV03.TestA",
                "--exportCrsModels",
                "MultiCrs23_LV03",
                "crs.xtf");
        String out = Files.readString(work.resolve("crs.xtf"));
        for (var value : List.of("MultiCrs23_LV03.TestA", "460002", "45002"))
            assertTrue(out.contains(value), out);
        j.run(
                1,
                "--export",
                "--models",
                "MultiCrs23_LV95",
                "--exportCrsModels",
                "MultiCrs23_LV03",
                "crs.xtf");
        assertEquals(out, Files.readString(work.resolve("crs.xtf")));
    }

    @Test
    void crs24() throws Exception {
        var j = new FileGdbJob(work, "MultiCrs24.ili", "MultiCrs24.xtf");
        j.run(
                0,
                "--schemaimport",
                "--models",
                "MultiCrs24",
                "--multiSrs",
                "--noSmartMapping",
                "--defaultSrsCode",
                "2056",
                "--sqlEnableNull",
                "--createTidCol",
                "--createBasketCol",
                "MultiCrs24.ili");
        j.run(0, "--import", "--importTid", "--importBid", "MultiCrs24.xtf");
        String domains = "MultiCrs24.Coord=MultiCrs24.Coord_LV95";
        assertEquals(domains, j.scalar("SELECT domains FROM t_ili2db_basket WHERE t_ili_tid='3'"));
        j.run(
                0,
                "--export",
                "--exportTid",
                "--models",
                "MultiCrs24",
                "--baskets",
                "3",
                "--domains",
                domains,
                "out.xtf");
        var xml = Files.readString(work.resolve("out.xtf"));
        for (var value : List.of(domains, "2460001", "1045001"))
            assertTrue(xml.contains(value), xml);
        j.run(
                1,
                "--export",
                "--models",
                "MultiCrs24",
                "--baskets",
                "3",
                "--domains",
                domains.replace("95", "03"),
                "out.xtf");
        assertEquals(xml, Files.readString(work.resolve("out.xtf")));
    }

    @Test
    void crsDefault() throws Exception {
        var j = new FileGdbJob(work, "CrsCoord23.ili", "CrsCoord23a.xtf");
        j.run(
                0,
                "--schemaimport",
                "--models",
                "CrsCoord23",
                "--multiSrs",
                "--noSmartMapping",
                "--oneGeomPerTable",
                "--defaultSrsAuth",
                "EPSG",
                "--defaultSrsCode",
                "2056",
                "--sqlEnableNull",
                "--createTidCol",
                "--createBasketCol",
                "--modelSrsCode",
                "CrsCoord23=4326",
                "CrsCoord23.ili");
        j.run(0, "--import", "--importTid", "--importBid", "CrsCoord23a.xtf");
        j.run(0, "--export", "--exportTid", "--models", "CrsCoord23", "out.xtf");
        String out = Files.readString(work.resolve("out.xtf"));
        for (String value : List.of("460001", "2460003", "attrWGS84"))
            assertTrue(out.contains(value), out);
        assertEquals(
                "1",
                j.scalar(
                        "SELECT count(*) FROM t_ili2db_attrname WHERE"
                            + " lower(sqlname)='attrwgs84_4326'"));
    }

    @Test
    void repository() throws Exception {
        var j = new FileGdbJob(work, "Assoc1.ili");
        j.search = "http://repository.invalid/repo/";
        RepositoryProxyFixture.verify(
                work,
                port ->
                        j.run(
                                0,
                                "--schemaimport",
                                "--proxy",
                                "127.0.0.1",
                                "--proxyPort",
                                port,
                                "--models",
                                "Assoc1"));
        assertEquals(
                "fixture.ili",
                j.scalar("SELECT filename FROM t_ili2db_model WHERE modelname LIKE 'Assoc1%'"));
    }

    @Test
    void language() throws Exception {
        var j = new FileGdbJob(work, "EnumOk.ili", "EnumOka.xtf");
        var log =
                j.run(
                        0,
                        "--schemaimport",
                        "--models",
                        "BasisC;TranslatedBasisB;EnumOkX;EnumOkA;EnumOkB",
                        "--noSmartMapping",
                        "--createFk",
                        "--createTidCol",
                        "--createBasketCol",
                        "--nameLang",
                        "de;it",
                        "--ver4-translation",
                        "EnumOk.ili");
        assertTrue(log.contains("...schemaimport done"), log);
        j.run(
                0,
                "--import",
                "--models",
                "EnumOkA;EnumOkB",
                "--importTid",
                "--importBid",
                "EnumOka.xtf");
        assertEquals(
                "o1",
                j.scalar(
                        "SELECT a.t_ili_tid FROM n_na l JOIN classa a ON a.t_id=l.n_na_a"
                                + " JOIN classa2 b ON b.t_id=l.n_na_a2 WHERE b.t_ili_tid='o3'"));
        j.run(0, "--export", "--models", "EnumOkA;EnumOkB", "--exportTid", "translated.xtf");
        var basket = child(readDataSection(work.resolve("translated.xtf"), 23), "EnumOkA.TopicA");
        assertEquals("EnumOkA.Test1", basket.getAttribute("BID"));
        var obj =
                children(basket).stream()
                        .filter(o -> "o2".equals(o.getAttribute("TID")))
                        .findFirst()
                        .orElseThrow();
        assertEquals(
                "a3.a32",
                child(child(child(obj, "attrA2"), "Basis.Struct"), "attrA2").getTextContent());
    }

    @Test
    void metadata() throws Exception {
        var j = new FileGdbJob(work, "LongNames.ili", "LongNames.toml", "Simple23.ili");
        j.run(
                0,
                "--schemaimport",
                "--disableNameOptimization",
                "--maxNameLength",
                "20",
                "--createMetaInfo",
                "--createNlsTab",
                "--iliMetaAttrs",
                "LongNames.toml",
                "LongNames.ili");
        assertEquals(
                "Inline",
                j.scalar(
                        "SELECT label FROM t_ili2db_nls WHERE"
                            + " ilielement='LongNames.Data.LongAttributeNames'"));
        assertEquals(
                "Name des Hauses",
                j.scalar("SELECT label FROM t_ili2db_nls WHERE ilielement LIKE '%.Name'"));
        j.run(0, "--schemaimport", "Simple23.ili");
        assertEquals(
                "1", j.scalar("SELECT count(*) FROM t_ili2db_nls WHERE ilielement='Simple23'"));
        assertEquals("0", j.scalar("SELECT count(*) FROM si23testa_classa1"));
    }

    @Test
    void references() throws Exception {
        var j = new FileGdbJob(work, "Update.ili", "UpdateWithRef.xtf");
        var links = Files.readString(work.resolve("UpdateWithRef.xtf"));
        Files.writeString(
                work.resolve("missing.xtf"), links.replace("REF=\"oid_A1_4\"", "REF=\"absent\""));
        Files.writeString(work.resolve("duplicate.xtf"), links.replace("oid_A1_1", "oid_A1_4"));
        j.run(0, "--schemaimport", "--models", "Update", "Update.ili");
        for (String file : List.of("missing.xtf", "duplicate.xtf")) {
            j.run(1, "--import", "--models", "Update", "--skipReferenceErrors", file);
            assertEquals("0", j.scalar("SELECT count(*) FROM classa1"));
        }
        assertTrue(
                j.run(
                                0,
                                "--import",
                                "--models",
                                "Update",
                                "--skipReferenceErrors",
                                "UpdateWithRef.xtf")
                        .contains("...import done"));
        assertEquals(
                "FIRAFORE",
                j.scalar(
                        "SELECT a.attra1 FROM classa2 b JOIN classa1 a ON a.t_id=b.classa1 WHERE"
                            + " b.attra2='MENSIDAN'"));
    }

    @Test
    void boundaries() throws Exception {
        for (var flag :
                List.of(
                        "--disableBoundaryRecoding",
                        "--skipPolygonBuildingErrors",
                        "--skipGeometryErrors")) {
            var j =
                    new FileGdbJob(
                            work.resolve(flag), "MultiSurfaceArea24.ili", "MultiSurfaceArea24.xtf");
            var original = Files.readString(j.work.resolve("MultiSurfaceArea24.xtf"));
            Files.writeString(
                    j.work.resolve("cross.xtf"), original.replace("70000.666", "70000.777"));
            j.run(
                    0,
                    "--schemaimport",
                    "--models",
                    "MultiSurfaceArea24",
                    "--sqlEnableNull",
                    "--createTidCol",
                    "--createBasketCol",
                    "MultiSurfaceArea24.ili");
            if (flag.equals("--disableBoundaryRecoding")) {
                j.run(1, "--import", flag, "cross.xtf");
                assertEquals("0", j.scalar("SELECT count(*) FROM classa1"));
                j.run(0, "--import", flag, "--importTid", "--importBid", "MultiSurfaceArea24.xtf");
                j.run(0, "--export", "--models", "MultiSurfaceArea24", "--exportTid", "out.xtf");
                assertEquals(
                        BoundaryDistributionInteropTest.coordinates(original),
                        BoundaryDistributionInteropTest.coordinates(
                                Files.readString(j.work.resolve("out.xtf"))));
            } else {
                j.run(1, "--import", flag, "--forceTypeValidation", "cross.xtf");
                j.run(0, "--import", flag, "cross.xtf");
                j.run(1, "--validate", "--models", "MultiSurfaceArea24");
            }
        }
    }

    @Test
    void externalText() throws Exception {
        for (int version : List.of(23, 24)) {
            var j = new FileGdbJob(work.resolve("external" + version));
            var f = new ExternalTextReferenceFixture(j.work, version);
            j.run(
                    0,
                    "--schemaimport",
                    "--noSmartMapping",
                    "--createBasketCol",
                    "--createTidCol",
                    "--sqlEnableNull",
                    "--sqlExtRefCols",
                    "--createFk",
                    f.source(f.model()).toString());
            j.run(
                    0,
                    "--import",
                    "--disableValidation",
                    "--dataset",
                    "local",
                    "--importBid",
                    "--importTid",
                    f.transfer(f.model(), "local").toString());
            assertEquals("0007", j.scalar("SELECT linkedsite FROM externallink"));
            assertEquals(
                    "0007", j.scalar("SELECT reviewedat FROM sitereview WHERE reviewmemo='seen'"));
            j.run(
                    0,
                    "--export",
                    "--disableValidation",
                    "--models",
                    f.model(),
                    "--dataset",
                    "local",
                    "--exportTid",
                    "out.xtf");
            f.assertTransfer(j.work.resolve("out.xtf"), "local");
        }
    }

    @Test
    void sizes() throws Exception {
        var j = new FileGdbJob(work, "Simple23.ili");
        j.run(0, "--schemaimport", "Simple23.ili");
        var target =
                new BackendRegistry.ConnectionOptions(work.resolve("data.gdb"), null, null, null);
        var source =
                new guru.interlis.source.SourceText(
                        new guru.interlis.source.SourceId("test:/Simple23.ili"),
                        new guru.interlis.source.SourceRevision(1),
                        Files.readString(work.resolve("Simple23.ili")));
        var mapping =
                DbMapping.planNew(
                        "Simple23",
                        source,
                        FileGdbBackend.PROFILE,
                        true,
                        2056,
                        guru.interlis.execution.CancellationToken.none());
        try (var db = new FileGdbBackend().open(target, BackendProfile.Access.IMPORT, null);
                var writes = new ImportStatements(db, mapping);
                var insert =
                        db.connection()
                                .prepareStatement("INSERT INTO classa1(t_id,attr1) VALUES(?,?)");
                var read = db.connection().prepareStatement("SELECT attr1 FROM classa1")) {
            db.configure(
                    ExecutionOptions.resolve(
                            Map.of("--importBatchSize", "8", "--exportFetchSize", "11"),
                            new ArrayList<>()));
            for (int i = 1; i <= 19; i++) {
                insert.setLong(1, i);
                insert.setString(2, "value" + i);
                writes.write(insert, "classa1");
                assertEquals(
                        String.valueOf(i / 8 * 8),
                        scalar(db.connection(), "SELECT count(*) FROM classa1"));
            }
            writes.flush();
            db.fetchInPages(read);
            assertEquals(11, read.getFetchSize());
            assertEquals("19", scalar(db.connection(), "SELECT count(*) FROM classa1"));
        }
        assertEquals("0", j.scalar("SELECT count(*) FROM classa1"));
    }

    @Test
    void selection() throws Exception {
        var j = new FileGdbJob(work, "Simple23.ili", "Simple23a.xtf", "Enum23b.ili", "Enum23b.xtf");
        j.run(
                0,
                "--schemaimport",
                "--models",
                "Simple23;Enum23b",
                "--createTidCol",
                "--createBasketCol",
                "Simple23.ili");
        Files.writeString(
                work.resolve("other.xtf"),
                Files.readString(work.resolve("Enum23b.xtf")).replace("BID=\"b1\"", "BID=\"b2\""));
        j.run(0, "--import", "--dataset", "first", "--importTid", "--importBid", "Simple23a.xtf");
        j.run(0, "--import", "--dataset", "second", "--importTid", "--importBid", "other.xtf");
        j.run(
                0,
                "--export",
                "--models",
                "Simple23;Enum23b",
                "--topics",
                "Simple23.TestA",
                "--exportTid",
                "one.xtf");
        var first = children(readDataSection(work.resolve("one.xtf"), 23));
        assertEquals(1, first.size());
        assertEquals("b1", id(first.getFirst(), 23, "bid"));
        j.run(
                0,
                "--export",
                "--models",
                "Simple23;Enum23b",
                "--exportModels",
                "Enum23b",
                "--dataset",
                "second",
                "--exportTid",
                "two.xtf");
        var second = children(readDataSection(work.resolve("two.xtf"), 23));
        assertEquals(1, second.size());
        assertEquals("b2", id(second.getFirst(), 23, "bid"));
        assertTrue(Files.readString(work.resolve("two.xtf")).contains(">Test2.Test2a<"));
        j.run(
                1,
                "--export",
                "--models",
                "Simple23;Enum23b",
                "--exportModels",
                "Simple23",
                "--dataset",
                "second",
                "--exportTid",
                "two.xtf");
        assertTrue(Files.readString(work.resolve("two.xtf")).contains(">Test2.Test2a<"));
    }
}
