package guru.interlis.db;

import static guru.interlis.db.Database.quote;
import static guru.interlis.db.Ili2dbLayout.*;

import guru.interlis.execution.CancellationToken;

import java.sql.*;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Deferred checks scoped to the FileGDB adapter. The catalog contains names, never executable SQL.
 */
final class FileGdbIntegrity {
    static final String TABLE = "T_ILI2DB_FGDB_RULES";

    private FileGdbIntegrity() {}

    private record Rule(
            String kind,
            String source,
            List<String> columns,
            String target,
            String discriminator,
            List<String> values) {
        Rule(
                String kind,
                String source,
                List<String> columns,
                String target,
                String discriminator) {
            this(kind, source, columns, target, discriminator, List.of());
        }

        static Rule field(String kind, String source, String column, List<String> values) {
            return new Rule(kind, source, List.of(column), null, null, values);
        }

        static Rule unique(String table, List<String> columns) {
            return new Rule("unique", table, columns, null, null);
        }
    }

    static void store(Database db, SchemaPlan plan, boolean initial, CancellationToken token)
            throws SQLException {
        String id = plan.names().rowId();
        var rules = new LinkedHashSet<Rule>();
        if (initial) {
            rules.add(Rule.unique(BASKET, List.of(id)));
            rules.add(Rule.unique(DATASET, List.of(id)));
            rules.add(Rule.unique(DATASET, List.of("datasetName")));
            rules.add(Rule.unique(ATTRNAME, List.of("ColOwner", "SqlName")));
            rules.add(Rule.unique(MODEL, List.of("modelName", "iliversion")));
            rules.add(Rule.unique(CLASSNAME, List.of("IliName")));
            rules.add(Rule.unique(SETTINGS, List.of("tag")));
            if (plan.schemaOptions().contains(SchemaOption.IMPORT_TABS)) {
                rules.add(Rule.unique(IMPORT_RUN, List.of(id)));
                rules.add(Rule.unique(IMPORT_BASKET, List.of(id)));
            }
        }
        for (var table : plan.addedStorageTables()) {
            rules.add(Rule.unique(table, List.of(id)));
            var checks = plan.columnChecks().get(table);
            if (checks == null) continue;
            for (var n : checks.numbers())
                rules.add(
                        Rule.field("number", table, n.column(), List.of(n.minimum(), n.maximum())));
            for (var t : checks.times())
                rules.add(
                        Rule.field(
                                t.sqlType(), table, t.column(), List.of(t.minimum(), t.maximum())));
            for (var t : checks.texts())
                rules.add(
                        Rule.field(
                                t.normalized() ? "normalized" : "text",
                                table,
                                t.column(),
                                List.of()));
        }
        for (var table : plan.addedTables()) {
            if (table.hasDiscriminator()
                    && plan.schemaOptions().contains(SchemaOption.TYPE_CONSTRAINT)) {
                var types = plan.discriminatorTypes(table);
                if (!types.isEmpty())
                    rules.add(Rule.field("type", table.name(), TYPE_COLUMN, types));
            }
            for (var key : plan.uniqueKeys().getOrDefault(table.name(), List.of())) {
                rules.add(Rule.unique(table.name(), key));
            }
            for (var check : plan.columnChecks().get(table.name()).mandatoryReferences()) {
                rules.add(
                        new Rule(
                                "required",
                                table.name(),
                                List.copyOf(check.columns()),
                                null,
                                check.discriminator().orElse(null)));
            }
        }
        if (plan.schemaOptions().contains(SchemaOption.FOREIGN_KEY)) {
            for (var key : plan.foreignKeys(initial)) {
                rules.add(
                        new Rule(
                                "reference",
                                key.table(),
                                List.of(key.column(), id),
                                key.target(),
                                null));
            }
            for (var table : plan.addedTables()) {
                for (String owner : plan.linkOwnerColumns(table))
                    rules.add(Rule.unique(table.name(), List.of(owner)));
            }
        }
        try (var insert =
                db.connection()
                        .prepareStatement(
                                "INSERT INTO "
                                        + db.table(TABLE)
                                        + " (rule_kind,source_table,key_columns,target_table,discriminator,rule_values)"
                                        + " VALUES(?,?,?,?,?,?)")) {
            for (var rule : rules) {
                token.throwIfCancellationRequested();
                insert.setString(1, rule.kind());
                insert.setString(2, rule.source());
                insert.setString(3, String.join(",", rule.columns()));
                insert.setString(4, rule.target());
                insert.setString(5, rule.discriminator());
                // Bounds and physical type names cannot contain a newline.
                insert.setString(
                        6, rule.values().isEmpty() ? null : String.join("\n", rule.values()));
                insert.addBatch();
            }
            insert.executeBatch();
        }
    }

