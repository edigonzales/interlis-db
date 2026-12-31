package guru.interlis.db;

import java.util.List;

/** Explicit arguments per tool, independent of production parsing and connection credentials. */
record ToolCall(List<String> reference, List<String> product) {
    ToolCall {
        reference = List.copyOf(reference);
        product = List.copyOf(product);
    }

    String[] arguments(boolean original) {
        return (original ? reference : product).toArray(String[]::new);
    }

    @Override public String toString() { return "ToolCall"; }
}
