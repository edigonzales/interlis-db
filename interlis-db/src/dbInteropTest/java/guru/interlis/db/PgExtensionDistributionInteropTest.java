package guru.interlis.db;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

import static guru.interlis.db.DbTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;

/** Each probe uses a fresh target, separate from the container's preconfigured database. */
final class PgExtensionDistributionInteropTest extends DistributionJob {
    private static final PostgisTestServer SERVER = new PostgisTestServer();
    PgExtensionDistributionInteropTest() { super(SERVER); }
    @AfterAll static void close() { SERVER.close(); }

    private String database;
    private String user;

    @Override List<String> connectionOptions() {
        var args = new ArrayList<>(db.referenceOptions());
        args.set(args.indexOf("--dbdatabase") + 1, database);
        args.set(args.indexOf("--dbusr") + 1, user);
        return args;
    }

    private Connection fresh(String name) throws SQLException {
        database = name;
        user = db.user;
        try (var admin = db.connect()) {
            execute(admin, "CREATE DATABASE " + name + " TEMPLATE template0");
        }
        var pg = db.postgres;
        return DriverManager.getConnection("jdbc:postgresql://" + pg.getHost() + ":" + pg.getFirstMappedPort()
                + "/" + database, user, db.password);
    }

    private void state(Connection sql, String extensions, boolean created) throws SQLException {
        assertEquals(extensions, scalar(sql, "SELECT string_agg(extname,',' ORDER BY extname) FROM pg_extension"
                + " WHERE extname IN ('postgis','uuid-ossp')"));
        assertEquals(created, scalar(sql, "SELECT to_regclass('" + db.schema() + ".classa1')") != null);
    }

    @Test void explicitSetupPrecedesTheJobTransaction() throws Exception {
        setup(true, "pgsetup", "Simple23.ili", "Simple23a.xtf");
        Files.writeString(work.resolve("fail.sql"), "INSERT INTO missing_probe_table (n) VALUES (1);");
        for (boolean original : List.of(true, false)) {
            try (var sql = fresh("empty" + original)) {
                run(original, 1, "--schemaimport", "Simple23.ili");
                state(sql, null, false);
                run(original, 1, "--schemaimport", "--setupPgExt=false", "Simple23.ili");
                state(sql, null, false);
                run(original, original ? 1 : 3, "--schemaimport", "--setupPgExt", "--postScript", "fail.sql", "Simple23.ili");
                state(sql, "postgis,uuid-ossp", false);
                run(original, 0, "--schemaimport", "--setupPgExt=true", "--createTidCol", "--createBasketCol", "Simple23.ili");
                state(sql, "postgis,uuid-ossp", true);
                run(!original, 0, "--schemaimport", "--setupPgExt", "--createTidCol", "--createBasketCol", "Simple23.ili");
                execute(sql, "DROP EXTENSION \"uuid-ossp\"");
                run(!original, 0, "--import", "--setupPgExt", "--dataset", "test", "--importTid", "--importBid", "Simple23a.xtf");
                state(sql, "postgis,uuid-ossp", true);
                for (boolean reader : List.of(true, false)) {
                    execute(sql, "DROP EXTENSION \"uuid-ossp\"");
                    run(reader, 0, "--validate", "--setupPgExt", "--dataset", "test");
                    state(sql, "postgis,uuid-ossp", true);
                    execute(sql, "DROP EXTENSION \"uuid-ossp\"");
                    String out = "read" + sequence + ".xtf";
                    run(reader, 0, "--export", "--setupPgExt", "--dataset", "test", "--exportTid", out);
                    state(sql, "postgis,uuid-ossp", true);
                    assertTrue(Files.readString(work.resolve(out)).contains("gugus"));
                }
                assertEquals("gugus", scalar(sql, "SELECT attr1 FROM " + db.table("classa1") + " WHERE t_ili_tid='o1'"));
            }
        }
    }

    @Test void failuresStopAtTheFailingExtension() throws Exception {
        setup(true, "pgfail", "Simple23.ili");
        try (var admin = db.connect()) {
            execute(admin, "CREATE ROLE restricted LOGIN PASSWORD '" + db.password.replace("'", "''") + "'");
        }
        for (boolean original : List.of(true, false)) {
            try (var sql = fresh("blocked" + original)) {
                user = "restricted";
                String denied = run(original, original ? 1 : 3, "--schemaimport", "--setupPgExt", "Simple23.ili");
                assertTrue(denied.contains("postgis"), denied);
                if (!original) assertTrue(denied.contains("42501"), denied);
                state(sql, null, false);
                user = db.user;
                execute(sql, "CREATE FUNCTION public.uuid_generate_v4() RETURNS uuid LANGUAGE sql AS 'SELECT NULL::uuid'");
                String conflict = run(original, original ? 1 : 3, "--schemaimport", "--setupPgExt", "Simple23.ili");
                assertTrue(conflict.contains("uuid-ossp"), conflict);
                state(sql, "postgis", false);
                execute(sql, "DROP FUNCTION public.uuid_generate_v4()");
                run(original, 0, "--schemaimport", "--setupPgExt", "Simple23.ili");
                state(sql, "postgis,uuid-ossp", true);
                execute(sql, "GRANT USAGE ON SCHEMA " + db.schema() + " TO restricted");
                execute(sql, "GRANT SELECT ON ALL TABLES IN SCHEMA " + db.schema() + " TO restricted");
                user = "restricted";
                run(original, 0, "--export", "--setupPgExt", "--models", "Simple23", "restricted" + sequence + ".xtf");
            }
        }
    }
}
