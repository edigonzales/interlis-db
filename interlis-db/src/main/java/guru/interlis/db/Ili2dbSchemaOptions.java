package guru.interlis.db;

import guru.interlis.db.Ili2dbLayout.AttributeTransformation;
import guru.interlis.db.Ili2dbLayout.SchemaOption;

import java.util.Map;
import java.util.Set;
import java.util.EnumSet;

import static java.util.Map.entry;

/** Bind typed schema settings and check them against the stored layout. */
final class Ili2dbSchemaOptions {
    private Ili2dbSchemaOptions() { }

    record Mapping(DbInheritance.Profile inheritance, Set<AttributeTransformation> transformations) {
        Mapping { transformations = Set.copyOf(transformations); }
    }

    /** The order of effective switches matters in an ili2db profile. False does not undo an action. */
    static Mapping mapping(Map<JobOption, String> settings) {
        var inheritance = DbInheritance.Profile.SMART1;
        var transformations = EnumSet.copyOf(MAPPING.values());
        for (var entry : settings.entrySet()) {
            if (!Boolean.parseBoolean(entry.getValue())) continue;
            switch (entry.getKey()) {
                case NO_SMART_MAPPING -> {
                    inheritance = DbInheritance.Profile.NEW_CLASS;
                    transformations.clear();
                }
                case SMART1_INHERITANCE -> inheritance = DbInheritance.Profile.SMART1;
                case SMART2_INHERITANCE -> inheritance = DbInheritance.Profile.SMART2;
                default -> {
                    var mapping = MAPPING.get(entry.getKey());
                    if (mapping != null) transformations.add(mapping);
                }
            }
        }
        return new Mapping(inheritance, transformations);
    }

    /** Omitted flags inherit the stored layout. Explicit flags must describe that layout. */
    static void checkStored(DatabaseCommand.CreateSchema create, LayoutSettingsCodec.Settings stored) {
        var schema = create.schema();
        for (var key : create.specified()) {
            boolean matches = switch (key) {
                case DEFAULT_SRS_AUTH -> create.crs().authority().equals(stored.authority());
                case DEFAULT_SRS_CODE -> schema.defaultEpsg() == stored.defaultEpsg();
                case GPKG_MULTI_GEOM_PER_TABLE, ONE_GEOM_PER_TABLE -> schema.splitGeometries() == stored.splitGeometries();
                case MODEL_SRS_CODE -> create.crs().models().equals(stored.crs().models());
                case ALT_SRS_MODEL -> create.srsModels().equals(stored.srsModels());
                case MULTI_SRS -> schema.multiSrs() == stored.multiSrs();
                case SQL_ENABLE_NULL -> create.sqlNotNull() != stored.sqlEnableNull();
                case CREATE_GEOM_IDX -> schema.createGeometryIndexes() == stored.createGeometryIndexes();
                case STROKE_ARCS -> create.strokeArcs() == stored.strokeArcs();
                case ID_COLUMN -> create.names().rowId().equalsIgnoreCase(stored.rowIdColumn());
                case DISABLE_NAME_OPTIMIZATION -> create.names().naming().qualified() == stored.naming().qualified();
                case MAX_NAME_LENGTH -> create.names().naming().length() == stored.naming().length();
                case NAME_LANG -> create.names().naming().languages().equals(stored.naming().languages());
                case CREATE_NLS_TAB -> create.names().naming().nls() == stored.naming().nls();
                case NAME_BY_TOPIC -> create.names().byTopic() == stored.nameByTopic();
                case SMART1_INHERITANCE, SMART2_INHERITANCE, NO_SMART_MAPPING -> create.inheritance() == stored.inheritance();
                case CREATE_ENUM_TABS, CREATE_ENUM_TABS_WITH_ID, CREATE_SINGLE_ENUM_TAB ->
                        create.enumOptions().lookup() == stored.enumOptions().lookup();
                case CREATE_ENUM_TXT_COL -> create.enumOptions().textColumns() == stored.enumOptions().textColumns();
                case CREATE_ENUM_COL_AS_ITF_CODE -> create.enumOptions().itfCodes() == stored.enumOptions().itfCodes();
                case BEAUTIFY_ENUM_DISP_NAME -> create.enumOptions().beautify() == stored.enumOptions().beautify();
                default -> {
                    if (FLAGS.containsKey(key)) yield schema.schemaOptions().contains(FLAGS.get(key))
                            == stored.schemaOptions().contains(FLAGS.get(key));
                    if (MAPPING.containsKey(key)) yield create.transformations().contains(MAPPING.get(key))
                            == stored.transformations().contains(MAPPING.get(key));
                    yield true;
                }
            };
            if (!matches) throw new DbException("Schema options conflict with the existing ili2db SETTINGS (" + key + ")");
        }
    }

