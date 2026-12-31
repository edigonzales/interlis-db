package guru.interlis.db;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.List;
import java.util.TreeMap;

import static guru.interlis.db.Ili2dbLayout.AttributeTransformation.*;

/** Serialize the stored schema settings, including an explicit validator reference but no credentials. */
final class MetaConfigExport {
    private MetaConfigExport() { }

    static void write(Database db, List<String> models, Path path, String validatorConfig) throws SQLException, IOException {
        var layout = StoredLayout.readSettings(db, models);
        var result = new TreeMap<String, Object>();
        if (!models.isEmpty()) result.put("models", String.join(";", models));
        if (layout.modelEpsgAssignments() != null) result.put("modelSrsCode", layout.modelEpsgAssignments());
        layout.srsModels().ifPresent(pair -> result.put("altSrsModel", pair.setting()));
        if (layout.defaultEpsg() != 0) result.put("defaultSrsCode", layout.defaultEpsg());
        result.put("defaultSrsAuth", layout.authority());
        if (!db.profile().names().stored(Ili2dbLayout.ID_COLUMN).equals(layout.rowIdColumn())) result.put("t_id_Name", layout.rowIdColumn());
        result.put("multiSrs", layout.multiSrs());
        result.put("nameByTopic", layout.nameByTopic());
        result.put("maxNameLength", layout.naming().length());
        result.put("disableNameOptimization", layout.naming().qualified());
        result.put("createNlsTab", layout.naming().nls());
        if (!layout.naming().languages().isEmpty()) result.put("nameLang", String.join(";", layout.naming().languages()));
        result.put("sqlEnableNull", layout.sqlEnableNull());
        result.put("createGeomIdx", layout.createGeometryIndexes());
        if (db.sql() instanceof FileGdbBackend.Sql fileGdb) {
            result.put("disableGeometryFields", !fileGdb.measurements);
        }
        result.put("strokeArcs", layout.strokeArcs());
        var enums = layout.enumOptions();
        result.put("createEnumTxtCol", enums.textColumns());
        result.put("createEnumColAsItfCode", enums.itfCodes());
        result.put("beautifyEnumDispName", enums.beautify());
        switch (enums.lookup()) {
            case SINGLE -> result.put("createSingleEnumTab", true);
            case PER_DEFINITION -> result.put("createEnumTabs", true);
            case WITH_ID -> result.put("createEnumTabsWithId", true);
            case NONE -> { }
        }
        Ili2dbSchemaOptions.FLAGS.forEach((key, flag) -> result.put(key.substring(2), layout.schemaOptions().contains(flag)));
        if (layout.inheritance() == DbInheritance.Profile.NEW_CLASS && layout.transformations().isEmpty()) {
            result.put("noSmartMapping", true);
        } else {
            if (layout.inheritance() == DbInheritance.Profile.SMART1) result.put("smart1Inheritance", true);
            if (layout.inheritance() == DbInheritance.Profile.SMART2) result.put("smart2Inheritance", true);
            Ili2dbSchemaOptions.MAPPING.forEach((key, mapping) -> {
                if (mapping != EXPANDED_STRUCTURE) result.put(key.substring(2), layout.transformations().contains(mapping));
            });
            // 5.5.2 stores both settings under coalesceJson. Keep the separate switch when they differ.
            if (layout.transformations().contains(EXPANDED_STRUCTURE) != layout.transformations().contains(JSON_STRUCTURE)) {
                result.put("expandStruct", layout.transformations().contains(EXPANDED_STRUCTURE));
            }
        }
        result.putAll(JobConfig.PROFILE_DEFAULTS);
        for (var key : List.of("disableAreaValidation", "disableRounding", "exportTid", "forceTypeValidation",
                "importBid", "importTid", "skipGeometryErrors")) result.put(key, false);
        result.put("disableValidation", true);
        var text = new StringBuilder("[CONFIGURATION]\n");
        if (validatorConfig != null) {
            if (validatorConfig.contains("\"") || validatorConfig.lines().count() != 1
                    || !validatorConfig.equals(validatorConfig.strip()) || validatorConfig.contains("://")) {
                throw new DbException("Expected a local --validConfig name or ilidata identifier");
            }
            text.append("org.interlis2.validator.config=\"").append(validatorConfig).append("\"\n");
        }
        text.append("[ch.ehi.ili2db]\n");
        result.forEach((key, value) -> text.append(key).append('=').append(value).append('\n'));
        Files.writeString(path, text);
    }
}
