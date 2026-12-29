package guru.interlis.db;

import guru.interlis.db.DbTestSupport.Target;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.nio.file.Path;

import static guru.interlis.db.DbTestSupport.postgisContainer;

final class PostgisTestServer implements AutoCloseable {
    enum Backend { GEOPACKAGE, POSTGIS }

    private PostgreSQLContainer postgres;

    Target target(Path file, Backend backend) {
        return BackendTestFactory.isolated(file, backend, this);
    }

    Target target(Path file) {
        return target(file, Backend.POSTGIS);
    }

    synchronized PostgreSQLContainer container() {
        if (postgres == null) {
            var container = postgisContainer();
            try {
                container.start();
            } catch (RuntimeException | Error failure) {
                try {
                    container.close();
                } catch (RuntimeException cleanup) {
                    failure.addSuppressed(cleanup);
                }
                throw failure;
            }
            postgres = container;
        }
        return postgres;
    }

    @Override
    public synchronized void close() {
        if (postgres != null) postgres.close();
    }
}
