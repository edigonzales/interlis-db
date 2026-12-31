package guru.interlis.db;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;

/** DuckDB expressions. Spatial is loaded once when opening the database. */
final class DuckDbSql extends SqlDialect {
    @Override LayoutSettingsCodec.Format settings() { return DuckDbBackend.FORMAT; }
    @Override String positionFunction() { return "instr"; }
    @Override String allocatorName() { return Ili2dbLayout.SEQUENCE; }
    @Override String jsonParameter() { return "?"; }
    @Override String jsonText(String field) { return field; }
    @Override String xmlProjection(String field) { return "left(" + field + ", " + (JdbcValues.BLACKBOX_TEXT_LIMIT + 1) + ")"; }
    @Override String binaryProjection(String field) {
        return "CASE WHEN octet_length(" + field + ") > " + JdbcValues.BLACKBOX_BINARY_LIMIT
                + " THEN error('Oversized binary') ELSE " + field + " END";
    }
    @Override String referenceArrayJoin(String field, String target, String rowId) { throw new DbException("DuckDB arrays are unsupported"); }
    @Override String referenceArrayElement() { throw new DbException("DuckDB arrays are unsupported"); }
    @Override void fetchInPages(PreparedStatement statement) { }

    static final class Geometry extends GeometryStorage {
        private final Connection connection;
        private final String properties;

        Geometry(Connection connection, String schema) {
            super(false, false, "ST_GeomFromWKB(?)");
            this.connection = connection;
            properties = Database.qualified(schema, Ili2dbLayout.COLUMN_PROP);
        }
        @Override String geometryProjection(String field, DbMapping.Column column) { return "ST_AsWKB(" + field + ")"; }
        @Override DbMapping.Column bindColumn(String table, DbMapping.Column column, boolean referenceEpsgHeader)
                throws SQLException {
            // GEOMETRY itself carries neither a dimensionality constraint nor an SRID.
            String sql = "SELECT count(*), count(DISTINCT tag), count(*) FILTER (WHERE tag=? AND setting=?) FROM " + properties
                    + " WHERE lower(tablename)=lower(?) AND lower(columnname)=lower(?) AND subtype IS NULL"
                    + " AND tag IN (?, ?, ?)";
            try (var query = connection.prepareStatement(sql)) {
                String dimension = Ili2dbLayout.PREFIX + "coordDimension";
                query.setString(1, dimension);
                query.setString(2, Integer.toString(column.dimensions()));
                query.setString(3, table);
                query.setString(4, column.name());
                query.setString(5, Ili2dbLayout.PREFIX + Ili2dbLayout.SRID_PROPERTY);
                query.setString(6, Ili2dbLayout.PREFIX + Ili2dbLayout.GEOMETRY_TYPE_PROPERTY);
                query.setString(7, dimension);
                try (var rows = query.executeQuery()) {
                    if (!rows.next() || rows.getInt(1) != 3 || rows.getInt(2) != 3 || rows.getInt(3) != 1) {
                        throw unsupportedGeometry(table, column);
                    }
                }
            }
            return column;
        }
    }
}
