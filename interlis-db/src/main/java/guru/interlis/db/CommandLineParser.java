package guru.interlis.db;

import java.nio.file.Path;
import java.util.*;

import static guru.interlis.db.JobOption.*;
import static guru.interlis.db.CommandLineParser.Action.*;

/** CLI contract version 3. Never consult the environment or open a resource. */
final class CommandLineParser {
    private CommandLineParser() { }

    enum Action {
        SCHEMAIMPORT, IMPORT, UPDATE, REPLACE, DELETE, EXPORT, VALIDATE, EXPORT_JOB_PROFILE, HELP, VERSION;

        String command() { return name().toLowerCase(Locale.ROOT).replace('_', '-'); }

        static Action named(String word) {
            for (var value : values()) if (value.command().equals(word)) return value;
            throw new DbException("Unknown command");
        }
    }

    private static final Set<Action> ALL = EnumSet.range(SCHEMAIMPORT, EXPORT_JOB_PROFILE);
    private static final Set<Action> DATA = EnumSet.range(IMPORT, VALIDATE);
    private static final Set<Action> CREATE = Set.of(SCHEMAIMPORT, IMPORT);
    private static final Set<Action> LOAD = Set.of(IMPORT);
    private static final Set<Action> READ = Set.of(EXPORT);
    private static final Set<Action> WRITE = Set.of(IMPORT, UPDATE, REPLACE);
    private static final Set<Action> FILTERED = Set.of(IMPORT, UPDATE, REPLACE, EXPORT, VALIDATE);
    private static final Set<Action> CHECKED = FILTERED;
    private static final Set<Action> CONFIG = Set.of(IMPORT, UPDATE, REPLACE, EXPORT, VALIDATE, EXPORT_JOB_PROFILE);
    private static final Set<Action> VALIDATION_SWITCH = Set.of(IMPORT, UPDATE, REPLACE, EXPORT);
    private static final Set<String> MANY = Set.of("model", "repository", "topic", "basket", "name-language",
            "model-epsg", "domain", "export-model", "model-file");

    record Option(JobOption setting, String value, Set<Action> actions) {
        boolean toggle() { return value.isEmpty(); }
        boolean requiresCreation() { return actions.equals(CREATE); }
    }

    private static final Map<String, Option> OPTIONS = definitions();

    private static void setting(Map<String, Option> map, String name, JobOption key, Set<Action> actions) {
        map.put(name, new Option(key, key.toggle ? "" : "VALUE", actions));
    }