    static final Map<JobOption, SchemaOption> FLAGS = Map.ofEntries(
            entry(JobOption.CREATE_BASKET_COL, SchemaOption.BASKET_COLUMN),
            entry(JobOption.CREATE_TID_COL, SchemaOption.TID_COLUMN),
            entry(JobOption.CREATE_FK_IDX, SchemaOption.FOREIGN_KEY_INDEX),
            entry(JobOption.CREATE_FK, SchemaOption.FOREIGN_KEY),
            entry(JobOption.SQL_EXT_REF_COLS, SchemaOption.EXTERNAL_REFERENCE_TEXT),
            entry(JobOption.SQL_COLS_AS_TEXT, SchemaOption.SCALAR_TEXT),
            entry(JobOption.CREATE_TYPE_DISCRIMINATOR, SchemaOption.TYPE_DISCRIMINATOR),
            entry(JobOption.CREATE_TYPE_CONSTRAINT, SchemaOption.TYPE_CONSTRAINT),
            entry(JobOption.CREATE_DATASET_COL, SchemaOption.DATASET_COLUMN),
            entry(JobOption.CREATE_STD_COLS, SchemaOption.STANDARD_COLUMNS),
            entry(JobOption.CREATE_IMPORT_TABS, SchemaOption.IMPORT_TABS),
            entry(JobOption.CREATE_UNIQUE, SchemaOption.UNIQUE),
            entry(JobOption.CREATE_NUM_CHECKS, SchemaOption.NUMERIC_CHECKS),
            entry(JobOption.CREATE_TEXT_CHECKS, SchemaOption.TEXT_CHECKS),
            entry(JobOption.CREATE_DATE_TIME_CHECKS, SchemaOption.DATE_TIME_CHECKS),
            entry(JobOption.CREATE_MANDATORY_CHECKS, SchemaOption.MANDATORY_CHECKS),
            entry(JobOption.CREATE_META_INFO, SchemaOption.META_INFO));

    static final Map<JobOption, AttributeTransformation> MAPPING = Map.ofEntries(
            entry(JobOption.COALESCE_CATALOGUE_REF, AttributeTransformation.CATALOGUE_REFERENCE),
            entry(JobOption.EXPAND_MULTILINGUAL, AttributeTransformation.MULTILINGUAL),
            entry(JobOption.EXPAND_LOCALISED, AttributeTransformation.LOCALISED),
            entry(JobOption.COALESCE_MULTI_POINT, AttributeTransformation.MULTIPOINT),
            entry(JobOption.COALESCE_MULTI_LINE, AttributeTransformation.MULTILINE),
            entry(JobOption.COALESCE_MULTI_SURFACE, AttributeTransformation.MULTISURFACE),
            entry(JobOption.EXPAND_STRUCT, AttributeTransformation.EXPANDED_STRUCTURE),
            entry(JobOption.COALESCE_JSON, AttributeTransformation.JSON_STRUCTURE),
            entry(JobOption.COALESCE_ARRAY, AttributeTransformation.ARRAY));
}
