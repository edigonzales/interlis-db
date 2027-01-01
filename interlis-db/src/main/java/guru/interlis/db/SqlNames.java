package guru.interlis.db;

import guru.interlis.model.QualifiedName;
import guru.interlis.transfer.TransferPlan;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** Allocates names in declaration order for the ili2db 5.5.2 mapping. */
final class SqlNames {
    record ReferenceMapping(String path, String owner, String target) { }

    record Naming(int length, boolean qualified, List<String> languages, boolean nls) {
        static final Naming DEFAULT = new Naming(60, false, List.of(), false);

        Naming {
            languages = List.copyOf(languages);
            if (length < 16 || length > 60) throw new DbException("maximum identifier length must be between 16 and 60");
            if (languages.stream().anyMatch(lang -> !lang.matches("[a-zA-Z][a-zA-Z0-9_-]{0,19}"))) {
                throw new DbException("Invalid name language");
            }
        }
    }

    private final int length;
    private final int reverseLength;
    private final int parentLength;
    private Map<String, String> translations = Map.of();

    void localize(TransferPlan plan) {
        translations = DbLabels.names(plan, options.naming().languages());
    }

    String local(QualifiedName path) {
        return local(path.toString(), path.last());
    }

    String local(String path, String fallback) {
        return translations.getOrDefault(path, fallback);
    }

    private static final Set<String> KEYWORDS = readKeywords();

    record Options(String rowId, boolean byTopic, Naming naming) {
        Options(String rowId, boolean byTopic) { this(rowId, byTopic, Naming.DEFAULT); }

        // BASKET and DATASET always exist, even if application tables have no basket column.
        private static final Set<String> RESERVED = Set.of(
                Ili2dbLayout.T_ILI_TID, Ili2dbLayout.T_BASKET, Ili2dbLayout.T_TYPE, Ili2dbLayout.T_SEQ,
                Ili2dbLayout.T_DATASET_NAME, Ili2dbLayout.T_LAST_CHANGE, Ili2dbLayout.T_CREATE_DATE, Ili2dbLayout.T_USER,
                "dataset", "topic", "attachmentkey", "domains", "datasetname");

        static final Options DEFAULT = new Options(Ili2dbLayout.ID_COLUMN, false);

        Options {
            if (!rowId.matches("[a-zA-Z_][a-zA-Z0-9_]{0,59}")
                    // OBJECTID is reserved for automatic mapping, but 5.5.2 accepts it as an explicit key.
                    || (!rowId.equalsIgnoreCase("objectid") && KEYWORDS.contains(rowId.toUpperCase(Locale.ROOT)))
                    || RESERVED.contains(Ili2dbLayout.foldedName(rowId))) {
                throw new DbException("Invalid row ID name " + rowId);
            }
        }
    }

    private final Options options;
    Options options() { return options; }

    private final Set<String> tables = new HashSet<>();
    private final Map<String, Set<String>> columns = new HashMap<>();
    private final Map<String, Map<String, String>> referenceCheckNames = new HashMap<>();
    private final Set<String> storedRelations;
    private final Map<String, String> storedClasses;
    private final Map<ReferenceMapping, String> storedReferences;
    private final Map<String, String> storedStrategies;

    SqlNames() {
        this(Options.DEFAULT);
    }

    SqlNames(Options options) {
        this(Map.of(), Set.of(), Map.of(), Map.of(), Map.of(), options);
    }

    SqlNames(Map<String, String> storedClasses, Set<String> relations, Map<String, Set<String>> storedColumns,
             Map<ReferenceMapping, String> storedReferences, Map<String, String> storedStrategies, Options options) {
        this.options = options;
        length = options.naming().length();
        reverseLength = length - 6;
        parentLength = (reverseLength - 5) / 2 - 2;
        this.storedRelations = Set.copyOf(relations);
        this.storedClasses = Map.copyOf(storedClasses);
        this.storedReferences = Map.copyOf(storedReferences);
        this.storedStrategies = Map.copyOf(storedStrategies);
        relations.forEach(name -> tables.add(Ili2dbLayout.foldedName(name)));
        storedClasses.values().forEach(name -> tables.add(Ili2dbLayout.foldedName(name)));
        storedColumns.forEach((table, names) -> columns.put(table, new HashSet<>(names)));
    }

    boolean hasClass(String name) { return storedClasses.containsKey(name); }

    String storedClass(String name) { return storedClasses.get(name); }

    boolean nameOnly(String path) {
        return hasClass(path) && !storedRelations.contains(Ili2dbLayout.foldedName(storedClass(path)));
    }

    String storedStrategy(String name) { return storedStrategies.get(name); }

    boolean hasTable(String name) { return tables.contains(Ili2dbLayout.foldedName(name)); }

    String storedReference(String path, String owner, String target, BackendProfile backend) {
        return storedReferences.get(new ReferenceMapping(path,
                backend.names().key(owner), backend.names().key(target)));
    }

    String mappedTable(String declared, String model, String topic, String className) {
        String prior = storedClasses.get(declared);
        return prior != null ? prior : table(model, topic, className);
    }

    String table(String model, String topic, String className) {
        return table(model, topic, className, null);
    }

