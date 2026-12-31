package guru.interlis.db;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.*;

/** One fresh schema, one import and both readers on that exact database. */
record TransferReplay(Path directory, TestDatabase db, Path installation, String name, String model) {
    private static final List<String> TOOLS = List.of("reference", "replacement");

    String measure(String[] job) throws Exception {
        var result = new ArrayList<>(List.of(installation.getFileName().toString(), job[0], job[1], job[5], job[6]));
        var flags = new ArrayList<>(List.of(job).subList(7, job.length));
        flags.add(job[3]);
        var schema = run(job[5], "schemaimport", Path.of(job[3]).getParent().toString(), flags);
        result.add(schema);
        if (schema.equals("OK")) {
            var before = identities();
            var imported = run(job[6], "import", "%ILI_FROM_DB", transferFlags(job[0], job[4]));
            result.add(imported);
            var after = identities();
            Files.write(directory.resolve("rows.tsv"), after);
            if (imported.equals("OK")) {
                for (var reader : TOOLS) {
                    result.add(run(reader, "export", "%ILI_FROM_DB", transferFlags(job[0], reader + ".xtf")));
                }
                assertEquals(after, identities(), directory.toString());
            } else assertEquals(before, after, directory.toString());
        }
        while (result.size() < 9) result.add("");
        if (db.postgis) {
            try (var sql = db.connect()) {
                DbTestSupport.execute(sql, "drop schema if exists " + db.schema + " cascade");
            }
        }
        return String.join(",", result) + "\n";
    }

    private List<String> transferFlags(String profile, String file) {
        return profile.endsWith("-off") ? List.of("--disableValidation", file) : List.of(file);
    }

    private String run(String tool, String operation, String modeldir, List<String> flags) throws Exception {
        var command = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-Xmx384m", "-XX:TieredStopAtLevel=1", "--enable-native-access=ALL-UNNAMED",
                "-Duser.home=" + directory, "-jar", installation.resolve(tool).resolve(name + ".jar").toString(),
                "--" + operation));
        command.addAll(db.referenceOptions());
        command.addAll(List.of("--modeldir", modeldir, "--models", model));
        command.addAll(flags);
        var log = directory.resolve(operation + "-" + tool + ".log");
        return SchemaReplayTest.launch(directory, log, command, tool.equals("reference")) == 0 ? "OK" : "Fehler";
    }

    // Only rows in newly created tables with technical keys can justify remapping numeric IDs.
    private List<String> identities() throws Exception {
        var result = new ArrayList<String>();
        try (var sql = db.connect(); var statement = sql.createStatement()) {
            var tables = new TreeSet<String>();
            var query = db.postgis ? "select table_name from information_schema.columns where column_name='t_id'"
                    + " and table_schema='" + db.schema + "'"
                    : "select s.name from sqlite_schema s join pragma_table_info(s.name) c"
                    + " where s.type='table' and lower(c.name)='t_id'";
            try (var rows = statement.executeQuery(query)) {
                while (rows.next()) tables.add(rows.getString(1));
            }
            for (var table : tables) {
                try (var rows = statement.executeQuery("select * from " + db.table("\"" + table.replace("\"", "\"\"") + "\"") + " order by t_id")) {
                    var metadata = rows.getMetaData();
                    int oid = 0;
                    for (int i = 1; i <= metadata.getColumnCount(); i++) {
                        if ("t_ili_tid".equalsIgnoreCase(metadata.getColumnName(i))) oid = i;
                    }
                    while (rows.next()) {
                        String tid = oid == 0 ? null : rows.getString(oid);
                        result.add(table + "\t" + rows.getLong("t_id") + "\t" + (tid == null ? "" : tid));
                    }
                }
            }
        }
        return result;
    }
}
