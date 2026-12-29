package guru.interlis.db;

import guru.interlis.db.Ili2dbLayout.AttributeTransformation;
import guru.interlis.db.Ili2dbLayout.SchemaOption;

import java.util.Map;

import static java.util.Map.entry;

/** Exact 5.5.2 spellings. No implicit aliases for native CLI flags. */
final class Ili2dbSchemaOptions {
    private Ili2dbSchemaOptions() { }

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
