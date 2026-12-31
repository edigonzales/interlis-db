package guru.interlis.db;

import guru.interlis.db.BackendProfile.Access;
import guru.interlis.db.DatabaseCommand.*;
import guru.interlis.db.ImportSession.WriteMode;
import guru.interlis.execution.CancellationToken;
import guru.interlis.transfer.TransferWriter;
import guru.interlis.xtf23.Xtf23Writer;
import guru.interlis.xtf24.Xtf24Writer;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.List;
import java.util.Set;
import static guru.interlis.db.TransferRule.*;

import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static java.nio.file.StandardCopyOption.REPLACE_EXISTING;

/** Owns transaction completion and publication for one resolved command. */
final class DatabaseApplication {
    private final JobResult result;
    private final Request request;
    private final Set<TransferRule> rules;
    private final java.io.PrintWriter diagnostics;
    private final String password;
    private final CancellationToken cancellation;

    DatabaseApplication(Set<TransferRule> rules, Request request, String password, CancellationToken cancellation, java.io.PrintWriter diagnostics) {
        this(rules, request, password, cancellation, diagnostics, new JobResult());
    }

    DatabaseApplication(Set<TransferRule> rules, Request request, String password, CancellationToken cancellation,
                        java.io.PrintWriter diagnostics, JobResult result) {
        this.result = result;
        this.diagnostics = diagnostics;
        this.request = request;
        this.rules = Set.copyOf(rules);
        this.password = password;
        this.cancellation = cancellation;
    }

    void execute() throws IOException, SQLException {
        cancellation.throwIfCancellationRequested();
        switch (request.command()) {
            case CreateSchema create -> createSchema(create, null);
            case EnsureSchema ensure -> ensureSchema(ensure.create(), null, false);
            case ImportWithSchema combined -> ensureSchema(combined.create(), combined.data(), false);
            case ExtendSchema extension -> ensureSchema(extension.create(), null, true);
            case ExportData export -> publish(export.file(), tmp -> transaction(Access.EXPORT, db -> query(db, export.query(), tmp)));
            case ExportMetaConfig export -> publish(export.file(), tmp -> transaction(Access.EXPORT,
                    db -> MetaConfigExport.write(db, request.models(), tmp, export.validatorConfig())));
            case ValidateData validate -> transaction(Access.EXPORT, db -> query(db, validate.query(), null));
            case DeleteDataset delete -> transaction(Access.DELETE, db ->
                    DbDatasetWrite.deleteDataset(db, request.models(), delete.dataset(), cancellation));
            case ImportData data -> write(importAccess(data), data.dataset(), data.delivery(), importMode(data));
            case UpdateBaskets data -> write(Access.UPDATE, data.dataset(), data.delivery(), WriteMode.UPDATE);
            case ReplaceDataset data -> write(Access.REPLACE, data.dataset(), data.delivery(), WriteMode.REPLACE);
        }
    }

    private void transaction(Access access, BackendProvider.Work action) throws IOException, SQLException {
        var file = request.target().options().file();
        // The FileGDB driver can recover an interrupted swap even when the target is temporarily absent.
        if (file != null && request.target().profile() != FileGdbBackend.PROFILE
                && !request.target().provider().existingDatabase(file)) throw new DbException("Expected an existing "
                + request.target().provider().displayName() + " file");
        try (var db = request.target().open(access, password)) {
            complete(db, action);
        }
    }

    private void complete(Database db, BackendProvider.Work action) throws IOException, SQLException {
        var execution = request.execution();
        guarded(db, session -> {
            db.configure(execution);
            execution.run(db, execution.before(), cancellation);
            action.run(db);
            execution.run(db, execution.after(), cancellation);
            execution.outputs().attachments(cancellation);
            cancellation.throwIfCancellationRequested();
        });
        boolean writing = !result.commit.equals("not-applicable");
        result.phase = "commit";
        db.commit();
        if (writing) result.commit = "committed";
        execution.outputs().committed();
    }

