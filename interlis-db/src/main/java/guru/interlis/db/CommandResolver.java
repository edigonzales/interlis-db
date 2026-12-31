package guru.interlis.db;

import guru.interlis.datasets.DatasetIndex;
import guru.interlis.db.CommandLineParser.Parsed;
import guru.interlis.db.DatabaseCommand.*;
import guru.interlis.execution.CancellationToken;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import static guru.interlis.db.CommandLineParser.Action.*;
import static guru.interlis.db.JobOption.*;

/** Resolve one internal CLI invocation without opening a DB or publishing any output. */
final class CommandResolver {
    record Resolved(Request request, String password, List<String> warnings, JobResources resources)
            implements AutoCloseable {
        void execute(java.io.PrintWriter diagnostics, CancellationToken token) throws IOException, java.sql.SQLException {
            new DatabaseApplication(TransferRule.DEFAULT, request, password, token, diagnostics).execute();
        }

        @Override public void close() throws IOException { resources.close(); }
        @Override public String toString() { return request.toString(); }
    }

    static Map<String, Object> explain(Parsed args, CancellationToken token) throws IOException {
        token.throwIfCancellationRequested();
        var input = args.inputs().reversed().stream().filter(arg -> !arg.startsWith("ilidata:"))
                .findFirst().map(CommandResolver::absolute).orElse(null);
        try (var resources = new JobResources(args.many("repository"), input, args.get("proxy"),
                args.get("proxy-port"), true, token)) {
            var resolver = new CommandResolver(args, null, input, resources, token);
            return resolver.explanation();
        }
    }

    private Map<String, Object> explanation() {
        var result = new LinkedHashMap<String, Object>();
        result.put("backend", connection.target().profile().id());
        result.put("models", settings.list(MODELS));
        result.put("datasets", settings.datasets);
        result.put("inheritance", settings.mapping.inheritance().name());
        result.put("transformations", settings.mapping.transformations().stream().map(Enum::name).sorted().toList());
        result.put("nullability", settings.nullability.name());
        result.put("open", List.of("database", "transfer-header", "remote-resources"));
        var origins = new TreeMap<String, Object>();
        for (var key : JobOption.values()) {
            var inherited = profile.values().get(key);
            if (inherited == null && !settings.values.containsKey(key)) continue;
            var value = new LinkedHashMap<String, Object>();
            boolean explicit = args.options().keySet().stream().anyMatch(k -> CommandLineParser.option(k).setting() == key);
            value.put("origin", explicit ? "cli" : inherited == null ? "default" : "profile");
            if (inherited != null) {
                value.put("source", inherited.source().getFileName().toString());
                if (key.toggle) value.put("profileValue", inherited.text());
            }
            if (key.toggle) value.put("value", settings.enabled(key));
            origins.put(key.key, value);
        }
        result.put("settings", origins);
        if (Set.of(IMPORT, UPDATE, REPLACE, EXPORT, VALIDATE).contains(args.action())) {
            boolean disabled = args.action() != VALIDATE && settings.enabled(DISABLE_VALIDATION);
            result.put("validation", disabled ? "off" : "on");
            if (disabled) warnings.add("Validation disabled by " + (args.has("disable-validation") ? "CLI" : "job profile"));
        }
        result.put("warnings", warnings);
        return result;
    }

    private final JobProfileReader.Profile profile;
    private final Parsed args;
    private final CancellationToken token;
    private final JobResources resources;
    private final List<String> warnings = new ArrayList<>();
    private final CommandSettings settings;
    private final List<String> references;
    private final CommandTarget connection;

    static Resolved resolve(Parsed args, String password, CancellationToken token) throws IOException {
        if (args.action() == HELP || args.action() == VERSION) throw new DbException("Expected database command");
        token.throwIfCancellationRequested();
        Path input = args.inputs().reversed().stream().filter(arg -> !arg.startsWith("ilidata:"))
                .findFirst().map(CommandResolver::absolute).orElse(null);
        var resources = new JobResources(args.many("repository"), input, args.get("proxy"),
                args.get("proxy-port"), args.enabled("offline") || args.enabled("explain-config"), token);
        try {
            return new CommandResolver(args, password, input, resources, token).resolve();
        } catch (IOException | RuntimeException | Error failure) {
            try { resources.close(); } catch (IOException close) { failure.addSuppressed(close); }
            throw failure;
        }
    }

