package guru.interlis.db;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.List;
import java.util.TreeMap;
import java.util.Map;
import java.util.Set;
import guru.interlis.db.Ili2dbLayout.AttributeTransformation;

/** Serialize the stored schema settings, including an explicit validator reference but no credentials. */
final class MetaConfigExport {
    private MetaConfigExport() { }

    static void write(Database db, List<String> models, Path path, String validatorConfig) throws SQLException, IOException {
        var layout = StoredLayout.readSettings(db, models);
        var result = new TreeMap<String, Object>();
        if (!models.isEmpty()) result.put(JobOption.MODELS.key, String.join(";", models));
        if (layout.modelEpsgAssignments() != null) result.put(JobOption.MODEL_SRS_CODE.key, layout.modelEpsgAssignments());
        layout.srsModels().ifPresent(pair -> result.put(JobOption.ALT_SRS_MODEL.key, pair.setting()));
        if (layout.defaultEpsg() != 0) result.put(JobOption.DEFAULT_SRS_CODE.key, layout.defaultEpsg());
        result.put(JobOption.DEFAULT_SRS_AUTH.key, layout.authority());
        if (!db.profile().names().stored(Ili2dbLayout.ID_COLUMN).equals(layout.rowIdColumn())) result.put(JobOption.ID_COLUMN.key, layout.rowIdColumn());
        result.put(JobOption.MULTI_SRS.key, layout.multiSrs());
        result.put(JobOption.NAME_BY_TOPIC.key, layout.nameByTopic());
        result.put(JobOption.MAX_NAME_LENGTH.key, layout.naming().length());
        result.put(JobOption.DISABLE_NAME_OPTIMIZATION.key, layout.naming().qualified());
        result.put(JobOption.CREATE_NLS_TAB.key, layout.naming().nls());
        if (!layout.naming().languages().isEmpty()) result.put(JobOption.NAME_LANG.key, String.join(";", layout.naming().languages()));
        result.put(JobOption.SQL_ENABLE_NULL.key, layout.sqlEnableNull());
        result.put(JobOption.CREATE_GEOM_IDX.key, layout.createGeometryIndexes());
        if (db.sql() instanceof FileGdbBackend.Sql fileGdb) {
            result.put(JobOption.DISABLE_GEOMETRY_FIELDS.key, !fileGdb.measurements);
        }
        result.put(JobOption.STROKE_ARCS.key, layout.strokeArcs());
        var enums = layout.enumOptions();
        result.put(JobOption.CREATE_ENUM_TXT_COL.key, enums.textColumns());
        result.put(JobOption.CREATE_ENUM_COL_AS_ITF_CODE.key, enums.itfCodes());
        result.put(JobOption.BEAUTIFY_ENUM_DISP_NAME.key, enums.beautify());
        switch (enums.lookup()) {
            case SINGLE -> result.put(JobOption.CREATE_SINGLE_ENUM_TAB.key, true);
            case PER_DEFINITION -> result.put(JobOption.CREATE_ENUM_TABS.key, true);
            case WITH_ID -> result.put(JobOption.CREATE_ENUM_TABS_WITH_ID.key, true);
            case NONE -> { }
        }
        Ili2dbSchemaOptions.FLAGS.forEach((key, flag) -> result.put(key.key, layout.schemaOptions().contains(flag)));
        result.putAll(JobProfileReader.PROFILE_DEFAULTS);
        for (var key : List.of(JobOption.DISABLE_AREA_VALIDATION.key, JobOption.DISABLE_ROUNDING.key, JobOption.EXPORT_TID.key, JobOption.FORCE_TYPE_VALIDATION.key,
                JobOption.IMPORT_BID.key, JobOption.IMPORT_TID.key, JobOption.SKIP_GEOMETRY_ERRORS.key)) result.put(key, false);
        result.put(JobOption.DISABLE_VALIDATION.key, true);
        var text = new StringBuilder("[CONFIGURATION]\n");
        if (validatorConfig != null) {
            if (validatorConfig.contains("\"") || validatorConfig.lines().count() != 1
                    || !validatorConfig.equals(validatorConfig.strip()) || validatorConfig.contains("://")) {
                throw new DbException("Expected a local validator configuration name or ilidata identifier");
            }
            text.append("org.interlis2.validator.config=\"").append(validatorConfig).append("\"\n");
        }
        text.append("[ch.ehi.ili2db]\n");
        appendSettings(text, result, layout.inheritance(), layout.transformations());
        Files.writeString(path, text);
    }

    static void appendSettings(StringBuilder text, Map<String, Object> result, DbInheritance.Profile inheritance,
                        Set<AttributeTransformation> transformations) {
        // False switches do not clear defaults. Reset before replaying individual switches in INI order.
        if (inheritance == DbInheritance.Profile.NEW_CLASS
                || !transformations.containsAll(Ili2dbSchemaOptions.MAPPING.values())) {
            text.append(JobOption.NO_SMART_MAPPING.key).append("=true\n");
        }
        if (inheritance == DbInheritance.Profile.SMART1) result.put(JobOption.SMART1_INHERITANCE.key, true);
        if (inheritance == DbInheritance.Profile.SMART2) result.put(JobOption.SMART2_INHERITANCE.key, true);
        if (inheritance != DbInheritance.Profile.NEW_CLASS || !transformations.isEmpty()) {
            // Unlike 5.5.2, serialize expandStruct independently of coalesceJson.
            Ili2dbSchemaOptions.MAPPING.forEach((key, mapping) ->
                    result.put(key.key, transformations.contains(mapping)));
        }
        result.forEach((key, value) -> text.append(key).append('=').append(value).append('\n'));
    }
}