    private void guarded(Database db, BackendProvider.Work work) throws IOException, SQLException {
        boolean writing = !result.commit.equals("not-applicable");
        if (writing) result.commit = "unknown";
        try {
            work.run(db);
        } catch (IOException | SQLException | RuntimeException failure) {
            try {
                db.rollback();
                if (writing) result.commit = "rolled-back";
            } catch (SQLException rollback) {
                failure.addSuppressed(rollback);
                throw failure;
            }
            throw failure;
        }
    }

    private static Access importAccess(ImportData data) { return data.deleteData() ? Access.REPLACE : Access.IMPORT; }
    private static WriteMode importMode(ImportData data) { return data.deleteData() ? WriteMode.RESET : WriteMode.IMPORT; }

    private void ensureSchema(CreateSchema create, ImportData initial, boolean existingOnly) throws IOException, SQLException {
        var target = request.target();
        var file = target.options().file();
        if (initial != null) for (var input : initial.delivery().files()) checkPath(input.path());
        if (file == null || target.provider().existingDatabase(file)) {
            var access = initial != null ? importAccess(initial) : Access.EXTEND;
            try (var db = target.open(access, password)) {
                complete(db, session -> {
                    if (!session.catalog().hasLayout(session)) {
                        if (existingOnly) throw new DbException("Expected an existing managed schema");
                        var plan = planSchema(create, initial);
                        boolean indexes = create.schema().createGeometryIndexes();
                        target.profile().validate(Access.CREATE, plan.mapping(), indexes);
                        target.provider().install(session, plan, indexes, cancellation);
                        request.execution().outputs().schema(session, plan, indexes, cancellation);
                    } else if (request.execution().outputs().requested()) {
                        throw new DbException("Schema scripts require a new layout");
                    } else if (!create.schema().sequence().equals(SchemaPlan.SequenceBounds.DEFAULT)) {
                        throw new DbException("Sequence bounds require a new schema");
                    } else {
                        reconcileSchema(session, create);
                        if (initial == null) DbSchemaReader.read(session, request.models(), cancellation);
                    }
                    if (initial != null) importData(session, initial.dataset(), initial.delivery(), importMode(initial));
                });
                return;
            }
        }
        if (existingOnly) throw new DbException("Expected an existing managed schema");
        createSchema(create, initial);
    }

    private void reconcileSchema(Database db, CreateSchema create) throws IOException, SQLException {
        var schema = create.schema();
        db.lock(() -> Ili2dbLayout.METADATA_TABLES.stream().map(db::technicalTable).toList());
        var settings = StoredLayout.readSettings(db, request.models());
        if (request.command() instanceof ExtendSchema legacy && !rules.contains(STORED_MAPPING)) {
            boolean smart = settings.inheritance() != DbInheritance.Profile.NEW_CLASS;
            if ((smart && !settings.sqlEnableNull()) || settings.defaultEpsg() == 0
                    || (legacy.explicitEpsg() && schema.defaultEpsg() != settings.defaultEpsg())
                    || (legacy.explicitLayout() && schema.splitGeometries() != settings.splitGeometries())
                    || (schema.multiSrs() && !settings.multiSrs())
                    || (schema.createGeometryIndexes() && !settings.createGeometryIndexes())
                    || !settings.schemaOptions().containsAll(schema.schemaOptions())) {
                throw new DbException("Schema options conflict with the existing ili2db SETTINGS");
            }
        } else {
            Ili2dbSchemaOptions.checkStored(create, settings);
        }
        if (schema.file() == null) return; // A combined import may use only %ILI_FROM_DB.
        var sources = SchemaSources.read(settings.srsModels().map(DbCrsPair.Models::names).orElse(request.models()),
                schema.file(), schema.modelFiles(), create.metadata(),
                settings.naming(), cancellation);
        var additions = StoredLayout.newModelFiles(db, sources.modelFiles(), cancellation);
        var mapped = StoredLayout.mappedTopics(db, cancellation);
        var plan = sources.compiled().plan();
        var fresh = request.models().stream().filter(name -> !mapped.contains(name))
                .filter(name -> plan.objects().stream().anyMatch(object -> object.transferable()
                        && object.kind() == guru.interlis.model.SymbolKind.CLASS
                        && object.name().canonical().equals(object.symbol())
                        && object.name().declared().toString().startsWith(name + "."))).toList();
        if (additions.isEmpty() && fresh.isEmpty()) return;
        applyAddition(db, settings, sources, fresh);
    }

