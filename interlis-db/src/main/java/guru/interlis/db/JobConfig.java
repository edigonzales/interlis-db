package guru.interlis.db;

import guru.interlis.execution.CancellationToken;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.function.BiPredicate;

/** Reads the INI subsets supported by the database host. No executable or connection settings. */
final class JobConfig {
    private JobConfig() { }

    record Entry(String section, String key, String value) { }

    static List<Entry> read(Path file) throws IOException {
        return read(file, CancellationToken.none());
    }

    static List<Entry> read(Path file, CancellationToken token) throws IOException {
        return read(file, token, (section, key) -> true);
    }

    /** Probe the first key before reading any values. Never switch formats after accepting a rule. */
    static List<Entry> read(Path file, CancellationToken token, BiPredicate<String, String> accepts) throws IOException {
        var entries = new ArrayList<Entry>();
        String section = null;
        var seen = new HashSet<List<String>>();
        try (var input = Files.newBufferedReader(file)) {
            boolean first = true;
            for (String line; (line = input.readLine()) != null; ) {
                token.throwIfCancellationRequested();
                String text = line.strip();
                if (first && text.startsWith("\ufeff")) text = text.substring(1).strip();
                first = false;
                if (text.isEmpty() || text.startsWith(";") || text.startsWith("#") || text.startsWith("!!")) continue;
                if (text.startsWith("[") && text.endsWith("]")) {
                    section = unquote(text.substring(1, text.length() - 1).strip());
                    continue;
                }
                int separator = text.indexOf('=');
                if (section == null || separator <= 0) throw new DbException("Invalid INI entry");
                String key = text.substring(0, separator).strip();
                if (!accepts.test(section, key)) {
                    if (entries.isEmpty()) return List.of();
                    throw new DbException("Unexpected INI setting [" + section + "] " + key);
                }
                String value = unquote(text.substring(separator + 1).strip());
                if (value.isBlank() || !seen.add(List.of(section, key))) throw new DbException("Empty or repeated INI entry");
                entries.add(new Entry(section, key, value));
            }
        }
        return entries;
    }

    private static String unquote(String value) {
        if (!value.startsWith("\"") && !value.endsWith("\"")) return value;
        if (value.length() < 2 || !value.startsWith("\"") || !value.endsWith("\"")) throw new DbException("Invalid INI quotation");
        return value.substring(1, value.length() - 1);
    }

    // Bare ili2db paths use the working directory. The validator's file: paths use the declaring file.
    static String relative(Path file, String value) {
        if (!value.startsWith("file:")) return value;
        var uri = java.net.URI.create(value);
        if (uri.getRawAuthority() != null || uri.getFragment() != null || value.contains("?")) {
            throw new DbException("Expected a local file reference");
        }
        Path path = uri.isOpaque() ? Path.of(uri.getSchemeSpecificPart()) : Path.of(uri);
        return file.resolveSibling(path).normalize().toString();
    }

    static List<String> list(String value) {
        if (value == null) return List.of();
        var items = List.of(value.split(";", -1));
        if (items.stream().anyMatch(String::isBlank) || items.stream().distinct().count() != items.size()) {
            throw new DbException("Expected distinct non-empty list entries");
        }
        return items;
    }
}
