package guru.interlis.db;


import java.nio.file.*;
import java.util.*;

/** Local differential checks against the GeoPackage adapter from the same build. */
public record FileGdbCorpus(String backend, List<String> connection, String password) {
    private int run(Path dir, String model, Path source, String... args) throws Exception {
        var command = new ArrayList<String>();
        var windows = System.getProperty("os.name").startsWith("Windows");
        command.add(Path.of(System.getProperty("interlis.db.install"), "bin",
                windows ? "interlis-db.bat" : "interlis-db").toString());
        command.addAll(List.of(args[0], "--backend", backend, "--model", model, "--repository",
                args[0].equals("schemaimport") ? source.getParent().toString() : "%ILI_FROM_DB"));
        if (backend.equals("postgis")) command.addAll(connection);
        else command.addAll(List.of("--db-file", dir.resolve(backend.equals("gpkg") ? "test.gpkg" : "test.gdb").toString()));
        command.addAll(List.of(args).subList(1, args.length));
        var builder = new ProcessBuilder(command).directory(dir.toFile()).redirectErrorStream(true)
                .redirectOutput(dir.resolve(args[0] + ".log").toFile());
        if (password != null) builder.environment().put("INTERLIS_DB_PASSWORD", password);
        builder.environment().put("JAVA_OPTS", "-XX:TieredStopAtLevel=1 -Xmx384m -Duser.timezone=UTC");
        var process = builder.start();
        try {
            if (!process.waitFor(180, java.util.concurrent.TimeUnit.SECONDS)) throw new java.io.IOException("Timeout");
            return process.exitValue();
        } finally {
            if (process.isAlive()) process.destroyForcibly();
        }
    }

    @Override public String toString() { return backend; }

    String job(Path dir, String[] fields) throws Exception {
        Files.createDirectories(dir);
        String model = fields[1];
        Path source = Path.of(fields[2]);
        var schema = new ArrayList<>(List.of("schemaimport"));
        if (fields[0].startsWith("Profil"))
            schema.addAll(
                    List.of(
                            "--mapping", "none",
                            "--sql-nullability", "nullable",
                            "--default-srs-auth",
                            "EPSG",
                            "--default-epsg",
                            "2056"));
        schema.add(source.toString());
        if (run(dir, model, source, schema.toArray(String[]::new)) != 0) return "schema";
        var disable = "--disable-validation=" + fields[0].endsWith("-off");
        if (fields.length == 4 && run(dir, model, source, "import", disable, fields[3]) != 0)
            return "import";
        if (run(dir, model, source, "export", disable, "--output", dir.resolve("result.xtf").toString()) != 0)
            return "export";
        return "OK";
    }

    public static void main(String[] args) throws Exception {
        Path output = Path.of(args[1]);
        for (String line : Files.readAllLines(Path.of(args[0]))) {
            var fields = line.split("\t");
            var dir = Files.createDirectory(output.resolve(fields[0]));
            String gp =
                    new FileGdbCorpus("gpkg", List.of(), null).job(dir.resolve("gpkg"), fields);
            String fg =
                    new FileGdbCorpus("filegdb", List.of(), null)
                            .job(dir.resolve("filegdb"), fields);
            Files.writeString(dir.resolve("status"), gp + " " + fg);
            System.out.println(fields[0] + " " + gp + " " + fg);
        }
    }
}
