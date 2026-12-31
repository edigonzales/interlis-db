package guru.interlis.db;

import guru.interlis.datasets.DatasetIndex;
import guru.interlis.execution.CancellationToken;
import guru.interlis.model.SymbolRef;
import guru.interlis.validation.RuntimeBindings;
import guru.interlis.validation.ValidationPlanner;
import guru.interlis.validation.ValidationPlanningResult;
import guru.interlis.validation.ValidationProfile;
import guru.interlis.validation.host.ConfigurationResolver;
import guru.interlis.validation.host.EffectiveValidationConfiguration;
import guru.interlis.validation.host.ModelParameters;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/** Local validator configuration. DB jobs never acquire additional inputs through validator settings. */
final class ValidatorConfig {
    private ValidatorConfig() { }

    /** Only a file beginning with an explicit ili2db rule may use the old rule syntax. */
    static List<JobConfig.Entry> legacyRules(Path source, CancellationToken token) throws IOException {
        checkSize(source);
        return JobConfig.read(source, token, ValidatorConfig::legacyRule);
    }

    private static boolean legacyRule(String section, String key) {
        if (section.equals("PARAMETER")) {
            return Set.of("multiplicity", "areaOverlapValidation", "defaultGeometryTypeValidation",
                    "allowOnlyMultiplicityReduction").contains(key);
        }
        return (key.equals("type") || key.equals("multiplicity"))
                && !section.startsWith("interlis.validator.") && !section.equals("ch.ehi.ilivalidator")
                && section.length() <= 1024 && section.matches("[A-Za-z][A-Za-z0-9_]*(?:[.][A-Za-z][A-Za-z0-9_]*){2,}+");
    }

    /** Inactive profiles only reserve local input paths. No settings or models are applied. */
    static Set<Path> inputs(Path source, CancellationToken token) throws IOException {
        var files = new LinkedHashSet<Path>();
        var pending = new ArrayDeque<Path>();
        pending.add(source);
        long bytes = 0;
        while (!pending.isEmpty()) {
            token.throwIfCancellationRequested();
            var file = pending.remove().toRealPath();
            if (!files.add(file)) continue;
            if (files.size() > 256 || (bytes += checkSize(file)) > 8_388_608) {
                throw new IOException("Validator configuration size limit");
            }
            for (var entry : JobConfig.read(file, token)) {
                boolean include = switch (entry.section()) {
                    case "CONFIGURATION" -> entry.key().equals("baseConfig") || entry.key().equals("org.interlis2.validator.config");
                    case "ch.ehi.ilivalidator" -> entry.key().equals("config");
                    default -> false;
                };
                if (!include) continue;
                var items = entry.value().replace("\\\"", "\"").split(";", -1);
                for (String item : items) {
                    token.throwIfCancellationRequested();
                    String path = items.length == 1 ? item : item.strip();
                    if (path.isBlank() || path.equals("NULL") || !path.startsWith("file:")
                            && !Path.of(path).isAbsolute() && path.matches("[A-Za-z][A-Za-z0-9+.-]*:.*")) {
                        throw new DbException("Expected a local validator configuration");
                    }
                    // The validator resolves bare includes against the declaring INI too (ReferenceResources.relativeTo).
                    pending.add(file.resolveSibling(JobConfig.relative(file, path)).normalize());
                }
            }
        }
        return files;
    }

    private static long checkSize(Path file) throws IOException {
        if (!Files.isRegularFile(file)) throw new IOException("Expected a validator configuration file: " + file);
        long size = Files.size(file);
        if (size > 1_048_576) throw new IOException("Validator configuration size limit");
        return size;
    }

    static EffectiveValidationConfiguration load(Path source, List<String> models, CancellationToken token) {
        try {
            var index = new DatasetIndex(List.of(), token);
            var resolver = new ConfigurationResolver(Path.of("."), index);
            var config = resolver.resolve(Optional.of(source.toString()), Map.of("models", models), token);
            for (String key : config.settings().keySet()) {
                if (key.startsWith("model.") || key.startsWith("message.")
                        || Set.of("models", "language", "validation", "scope", "scopeParameter", "additionalModels",
                        "allObjectsAccessible").contains(key)) continue;
                if (key.equals("separateModels") && config.values(key).equals(List.of("false"))) continue;
                throw new DbException("Unsupported validator configuration for a database job: " + key);
            }
            return config;
        } catch (IOException | IllegalArgumentException failure) {
            throw new DbException("Invalid validator configuration: " + failure.getMessage(), failure);
        }
    }

    static ValidationPlanningResult plan(DbMapping mapping, RuntimeBindings bindings, EffectiveValidationConfiguration config) {
        var transfer = mapping.plan();
        var schema = transfer.schema();
        var graph = schema.semanticGraph();
        var names = new HashMap<String, SymbolRef>();
        for (var ref : schema.models()) names.put(graph.symbol(ref.symbol()).orElseThrow().name().value(), ref);
        var primary = mapping.models().stream().map(ref -> graph.symbol(ref.symbol()).orElseThrow().name().value()).toList();
        var checks = config.validationModels(primary).stream().map(name -> {
            var ref = names.get(name);
            if (ref == null) throw new DbException("Validation model not in the compiled database schema: " + name);
            return ref;
        }).toList();
        var parameters = ModelParameters.bind(schema, bindings, List.of(), config.scope(),
                config.values("scopeParameter").stream().findFirst());
        return ValidationPlanner.plan(transfer, ValidationProfile.DATASET, parameters, mapping.models(), checks);
    }
}
