package guru.interlis.db;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

/** Non-routing JDBC settings. Credentials leave the properties map before a request is constructed. */
final class JdbcParameters {
    private JdbcParameters() { }

    static Map<String, String> read(DatabaseCommand.Profile profile, Map<String, String> cli) throws IOException {
        if (!cli.containsKey("--dbparams")) return Map.of();
        var properties = new Properties();
        try (var reader = Files.newBufferedReader(Path.of(cli.get("--dbparams")))) {
            properties.load(reader);
        }
        boolean postgres = profile == DatabaseCommand.Profile.ILI2PG;
        if (postgres) {
            if (properties.containsKey("user")) cli.putIfAbsent("--dbusr", (String) properties.remove("user"));
            if (properties.containsKey("password")) cli.putIfAbsent("--dbpwd", (String) properties.remove("password"));
        }
        var result = new LinkedHashMap<String, String>();
        for (var key : properties.stringPropertyNames()) {
            var value = properties.getProperty(key);
            boolean valid = switch (key) {
                case "busy_timeout" -> (profile == DatabaseCommand.Profile.ILI2GPKG
                        || profile == DatabaseCommand.Profile.ILI2FILEGDB) && unsigned(value);
                case "threads" -> profile == DatabaseCommand.Profile.ILI2DUCKDB && unsigned(value) && Integer.parseInt(value) > 0;
                case "connectTimeout", "socketTimeout", "loginTimeout", "defaultRowFetchSize", "prepareThreshold" ->
                        postgres && unsigned(value);
                case "ApplicationName" -> postgres && !value.isBlank();
                case "tcpKeepAlive", "reWriteBatchedInserts", "ssl" ->
                        postgres && Set.of("true", "false").contains(value);
                case "sslmode" -> postgres && Set.of("disable", "allow", "prefer", "require", "verify-ca", "verify-full").contains(value);
                case "sslrootcert", "sslcert", "sslkey" -> postgres && !value.isBlank();
                default -> false;
            };
            if (!valid) throw new DbException("Unsupported or invalid JDBC property in --dbparams");
            result.put(key, value);
        }
        return Map.copyOf(result);
    }

    private static boolean unsigned(String value) {
        return value.matches("[0-9]{1,10}") && Long.parseLong(value) <= Integer.MAX_VALUE;
    }
}
