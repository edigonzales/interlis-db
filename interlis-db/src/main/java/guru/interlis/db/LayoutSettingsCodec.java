package guru.interlis.db;

import guru.interlis.db.DbMapping.CrsDefaults;
import guru.interlis.db.Ili2dbLayout.AttributeTransformation;
import guru.interlis.db.Ili2dbLayout.SchemaOption;

import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static guru.interlis.db.DbMapping.unsupported;
import static guru.interlis.db.Ili2dbLayout.PREFIX;
import static guru.interlis.db.Ili2dbLayout.SCHEMA_SENDER;
import static guru.interlis.db.Ili2dbLayout.T_ID;

/** SETTINGS profile written for ili2db 5.5.2. The reader also accepts the 5.5.1 point layout. */
final class LayoutSettingsCodec {
    static final String UUID_DEFAULT = "uuid_generate_v4()";

    record Format(String sender, boolean splitByDefault, String uuidDefault, IdentifierRules names) { }

    private LayoutSettingsCodec() { }

    record Settings(boolean splitGeometries, int defaultEpsg, String modelEpsgAssignments, boolean referenceEpsgHeader,
                    boolean multiSrs, Optional<DbCrsPair.Models> srsModels, boolean createGeometryIndexes, boolean sqlEnableNull,
                    DbInheritance.Profile inheritance, boolean strokeArcs,
                    Set<Ili2dbLayout.AttributeTransformation> transformations, DbEnumOptions enumOptions,
                    Set<Ili2dbLayout.SchemaOption> schemaOptions, String rowIdColumn, boolean nameByTopic, SqlNames.Naming naming) {
        CrsDefaults crs(String model) {
            return new CrsDefaults(defaultEpsg, modelEpsg(modelEpsgAssignments, model));
        }
    }

    private record Rule(String tag, String value) { }

    private static Rule rule(SchemaOption option) {
        return switch (option) {
            case BASKET_COLUMN -> new Rule(PREFIX + "BasketHandling", "readWrite");
            case TID_COLUMN -> new Rule(PREFIX + "TidHandling", "property");
            case FOREIGN_KEY_INDEX -> new Rule(PREFIX + "createForeignKeyIndex", "yes");
            case FOREIGN_KEY -> new Rule(PREFIX + "createForeignKey", "yes");
            case EXTERNAL_REFERENCE_TEXT -> new Rule(PREFIX + "SqlExtRefCols", "enable");
            case SCALAR_TEXT -> new Rule(PREFIX + "SqlColsAsText", "enable");
            case TYPE_DISCRIMINATOR -> new Rule(PREFIX + "typeDiscriminator", "always");
            case TYPE_CONSTRAINT -> new Rule(PREFIX + "createTypeConstraint", "True");
            case DATASET_COLUMN -> new Rule(PREFIX + "createDatasetCols", "addDatasetCol");
            case STANDARD_COLUMNS -> new Rule(PREFIX + "createStdCols", "all");
            case IMPORT_TABS -> new Rule(PREFIX + "importTabs", "simple");
            case UNIQUE -> new Rule(PREFIX + "uniqueConstraints", "create");
            case NUMERIC_CHECKS -> new Rule(PREFIX + "numericCheckConstraints", "create");
            case TEXT_CHECKS -> new Rule(PREFIX + "textCheckConstraints", "create");
            case DATE_TIME_CHECKS -> new Rule(PREFIX + "datetimeCheckConstraints", "create");
            case MANDATORY_CHECKS -> new Rule(PREFIX + "mandatoryCheckConstraints", "create");
            case META_INFO -> new Rule(PREFIX + "createMetaInfo", "True");
        };
    }

    // Expanded arrays have per-attribute TRAFO entries only. Their tag is shared with coalesced arrays.
    private static boolean global(AttributeTransformation transformation) {
        return transformation != AttributeTransformation.EXPANDED_ARRAY;
    }

