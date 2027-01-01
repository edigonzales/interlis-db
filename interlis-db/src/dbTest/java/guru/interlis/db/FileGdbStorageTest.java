package guru.interlis.db;

import static org.junit.jupiter.api.Assertions.*;

import guru.interlis.execution.CancellationToken;

import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.*;
import java.nio.file.*;
import java.util.*;

@EnabledIfSystemProperty(named = "filegdb", matches = "true")
final class FileGdbStorageTest {
    @TempDir Path work;

    private String run(int expected, String model, String... args) {
        var cli =
                new ArrayList<>(
                        List.of(
                                "--dbfile",
                                work.resolve("database.gdb").toString(),
                                "--modeldir",
                                work.toString(),
                                "--models",
                                model));
        cli.addAll(List.of(args));
        var output = new StringWriter();
        assertEquals(
                expected,
                FixtureArguments.run(
                        "filegdb",
                        cli.toArray(String[]::new),
                        new PrintWriter(output),
                        CancellationToken.none()),
                output::toString);
        return output.toString();
    }

    @org.junit.jupiter.api.Test
    void internalCliChecksTheOptionalDriverWithoutCreatingTheDirectory() throws Exception {
        var file = work.resolve("database.gdb");
        var parsed = CommandLineParser.parse("validate", "--backend", "filegdb", "--db-file",
                file.toString(), "--model", "M");
        try (var result = CommandResolver.resolve(parsed, null, CancellationToken.none())) {
            assertEquals(file, result.request().target().options().file());
            assertFalse(Files.exists(file));
        }
    }

    @org.junit.jupiter.api.Test
    void protectsDirectoryContents() throws Exception {
        var dir = Files.createDirectory(work.resolve("database.gdb"));
        var sentinel = Files.writeString(dir.resolve("a00000001.gdbtable"), "preserve");
        for (String flag : List.of("--log", "--xtflog", "--createscript", "--dropscript")) {
            String error = run(2, "Simple23", "--schemaimport", flag, sentinel.toString());
            assertTrue(error.contains("outside the FileGDB directory"), error);
            assertEquals("preserve", Files.readString(sentinel));
        }
        var link = work.resolve("alias");
        try {
            Files.createSymbolicLink(link, dir);
        } catch (UnsupportedOperationException | FileSystemException unavailable) {
            return; // Some file systems do not allow symbolic links.
        }
        String error =
                run(2, "Simple23", "--schemaimport", "--log", link.resolve("new.log").toString());
        assertTrue(error.contains("outside the FileGDB directory"), error);
        assertFalse(Files.exists(dir.resolve("new.log")));
    }

    @ParameterizedTest
    @ValueSource(ints = {23, 24})
    void roundTrip(int version) throws Exception {
        String model = "DbMutation" + version;
        try (var input = getClass().getResourceAsStream("/" + model + ".ili")) {
            Files.copy(Objects.requireNonNull(input), work.resolve(model + ".ili"));
        }
        String tag = version == 23 ? model + ".Data.MutationItem" : "MutationItem";
        String tid = version == 23 ? "TID" : "i:tid";
        String xml =
                DbTestSupport.referenceDatasetFixture(
                        model,
                        version,
                        "basket1",
                        "<%1$s %2$s=\"0010\"><Label>Brücke</Label></%1$s>".formatted(tag, tid));
        Path good = Files.writeString(work.resolve("input.xtf"), xml);
        Path bad = Files.writeString(work.resolve("bad.xtf"), xml + "<broken>");
        run(
                1,
                model,
                "--import",
                "--doSchemaImport",
                "--createTidCol",
                "--createBasketCol",
                "--createStdCols",
                "--createImportTabs",
                "--dataset",
                "one",
                "--importTid",
                "--importBid",
                bad.toString());
        assertFalse(Files.exists(work.resolve("database.gdb")));
        run(
                0,
                model,
                "--import",
                "--doSchemaImport",
                "--createTidCol",
                "--createBasketCol",
                "--createStdCols",
                "--createImportTabs",
                "--dataset",
                "one",
                "--importTid",
                "--importBid",
                good.toString());
        run(
                1,
                model,
                "--replace",
                "--dataset",
                "one",
                "--importTid",
                "--importBid",
                bad.toString());
        try (var db =
                        java.sql.DriverManager.getConnection(
                                "jdbc:filegdb:" + work.resolve("database.gdb"));
                var query = db.createStatement();
                var rows =
                        query.executeQuery(
                                "SELECT T_User,T_CreateDate,T_LastChange FROM mutationitem")) {
            assertTrue(rows.next());
            assertEquals(System.getProperty("user.name"), rows.getString(1));
            assertNotNull(rows.getTimestamp(2));
            assertNotNull(rows.getTimestamp(3));
            assertFalse(rows.next());
        }
        Path out = work.resolve("out.xtf");
        run(0, model, "--export", "--dataset", "one", "--exportTid", out.toString());
        String result = Files.readString(out);
        assertTrue(
                result.contains("0010") && result.contains("basket1") && result.contains("Brücke"),
                result);
    }

