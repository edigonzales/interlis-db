package guru.interlis.db;

import guru.interlis.db.DbMapping.Column;

import java.sql.Connection;
import java.sql.SQLException;

/** WKB is always accompanied by the catalog-verified SRID on write. */
final class PostgisGeometry extends GeometryStorage {
    private final Connection connection;
    private final String schema;
    private final String namespace;

    PostgisGeometry(Connection connection, String schema, String namespace) {
        super(false, true, Database.qualified(namespace, "st_geomfromwkb") + "(?, ?)");
        this.connection = connection;
        this.schema = schema;
        this.namespace = namespace;
    }

    private String postgisObject(String name) { return Database.qualified(namespace, name); }

    @Override String geometryProjection(String field, Column column) {
        // Read one byte past the limit so the codec can reject oversized values.
        return "pg_catalog.substr(" + postgisObject("st_asbinary") + "(" + field + "), 1, "
                + (GeometryBinary.maxWkbSize(column.kind(), column.dimensions()) + 1) + ")";
    }

    @Override Column bindColumn(String table, Column column, boolean referenceEpsgHeader) throws SQLException {
        String sql = """
                SELECT g.srid FROM %s g JOIN %s s ON s.srid = g.srid
                WHERE g.f_table_schema = ? AND g.f_table_name = ? AND g.f_geometry_column = ?
                AND g.type = ? AND g.coord_dimension = ? AND g.srid = ?
                AND s.auth_name = 'EPSG' AND s.auth_srid = ?
                """.formatted(postgisObject("geometry_columns"), postgisObject("spatial_ref_sys"));
        try (var statement = connection.prepareStatement(sql)) {
            statement.setString(1, schema);
            statement.setString(2, table);
            statement.setString(3, column.name());
            statement.setString(4, column.geometryType());
            statement.setInt(5, column.dimensions());
            statement.setInt(6, column.epsgCode());
            statement.setInt(7, column.epsgCode());
            try (var rows = statement.executeQuery()) {
                if (rows.next()) {
                    return column.withSrsId(rows.getInt(1), false);
                }
            }
        }
        throw unsupportedGeometry(table, column);
    }
}
