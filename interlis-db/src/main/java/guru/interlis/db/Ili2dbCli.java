package guru.interlis.db;

import guru.interlis.db.DatabaseCommand.*;
import guru.interlis.db.Ili2dbLayout.AttributeTransformation;
import guru.interlis.db.Ili2dbLayout.SchemaOption;
import guru.interlis.execution.CancellationToken;
import guru.interlis.execution.OperationCancelledException;

import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.LinkOption;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** Local XTF subset of the ili2db 5.5.2 process interface. Reject unsupported options before opening a target. */
final class Ili2dbCli {
    private static final java.time.format.DateTimeFormatter LOG_TIME = java.time.format.DateTimeFormatter
            .ofPattern("uuuu-MM-dd HH:mm:ss.SSSX", java.util.Locale.ROOT).withZone(java.time.ZoneOffset.UTC);
    private static final Set<String> OPERATIONS = Set.of("--schemaimport", "--import", "--export", "--update", "--validate", "--replace", "--delete");
    private static final Set<String> CONNECTION = Set.of("--dbhost", "--dbport", "--dbdatabase", "--dbschema", "--dbusr", "--dbpwd");
    private static final Set<String> SCHEMA = Set.of("--nameByTopic", "--t_id_Name", "--defaultSrsCode", "--defaultSrsAuth", "--noSmartMapping",
            "--strokeArcs", "--sqlEnableNull", "--smart1Inheritance", "--smart2Inheritance", "--multiSrs",
            "--createGeomIdx", "--gpkgMultiGeomPerTable", "--oneGeomPerTable", "--createSingleEnumTab",
            "--createEnumTabs", "--createEnumTabsWithId", "--createEnumTxtCol", "--createEnumColAsItfCode",
            "--beautifyEnumDispName");
    private static final Set<String> SWITCHES = Set.of("--importTid", "--importBid", "--exportTid",
            "--disableValidation", "--disableRounding", "--doSchemaImport", "--logtime", "--verbose");
    private static final Set<String> VALUES = Set.of("--t_id_Name", "--dbfile", "--modeldir", "--models", "--dataset", "--topics",
            "--baskets", "--defaultSrsCode", "--defaultSrsAuth", "--log", "--metaConfig", "--exportModels",
            "--exportFetchSize", "--importBatchSize", "--preScript", "--postScript");

    private static boolean schemaOption(String key) {
        return SCHEMA.contains(key) || Ili2dbSchemaOptions.FLAGS.containsKey(key) || Ili2dbSchemaOptions.MAPPING.containsKey(key);
    }

    private static boolean isSwitch(String key) {
        return SWITCHES.contains(key) || schemaOption(key) && !VALUES.contains(key);
    }

    private final Profile profile;
    private final List<String> ordered = new ArrayList<>();
    private final Map<String, String> options = new LinkedHashMap<>();
    private String operation;
    private String positional;

    private Ili2dbCli(Profile profile) { this.profile = profile; }

    static int run(Profile profile, String[] args, PrintWriter err, CancellationToken token) {
        String tool = profile.name().toLowerCase(java.util.Locale.ROOT);
        if (args.length == 1 && (args[0].equals("--version") || args[0].equals("--help"))) {
            err.println(tool + " 5.5.2 compatibility profile (interlis-db)");
            if (args[0].equals("--help")) {
                err.println("Usage: " + tool + " --schemaimport | --import | --update | --replace | --delete | --export | --validate");
                err.println(profile == Profile.ILI2PG ? "--dbhost HOST --dbport PORT --dbdatabase DB --dbschema SCHEMA --dbusr USER --dbpwd PASSWORD" : "--dbfile FILE");
                err.println("--models A;B --modeldir DIR --dataset NAME --baskets BIDS --topics TOPICS --log FILE");
                err.println("--doSchemaImport --createTidCol --createBasketCol --createImportTabs --sqlEnableNull --defaultSrsCode CODE");
                err.println("--metaConfig FILE --preScript FILE --postScript FILE --logtime --verbose");
                err.println("--importBatchSize N --exportFetchSize N --exportModels A;B --defaultSrsAuth EPSG");
                err.println(String.join(" ", new java.util.TreeSet<>(SCHEMA)));
                err.println(String.join(" ", Ili2dbSchemaOptions.FLAGS.keySet()));
                err.println(String.join(" ", Ili2dbSchemaOptions.MAPPING.keySet()));
                err.println("--importTid --importBid --exportTid --disableValidation --disableRounding --help --version");
            }
            return 0;
        }
        try {
            var cli = parse(profile, args);
            var request = cli.resolve(token);
            try (var file = cli.openLog(request)) {
                var diagnostic = new java.io.StringWriter();
                if (cli.enabled("--verbose")) {
                    String detail = "Info: " + tool + " " + cli.operation + " models " + request.models();
                    err.println(detail);
                    if (file != null) cli.log(file, detail);
                }
                int code = Main.execute(request, new PrintWriter(diagnostic, true), cli.options.get("--dbpwd"), token);
                String action = cli.operation.equals("--schemaimport") ? "" : cli.operation.substring(2) + " ";
                var lines = diagnostic.toString().lines().map(line ->
                        line.startsWith("Warning: ") ? line : "Error: " + line).toList();
                String message = String.join(System.lineSeparator(), lines);
                if (!message.isEmpty()) message += System.lineSeparator();
                message += code == 0 ? "Info: ..." + action + "done" : "..." + action + "failed";
                err.println(message);
                if (file != null) {
                    for (var line : message.lines().toList()) {
                        cli.log(file, line);
                    }
                    if (file.checkError()) throw new IOException("Failed to write log");
                }
                return code;
            }
        } catch (OperationCancelledException failure) {
            err.println(failure.getMessage());
            return 130;
        } catch (IllegalArgumentException | DbException | IOException failure) {
            err.println("Error: " + failure.getMessage());
            return 1;
        }
    }

