package guru.interlis.db;

import guru.interlis.datasets.DatasetIndex;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/** Reads the INI subsets supported by the database host. No executable or connection settings. */
final class JobConfig {
    private JobConfig() { }

    record Entry(String section, String key, String value) { }

    static List<Entry> read(Path file) throws IOException {
        var result = new ArrayList<Entry>();
        String section = null;
        var seen = new HashSet<List<String>>();
        for (var line : Files.readAllLines(file)) {
            String text = line.strip();
            if (text.isEmpty() || text.startsWith(";") || text.startsWith("#") || text.startsWith("!!")) continue;
            if (text.startsWith("[") && text.endsWith("]")) {
                section = unquote(text.substring(1, text.length() - 1).strip());
                continue;
            }
            int separator = text.indexOf('=');
            if (section == null || separator <= 0) throw new DbException("Invalid INI entry");
            String key = text.substring(0, separator).strip();
            String value = unquote(text.substring(separator + 1).strip());
            if (value.isBlank() || !seen.add(List.of(section, key))) throw new DbException("Empty or repeated INI entry");
            result.add(new Entry(section, key, value));
        }
        return result;
    }

    private static String unquote(String value) {
        if (!value.startsWith("\"") && !value.endsWith("\"")) return value;
        if (value.length() < 2 || !value.startsWith("\"") || !value.endsWith("\"")) throw new DbException("Invalid INI quotation");
        return value.substring(1, value.length() - 1);
    }

    // Bare ili2db paths use the working directory. The validator's file: paths use the declaring file.
    private static String relative(Path file, String value) {
        if (!value.startsWith("file:")) return value;
        var uri = java.net.URI.create(value);
        if (uri.getRawAuthority() != null || uri.getFragment() != null || value.contains("?")) {
            throw new DbException("Expected a local file reference");
        }
        Path path = uri.isOpaque() ? Path.of(uri.getSchemeSpecificPart()) : Path.of(uri);
        return file.resolveSibling(path).normalize().toString();
    }

    static List<String> merge(Map<String, String> cli, JobResources resources, List<String> warnings) throws IOException {
        if (!cli.containsKey("--metaConfig")) return List.of();
        List<String> references = null;
        // ili2db visits baseConfig in breadth-first order. The first definition wins.
        var defaults = new LinkedHashMap<String, String>();
        var queue = new ArrayDeque<String>();
        queue.add(cli.get("--metaConfig"));
        var visited = new HashSet<Path>();
        while (!queue.isEmpty()) {
            var file = resources.resolve(queue.remove(), DatasetIndex.Format.INI, visited.isEmpty()).getFirst().toRealPath();
            if (!visited.add(file)) continue;
            if (visited.size() > 256) throw new DbException("Too many configuration files");
            var assigned = new HashSet<String>();
            for (var entry : read(file)) {
                String key = "--" + entry.key();
                if (entry.section().equals("CONFIGURATION")) {
                    if (entry.key().equals("baseConfig")) {
                        for (var base : Ili2dbCli.list(entry.value())) queue.add(relative(file, base));
                        continue;
                    }
                    if (entry.key().equals("ch.interlis.referenceData")) {
                        if (references == null) references = entry.value().equals("NULL") ? List.of() : Ili2dbCli.list(entry.value());
                        continue;
                    }
                    if (!entry.key().equals("org.interlis2.validator.config")) throw new DbException("Unsupported configuration key " + entry.key());
                    key = "--validConfig";
                } else if (entry.section().equals("ch.ehi.ilivalidator") && entry.key().equals("config")) {
                    key = "--validConfig";
                } else if (!entry.section().equals("ch.ehi.ili2db")) {
                    throw new DbException("Unsupported meta-configuration section");
                }
                if (!assigned.add(key)) throw new DbException("Repeated configuration key " + key);
                // The reference exports these fixed profile values even for a plain XTF job.
                if ("false".equals(entry.value()) && Set.of("--ILIGML20", "--keepAreaRef", "--ver3-translation").contains(key)) {
                    warnings.add("Fixed profile value " + key + "=" + entry.value());
                    continue;
                }
                if (!Ili2dbCli.configurable(key, entry.value())) throw new DbException("Invalid or unsupported meta-configuration key " + key);
                defaults.putIfAbsent(key, key.equals("--validConfig") ? relative(file, entry.value()) : entry.value());
            }
        }
        cli.keySet().forEach(defaults::remove);
        defaults.values().removeIf("NULL"::equals);
        defaults.putAll(cli);
        cli.clear();
        cli.putAll(defaults);
        return references == null ? List.of() : references;
    }
}
