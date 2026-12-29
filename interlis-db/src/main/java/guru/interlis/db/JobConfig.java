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
            if (text.isEmpty() || text.startsWith(";") || text.startsWith("#")) continue;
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

    static List<String> merge(Map<String, String> cli, JobResources resources, List<String> warnings) throws IOException {
        if (!cli.containsKey("--metaConfig")) return List.of();
        List<String> references = null;
        // ili2db visits baseConfig in breadth-first order. The first definition wins.
        var defaults = new LinkedHashMap<String, String>();
        var queue = new ArrayDeque<String>();
        queue.add(cli.get("--metaConfig"));
        var visited = new HashSet<Path>();
        while (!queue.isEmpty()) {
            var file = resources.resolve(queue.remove(), DatasetIndex.Format.INI).getFirst().toRealPath();
            if (!visited.add(file)) continue;
            for (var entry : read(file)) {
                String key = "--" + entry.key();
                if (entry.section().equals("CONFIGURATION")) {
                    if (entry.key().equals("baseConfig")) {
                        queue.addAll(Ili2dbCli.list(entry.value()));
                        continue;
                    }
                    if (entry.key().equals("ch.interlis.referenceData")) {
                        if (references == null) references = entry.value().equals("NULL") ? List.of() : Ili2dbCli.list(entry.value());
                        continue;
                    }
                    if (!entry.key().equals("org.interlis2.validator.config")) throw new DbException("Unsupported configuration key " + entry.key());
                    key = "--validConfig";
                } else if (!entry.section().equals("ch.ehi.ili2db")) {
                    throw new DbException("Unsupported meta-configuration section");
                }
                // The reference exports these fixed profile values even for a plain XTF job.
                if ("false".equals(entry.value()) && Set.of("--ILIGML20", "--createNlsTab", "--keepAreaRef",
                        "--disableNameOptimization", "--ver3-translation").contains(key)
                        || key.equals("--maxNameLength") && entry.value().equals("60")) {
                    warnings.add("Fixed profile value " + key + "=" + entry.value());
                    continue;
                }
                if (!Ili2dbCli.configurable(key, entry.value())) throw new DbException("Invalid or unsupported meta-configuration key " + key);
                defaults.putIfAbsent(key, entry.value());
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
