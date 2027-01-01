package guru.interlis.db;

import guru.interlis.execution.CancellationToken;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/** Resolved local scripts and JDBC hints. Script contents never appear in request diagnostics. */
record ExecutionOptions(List<String> before, List<String> after, int fetchSize, int batchSize, ValidationPolicy validation, JobOutputs outputs) {
    static final ExecutionOptions DEFAULT = new ExecutionOptions(List.of(), List.of(), 0, 1, ValidationPolicy.DEFAULT, new JobOutputs());

    static int sizeHint(String text, String name, int fallback) {
        if (text == null) return fallback;
        try {
            int value = Integer.parseInt(text);
            if (value >= 0) return value == 0 ? fallback : value;
        } catch (NumberFormatException ignored) {
            // Report the option without echoing a possibly sensitive argument.
        }
        throw new DbException("Expected a non-negative integer for " + name);
    }

    // One explicitly terminated DML command per block. Do not pass transaction control or
    // ambiguous statement boundaries (embedded semicolons, comments, dollar quoting) to JDBC.
    static List<String> script(String file) throws IOException {
        if (file == null) return List.of();
        var statements = new ArrayList<String>();
        var pending = new StringBuilder();
        for (var line : Files.readString(Path.of(file)).split("(?<=\\n)|(?<=\\r)(?!\\n)")) {
            String text = line.strip();
            if (pending.isEmpty() && (text.isEmpty() || text.startsWith("--"))) continue;
            if (text.contains("/*") || text.contains("--") || text.contains("$$")
                    || text.indexOf(';') >= 0 && text.indexOf(';') != text.length() - 1) {
                throw new DbException("Expected one DML statement ending with a semicolon");
            }
            pending.append(line);
            if (!text.endsWith(";")) continue;
            String sql = pending.toString().strip();
            if (!sql.matches("(?is)(INSERT\\s+INTO|UPDATE|DELETE\\s+FROM)\\s+[^;]+;")) {
                throw new DbException("Expected INSERT, UPDATE or DELETE");
            }
            statements.add(sql.substring(0, sql.length() - 1));
            pending.setLength(0);
        }
        if (!pending.isEmpty()) throw new DbException("Missing semicolon at end of SQL script");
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
