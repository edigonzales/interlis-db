package guru.interlis.db;

import java.util.*;

import static guru.interlis.db.CommandLineParser.*;
import static guru.interlis.db.CommandLineParser.Action.*;
import static guru.interlis.db.JobOption.*;

/** Resolve ordered profile actions first, then apply order-independent explicit choices. */
final class CommandSettings {
    final Map<JobOption, String> values;
    final Set<JobOption> explicit = EnumSet.noneOf(JobOption.class);
    final Ili2dbSchemaOptions.Mapping mapping;
    final DatabaseCommand.Nullability nullability;
    final boolean creating;
    final List<String> datasets;
    final List<String> repositories;
    private final Parsed args;

    CommandSettings(Parsed args, JobProfileReader.Profile profile) {
        this.args = args;
        values = profile.active();
        repositories = args.has("repository") ? args.many("repository") : list(MODELDIR);
        datasets = args.has("dataset") ? args.many("dataset")
                : values.containsKey(DATASET) ? List.of(get(DATASET)) : List.of();
        values.remove(MODELDIR);
        values.remove(DATASET);
        boolean combined = false;
        for (var key : values.keySet()) {
            if (key == DO_SCHEMA_IMPORT) combined = enabled(key);
            if (key == VER4_NO_SCHEMA_IMPORT && enabled(key)) combined = false;
        }
        if (args.has("with-schema")) combined = args.enabled("with-schema");
        combined = combined && args.action() == IMPORT;
        values.put(DO_SCHEMA_IMPORT, Boolean.toString(combined));
        creating = args.action() == SCHEMAIMPORT || combined;
        if (combined && args.has("pre-script")) throw new DbException("No pre-script for combined import");
        var base = Ili2dbSchemaOptions.mapping(values);
        if (args.has("mapping")) {
            base = args.get("mapping").equals("smart")
                    ? Ili2dbSchemaOptions.mapping(Map.of())
                    : new Ili2dbSchemaOptions.Mapping(DbInheritance.Profile.NEW_CLASS, Set.of());
            explicit.addAll(Ili2dbSchemaOptions.MAPPING.keySet());
            explicit.add(NO_SMART_MAPPING);
        }
        var inheritance = base.inheritance();
        if (args.has("inheritance")) {
            inheritance = switch (args.get("inheritance")) {
                case "smart1" -> DbInheritance.Profile.SMART1;
                case "smart2" -> DbInheritance.Profile.SMART2;
                default -> DbInheritance.Profile.NEW_CLASS;
            };
            explicit.add(SMART1_INHERITANCE);
        }
        var transforms = EnumSet.noneOf(Ili2dbLayout.AttributeTransformation.class);
        transforms.addAll(base.transformations());
        args.options().forEach((name, items) -> {
            var spec = option(name);
            if (!creating && spec.requiresCreation())
                throw new DbException("--" + name + " requires schema creation");
            var key = spec.setting();
            if (key == null || key == MODELDIR || key == DATASET) return;
            explicit.add(key);
            if (key == DOMAINS || key == MODEL_SRS_CODE) assignments(items);
            if (Set.of(MODELS, BASKETS, TOPICS, EXPORT_MODELS, MODEL_SRS_CODE, NAME_LANG).contains(key)
                    && items.stream().anyMatch(v -> v.contains(";"))) throw new DbException("Repeat --" + name);
            values.remove(key);
            values.put(key, String.join(key == DOMAINS ? " " : ";", items));
            var transformation = Ili2dbSchemaOptions.MAPPING.get(key);
            if (transformation != null) {
                if (enabled(key)) transforms.add(transformation);
                else transforms.remove(transformation);
            }
        });
        explicit.removeIf(key -> !key.schema);
        mapping = new Ili2dbSchemaOptions.Mapping(inheritance, transforms);
        if (args.has("enum-tables")) {
            for (var key : List.of(CREATE_SINGLE_ENUM_TAB, CREATE_ENUM_TABS, CREATE_ENUM_TABS_WITH_ID)) values.remove(key);
            explicit.add(CREATE_ENUM_TABS);
            switch (args.get("enum-tables")) {
                case "single" -> values.put(CREATE_SINGLE_ENUM_TAB, "true");
                case "per-definition" -> values.put(CREATE_ENUM_TABS, "true");
                case "with-id" -> values.put(CREATE_ENUM_TABS_WITH_ID, "true");
            }
        }
        if (args.has("sql-nullability")) {
            explicit.add(SQL_ENABLE_NULL);
            nullability = DatabaseCommand.Nullability.valueOf(args.get("sql-nullability").toUpperCase(Locale.ROOT));
        } else {
            nullability = enabled(SQL_ENABLE_NULL) ? DatabaseCommand.Nullability.NULLABLE : DatabaseCommand.Nullability.MODEL;
        }
        if (creating) {
            if (enabled(CREATE_IMPORT_TABS) && explicit.contains(CREATE_BASKET_COL) && !enabled(CREATE_BASKET_COL))
                throw new DbException("--create-import-tabs requires a basket column");
            checkBackend(GPKG_MULTI_GEOM_PER_TABLE, "gpkg");
            checkBackend(ONE_GEOM_PER_TABLE, "postgis", "filegdb");
            checkBackend(DISABLE_GEOMETRY_FIELDS, "filegdb");
        }
        if (args.action() == DELETE && (values.containsKey(BASKETS) || values.containsKey(TOPICS)))
            throw new DbException("Delete cannot be filtered");
        if (args.action() == VALIDATE && args.enabled("disable-validation"))
            throw new DbException("Validation cannot be disabled");
    }

    private static void assignments(List<String> items) {
        var names = new HashSet<String>();
        for (var item : items) {
            var pair = item.split("=", -1);
            if (pair.length != 2 || pair[0].isBlank() || pair[1].isBlank() || item.matches(".*[\\s;].*")
                    || !names.add(pair[0])) throw new DbException("Invalid or duplicate assignment");
        }
    }

    private void checkBackend(JobOption key, String... supported) {
        if ((explicit.contains(key) || enabled(key)) && !List.of(supported).contains(args.get("backend")))
            throw new DbException("--" + CommandLineParser.settingName(key) + " is unsupported for this backend");
    }

    String get(JobOption key) { return values.get(key); }
    boolean enabled(JobOption key) { return Boolean.parseBoolean(get(key)); }
    List<String> list(JobOption key) { return JobConfig.list(get(key)); }
}