    private static Map<String, Option> definitions() {
        var map = new TreeMap<String, Option>();
        setting(map, "with-schema", DO_SCHEMA_IMPORT, LOAD);
        setting(map, "gpkg-multi-geom-per-table", GPKG_MULTI_GEOM_PER_TABLE, CREATE);
        setting(map, "one-geom-per-table", ONE_GEOM_PER_TABLE, CREATE);
        setting(map, "repository", MODELDIR, ALL);
        setting(map, "model", MODELS, ALL);
        setting(map, "dataset", DATASET, DATA);
        setting(map, "basket", BASKETS, FILTERED);
        setting(map, "topic", TOPICS, FILTERED);
        setting(map, "export-model", EXPORT_MODELS, READ);
        setting(map, "export-crs-model", EXPORT_CRS_MODELS, READ);
        setting(map, "create-basket-col", CREATE_BASKET_COL, CREATE);
        setting(map, "create-tid-col", CREATE_TID_COL, CREATE);
        setting(map, "import-tid", IMPORT_TID, WRITE);
        setting(map, "import-bid", IMPORT_BID, WRITE);
        setting(map, "create-dataset-col", CREATE_DATASET_COL, CREATE);
        setting(map, "create-std-cols", CREATE_STD_COLS, CREATE);
        setting(map, "create-import-tabs", CREATE_IMPORT_TABS, CREATE);
        setting(map, "id-column", ID_COLUMN, CREATE);
        setting(map, "id-seq-min", ID_SEQ_MIN, CREATE);
        setting(map, "id-seq-max", ID_SEQ_MAX, CREATE);
        setting(map, "coalesce-catalogue-ref", COALESCE_CATALOGUE_REF, CREATE);
        setting(map, "coalesce-multi-surface", COALESCE_MULTI_SURFACE, CREATE);
        setting(map, "coalesce-multi-line", COALESCE_MULTI_LINE, CREATE);
        setting(map, "coalesce-multi-point", COALESCE_MULTI_POINT, CREATE);
        setting(map, "coalesce-array", COALESCE_ARRAY, CREATE);
        setting(map, "coalesce-json", COALESCE_JSON, CREATE);
        setting(map, "expand-struct", EXPAND_STRUCT, CREATE);
        setting(map, "expand-multilingual", EXPAND_MULTILINGUAL, CREATE);
        setting(map, "expand-localised", EXPAND_LOCALISED, CREATE);
        setting(map, "disable-name-optimization", DISABLE_NAME_OPTIMIZATION, CREATE);
        setting(map, "name-by-topic", NAME_BY_TOPIC, CREATE);
        setting(map, "name-language", NAME_LANG, CREATE);
        setting(map, "max-name-length", MAX_NAME_LENGTH, CREATE);
        setting(map, "sql-cols-as-text", SQL_COLS_AS_TEXT, CREATE);
        setting(map, "sql-ext-ref-cols", SQL_EXT_REF_COLS, CREATE);
        setting(map, "create-fk", CREATE_FK, CREATE);
        setting(map, "create-fk-idx", CREATE_FK_IDX, CREATE);
        setting(map, "create-geom-index", CREATE_GEOM_IDX, CREATE);
        setting(map, "create-type-discriminator", CREATE_TYPE_DISCRIMINATOR, CREATE);
        setting(map, "create-type-constraint", CREATE_TYPE_CONSTRAINT, CREATE);
        setting(map, "create-unique", CREATE_UNIQUE, CREATE);
        setting(map, "create-num-checks", CREATE_NUM_CHECKS, CREATE);
        setting(map, "create-text-checks", CREATE_TEXT_CHECKS, CREATE);
        setting(map, "create-date-time-checks", CREATE_DATE_TIME_CHECKS, CREATE);
        setting(map, "create-mandatory-checks", CREATE_MANDATORY_CHECKS, CREATE);
        setting(map, "create-meta-info", CREATE_META_INFO, CREATE);
        setting(map, "create-nls-tab", CREATE_NLS_TAB, CREATE);
        setting(map, "ili-meta-attrs", ILI_META_ATTRS, CREATE);
        setting(map, "create-enum-txt-col", CREATE_ENUM_TXT_COL, CREATE);
        setting(map, "create-enum-col-as-itf-code", CREATE_ENUM_COL_AS_ITF_CODE, CREATE);
        setting(map, "beautify-enum-disp-name", BEAUTIFY_ENUM_DISP_NAME, CREATE);
        setting(map, "default-srs-auth", DEFAULT_SRS_AUTH, CREATE);
        setting(map, "default-epsg", DEFAULT_SRS_CODE, CREATE);
        setting(map, "model-epsg", MODEL_SRS_CODE, CREATE);
        setting(map, "multi-srs", MULTI_SRS, CREATE);
        setting(map, "domain", DOMAINS, READ);
        setting(map, "alt-srs-model", ALT_SRS_MODEL, CREATE);
        setting(map, "stroke-arcs", STROKE_ARCS, CREATE);
        setting(map, "disable-rounding", DISABLE_ROUNDING, WRITE);
        setting(map, "config", VALID_CONFIG, CONFIG);
        setting(map, "disable-validation", DISABLE_VALIDATION, VALIDATION_SWITCH);
        setting(map, "disable-area-validation", DISABLE_AREA_VALIDATION, CHECKED);
        setting(map, "force-type-validation", FORCE_TYPE_VALIDATION, CHECKED);
        setting(map, "skip-geometry-errors", SKIP_GEOMETRY_ERRORS, CHECKED);
        setting(map, "export-fetch-size", EXPORT_FETCH_SIZE, READ);
        setting(map, "import-batch-size", IMPORT_BATCH_SIZE, WRITE);
        setting(map, "disable-geometry-fields", DISABLE_GEOMETRY_FIELDS, CREATE);
        for (var key : List.of("db-file", "db-name", "db-host", "db-port", "db-url", "db-user",
                "db-schema", "db-params", "log", "xtflog", "proxy", "proxy-port")) {
            map.put(key, new Option(null, "VALUE", ALL));
        }
        for (var key : List.of("offline", "verbose", "trace", "log-time", "setup-pg-extensions")) {
            map.put(key, new Option(null, "", ALL));
        }
        map.put("json", new Option(null, "", ALL));
        map.put("explain-config", new Option(null, "", ALL));
        map.put("output", new Option(null, "FILE", Set.of(EXPORT, EXPORT_JOB_PROFILE)));
        map.put("job-profile", new Option(null, "SOURCE", EnumSet.range(SCHEMAIMPORT, VALIDATE)));
        map.put("schema-mode", new Option(null, "ensure|create|extend", Set.of(SCHEMAIMPORT)));
        map.put("mapping", new Option(null, "none|smart", CREATE));
        map.put("inheritance", new Option(null, "new-class|smart1|smart2", CREATE));
        map.put("sql-nullability", new Option(null, "model|strict|nullable", CREATE));
        map.put("enum-tables", new Option(null, "none|single|per-definition|with-id", CREATE));
        map.put("export-id", new Option(null, "row|transfer|auto", READ));
        map.put("raw-scalar-text", new Option(null, "", LOAD));
        map.put("clear-data", new Option(null, "", LOAD));
        map.put("attachments-path", new Option(null, "DIRECTORY", LOAD));
        for (var key : List.of("create-script", "drop-script", "model-file")) map.put(key, new Option(null, "FILE", CREATE));
        map.put("pre-script", new Option(null, "FILE", EnumSet.range(IMPORT, DELETE)));
        map.put("post-script", new Option(null, "FILE", EnumSet.range(SCHEMAIMPORT, DELETE)));
        return Collections.unmodifiableMap(map);
    }

