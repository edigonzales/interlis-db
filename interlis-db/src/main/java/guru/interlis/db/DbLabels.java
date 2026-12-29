package guru.interlis.db;

import guru.interlis.compiler.SemanticOverlays;
import guru.interlis.execution.CancellationToken;
import guru.interlis.model.SemanticGraph;
import guru.interlis.model.Symbol;
import guru.interlis.model.SymbolRef;
import guru.interlis.transfer.TransferPlan;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** SQL aliases and user-facing labels share canonical paths but have different fallback rules. */
final class DbLabels {
    private DbLabels() { }

    record Row(String element, String language, String label, String description) { }

    static String path(SemanticGraph graph, Symbol symbol) {
        return symbol.owner().map(id -> path(graph, graph.symbol(id).orElseThrow()) + ".").orElse("")
                + symbol.name().value();
    }

    private static String original(TransferPlan plan, Symbol symbol) {
        var ref = plan.canonicalSymbol(new SymbolRef(plan.snapshotId(), symbol.id()));
        return path(plan.schema().semanticGraph(), plan.symbol(ref).known().orElseThrow());
    }

    static Map<String, String> names(TransferPlan plan, List<String> languages) {
        if (languages.isEmpty()) return Map.of();
        var graph = plan.schema().semanticGraph();
        var names = new LinkedHashMap<String, String>();
        for (var lang : languages) {
            for (var symbol : graph.declarationsInOrder()) {
                if (DbMetaInfo.dataModel(graph, symbol) && lang.equals(DbEnumText.language(plan, symbol))) {
                    names.putIfAbsent(original(plan, symbol), symbol.name().value());
                }
            }
        }
        return names;
    }

    static List<Row> entries(TransferPlan plan, CancellationToken token) {
        var graph = plan.schema().semanticGraph();
        var rows = new ArrayList<Row>();
        for (var symbol : graph.declarationsInOrder()) {
            token.throwIfCancellationRequested();
            if (!DbMetaInfo.dataModel(graph, symbol)) continue;
            String lang = DbEnumText.language(plan, symbol);
            String label = DbEnumText.displayName(symbol, lang);
            if (label == null) {
                var name = symbol.name().value();
                label = name.substring(name.lastIndexOf('.') + 1);
            }
            String text = symbol.header().documentation().text();
            rows.add(new Row(original(plan, symbol), lang, SqlNames.shorten(label, 70), text.isEmpty() ? null : text));
        }
        return List.copyOf(rows);
    }

    /** As in ili2db, inline values take precedence and unrelated sections do not select models. */
    static SemanticOverlays overlays(TransferPlan plan, List<JobConfig.Entry> metadata) {
        var graph = plan.schema().semanticGraph();
        var targets = new LinkedHashMap<String, Symbol>();
        for (var symbol : graph.declarationsInOrder()) {
            if (DbMetaInfo.dataModel(graph, symbol)) targets.put(path(graph, symbol), symbol);
        }
        var source = new SemanticOverlays.OverlaySource("iliMetaAttrs", 1);
        var additions = new ArrayList<SemanticOverlays.SemanticOverlay>();
        for (var entry : metadata) {
            var target = targets.get(entry.section());
            if (target == null || target.header().metaAttributes().values().containsKey(entry.key())) continue;
            if (entry.key().equals("CRS") || entry.key().equals("ili2db.mapping") || entry.key().equals("ili2db.oid")) {
                throw new DbException("External layout attribute is unsupported: " + entry.key());
            }
            additions.add(new SemanticOverlays.SemanticOverlay.MetaAttributeOverlay(source,
                    SemanticOverlays.Target.named(entry.section()), Map.of(entry.key(), List.of(entry.value()))));
        }
        return new SemanticOverlays(additions);
    }
}
