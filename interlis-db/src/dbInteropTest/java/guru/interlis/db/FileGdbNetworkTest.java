package guru.interlis.db;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

@EnabledIfSystemProperty(named = "filegdb", matches = "true")
final class FileGdbNetworkTest {
    @Test
    void rollbackAndRetry(@TempDir Path work) throws Exception {
        var job = new FileGdbJob(work);
        job.timeoutSeconds = 900;
        NetworkExchangeTest.generate(work);
        job.run(
                0,
                "--schemaimport",
                "--createBasketCol",
                "--createTidCol",
                "--createImportTabs",
                "--createFkIdx",
                "--createGeomIdx",
                "--defaultSrsCode",
                "2056",
                "Network.ili");
        // Reach database reference resolution even with a missing final target.
        String error =
                job.run(
                        1,
                        "--import",
                        "--disableValidation",
                        "--importTid",
                        "--importBid",
                        "--dataset",
                        "survey",
                        "bad.xtf");
        assertTrue(error.contains("s5000"), error);
        try (var connection = job.open()) {
            for (String table :
                    List.of(
                            "site",
                            "asset",
                            "t_ili2db_dataset",
                            "t_ili2db_basket",
                            "t_ili2db_import",
                            "t_ili2db_import_basket")) {
                assertEquals(
                        "0",
                        DbTestSupport.scalar(connection, "SELECT count(*) FROM " + table),
                        table);
            }
        }
        job.run(0, "--import", "--importTid", "--importBid", "--dataset", "survey", "network.xtf");
        assertEquals(
                "5000",
                job.scalar(
                        "SELECT count(*) FROM asset a JOIN site s ON a.refsite=s.t_id "
                                + "AND s.t_basket=a.t_basket WHERE s.location IS NOT NULL"));
        job.run(0, "--export", "--dataset", "survey", "--exportTid", "out.xtf");
        NetworkExchangeTest.verifyTransfer(work, "out.xtf");
    }
}
