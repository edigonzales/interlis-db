package guru.interlis.db;

import guru.interlis.db.Ili2dbLayout.AttributeTransformation;
import guru.interlis.db.Ili2dbLayout.SchemaOption;

import java.util.Map;

import static java.util.Map.entry;

/** Exact 5.5.2 spellings. No implicit aliases for native CLI flags. */
final class Ili2dbSchemaOptions {
    private Ili2dbSchemaOptions() { }

    /** Omitted flags inherit the stored layout. Explicit flags must describe that layout. */
    static void checkStored(DatabaseCommand.CreateSchema create, LayoutSettingsCodec.Settings stored) {
        var schema = create.schema();
        for (var key : create.specified()) {
            boolean matches = switch (key) {
                case "--defaultSrsAuth" -> create.crs().authority().equals(stored.authority());
                case "--defaultSrsCode" -> schema.defaultEpsg() == stored.defaultEpsg();
                case "--gpkgMultiGeomPerTable", "--oneGeomPerTable" -> schema.splitGeometries() == stored.splitGeometries();
                case "--modelSrsCode" -> create.crs().models().equals(stored.crs().models());
                case "--altSrsModel" -> create.srsModels().equals(stored.srsModels());
                case "--multiSrs" -> schema.multiSrs() == stored.multiSrs();
                case "--sqlEnableNull" -> create.sqlNotNull() != stored.sqlEnableNull();
                case "--createGeomIdx" -> schema.createGeometryIndexes() == stored.createGeometryIndexes();
                case "--strokeArcs" -> create.strokeArcs() == stored.strokeArcs();
                case "--t_id_Name" -> create.names().rowId().equalsIgnoreCase(stored.rowIdColumn());
                case "--disableNameOptimization" -> create.names().naming().qualified() == stored.naming().qualified();
                case "--maxNameLength" -> create.names().naming().length() == stored.naming().length();
                case "--nameLang" -> create.names().naming().languages().equals(stored.naming().languages());
                case "--createNlsTab" -> create.names().naming().nls() == stored.naming().nls();
                case "--nameByTopic" -> create.names().byTopic() == stored.nameByTopic();
                case "--smart1Inheritance", "--smart2Inheritance", "--noSmartMapping" -> create.inheritance() == stored.inheritance();
                case "--createEnumTabs", "--createEnumTabsWithId", "--createSingleEnumTab" ->
                        create.enumOptions().lookup() == stored.enumOptions().lookup();
                case "--createEnumTxtCol" -> create.enumOptions().textColumns() == stored.enumOptions().textColumns();
                case "--createEnumColAsItfCode" -> create.enumOptions().itfCodes() == stored.enumOptions().itfCodes();
                case "--beautifyEnumDispName" -> create.enumOptions().beautify() == stored.enumOptions().beautify();
                default -> {
                    if (FLAGS.containsKey(key)) yield schema.schemaOptions().contains(FLAGS.get(key))
                            == stored.schemaOptions().contains(FLAGS.get(key));
                    if (MAPPING.containsKey(key)) yield create.transformations().contains(MAPPING.get(key))
                            == stored.transformations().contains(MAPPING.get(key));
                    yield true;
                }
            };
            if (!matches) throw new DbException(key + " conflicts with the existing ili2db SETTINGS");
        }
    }

    static final Map<String, SchemaOption> FLAGS = Map.ofEntries(
            entry("--createBasketCol", SchemaOption.BASKET_COLUMN),
            entry("--createTidCol", SchemaOption.TID_COLUMN),
            entry("--createFkIdx", SchemaOption.FOREIGN_KEY_INDEX),
            entry("--createFk", SchemaOption.FOREIGN_KEY),
            entry("--sqlExtRefCols", SchemaOption.EXTERNAL_REFERENCE_TEXT),
            entry("--sqlColsAsText", SchemaOption.SCALAR_TEXT),
            entry("--createTypeDiscriminator", SchemaOption.TYPE_DISCRIMINATOR),
            entry("--createTypeConstraint", SchemaOption.TYPE_CONSTRAINT),
            entry("--createDatasetCol", SchemaOption.DATASET_COLUMN),
            entry("--createStdCols", SchemaOption.STANDARD_COLUMNS),
            entry("--createImportTabs", SchemaOption.IMPORT_TABS),
            entry("--createUnique", SchemaOption.UNIQUE),
            entry("--createNumChecks", SchemaOption.NUMERIC_CHECKS),
            entry("--createTextChecks", SchemaOption.TEXT_CHECKS),
            entry("--createDateTimeChecks", SchemaOption.DATE_TIME_CHECKS),
            entry("--createMandatoryChecks", SchemaOption.MANDATORY_CHECKS),
            entry("--createMetaInfo", SchemaOption.META_INFO));

    static final Map<String, AttributeTransformation> MAPPING = Map.ofEntries(
            entry("--coalesceCatalogueRef", AttributeTransformation.CATALOGUE_REFERENCE),
            entry("--expandMultilingual", AttributeTransformation.MULTILINGUAL),
            entry("--expandLocalised", AttributeTransformation.LOCALISED),
            entry("--coalesceMultiPoint", AttributeTransformation.MULTIPOINT),
            entry("--coalesceMultiLine", AttributeTransformation.MULTILINE),
            entry("--coalesceMultiSurface", AttributeTransformation.MULTISURFACE),
            entry("--expandStruct", AttributeTransformation.EXPANDED_STRUCTURE),
            entry("--coalesceJson", AttributeTransformation.JSON_STRUCTURE),
            entry("--coalesceArray", AttributeTransformation.ARRAY));
}
