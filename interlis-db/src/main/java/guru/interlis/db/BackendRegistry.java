package guru.interlis.db;

import guru.interlis.db.BackendProfile.Access;
import guru.interlis.execution.CancellationToken;

import java.io.IOException;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.Map;

/** Only complete adapters can be selected by the CLI. Secrets are supplied at open time. */
final class BackendRegistry {
    static final BackendRegistry STANDARD = new BackendRegistry(new GeoPackageBackend(), new PostgisBackend(), new DuckDbBackend(), new FileGdbBackend());

    private final Map<String, BackendProvider> providers;

    BackendRegistry(BackendProvider... entries) {
        var registered = new HashMap<String, BackendProvider>();
        for (var provider : entries) {
            String id = provider.profile().id();
            if (registered.putIfAbsent(id, provider) != null) throw new IllegalArgumentException("Duplicate backend " + id);
        }
        providers = Map.copyOf(registered);
    }

    java.util.List<String> available() {
        return providers.keySet().stream().filter(id -> {
            if (!id.equals("filegdb")) return true;
            try {
                java.sql.DriverManager.getDriver("jdbc:filegdb:probe.gdb");
                return true;
            } catch (SQLException absent) {
                return false;
            }
        }).sorted().toList();
    }

    BackendProvider require(String id) {
        var provider = providers.get(id);
        if (provider == null) throw new DbException("Unknown database backend: " + id);
        return provider;
    }

    Target bind(String id, ConnectionOptions options) {
        return new Target(require(id), options);
    }

    record ConnectionOptions(Path file, String url, String schema, String user, Map<String, String> parameters,
                             boolean setupPgExt) {
        ConnectionOptions(Path file, String url, String schema, String user, Map<String, String> parameters) {
            this(file, url, schema, user, parameters, false);
        }
        ConnectionOptions(Path file, String url, String schema, String user) {
            this(file, url, schema, user, Map.of());
        }
        int busyTimeout() { return Integer.parseInt(parameters.getOrDefault("busy_timeout", "5000")); }
        @Override public String toString() { return "ConnectionOptions[redacted]"; }
    }

    record Target(BackendProvider provider, ConnectionOptions options) {
        BackendProfile profile() { return provider.profile(); }

        Database open(Access access, String password) throws SQLException {
            profile().require(access);
            return provider.open(options, access, password);
        }

        void create(SchemaPlan plan, boolean indexes, String password, CancellationToken token)
                throws SQLException, IOException {
            create(plan, indexes, password, token, db -> { });
        }

        void create(SchemaPlan plan, boolean indexes, String password, CancellationToken token, BackendProvider.Work initial)
                throws SQLException, IOException {
            profile().validate(Access.CREATE, plan.mapping(), indexes);
            token.throwIfCancellationRequested();
            provider.create(options, plan, indexes, password, token, initial);
        }
    }
}
