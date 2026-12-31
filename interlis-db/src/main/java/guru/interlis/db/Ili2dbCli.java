package guru.interlis.db;

import guru.interlis.datasets.DatasetIndex;
import guru.interlis.db.DatabaseCommand.*;
import guru.interlis.db.Ili2dbLayout.AttributeTransformation;
import guru.interlis.db.Ili2dbLayout.SchemaOption;
import guru.interlis.execution.CancellationToken;
import guru.interlis.execution.OperationCancelledException;

import java.io.IOException;
import java.io.PrintWriter;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** XTF subset of the ili2db 5.5.2 process interface. Reject unsupported options before opening a target. */
final class Ili2dbCli {
    private static final Set<String> OPERATIONS = Set.of("--schemaimport", "--import", "--export", "--update", "--validate", "--replace", "--delete", "--exportMetaConfig");
    private static final Set<String> CONNECTION = Set.of("--dbhost", "--dbport", "--dbdatabase", "--dbschema", "--dbusr", "--dbpwd", "--setupPgExt");
    private static final Set<String> SCHEMA = Set.of("--modelSrsCode", "--altSrsModel", "--nameByTopic", "--disableNameOptimization", "--maxNameLength", "--nameLang",
            "--createNlsTab", "--iliMetaAttrs", "--t_id_Name", "--defaultSrsCode", "--defaultSrsAuth", "--noSmartMapping",
            "--strokeArcs", "--sqlEnableNull", "--smart1Inheritance", "--smart2Inheritance", "--multiSrs",
            "--createGeomIdx", "--gpkgMultiGeomPerTable", "--oneGeomPerTable", "--createSingleEnumTab",
            "--createEnumTabs", "--createEnumTabsWithId", "--createEnumTxtCol", "--createEnumColAsItfCode",
            "--beautifyEnumDispName");
    private static final Set<String> SWITCHES = Set.of("--setupPgExt", "--importTid", "--importBid", "--exportTid",
            "--disableValidation", "--disableRounding", "--doSchemaImport", "--deleteData", "--logtime", "--verbose",
            "--ver4-noSchemaImport", "--ver4-translation", "--trace", "--disableAreaValidation",
            "--forceTypeValidation", "--skipGeometryErrors", "--disableBoundaryRecoding", "--skipReferenceErrors");
    // In 5.5.2 these switches apply an action only on true, unlike assignments such as --createUnique.
    private static final Set<String> ENABLE_ONLY = Set.of("--createTidCol", "--createBasketCol", "--noSmartMapping",
            "--smart1Inheritance", "--smart2Inheritance", "--createSingleEnumTab", "--createEnumTabs",
            "--createEnumTabsWithId", "--createEnumTxtCol", "--createEnumColAsItfCode", "--beautifyEnumDispName",
            "--createFk", "--createFkIdx", "--createStdCols", "--createTypeDiscriminator", "--createGeomIdx",
            "--disableNameOptimization", "--nameByTopic", "--sqlColsAsText", "--sqlEnableNull",
            "--sqlExtRefCols", "--strokeArcs", "--createDatasetCol");
    private static final Set<String> VALUES = Set.of("--createscript", "--dropscript", "--attachmentsPath",
            "--modelSrsCode", "--altSrsModel", "--exportCrsModels", "--domains",
            "--maxNameLength", "--nameLang", "--iliMetaAttrs", "--t_id_Name", "--dbfile", "--modeldir", "--models", "--dataset", "--topics",
            "--baskets", "--defaultSrsCode", "--defaultSrsAuth", "--log", "--metaConfig", "--exportModels",
            "--exportFetchSize", "--importBatchSize", "--preScript", "--postScript", "--xtflog", "--dbparams",
            "--proxy", "--proxyPort", "--validConfig", "--idSeqMin", "--idSeqMax");

    private static boolean schemaOption(String key) {
        return key.equals("--disableGeometryFields") || SCHEMA.contains(key) || Ili2dbSchemaOptions.FLAGS.containsKey(key) || Ili2dbSchemaOptions.MAPPING.containsKey(key);
    }

    private static boolean isSwitch(String key) {
        return SWITCHES.contains(key) || schemaOption(key) && !VALUES.contains(key);
    }

    private final Profile profile;
    private final List<String> ordered = new ArrayList<>();
    private final Map<String, String> options = new LinkedHashMap<>();
    private String operation;
    private String positional;
    private final List<String> warnings = new ArrayList<>();

