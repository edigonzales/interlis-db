package guru.interlis.db;

import guru.interlis.db.PostgisTestServer.Backend;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.nio.file.Path;
import java.util.UUID;

/** Shared targets for storage and reference-tool tests. A server is only started on demand. */
final class BackendTestFactory {
    private BackendTestFactory() { }

    record Configuration(Path file, PostgreSQLContainer postgres, String schema) {
        Backend backend() { return postgres == null ? Backend.GEOPACKAGE : Backend.POSTGIS; }
        String url() { return postgres == null ? "jdbc:sqlite:" + file : postgres.getJdbcUrl(); }
        String user() { return postgres == null ? "" : postgres.getUsername(); }
        String password() { return postgres == null ? "" : postgres.getPassword(); }
    }

    static Configuration reference(Path work, PostgreSQLContainer postgres, String name, String scope) {
        return new Configuration(work.resolve(name + ".gpkg"), postgres, "db_interop_" + scope + name);
    }

    static BackendRegistry.Target duckdb(Path work) {
        return BackendRegistry.STANDARD.bind("duckdb",
                new BackendRegistry.ConnectionOptions(work.resolve("places.duckdb"), null, "survey", null));
    }

    static DbTestSupport.Target isolated(Path file, Backend backend, PostgisTestServer server) {
        // Drop schemas with the container so concurrent readers can use the shared PostGIS catalog.
        return switch (backend) {
            case GEOPACKAGE -> new DbTestSupport.Target(file, null, "geo_package");
            case POSTGIS -> new DbTestSupport.Target(file, server.container(),
                    "db_test_" + UUID.randomUUID().toString().replace("-", ""));
        };
    }
}
