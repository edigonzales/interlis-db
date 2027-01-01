package guru.interlis.db;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import guru.interlis.execution.CancellationToken;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class CommandOutcomeTest {
    @TempDir Path work;

    private JsonObject run(int code, PrintWriter err, String action, String... args) {
        var argv = new ArrayList<>(List.of(action, "--json", "--offline",
                "--db-file", work.resolve("checks.gpkg").toString(), "--repository", work.toString()));
        argv.addAll(List.of(args));
        var stdout = new StringWriter();
        int actual = Main.run("gpkg", argv.toArray(String[]::new), new PrintWriter(stdout), err, null, CancellationToken.none());
        var result = JsonParser.parseString(stdout.toString()).getAsJsonObject();
        assertEquals(code, actual, result::toString);
        assertEquals(code, result.get("exitCode").getAsInt());
        return result;
    }

    @org.junit.jupiter.api.Tag("gpkg")
    @Test void reportsRollbackAndCommitSeparatelyFromValidationAndLogFailures() throws Exception {
        var f = new ProfileFixtures(work, 23);
        var source = f.source("Checks", "CLASS Item = assetcode : MANDATORY TEXT*10; UNIQUE assetcode; END Item;");
        var first = f.data("Checks", "one", f.object("Checks", "Item", "one", "<assetcode>x</assetcode>")).toString();
        var second = f.data("Checks", "two", f.object("Checks", "Item", "two", "<assetcode>x</assetcode>")).toString();
        var err = new PrintWriter(new StringWriter());
        var text = work.resolve("job.log");
        var xml = work.resolve("job.xtf");
        var schema = run(0, err, "schemaimport", "--create-basket-col", "--create-tid-col", "--verbose",
                "--log", text.toString(), "--xtflog", xml.toString(), source.toString());
        assertEquals("committed", schema.get("commit").getAsString());
        assertTrue(Files.readString(text).contains("schemaimport done"));
        assertTrue(Files.readString(xml).contains("IliVErrors.ErrorLog"));
        var invalid = run(1, err, "import", first, second);
        assertEquals("rolled-back", invalid.get("commit").getAsString());
        assertEquals("rejected", invalid.get("validation").getAsString());
        var open = run(5, err, "import", "--basket", "one-basket", first, second);
        assertEquals("incomplete", open.get("validation").getAsString());
        assertEquals("rolled-back", open.get("commit").getAsString());
        err.close();
        var late = run(3, err, "import", "--dataset", "main", first);
        assertEquals("committed", late.get("commit").getAsString());
        run(0, new PrintWriter(new StringWriter()), "validate", "--dataset", "main");
    }
}