    static Settings forPlan(SchemaPlan plan, boolean indexes) {
        return new Settings(plan.splitGeometries(), plan.defaultEpsg(), null, false, plan.multiSrs(),
                plan.mapping().crsPair().map(DbCrsPair::assignment), indexes, !plan.sqlNotNull(), plan.mapping().profile(),
                plan.strokeArcs(), plan.transformations(), plan.enumOptions(), plan.schemaOptions(), plan.names().rowId(), plan.names().byTopic(), plan.names().naming());
    }

    static Map<String, String> encode(Settings plan, Format format) {
        var rows = new LinkedHashMap<String, String>();
        rows.put(PREFIX + "sender", SCHEMA_SENDER);
        if (!T_ID.equalsIgnoreCase(plan.rowIdColumn())) rows.put(Ili2dbLayout.ID_COLUMN_SETTING, plan.rowIdColumn());
        if (plan.nameByTopic()) rows.put(PREFIX + "nameOptimization", "topic");
        if (plan.sqlEnableNull()) rows.put(PREFIX + "SqlNull", "enable");
        rows.put(PREFIX + "defaultSrsAuthority", "EPSG");
        if (plan.defaultEpsg() != 0) rows.put(PREFIX + "defaultSrsCode", Integer.toString(plan.defaultEpsg()));
        rows.put(PREFIX + "maxSqlNameLength", Integer.toString(plan.naming().length()));
        if (plan.naming().qualified()) rows.put(PREFIX + "nameOptimization", "disable");
        if (!plan.naming().languages().isEmpty()) rows.put(PREFIX + "nameLanguage", String.join(";", plan.naming().languages()));
        if (plan.naming().nls()) rows.put(PREFIX + "createNlsTab", "True");
        if (plan.enumOptions().itfCodes()) rows.put(Ili2dbLayout.ENUM_ITF_CODE, "yes");
        if (plan.enumOptions().textColumns()) rows.put(Ili2dbLayout.ENUM_TEXT_COLUMN, "addTxtCol");
        if (plan.enumOptions().beautify()) rows.put(Ili2dbLayout.ENUM_BEAUTIFY, "underscore");
        if (plan.enumOptions().lookup() != DbEnumOptions.Lookup.NONE) {
            rows.put(Ili2dbLayout.ENUM_DEFINITIONS, plan.enumOptions().lookup().setting);
        }
        String inheritance = plan.inheritance().setting;
        if (inheritance != null) rows.put(PREFIX + "inheritanceTrafo", inheritance);
        for (var transformation : Ili2dbLayout.AttributeTransformation.values()) {
            if (global(transformation) && plan.transformations().contains(transformation)) rows.put(transformation.tag, transformation.setting);
        }
        for (var option : Ili2dbLayout.SchemaOption.values()) {
            if (plan.schemaOptions().contains(option)) {
                var rule = rule(option);
                rows.put(rule.tag(), rule.value());
            }
        }
        rows.put("ch.interlis.ili2c.ilidirs", "%ILI_FROM_DB");
        if (plan.multiSrs()) rows.put(Ili2dbLayout.USE_EPSG_IN_NAMES, "True");
        if (plan.strokeArcs()) rows.put(Ili2dbLayout.STROKE_ARCS, Ili2dbLayout.STROKE_ARCS_ENABLED);
        if (plan.srsModels().isPresent()) {
            rows.put(Ili2dbLayout.SRS_MODEL_ASSIGNMENT, plan.srsModels().orElseThrow().setting());
        }
        if (plan.splitGeometries() || format.splitByDefault()) {
            rows.put(Ili2dbLayout.GEOMETRY_LAYOUT, plan.splitGeometries()
                    ? Ili2dbLayout.SINGLE_GEOMETRY : Ili2dbLayout.MULTIPLE_GEOMETRIES);
        }
        if (format.uuidDefault() != null) rows.put(PREFIX + "uuidDefaultValue", format.uuidDefault());
        if (plan.createGeometryIndexes()) rows.put(Ili2dbLayout.CREATE_GEOMETRY_INDEX, "True");
        return Collections.unmodifiableMap(rows);
    }