    String secondaryTable(String model, String topic, String className, String attribute) {
        return table(model, topic, className, attribute);
    }

    private String table(String model, String topic, String className, String attribute) {
        int classLength = attribute == null ? length : length - 5;
        String prefix = (topic == null ? shorten(model, classLength / 2 - 2)
                : shorten(model, classLength / 4 - 1) + shorten(topic, classLength / 4 + 2)) + "_";
        String qualified = preferred(prefix + tableStem(className, classLength - prefix.length(), attribute));
        if (!options.naming().qualified()) {
            String scope = options.byTopic() && topic != null ? shorten(topic, classLength / 4 + 2) + "_" : "";
            String preferred = preferred(scope + tableStem(className, classLength - scope.length(), attribute));
            if (tables.add(preferred)) return preferred;
        }
        if (tables.add(qualified)) return qualified;
        for (int suffix = 1; ; suffix++) {
            String candidate = qualified + suffix;
            // Legacy table lookups truncate the suffix beyond the configured limit, repeating a tried name.
            if (candidate.length() > length) {
                throw new DbException("No ili2db 5.5.2 table name available for "
                        + model + "." + topic + "." + className);
            }
            if (tables.add(candidate)) {
                return candidate;
            }
        }
    }

    private static String tableStem(String className, int classLimit, String attribute) {
        String stem = shorten(className, classLimit);
        return attribute == null ? stem : stem + "_" + shorten(attribute, classLimit + 4 - stem.length());
    }

    String column(String table, String attribute) {
        return allocateColumn(table, preferred(attribute));
    }

    void reserveReferenceCheck(String table, String column, String attribute) {
        referenceCheckNames.computeIfAbsent(table, ignored -> new HashMap<>()).put(column, column(table, attribute));
    }

    String referenceCheckName(String table, String column) {
        return referenceCheckNames.getOrDefault(table, Map.of()).get(column);
    }

    void reserveColumn(String table, String name) {
        if (!columns.computeIfAbsent(table, ignored -> new HashSet<>()).add(name)) {
            throw new DbException("Duplicate derived column " + table + "." + name);
        }
    }

    String expandedColumn(String table, String path) {
        int position = path.indexOf('[');
        String stem = path.substring(path.lastIndexOf('.', position) + 1);
        if (stem.endsWith("._type")) {
            stem = stem.substring(0, stem.length() - "._type".length()) + "." + Ili2dbLayout.TYPE_COLUMN;
        }
        return column(table, stem.replace("[", "").replace("]", "").replace('.', '_'));
    }

    String roleColumn(String table, String role) {
        return allocateColumn(table, preferred(shorten(role, length - 6)));
    }

    String reverseColumn(String child, String parent, String attribute) {
        String prefix = shorten(parent, parentLength) + "_";
        return allocateColumn(child, preferred(prefix + shorten(attribute, reverseLength - prefix.length())));
    }

    String polymorphicColumn(String table, String field, String target) {
        String prefix = shorten(field, parentLength) + "_";
        return allocateColumn(table, preferred(prefix + shorten(target, reverseLength - prefix.length())));
    }

    private String allocateColumn(String table, String base) {
        Set<String> used = columns.computeIfAbsent(table, ignored -> new HashSet<>());
        String candidate = base;
        for (int suffix = 1; !used.add(candidate); suffix++) {
            // Legacy column lookups use the full suffix. The backend checks its physical name limit.
            candidate = base + suffix;
        }
        if (candidate.equalsIgnoreCase(options.rowId())) {
            throw new DbException("Column " + table + "." + candidate + " conflicts with row ID name " + options.rowId());
        }
        return candidate;
    }

    private String preferred(String name) {
        String candidate = shorten(name, length);
        while (KEYWORDS.contains(candidate.toUpperCase(Locale.ROOT))) {
            candidate = "a" + candidate;
        }
        return candidate.substring(0, Math.min(candidate.length(), length)).toLowerCase(Locale.ROOT);
    }

    static String shorten(String name, int length) {
        int excess = name.length() - length;
        if (excess <= 0) {
            return name;
        }
        // The reference removes interior vowels from right to left before cutting the middle.
        var shortened = new StringBuilder(name.length());
        for (int index = name.length() - 1; index >= 0; index--) {
            char letter = name.charAt(index);
            if (excess > 0 && index >= 3 && index < name.length() - 3 && "AEIOUaeiou".indexOf(letter) >= 0) {
                excess--;
            } else {
                shortened.append(letter);
            }
        }
        shortened.reverse();
        int middle = (shortened.length() - excess) / 2;
        return shortened.delete(middle, middle + excess).toString();
    }

    private static Set<String> readKeywords() {
        var input = SqlNames.class.getResourceAsStream("ili2db-5.5.2-sql-keywords.txt");
        if (input == null) {
            throw new IllegalStateException("Missing ili2db 5.5.2 keyword vocabulary");
        }
        try (var reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8))) {
            return reader.lines().filter(line -> !line.isBlank() && !line.startsWith("#"))
                    .collect(Collectors.toUnmodifiableSet());
        } catch (IOException failure) {
            throw new IllegalStateException("Could not read ili2db 5.5.2 keyword vocabulary", failure);
        }
    }
}
