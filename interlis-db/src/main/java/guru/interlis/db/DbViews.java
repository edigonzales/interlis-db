package guru.interlis.db;

import guru.interlis.model.SymbolRef;
import guru.interlis.model.TopicSymbol;
import guru.interlis.model.ViewSymbol;
import guru.interlis.transfer.TransferPlan;

import java.util.LinkedHashMap;
import java.util.Map;

/** ili2db reserves a name and a strategy for topic views without materializing application rows. */
final class DbViews {
    private DbViews() { }

    static Map<String, String> declarations(TransferPlan plan, SqlNames allocator) {
        var result = new LinkedHashMap<String, String>();
        for (var topic : plan.topics()) {
            var symbol = (TopicSymbol) plan.symbol(topic.symbol()).known().orElseThrow();
            for (var id : symbol.members()) {
                var member = plan.symbol(new SymbolRef(plan.snapshotId(), id)).known().orElseThrow();
                if (!(member instanceof ViewSymbol view) || plan.object(new SymbolRef(plan.snapshotId(), id)).isPresent()) continue;
                String name = view.name().value();
                String path = topic.name().declared() + "." + name;
                if (!allocator.hasClass(path)) {
                    result.put(path, allocator.table(allocator.local(plan.model(topic.model()).orElseThrow().name().declared()),
                            allocator.local(topic.name().declared()), allocator.local(path, name)));
                }
            }
        }
        return Map.copyOf(result);
    }
}
