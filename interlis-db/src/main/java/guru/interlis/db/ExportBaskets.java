package guru.interlis.db;

import guru.interlis.execution.CancellationToken;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;

import static guru.interlis.db.Ili2dbLayout.BASKET;
import static guru.interlis.db.Ili2dbLayout.T_ILI_TID;

/** Reusable SQL selection shared by row cursors and reference checks. */
record ExportBaskets(String condition, List<?> parameters) {
    static final ExportBaskets UNPARTITIONED = new ExportBaskets("", List.of());

    static ExportBaskets byValues(String column, List<?> values) {
        return new ExportBaskets(column + " IN (" + String.join(", ", Collections.nCopies(values.size(), "?")) + ")", values);
    }

    static ExportBaskets byDatasets(Database db, List<String> datasets, CancellationToken token) throws SQLException {
        var datasetIds = new ArrayList<Long>();
        for (String dataset : datasets) {
            token.throwIfCancellationRequested();
            datasetIds.add(DbDatasetWrite.findDataset(db, dataset)
                    .orElseThrow(() -> new DbException("Dataset does not exist: " + dataset)));
        }
        return ExportBaskets.byValues("dataset", datasetIds);
    }

    /** Never let precedence silently include a basket excluded by another explicit filter. */
    static void checkScope(Database db, DatabaseCommand.Query query, CancellationToken token) throws SQLException {
        var selection = query.datasets().isEmpty() ? byValues(T_ILI_TID, query.baskets())
                : byDatasets(db, query.datasets(), token);
        var bids = new HashSet<>(query.baskets());
        var topics = new HashSet<>(query.topics());
        var missingBids = new HashSet<>(bids);
        var missingTopics = new HashSet<>(topics);
        try (var statement = selection.prepare(db, "SELECT " + T_ILI_TID + ", topic FROM export_baskets");
             var rows = statement.executeQuery()) {
            while (rows.next()) {
                token.throwIfCancellationRequested();
                if (!bids.isEmpty() && !bids.contains(rows.getString(1))
                        || !topics.isEmpty() && !topics.contains(rows.getString(2))) {
                    throw new DbException("Conflicting filters would widen the export");
                }
                missingBids.remove(rows.getString(1));
                missingTopics.remove(rows.getString(2));
            }
        }
        if (!missingBids.isEmpty() || !missingTopics.isEmpty()) {
            throw new DbException("Requested baskets or topics missing from the export selection");
        }
    }

    static ExportBaskets byModels(List<String> models) {
        var parameters = new ArrayList<String>();
        for (String model : models) {
            String prefix = model + ".";
            parameters.add(prefix);
            parameters.add(prefix);
        }
        return new ExportBaskets(String.join(" OR ",
                Collections.nCopies(models.size(), "substr(topic, 1, length(?)) = ?")), parameters);
    }

    PreparedStatement prepare(Database db, String sql, Object... values) throws SQLException {
        String prefix = condition.isEmpty() ? "" : "WITH export_baskets AS (SELECT "
                + db.rowId() + ", topic, " + T_ILI_TID + ", domains FROM " + db.technicalTable(BASKET)
                + " WHERE " + condition + ") ";
        var statement = db.connection().prepareStatement(prefix + sql);
        try {
            int index = 1;
            for (var parameter : parameters) statement.setObject(index++, parameter);
            for (var value : values) statement.setObject(index++, value);
            return statement;
        } catch (SQLException error) {
            try {
                statement.close();
            } catch (SQLException closeError) {
                error.addSuppressed(closeError);
            }
            throw error;
        }
    }
}
