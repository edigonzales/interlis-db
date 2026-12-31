package guru.interlis.db;

import java.sql.PreparedStatement;
import java.sql.SQLException;

import static guru.interlis.db.JdbcValues.BLACKBOX_BINARY_LIMIT;
import static guru.interlis.db.JdbcValues.BLACKBOX_TEXT_LIMIT;

/** SQL expressions used by transfer, mutations and catalog reads. */
abstract class SqlDialect {
    abstract LayoutSettingsCodec.Format settings();
    String extensionObject(String name) { throw new DbException("No SQL extension namespace for " + name); }
    abstract String positionFunction();
    abstract String allocatorName();
    abstract String jsonParameter();
    abstract String jsonText(String field);
    abstract String xmlProjection(String field);
    abstract String binaryProjection(String field);
    abstract String referenceArrayJoin(String field, String target, String rowId);
    abstract String referenceArrayElement();
    abstract void fetchInPages(PreparedStatement statement) throws SQLException;

    String referenceRequests(String requests) {
        return " JOIN (WITH requested(slot, tid, bid) AS (VALUES " + requests + ") SELECT * FROM requested) req";
    }

    String limitOne() { return " LIMIT 1"; }

    String jsonProjection(String field) {
        String text = jsonText(field);
        return "CASE WHEN length(" + text + ") > " + DbJsonValue.MAX_CODE_UNITS + " THEN '' ELSE " + text + " END";
    }

    static final class FileSql extends SqlDialect {
        @Override LayoutSettingsCodec.Format settings() { return GeoPackageBackend.FORMAT; }
        @Override String positionFunction() { return "instr"; }
        @Override String allocatorName() { return Ili2dbLayout.foldedName(Ili2dbLayout.KEY_OBJECT); }
        @Override String jsonParameter() { return "?"; }
        @Override String jsonText(String field) { return field; }
        @Override void fetchInPages(PreparedStatement statement) { }
        @Override String referenceArrayElement() { return "CAST(element.value AS INTEGER)"; }
        @Override String referenceArrayJoin(String field, String target, String rowId) {
            return " JOIN json_each(" + field + ") element ON element.type = 'text'"
                    + " AND element.value = CAST(CAST(element.value AS INTEGER) AS TEXT)";
        }

        @Override String xmlProjection(String field) {
            // Slicing bytes also preserves embedded NULs for the XTF writer to diagnose.
            String bytes = "CAST(" + field + " AS BLOB)";
            int limit = BLACKBOX_TEXT_LIMIT * 3 + 1;
            return "CASE WHEN length(" + bytes + ") >= " + limit + " THEN CAST(substr(" + bytes
                    + ", 1, " + limit + ") AS TEXT) ELSE " + field + " END";
        }

        @Override String binaryProjection(String field) {
            int limit = BLACKBOX_BINARY_LIMIT + 1;
            return "CASE WHEN length(" + field + ") >= " + limit + " THEN substr(" + field
                    + ", 1, " + limit + ") ELSE " + field + " END";
        }
    }

    static final class ServerSql extends SqlDialect {
        private final String namespace;
        ServerSql(String namespace) { this.namespace = namespace; }
        @Override String extensionObject(String name) { return Database.qualified(namespace, name); }
        @Override LayoutSettingsCodec.Format settings() { return PostgisBackend.FORMAT; }
        @Override String positionFunction() { return "strpos"; }
        @Override String allocatorName() { return Ili2dbLayout.SEQUENCE; }
        @Override String jsonParameter() { return "CAST(? AS jsonb)"; }
        @Override String jsonText(String field) { return "CAST(" + field + " AS text)"; }
        @Override void fetchInPages(PreparedStatement statement) throws SQLException { statement.setFetchSize(256); }
        @Override String referenceArrayElement() { return "element.id"; }
        @Override String referenceArrayJoin(String field, String target, String rowId) { return " JOIN LATERAL unnest(" + field + ") element(id) ON TRUE"; }

        @Override String xmlProjection(String field) {
            return "substring(CAST(" + field + " AS text), 1, " + (BLACKBOX_TEXT_LIMIT + 1) + ")";
        }

        @Override String binaryProjection(String field) {
            return "substring(" + field + ", 1, " + (BLACKBOX_BINARY_LIMIT + 1) + ")";
        }
    }
}