    private void log(PrintWriter file, String line) {
        file.println((enabled("--logtime") ? LOG_TIME.format(java.time.Instant.now()) + ": " : "") + line);
    }

    private PrintWriter openLog(Request request) throws IOException {
        if (!options.containsKey("--log")) return null;
        Path log = path(options.get("--log"));
        var protectedPaths = new ArrayList<Path>();
        if (request.target().options().file() != null) protectedPaths.add(request.target().options().file());
        if (positional != null) {
            for (var argument : list(positional)) protectedPaths.add(path(argument));
        }
        CreateSchema create = switch (request.command()) {
            case CreateSchema schema -> schema;
            case ImportWithSchema combined -> combined.create();
            default -> null;
        };
        if (create != null) {
            protectedPaths.add(create.schema().file());
            protectedPaths.addAll(create.schema().modelFiles());
        }
        for (var key : List.of("--metaConfig", "--preScript", "--postScript")) {
            if (options.containsKey(key)) protectedPaths.add(path(options.get(key)));
        }
        for (Path other : protectedPaths) {
            if (log.equals(other) || Files.exists(log) && Files.exists(other) && Files.isSameFile(log, other)) {
                throw new DbException("Log must be separate from database and data files");
            }
        }
        return new PrintWriter(Files.newBufferedWriter(log, StandardCharsets.UTF_8,
                java.nio.file.StandardOpenOption.WRITE, java.nio.file.StandardOpenOption.CREATE,
                java.nio.file.StandardOpenOption.TRUNCATE_EXISTING, LinkOption.NOFOLLOW_LINKS));
    }

