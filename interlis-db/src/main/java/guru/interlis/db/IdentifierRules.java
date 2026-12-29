package guru.interlis.db;

import java.util.Set;

/** Stored spelling, catalog comparison and vendor-specific reserved relations. */
record IdentifierRules(boolean foldUnquoted, boolean caseInsensitive, int maxLength,
                       Set<String> reserved, String reservedPrefix, String limitDescription) {
    IdentifierRules {
        reserved = Set.copyOf(reserved);
    }

    String stored(String name) { return foldUnquoted ? Ili2dbLayout.foldedName(name) : name; }
    String key(String name) { return caseInsensitive ? Ili2dbLayout.foldedName(name) : name; }

    String comparison(String field) { return caseInsensitive ? "lower(" + field + ")" : field; }

    boolean reservedTable(String name) {
        return Ili2dbLayout.reservedTable(name) || reserved.contains(name)
                || (!reservedPrefix.isEmpty() && name.startsWith(reservedPrefix));
    }
}