    private void checkPath(Path path) throws IOException {
        var file = request.target().options().file();
        if (request.target().profile() == FileGdbBackend.PROFILE) FileGdbBackend.requireOutside(file, path);
        if (file != null && (path.equals(file) || (Files.exists(path) && Files.exists(file) && Files.isSameFile(path, file)))) {
            throw new DbException("The XTF and " + request.target().provider().displayName() + " paths must identify different files");
        }
    }

    private SchemaPlan planSchema(CreateSchema create, ImportData initial) throws IOException {
        var options = create.schema();
        if (options.file() == null) throw new DbException("Local model not found: " + request.models());
        var roots = create.srsModels().map(DbCrsPair.Models::names).orElse(request.models());
        var sources = SchemaSources.read(roots, options.file(), options.modelFiles(), create.metadata(),
                create.names().naming(), cancellation);
        var target = request.target();
        for (var model : create.crs().models().keySet()) {
            if (sources.compiled().plan().models().stream().noneMatch(m -> m.name().declared().last().equals(model))) {
                throw new DbException("Unknown model in --modelSrsCode: " + model);
            }
        }
        var plan = SchemaPlan.plan(sources, target.profile(), options.splitGeometries(), create.crs(),
                options.multiSrs(), create.srsModels(), new SqlNames(create.names()), create.inheritance(), create.transformations(),
                create.strokeArcs(), create.enumOptions(), options.schemaOptions(), create.sqlNotNull(), cancellation)
                .withSequence(options.sequence());
        // Native strict SQL mode promises one required column per geometry. The compatible
        // starters also allow a nullable group of alternative columns for a deferred generic.
        if (create.nullability() == DatabaseCommand.Nullability.STRICT) {
            for (var table : plan.addedTables()) {
                for (var column : table.columns()) {
                    if (column.domainBinding().isPresent()) {
                        throw DbMapping.unsupported("--sql-not-null at " + column.slot().name().declared());
                    }
                }
            }
        }
        if (initial != null) {
            target.profile().validate(Access.IMPORT, plan.mapping(), false);
            requireDataset(plan.mapping(), initial.dataset() != null);
        }
        return plan;
    }

    private void createSchema(CreateSchema create, ImportData initial) throws IOException, SQLException {
        var plan = planSchema(create, initial);
        var execution = request.execution();
        boolean indexes = create.schema().createGeometryIndexes();
        result.commit = "unknown";
        request.target().create(plan, indexes, password, cancellation, new BackendProvider.Work() {
            @Override public void run(Database db) throws SQLException, IOException {
                guarded(db, session -> {
                    session.configure(execution);
                    execution.outputs().schema(session, plan, indexes, cancellation);
                    if (initial != null) importData(session, initial.dataset(), initial.delivery(), importMode(initial));
                    execution.run(session, execution.after(), cancellation);
                    execution.outputs().attachments(cancellation);
                    cancellation.throwIfCancellationRequested();
                });
            }

            @Override public void published() { result.commit = "committed"; execution.outputs().committed(); }
        });
    }

    private void applyAddition(Database db, LayoutSettingsCodec.Settings settings, SchemaSources sources,
                               List<String> newRoots) throws SQLException {
        if (!rules.contains(STORED_MAPPING) && !Ili2dbLayout.T_ID.equalsIgnoreCase(settings.rowIdColumn())) {
            throw new DbException("--add-models requires the standard T_Id primary key");
        }
        if (!rules.contains(STORED_MAPPING) && !settings.sqlEnableNull() && settings.schemaOptions().contains(Ili2dbLayout.SchemaOption.MANDATORY_CHECKS)) {
            throw DbMapping.unsupported("extending strict schemas with active mandatory checks");
        }
        var delta = SchemaDelta.plan(db, newRoots, sources, settings, cancellation);
        delta.apply(db, cancellation);
    }

    private void write(Access access, String dataset, Delivery delivery, WriteMode mode) throws IOException, SQLException {
        for (var file : delivery.files()) checkPath(file.path());
        transaction(access, db -> importData(db, dataset, delivery, mode));
    }

