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

/** Replay the original post-V scripts on fresh reference layouts in addition to the two-way suites. */
@EnabledIfEnvironmentVariable(named = "ILI2DB_PROBES", matches = ".+")
final class ProbeExchangeTest extends DistributionJob {
    private static final PostgisTestServer SERVER = new PostgisTestServer();
    @AfterAll static void close() { SERVER.close(); }
    ProbeExchangeTest() { super(SERVER); }

    @Test void geoPackage() throws Exception { probes(false); }
    @Test void postgis() throws Exception { probes(true); }

    private final Path root = Path.of(System.getenv("ILI2DB_U_SOURCES"));
    private final Path report = Path.of(System.getenv("ILI2DB_PROBES"));

    private void probes(boolean pg) throws Exception {
        setup(pg, "probes");
        String backend = pg ? "ili2pg" : "ili2gpkg";
        for (String line : Files.readAllLines(report.resolve("cases.tsv"))) {
            String[] row = line.split("\\t", -1);
            if (!backend.equals(row[0])) continue;
            String job = row[1];
            var output = Files.createDirectory(report.resolve(backend + "-" + job));
            if (job.startsWith("mixed")) {
                for (boolean original : List.of(true, false)) {
                    db = db.peer("mixed" + sequence);
                    search = List.of(root.resolve("XtfVersion/repos").toString());
                    run(original, 0, "--import", "--doSchemaImport", "--createTidCol", "--createBasketCol",
                            "--importTid", "--importBid", root.resolve(row[4]).toString());
                    try (var sql = db.connect()) {
                        String version = job.substring(5);
                        assertEquals("a" + version, scalar(sql, "SELECT attr" + version + " FROM " + db.table("classa1")));
                    }
                }
            } else {
                boolean failure = row[7].equals("1");
                for (boolean original : List.of(true, false)) {

                    db = db.peer("probe" + sequence);
                    var ili = root.resolve(row[2]);
                    String model = row[3];
                    search = job.equals("meta") ? List.of(ili.getParent().toString(), root.toString()) : List.of(ili.getParent().toString());
                    var schema = new ArrayList<>(List.of("--schemaimport", "--models", model, "--createTidCol", "--createBasketCol"));
                    boolean extend = job.equals("mandatory") || job.equals("rowkey");
                    if (!extend) schema.addAll(List.of("--defaultSrsCode", "2056"));
                    if (!row[5].isBlank()) schema.addAll(List.of(row[5].split(" ")));
                    schema.add(ili.toString());
                    run(true, 0, schema.toArray(String[]::new));
                    search = List.of("%ILI_FROM_DB");
                    for (String file : row[4].split(";")) {
                        var args = new ArrayList<>(List.of("--import", "--importTid", "--importBid"));
                        if (row[6].equals("ja")) args.addAll(List.of("--models", model));
                        args.add(root.resolve(file).toString());
                        String log = run(extend || original, failure ? 1 : 0, args.toArray(String[]::new));
                        if (failure) assertTrue(log.contains(switch (job) {
                            case "label" -> "No value specified for parameter";
                            case "expand" -> "getDomainResolvingAll";
                            case "custom" -> "InternationalCodes_V1";
                            default -> throw new AssertionError(job);
                        }), log);
                    }
                    if (failure) break;
                    if (extend) {
                        search = List.of(root.resolve("Enum23").toString(), "%ILI_FROM_DB");
                        run(original, 0, "--schemaimport", "--models", "Enum23b", root.resolve("Enum23/Enum23b.ili").toString());
                        try (var sql = db.connect()) {
                            assertEquals("gugus", scalar(sql, "SELECT attr1 FROM " + db.table("classa1") + " WHERE t_ili_tid='o1'"));
                            assertEquals("0", scalar(sql, "SELECT count(*) FROM " + db.table("enum23btesta_classa1")));
                        }
                    } else {
                        for (boolean reader : List.of(true, false)) {
                            String file = (original ? "ref" : "db") + (reader ? "-ref.xtf" : "-db.xtf");
                            run(reader, 0, "--export", "--exportTid", "--models", model, output.resolve(file).toString());
                        }
                    }
                }
            }
            Files.createFile(output.resolve("complete"));
        }
    }
}
