package guru.interlis.db;

import guru.interlis.db.DatabaseCommand.*;
import guru.interlis.execution.CancellationToken;
import guru.interlis.execution.OperationCancelledException;
import guru.interlis.transfer.TransferProtocolException;
import guru.interlis.xtf23.Xtf23Exception;
import guru.interlis.xtf24.Xtf24Exception;

import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

public final class Main {
    private static final String USAGE = """
            Usage: interlis-db export --model NAME [--model NAME]... [--export-model NAME]...
                    [--dataset NAME [--dataset NAME]... | --basket BID [--basket BID]... | --topic MODEL.TOPIC [--topic MODEL.TOPIC]...]
                    (--gpkg FILE | --filegdb DIRECTORY.gdb | --pg-url JDBC_URL --schema NAME --user NAME) FILE.xtf
                   interlis-db import --model NAME [--model NAME]... [--dataset NAME] [--raw-scalar-text]
                    [--basket BID]... [--topic MODEL.TOPIC]...
                    (--gpkg FILE | --filegdb DIRECTORY.gdb | --pg-url JDBC_URL --schema NAME --user NAME) FILE.xtf [FILE.xtf]...
                   interlis-db update --model NAME [--model NAME]... --dataset NAME
                    [--basket BID]... [--topic MODEL.TOPIC]...
                    (--gpkg FILE | --filegdb DIRECTORY.gdb | --pg-url JDBC_URL --schema NAME --user NAME) FILE.xtf [FILE.xtf]...
                   interlis-db replace --model NAME [--model NAME]... --dataset NAME
                    (--gpkg FILE | --filegdb DIRECTORY.gdb | --pg-url JDBC_URL --schema NAME --user NAME) FILE.xtf [FILE.xtf]...
                   interlis-db delete --model NAME [--model NAME]... --dataset NAME
                    (--gpkg FILE | --filegdb DIRECTORY.gdb | --pg-url JDBC_URL --schema NAME --user NAME)
                   interlis-db schemaimport --model NAME [--model NAME]...
                    [--add-models] [--create-basket-col] [--create-tid-col]
                    [--default-epsg CODE] [--multi-srs [--alt-srs-model ORIGINAL=ALTERNATE]]
                    [--model-file IMPORT.ili]...
                    [--inheritance smart1|smart2] [--coalesce-catalogue-ref] [--expand-multilingual] [--expand-localised]
                    [--coalesce-multi-point] [--coalesce-multi-line] [--coalesce-multi-surface] [--expand-struct] [--coalesce-json] [--coalesce-array]
                    [--create-enum-col-as-itf-code] [--create-enum-txt-col] [--beautify-enum-disp-name]
                    [--create-single-enum-tab | --create-enum-tabs | --create-enum-tabs-with-id]
                    [--create-fk] [--create-fk-idx] [--sql-ext-ref-cols] [--sql-cols-as-text]
                    [--create-type-discriminator] [--create-type-constraint] [--create-dataset-col] [--create-std-cols] [--create-import-tabs]
                    [--create-unique] [--create-num-checks] [--create-text-checks] [--create-date-time-checks]
                    [--sql-not-null] [--create-mandatory-checks] [--create-meta-info]
                    [--stroke-arcs] [--create-geom-index] [--one-geom-per-table | --gpkg-multi-geom-per-table]
                    (--gpkg FILE | --filegdb DIRECTORY.gdb | --pg-url JDBC_URL --schema NAME --user NAME) MODEL.ili
            Use --config FILE on import, update, replace or export to enable validation with a local validator INI.
            Import names a dataset from the input file when --dataset is omitted in a schema with T_basket.
            Export selects whole models by default, or the given datasets, baskets or topics.
            --create-tid-col preserves ordinary transfer IDs. Concrete object OIDs are always stored.
            Set INTERLIS_DB_PASSWORD for password authentication with PostgreSQL.
            """;

    private Main() { }

    public static void main(String[] args) {
        System.exit(run(args, new PrintWriter(System.out, true, StandardCharsets.UTF_8),
                new PrintWriter(System.err, true, StandardCharsets.UTF_8),
                System.getenv("INTERLIS_DB_PASSWORD"), Thread.currentThread()::isInterrupted));
    }