    private Ili2dbCli(Profile profile) { this.profile = profile; }

    static int run(Profile profile, String[] args, PrintWriter err, CancellationToken token) {
        String tool = profile.name().toLowerCase(java.util.Locale.ROOT);
        if (args.length == 1 && (args[0].equals("--version") || args[0].equals("--help"))) {
            err.println(tool + " 5.5.2 compatibility profile (interlis-db)");
            if (args[0].equals("--help")) {
                err.println("Usage: " + tool + " --schemaimport | --import | --update | --replace | --delete | --export | --validate");
                if (profile == Profile.ILI2FILEGDB) err.println("--dbfile DIRECTORY.gdb --disableGeometryFields");
                else err.println(profile == Profile.ILI2PG ? "--dbhost HOST --dbport PORT --dbdatabase DB [--dbschema SCHEMA] --dbusr USER --dbpwd PASSWORD [--setupPgExt[=B]]" : "--dbfile FILE");
                err.println("--models A;B --modeldir DIR --dataset NAME --baskets BIDS --topics TOPICS --log FILE");
                boolean duck = profile == Profile.ILI2DUCKDB;
                if (duck) {
                    err.println("--dbschema SCHEMA (default main), schema creation requires --strokeArcs");
                }
                err.println("--deleteData --exportMetaConfig --importBatchSize N --domains A=B --exportCrsModels MODEL");
                err.println("--doSchemaImport --createTidCol --createBasketCol --createImportTabs --sqlEnableNull --defaultSrsCode CODE");
                err.println("--metaConfig FILE --preScript FILE --postScript FILE --logtime --verbose --trace --xtflog FILE");
                err.println("--validConfig FILE --disableAreaValidation --forceTypeValidation --skipGeometryErrors --skipPolygonBuildingErrors");
                err.println("--proxy HOST --proxyPort PORT --ver4-noSchemaImport --ver4-translation");
                err.println("--dbparams FILE --disableBoundaryRecoding --skipReferenceErrors");
                err.println("--createscript FILE --dropscript FILE --attachmentsPath DIR");
                err.println("--idSeqMin MIN --idSeqMax MAX");
                err.println("--exportFetchSize N --exportModels A;B --defaultSrsAuth EPSG");
                var flags = new java.util.TreeSet<>(SCHEMA);
                if (profile == Profile.ILI2FILEGDB) flags.remove("--gpkgMultiGeomPerTable");
                if (duck) flags.removeAll(Set.of("--gpkgMultiGeomPerTable", "--oneGeomPerTable"));
                err.println(String.join(" ", flags));
                err.println(String.join(" ", Ili2dbSchemaOptions.FLAGS.keySet()));
                err.println(String.join(" ", Ili2dbSchemaOptions.MAPPING.keySet()));
                err.println("--importTid --importBid --exportTid --disableValidation --disableRounding --help --version");
            }
            return 0;
        }
        try {
            var cli = parse(profile, args);
            try (var resources = cli.resources(token)) {
                var request = cli.resolve(resources, token);
                try (var log = new JobLog(err, cli.options, cli.protectedPaths(request, resources))) {
                    for (String warning : cli.warnings) log.line("Warning: " + warning);
                    var diagnostic = new java.io.StringWriter();
                    if (cli.enabled("--verbose")) log.line("Info: " + tool + " " + cli.operation + " models " + request.models());
                    if (cli.enabled("--trace")) log.line("Trace: " + request + " models " + request.modelOrigin() + " " + request.models());
                    for (String flag : List.of("--ver4-noSchemaImport", "--ver4-translation")) {
                        if (cli.enabled(flag)) log.line("Warning: " + flag + " is a deprecated option");
                    }
                    int code = Main.execute(request, new PrintWriter(diagnostic, true), cli.options.get("--dbpwd"), token);
                    String action = cli.operation.equals("--schemaimport") ? "" : cli.operation.substring(2) + " ";
                    for (var line : diagnostic.toString().lines().toList()) {
                        log.line(line.startsWith("Warning: ") ? line : "Error: " + line);
                    }
                    log.line(code == 0 ? "Info: ..." + action + "done" : "..." + action + "failed");
                    return code;
                }
            }
        } catch (OperationCancelledException failure) {
            err.println(failure.getMessage());
            return 130;
        } catch (IllegalArgumentException | DbException | IOException failure) {
            err.println("Error: " + failure.getMessage());
            return 1;
        }
    }