    private CommandResolver(Parsed args, String password, Path input, JobResources resources,
                            CancellationToken token) throws IOException {
        this.args = args;
        this.token = token;
        this.resources = resources;
        profile = args.has("job-profile")
                ? JobProfileReader.read(args.get("job-profile"), resources, warnings)
                : new JobProfileReader.Profile(Map.of(), List.of());
        settings = new CommandSettings(args, profile);
        references = profile.references();
        if (!args.has("repository") && !settings.repositories.isEmpty()) {
            var dirs = settings.repositories;
            // An inherited profile cannot grant network access. Offline lookups only use the SDK cache.
            if (!args.enabled("offline") && !args.enabled("explain-config") && dirs.stream().anyMatch(d -> d.contains("://")))
                throw new DbException("Remote repository requires --repository");
            resources.directories(dirs, input);
        }
        connection = CommandTarget.resolve(BackendRegistry.STANDARD, args, settings.values, password);
    }

    private static Path absolute(String value) { return Path.of(value).toAbsolutePath().normalize(); }

    private Resolved resolve() throws IOException {
        var action = args.action();
        boolean writing = action == IMPORT || action == UPDATE || action == REPLACE;
        if (!references.isEmpty() && !writing && action != SCHEMAIMPORT) throw new DbException("Reference data requires import");
        boolean checking = action == VALIDATE;
        boolean validate = checking || (writing || action == EXPORT) && !settings.enabled(DISABLE_VALIDATION);
        if (settings.enabled(DISABLE_VALIDATION)) {
            if (checking) warnings.add("validate ignores disableValidation=true");
            else if (writing || action == EXPORT) warnings.add("Validation disabled by "
                    + (args.has("disable-validation") ? "--disable-validation" : "job profile"));
        }
        if (settings.enabled(SKIP_REFERENCE_ERRORS)) warnings.add("Missing or ambiguous SQL targets remain fatal");
        if (args.enabled("raw-scalar-text") && !args.enabled("disable-validation"))
            throw new DbException("--raw-scalar-text requires explicit --disable-validation");
        var models = settings.list(MODELS);
        var policy = validation(validate, models);
        if (models.isEmpty() && policy.config().isPresent()) models = policy.config().get().values("models");
        var selection = new ModelSelection(models, Origin.COMMAND_LINE);
        var execution = new ExecutionOptions(ExecutionOptions.script(args.get("pre-script")),
                ExecutionOptions.script(args.get("post-script")),
                action == EXPORT ? ExecutionOptions.sizeHint(settings.get(EXPORT_FETCH_SIZE), "--export-fetch-size", 0) : 0,
                writing ? ExecutionOptions.sizeHint(settings.get(IMPORT_BATCH_SIZE), "--import-batch-size", 1) : 1,
                policy, resources.outputs);
        var dataset = settings.datasets.isEmpty() ? null : settings.datasets.getFirst();
        var baskets = settings.list(BASKETS);
        var topics = settings.list(TOPICS);
        DatabaseCommand command;
        if (action == SCHEMAIMPORT) {
            var source = args.inputs().isEmpty() ? null : absolute(args.inputs().getFirst());
            if (models.isEmpty()) {
                if (source == null) throw new DbException("Expected model or ILI");
                selection = ModelSelection.ili(source, token);
            }
            var create = schema(selection, source);
            command = switch (args.get("schema-mode")) {
                case "create" -> create;
                case "extend" -> new ExtendSchema(create, create.specified().contains(DEFAULT_SRS_CODE),
                        create.specified().contains(ONE_GEOM_PER_TABLE) || create.specified().contains(GPKG_MULTI_GEOM_PER_TABLE));
                case null, default -> new EnsureSchema(create);
            };
        } else if (writing) {
            protectPaths(execution, null);
            var files = resources.delivery(references, args.inputs(), action == IMPORT && baskets.isEmpty() && topics.isEmpty(),
                    args.path("attachments-path"));
            if (files.isEmpty()) throw new DbException("Expected XTF input");
            if (args.has("attachments-path") && files.getFirst().archive() == null)
                throw new DbException("Attachments require ZIP");
            selection = deliveryModels(selection, files, settings.creating, token);
            var delivery = new Delivery(files, new ImportSession.InputSelection(Set.copyOf(baskets), Set.copyOf(topics)),
                    args.enabled("raw-scalar-text"), settings.enabled(IMPORT_TID), settings.enabled(IMPORT_BID),
                    validate, !settings.enabled(DISABLE_ROUNDING));
            command = mutation(action, dataset, delivery, args.enabled("clear-data"),
                    settings.creating ? schema(selection, null) : null);
        } else {
            if (models.isEmpty()) selection = new ModelSelection(List.of(), Origin.STORED);
            if (action == DELETE) command = new DeleteDataset(dataset);
            else if (action == EXPORT_JOB_PROFILE) command = new ExportMetaConfig(args.path("output"), args.get("config"));
            else {
                if (models.isEmpty() && dataset == null && baskets.isEmpty() && topics.isEmpty())
                    throw new DbException("Expected a model or selection");
                if (checking && Query.conflicting(dataset != null, baskets, topics))
                    throw new DbException("Conflicting validation filters");
                var ids = switch (args.get("export-id")) {
                    case "auto" -> IdPolicy.AUTO;
                    case "transfer" -> IdPolicy.TRANSFER;
                    case "row" -> IdPolicy.ROW_ID;
                    case null, default -> !checking && settings.enabled(EXPORT_TID) ? IdPolicy.TRANSFER : IdPolicy.ROW_ID;
                };
                if (settings.get(EXPORT_CRS_MODELS) != null && (settings.get(DOMAINS) != null || settings.get(EXPORT_MODELS) != null))
                    throw new DbException("Ambiguous CRS output selection");
                var query = new Query(settings.datasets, baskets, topics, checking ? List.of() : settings.list(EXPORT_MODELS), ids,
                        validate, checking ? null : settings.get(DOMAINS), checking ? null : settings.get(EXPORT_CRS_MODELS));
                command = checking ? new ValidateData(query) : new ExportData(query, args.path("output"));
            }
        }
        var request = new Request(List.of(), connection.target(), selection.names(), selection.origin(), command, execution);
        protectPaths(execution, command);
        if (!args.enabled("explain-config") && request.target().profile() == FileGdbBackend.PROFILE) {
            try {
                java.sql.DriverManager.getDriver("jdbc:filegdb:" + request.target().options().file());
            } catch (java.sql.SQLException unavailable) {
                throw new DbException.Operational("FileGDB requires the optional filegdb4j JDBC driver");
            }
        }
        return new Resolved(request, connection.password(), List.copyOf(warnings), resources);
    }

