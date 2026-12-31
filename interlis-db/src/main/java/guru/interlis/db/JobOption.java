package guru.interlis.db;

import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Allowed profile settings. The INI spelling is independent of the command line. */
enum JobOption {
    ALT_SRS_MODEL("altSrsModel", false, true),
    BASKETS("baskets", false, false),
    BEAUTIFY_ENUM_DISP_NAME("beautifyEnumDispName", true, true),
    COALESCE_ARRAY("coalesceArray", true, true),
    COALESCE_CATALOGUE_REF("coalesceCatalogueRef", true, true),
    COALESCE_JSON("coalesceJson", true, true),
    COALESCE_MULTI_LINE("coalesceMultiLine", true, true),
    COALESCE_MULTI_POINT("coalesceMultiPoint", true, true),
    COALESCE_MULTI_SURFACE("coalesceMultiSurface", true, true),
    CREATE_BASKET_COL("createBasketCol", true, true),
    CREATE_DATASET_COL("createDatasetCol", true, true),
    CREATE_DATE_TIME_CHECKS("createDateTimeChecks", true, true),
    CREATE_ENUM_COL_AS_ITF_CODE("createEnumColAsItfCode", true, true),
    CREATE_ENUM_TABS("createEnumTabs", true, true),
    CREATE_ENUM_TABS_WITH_ID("createEnumTabsWithId", true, true),
    CREATE_ENUM_TXT_COL("createEnumTxtCol", true, true),
    CREATE_FK("createFk", true, true),
    CREATE_FK_IDX("createFkIdx", true, true),
    CREATE_GEOM_IDX("createGeomIdx", true, true),
    CREATE_IMPORT_TABS("createImportTabs", true, true),
    CREATE_MANDATORY_CHECKS("createMandatoryChecks", true, true),
    CREATE_META_INFO("createMetaInfo", true, true),
    CREATE_NLS_TAB("createNlsTab", true, true),
    CREATE_NUM_CHECKS("createNumChecks", true, true),
    CREATE_SINGLE_ENUM_TAB("createSingleEnumTab", true, true),
    CREATE_STD_COLS("createStdCols", true, true),
    CREATE_TEXT_CHECKS("createTextChecks", true, true),
    CREATE_TID_COL("createTidCol", true, true),
    CREATE_TYPE_CONSTRAINT("createTypeConstraint", true, true),
    CREATE_TYPE_DISCRIMINATOR("createTypeDiscriminator", true, true),
    CREATE_UNIQUE("createUnique", true, true),
    DATASET("dataset", false, false),
    DEFAULT_SRS_AUTH("defaultSrsAuth", false, true),
    DEFAULT_SRS_CODE("defaultSrsCode", false, true),
    DISABLE_AREA_VALIDATION("disableAreaValidation", true, false),
    DISABLE_BOUNDARY_RECODING("disableBoundaryRecoding", true, false),
    DISABLE_GEOMETRY_FIELDS("disableGeometryFields", true, true),
    DISABLE_NAME_OPTIMIZATION("disableNameOptimization", true, true),
    DISABLE_ROUNDING("disableRounding", true, false),
    DISABLE_VALIDATION("disableValidation", true, false),
    DO_SCHEMA_IMPORT("doSchemaImport", true, false),
    DOMAINS("domains", false, false),
    EXPAND_LOCALISED("expandLocalised", true, true),
    EXPAND_MULTILINGUAL("expandMultilingual", true, true),
    EXPAND_STRUCT("expandStruct", true, true),
    EXPORT_CRS_MODELS("exportCrsModels", false, false),
    EXPORT_FETCH_SIZE("exportFetchSize", false, false),
    EXPORT_MODELS("exportModels", false, false),
    EXPORT_TID("exportTid", true, false),
    FORCE_TYPE_VALIDATION("forceTypeValidation", true, false),
    GPKG_MULTI_GEOM_PER_TABLE("gpkgMultiGeomPerTable", true, true),
    ID_SEQ_MAX("idSeqMax", false, false),
    ID_SEQ_MIN("idSeqMin", false, false),
    ILI_META_ATTRS("iliMetaAttrs", false, true),
    IMPORT_BATCH_SIZE("importBatchSize", false, false),
    IMPORT_BID("importBid", true, false),
    IMPORT_TID("importTid", true, false),
    MAX_NAME_LENGTH("maxNameLength", false, true),
    MODEL_SRS_CODE("modelSrsCode", false, true),
    MODELDIR("modeldir", false, false),
    MODELS("models", false, false),
    MULTI_SRS("multiSrs", true, true),
    NAME_BY_TOPIC("nameByTopic", true, true),
    NAME_LANG("nameLang", false, true),
    NO_SMART_MAPPING("noSmartMapping", true, true),
    ONE_GEOM_PER_TABLE("oneGeomPerTable", true, true),
    SKIP_GEOMETRY_ERRORS("skipGeometryErrors", true, false),
    SKIP_REFERENCE_ERRORS("skipReferenceErrors", true, false),
    SMART1_INHERITANCE("smart1Inheritance", true, true),
    SMART2_INHERITANCE("smart2Inheritance", true, true),
    SQL_COLS_AS_TEXT("sqlColsAsText", true, true),
    SQL_ENABLE_NULL("sqlEnableNull", true, true),
    SQL_EXT_REF_COLS("sqlExtRefCols", true, true),
    STROKE_ARCS("strokeArcs", true, true),
    ID_COLUMN("t_id_Name", false, true),
    TOPICS("topics", false, false),
    VALID_CONFIG("validConfig", false, false),
    VER4_NO_SCHEMA_IMPORT("ver4-noSchemaImport", true, false),
    VER4_TRANSLATION("ver4-translation", true, false);

    final String key;
    final boolean toggle;
    final boolean schema;

    JobOption(String key, boolean toggle, boolean schema) {
        this.key = key;
        this.toggle = toggle;
        this.schema = schema;
    }

    private static final Map<String, JobOption> BY_KEY = Stream.of(values())
            .collect(Collectors.toUnmodifiableMap(option -> option.key, option -> option));

    static JobOption find(String key) { return BY_KEY.get(key); }

    boolean accepts(String value) {
        return !toggle || Set.of("true", "false", "NULL").contains(value);
    }
}