    static Settings decode(Map<String, String> settings, Format format, List<String> models) {
        String sender = settings.get(PREFIX + "sender");
        String tool = format.sender();
        if (!SCHEMA_SENDER.equals(sender) && !isSender(sender, tool + "-5.5.1") && !isSender(sender, tool + "-5.5.2")) {
            throw unsupported("expected a supported schema created by interlis-db or " + tool + " 5.5.1 or 5.5.2");
        }
        int length;
        try { length = Integer.parseInt(settings.getOrDefault(PREFIX + "maxSqlNameLength", "60")); }
        catch (NumberFormatException e) { throw new DbException("Invalid SETTINGS.maxSqlNameLength"); }
        var naming = new SqlNames.Naming(length, "disable".equals(settings.get(PREFIX + "nameOptimization")),
                Ili2dbCli.list(settings.get(PREFIX + "nameLanguage")), optionalSetting(settings, PREFIX + "createNlsTab", "True"));
        boolean byTopic = "topic".equals(settings.get(PREFIX + "nameOptimization"));
        String rowIdColumn = settings.getOrDefault(Ili2dbLayout.ID_COLUMN_SETTING, T_ID);
        if (rowIdColumn == null || rowIdColumn.isBlank() || rowIdColumn.indexOf(0) >= 0) {
            throw new DbException("Invalid SETTINGS.colName_T_ID");
        }
        rowIdColumn = format.names().stored(rowIdColumn);
        boolean sqlEnableNull = optionalSetting(settings, PREFIX + "SqlNull", "enable");
        requireSetting(settings, "defaultSrsAuthority", "EPSG");
        String value = settings.get(PREFIX + "defaultSrsCode");
        int defaultEpsg = value == null ? 0 : Ili2dbLayout.parseEpsgCode(value, "SETTINGS.defaultSrsCode");
        String modelEpsg = settings.get(PREFIX + "modelSrsCode");
        var inheritance = switch (settings.get(PREFIX + "inheritanceTrafo")) {
            case null -> DbInheritance.Profile.NEW_CLASS;
            case "smart1" -> DbInheritance.Profile.SMART1;
            case "smart2" -> DbInheritance.Profile.SMART2;
            default -> throw unsupported("SETTINGS.inheritanceTrafo");
        };
        var enumOptions = new DbEnumOptions(optionalSetting(settings, Ili2dbLayout.ENUM_ITF_CODE, "yes"),
                optionalSetting(settings, Ili2dbLayout.ENUM_TEXT_COLUMN, "addTxtCol"),
                optionalSetting(settings, Ili2dbLayout.ENUM_BEAUTIFY, "underscore"),
                switch (settings.get(Ili2dbLayout.ENUM_DEFINITIONS)) {
                    case "singleTable" -> DbEnumOptions.Lookup.SINGLE;
                    case "multiTable" -> DbEnumOptions.Lookup.PER_DEFINITION;
                    case "multiTableWithId" -> DbEnumOptions.Lookup.WITH_ID;
                    case null, default -> DbEnumOptions.Lookup.NONE;
                });
        String epsgNames = settings.get(Ili2dbLayout.USE_EPSG_IN_NAMES);
        if (epsgNames != null && !List.of("True", "False").contains(epsgNames)) {
            throw unsupported("SETTINGS.useEpsgInNames=" + epsgNames);
        }
        boolean multiSrs = "True".equals(epsgNames);
        var srsModels = Optional.ofNullable(settings.get(Ili2dbLayout.SRS_MODEL_ASSIGNMENT)).map(assignment ->
                DbCrsPair.Models.parse(assignment, assignment.split("=", 2)[0]));
        if (srsModels.isPresent() && !multiSrs) throw unsupported("SETTINGS.srsModelAssignment requires --multiSrs");
        srsModels = srsModels.filter(pair -> !Collections.disjoint(models, pair.names()));
        if (srsModels.isPresent() && !models.equals(List.of(srsModels.orElseThrow().original()))) {
            throw unsupported("select the original CRS model by itself: " + srsModels.orElseThrow().original());
        }
        String geometryLayout = settings.get(Ili2dbLayout.GEOMETRY_LAYOUT);
        boolean referenceEpsgHeader = isSender(sender, "ili2gpkg-5.5.2");
        boolean indexes = "True".equals(settings.get(Ili2dbLayout.CREATE_GEOMETRY_INDEX));
        boolean strokeArcs = settings.containsKey(Ili2dbLayout.STROKE_ARCS);
        if (strokeArcs && !Ili2dbLayout.STROKE_ARCS_ENABLED.equals(settings.get(Ili2dbLayout.STROKE_ARCS))) {
            throw unsupported("SETTINGS.StrokeArcs");
        }
        var transformations = EnumSet.noneOf(AttributeTransformation.class);
        for (var transformation : AttributeTransformation.values()) {
            if (global(transformation) && optionalSetting(settings, transformation.tag, transformation.setting)) {
                transformations.add(transformation);
            }
        }
        var defaults = Set.copyOf(transformations);
        var schemaOptions = EnumSet.noneOf(SchemaOption.class);
        for (var option : SchemaOption.values()) {
            var rule = rule(option);
            if ("True".equals(rule.value()) && "False".equals(settings.get(rule.tag()))) continue;
            if (optionalSetting(settings, rule.tag(), rule.value())) schemaOptions.add(option);
        }
        var enabled = Set.copyOf(schemaOptions);
        DbScalarText.checkProfile(enabled, enumOptions, defaults);
        if (Ili2dbLayout.MULTIPLE_GEOMETRIES.equals(geometryLayout)) {
            return new Settings(false, defaultEpsg, modelEpsg, referenceEpsgHeader, multiSrs, srsModels, indexes,
                    sqlEnableNull, inheritance, strokeArcs, defaults, enumOptions, enabled, rowIdColumn, byTopic, naming);
        }
        if (geometryLayout != null && !Ili2dbLayout.SINGLE_GEOMETRY.equals(geometryLayout)) {
            throw unsupported("SETTINGS.geomAttrPerTable=" + geometryLayout);
        }
        return new Settings(format.splitByDefault() || Ili2dbLayout.SINGLE_GEOMETRY.equals(geometryLayout), defaultEpsg, modelEpsg,
                referenceEpsgHeader, multiSrs, srsModels, indexes, sqlEnableNull, inheritance, strokeArcs,
                defaults, enumOptions, enabled, rowIdColumn, byTopic, naming);
    }

