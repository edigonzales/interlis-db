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
    private static final Set<String> OPERATIONS = Set.of("--schemaimport", "--import", "--export", "--update", "--validate");
    private static final Set<String> CONNECTION = Set.of("--dbhost", "--dbport", "--dbdatabase", "--dbschema", "--dbusr", "--dbpwd");
    private static final Set<String> SCHEMA = Set.of("--createTidCol", "--createBasketCol", "--createImportTabs",
            "--defaultSrsCode", "--sqlEnableNull");
    private static final Set<String> SWITCHES = Set.of("--createTidCol", "--createBasketCol", "--createImportTabs",
            "--sqlEnableNull", "--importTid", "--importBid", "--exportTid", "--disableValidation",
            "--disableRounding", "--doSchemaImport");
    private static final Set<String> VALUES = Set.of("--dbfile", "--modeldir", "--models", "--dataset", "--topics",
            "--baskets", "--defaultSrsCode", "--log");

    private final Profile profile;
    private final List<String> ordered = new ArrayList<>();
    private final Map<String, String> options = new LinkedHashMap<>();
    private String operation;
    private String positional;

    private Ili2dbCli(Profile profile) { this.profile = profile; }

    static int run(Profile profile, String[] args, PrintWriter err, CancellationToken token) {
        String tool = profile == Profile.ILI2PG ? "ili2pg" : "ili2gpkg";
        if (args.length == 1 && (args[0].equals("--version") || args[0].equals("--help"))) {
            err.println(tool + " 5.5.2 compatibility profile (interlis-db)");
            if (args[0].equals("--help")) {
                err.println("Usage: " + tool + " --schemaimport | --import | --update | --export | --validate");
                err.println(profile == Profile.ILI2PG ? "--dbhost HOST --dbport PORT --dbdatabase DB --dbschema SCHEMA --dbusr USER --dbpwd PASSWORD" : "--dbfile FILE");
                err.println("--models A;B --modeldir DIR --dataset NAME --baskets BIDS --topics TOPICS --log FILE");
                err.println("--doSchemaImport --createTidCol --createBasketCol --createImportTabs --sqlEnableNull --defaultSrsCode CODE");
                err.println("--importTid --importBid --exportTid --disableValidation --disableRounding --help --version");
            }
            return 0;
        }
        try {
            var cli = parse(profile, args);
            var request = cli.resolve(token);
            try (var file = cli.openLog(request)) {
                var diagnostic = new java.io.StringWriter();
                int code = Main.execute(request, new PrintWriter(diagnostic, true), cli.options.get("--dbpwd"), token);
                String action = cli.operation.equals("--schemaimport") ? "" : cli.operation.substring(2) + " ";
                String message = code == 0 ? "Info: ..." + action + "done"
                        : "Error: " + diagnostic.toString().strip() + System.lineSeparator() + "..." + action + "failed";
                err.println(message);
                if (file != null) file.println(message);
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
                if (SWITCHES.contains(name)) {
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

    Request resolve(CancellationToken token) throws IOException {
        boolean schema = operation.equals("--schemaimport");
        boolean update = operation.equals("--update");
        boolean writing = update || operation.equals("--import");
        boolean creating = schema || enabled("--doSchemaImport");
        boolean export = operation.equals("--export");
        for (String name : options.keySet()) {
            boolean valid = switch (name) {
                case "--doSchemaImport" -> operation.equals("--import");
                case "--importTid", "--importBid", "--disableRounding" -> writing;
                case "--exportTid" -> export;
                case "--disableValidation" -> writing || export;
                case "--dataset", "--baskets", "--topics" -> !schema;
                default -> !SCHEMA.contains(name) || creating;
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
        if (schema) {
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
            if (update) {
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
            var query = new Query(dataset == null ? List.of() : List.of(dataset), baskets, topics, List.of(),
                    enabled("--exportTid") ? IdPolicy.TRANSFER : IdPolicy.ROW_ID, validate);
            command = export ? new ExportData(query, path(positional)) : new ValidateData(query);
        }
        return new Request(profile, ordered, target, selection.names(), selection.origin(), command);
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
        if (enabled("--createTidCol")) flags.add(SchemaOption.TID_COLUMN);
        if (enabled("--createBasketCol")) flags.add(SchemaOption.BASKET_COLUMN);
        if (enabled("--createImportTabs")) {
            if (!enabled("--createBasketCol")) throw new DbException("Import statistics require --createBasketCol");
            flags.add(SchemaOption.IMPORT_TABS);
        }
        int epsg = options.containsKey("--defaultSrsCode")
                ? Ili2dbLayout.parseEpsgCode(options.get("--defaultSrsCode"), "--defaultSrsCode") : 0;
        var schema = new Schema(sources.getFirst(), sources.subList(1, sources.size()), false,
                profile == Profile.ILI2GPKG, epsg, false, flags);
        var transformations = EnumSet.complementOf(EnumSet.of(AttributeTransformation.EXPANDED_ARRAY));
        return new CreateSchema(schema, Optional.empty(), DbInheritance.Profile.SMART1, transformations,
                false, DbEnumOptions.DEFAULT, !enabled("--sqlEnableNull"));
    }
}