    static int run(String[] args, PrintWriter out, PrintWriter err, String password, CancellationToken cancellation) {
        if (args.length == 1 && args[0].equals("--help")) {
            out.print(USAGE);
            out.flush();
            return 0;
        }
        Request request;
        try {
            request = NativeOptions.parse(args, cancellation);
        } catch (OperationCancelledException failure) {
            return 130;
        } catch (IllegalArgumentException | DbException failure) {
            err.println(failure.getMessage());
            err.print(USAGE);
            err.flush();
            return 2;
        }
        return execute(request, err, password, cancellation);
    }

    static int execute(Request request, PrintWriter err, String password, CancellationToken cancellation) {
        try {
            new DatabaseApplication(request, password, cancellation, err).execute();
            return 0;
        } catch (OperationCancelledException failure) {
            err.println(failure.getMessage());
            return 130;
        } catch (guru.interlis.validation.ValidationStreamException | guru.interlis.validation.ValidationLimitException
                 | DbException | TransferProtocolException | Xtf23Exception | Xtf24Exception | IOException failure) {
            err.println(failure.getMessage());
            return 1;
        } catch (SQLException failure) {
            // Drivers can include connection properties and input data in their error messages.
            String code = failure.getSQLState() == null ? Integer.toString(failure.getErrorCode()) : failure.getSQLState();
            err.println("Database operation failed (SQL code " + code + ")");
            return 1;
        } finally {
            err.flush();
        }
    }

    private enum Command { IMPORT, REPLACE, UPDATE, DELETE, EXPORT, SCHEMAIMPORT }

    private static final class NativeOptions {
        private static final Map<String, Ili2dbLayout.SchemaOption> FLAGS = Map.ofEntries(
                Map.entry("--create-basket-col", Ili2dbLayout.SchemaOption.BASKET_COLUMN),
                Map.entry("--create-tid-col", Ili2dbLayout.SchemaOption.TID_COLUMN),
                Map.entry("--create-fk-idx", Ili2dbLayout.SchemaOption.FOREIGN_KEY_INDEX),
                Map.entry("--create-fk", Ili2dbLayout.SchemaOption.FOREIGN_KEY),
                Map.entry("--sql-ext-ref-cols", Ili2dbLayout.SchemaOption.EXTERNAL_REFERENCE_TEXT),
                Map.entry("--sql-cols-as-text", Ili2dbLayout.SchemaOption.SCALAR_TEXT),
                Map.entry("--create-type-discriminator", Ili2dbLayout.SchemaOption.TYPE_DISCRIMINATOR),
                Map.entry("--create-type-constraint", Ili2dbLayout.SchemaOption.TYPE_CONSTRAINT),
                Map.entry("--create-dataset-col", Ili2dbLayout.SchemaOption.DATASET_COLUMN),
                Map.entry("--create-std-cols", Ili2dbLayout.SchemaOption.STANDARD_COLUMNS),
                Map.entry("--create-import-tabs", Ili2dbLayout.SchemaOption.IMPORT_TABS),
                Map.entry("--create-unique", Ili2dbLayout.SchemaOption.UNIQUE),
                Map.entry("--create-num-checks", Ili2dbLayout.SchemaOption.NUMERIC_CHECKS),
                Map.entry("--create-text-checks", Ili2dbLayout.SchemaOption.TEXT_CHECKS),
                Map.entry("--create-date-time-checks", Ili2dbLayout.SchemaOption.DATE_TIME_CHECKS),
                Map.entry("--create-mandatory-checks", Ili2dbLayout.SchemaOption.MANDATORY_CHECKS),
                Map.entry("--create-meta-info", Ili2dbLayout.SchemaOption.META_INFO));

