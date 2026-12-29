package guru.interlis.db;

import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;

/** Classpath entry point for the Ili2pg compatibility distribution. */
public final class Ili2pg {
    private Ili2pg() { }

    public static void main(String[] args) {
        System.exit(Ili2dbCli.run(DatabaseCommand.Profile.ILI2PG, args,
                new PrintWriter(System.err, true, StandardCharsets.UTF_8), Thread.currentThread()::isInterrupted));
    }
}
