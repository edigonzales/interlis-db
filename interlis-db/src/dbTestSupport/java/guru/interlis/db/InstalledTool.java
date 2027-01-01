package guru.interlis.db;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;

/** The original uses its unmodified JAR. The product always runs the script extracted from the test ZIP. */
final class InstalledTool {
    static final ScopedValue<String> DYNAMIC_CASE = ScopedValue.newInstance();

    private InstalledTool() { }

    static Path script(String backend) {
        return Path.of(System.getProperty("interlis.db.install", System.getProperty("interlis.db.scripts")), backend, "bin",
                "interlis-db-" + backend + (System.getProperty("os.name").startsWith("Windows") ? ".bat" : ""));
    }

    static ProcessBuilder process(boolean original, List<String> reference, Path work) throws IOException {
        int jar = reference.indexOf("-jar") + 1;
        String name = Path.of(reference.get(jar)).getFileName().toString();
        String backend = name.startsWith("ili2pg-") ? "postgis" : name.startsWith("ili2duckdb-") ? "duckdb" : "gpkg";
        if (original) {
            evidence(work, backend, true, reference.subList(jar + 1, reference.size()));
            var builder = new ProcessBuilder(reference);
            builder.environment().remove("INTERLIS_DB_PASSWORD");
            return builder;
        }
        var job = FixtureArguments.product(backend, reference.subList(jar + 1, reference.size()));
        var builder = product(work, backend, job);
        for (String option : reference.subList(0, jar - 1)) {
            if (option.startsWith("-Xmx") || option.startsWith("-Duser.home="))
                builder.environment().merge("JAVA_OPTS", option, (a, b) -> a + " \"" + b + "\"");
        }
        if (reference.getFirst().endsWith("/time")) {
            builder.command().addAll(0, reference.subList(0, reference.indexOf(Path.of(System.getProperty("java.home"), "bin", "java").toString())));
        }
        return builder;
    }

    static ProcessBuilder product(Path work, String backend, FixtureArguments.Invocation job) throws IOException {
        var command = new ArrayList<>(List.of(script(backend).toString()));
        command.addAll(job.args());
        evidence(work, backend, false, job.args());
        var builder = new ProcessBuilder(command);
        builder.environment().put("JAVA_HOME", System.getProperty("java.home"));
        builder.environment().put("JAVA_OPTS", "-XX:TieredStopAtLevel=1");
        builder.environment().remove("INTERLIS_DB_PASSWORD");
        if (job.password() != null) builder.environment().put("INTERLIS_DB_PASSWORD", job.password());
        return builder;
    }

    /** Mixed JDBC fixtures use the same installed process as the archive comparisons. */
    static DbTestSupport.CliResult run(DbTestSupport.Target target, List<String> args) {
        try {
            var log = Files.createTempFile("interlis-db-", ".log");
            try {
                var builder = product(target.file != null ? target.file : Path.of(target.schema),
                        target.postgis ? "postgis" : "gpkg", new FixtureArguments.Invocation(args, target.password));
                var process = builder.redirectErrorStream(true).redirectOutput(log.toFile()).start();
                try {
                    if (!process.waitFor(120, java.util.concurrent.TimeUnit.SECONDS))
                        throw new AssertionError("Installed command timed out: " + args.getFirst());
                    return new DbTestSupport.CliResult(process.exitValue(), DbTestSupport.logText(log, target.password));
                } finally {
                    if (process.isAlive()) process.destroyForcibly().waitFor(5, java.util.concurrent.TimeUnit.SECONDS);
                }
            } finally {
                Files.deleteIfExists(log);
            }
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }

    // Only enumerated argument values, no credentials, local paths or exception texts in the comparison index.
    private static synchronized void evidence(Path work, String backend, boolean original, List<String> args) throws IOException {
        var caller = DYNAMIC_CASE.isBound() ? DYNAMIC_CASE.get() : StackWalker.getInstance().walk(frames -> frames.filter(f -> f.getClassName().endsWith("Test"))
                .map(f -> f.getClassName() + "." + f.getMethodName()).reduce((inner, outer) -> outer).orElse("fixture"));
        var flags = new ArrayList<String>();
        for (int i = 0; i < args.size(); i++) {
            String arg = args.get(i);
            if (Set.of("--dbpwd", "--dbusr", "--db-user", "--db-url", "--db-params", "--dbparams").contains(arg)) {
                i++;
            } else if (arg.matches("--[A-Za-z0-9_-]+(=(true|false))?")) {
                flags.add(arg);
                if (Set.of("--mapping", "--schema-mode", "--inheritance", "--export-id", "--enum-tables",
                        "--sql-nullability", "--default-epsg").contains(arg) && i + 1 < args.size()
                        && args.get(i + 1).matches("[a-z0-9-]+")) flags.add(args.get(++i));
            }
        }
        var row = String.join("\t", caller, backend, work.getFileName().toString(),
                original ? System.getProperty("ili2db.reference.version") : System.getProperty("interlis.db.version"),
                original ? "java -jar " + (backend.equals("postgis") ? "ili2pg" : "ili2" + backend) : "interlis-db-" + backend + " " + args.getFirst(), String.join(" ", flags));
        Files.writeString(Path.of(System.getProperty("interlis.db.calls")), row + "\n",
                StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }
}