    private static boolean optionalSetting(Map<String, String> settings, String key, String supported) {
        String value = settings.get(key);
        if (value == null) return false;
        if (!supported.equals(value)) throw unsupported("SETTINGS." + key.substring(PREFIX.length()));
        return true;
    }

    private static int modelEpsg(String assignments, String modelName) {
        if (assignments == null || assignments.isBlank()) return 0;
        int epsg = 0;
        for (String assignment : assignments.split(";")) {
            int separator = assignment.indexOf('=');
            if (separator <= 0) throw unsupported("invalid SETTINGS.modelSrsCode assignment");
            if (!modelName.equals(assignment.substring(0, separator))) continue;
            if (epsg != 0) throw unsupported("multiple SETTINGS.modelSrsCode assignments for " + modelName);
            epsg = Ili2dbLayout.parseEpsgCode(assignment.substring(separator + 1), "SETTINGS.modelSrsCode for " + modelName);
        }
        return epsg;
    }

    private static boolean isSender(String sender, String version) {
        return sender != null && (sender.equals(version) || sender.startsWith(version + "-"));
    }

    private static void requireSetting(Map<String, String> settings, String tag, String value) {
        if (!value.equals(settings.get(PREFIX + tag))) {
            throw unsupported("SETTINGS must contain " + PREFIX + tag + "=" + value);
        }
    }
}