    static ModelSelection deliveryModels(ModelSelection selection, List<DbTransfer.InputFile> files,
                                         boolean creating, CancellationToken token) throws IOException {
        var models = selection.names();
        if (models.isEmpty() || models.equals(List.of("%XTF"))) return ModelSelection.header(files, token);
        return creating ? new ModelSelection(models, selection.origin(), ModelSelection.header(files, token).languages())
                : selection;
    }

    static DatabaseCommand mutation(CommandLineParser.Action action, String dataset, Delivery delivery,
                                    boolean clear, CreateSchema schema) {
        return switch (action) {
            case UPDATE -> {
                if (dataset == null) throw new DbException("Update requires --dataset");
                yield new UpdateBaskets(dataset, delivery);
            }
            case REPLACE -> {
                if (dataset == null) throw new DbException("Replace requires --dataset");
                yield new ReplaceDataset(dataset, delivery);
            }
            case IMPORT -> {
                var data = new ImportData(dataset, delivery, clear);
                yield schema == null ? data : new ImportWithSchema(schema, data);
            }
            default -> throw new IllegalArgumentException("Expected a delivery operation");
        };
    }

    private CreateSchema schema(ModelSelection selection, Path source) throws IOException {
        var extra = args.many("model-file").stream().map(CommandResolver::absolute).toList();
        return new SchemaRequest(settings.values, connection.target().profile(), warnings)
                .resolve(selection, source, extra, resources, token, settings.mapping, settings.explicit, settings.nullability);
    }

