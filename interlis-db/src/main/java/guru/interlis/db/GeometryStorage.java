package guru.interlis.db;

import guru.interlis.db.DbMapping.Column;
import guru.interlis.transfer.TransferGeometry.MultiCoordinate;
import guru.interlis.transfer.TransferGeometry.MultiPolyline;
import guru.interlis.transfer.TransferGeometry.MultiSurface;
import guru.interlis.transfer.TransferGeometry;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;

/** A spatial expression, its parameter layout and the matching binary codec. */
abstract class GeometryStorage {
    private final boolean containerHeader;
    private final boolean bindSrs;
    private final String parameter;

    GeometryStorage(boolean containerHeader, boolean bindSrs, String parameter) {
        this.containerHeader = containerHeader;
        this.bindSrs = bindSrs;
        this.parameter = parameter;
    }

    final String geometryParameter() { return parameter; }
    final int parameterCount() { return bindSrs ? 2 : 1; }
    abstract String geometryProjection(String field, Column column);
    abstract Column bindColumn(String table, Column column, boolean referenceEpsgHeader) throws SQLException;
    void checkTable(String table, String rowIdColumn, List<Column> columns) throws SQLException { }
    byte[] encode(String table, Column column, TransferGeometry value) {
        return GeometryBinary.encode(value, containerHeader, column.srsId(), column.kind(), column.dimensions(),
                column.geometryEncoding());
    }

    static DbException unsupportedGeometry(String table, Column column) {
        return new DbException("Expected an EPSG:" + column.epsgCode() + " " + column.dimensions() + "D " + column.geometryType()
                + " column at " + table + "." + column.name());
    }

    TransferGeometry readGeometry(ResultSet rows, int index, Column column) throws SQLException {
        byte[] bytes = rows.getBytes(index);
        try {
            if (bytes == null) {
                return null;
            }
            var geometry = GeometryBinary.decode(bytes, containerHeader, column.srsId(), column.kind(), column.dimensions(),
                    column.legacyEpsgHeader() ? column.epsgCode() : 0, column.geometryEncoding());
            // The reference exporter omits attributes stored as empty collections.
            boolean empty = switch (geometry) {
                case MultiCoordinate multi -> multi.coordinates().isEmpty();
                case MultiPolyline multi -> multi.lines().isEmpty();
                case MultiSurface multi -> multi.surfaces().isEmpty();
                default -> false;
            };
            return empty ? null : geometry;
        } catch (DbException failure) {
            throw invalidGeometry(column, failure);
        }
    }

    int bindGeometry(PreparedStatement statement, int index, String table, Column column, TransferGeometry value)
            throws SQLException {
        byte[] bytes;
        try {
            if (value != null && column.geometryEncoding() == DbMapping.GeometryEncoding.LINEAR) {
                value = new ArcStroker(column.strokeTolerance(), column.kind()).stroke(value);
            }
            bytes = value == null ? null : encode(table, column, value);
        } catch (DbException failure) {
            throw invalidGeometry(column, failure);
        }
        statement.setBytes(index++, bytes);
        if (bindSrs) statement.setInt(index++, column.srsId());
        return index;
    }

    private static DbException invalidGeometry(Column column, DbException failure) {
        return new DbException("Invalid geometry at " + column.slot().name().declared() + ": " + failure.getMessage(),
                failure);
    }
}
