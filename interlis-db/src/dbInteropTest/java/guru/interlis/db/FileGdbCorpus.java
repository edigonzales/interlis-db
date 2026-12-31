package guru.interlis.db;

import guru.interlis.db.DatabaseCommand.Profile;

import java.io.PrintWriter;
import java.nio.file.*;
import java.util.*;

/** Local differential checks against the GeoPackage adapter from the same build. */
public record FileGdbCorpus(Profile profile, List<String> connection) {
    private int run(Path dir, String model, Path source, String... args) throws Exception {
        var options = new ArrayList<>(connection);
        if (profile != Profile.ILI2PG) {
            options.addAll(
                    List.of(
                            "--dbfile",
                            dir.resolve(profile == Profile.ILI2GPKG ? "test.gpkg" : "test.gdb")
                                    .toString()));
        }
        options.addAll(
                List.of(
                        "--models",
                        model,
                        "--modeldir",
                        args[0].equals("--schemaimport")
                                ? source.getParent().toString()
                                : "%ILI_FROM_DB"));
        options.addAll(List.of(args));
        try (var log =
                new PrintWriter(
                        Files.newBufferedWriter(dir.resolve(args[0].substring(2) + ".log")))) {
            return Ili2dbCli.run(
                    profile,
                    options.toArray(String[]::new),
                    log,
                    Thread.currentThread()::isInterrupted);
        }
    }

    String job(Path dir, String[] fields) throws Exception {
        Files.createDirectories(dir);
        String model = fields[1];
        Path source = Path.of(fields[2]);
        var schema = new ArrayList<>(List.of("--schemaimport"));
        if (fields[0].startsWith("Profil"))
            schema.addAll(
                    List.of(
                            "--noSmartMapping",
                            "--sqlEnableNull",
                            "--defaultSrsAuth",
                            "EPSG",
                            "--defaultSrsCode",
                            "2056"));
        schema.add(source.toString());
        if (run(dir, model, source, schema.toArray(String[]::new)) != 0) return "schema";
        var disable = "--disableValidation=" + fields[0].endsWith("-off");
        if (fields.length == 4 && run(dir, model, source, "--import", disable, fields[3]) != 0)
            return "import";
        if (run(dir, model, source, "--export", disable, dir.resolve("result.xtf").toString()) != 0)
            return "export";
        return "OK";
    }

    public static void main(String[] args) throws Exception {
        Path output = Path.of(args[1]);
        for (String line : Files.readAllLines(Path.of(args[0]))) {
            var fields = line.split("\t");
            var dir = Files.createDirectory(output.resolve(fields[0]));
            String gp =
                    new FileGdbCorpus(Profile.ILI2GPKG, List.of()).job(dir.resolve("gpkg"), fields);
            String fg =
                    new FileGdbCorpus(Profile.ILI2FILEGDB, List.of())
                            .job(dir.resolve("filegdb"), fields);
            Files.writeString(dir.resolve("status"), gp + " " + fg);
            System.out.println(fields[0] + " " + gp + " " + fg);
        }
    }
}
