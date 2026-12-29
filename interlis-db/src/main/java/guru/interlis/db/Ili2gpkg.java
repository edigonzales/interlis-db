package guru.interlis.db;

import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;

/** Classpath entry point for the Ili2gpkg compatibility distribution. */
public final class Ili2gpkg {
    private Ili2gpkg() { }

    public static void main(String[] args) {
        System.exit(Ili2dbCli.run(DatabaseCommand.Profile.ILI2GPKG, args,
                new PrintWriter(System.err, true, StandardCharsets.UTF_8), Thread.currentThread()::isInterrupted));
    }
}
