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
import java.nio.file.Path;
import java.util.*;

/** Local validator configuration. DB jobs never acquire additional inputs through validator settings. */
final class ValidatorConfig {
    private ValidatorConfig() { }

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