    private Set<Path> protectedPaths(Request request, JobResources resources) throws IOException {
        var protectedPaths = new java.util.HashSet<>(resources.inputs());
        request.execution().validation().config().ifPresent(config -> protectedPaths.addAll(config.files()));
        if (request.target().options().file() != null) protectedPaths.add(request.target().options().file());
        for (var key : List.of("--dbparams", "--preScript", "--postScript", "--iliMetaAttrs")) {
            if (options.containsKey(key)) protectedPaths.add(path(options.get(key)));
        }
        for (var key : List.of("sslrootcert", "sslcert", "sslkey")) {
            var credential = request.target().options().parameters().get(key);
            if (credential != null) protectedPaths.add(path(credential));
        }
        if (request.command() instanceof ExportMetaConfig meta && meta.validatorConfig() != null
                && !meta.validatorConfig().startsWith("ilidata:")) {
            protectedPaths.add(path(meta.validatorConfig()));
        }
        Path destination = switch (request.command()) {
            case ExportData export -> export.file();
            case ExportMetaConfig export -> export.file();
            default -> null;
        };
        if (destination != null) {
            for (var input : protectedPaths) {
                if (destination.equals(input) || java.nio.file.Files.exists(destination) && java.nio.file.Files.exists(input)
                        && java.nio.file.Files.isSameFile(destination, input)) {
                    throw new DbException("Export must be separate from database and input files");
                }
            }
            protectedPaths.add(destination);
        }
        if (positional != null) {
            for (var argument : list(positional)) protectedPaths.add(path(argument));
        }
        CreateSchema create = switch (request.command()) {
            case CreateSchema schema -> schema;
            case EnsureSchema ensure -> ensure.create();
            case ImportWithSchema combined -> combined.create();
            default -> null;
        };
        if (create != null) {
            if (create.schema().file() != null) protectedPaths.add(create.schema().file());
            protectedPaths.addAll(create.schema().modelFiles());
        }
        resources.outputs.scripts(protectedPaths, options);
        return protectedPaths;
    }

