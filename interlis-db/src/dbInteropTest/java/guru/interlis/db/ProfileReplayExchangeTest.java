package guru.interlis.db;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.util.List;

import static guru.interlis.db.DbTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;

final class ProfileReplayExchangeTest extends DistributionJob {
    private static final PostgisTestServer SERVER = new PostgisTestServer();
    ProfileReplayExchangeTest() { super(SERVER); }
    @AfterAll static void close() { SERVER.close(); }

    @Test void geoPackage() throws Exception { exercise(false); }
    @Test void postgis() throws Exception { exercise(true); }

    private void exercise(boolean pg) throws Exception {
        setup(pg, "replay", "Simple23.ili", "Simple23a.xtf");
        for (boolean original : List.of(true, false)) {
            db = db.peer("seed" + sequence);
            run(original, 0, "--schemaimport", "--createTidCol", "--createBasketCol", "Simple23.ili");
            String ini = sequence + ".ini";
            run(original, 0, "--exportMetaConfig", "--models", "Simple23", "--metaConfig", ini);
            assertTrue(Files.readString(work.resolve(ini)).contains("disableValidation=true"));
            db = db.peer("read" + sequence);
            run(!original, 0, "--schemaimport", "--metaConfig", ini, "Simple23.ili");
            String log = run(!original, 0, "--import", "--importTid", "--importBid", "--dataset", "main",
                    "--metaConfig", ini, "Simple23a.xtf");
            if (original) assertTrue(log.contains("disables validation"), log);
            String file = sequence + ".xtf";
            log = run(!original, 0, "--export", "--exportTid", "--models", "Simple23", "--metaConfig", ini, file);
            if (original) assertTrue(log.contains("disables validation"), log);
            String xml = Files.readString(work.resolve(file));
            assertTrue(xml.contains("TID=\"o1\"") && xml.contains(">gugus<"), xml);
            log = run(!original, 0, "--validate", "--models", "Simple23", "--metaConfig", ini);
            if (original) assertTrue(log.contains("ignores disableValidation=true"), log);
            run(!original, 0, "--validate", "--models", "Simple23", "--disableValidation=false");
            if (!pg) invalidText(ini, file);
        }
    }

    private void invalidText(String ini, String file) throws Exception {
        String tooLong = "x".repeat(61);
        try (var sql = db.connect()) {
            execute(sql, "UPDATE " + db.table("classa1") + " SET attr1='" + tooLong + "'");
        }
        run(true, 0, "--validate", "--models", "Simple23", "--metaConfig", ini);
        String error = run(false, 1, "--validate", "--models", "Simple23", "--metaConfig", ini);
        assertTrue(error.contains("ignores disableValidation=true") && error.contains("Validation failed"), error);
        for (boolean reader : List.of(true, false)) {
            run(reader, 1, "--validate", "--models", "Simple23", "--metaConfig", ini, "--disableValidation=false");
        }
        String previous = Files.readString(work.resolve(file));
        error = run(false, 1, "--export", "--models", "Simple23", "--metaConfig", ini, "--disableValidation=false", file);
        assertTrue(error.contains("Validation failed") && !error.contains("disables validation"), error);
        assertEquals(previous, Files.readString(work.resolve(file)));
        String log = run(false, 0, "--export", "--models", "Simple23", "--metaConfig", ini, file);
        assertTrue(log.contains("disables validation"), log);
        assertTrue(Files.readString(work.resolve(file)).contains(tooLong));
    }
}