    @ParameterizedTest
    @ValueSource(ints = {23, 24})
    void baseMapping(int version) throws Exception {
        String model = "BaseMapping" + version;
        for (String suffix : List.of(".ili", ".xtf")) {
            try (var input = getClass().getResourceAsStream("/" + model + suffix)) {
                Files.copy(Objects.requireNonNull(input), work.resolve(model + suffix));
            }
        }
        run(
                0,
                model,
                "--schemaimport",
                "--sqlEnableNull",
                "--noSmartMapping",
                "--createTidCol",
                "--createBasketCol",
                "--createGeomIdx",
                "--createFkIdx",
                "--defaultSrsCode",
                "2056",
                work.resolve(model + ".ili").toString());
        run(
                0,
                model,
                "--import",
                "--importTid",
                "--importBid",
                "--dataset",
                "base",
                work.resolve(model + ".xtf").toString());
        Path out = work.resolve("base-out.xtf");
        run(0, model, "--export", "--dataset", "base", "--exportTid", out.toString());
        String result = Files.readString(out);
        assertTrue(
                result.contains("Brücke")
                        && result.contains("legacy-place-1")
                        && result.contains("2600123.125"),
                result);
    }

    @ParameterizedTest
    @ValueSource(ints = {23, 24})
    void updateReplaceDelete(int version) throws Exception {
        String model = "DbMutation" + version;
        try (var input = getClass().getResourceAsStream("/" + model + ".ili")) {
            Files.copy(Objects.requireNonNull(input), work.resolve(model + ".ili"));
        }
        String tag = version == 23 ? model + ".Data.MutationItem" : "MutationItem";
        String tid = version == 23 ? "TID" : "i:tid";
        String xml =
                DbTestSupport.referenceDatasetFixture(
                        model,
                        version,
                        "basket1",
                        "<%1$s %2$s=\"0010\"><Label>Brücke</Label></%1$s>".formatted(tag, tid));
        var before = Files.writeString(work.resolve("initial.xtf"), xml);
        var after = Files.writeString(work.resolve("change.xtf"), xml.replace("Brücke", "Steg"));
        run(
                0,
                model,
                "--import",
                "--doSchemaImport",
                "--createTidCol",
                "--createBasketCol",
                "--createFkIdx",
                "--createImportTabs",
                "--dataset",
                "one",
                "--importTid",
                "--importBid",
                before.toString());
        run(
                0,
                model,
                "--update",
                "--dataset",
                "one",
                "--importTid",
                "--importBid",
                after.toString());
        Path out = work.resolve("out.xtf");
        run(0, model, "--export", "--dataset", "one", "--exportTid", out.toString());
        assertTrue(Files.readString(out).contains("Steg"));
        run(
                0,
                model,
                "--replace",
                "--dataset",
                "one",
                "--importTid",
                "--importBid",
                before.toString());
        run(0, model, "--validate", "--dataset", "one");
        run(0, model, "--delete", "--dataset", "one");
        try (var db =
                        java.sql.DriverManager.getConnection(
                                "jdbc:filegdb:" + work.resolve("database.gdb"));
                var s = db.createStatement();
                var rows = s.executeQuery("select count(*) from mutationitem")) {
            assertTrue(rows.next());
            assertEquals(0, rows.getLong(1));
        }
    }

    @org.junit.jupiter.api.Test
    void replayScriptsWithCustomId() throws Exception {
        String model = "DbMutation24";
        var source = work.resolve(model + ".ili");
        try (var in = getClass().getResourceAsStream("/" + model + ".ili")) {
            Files.copy(Objects.requireNonNull(in), source);
        }
        var create = work.resolve("create.sql");
        var drop = work.resolve("drop.sql");
        run(
                0,
                model,
                "--schemaimport",
                "--createTidCol",
                "--createBasketCol",
                "--t_id_Name",
                "objectid",
                "--createscript",
                create.toString(),
                "--dropscript",
                drop.toString(),
                source.toString());
        var props = new Properties();
        props.setProperty("create", "true");
        String url = "jdbc:filegdb:" + work.resolve("replay.gdb");
        try (var db = java.sql.DriverManager.getConnection(url, props);
                var sql = db.createStatement()) {
            for (String cmd : commands(create)) if (!cmd.isBlank()) sql.execute(cmd);
        }
        try (var db = java.sql.DriverManager.getConnection(url);
                var sql = db.createStatement()) {
            try (var rows = sql.executeQuery("SELECT FID_1,objectid FROM mutationitem")) {
                assertEquals(java.sql.Types.INTEGER, rows.getMetaData().getColumnType(1));
                assertEquals(java.sql.Types.BIGINT, rows.getMetaData().getColumnType(2));
            }
            for (String cmd : commands(drop)) if (!cmd.isBlank()) sql.execute(cmd);
        }
        try (var db = java.sql.DriverManager.getConnection(url);
                var tables = db.getMetaData().getTables(null, "PUBLIC", "%", null)) {
            assertFalse(tables.next());
        }
    }

