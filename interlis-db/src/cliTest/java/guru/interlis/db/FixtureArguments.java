package guru.interlis.db;

import java.util.*;

/** Explicit product spelling of the reference fixtures. No dependency on the product parser. */
final class FixtureArguments {
    private FixtureArguments() { }

    static int run(String backend, String[] fixture, java.io.PrintWriter log, guru.interlis.execution.CancellationToken token) {
        var call = product(backend, List.of(fixture));
        return Main.run(backend, call.args().toArray(String[]::new), log, log, call.password(), token);
    }

    static DatabaseCommand.Request resolve(String backend, String... fixture) throws java.io.IOException {
        var call = product(backend, List.of(fixture));
        return request(backend, call.args().toArray(String[]::new));
    }

    static DatabaseCommand.Request request(String backend, String... args) throws java.io.IOException {
        try (var resolved = CommandResolver.resolve(CommandLineParser.parse(backend, args), null,
                guru.interlis.execution.CancellationToken.none())) {
            return resolved.request();
        }
    }

    record Invocation(List<String> args, String password) {
        @Override public String toString() { return args.getFirst(); }
    }

    static Invocation product(String backend, List<String> fixture) {
        if (fixture.equals(List.of("help", "schemaimport"))) return new Invocation(fixture, null);
        String action = fixture.stream().filter(a -> Set.of("--schemaimport", "--import", "--export", "--update",
                "--replace", "--validate", "--delete", "--exportMetaConfig", "--version", "--help").contains(a))
                .findFirst().orElse("--unknown").substring(2);
        if (Set.of("help", "version", "unknown").contains(action)) return new Invocation(List.of(action), null);
        boolean profile = action.equals("exportMetaConfig");
        var args = new ArrayList<>(List.of(profile ? "export-job-profile" : action));
        String password = null;
        var selections = new HashSet<List<String>>();
        for (int i = 0; i < fixture.size(); i++) {
            String arg = fixture.get(i);
            if (arg.equals("--" + action)) continue;
            if (action.equals("validate") && arg.equals("--disableValidation=false")) continue;
            // The original accepts redundant switches. CLI 2 spells only their effective meaning.
            if (action.equals("export") && Set.of("--importTid", "--importBid", "--createTidCol", "--createBasketCol").contains(arg)
                    || action.equals("import") && arg.equals("--exportTid")
                    || arg.equals("--disableAreaValidation") && fixture.contains("--disableValidation")) continue;
            if (action.equals("import") && !fixture.contains("--doSchemaImport")
                    && Set.of("--createTidCol", "--createBasketCol").contains(arg)) continue;
            if (action.equals("schemaimport")) {
                if (Set.of("--importTid", "--importBid", "--disableValidation").contains(arg)) continue;
                if (arg.equals("--dataset")) { i++; continue; }
            }
            if (arg.equals("--dbpwd")) { password = fixture.get(++i); continue; }
            if (!arg.startsWith("--")) {
                if (action.equals("export")) args.add("--output");
                args.addAll(List.of(arg.split(";", -1)));
                continue;
            }
            String key = arg.split("=", 2)[0];
            // In the reference a reset discards only transformations enabled before it.
            if (i < fixture.lastIndexOf("--noSmartMapping") && Set.of("--coalesceCatalogueRef", "--coalesceMultiSurface",
                    "--coalesceMultiLine", "--coalesceMultiPoint", "--coalesceArray", "--coalesceJson", "--expandStruct",
                    "--expandMultilingual", "--expandLocalised", "--smart1Inheritance", "--smart2Inheritance").contains(key)) continue;
            if (Set.of("--ver4-noSchemaImport", "--doSchemaImport").contains(key)
                    && i < Math.max(fixture.lastIndexOf("--ver4-noSchemaImport"), fixture.lastIndexOf("--doSchemaImport"))) continue;
            String option = switch (key) {
                case "--metaConfig" -> profile ? "--output" : "--job-profile";
                case "--dbfile" -> "--db-file";
                case "--dbhost" -> "--db-host";
                case "--dbport" -> "--db-port";
                case "--dbdatabase" -> "--db-name";
                case "--dbusr" -> "--db-user";
                case "--dbschema" -> "--db-schema";
                case "--dbparams" -> "--db-params";
                case "--modeldir" -> "--repository";
                case "--models" -> "--model";
                case "--dataset" -> "--dataset";
                case "--baskets" -> "--basket";
                case "--topics" -> "--topic";
                case "--exportModels" -> "--export-model";
                case "--exportCrsModels" -> "--export-crs-model";
                case "--attachmentsPath" -> "--attachments-path";
                case "--proxy" -> "--proxy";
                case "--proxyPort" -> "--proxy-port";
                case "--t_id_Name" -> "--id-column";
                case "--idSeqMin" -> "--id-seq-min";
                case "--idSeqMax" -> "--id-seq-max";
                case "--nameLang" -> "--name-language";
                case "--maxNameLength" -> "--max-name-length";
                case "--iliMetaAttrs" -> "--ili-meta-attrs";
                case "--defaultSrsAuth" -> "--default-srs-auth";
                case "--defaultSrsCode" -> "--default-epsg";
                case "--modelSrsCode" -> "--model-epsg";
                case "--domains" -> "--domain";
                case "--altSrsModel" -> "--alt-srs-model";
                case "--validConfig" -> "--config";
                case "--preScript" -> "--pre-script";
                case "--postScript" -> "--post-script";
                case "--createscript" -> "--create-script";
                case "--dropscript" -> "--drop-script";
                case "--log" -> "--log";
                case "--xtflog" -> "--xtflog";
                case "--exportFetchSize" -> "--export-fetch-size";
                case "--importBatchSize" -> "--import-batch-size";
                default -> null;
            };
            if (option != null) {
                String value = fixture.get(++i);
                if (key.equals("--modeldir") && i < fixture.lastIndexOf(key)) continue;
                var split = switch (key) {
                    case "--models", "--modeldir", "--baskets", "--topics", "--exportModels", "--exportCrsModels",
                            "--altSrsModel", "--modelSrsCode", "--nameLang" -> ";";
                    case "--dataset" -> action.equals("export") ? ";" : null;
                    case "--domains" -> " ";
                    default -> null;
                };
                for (String item : split == null ? new String[]{value} : value.split(split, -1)) {
                    if (Set.of("--model", "--repository", "--dataset").contains(option)
                            && !selections.add(List.of(option, item))) continue;
                    args.add(option);
                    args.add(item);
                }
                continue;
            }
            String flag = switch (key) {
                case "--doSchemaImport" -> "--with-schema";
                case "--deleteData" -> "--clear-data";
                case "--gpkgMultiGeomPerTable" -> "--gpkg-multi-geom-per-table";
                case "--oneGeomPerTable" -> "--one-geom-per-table";
                case "--setupPgExt" -> "--setup-pg-extensions";
                case "--createBasketCol" -> "--create-basket-col";
                case "--createTidCol" -> "--create-tid-col";
                case "--importTid" -> "--import-tid";
                case "--importBid" -> "--import-bid";
                case "--exportTid" -> "--export-id transfer";
                case "--createDatasetCol" -> "--create-dataset-col";
                case "--createStdCols" -> "--create-std-cols";
                case "--createImportTabs" -> "--create-import-tabs";
                case "--noSmartMapping" -> "--mapping none";
                case "--smart1Inheritance" -> "--inheritance smart1";
                case "--smart2Inheritance" -> "--inheritance smart2";
                case "--coalesceCatalogueRef" -> "--coalesce-catalogue-ref";
                case "--coalesceMultiSurface" -> "--coalesce-multi-surface";
                case "--coalesceMultiLine" -> "--coalesce-multi-line";
                case "--coalesceMultiPoint" -> "--coalesce-multi-point";
                case "--coalesceArray" -> "--coalesce-array";
                case "--coalesceJson" -> "--coalesce-json";
                case "--expandStruct" -> "--expand-struct";
                case "--expandMultilingual" -> "--expand-multilingual";
                case "--expandLocalised" -> "--expand-localised";
                case "--disableNameOptimization" -> "--disable-name-optimization";
                case "--nameByTopic" -> "--name-by-topic";
                case "--sqlEnableNull" -> "--sql-nullability nullable";
                case "--sqlColsAsText" -> "--sql-cols-as-text";
                case "--sqlExtRefCols" -> "--sql-ext-ref-cols";
                case "--createFk" -> "--create-fk";
                case "--createFkIdx" -> "--create-fk-idx";
                case "--createGeomIdx" -> "--create-geom-index";
                case "--createTypeDiscriminator" -> "--create-type-discriminator";
                case "--createTypeConstraint" -> "--create-type-constraint";
                case "--createUnique" -> "--create-unique";
                case "--createNumChecks" -> "--create-num-checks";
                case "--createTextChecks" -> "--create-text-checks";
                case "--createDateTimeChecks" -> "--create-date-time-checks";
                case "--createMandatoryChecks" -> "--create-mandatory-checks";
                case "--createMetaInfo" -> "--create-meta-info";
                case "--createNlsTab" -> "--create-nls-tab";
                case "--createSingleEnumTab" -> "--enum-tables single";
                case "--createEnumTabs" -> "--enum-tables per-definition";
                case "--createEnumTabsWithId" -> "--enum-tables with-id";
                case "--createEnumTxtCol" -> "--create-enum-txt-col";
                case "--createEnumColAsItfCode" -> "--create-enum-col-as-itf-code";
                case "--beautifyEnumDispName" -> "--beautify-enum-disp-name";
                case "--multiSrs" -> "--multi-srs";
                case "--strokeArcs" -> "--stroke-arcs";
                case "--disableRounding" -> "--disable-rounding";
                case "--disableValidation" -> "--disable-validation";
                case "--disableAreaValidation" -> "--disable-area-validation";
                case "--forceTypeValidation" -> "--force-type-validation";
                case "--skipGeometryErrors" -> "--skip-geometry-errors";
                case "--skipPolygonBuildingErrors" -> "--skip-geometry-errors";
                case "--logtime" -> "--log-time";
                case "--verbose" -> "--verbose";
                case "--trace" -> "--trace";
                case "--disableGeometryFields" -> "--disable-geometry-fields";
                case "--ver4-noSchemaImport" -> "--with-schema=false";
                case "--ver4-translation", "--skipReferenceErrors", "--disableBoundaryRecoding" -> null;
                default -> arg;
            };
            if (flag == null || action.equals("schemaimport") && flag.equals("--clear-data")) continue;
            if (arg.endsWith("=false")) {
                flag = switch (key) {
                    case "--noSmartMapping" -> "--mapping smart";
                    case "--sqlEnableNull" -> "--sql-nullability model";
                    case "--exportTid" -> "--export-id row";
                    default -> flag + "=false";
                };
            }
            args.addAll(List.of(flag.split(" ")));
        }
        return new Invocation(List.copyOf(args), password);
    }
}
