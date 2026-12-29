package guru.interlis.db;

import guru.interlis.db.DbMapping.Column;
import guru.interlis.transfer.TransferGeometry;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Geometry registration and RTree functions are scoped to this SQLite connection. */
final class GeoPackageGeometry extends GeometryStorage {
    private record GeometryColumn(String table, String name) { }
    private final Connection connection;
    private final boolean importing;
    private final Set<GeometryColumn> indexedGeometry = new HashSet<>();

    GeoPackageGeometry(Connection connection, boolean importing) {
        super(true, false, "?");
        this.connection = connection;
        this.importing = importing;
    }

    @Override byte[] encode(String table, Column column, TransferGeometry value) {
        if (!indexedGeometry.contains(new GeometryColumn(table, column.name()))) return super.encode(table, column, value);
        return GeometryBinary.encodeIndexedGeoPackage(value, column.srsId(), column.kind(), column.dimensions(),
                column.geometryEncoding());
    }

    @Override String geometryProjection(String field, Column column) {
        // Bound the bytes sent to JDBC even when a database contains a malformed geometry.
        return "CASE WHEN length(" + field + ") > " + GeometryBinary.maxGeoPackageSize(column.kind(), column.dimensions())
                + " OR typeof(" + field + ") NOT IN ('null', 'blob') THEN X'' ELSE " + field + " END";
    }

    @Override Column bindColumn(String table, Column column, boolean referenceEpsgHeader) throws SQLException {
        int srsId = geoPackageSrs(table, column);
        boolean acceptsEpsgHeader = referenceEpsgHeader && srsId != column.epsgCode()
                && unambiguousEpsgHeader(srsId, column.epsgCode());
        return column.withSrsId(srsId, acceptsEpsgHeader);
    }

    private boolean unambiguousEpsgHeader(int srsId, int epsgCode) throws SQLException {
        // ili2gpkg 5.5.2 can put the EPSG code in the header even when the catalog uses a local key.
        // The local row must be the only registration for that EPSG, and the header key must be unused.
        String sql = "SELECT srs_id FROM main.gpkg_spatial_ref_sys WHERE srs_id = ?"
                + " OR (organization = 'EPSG' AND organization_coordsys_id = ?)";
        try (var statement = connection.prepareStatement(sql)) {
            statement.setInt(1, epsgCode);
            statement.setInt(2, epsgCode);
            try (var rows = statement.executeQuery()) {
                return rows.next() && rows.getInt(1) == srsId && !rows.next();
            }
        }
    }

    private int geoPackageSrs(String table, Column column) throws SQLException {
        String sql = """
                SELECT g.srs_id FROM main.gpkg_geometry_columns g
                JOIN main.gpkg_spatial_ref_sys s ON s.srs_id = g.srs_id
                JOIN main.gpkg_contents c ON c.table_name = g.table_name
                WHERE g.table_name = ? AND g.column_name = ? AND c.data_type = 'features'
                AND g.geometry_type_name = ? AND g.z = ? AND g.m = 0
                AND s.organization = 'EPSG' AND s.organization_coordsys_id = ?
                """;
        try (var statement = connection.prepareStatement(sql)) {
            statement.setString(1, table);
            statement.setString(2, column.name());
            statement.setString(3, column.geometryType());
            statement.setInt(4, column.dimensions() - 2);
            statement.setInt(5, column.epsgCode());
            try (var rows = statement.executeQuery()) {
                if (!rows.next()) {
                    throw unsupportedGeometry(table, column);
                }
                return rows.getInt(1);
            }
        }
    }

    @Override void checkTable(String table, String rowIdColumn, List<Column> columns) throws SQLException {
        if (columns.isEmpty()) return;
        // In the ili2gpkg multi-column layout, the contents row describes the first physical geometry column.
        String sql = """
                SELECT c.srs_id = g.srs_id FROM main.gpkg_contents c
                JOIN main.gpkg_geometry_columns g ON g.table_name = c.table_name
                JOIN pragma_table_info(?) p ON p.name = g.column_name
                WHERE c.table_name = ? ORDER BY p.cid LIMIT 1
                """;
        try (var statement = connection.prepareStatement(sql)) {
            statement.setString(1, table);
            statement.setString(2, table);
            try (var rows = statement.executeQuery()) {
                if (!rows.next() || !rows.getBoolean(1)) {
                    throw new DbException("GeoPackage contents SRS differs from the first geometry column in " + table);
                }
            }
        }
        if (!importing) return;
        var indexed = GeoPackageRtree.indexedColumns(connection, table, rowIdColumn, columns.stream().map(Column::name).toList());
        if (!indexed.isEmpty() && indexedGeometry.isEmpty()) GeoPackageRtree.register(connection);
        for (var column : columns) {
            if (indexed.contains(column.name())) indexedGeometry.add(new GeometryColumn(table, column.name()));
        }
    }
}