        private static final Map<String, Ili2dbLayout.AttributeTransformation> TRANSFORMATIONS = Map.ofEntries(
                Map.entry("--coalesce-catalogue-ref", Ili2dbLayout.AttributeTransformation.CATALOGUE_REFERENCE),
                Map.entry("--expand-multilingual", Ili2dbLayout.AttributeTransformation.MULTILINGUAL),
                Map.entry("--expand-localised", Ili2dbLayout.AttributeTransformation.LOCALISED),
                Map.entry("--coalesce-multi-point", Ili2dbLayout.AttributeTransformation.MULTIPOINT),
                Map.entry("--coalesce-multi-line", Ili2dbLayout.AttributeTransformation.MULTILINE),
                Map.entry("--coalesce-multi-surface", Ili2dbLayout.AttributeTransformation.MULTISURFACE),
                Map.entry("--expand-struct", Ili2dbLayout.AttributeTransformation.EXPANDED_STRUCTURE),
                Map.entry("--coalesce-json", Ili2dbLayout.AttributeTransformation.JSON_STRUCTURE),
                Map.entry("--coalesce-array", Ili2dbLayout.AttributeTransformation.ARRAY));

        private static final Set<String> NAMES = Set.of("--config", "--gpkg", "--filegdb", "--pg-url", "--schema", "--user",
                "--default-epsg", "--alt-srs-model", "--inheritance");

        private static final Set<String> ENUM_OPTIONS = Set.of("--create-enum-col-as-itf-code",
                "--create-enum-txt-col", "--beautify-enum-disp-name", "--create-single-enum-tab", "--create-enum-tabs", "--create-enum-tabs-with-id");

