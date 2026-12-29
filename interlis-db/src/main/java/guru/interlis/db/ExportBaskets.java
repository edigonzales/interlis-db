package guru.interlis.db;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static guru.interlis.db.Ili2dbLayout.BASKET;
import static guru.interlis.db.Ili2dbLayout.T_ILI_TID;

/** Reusable SQL selection shared by row cursors and reference checks. */
record ExportBaskets(String condition, List<?> parameters) {
    static final ExportBaskets UNPARTITIONED = new ExportBaskets("", List.of());

    static ExportBaskets byValues(String column, List<?> values) {
        return new ExportBaskets(column + " IN (" + String.join(", ", Collections.nCopies(values.size(), "?")) + ")", values);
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