    // ILI source text inside a quoted INSERT contains statement terminators and line breaks.
    private static List<String> commands(Path file) throws IOException {
        String script = Files.readString(file);
        List<String> result = new ArrayList<>();
        boolean quoted = false;
        int start = 0;
        for (int i = 0; i < script.length(); i++) {
            if (script.charAt(i) == 39) quoted = !quoted;
            if (!quoted && script.charAt(i) == ';') {
                result.add(script.substring(start, i).strip());
                start = i + 1;
            }
        }
        assertTrue(script.substring(start).isBlank());
        return result;
    }

    @ParameterizedTest
    @ValueSource(ints = {23, 24})
    void xyz(int version) throws Exception {
        var fixture = new XyzGeometryFixtures(work, version);
        run(
                0,
                fixture.model,
                "--schemaimport",
                "--noSmartMapping",
                "--sqlEnableNull",
                "--createTidCol",
                "--createBasketCol",
                "--createGeomIdx",
                "--defaultSrsCode",
                "2056",
                "--disableGeometryFields",
                work.resolve(fixture.model + ".ili").toString());
        run(
                0,
                fixture.model,
                "--import",
                "--importTid",
                "--importBid",
                "--dataset",
                "xyz",
                fixture.input().toString());
        run(
                1,
                fixture.model,
                "--replace",
                "--dataset",
                "xyz",
                fixture.lineWithMissingHeight().toString());
        var config = work.resolve("profile.ini");
        run(0, fixture.model, "--exportMetaConfig", "--metaConfig", config.toString());
        assertTrue(Files.readString(config).contains("disableGeometryFields=true"));
        var conflict =
                run(
                        1,
                        fixture.model,
                        "--schemaimport",
                        "--disableGeometryFields=false",
                        work.resolve(fixture.model + ".ili").toString());
        assertTrue(conflict.contains("Disabling geometry fields conflicts with the existing FileGDB layout"), conflict);
        var output = work.resolve("export.xtf");
        run(0, fixture.model, "--export", "--dataset", "xyz", "--exportTid", output.toString());
        var result = Files.readString(output);
        assertTrue(
                result.contains("42.875")
                        && result.contains("arc-track")
                        && result.contains("2602380"),
                result);
        try (var db =
                        java.sql.DriverManager.getConnection(
                                "jdbc:filegdb:" + work.resolve("database.gdb"));
                var columns = db.getMetaData().getColumns(null, "PUBLIC", "plot", "%")) {
            int count = 0;
            while (columns.next()) {
                assertFalse(columns.getString("COLUMN_NAME").equalsIgnoreCase("Shape_Area"));
                count++;
            }
            assertTrue(count > 0);
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {23, 24})
    void scalarArrays(int version) throws Exception {
        String model = "ArrayScalars" + version;
        var source = ModelFixtures.fixture(work, model + ".ili");
        var input = ModelFixtures.fixture(work, model + ".xtf");
        run(
                0,
                model,
                "--schemaimport",
                "--sqlEnableNull",
                "--createTidCol",
                "--createBasketCol",
                source.toString());
        run(
                0,
                model,
                "--import",
                "--importTid",
                "--importBid",
                "--dataset",
                "test",
                input.toString());
        var output = work.resolve("export.xtf");
        run(0, model, "--export", "--dataset", "test", "--exportTid", output.toString());
        String result = Files.readString(output);
        assertTrue(
                result.contains("fixture-value")
                        && result.contains("Family.Higher")
                        && result.contains("a &amp; b")
                        && result.contains("last"),
                result);
    }

    @ParameterizedTest
    @ValueSource(ints = {23, 24})
    void protectedExternalReferences(int version) throws Exception {
        var f = new MultiFileImportFixtures(work, version);
        run(
                0,
                f.model,
                "--schemaimport",
                "--sqlEnableNull",
                "--createTidCol",
                "--createBasketCol",
                "--noSmartMapping",
                "--createFk",
                "--createFkIdx",
                f.source.toString());
        var targets =
                f.delivery(
                        "targets",
                        f.basket("targets", f.place("0010", "before"), f.place("10", "protected")));
        var pointers =
                f.delivery(
                        "pointers", f.basket("pointers", f.externalSurvey("p1", "10", "targets")));
        var changed = f.delivery("changed", f.basket("targets", f.place("0010", "after")));
        run(
                0,
                f.model,
                "--import",
                "--importTid",
                "--importBid",
                "--dataset",
                "base",
                targets.toString());
        run(
                0,
                f.model,
                "--import",
                "--importTid",
                "--importBid",
                "--dataset",
                "links",
                pointers.toString());
        run(
                1,
                f.model,
                "--update",
                "--importTid",
                "--importBid",
                "--dataset",
                "base",
                changed.toString());
        var output = work.resolve("export.xtf");
        run(0, f.model, "--export", "--dataset", "base", "--exportTid", output.toString());
        String result = Files.readString(output);
        assertTrue(
                result.contains("before")
                        && result.contains("protected")
                        && !result.contains("after"),
                result);
        run(0, f.model, "--delete", "--dataset", "links");
        run(
                0,
                f.model,
                "--update",
                "--importTid",
                "--importBid",
                "--dataset",
                "base",
                changed.toString());
        run(0, f.model, "--export", "--dataset", "base", "--exportTid", output.toString());
        assertTrue(Files.readString(output).contains("after"));
    }

    @ParameterizedTest
    @ValueSource(ints = {23, 24})
    void referenceArrays(int version) throws Exception {
        var f = new ArrayReferenceFixtures(work, version);
        var order = ArrayReferenceFixtures.ORDER;
        run(
                0,
                f.model,
                "--schemaimport",
                "--sqlEnableNull",
                "--createTidCol",
                "--createBasketCol",
                work.resolve(f.model + ".ili").toString());
        run(
                0,
                f.model,
                "--import",
                "--importTid",
                "--importBid",
                "--dataset",
                "native",
                f.delivery("initial", "native", order, true).toString());
        var output = work.resolve("export.xtf");
        run(0, f.model, "--export", "--dataset", "native", "--exportTid", output.toString());
        f.assertDelivery(output, "native", order, true);
        run(
                0,
                f.model,
                "--update",
                "--importTid",
                "--importBid",
                "--dataset",
                "native",
                f.delivery("smaller", "native", List.of("b"), false).toString());
        run(0, f.model, "--export", "--dataset", "native", "--exportTid", output.toString());
        f.assertDelivery(output, "native", List.of("b"), false);
    }

    @ParameterizedTest
    @ValueSource(ints = {23, 24})
    void extendsWithoutReplacingExistingData(int version) throws Exception {
        var f = new ProfileFixtures(work, version);
        var first = f.linkedModel("Original");
        var second = f.source("Added", "CLASS Supplement = Label : TEXT*20; END Supplement;");
        run(
                0,
                "Original",
                "--schemaimport",
                "--sqlEnableNull",
                "--createTidCol",
                "--createBasketCol",
                "--createFkIdx",
                "--defaultSrsCode",
                "2056",
                first.toString());
        run(
                0,
                "Original",
                "--import",
                "--dataset",
                "original",
                "--importTid",
                "--importBid",
                f.linkedData("Original", "case").toString());
        for (int i = 0; i < 2; i++) {
            run(
                    0,
                    "Added",
                    "--schemaimport",
                    "--sqlEnableNull",
                    "--createTidCol",
                    "--createBasketCol",
                    "--createFkIdx",
                    "--defaultSrsCode",
                    "2056",
                    second.toString());
        }
        var output = work.resolve("export.xtf");
        run(0, "Original", "--export", "--dataset", "original", "--exportTid", output.toString());
        var xml = Files.readString(output);
        assertTrue(
                xml.contains("case-asset")
                        && xml.contains("present")
                        && xml.contains("case-target"),
                xml);
        try (var db =
                        java.sql.DriverManager.getConnection(
                                "jdbc:filegdb:" + work.resolve("database.gdb"));
                var s = db.createStatement();
                var r = s.executeQuery("select count(*) from supplement")) {
            assertTrue(r.next());
            assertEquals(0, r.getLong(1));
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {23, 24})
    void scriptsAndInvalidMetadata(int version) throws Exception {
        String model = "BaseMapping" + version;
        var source = ModelFixtures.fixture(work, model + ".ili");
        var input = ModelFixtures.fixture(work, model + ".xtf");
        run(
                0,
                model,
                "--schemaimport",
                "--sqlEnableNull",
                "--noSmartMapping",
                "--createTidCol",
                "--createBasketCol",
                "--defaultSrsCode",
                "2056",
                source.toString());
        try (var db =
                        java.sql.DriverManager.getConnection(
                                "jdbc:filegdb:" + work.resolve("database.gdb"));
                var s = db.createStatement()) {
            s.execute("CREATE TABLE audit_log(message VARCHAR)");
        }
        var before =
                Files.writeString(
                        work.resolve("before.sql"),
                        "INSERT INTO audit_log(message) VALUES('start');");
        var after = Files.writeString(work.resolve("after.sql"), "UPDATE place SET T_Id=42;");
        String error =
                run(
                        1,
                        model,
                        "--import",
                        "--importTid",
                        "--importBid",
                        "--dataset",
                        "base",
                        "--preScript",
                        before.toString(),
                        "--postScript",
                        after.toString(),
                        input.toString());
        assertTrue(error.contains("unique"), error);
        Files.writeString(after, "UPDATE audit_log SET message='complete';");
        run(
                0,
                model,
                "--import",
                "--importTid",
                "--importBid",
                "--dataset",
                "base",
                "--preScript",
                before.toString(),
                "--postScript",
                after.toString(),
                input.toString());
        try (var db =
                        java.sql.DriverManager.getConnection(
                                "jdbc:filegdb:" + work.resolve("database.gdb"));
                var s = db.createStatement()) {
            try (var r = s.executeQuery("SELECT message FROM audit_log")) {
                assertTrue(r.next());
                assertEquals("complete", r.getString(1));
                assertFalse(r.next());
            }
            assertEquals(
                    1,
                    s.executeUpdate(
                            "UPDATE T_ILI2DB_ATTRNAME SET SqlName='missing_select' WHERE"
                                    + " LOWER(SqlName)='aselect' AND LOWER(ColOwner)='place'"));
        }
        var out = Files.writeString(work.resolve("preserved.xtf"), "previous");
        run(1, model, "--export", "--dataset", "base", "--exportTid", out.toString());
        assertEquals("previous", Files.readString(out));
    }

    @ParameterizedTest
    @ValueSource(ints = {23, 24})
    void scalars(int version) throws Exception {
        String model = "ScalarMapping" + version;
        var f = new ScalarFixtures(work, version);
        var source = f.copyModel(model);
        var fields =
                "<Active>true</Active><WideNo>-9223372036854775808</WideNo>"
                        + "<PriceValue>"
                        + ScalarFixtures.HIGH_DECIMAL
                        + "</PriceValue><CalendarDay>2024-02-29</CalendarDay>"
                        + "<ReadingTime>23:59:59.999</ReadingTime><ReadingStamp>"
                        + ScalarFixtures.GAP
                        + "</ReadingStamp>"
                        + f.uuidField(ScalarFixtures.UUID)
                        + f.binaryField("AP8/")
                        + f.xmlField("<e xmlns='urn:test'>Ä</e>");
        var input =
                f.data(model, "scalars", List.of(fields, "<WideNo>9223372036854775807</WideNo>"));
        run(
                0,
                model,
                "--schemaimport",
                "--createTidCol",
                "--createBasketCol",
                "--sqlEnableNull",
                "--createNumChecks",
                "--createTextChecks",
                "--createDateTimeChecks",
                source.toString());
        // RestrictedDay maps to FORMATTED. CalendarDay uses the predefined SQL date range.
        for (var invalid :
                Map.of(
                                "number",
                                "smallno=101",
                                "normalized",
                                "caption='   '",
                                "DATE",
                                "calendarday=DATE '1500-01-01'")
                        .entrySet()) {
            var script =
                    Files.writeString(
                            work.resolve("invalid.sql"),
                            "UPDATE asset SET " + invalid.getValue() + ";");
            var message =
                    run(
                            1,
                            model,
                            "--import",
                            "--dataset",
                            "scalars",
                            "--importTid",
                            "--importBid",
                            "--postScript",
                            script.toString(),
                            input.toString());
            assertTrue(message.contains("Broken FileGDB " + invalid.getKey()), message);
        }

        run(
                0,
                model,
                "--import",
                "--dataset",
                "scalars",
                "--importTid",
                "--importBid",
                input.toString());
        var out = work.resolve("out.xtf");
        run(0, model, "--export", "--dataset", "scalars", "--exportTid", out.toString());
        var rows = f.rows(out, "scalars", 2);
        var first = rows.getFirst();
        assertEquals(ScalarFixtures.UUID, f.uuidValue(first));
        assertArrayEquals(new byte[] {0, -1, 63}, f.binaryValue(first));
        assertEquals("Ä", DbTestSupport.child(first, "XmlValue").getTextContent().strip());
        for (var entry :
                Map.of(
                                "Active",
                                "true",
                                "WideNo",
                                Long.toString(Long.MIN_VALUE),
                                "PriceValue",
                                ScalarFixtures.HIGH_DECIMAL,
                                "CalendarDay",
                                "2024-02-29",
                                "ReadingTime",
                                "23:59:59.999",
                                "ReadingStamp",
                                ScalarFixtures.GAP)
                        .entrySet())
            assertEquals(
                    entry.getValue(),
                    DbTestSupport.child(first, entry.getKey()).getTextContent(),
                    entry.getKey());
        assertEquals(
                Long.toString(Long.MAX_VALUE),
                DbTestSupport.child(rows.getLast(), "WideNo").getTextContent());
    }

    @ParameterizedTest
    @ValueSource(ints = {23, 24})
    void ordered(int version) throws Exception {
        String model = "OrderedInterop" + version;
        var source = ModelFixtures.fixture(work, model + ".ili");
        var input = ModelFixtures.fixture(work, model + ".xtf");
        run(
                0,
                model,
                "--schemaimport",
                "--sqlEnableNull",
                "--createTidCol",
                "--createBasketCol",
                "--noSmartMapping",
                source.toString());
        // The interop fixture deliberately leaves gaps and uses Long.MAX_VALUE as a position.
        String diagnostics =
                run(
                        1,
                        model,
                        "--import",
                        "--dataset",
                        "ordered",
                        "--importTid",
                        "--importBid",
                        input.toString());
        assertTrue(diagnostics.contains("ORDER_POSITION_GAP"), diagnostics);
        run(
                0,
                model,
                "--import",
                "--disableValidation",
                "--dataset",
                "ordered",
                "--importTid",
                "--importBid",
                input.toString());
        var out = work.resolve("out.xtf");
        run(
                0,
                model,
                "--export",
                "--disableValidation",
                "--dataset",
                "ordered",
                "--exportTid",
                out.toString());
        var xml = Files.readString(out);
        assertTrue(
                xml.contains("ordered-beta")
                        && xml.contains("ordered-runner")
                        && xml.contains("9223372036854775807"),
                xml);
    }

    private String nativeRun(int expected, String operation, String model, String... args) {
        var cli =
                new ArrayList<>(
                        List.of(
                                operation,
                                "--backend", "filegdb", "--db-file",
                                work.resolve("database.gdb").toString(),
                                "--model",
                                model));
        if (operation.equals("export")) {
            DbTestSupport.addFixtureOptions(cli, operation, List.of(args).subList(0, args.length - 1));
            cli.addAll(List.of("--output", args[args.length - 1]));
        } else DbTestSupport.addFixtureOptions(cli, operation, List.of(args));
        var out = new StringWriter();
        var writer = new PrintWriter(out, true);
        assertEquals(
                expected,
                Main.run(
                        cli.toArray(String[]::new), writer, writer, null, CancellationToken.none()),
                out::toString);
        return out.toString();
    }

    @ParameterizedTest
    @ValueSource(ints = {23, 24})
    void nativeMultiFileRollback(int version) throws Exception {
        var f = new MultiFileImportFixtures(work, version);
        nativeRun(
                0,
                "schemaimport",
                f.model,
                "--create-tid-col",
                "--create-basket-col",
                "--create-import-tabs",
                f.source.toString());
        var additional =
                new ProfileFixtures(work, version)
                        .source("Extra", "CLASS More = Label : TEXT*20; END More;");
        nativeRun(0, "schemaimport", "Extra", "--add-models", additional.toString());
        var a = f.delivery("partA", f.basket("basketA", f.externalSurvey("p1", "10", "basketB")));
        var b = f.delivery("partB", f.basket("basketB", f.place("10", "second")));
        var bad = Files.writeString(work.resolve("broken.xtf"), Files.readString(b) + "<broken>");
        var dir = work.resolve("database.gdb");
        Map<Path, byte[]> previous = new HashMap<>();
        try (var entries = Files.list(dir)) {
            for (var file : entries.toList()) previous.put(file, Files.readAllBytes(file));
        }
        nativeRun(1, "import", f.model, "--dataset", "all", a.toString(), bad.toString());
        try (var entries = Files.list(dir)) {
            assertEquals(previous.keySet(), new HashSet<>(entries.toList()));
        }
        for (var file : previous.entrySet())
            assertArrayEquals(file.getValue(), Files.readAllBytes(file.getKey()));
        nativeRun(0, "import", f.model, "--dataset", "all", a.toString(), b.toString());
        var out = work.resolve("out.xtf");
        nativeRun(0, "export", f.model, "--dataset", "all", out.toString());
        var xml = Files.readString(out);
        assertTrue(
                xml.contains("basketA")
                        && xml.contains("basketB")
                        && xml.contains("second")
                        && xml.contains("Destination"),
                xml);
    }

    @ParameterizedTest
    @ValueSource(ints = {23, 24})
    void mixedCrs(int version) throws Exception {
        var f = new CrsFixtures(work, version);
        String model = "MixedSrid" + version;
        nativeRun(
                0,
                "schemaimport",
                model,
                "--create-tid-col",
                "--create-basket-col",
                "--create-geom-index",
                f.fixture(model).toString());
        Path out = work.resolve("out.xtf");
        for (boolean first : List.of(true, false)) {
            String center = first ? "2600001.625" : "2600800.125";
            var in =
                    f.delivery(
                            model,
                            "basket-own-mixed",
                            f.mixedObject(model, "own-mixed", center, first));
            nativeRun(0, first ? "import" : "update", model, "--dataset", "mixed", in.toString());
            nativeRun(0, "export", model, "--dataset", "mixed", out.toString());
            var baskets = DbTestSupport.children(DbTestSupport.readDataSection(out, version));
            assertEquals(1, baskets.size());
            var objects = DbTestSupport.children(baskets.getFirst());
            assertEquals(1, objects.size());
            CrsFixtures.assertMixed(objects.getFirst(), center, first);
        }
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({
        "23,smart1",
        "24,smart1",
        "23,smart2",
        "24,smart2"
    })
    void smartGeometry(int version, String profile) throws Exception {
        String model = "SmartGeometry" + version;
        for (String suffix : List.of(".ili", ".xtf")) {
            try (var input = getClass().getResourceAsStream("/smart/" + model + suffix)) {
                Files.copy(Objects.requireNonNull(input), work.resolve(model + suffix));
            }
        }
        nativeRun(
                0,
                "schemaimport",
                model,
                "--inheritance",
                profile,
                "--create-tid-col",
                "--create-basket-col",
                "--create-geom-index",
                work.resolve(model + ".ili").toString());
        nativeRun(
                0, "import", model, "--dataset", "smart", work.resolve(model + ".xtf").toString());
        Path out = work.resolve("out.xtf");
        nativeRun(0, "export", model, "--dataset", "smart", out.toString());
        String xml = Files.readString(out);
        assertTrue(
                xml.contains("fixture-s")
                        && xml.contains("fixture-n")
                        && xml.contains("ExtraLocation")
                        && xml.contains("2600125.125")
                        && xml.contains("2600126.125")
                        && xml.contains("fixture-t"),
                xml);
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({
        "23,--createSingleEnumTab", "24,--createSingleEnumTab",
        "23,--createEnumTabs", "24,--createEnumTabs",
        "23,--createEnumTabsWithId", "24,--createEnumTabsWithId"
    })
    void enumLookups(int version, String mode) throws Exception {
        String model = "SmartMeter" + version;
        for (String suffix : List.of(".ili", ".xtf")) {
            try (var input = getClass().getResourceAsStream("/smart/" + model + suffix)) {
                Files.copy(Objects.requireNonNull(input), work.resolve(model + suffix));
            }
        }
        var opts =
                new ArrayList<>(
                        List.of(
                                "--schemaimport",
                                "--sqlEnableNull",
                                "--createTidCol",
                                "--createBasketCol",
                                "--smart1Inheritance",
                                mode,
                                "--beautifyEnumDispName",
                                "--createEnumTxtCol",
                                "--createTypeDiscriminator",
                                "--createTypeConstraint"));
        if (mode.equals("--createEnumTabs")) opts.add("--createEnumColAsItfCode");
        opts.add(work.resolve(model + ".ili").toString());
        run(0, model, opts.toArray(String[]::new));
        run(
                0,
                model,
                "--import",
                "--dataset",
                "smart",
                "--importTid",
                "--importBid",
                work.resolve(model + ".xtf").toString());
        Path out = work.resolve("enum.xtf");
        run(0, model, "--export", "--dataset", "smart", "--exportTid", out.toString());
        String xml = Files.readString(out);
        assertTrue(
                xml.contains("fixture-s")
                        && xml.contains("fixture-m")
                        && xml.contains(">active<")
                        && xml.contains(">idle<"),
                xml);
    }

    private Path chbaseRoundTrip(String models, Path input, String... mapping) {
        var options =
                new ArrayList<>(
                        List.of(
                                "--import",
                                "--doSchemaImport",
                                "--importTid",
                                "--importBid",
                                "--dataset",
                                "chbase",
                                "--createTidCol",
                                "--createBasketCol",
                                "--sqlEnableNull",
                                "--createGeomIdx"));
        options.addAll(List.of(mapping));
        options.add(input.toString());
        run(0, models, options.toArray(String[]::new));
        Path output = work.resolve("delivery.xtf");
        run(0, models, "--export", "--dataset", "chbase", "--exportTid", output.toString());
        return output;
    }

    @ParameterizedTest
    @ValueSource(ints = {23, 24})
    void chbaseGeometry(int version) throws Exception {
        var fixture = new ChbaseGeometryFixtures(work, version);
        var output =
                chbaseRoundTrip(
                        fixture.referenceModels(),
                        fixture.input,
                        "--coalesceMultiPoint",
                        "--coalesceMultiLine",
                        "--coalesceMultiSurface");
        fixture.assertDelivery(output, "fixture");
    }

    @ParameterizedTest
    @ValueSource(ints = {23, 24})
    void chbaseText(int version) throws Exception {
        var fixture = new ChbaseTextFixtures(work, version);
        var output =
                chbaseRoundTrip(
                        fixture.multilingual + ";" + fixture.localised,
                        fixture.input,
                        "--expandMultilingual",
                        "--expandLocalised");
        fixture.assertDelivery(output, "fixture", "Ponte");
    }

    @ParameterizedTest
    @ValueSource(ints = {23, 24})
    void optionsValidation(int version) throws Exception {
        var fixture = new ProfileFixtures(work, version);
        String model = "Amounts";
        Path source = fixture.source(model, "CLASS Entry = Amount : 0 .. 10; END Entry;");
        Path data =
                fixture.data(
                        model,
                        "bad",
                        fixture.object(model, "Entry", "item", "<Amount>11</Amount>"));
        String rules =
                Files.writeString(
                                work.resolve("rules.ini"),
                                "[Amounts.Data.Entry.Amount]\ntype=off\n")
                        .toString();
        run(0, model, "--schemaimport", "--createTidCol", "--createBasketCol", source.toString());
        run(
                1,
                model,
                "--import",
                "--dataset",
                "survey",
                "--validConfig",
                rules,
                "--forceTypeValidation",
                data.toString());
        try (var db =
                java.sql.DriverManager.getConnection(
                        "jdbc:filegdb:" + work.resolve("database.gdb"))) {
            assertEquals("0", DbTestSupport.scalar(db, "SELECT count(*) FROM T_ILI2DB_BASKET"));
            assertEquals("0", DbTestSupport.scalar(db, "SELECT count(*) FROM entry"));
        }
        run(
                0,
                model,
                "--import",
                "--dataset",
                "survey",
                "--importTid",
                "--importBid",
                "--validConfig",
                rules,
                "--disableRounding",
                "--disableAreaValidation",
                "--skipGeometryErrors",
                data.toString());
        var out = work.resolve("validated.xtf");
        run(
                0,
                model,
                "--export",
                "--dataset",
                "survey",
                "--exportTid",
                "--validConfig",
                rules,
                "--skipPolygonBuildingErrors",
                out.toString());
        assertTrue(Files.readString(out).contains(">11<"));
    }

    @ParameterizedTest
    @ValueSource(ints = {23, 24})
    void optionsAttachmentAndDelete(int version) throws Exception {
        var fixture = new ProfileFixtures(work, version);
        String model = "Delivery";
        var source =
                fixture.source(model, "CLASS Parcel = Badge : TEXT*24; UNIQUE Badge; END Parcel;");
        var data =
                fixture.data(
                        model,
                        "old",
                        fixture.object(model, "Parcel", "old1", "<Badge>East</Badge>")
                                + fixture.object(model, "Parcel", "old2", "<Badge>West</Badge>"));
        Path archive = work.resolve("data.zip");
        try (var zip = new java.util.zip.ZipOutputStream(Files.newOutputStream(archive))) {
            zip.putNextEntry(new java.util.zip.ZipEntry("delivery.xtf"));
            Files.copy(data, zip);
            zip.putNextEntry(new java.util.zip.ZipEntry("info/file.txt"));
            zip.write("Bern".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        run(
                0,
                model,
                "--schemaimport",
                "--createTidCol",
                "--createBasketCol",
                "--createUnique",
                "--createNlsTab",
                source.toString());
        Path root = work.resolve("attachments");
        var script =
                Files.writeString(work.resolve("duplicate.sql"), "UPDATE parcel SET badge='East';");
        String error =
                run(
                        1,
                        model,
                        "--import",
                        "--dataset",
                        "old",
                        "--postScript",
                        script.toString(),
                        "--importTid",
                        "--importBid",
                        data.toString());
        assertTrue(error.contains("unique"), error);
        run(
                0,
                model,
                "--import",
                "--dataset",
                "old",
                "--attachmentsPath",
                root.toString(),
                "--importTid",
                "--importBid",
                archive.toString());
        try (var db =
                java.sql.DriverManager.getConnection(
                        "jdbc:filegdb:" + work.resolve("database.gdb"))) {
            String id = DbTestSupport.scalar(db, "SELECT T_Id FROM T_ILI2DB_BASKET");
            String key = DbTestSupport.scalar(db, "SELECT attachmentKey FROM T_ILI2DB_BASKET");
            assertEquals("delivery.xtf-" + id, key);
            assertEquals("Bern", Files.readString(root.resolve(key).resolve("info/file.txt")));
            assertNotNull(DbTestSupport.scalar(db, "SELECT count(*) FROM T_ILI2DB_NLS"));
        }
        var replacement =
                fixture.data(
                        model,
                        "next",
                        fixture.object(model, "Parcel", "new1", "<Badge>North</Badge>"));
        run(
                0,
                model,
                "--import",
                "--deleteData",
                "--dataset",
                "next",
                "--importTid",
                "--importBid",
                replacement.toString());
        try (var db =
                java.sql.DriverManager.getConnection(
                        "jdbc:filegdb:" + work.resolve("database.gdb"))) {
            assertEquals("1", DbTestSupport.scalar(db, "SELECT count(*) FROM parcel"));
            assertEquals("North", DbTestSupport.scalar(db, "SELECT badge FROM parcel"));
            assertEquals("1", DbTestSupport.scalar(db, "SELECT count(*) FROM T_ILI2DB_BASKET"));
        }
    }
}