        static Request parse(String[] args, CancellationToken token) {
            Command command = switch (args.length == 0 ? "" : args[0]) {
                case "import" -> Command.IMPORT;
                case "replace" -> Command.REPLACE;
                case "update" -> Command.UPDATE;
                case "delete" -> Command.DELETE;
                case "export" -> Command.EXPORT;
                case "schemaimport" -> Command.SCHEMAIMPORT;
                default -> throw new IllegalArgumentException("Expected import, replace, update, delete, export or schemaimport");
            };
            boolean multipleInputs = switch (command) {
                case IMPORT, UPDATE, REPLACE -> true;
                case EXPORT, SCHEMAIMPORT, DELETE -> false;
            };
            var flags = new HashMap<String, String>();
            var files = new ArrayList<DbTransfer.InputFile>();
            var schemaFlags = new HashSet<String>();
            var transformations = EnumSet.noneOf(Ili2dbLayout.AttributeTransformation.class);
            var schemaOptions = EnumSet.noneOf(Ili2dbLayout.SchemaOption.class);
            var modelFiles = new ArrayList<Path>();
            var models = new ArrayList<String>();
            var exportModels = new ArrayList<String>();
            var datasets = new ArrayList<String>();
            var baskets = new ArrayList<String>();
            var topics = new ArrayList<String>();
            boolean rawScalarText = false;
            for (int i = 1; i < args.length; i++) {
                String arg = args[i];
                var transformation = TRANSFORMATIONS.get(arg);
                var schemaOption = FLAGS.get(arg);
                if (arg.equals("--raw-scalar-text")) {
                    if (command != Command.IMPORT) throw new IllegalArgumentException(arg + " is only valid with import");
                    if (rawScalarText) throw new IllegalArgumentException("Repeated option " + arg);
                    rawScalarText = true;
                } else if (arg.equals("--stroke-arcs") || arg.equals("--create-geom-index") || arg.equals("--one-geom-per-table")
                        || arg.equals("--gpkg-multi-geom-per-table") || arg.equals("--multi-srs") || arg.equals("--add-models")
                        || arg.equals("--sql-not-null") || ENUM_OPTIONS.contains(arg) || transformation != null || schemaOption != null) {
                    if (command != Command.SCHEMAIMPORT) {
                        throw new IllegalArgumentException(arg + " is only valid with schemaimport");
                    }
                    if (!schemaFlags.add(arg)) throw new IllegalArgumentException("Repeated option " + arg);
                    if (transformation != null) transformations.add(transformation);
                    if (schemaOption != null) schemaOptions.add(schemaOption);
                } else if (arg.equals("--model") || arg.equals("--export-model")) {
                    boolean exportModel = arg.equals("--export-model");
                    if (exportModel && command != Command.EXPORT) {
                        throw new IllegalArgumentException("--export-model is only valid with export");
                    }
                    if (++i == args.length || args[i].isBlank() || args[i].startsWith("--")) {
                        throw new IllegalArgumentException("Missing value for " + arg);
                    }
                    var names = exportModel ? exportModels : models;
                    if (names.contains(args[i])) {
                        throw new IllegalArgumentException((exportModel ? "Repeated export model " : "Repeated model ") + args[i]);
                    }
                    names.add(args[i]);
                } else if (arg.equals("--model-file")) {
                    if (command != Command.SCHEMAIMPORT) {
                        throw new IllegalArgumentException(arg + " is only valid with schemaimport");
                    }
                    if (++i == args.length || args[i].isBlank() || args[i].startsWith("--")) {
                        throw new IllegalArgumentException("Missing value for " + arg);
                    }
                    var source = Path.of(args[i]).toAbsolutePath().normalize();
                    if (modelFiles.contains(source)) throw new IllegalArgumentException("Repeated model file " + source);
                    modelFiles.add(source);
                } else if (arg.equals("--dataset") || arg.equals("--basket") || arg.equals("--topic")) {
                    if (!arg.equals("--dataset") && command != Command.EXPORT && command != Command.IMPORT
                            && command != Command.UPDATE) {
                        throw new IllegalArgumentException(arg + " is only valid with export, import or update");
                    }
                    if (++i == args.length || args[i].isBlank() || args[i].startsWith("--")) {
                        throw new IllegalArgumentException("Missing value for " + arg);
                    }
                    if (arg.equals("--dataset") && command != Command.EXPORT && !datasets.isEmpty()) {
                        throw new IllegalArgumentException("Repeated option --dataset");
                    }
                    var selection = switch (arg) {
                        case "--dataset" -> datasets;
                        case "--basket" -> baskets;
                        default -> topics;
                    };
                    if (selection.contains(args[i])) throw new IllegalArgumentException("Repeated " + arg + " value " + args[i]);
                    selection.add(args[i]);
                } else if (arg.startsWith("--")) {
                    if (!NAMES.contains(arg)) {
                        throw new IllegalArgumentException("Unknown option " + arg);
                    }
                    if (++i == args.length || args[i].isBlank() || args[i].startsWith("--")) {
                        throw new IllegalArgumentException("Missing value for " + arg);
                    }
                    if (flags.putIfAbsent(arg, args[i]) != null) {
                        throw new IllegalArgumentException("Repeated option " + arg);
                    }
                } else {
                    if (arg.isBlank() || (!multipleInputs && !files.isEmpty())) {
                        throw new IllegalArgumentException("Expected exactly one source or destination file");
                    }
                    files.add(new DbTransfer.InputFile(Path.of(arg).toAbsolutePath().normalize(), arg));
                }
            }
            if (command == Command.EXPORT && Query.conflicting(!datasets.isEmpty(), baskets, topics)) {
                throw new IllegalArgumentException("Choose one of --dataset, --basket or --topic");
            }
            var file = files.isEmpty() ? null : files.getFirst().path();
            var execution = ExecutionOptions.DEFAULT;
            boolean validate = flags.containsKey("--config");
            if (validate) {
                if (command == Command.SCHEMAIMPORT || command == Command.DELETE || rawScalarText) {
                    throw new IllegalArgumentException("--config requires a typed data transfer");
                }
                var config = ValidatorConfig.load(Path.of(flags.get("--config")), models, token);
                if (models.isEmpty()) models.addAll(config.values("models"));
                var policy = new ValidationPolicy(false, false, false, List.of(), Optional.of(config));
                execution = new ExecutionOptions(List.of(), List.of(), 0, 1, policy, new JobOutputs());
            }
            if (command == Command.SCHEMAIMPORT) {
                if (file == null || file.getParent() == null || models.isEmpty()) {
                    throw new IllegalArgumentException("An .ili path and --model are required");
                }
                if (!datasets.isEmpty()) throw new IllegalArgumentException("--dataset is not valid with schemaimport");
                if (modelFiles.contains(file)) throw new IllegalArgumentException("Repeated model file " + file);
            } else if (command == Command.DELETE) {
                if (file != null || models.isEmpty() || datasets.isEmpty()) {
                    throw new IllegalArgumentException("delete requires --model and --dataset without a file");
                }
            } else if (file == null || files.stream().anyMatch(input -> input.path().getParent() == null) || models.isEmpty()) {
                throw new IllegalArgumentException("An XTF path and --model are required");
            } else if ((command == Command.UPDATE || command == Command.REPLACE) && datasets.isEmpty()) {
                throw new IllegalArgumentException("update and replace require --dataset");
            }
            String gpkgPath = flags.get("--gpkg");
            String fileGdbPath = flags.get("--filegdb");
            if (gpkgPath != null && fileGdbPath != null) {
                throw new IllegalArgumentException("Choose a single database with --gpkg, --filegdb or --pg-url");
            }
            String pgUrl = flags.get("--pg-url");
            String schema = flags.get("--schema");
            String user = flags.get("--user");
            Path gpkg = gpkgPath == null ? null : Path.of(gpkgPath).toAbsolutePath().normalize();
            Path database = fileGdbPath == null ? gpkg : Path.of(fileGdbPath).toAbsolutePath().normalize();
            if (database != null) {
                if (pgUrl != null || schema != null || user != null) {
                    throw new IllegalArgumentException("Choose a single database with --gpkg, --filegdb or --pg-url");
                }
            } else if (pgUrl == null || !pgUrl.startsWith("jdbc:postgresql:") || schema == null || user == null) {
                throw new IllegalArgumentException("PostgreSQL needs a JDBC PostgreSQL URL, --schema and --user");
            }
            String epsg = flags.get("--default-epsg");
            if (epsg != null && command != Command.SCHEMAIMPORT) {
                throw new IllegalArgumentException("--default-epsg is only valid with schemaimport");
            }
            int defaultEpsg = epsg == null ? Ili2dbLayout.LV95 : Ili2dbLayout.parseEpsgCode(epsg, "--default-epsg");
            boolean oneGeometryPerTable = schemaFlags.contains("--one-geom-per-table");
            if (oneGeometryPerTable && gpkg != null) {
                throw new IllegalArgumentException("--one-geom-per-table is only valid with PostgreSQL");
            }
            boolean multipleGeoPackageGeometries = schemaFlags.contains("--gpkg-multi-geom-per-table");
            if (multipleGeoPackageGeometries && gpkg == null) {
                throw new IllegalArgumentException("--gpkg-multi-geom-per-table is only valid with GeoPackage");
            }
            boolean multiSrs = schemaFlags.contains("--multi-srs");
            String alternateSrsModel = flags.get("--alt-srs-model");
            if (alternateSrsModel != null && (command != Command.SCHEMAIMPORT || !multiSrs)) {
                throw new IllegalArgumentException("--alt-srs-model requires schemaimport --multi-srs");
            }
            if (alternateSrsModel != null && models.size() != 1) {
                throw new IllegalArgumentException("--alt-srs-model requires one --model");
            }
            boolean addModels = schemaFlags.contains("--add-models");
            if (!addModels && schemaOptions.contains(Ili2dbLayout.SchemaOption.IMPORT_TABS)
                    && !schemaOptions.contains(Ili2dbLayout.SchemaOption.BASKET_COLUMN)) {
                throw new IllegalArgumentException("--create-import-tabs requires --create-basket-col");
            }
            if (addModels && alternateSrsModel != null) {
                throw new IllegalArgumentException("--add-models uses the existing schema's CRS settings");
            }
            String inheritanceOption = flags.get("--inheritance");
            if (inheritanceOption != null && (command != Command.SCHEMAIMPORT || addModels)) {
                throw new IllegalArgumentException("--inheritance requires creation of a new schema");
            }
            var inheritance = switch (inheritanceOption) {
                case null -> DbInheritance.Profile.NEW_CLASS;
                case "smart1" -> DbInheritance.Profile.SMART1;
                case "smart2" -> DbInheritance.Profile.SMART2;
                default -> throw new IllegalArgumentException("Expected --inheritance smart1 or smart2");
            };
            boolean sqlNotNull = schemaFlags.contains("--sql-not-null");
            if (sqlNotNull && addModels) {
                throw new IllegalArgumentException("--sql-not-null requires creation of a new schema");
            }
            if (!transformations.isEmpty() && (addModels || inheritance == DbInheritance.Profile.SMART1)) {
                throw new IllegalArgumentException(TRANSFORMATIONS.entrySet().stream().filter(e -> transformations.contains(e.getValue()))
                        .map(Map.Entry::getKey).sorted().findFirst().orElseThrow()
                        + " requires a new schema with newClass or Smart2 inheritance");
            }
            if (transformations.contains(Ili2dbLayout.AttributeTransformation.JSON_STRUCTURE)
                    && inheritance != DbInheritance.Profile.NEW_CLASS) {
                throw new IllegalArgumentException("--coalesce-json requires a new schema with newClass inheritance");
            }
            boolean strokeArcs = schemaFlags.contains("--stroke-arcs");
            if (strokeArcs && (addModels || inheritance == DbInheritance.Profile.SMART1)) {
                throw new IllegalArgumentException("--stroke-arcs requires a new schema with newClass or Smart2 inheritance");
            }
            if (addModels && schemaFlags.stream().anyMatch(ENUM_OPTIONS::contains)) {
                throw new IllegalArgumentException("--add-models uses the existing schema's enumeration settings");
            }
            var enumLookup = DbEnumOptions.Lookup.NONE;
            for (var mode : DbEnumOptions.Lookup.values()) {
                if (mode.option == null || !schemaFlags.contains(mode.option)) continue;
                if (enumLookup != DbEnumOptions.Lookup.NONE) {
                    throw new IllegalArgumentException("Choose one enumeration lookup table option");
                }
                enumLookup = mode;
            }
            var enumOptions = new DbEnumOptions(schemaFlags.contains("--create-enum-col-as-itf-code"),
                    schemaFlags.contains("--create-enum-txt-col"), schemaFlags.contains("--beautify-enum-disp-name"),
                    enumLookup);
            var srsModels = Optional.ofNullable(alternateSrsModel).map(value -> DbCrsPair.Models.parse(value, models.getFirst()));
            String backend = fileGdbPath != null ? "filegdb" : gpkg == null ? "postgis" : "gpkg";
            var target = BackendRegistry.STANDARD.bind(backend,
                    new BackendRegistry.ConnectionOptions(database, pgUrl, schema, user));
            var dataset = datasets.isEmpty() ? null : datasets.getFirst();
            DatabaseCommand operation = switch (command) {
                case EXPORT -> new ExportData(new Query(datasets, baskets, topics, exportModels, IdPolicy.NATIVE, validate, null, null), file);
                case DELETE -> new DeleteDataset(dataset);
                case SCHEMAIMPORT -> {
                    var schemaOptionsForPlan = new Schema(file, modelFiles, schemaFlags.contains("--create-geom-index"),
                            oneGeometryPerTable || (database != null && !multipleGeoPackageGeometries), defaultEpsg, multiSrs, schemaOptions, SchemaPlan.SequenceBounds.DEFAULT);
                    yield addModels ? new ExtendSchema(schemaOptionsForPlan, epsg != null,
                            oneGeometryPerTable || multipleGeoPackageGeometries)
                            : new CreateSchema(schemaOptionsForPlan, srsModels, inheritance, transformations, strokeArcs, enumOptions, sqlNotNull ? Nullability.STRICT : Nullability.NULLABLE, SqlNames.Options.DEFAULT, List.of(),
                                    DbMapping.CrsDefaults.parse(defaultEpsg, null), Set.of());
                }
                case IMPORT, REPLACE, UPDATE -> {
                    var delivery = new Delivery(files, new ImportSession.InputSelection(Set.copyOf(baskets), Set.copyOf(topics)),
                            rawScalarText, true, true, validate, false);
                    if (command == Command.UPDATE) yield new UpdateBaskets(dataset, delivery);
                    if (command == Command.REPLACE) yield new ReplaceDataset(dataset, delivery);
                    yield new ImportData(dataset, delivery);
                }
            };
            return new Request(Profile.NATIVE, List.of(args), target, models, Origin.COMMAND_LINE, operation, execution);
        }
    }

    static Request resolve(String... args) { return NativeOptions.parse(args, CancellationToken.none()); }
}
