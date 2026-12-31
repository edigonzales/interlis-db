package guru.interlis.db;

import static guru.interlis.db.DbTestSupport.*;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.*;
import org.junit.jupiter.api.io.TempDir;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

/** Same inputs, scripts and expected boundaries as the two reference profiles in parity-al. */
@EnabledIfSystemProperty(named = "filegdb", matches = "true")
final class FileGdbParityTest {
    @TempDir Path root;

    private List<DynamicTest> cases(String file, int count, Case action) throws Exception {
        var tests = new ArrayList<DynamicTest>();
        var other = new TreeMap<String, List<String>>();
        var commands = new TreeMap<String, List<String>>();
        try (var csv =
                new BufferedReader(
                        new InputStreamReader(
                                getClass().getResourceAsStream("/after-ae/" + file + ".csv"),
                                StandardCharsets.UTF_8))) {
            for (String line : csv.lines().skip(1).toList()) {
                var row = line.split(",", -1);
                var script = Arrays.asList(row).subList(4, file.equals("cli") ? 5 : 7);
                if (row[2].equals("ili2pg")) other.put(row[3], script);
                else {
                    assertNull(commands.put(row[3], script));
                    String key = getClass().getName() + "." + row[3];
                    tests.add(DynamicTest.dynamicTest(row[3], () ->
                            ScopedValue.where(InstalledTool.DYNAMIC_CASE, key).call(() -> {
                                action.run(row);
                                return null;
                            })));
                }
            }
        }
        assertEquals(count, tests.size());
        // m7 loses an array element on the original GeoPackage writer. PostgreSQL stops at import.
        if (file.equals("mapping")) {
            assertEquals("", other.get("m7").get(2));
            assertEquals(commands.get("m7").subList(0, 2), other.get("m7").subList(0, 2));
            other.put("m7", commands.get("m7"));
        }
        assertEquals(commands, other);
        return tests;
    }

    private interface Case {
        void run(String[] row) throws Exception;
    }

    @TestFactory
    @EnabledIfEnvironmentVariable(named = "ILI2DB_U_SOURCES", matches = ".+")
    List<DynamicTest> mapping() throws Exception {
        Path data = Path.of(System.getenv("ILI2DB_U_SOURCES"));
        return cases(
                "mapping",
                24,
                row -> {
                    String id = row[3];
                    var job = new FileGdbJob(root.resolve(id));
                    String[] schema = resolve(data, row[4]);
                    job.search = Path.of(schema[schema.length - 1]).getParent() + ";%ILI_FROM_DB";
                    if (Set.of("m2", "m3", "m5", "m8").contains(id)) {
                        assertTrue(job.run(1, schema).contains("Error:"));
                        assertFalse(Files.exists(job.work.resolve("data.gdb")));
                        return;
                    }
                    job.run(0, schema);
                    if (id.equals("m7") || id.equals("m9")) {
                        job.run(1, resolve(data, row[5]));
                        assertEquals("0", job.scalar("SELECT count(*) FROM t_ili2db_basket"));
                        return;
                    }
                    job.run(0, resolve(data, row[5]));
                    job.run(0, row[6].split(" "));
                    var out = job.work.resolve("out.xtf");
                    String xml = Files.readString(out);
                    if (row[4].contains("Assoc1"))
                        DistributionInteropTest.assertAssoc1Output(out, true);
                    else if (id.equals("m4")) assertTrue(xml.contains(">Test2.Test2a<"), xml);
                    else if (id.equals("m6")) {
                        for (String value :
                                List.of(
                                        ">Rot<",
                                        ">Blau<",
                                        ">true<",
                                        ">15b6bcce-8772-4595-bf82-f727a665fbf3<"))
                            assertTrue(xml.contains(value), xml);
                        assertTrue(
                                xml.contains("ref=\"200\"")
                                        && xml.indexOf("ref=\"202\"") > xml.indexOf("ref=\"200\""),
                                xml);
                    } else {
                        assertTrue(xml.contains(">gugus<"), xml);
                        if (row[4].contains("--createImportTabs"))
                            assertEquals(
                                    "1",
                                    job.scalar(
                                            "SELECT sum(objectcount) FROM t_ili2db_import_basket"));
                    }
                });
    }

    private static String[] resolve(Path source, String command) {
        var args = command.split(" ");
        int last = args.length - 1;
        assertTrue(args[last].startsWith("test/data/"));
        args[last] = source.resolve(args[last].substring(10)).toString();
        return args;
    }

    @TestFactory
    List<DynamicTest> cli() throws Exception {
        return cases(
                "cli",
                29,
                row -> {
                    String id = row[3];
                    var job = new FileGdbJob(root.resolve(id), "Simple23.ili", "Simple23a.xtf");
                    var script = row[4].split(" ");
                    if (id.startsWith("schema")) job.run(0, script);
                    else
                        job.run(
                                0,
                                "--schemaimport",
                                "--models",
                                "Simple23",
                                "--createTidCol",
                                "--createBasketCol",
                                "Simple23.ili");
                    if (row[4].contains("saved.ini"))
                        job.run(
                                0,
                                "--exportMetaConfig",
                                "--models",
                                "Simple23",
                                "--metaConfig",
                                "saved.ini");
                    if (id.equals("write5"))
                        try (var zip =
                                new ZipOutputStream(
                                        Files.newOutputStream(job.work.resolve("simple.zip")))) {
                            zip.putNextEntry(new ZipEntry("Simple23a.xtf"));
                            Files.copy(job.work.resolve("Simple23a.xtf"), zip);
                        }
                    if (id.startsWith("write")) job.run(0, script);
                    else
                        job.run(
                                0,
                                "--import",
                                "--dataset",
                                "main",
                                "--importTid",
                                "--importBid",
                                "Simple23a.xtf");
                    Path out = job.work.resolve("out.xtf");
                    if (Set.of("read7", "read11", "readBare").contains(id)) {
                        Files.writeString(out, "preserve");
                        job.run(id.equals("readBare") ? 2 : 1, script);
                        assertEquals("preserve", Files.readString(out));
                        Files.delete(out);
                    } else if (id.startsWith("read") || id.startsWith("validate"))
                        job.run(0, script);
                    if (!Files.exists(out))
                        job.run(0, "--export", "--models", "Simple23", "--exportTid", "out.xtf");
                    var basket = children(readDataSection(out, 23)).getFirst();
                    assertEquals("b1", id(basket, 23, "bid"));
                    var obj = children(basket).getFirst();
                    assertEquals("o1", id(obj, 23, "tid"));
                    assertEquals("gugus", text(obj, "attr1"));
                });
    }
}