    private ValidationPolicy validation(boolean active, List<String> models) throws IOException {
        String value = settings.get(VALID_CONFIG);
        if (args.action() == EXPORT_JOB_PROFILE) {
            if (value != null && (value.contains("://") || value.contains("\"") || value.lines().count() != 1))
                throw new DbException("Invalid validator reference");
            return ValidationPolicy.DEFAULT;
        }
        if (!active) {
            if (args.has("config") || args.has("force-type-validation") || args.has("skip-geometry-errors")
                    || args.has("disable-area-validation")) throw new DbException("Explicit validation settings require validation");
            if (value != null) resources.protectValidatorFiles(value);
            return ValidationPolicy.DEFAULT;
        }
        var file = value == null ? null : resources.resolve(value, DatasetIndex.Format.INI, args.has("config")).getFirst();
        return ValidationPolicy.resolve(settings.enabled(DISABLE_AREA_VALIDATION), settings.enabled(SKIP_GEOMETRY_ERRORS),
                settings.enabled(FORCE_TYPE_VALIDATION), file, models, warnings, token);
    }

    private void protectPaths(ExecutionOptions execution, DatabaseCommand command) throws IOException {
        var target = connection.target();
        var paths = new HashSet<>(resources.inputs());
        var database = target.options().file();
        if (database != null) paths.add(database);
        execution.validation().config().ifPresent(config -> paths.addAll(config.files()));
        for (String key : List.of("db-params", "pre-script", "post-script")) if (args.has(key)) paths.add(args.path(key));
        for (String key : List.of("sslrootcert", "sslcert", "sslkey")) {
            var value = target.options().parameters().get(key);
            if (value != null) paths.add(absolute(value));
        }
        if (settings.get(ILI_META_ATTRS) != null) paths.add(absolute(settings.get(ILI_META_ATTRS)));
        if (args.action() == EXPORT_JOB_PROFILE && args.has("config") && !args.get("config").startsWith("ilidata:"))
            paths.add(absolute(JobConfig.relative(args.path("output"), args.get("config"))));
        for (var input : args.inputs()) if (!input.startsWith("ilidata:")) paths.add(absolute(input));
        var schema = switch (command) {
            case CreateSchema create -> create;
            case ExtendSchema extend -> extend.create();
            case EnsureSchema ensure -> ensure.create();
            case ImportWithSchema combined -> combined.create();
            case null, default -> null;
        };
        if (schema != null) {
            if (schema.schema().file() != null) paths.add(schema.schema().file());
            paths.addAll(schema.schema().modelFiles());
        }
        for (String key : List.of("output", "log", "xtflog", "create-script", "drop-script", "attachments-path")) {
            if (!args.has(key)) continue;
            var dest = args.path(key);
            if (target.profile() == FileGdbBackend.PROFILE) FileGdbBackend.requireOutside(database, dest);
            for (var path : paths) {
                if (path.equals(dest) || Files.exists(path) && Files.exists(dest) && Files.isSameFile(path, dest)
                        || !Files.exists(path) && !Files.exists(dest) && dest.getFileName() != null
                        && dest.getFileName().equals(path.getFileName()) && Files.isDirectory(path.getParent())
                        && Files.isDirectory(dest.getParent()) && Files.isSameFile(path.getParent(), dest.getParent()))
                    throw new DbException("Output conflicts with input or other output");
            }
            paths.add(dest);
        }
        if (command == null) return;
        paths.remove(args.path("create-script"));
        paths.remove(args.path("drop-script"));
        resources.outputs.scripts(paths, args.get("create-script"), args.get("drop-script"));
    }
}
