package guru.interlis.db;

import static guru.interlis.db.DatabaseCommand.Profile.ILI2PG;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.parallel.Isolated;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.TimeZone;

/** Add the third backend to the same isolated replay created by tools/filegdb_corpus.py. */
@Isolated("Uses UTC as the JVM default during replay")
@EnabledIfEnvironmentVariable(named = "FILEGDB_CORPUS", matches = ".+")
final class FileGdbPostgisCorpusTest {
    @Test
    void replay() throws Exception {
        Path root = Path.of(System.getenv("FILEGDB_CORPUS"));
        var original = TimeZone.getDefault();
        int count = 0;
        try (var server = new PostgisTestServer()) {
            TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
            Path output = Files.createDirectory(root.resolve("postgis"));
            for (int i = 0; i < 4; i++) {
                for (String line : Files.readAllLines(root.resolve("jobs" + i + ".tsv"))) {
                    String[] fields = line.split("\t");
                    Path dir = output.resolve(fields[0]);
                    var db = server.target(dir);
                    var runner = new FileGdbCorpus(ILI2PG, db.referenceOptions());
                    String result = runner.job(dir, fields);
                    Files.writeString(dir.resolve("status"), result);
                    // Limit catalog growth on the test container's tmpfs.
                    try (var c = db.connect();
                            var stmt = c.createStatement()) {
                        stmt.execute("DROP SCHEMA IF EXISTS " + db.schema() + " CASCADE");
                    }
                    count++;
                }
            }
        } finally {
            TimeZone.setDefault(original);
        }
        assertEquals(344, count);
    }
}
