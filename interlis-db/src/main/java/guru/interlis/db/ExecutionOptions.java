package guru.interlis.db;

import guru.interlis.execution.CancellationToken;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Resolved local scripts and JDBC hints. Script contents never appear in request diagnostics. */
record ExecutionOptions(List<String> before, List<String> after, int fetchSize, int batchSize) {
    static final ExecutionOptions DEFAULT = new ExecutionOptions(List.of(), List.of(), 0, 1);

    static ExecutionOptions resolve(Map<String, String> options) throws IOException {
        return new ExecutionOptions(script(options.get("--preScript")), script(options.get("--postScript")),
                positive(options, "--exportFetchSize", 0), positive(options, "--importBatchSize", 1));
    }

    private static int positive(Map<String, String> options, String name, int fallback) {
        if (!options.containsKey(name)) return fallback;
        try {
            int value = Integer.parseInt(options.get(name));
            if (value > 0) return value;
        } catch (NumberFormatException ignored) {
            // Report the option without echoing a possibly sensitive argument.
        }
        throw new DbException("Expected a positive integer for " + name);
    }

    // Deliberately restricted to trusted, single-line DML. Never pass transaction control to JDBC.
    private static List<String> script(String file) throws IOException {
        if (file == null) return List.of();
        var statements = new ArrayList<String>();
        for (var line : Files.readAllLines(Path.of(file))) {
            String sql = line.strip();
            if (sql.isEmpty() || sql.startsWith("--")) continue;
            if (!sql.matches("(?i)(INSERT INTO|UPDATE|DELETE FROM)\\s+[^;]+;") || sql.contains("/*") || sql.contains("--")) {
                throw new DbException("Expected one INSERT, UPDATE or DELETE per line ending with a semicolon");
            }
            statements.add(sql.substring(0, sql.length() - 1));
        }
        return List.copyOf(statements);
    }

    void run(Database db, List<String> commands, CancellationToken token) throws SQLException {
        if (commands.isEmpty()) return;
        try (var statement = db.connection().createStatement()) {
            for (String command : commands) {
                token.throwIfCancellationRequested();
                statement.executeUpdate(command);
            }
        }
    }

    @Override public String toString() { return "ExecutionOptions[redacted]"; }
}
