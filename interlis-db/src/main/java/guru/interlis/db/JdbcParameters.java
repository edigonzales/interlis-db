package guru.interlis.db;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

/** Non-routing JDBC settings. Credentials leave the properties map before a request is constructed. */
record JdbcParameters(String user, String password, Map<String, String> properties) {
    @Override public String toString() { return "JdbcParameters[redacted]"; }

    static JdbcParameters read(BackendProvider provider, Path file) throws IOException {
        if (file == null) return new JdbcParameters(null, null, Map.of());
        var properties = new Properties();
        try (var reader = Files.newBufferedReader(file)) {
            properties.load(reader);
        }
        var profile = provider.profile();
        boolean postgres = profile == PostgisBackend.PROFILE;
        String user = postgres ? (String) properties.remove("user") : null;
        String password = postgres ? (String) properties.remove("password") : null;
        var result = new LinkedHashMap<String, String>();
        for (var key : properties.stringPropertyNames()) {
            var value = properties.getProperty(key);
            boolean valid = switch (key) {
                case "busy_timeout" -> (profile == GeoPackageBackend.PROFILE
                        || profile == FileGdbBackend.PROFILE) && unsigned(value);
                case "threads" -> profile == DuckDbBackend.PROFILE && unsigned(value) && Integer.parseInt(value) > 0;
                case "connectTimeout", "socketTimeout", "loginTimeout", "defaultRowFetchSize", "prepareThreshold" ->
                        postgres && unsigned(value);
                case "ApplicationName" -> postgres && !value.isBlank();
                case "tcpKeepAlive", "reWriteBatchedInserts", "ssl" ->
                        postgres && Set.of("true", "false").contains(value);
                case "sslmode" -> postgres && Set.of("disable", "allow", "prefer", "require", "verify-ca", "verify-full").contains(value);
                case "sslrootcert", "sslcert", "sslkey" -> postgres && !value.isBlank();
                default -> false;
            };
            if (!valid) throw new DbException("Unsupported or invalid JDBC property in the JDBC parameters");
            result.put(key, value);
        }
        return new JdbcParameters(user, password, Map.copyOf(result));
    }

    private static boolean unsigned(String value) {
        return value.matches("[0-9]{1,10}") && Long.parseLong(value) <= Integer.MAX_VALUE;
    }
}
