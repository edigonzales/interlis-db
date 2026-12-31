package guru.interlis.db;

import guru.interlis.db.DbTransfer.InputFile;
import guru.interlis.db.Ili2dbLayout.AttributeTransformation;
import guru.interlis.db.Ili2dbLayout.SchemaOption;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/** Resolved operations shared by both syntaxes. Passwords are passed separately at execution. */
sealed interface DatabaseCommand {
    enum Profile { NATIVE, ILI2GPKG, ILI2PG, ILI2DUCKDB, ILI2FILEGDB }
    enum Origin { COMMAND_LINE, ILI, HEADER, STORED }

    record Request(List<String> arguments, BackendRegistry.Target target,
                   List<String> models, Origin modelOrigin, DatabaseCommand command, ExecutionOptions execution) {
        public Request {
            arguments = List.copyOf(arguments);
            models = List.copyOf(models);
            if (models.isEmpty() && modelOrigin != Origin.STORED) throw new DbException("no models given");
        }

        @Override public String toString() { return target.profile().id() + " " + command.getClass().getSimpleName(); }
    }

    record Schema(Path file, List<Path> modelFiles, boolean createGeometryIndexes, boolean splitGeometries,
                  int defaultEpsg, boolean multiSrs, Set<SchemaOption> schemaOptions, SchemaPlan.SequenceBounds sequence) {
        public Schema {
            modelFiles = List.copyOf(modelFiles);
            schemaOptions = Set.copyOf(schemaOptions);
        }
    }

    enum Nullability { MODEL, NULLABLE, STRICT }

    record CreateSchema(Schema schema, Optional<DbCrsPair.Models> srsModels, DbInheritance.Profile inheritance,
                        Set<AttributeTransformation> transformations, boolean strokeArcs, DbEnumOptions enumOptions,
                        Nullability nullability, SqlNames.Options names, List<JobConfig.Entry> metadata,
                        DbMapping.CrsDefaults crs,
                        Set<JobOption> specified) implements DatabaseCommand {
        boolean sqlNotNull() { return nullability != Nullability.NULLABLE; }

        public CreateSchema {
            transformations = Set.copyOf(transformations);
            specified = Set.copyOf(specified);
            metadata = List.copyOf(metadata);
        }
    }

    record EnsureSchema(CreateSchema create) implements DatabaseCommand { }

    record ExtendSchema(CreateSchema create, boolean explicitEpsg, boolean explicitLayout) implements DatabaseCommand {
        Schema schema() { return create.schema(); }
    }

    record Delivery(List<InputFile> files, ImportSession.InputSelection selection, boolean rawScalarText,
                    boolean importTid, boolean importBid, boolean validate, boolean round) {
        public Delivery {
            files = List.copyOf(files);
            if (files.isEmpty()) throw new DbException("Expected a delivery");
        }
    }

    record ImportData(String dataset, Delivery delivery, boolean deleteData) implements DatabaseCommand {
        ImportData(String dataset, Delivery delivery) { this(dataset, delivery, false); }
    }
    record ImportWithSchema(CreateSchema create, ImportData data) implements DatabaseCommand { }
    record UpdateBaskets(String dataset, Delivery delivery) implements DatabaseCommand { }
    record ReplaceDataset(String dataset, Delivery delivery) implements DatabaseCommand { }
    record DeleteDataset(String dataset) implements DatabaseCommand { }

    enum IdPolicy { NATIVE, ROW_ID, TRANSFER }
    record Query(List<String> datasets, List<String> baskets, List<String> topics, List<String> exportModels,
                 IdPolicy ids, boolean validate, String domains, String crsModel) {
        public Query {
            datasets = List.copyOf(datasets);
            baskets = List.copyOf(baskets);
            topics = List.copyOf(topics);
            exportModels = List.copyOf(exportModels);
        }

        boolean hasCombinedFilters() {
            return conflicting(!datasets.isEmpty(), baskets, topics);
        }

        // 5.5.2 selects datasets before BIDs before topics, regardless of argument order.
        Query primarySelection() {
            if (!hasCombinedFilters()) return this;
            return new Query(datasets, datasets.isEmpty() ? baskets : List.of(), List.of(), exportModels, ids, validate, domains, crsModel);
        }

        static boolean conflicting(boolean dataset, List<String> baskets, List<String> topics) {
            return dataset && (!baskets.isEmpty() || !topics.isEmpty()) || !baskets.isEmpty() && !topics.isEmpty();
        }
    }

    record ExportMetaConfig(Path file, String validatorConfig) implements DatabaseCommand { }
    record ExportData(Query query, Path file) implements DatabaseCommand { }
    record ValidateData(Query query) implements DatabaseCommand {
        public ValidateData {
            if (!query.validate()) throw new DbException("Validation cannot be disabled for --validate");
        }
    }
}