    static Ili2dbCli parse(Profile profile, String... args) {
        var cli = new Ili2dbCli(profile);
        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            cli.ordered.add(arg);
            if (OPERATIONS.contains(arg)) {
                if (cli.operation != null) throw new DbException("Choose one operation");
                cli.operation = arg;
            } else if (arg.startsWith("--")) {
                int separator = arg.indexOf('=');
                String name = separator < 0 ? arg : arg.substring(0, separator);
                String value;
                if (isSwitch(name)) {
                    value = separator < 0 ? "true" : arg.substring(separator + 1);
                    if (!value.equals("true") && !value.equals("false")) throw new DbException("Invalid switch " + name);
                } else {
                    if (separator >= 0 || !(VALUES.contains(name) || CONNECTION.contains(name))) {
                        throw new DbException(name + ": unknown option");
                    }
                    if (++i >= args.length || args[i].isBlank() || args[i].startsWith("--")) throw new DbException("Missing value for " + name);
                    value = args[i];
                    cli.ordered.add(name.equals("--dbpwd") ? "[redacted]" : value);
                }
                if (cli.options.putIfAbsent(name, value) != null) throw new DbException("Repeated option " + name);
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

    private BackendRegistry.Target target() {
        if (profile == Profile.ILI2DUCKDB) {
            if (options.keySet().stream().anyMatch(key -> CONNECTION.contains(key) && !key.equals("--dbschema"))) {
                throw new DbException("Expected --dbfile and --dbschema");
            }
            return BackendRegistry.STANDARD.bind("duckdb", new BackendRegistry.ConnectionOptions(
                    path(required("--dbfile")), null, options.getOrDefault("--dbschema", "main"), null));
        }
        if (profile == Profile.ILI2GPKG) {
            if (options.keySet().stream().anyMatch(CONNECTION::contains)) throw new DbException("Expected --dbfile");
            return BackendRegistry.STANDARD.bind("gpkg", new BackendRegistry.ConnectionOptions(path(required("--dbfile")), null, null, null));
        }
        if (options.containsKey("--dbfile")) throw new DbException("Unexpected --dbfile");
        var host = options.getOrDefault("--dbhost", "localhost");
        var port = options.getOrDefault("--dbport", "5432");
        var database = required("--dbdatabase");
        if (!host.matches("[a-zA-Z0-9._-]+") || !database.matches("[a-zA-Z0-9._-]+") || !port.matches("[0-9]{1,5}")
                || Integer.parseInt(port) < 1 || Integer.parseInt(port) > 65535) throw new DbException("Invalid PostgreSQL target");
        return BackendRegistry.STANDARD.bind("postgis", new BackendRegistry.ConnectionOptions(null,
                "jdbc:postgresql://" + host + ":" + port + "/" + database, required("--dbschema"), required("--dbusr")));
    }

    private static Path path(String argument) { return Path.of(argument).toAbsolutePath().normalize(); }

    private static List<String> list(String value) {
        if (value == null) return List.of();
        var items = List.of(value.split(";", -1));
        if (items.stream().anyMatch(String::isBlank) || items.stream().distinct().count() != items.size()) {
            throw new DbException("Expected distinct non-empty list entries");
        }
        return items;
    }

    private void loadConfig() throws IOException {
        if (!options.containsKey("--metaConfig")) return;
        var defaults = new LinkedHashMap<String, String>();
        boolean section = false;
        for (var line : Files.readAllLines(path(options.get("--metaConfig")))) {
            var text = line.strip();
            if (text.isEmpty() || text.startsWith(";") || text.startsWith("#")) continue;
            if (text.equals("[CONFIGURATION]") || text.equals("[ch.ehi.ili2db]")) {
                section = text.equals("[ch.ehi.ili2db]");
                continue;
            }
            int separator = text.indexOf('=');
            if (!section || separator <= 0) throw new DbException("Unsupported meta-configuration entry");
            String key = "--" + text.substring(0, separator).strip();
            String value = text.substring(separator + 1).strip();
            if (!(isSwitch(key) || Set.of("--models", "--modeldir", "--defaultSrsCode", "--defaultSrsAuth",
                    "--exportFetchSize", "--importBatchSize").contains(key)) || value.isEmpty()
                    || isSwitch(key) && !Set.of("true", "false").contains(value)
                    || defaults.putIfAbsent(key, value) != null) {
                throw new DbException("Invalid or unsupported meta-configuration key " + key);
            }
        }
        options.keySet().forEach(defaults::remove);
        defaults.putAll(options);
        options.clear();
        options.putAll(defaults);
    }

    Request resolve(CancellationToken token) throws IOException {
        loadConfig();
        boolean schema = operation.equals("--schemaimport");
        boolean update = operation.equals("--update");
        boolean replace = operation.equals("--replace");
        boolean delete = operation.equals("--delete");
        boolean writing = update || replace || operation.equals("--import");
        boolean creating = schema || enabled("--doSchemaImport");
        boolean export = operation.equals("--export");
        for (String name : options.keySet()) {
            boolean valid = switch (name) {
                case "--doSchemaImport" -> operation.equals("--import");
                case "--importTid", "--importBid", "--disableRounding" -> writing;
                case "--exportTid", "--exportModels", "--exportFetchSize" -> export;
                case "--importBatchSize" -> operation.equals("--import") && profile != Profile.ILI2DUCKDB;
                case "--preScript" -> writing && !creating;
                case "--postScript" -> writing || schema;
                case "--logtime" -> options.containsKey("--log");
                case "--t_id_Name", "--nameByTopic" -> creating && profile != Profile.ILI2DUCKDB;
                case "--gpkgMultiGeomPerTable" -> creating && profile == Profile.ILI2GPKG;
                case "--oneGeomPerTable" -> creating && profile == Profile.ILI2PG;
                case "--disableValidation" -> writing || export;
                case "--dataset" -> !schema;
                case "--baskets", "--topics" -> !schema && !replace && !delete;
                default -> !schemaOption(name) || creating;
            };
            if (!valid) throw new DbException(name + " is unsupported with " + operation);
        }
        var target = target();
        if (creating && enabled("--importTid") && !enabled("--createTidCol")) {
            throw new DbException("TID import requires a T_Ili_Tid column");
        }
        if (creating && options.containsKey("--dataset") && !enabled("--createBasketCol")) {
            throw new DbException("Dataset import requires --createBasketCol");
        }
        var models = list(options.get("--models"));
        var selection = new ModelSelection(models, Origin.COMMAND_LINE);
        var baskets = list(options.get("--baskets"));
        var topics = list(options.get("--topics"));
        var dataset = options.get("--dataset");
        boolean validate = !enabled("--disableValidation");
        var dirs = list(options.get("--modeldir"));
        for (var dir : dirs) {
            if (!dir.equals("%ILI_FROM_DB") && !dir.equals("%XTF_DIR") && !Files.isDirectory(path(dir))) {
                throw new DbException("Expected a local model directory");
            }
        }
        DatabaseCommand command;
        if (delete) {
            if (positional != null || dataset == null || models.isEmpty()) {
                throw new DbException("Supported delete requires --models and --dataset and no input");
            }
            command = new DeleteDataset(dataset);
        } else if (schema) {
            if (positional == null && models.isEmpty()) throw new DbException("no models given");
            Path file = positional == null ? null : path(positional);
            if (models.isEmpty()) selection = ModelSelection.ili(file, token);
            command = create(selection, file, file, dirs, token);
        } else if (writing) {
            if (positional == null) throw new DbException("Expected XTF input");
            var files = list(positional).stream().map(arg -> new DbTransfer.InputFile(path(arg), arg)).toList();
            if (models.isEmpty() || models.equals(List.of("%XTF"))) selection = ModelSelection.header(files, token);
            var delivery = new Delivery(files, new ImportSession.InputSelection(Set.copyOf(baskets), Set.copyOf(topics)),
                    false, enabled("--importTid"), enabled("--importBid"), validate, !enabled("--disableRounding"));
            if (replace) {
                if (dataset == null || models.isEmpty() || models.contains("%XTF")) {
                    throw new DbException("Supported replace requires --models and --dataset");
                }
                command = new ReplaceDataset(dataset, delivery);
            } else if (update) {
                if (dataset == null || !delivery.importTid() || !delivery.importBid()) {
                    throw new DbException("Supported update requires --dataset, --importTid and --importBid");
                }
                command = new UpdateBaskets(dataset, delivery);
            } else {
                var data = new ImportData(dataset, delivery);
                command = creating ? new ImportWithSchema(create(selection, null, files.getFirst().path(), dirs, token), data) : data;
            }
        } else {
            if (export != (positional != null)) throw new DbException("Only export requires a destination");
            if (models.isEmpty()) {
                if (dataset == null && baskets.isEmpty() && topics.isEmpty()) throw new DbException("no models given");
                selection = new ModelSelection(List.of(), Origin.STORED);
            }
            if (Query.conflicting(dataset != null, baskets, topics)) {
                throw new IllegalArgumentException("Choose one of --dataset, --baskets or --topics");
            }
            var query = new Query(dataset == null ? List.of() : List.of(dataset), baskets, topics, list(options.get("--exportModels")),
                    enabled("--exportTid") ? IdPolicy.TRANSFER : IdPolicy.ROW_ID, validate);
            command = export ? new ExportData(query, path(positional)) : new ValidateData(query);
        }
        return new Request(profile, ordered, target, selection.names(), selection.origin(), command, ExecutionOptions.resolve(options));
    }

    private CreateSchema create(ModelSelection selection, Path file, Path input, List<String> dirs, CancellationToken token)
            throws IOException {
        var local = new ArrayList<Path>();
        if (dirs.isEmpty()) {
            if (input != null) local.add(input.getParent());
            local.add(path("."));
        }
        for (var dir : dirs) {
            if (dir.equals("%ILI_FROM_DB")) continue;
            if (dir.equals("%XTF_DIR") && input == null) throw new DbException("No input for %XTF_DIR");
            local.add(dir.equals("%XTF_DIR") ? input.getParent() : path(dir));
        }
        var sources = selection.sources(file, local, token);
        var flags = EnumSet.noneOf(SchemaOption.class);
        Ili2dbSchemaOptions.FLAGS.forEach((name, flag) -> { if (enabled(name)) flags.add(flag); });
        if (enabled("--createImportTabs") && !enabled("--createBasketCol")) {
            throw new DbException("Import statistics require --createBasketCol");
        }
        if (!options.getOrDefault("--defaultSrsAuth", "EPSG").equals("EPSG")) {
            throw new DbException("Only EPSG is supported for --defaultSrsAuth");
        }
        int epsg = options.containsKey("--defaultSrsCode")
                ? Ili2dbLayout.parseEpsgCode(options.get("--defaultSrsCode"), "--defaultSrsCode") : 0;
        var schema = new Schema(sources.getFirst(), sources.subList(1, sources.size()), enabled("--createGeomIdx"),
                profile == Profile.ILI2GPKG ? !enabled("--gpkgMultiGeomPerTable") : enabled("--oneGeomPerTable"),
                epsg, enabled("--multiSrs"), flags);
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
        return new CreateSchema(schema, Optional.empty(), inheritance, transformations,
                enabled("--strokeArcs"), enums, !enabled("--sqlEnableNull"),
                new SqlNames.Options(options.getOrDefault("--t_id_Name", Ili2dbLayout.ID_COLUMN), enabled("--nameByTopic")));
    }
}