    static Ili2dbCli parse(Profile profile, String... args) {
        var cli = new Ili2dbCli(profile);
        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            cli.ordered.add(arg);
            if (arg.toLowerCase(java.util.Locale.ROOT).endsWith("=true") && OPERATIONS.contains(arg.substring(0, arg.length() - 5))) {
                arg = arg.substring(0, arg.length() - 5);
            }
            if (OPERATIONS.contains(arg)) {
                if (cli.operation != null) throw new DbException("Choose one operation");
                cli.operation = arg;
            } else if (arg.startsWith("--")) {
                int separator = arg.indexOf('=');
                String name = separator < 0 ? arg : arg.substring(0, separator);
                String value;
                if (name.equals("--skipPolygonBuildingErrors")) name = "--skipGeometryErrors";
                if (name.equals("--setupPgExt") && profile != Profile.ILI2PG) {
                    throw new DbException(name + ": unknown option");
                }
                if (isSwitch(name)) {
                    value = separator < 0 ? "true" : arg.substring(separator + 1).toLowerCase(java.util.Locale.ROOT);
                    if (!value.equals("true") && !value.equals("false")) throw new DbException("Invalid switch " + name);
                } else {
                    if (separator >= 0 || !(VALUES.contains(name) || CONNECTION.contains(name))) {
                        throw new DbException(name + ": unknown option");
                    }
                    if (++i >= args.length || args[i].isBlank() || args[i].startsWith("--")) throw new DbException("Missing value for " + name);
                    value = args[i];
                    cli.ordered.add(name.equals("--dbpwd") ? "[redacted]" : value);
                }
                if (cli.options.containsKey(name)) {
                    if ((name.equals("--models") || name.equals("--dataset")) && value.equals(cli.options.get(name))) continue;
                    // The last model search path replaces the entire previous list in 5.5.2.
                    if (!isSwitch(name) && !name.equals("--modeldir")) throw new DbException("Repeated option " + name);
                    if (value.equals("false") && cli.enabled(name)
                            && (ENABLE_ONLY.contains(name) || Ili2dbSchemaOptions.MAPPING.containsKey(name))) continue;
                    // Last assignment wins, including its position relative to other switches.
                    cli.options.remove(name);
                }
                cli.options.put(name, value);
            } else {
                if (cli.positional != null || arg.isBlank()) throw new DbException("Expected one file argument");
                cli.positional = arg;
            }
        }
        if (cli.operation == null) throw new DbException("function not supported");
        return cli;
    }

    private boolean enabled(String name) { return Boolean.parseBoolean(options.get(name)); }

    private String required(String key) {
        if (!options.containsKey(key)) throw new DbException("Missing " + key);
        return options.get(key);
    }

    private BackendRegistry.Target fileTarget(String id) throws IOException {
        var provider = BackendRegistry.STANDARD.require(id);
        String schema = provider.defaultFileSchema();
        for (String key : options.keySet()) {
            if (CONNECTION.contains(key) && !(schema != null && key.equals("--dbschema"))) {
                throw new DbException(schema == null ? "Expected --dbfile" : "Expected --dbfile and --dbschema");
            }
        }
        return new BackendRegistry.Target(provider, new BackendRegistry.ConnectionOptions(path(required("--dbfile")),
                null, options.getOrDefault("--dbschema", schema), null, JdbcParameters.read(profile, options)));
    }

    private BackendRegistry.Target target() throws IOException {
        if (profile == Profile.ILI2FILEGDB) {
            for (var key : options.keySet()) {
                if (CONNECTION.contains(key)) {
                    throw new DbException(key + " is unsupported for FileGDB. Expected --dbfile DIRECTORY.gdb");
                }
            }
            var properties = new LinkedHashMap<>(JdbcParameters.read(profile, options));
            if (options.containsKey("--disableGeometryFields"))
                properties.put("measurements", Boolean.toString(!enabled("--disableGeometryFields")));
            return BackendRegistry.STANDARD.bind("filegdb",
                    new BackendRegistry.ConnectionOptions(path(required("--dbfile")), null, null, null, Map.copyOf(properties)));
        }
        if (profile == Profile.ILI2DUCKDB) return fileTarget("duckdb");
        if (profile == Profile.ILI2GPKG) return fileTarget("gpkg");
        var parameters = JdbcParameters.read(profile, options);
        if (options.containsKey("--dbfile")) throw new DbException("Unexpected --dbfile");
        var host = options.getOrDefault("--dbhost", "localhost");
        var port = options.getOrDefault("--dbport", "5432");
        var database = required("--dbdatabase");
        if (!host.matches("[a-zA-Z0-9._-]+") || !database.matches("[a-zA-Z0-9._-]+") || !port.matches("[0-9]{1,5}")
                || Integer.parseInt(port) < 1 || Integer.parseInt(port) > 65535) throw new DbException("Invalid PostgreSQL target");
        return BackendRegistry.STANDARD.bind("postgis", new BackendRegistry.ConnectionOptions(null,
                "jdbc:postgresql://" + host + ":" + port + "/" + database, options.get("--dbschema"), required("--dbusr"), parameters, enabled("--setupPgExt")));
    }

    private static Path path(String argument) { return Path.of(argument).toAbsolutePath().normalize(); }

    static List<String> list(String value) {
        if (value == null) return List.of();
        var items = List.of(value.split(";", -1));
        if (items.stream().anyMatch(String::isBlank) || items.stream().distinct().count() != items.size()) {
            throw new DbException("Expected distinct non-empty list entries");
        }
        return items;
    }

    static boolean configurable(String key, String value) {
        if (CONNECTION.contains(key) || Set.of("--deleteData", "--trace", "--logtime", "--verbose").contains(key)) return false;
        if (isSwitch(key)) return Set.of("true", "false", "NULL").contains(value);
        return Set.of("--modelSrsCode", "--altSrsModel", "--domains", "--exportCrsModels", "--models", "--modeldir", "--defaultSrsCode", "--defaultSrsAuth", "--dataset", "--baskets",
                "--topics", "--exportModels", "--maxNameLength", "--nameLang", "--iliMetaAttrs", "--t_id_Name", "--idSeqMin", "--idSeqMax", "--validConfig", "--exportFetchSize", "--importBatchSize").contains(key);
    }

    private Path localInput() {
        if (operation.equals("--export") || operation.equals("--exportMetaConfig")) return null;
        // Ili2db.runUpdate scans backwards for the last non-ilidata transfer.
        return list(positional).stream().filter(s -> !s.startsWith("ilidata:")).reduce((a, b) -> b)
                .map(Ili2dbCli::path).orElse(null);
    }

    private JobResources resources(CancellationToken token) {
        return new JobResources(list(options.get("--modeldir")), localInput(), options, token);
    }

    Request resolve(CancellationToken token) throws IOException {
        return resolve(resources(token), token);
    }

    /** Decide once per option, before constructing the command. Inherited profiles can span several operations. */
    private void filterOptions(Set<String> explicit, JobResources resources) throws IOException {
        boolean schema = operation.equals("--schemaimport");
        boolean importing = operation.equals("--import");
        boolean writing = importing || operation.equals("--update") || operation.equals("--replace");
        boolean creating = schema || enabled("--doSchemaImport");
        boolean export = operation.equals("--export");
        boolean checking = operation.equals("--validate");
        boolean delete = operation.equals("--delete");
        boolean metaExport = operation.equals("--exportMetaConfig");
        boolean disabled = (writing || export) && enabled("--disableValidation");
        for (var items = options.entrySet().iterator(); items.hasNext(); ) {
            var item = items.next();
            String name = item.getKey();
            boolean inherited = !explicit.contains(name);
            if (inherited && (profile == Profile.ILI2DUCKDB || delete) && JobConfig.profileDefault(name, item.getValue())) {
                items.remove();
                continue;
            }
            boolean valid = metaExport ? (CONNECTION.contains(name)
                    || Set.of("--dbfile", "--dbparams", "--validConfig", "--metaConfig", "--models", "--modeldir", "--log",
                    "--logtime", "--xtflog", "--verbose", "--trace").contains(name)) : switch (name) {
                case "--createscript", "--dropscript", "--idSeqMin", "--idSeqMax", "--ver4-translation" -> creating;
                case "--disableBoundaryRecoding", "--skipReferenceErrors" -> writing || export || checking;
                case "--validConfig", "--disableAreaValidation", "--forceTypeValidation", "--skipGeometryErrors" ->
                        (writing || export || checking) && !disabled;
                case "--attachmentsPath", "--importBatchSize", "--ver4-noSchemaImport", "--doSchemaImport" -> importing;
                case "--deleteData" -> importing || (schema && profile != Profile.ILI2DUCKDB);
                case "--importTid", "--importBid", "--disableRounding" -> writing;
                case "--domains", "--exportCrsModels", "--exportTid", "--exportModels", "--exportFetchSize" -> export;
                case "--preScript" -> writing && !creating || delete;
                case "--postScript" -> writing || schema || delete;
                case "--gpkgMultiGeomPerTable" -> creating && profile == Profile.ILI2GPKG;
                case "--oneGeomPerTable" -> creating && (profile == Profile.ILI2PG || profile == Profile.ILI2FILEGDB);
                case "--disableGeometryFields" -> creating && profile == Profile.ILI2FILEGDB;
                case "--disableValidation" -> writing || export;
                case "--dataset" -> !schema;
                case "--baskets", "--topics" -> !schema && !delete;
                default -> !schemaOption(name) || creating;
            };
            if (valid) {
                if (name.equals("--disableValidation") && disabled && inherited) {
                    warnings.add("Meta-configuration disables validation. Use --disableValidation=false to enable it");
                }
                if (name.equals("--skipReferenceErrors") && enabled(name)) {
                    warnings.add("--skipReferenceErrors cannot waive missing or ambiguous SQL targets");
                }
                continue;
            }
            if (checking && name.equals("--disableValidation")) {
                if (enabled(name)) {
                    if (!inherited) throw new DbException("--validate requires validation");
                    warnings.add("--validate ignores disableValidation=true in configuration and runs validation");
                }
            } else if (inherited && disabled && name.equals("--validConfig")) {
                warnings.add("Validator configuration is inactive because validation is disabled");
                resources.protectValidatorFiles(item.getValue());
            } else if (inherited && schema && Set.of("--validConfig", "--disableValidation", "--disableRounding",
                    "--forceTypeValidation", "--disableAreaValidation", "--skipGeometryErrors", "--skipReferenceErrors",
                    "--disableBoundaryRecoding", "--exportTid", "--importTid", "--importBid").contains(name)) {
                warnings.add("Transfer setting " + name + " is inactive during schema creation");
                if (name.equals("--validConfig")) resources.protectValidatorFiles(item.getValue());
            } else {
                // Script templates reuse these switches. Exported INIs additionally carry the creation profile.
                boolean template = switch (operation) {
                    case "--schemaimport" -> !inherited && Set.of("--disableValidation", "--importTid", "--importBid", "--dataset").contains(name);
                    case "--export" -> Set.of("--createTidCol", "--createBasketCol", "--importTid", "--importBid").contains(name);
                    case "--import" -> Set.of("--exportTid", "--createTidCol", "--createBasketCol").contains(name);
                    default -> false;
                };
                boolean replay = inherited && (writing && !creating || export || checking)
                        && (schemaOption(name) || Set.of("--exportTid", "--idSeqMin", "--idSeqMax").contains(name)
                        || (checking || export) && Set.of("--importTid", "--importBid", "--disableRounding", "--importBatchSize").contains(name)
                        || checking && name.equals("--exportFetchSize") || isSwitch(name) && !enabled(name));
                if (!template && !replay && !(disabled && name.equals("--disableAreaValidation"))) {
                    throw new DbException(name + " is unsupported with " + operation);
                }
            }
            items.remove();
        }
    }

    private Request resolve(JobResources resources, CancellationToken token) throws IOException {
        boolean explicitDirs = options.containsKey("--modeldir");
        var explicit = Set.copyOf(options.keySet());
        boolean metaExport = operation.equals("--exportMetaConfig");
        var references = metaExport ? List.<String>of() : JobConfig.merge(options, resources, warnings);
        if (!explicitDirs && options.containsKey("--modeldir")) {
            if (list(options.get("--modeldir")).stream().anyMatch(d -> d.contains("://"))) {
                throw new DbException("Remote model directories require explicit --modeldir");
            }
            resources.directories(list(options.get("--modeldir")), localInput());
        }
        boolean combined = false;
        for (var key : options.keySet()) {
            if (key.equals("--doSchemaImport")) combined = enabled(key);
            if (key.equals("--ver4-noSchemaImport") && enabled(key)) combined = false;
        }
        if (options.containsKey("--doSchemaImport")) options.put("--doSchemaImport", Boolean.toString(combined));
        boolean schema = operation.equals("--schemaimport");
        boolean update = operation.equals("--update");
        boolean replace = operation.equals("--replace");
        boolean delete = operation.equals("--delete");
        boolean writing = update || replace || operation.equals("--import");
        boolean creating = schema || enabled("--doSchemaImport");
        boolean export = operation.equals("--export");
        if ((delete || replace) && !explicit.contains("--dataset") && options.containsKey("--dataset")) {
            throw new DbException(operation + " requires an explicit --dataset");
        }
        filterOptions(explicit, resources);
        if (!references.isEmpty() && !writing && !schema) throw new DbException("Reference data requires an import");
        if (!metaExport && options.containsKey("--validConfig")) {
            options.put("--validConfig", resources.resolve(options.get("--validConfig"), DatasetIndex.Format.INI,
                    explicit.contains("--validConfig")).getFirst().toString());
        }
        var target = target();
        if (profile == Profile.ILI2FILEGDB) {
            for (String option : List.of("--log", "--xtflog", "--createscript", "--dropscript", "--attachmentsPath")) {
                if (options.containsKey(option)) FileGdbBackend.requireOutside(target.options().file(), path(options.get(option)));
            }
        }
        String validatorConfig = metaExport ? options.remove("--validConfig") : null;
        var execution = ExecutionOptions.resolve(options, warnings, resources.outputs, token);
        var models = execution.validation().config().map(c -> c.values("models")).orElseGet(() -> list(options.get("--models")));
        var selection = new ModelSelection(models, Origin.COMMAND_LINE);
        var baskets = list(options.get("--baskets"));
        var topics = list(options.get("--topics"));
        var dataset = options.get("--dataset");
        boolean validate = !enabled("--disableValidation");
        DatabaseCommand command;
        if (metaExport) {
            if (positional != null || required("--metaConfig").startsWith("ilidata:")) {
                throw new DbException("Meta-config export requires a local --metaConfig output");
            }
            if (models.isEmpty()) selection = new ModelSelection(List.of(), Origin.STORED);
            command = new ExportMetaConfig(path(required("--metaConfig")), validatorConfig);
        } else if (delete) {
            if (positional != null || dataset == null) throw new DbException("Delete requires --dataset and no input");
            if (models.isEmpty()) selection = new ModelSelection(List.of(), Origin.STORED);
            command = new DeleteDataset(dataset);
        } else if (schema) {
            if (positional == null && models.isEmpty()) throw new DbException("no models given");
            Path file = positional == null ? null : path(positional);
            if (models.isEmpty()) selection = ModelSelection.ili(file, token);
            var create = create(selection, file, resources, token);
            command = new EnsureSchema(create);
        } else if (writing) {
            if (positional == null && references.isEmpty()) throw new DbException("Expected XTF input");
            var files = new ArrayList<DbTransfer.InputFile>();
            var arguments = new ArrayList<>(references);
            arguments.addAll(list(positional));
            for (var arg : arguments) {
                for (var input : resources.resolve(arg, DatasetIndex.Format.XTF, !references.contains(arg))) {
                    if (input.getFileName().toString().toLowerCase(java.util.Locale.ROOT).endsWith(".zip")) {
                        if (!operation.equals("--import") || arguments.size() != 1 || !baskets.isEmpty() || !topics.isEmpty() || !files.isEmpty()) {
                            throw new DbException("Attachments require one unfiltered ZIP input");
                        }
                        files.add(resources.outputs.unpack(input, options.containsKey("--attachmentsPath") ? path(options.get("--attachmentsPath")) : null, token));
                    } else files.add(new DbTransfer.InputFile(input, arg, null, references.contains(arg)));
                }
            }
            if (files.size() > 1 && files.stream().anyMatch(f -> f.archive() != null)) {
                throw new DbException("Expected exactly one ZIP file");
            }
            if (models.isEmpty() || models.equals(List.of("%XTF"))) selection = ModelSelection.header(files, token);
            else if (creating) selection = new ModelSelection(models, selection.origin(), ModelSelection.header(files, token).languages());
            var delivery = new Delivery(files, new ImportSession.InputSelection(Set.copyOf(baskets), Set.copyOf(topics)),
                    false, enabled("--importTid"), enabled("--importBid"), validate, !enabled("--disableRounding"));
            if (replace) {
                if (dataset == null) throw new DbException("Replace requires --dataset");
                command = new ReplaceDataset(dataset, delivery);
            } else if (update) {
                if (dataset == null) throw new DbException("Update requires --dataset");
                command = new UpdateBaskets(dataset, delivery);
            } else {
                var data = new ImportData(dataset, delivery, enabled("--deleteData"));
                command = creating ? new ImportWithSchema(create(selection, null, resources, token), data) : data;
            }
        } else {
            if (export != (positional != null)) throw new DbException("Only export requires a destination");
            if (models.isEmpty()) {
                if (dataset == null && baskets.isEmpty() && topics.isEmpty()) throw new DbException("no models given");
                selection = new ModelSelection(List.of(), Origin.STORED);
            }
            if (!export && Query.conflicting(dataset != null, baskets, topics)) {
                throw new IllegalArgumentException("Choose one of --dataset, --baskets or --topics");
            }
            if (options.containsKey("--exportCrsModels") && (options.containsKey("--domains") || options.containsKey("--exportModels"))) {
                throw new DbException("Ambiguous CRS output selection");
            }
            var query = new Query(dataset == null ? List.of() : List.of(dataset), baskets, topics, list(options.get("--exportModels")),
                    enabled("--exportTid") ? IdPolicy.TRANSFER : IdPolicy.ROW_ID, validate,
                    options.get("--domains"), options.get("--exportCrsModels"));
            command = export ? new ExportData(query, path(positional)) : new ValidateData(query);
        }
        return new Request(profile, ordered, target, selection.names(), selection.origin(), command, execution);
    }

    private CreateSchema create(ModelSelection selection, Path file, JobResources resources, CancellationToken token) throws IOException {
        var pair = Optional.ofNullable(options.get("--altSrsModel")).map(value ->
                DbCrsPair.Models.parse(value, value.split("=", -1)[0]));
        if (pair.isPresent()) {
            var names = pair.orElseThrow().names();
            if (!enabled("--multiSrs") || !names.containsAll(selection.names())
                    || selection.origin() == Origin.COMMAND_LINE && !selection.names().equals(List.of(names.getFirst()))) {
                throw new DbException("--altSrsModel requires --multiSrs and selection of the original model alone");
            }
            selection = new ModelSelection(names, selection.origin(), selection.languages());
        }
        var sources = selection.sources(file, resources, enabled("--doSchemaImport"), token);
        var flags = EnumSet.noneOf(SchemaOption.class);
        Ili2dbSchemaOptions.FLAGS.forEach((name, flag) -> { if (enabled(name)) flags.add(flag); });
        String authority = options.getOrDefault("--defaultSrsAuth", "EPSG");
        if (!Set.of("EPSG", "epsg").contains(authority)) {
            throw new DbException("Only EPSG is supported for --defaultSrsAuth");
        }
        int epsg = options.containsKey("--defaultSrsCode")
                ? Ili2dbLayout.parseEpsgCode(options.get("--defaultSrsCode"), "--defaultSrsCode") : 0;
        Long min = options.containsKey("--idSeqMin") ? Long.valueOf(options.get("--idSeqMin")) : null;
        Long max = options.containsKey("--idSeqMax") ? Long.valueOf(options.get("--idSeqMax")) : null;
        if (profile == Profile.ILI2GPKG && (min != null || max != null)) {
            warnings.add("GeoPackage uses a table counter. Sequence bounds have no effect");
        }
        var schema = new Schema(sources.isEmpty() ? null : sources.getFirst(),
                sources.isEmpty() ? List.of() : sources.subList(1, sources.size()), enabled("--createGeomIdx"),
                profile == Profile.ILI2FILEGDB || profile == Profile.ILI2GPKG ? !enabled("--gpkgMultiGeomPerTable") : enabled("--oneGeomPerTable"),
                epsg, enabled("--multiSrs"), flags, profile == Profile.ILI2GPKG
                        ? SchemaPlan.SequenceBounds.DEFAULT : new SchemaPlan.SequenceBounds(min, max));
        if (profile == Profile.ILI2DUCKDB && !enabled("--strokeArcs")) {
            throw new DbException("DuckDB schema creation requires --strokeArcs");
        }
        var inheritance = DbInheritance.Profile.SMART1;
        var transformations = EnumSet.complementOf(EnumSet.of(AttributeTransformation.EXPANDED_ARRAY));
        var lookup = DbEnumOptions.Lookup.NONE;
        for (var key : options.keySet()) {
            if (!enabled(key)) continue;
            switch (key) {
                case "--noSmartMapping" -> {
                    inheritance = DbInheritance.Profile.NEW_CLASS;
                    transformations.clear();
                }
                case "--smart1Inheritance" -> inheritance = DbInheritance.Profile.SMART1;
                case "--smart2Inheritance" -> inheritance = DbInheritance.Profile.SMART2;
                case "--createSingleEnumTab" -> lookup = DbEnumOptions.Lookup.SINGLE;
                case "--createEnumTabs" -> lookup = DbEnumOptions.Lookup.PER_DEFINITION;
                case "--createEnumTabsWithId" -> lookup = DbEnumOptions.Lookup.WITH_ID;
                default -> {
                    var mapping = Ili2dbSchemaOptions.MAPPING.get(key);
                    if (mapping != null) transformations.add(mapping);
                }
            }
        }
        var enums = new DbEnumOptions(enabled("--createEnumColAsItfCode"), enabled("--createEnumTxtCol"),
                enabled("--beautifyEnumDispName"), lookup);
        boolean qualified = false;
        boolean byTopic = false;
        for (var key : options.keySet()) {
            if (enabled(key) && (key.equals("--disableNameOptimization") || key.equals("--nameByTopic"))) {
                qualified = key.equals("--disableNameOptimization");
                byTopic = !qualified;
            }
        }
        int length;
        try { length = Integer.parseInt(options.getOrDefault("--maxNameLength", "60")); }
        catch (NumberFormatException e) { throw new DbException("Invalid --maxNameLength"); }
        var naming = new SqlNames.Naming(length, qualified, list(options.get("--nameLang")), enabled("--createNlsTab"));
        return new CreateSchema(schema, pair, inheritance, transformations,
                enabled("--strokeArcs"), enums, !enabled("--sqlEnableNull"),
                new SqlNames.Options(options.getOrDefault("--t_id_Name", Ili2dbLayout.ID_COLUMN), byTopic, naming),
                options.containsKey("--iliMetaAttrs") ? JobConfig.read(path(required("--iliMetaAttrs"))) : List.of(),
                DbMapping.CrsDefaults.parse(epsg, options.get("--modelSrsCode"), authority),
                options.keySet().stream().filter(Ili2dbCli::schemaOption)
                        // False smart switches never clear defaults or earlier transformations in ili2db.
                        .filter(key -> !Ili2dbSchemaOptions.MAPPING.containsKey(key) || enabled(key))
                        .collect(java.util.stream.Collectors.toSet()));
    }
}