    private void importData(Database db, String dataset, Delivery delivery, WriteMode mode) throws IOException, SQLException {
        if (mode == WriteMode.RESET) {
            db.lock(() -> Ili2dbLayout.METADATA_TABLES.stream().map(db::technicalTable).toList());
        }
        var roots = rules.contains(BOUND_MODELS) && request.modelOrigin() == Origin.HEADER
                ? StoredLayout.headerRoots(db, request.models(), cancellation) : request.models();
        var mapping = DbSchemaReader.read(db, roots, cancellation);
        requireDataset(mapping, dataset != null);
        if (rules.contains(REQUIRE_TID_COLUMN) && delivery.importTid() && !mapping.storesTransferTids()) {
            throw new DbException("TID import requires a T_Ili_Tid column");
        }
        DbTransfer.importData(db, mapping, dataset, delivery, mode, rules,
                request.modelOrigin() == Origin.COMMAND_LINE, diagnostics,
                request.execution().validation(), cancellation);
    }

    private static void requireDataset(DbMapping mapping, boolean requested) {
        if (!mapping.hasBasketColumn() && requested) {
            throw new DbException("Dataset operations require a schema created with --create-basket-col");
        }
    }

    @FunctionalInterface
    private interface Output { void write(Path temporary) throws IOException, SQLException; }

    private void publish(Path destination, Output output) throws IOException, SQLException {
        checkPath(destination);
        var config = request.execution().validation().config();
        if (config.isPresent()) {
            for (Path input : config.get().files()) {
                if (destination.equals(input) || Files.exists(destination) && Files.isSameFile(destination, input)) {
                    throw new DbException("Export must be separate from validator configuration files");
                }
            }
        }
        Path temporary = Files.createTempFile(destination.getParent(), ".interlis-db-", ".tmp");
        try {
            output.write(temporary);
            cancellation.throwIfCancellationRequested();
            result.phase = "publication";
            Files.move(temporary, destination, ATOMIC_MOVE, REPLACE_EXISTING);
            result.output = "published";
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private void query(Database db, Query requested, Path temporary) throws IOException, SQLException {
        Query query = requested.primarySelection();
        var models = request.modelOrigin() == Origin.STORED ? ModelSelection.stored(db, query) : request.models();
        var mapping = DbSchemaReader.read(db, models, query.exportModels(), cancellation);
        if (query.ids() == IdPolicy.TRANSFER && !mapping.storesTransferTids()) {
            throw new DbException("TID export requires a T_Ili_Tid column");
        }
        requireDataset(mapping, !query.datasets().isEmpty());
        if ((!query.baskets().isEmpty() || !query.topics().isEmpty()) && !mapping.hasBasketColumn()) {
            throw new DbException("Basket or topic export requires a schema created with --create-basket-col");
        }
        if (requested.hasCombinedFilters()) ExportBaskets.checkScope(db, requested, cancellation);
        if (temporary == null) {
            emit(db, mapping, models, query, event -> { });
            return;
        }
        try (var output = new BufferedOutputStream(Files.newOutputStream(temporary));
             TransferWriter writer = switch (mapping.version()) {
                 case ILI23 -> Xtf23Writer.forIli2db(mapping.plan(), output);
                 case ILI24 -> !rules.contains(TRANSFER_DOMAINS) ? new Xtf24Writer(mapping.plan(), output)
                         : Xtf24Writer.forIli2db(mapping.plan(), output);
             }) {
            emit(db, mapping, models, query, DbTransfer.output(writer, cancellation));
        }
    }

    private void emit(Database db, DbMapping mapping, List<String> models, Query query, TransferReceiver sink)
            throws SQLException {
        try (var validation = new DbValidation(db, mapping, query.validate(), query.validate(),
                !query.baskets().isEmpty() || !query.topics().isEmpty(), cancellation,
                rules, request.command() instanceof ValidateData, diagnostics,
                request.execution().validation())) {
            validation.query(sink, receiver -> new DbEventSource(db, mapping, receiver, cancellation, rules, query.ids())
                    .emit(models, query.datasets(), query.baskets(), query.topics(), query.exportModels(),
                            query.domains(), query.crsModel()));
        }
    }
}
