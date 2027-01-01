package guru.interlis.db;

import java.io.IOException;
import java.nio.file.Files;
import java.util.*;

import static guru.interlis.db.CommandLineParser.Parsed;

/** Bind once. The password is supplied separately to the execution host. */
record CommandTarget(BackendRegistry.Target target, String password) {
    @Override public String toString() { return target.profile().id(); }

    static CommandTarget resolve(BackendRegistry registry, Parsed args, Map<JobOption, String> settings,
                                 String password) throws IOException {
        var provider = registry.require(args.backend());
        var profile = provider.profile();
        var pg = profile == PostgisBackend.PROFILE;
        var schema = args.get("db-schema");
        if (schema != null && (schema.indexOf('\0') >= 0 || schema.isBlank())) throw new DbException("Invalid schema");
        var jdbc = JdbcParameters.read(provider, args.path("db-params"));
        if (pg) {
            reject(args, "db-file");
            var user = args.has("db-user") ? args.get("db-user") : jdbc.user();
            if (user == null || user.isBlank()) throw new DbException("Missing database user");
            var options = new BackendRegistry.ConnectionOptions(null, postgresUrl(args), schema, user,
                    jdbc.properties(), args.enabled("setup-pg-extensions"), args.enabled("offline"));
            return new CommandTarget(new BackendRegistry.Target(provider, options), password == null ? jdbc.password() : password);
        }
        reject(args, "db-url", "db-host", "db-name", "db-port", "db-user", "setup-pg-extensions");
        if (provider.defaultFileSchema() == null) reject(args, "db-schema");
        if (schema == null) schema = provider.defaultFileSchema();
        var file = args.path("db-file");
        if (file == null || file.getFileName() == null) throw new DbException("Expected --db-file");
        var properties = new LinkedHashMap<>(jdbc.properties());
        if (profile == FileGdbBackend.PROFILE) {
            if (!file.toString().toLowerCase(Locale.ROOT).endsWith(".gdb") || Files.isRegularFile(file))
                throw new DbException("Expected FileGDB directory ending in .gdb");
            var disabled = settings.get(JobOption.DISABLE_GEOMETRY_FIELDS);
            if (disabled != null) properties.put("measurements", Boolean.toString(!Boolean.parseBoolean(disabled)));
        } else if (Files.isDirectory(file)) throw new DbException("Expected a database file");
        return new CommandTarget(new BackendRegistry.Target(provider,
                new BackendRegistry.ConnectionOptions(file, null, schema, null, Map.copyOf(properties), false, args.enabled("offline"))), null);
    }

    private static void reject(Parsed args, String... names) {
        for (var name : names) if (args.has(name)) throw new DbException("Unexpected --" + name);
    }

    private static String postgresUrl(Parsed args) {
        String url;
        if (args.has("db-url")) {
            reject(args, "db-name", "db-host", "db-port");
            url = args.get("db-url");
        } else {
            if (!args.has("db-name")) throw new DbException("Missing --db-name");
            var host = args.has("db-host") ? args.get("db-host") : "localhost";
            var port = args.has("db-port") ? args.get("db-port") : "5432";
            if (!host.matches("[a-zA-Z0-9._-]+") || !port.matches("[0-9]{1,5}"))
                throw new DbException("Invalid PostgreSQL endpoint");
            url = "jdbc:postgresql://" + host + ":" + port + "/" + args.get("db-name");
        }
        // Reject embedded credentials, JDBC parameters and redirects. Driver properties have their own allowlist.
        var match = java.util.regex.Pattern.compile(
                "jdbc:postgresql:(?://[a-zA-Z0-9._-]+(?::([0-9]{1,5}))?/)?[a-zA-Z0-9._-]+").matcher(url);
        if (!match.matches() || match.group(1) != null && (Integer.parseInt(match.group(1)) < 1
                || Integer.parseInt(match.group(1)) > 65535)) throw new DbException("Invalid PostgreSQL target");
        return url;
    }
}