    static void validate(Connection c) throws SQLException {
        try (var sql = c.createStatement();
                var rows =
                        sql.executeQuery(
                                "SELECT rule_kind,source_table,"
                                        + "key_columns,target_table,discriminator,rule_values FROM "
                                        + quote(TABLE))) {
            while (rows.next()) {
                var columns =
                        Arrays.stream(rows.getString(3).split(",", -1))
                                .map(Database::quote)
                                .toList();
                String from = "SELECT 1 FROM " + quote(rows.getString(2));
                String discriminator = rows.getString(5);
                String field = columns.getFirst();
                String kind = rows.getString(1);
                var values =
                        rows.getString(6) == null
                                ? List.<String>of()
                                : List.of(rows.getString(6).split("\n", -1));
                String query =
                        switch (kind) {
                            case "number" ->
                                    from
                                            + " WHERE CAST("
                                            + field
                                            + " AS DECFLOAT) NOT BETWEEN ? AND ?";
                            case "TIME", "DATE", "TIMESTAMP" ->
                                    from + " WHERE " + field + " NOT BETWEEN ? AND ?";
                            case "type" ->
                                    from
                                            + " WHERE "
                                            + field
                                            + " NOT IN ("
                                            + String.join(
                                                    ",", Collections.nCopies(values.size(), "?"))
                                            + ")";
                            case "text", "normalized" ->
                                    from
                                            + " WHERE length(trim("
                                            + field
                                            + "))=0"
                                            + (kind.equals("normalized")
                                                    ? " OR position(char(10) IN "
                                                            + field
                                                            + ")>0 OR position(char(13) IN "
                                                            + field
                                                            + ")>0 OR position(char(9) IN "
                                                            + field
                                                            + ")>0"
                                                    : "");
                            case "unique" ->
                                    from
                                            + " WHERE "
                                            + columns.stream()
                                                    .map(k -> k + " IS NOT NULL")
                                                    .collect(Collectors.joining(" AND "))
                                            + " GROUP BY "
                                            + String.join(",", columns)
                                            + " HAVING COUNT(*) > 1";
                            case "required" ->
                                    from
                                            + " WHERE "
                                            + (discriminator == null ? "" : "T_Type = ? AND ")
                                            + columns.stream()
                                                    .map(k -> k + " IS NULL")
                                                    .collect(Collectors.joining(" AND "));
                            case "reference" ->
                                    from
                                            + " src LEFT JOIN "
                                            + quote(rows.getString(4))
                                            + " dst ON src."
                                            + columns.getFirst()
                                            + " = dst."
                                            + columns.getLast()
                                            + " WHERE src."
                                            + columns.getFirst()
                                            + " IS NOT NULL AND dst."
                                            + columns.getLast()
                                            + " IS NULL";
                            default -> throw new DbException("Unrecognized FileGDB integrity rule");
                        };
                try (var check = c.prepareStatement(query + " LIMIT 1")) {
                    if (discriminator != null) check.setString(1, discriminator);
                    for (int i = 0; i < values.size(); i++) {
                        String value = values.get(i);
                        switch (kind) {
                            case "number" ->
                                    check.setBigDecimal(i + 1, new java.math.BigDecimal(value));
                            case "TIME" -> check.setObject(i + 1, java.time.LocalTime.parse(value));
                            case "DATE" -> check.setObject(i + 1, java.time.LocalDate.parse(value));
                            case "TIMESTAMP" ->
                                    check.setObject(i + 1, java.time.LocalDateTime.parse(value));
                            case "type" -> check.setString(i + 1, value);
                            default ->
                                    throw new DbException("Invalid FileGDB constraint arguments");
                        }
                    }
                    try (var result = check.executeQuery()) {
                        if (result.next())
                            throw new DbException(
                                    "Broken FileGDB "
                                            + rows.getString(1)
                                            + " constraint on "
                                            + rows.getString(2)
                                            + "."
                                            + rows.getString(3));
                    }
                }
            }
        }
    }
}