    record Parsed(String backend, Action action, Map<String, List<String>> options, List<String> inputs) {
        Parsed {
            var copy = new LinkedHashMap<String, List<String>>();
            options.forEach((key, values) -> copy.put(key, List.copyOf(values)));
            options = Collections.unmodifiableMap(copy);
            inputs = List.copyOf(inputs);
        }

        @Override public String toString() { return action.command(); }
        List<String> many(String key) { return options.getOrDefault(key, List.of()); }
        String get(String key) { return has(key) ? many(key).getFirst() : null; }
        boolean has(String key) { return options.containsKey(key); }
        boolean enabled(String key) { return Boolean.parseBoolean(get(key)); }
        Path path(String key) { return has(key) ? Path.of(get(key)).toAbsolutePath().normalize() : null; }
    }

    static Option option(String name) { return OPTIONS.get(name); }

    static String settingName(JobOption setting) {
        return OPTIONS.entrySet().stream().filter(entry -> entry.getValue().setting() == setting)
                .map(Map.Entry::getKey).findFirst()
                .orElseGet(() -> setting.name().toLowerCase(Locale.ROOT).replace('_', '-'));
    }

    static String help(String backend, Action action) {
        var program = "interlis-db-" + backend;
        if (action == HELP) return program + " " + Arrays.stream(Action.values()).map(Action::command).toList();
        if (action == VERSION) return program + " version [--json]";
        var text = new StringBuilder(program).append(" ").append(action.command()).append(" --help\n");
        OPTIONS.forEach((key, spec) -> {
            if (!spec.actions.contains(action)) return;
            text.append("--").append(key).append(spec.toggle() ? "[=true|false]" : " " + spec.value);
            if (many(key, action)) text.append(" ...");
            text.append('\n');
        });
        return text.toString();
    }

    private static boolean many(String key, Action action) {
        return MANY.contains(key) || key.equals("dataset") && action == EXPORT;
    }

    static Parsed parse(String backend, String... args) {
        if (args.length == 0) throw new DbException("Expected command");
        var action = switch (args[0]) {
            case "--help" -> HELP;
            case "--version" -> VERSION;
            default -> Action.named(args[0]);
        };
        if (action == HELP || args.length == 2 && args[1].equals("--help")) {
            if (args.length > 2) throw new DbException("Expected help [COMMAND]");
            var topic = action == HELP && args.length == 2 ? Action.named(args[1]) : action;
            return new Parsed(backend, HELP, Map.of(), List.of(topic.command()));
        }
        if (action == VERSION) {
            if (args.length == 1) return new Parsed(backend, VERSION, Map.of(), List.of());
            if (args.length == 2 && args[1].equals("--json")) return new Parsed(backend, VERSION, Map.of("json", List.of("true")), List.of());
            throw new DbException("Expected version [--json]");
        }
        var options = new LinkedHashMap<String, List<String>>();
        var inputs = new ArrayList<String>();
        boolean positional = false;
        for (int i = 1; i < args.length; i++) {
            String arg = args[i];
            if (!positional && arg.equals("--")) { positional = true; continue; }
            if (positional || !arg.startsWith("-")) {
                if (arg.isBlank()) throw new DbException("Empty input");
                inputs.add(arg);
                continue;
            }
            if (!arg.startsWith("--")) throw new DbException("Expected long option");
            var parts = arg.substring(2).split("=", 2);
            var key = parts[0];
            var spec = OPTIONS.get(key);
            if (spec == null || !spec.actions.contains(action)) throw new DbException("Unsupported option for " + action.command());
            String value;
            if (spec.toggle()) {
                value = parts.length == 2 ? parts[1] : "true";
                if (!Set.of("false", "true").contains(value)) throw new DbException("Expected boolean for --" + key);
            } else {
                if (parts.length != 1 || ++i == args.length || args[i].startsWith("--") || args[i].isBlank())
                    throw new DbException("Expected value for --" + key);
                value = args[i];
                if (spec.value.contains("|") && !Arrays.asList(spec.value.split("\\|")).contains(value))
                    throw new DbException("Expected " + spec.value + " for --" + key);
            }
            var values = options.computeIfAbsent(key, unused -> new ArrayList<>());
            if (!values.isEmpty() && (!many(key, action) || values.contains(value))) throw new DbException("Repeated --" + key);
            values.add(value);
        }
        var parsed = new Parsed(backend, action, options, inputs);
        if ((action == EXPORT || action == EXPORT_JOB_PROFILE) != parsed.has("output")) throw new DbException("Expected --output");
        if (action == SCHEMAIMPORT ? inputs.size() > 1 : !WRITE.contains(action) && !inputs.isEmpty())
            throw new DbException("Unexpected input");
        if (Set.of(UPDATE, REPLACE, DELETE).contains(action) && !parsed.has("dataset")) throw new DbException("Expected --dataset");
        if (parsed.enabled("name-by-topic") && parsed.enabled("disable-name-optimization")) throw new DbException("Conflicting naming policies");
        return parsed;
    }
}
