package guru.interlis.db;

import guru.interlis.datasets.DatasetIndex;
import java.io.IOException;
import java.nio.file.Path;
import java.util.*;

/** Read only the DB job format. NULL is retained to block inheritance and explain the source. */
final class JobProfileReader {
    private JobProfileReader() { }

    record Value(Path source, String text) {
        boolean reset() { return text.equals("NULL"); }
    }

    record Profile(Map<JobOption, Value> values, List<String> references) {
        Map<JobOption, String> active() {
            var result = new LinkedHashMap<JobOption, String>();
            values.forEach((key, value) -> { if (!value.reset()) result.put(key, value.text()); });
            return result;
        }
    }

    // The reference exports these values even for plain XTF jobs. Only supported switches may vary.
    static final Map<String, Boolean> PROFILE_DEFAULTS = Map.of(
            "ILIGML20", false, "keepAreaRef", false, "ver3-translation", false,
            "disableBoundaryRecoding", true, "skipReferenceErrors", false);

    static boolean profileDefault(String key, String value) {
        Boolean expected = PROFILE_DEFAULTS.get(key);
        return expected != null && expected.toString().equals(value);
    }

    static Profile read(String source, JobResources resources, List<String> warnings) throws IOException {
        List<String> references = null;
        // ili2db visits baseConfig in breadth-first order. The first definition wins.
        var defaults = new LinkedHashMap<JobOption, Value>();
        var queue = new ArrayDeque<String>();
        queue.add(source);
        var visited = new HashSet<Path>();
        while (!queue.isEmpty()) {
            var file = resources.resolve(queue.remove(), DatasetIndex.Format.INI, visited.isEmpty()).getFirst().toRealPath();
            if (!visited.add(file)) continue;
            if (visited.size() > 256) throw new DbException("Too many configuration files");
            var assigned = new HashSet<String>();
            for (var entry : JobConfig.read(file)) {
                String key = entry.key();
                if (entry.section().equals("CONFIGURATION")) {
                    if (entry.key().equals("baseConfig")) {
                        for (var base : JobConfig.list(entry.value())) queue.add(JobConfig.relative(file, base));
                        continue;
                    }
                    if (entry.key().equals("ch.interlis.referenceData")) {
                        if (references == null) references = entry.value().equals("NULL") ? List.of() : JobConfig.list(entry.value());
                        continue;
                    }
                    if (!entry.key().equals("org.interlis2.validator.config")) throw new DbException("Unsupported configuration key " + entry.key());
                    key = "validConfig";
                } else if (entry.section().equals("ch.ehi.ilivalidator") && entry.key().equals("config")) {
                    key = "validConfig";
                } else if (!entry.section().equals("ch.ehi.ili2db")) {
                    throw new DbException("Unsupported meta-configuration section");
                }
                if (!assigned.add(key)) throw new DbException("Repeated configuration key " + key);
                var option = JobOption.find(key);
                if (option == null || !option.accepts(entry.value())) {
                    if (!profileDefault(key, entry.value())) throw new DbException("Invalid or unsupported meta-configuration key " + key);
                    warnings.add("Fixed profile value " + key + "=" + entry.value());
                    continue;
                }
                String text = option == JobOption.VALID_CONFIG ? JobConfig.relative(file, entry.value()) : entry.value();
                defaults.putIfAbsent(option, new Value(file, text));
            }
        }
        return new Profile(Collections.unmodifiableMap(defaults), references == null ? List.of() : references);
    }
}
