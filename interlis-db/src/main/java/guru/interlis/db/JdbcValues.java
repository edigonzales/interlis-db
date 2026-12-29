package guru.interlis.db;

import guru.interlis.db.DbMapping.Column;
import guru.interlis.db.DbMapping.Kind;
import guru.interlis.transfer.TransferValue.Binary;
import guru.interlis.transfer.TransferValue.BooleanValue;
import guru.interlis.transfer.TransferValue.NumberValue;
import guru.interlis.transfer.TransferValue.Text;
import guru.interlis.transfer.TransferValue.XmlFragment;
import guru.interlis.xtf24.Xtf24Limits;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/** Scalar decoding and binding for the lifetime of a JDBC session. */
abstract class JdbcValues {
    // The database CLI uses the same one-mebiunit scalar allowance in both XTF profiles.
    static final int BLACKBOX_TEXT_LIMIT = Xtf24Limits.defaults().maxScalarCodeUnits();
    static final int BLACKBOX_BINARY_LIMIT = BLACKBOX_TEXT_LIMIT / 4 * 3;
    static final DateTimeFormatter MILLISECOND_TIME = DateTimeFormatter.ofPattern("HH:mm:ss.SSS", Locale.ROOT);
    static final DateTimeFormatter MILLISECOND_TIMESTAMP =
            DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSS", Locale.ROOT);

    abstract Object binary(ResultSet rows, int index) throws SQLException;
    abstract String auditUser(Connection connection) throws SQLException;
    abstract void bindAudit(PreparedStatement statement, int index, Timestamp time) throws SQLException;
    abstract String timestampText(String value, String context);

    Binary readBinary(ResultSet rows, int index, String context) throws SQLException {
        var stored = binary(rows, index);
        if (stored == null) return null;
        if (!(stored instanceof byte[] bytes)) throw new DbException("Expected binary SQL value at " + context);
        if (bytes.length > BLACKBOX_BINARY_LIMIT) throw new DbException("Oversized BLACKBOX BINARY at " + context);
        return new Binary(bytes);
    }

    XmlFragment readXml(ResultSet rows, int index, String context) throws SQLException {
        String value = rows.getString(index);
        if (value == null) return null;
        if (value.length() > BLACKBOX_TEXT_LIMIT) throw new DbException("Oversized BLACKBOX XML at " + context);
        return new XmlFragment(value);
    }

    abstract void bindXml(PreparedStatement statement, int index, XmlFragment value) throws SQLException;

    abstract void bindUuid(PreparedStatement statement, int index, UUID value) throws SQLException;

    Text readDate(ResultSet rows, int index, String context) throws SQLException {
        String value = rows.getString(index);
        return value == null ? null : new Text(date(value, context).toString());
    }

    abstract void bindDate(PreparedStatement statement, int index, Text value, String context) throws SQLException;

    static String temporalArrayElement(Kind kind, String value, String context) {
        return switch (kind) {
            case DATE -> date(value, context).toString();
            case TIME -> MILLISECOND_TIME.format(time(value, context));
            case DATETIME -> MILLISECOND_TIMESTAMP.format(timestamp(value.replace(' ', 'T'), context));
            default -> throw new IllegalArgumentException("Expected a temporal array element");
        };
    }

    static LocalDate date(String value, String context) {
        try {
            var date = LocalDate.parse(value);
            if (value.length() == 10 && date.getYear() > 0) return date;
        } catch (DateTimeParseException failure) {
            throw new DbException("Invalid SQL date at " + context, failure);
        }
        throw new DbException("Invalid SQL date at " + context);
    }

    Text readTime(ResultSet rows, int index, String context) throws SQLException {
        String value = rows.getString(index);
        return value == null ? null : new Text(MILLISECOND_TIME.format(time(value, context)));
    }

    abstract void bindTime(PreparedStatement statement, int index, Text value, String context) throws SQLException;

    static LocalTime time(String value, String context) {
        try {
            var time = LocalTime.parse(value);
            if (value.length() >= 8 && time.getNano() % 1_000_000 == 0) return time;
        } catch (DateTimeParseException failure) {
            throw new DbException("Invalid SQL time at " + context, failure);
        }
        throw new DbException("Expected a time with millisecond precision at " + context);
    }

    Text readTimestamp(ResultSet rows, int index, String context) throws SQLException {
        String value = rows.getString(index);
        if (value == null) return null;
        value = timestampText(value, context);
        return new Text(MILLISECOND_TIMESTAMP.format(timestamp(value, context)));
    }

    abstract void bindTimestamp(PreparedStatement statement, int index, Text value, String context, boolean ili2db) throws SQLException;

    static LocalDateTime timestamp(String value, String context) {
        try {
            var timestamp = LocalDateTime.parse(value);
            if (value.length() >= 19 && timestamp.getYear() > 0 && timestamp.getYear() <= 9999
                    && timestamp.getNano() % 1_000_000 == 0) return timestamp;
        } catch (DateTimeParseException failure) {
            throw new DbException("Invalid SQL datetime at " + context, failure);
        }
        throw new DbException("Expected a datetime with millisecond precision at " + context);
    }

    abstract NumberValue readDecimal(ResultSet rows, int index, String context) throws SQLException;

    abstract void bindDecimal(PreparedStatement statement, int index, NumberValue number, String context) throws SQLException;

    abstract List<?> readArray(ResultSet rows, int index, DbArray binding, String context) throws SQLException;

    abstract void bindArray(PreparedStatement statement, int index, DbArray binding, List<Object> values, String context)
            throws SQLException;

    abstract BooleanValue readBoolean(ResultSet rows, int index, Column column) throws SQLException;

    static final class TextValues extends JdbcValues {
        @Override Object binary(ResultSet rows, int index) throws SQLException { return rows.getObject(index); }
        @Override String auditUser(Connection connection) { return System.getProperty("user.name"); }
        @Override void bindAudit(PreparedStatement statement, int index, Timestamp time) throws SQLException {
            statement.setLong(index, time.getTime());
        }
        @Override String timestampText(String value, String context) {
            if (!value.endsWith("Z")) throw new DbException("Expected a GeoPackage datetime ending in Z at " + context);
            return value.substring(0, value.length() - 1);
        }

        @Override void bindXml(PreparedStatement statement, int index, XmlFragment value) throws SQLException {
            statement.setString(index, value.xml());
        }

        @Override void bindUuid(PreparedStatement statement, int index, UUID value) throws SQLException {
            statement.setString(index, value.toString());
        }

        @Override void bindDate(PreparedStatement statement, int index, Text value, String context) throws SQLException {
            var date = date(value.value(), context);
            statement.setString(index, date.toString());
        }

        @Override void bindTime(PreparedStatement statement, int index, Text value, String context) throws SQLException {
            var time = time(value.value(), context);
            statement.setString(index, MILLISECOND_TIME.format(time));
        }

        @Override void bindTimestamp(PreparedStatement statement, int index, Text value, String context, boolean ili2db) throws SQLException {
            var timestamp = timestamp(value.value(), context);
            // ili2gpkg interprets a zone-less XMLDateTime in the JVM zone and writes UTC.
            if (ili2db) timestamp = LocalDateTime.ofInstant(Timestamp.valueOf(timestamp).toInstant(), java.time.ZoneOffset.UTC);
            statement.setString(index, MILLISECOND_TIMESTAMP.format(timestamp) + "Z");
        }

        @Override NumberValue readDecimal(ResultSet rows, int index, String context) throws SQLException {
            var stored = rows.getObject(index);
            if (stored == null) return null;
            if (!(stored instanceof Number numeric) || !Double.isFinite(numeric.doubleValue())) {
                throw new DbException("Invalid GeoPackage DOUBLE at " + context);
            }
            var value = BigDecimal.valueOf(numeric.doubleValue());
            return new NumberValue(value.toPlainString(), value);
        }

        @Override void bindDecimal(PreparedStatement statement, int index, NumberValue number, String context) throws SQLException {
            var value = number.exactValue();
            double stored = value.doubleValue();
            if (!Double.isFinite(stored) || (stored == 0 && value.signum() != 0)) {
                throw new DbException("Value exceeds the GeoPackage DOUBLE encoding of " + context);
            }
            statement.setDouble(index, stored);
        }

        @Override List<?> readArray(ResultSet rows, int index, DbArray binding, String context) throws SQLException {
            return binding.readJson(rows.getString(index), context);
        }

        @Override void bindArray(PreparedStatement statement, int index, DbArray binding, List<Object> values, String context)
                throws SQLException {
            statement.setString(index, values.isEmpty() ? null : binding.writeJson(values, context));
        }

        @Override BooleanValue readBoolean(ResultSet rows, int index, Column column) throws SQLException {
            var value = rows.getObject(index);
            if (value == null) {
                return null;
            }
            if (value instanceof Integer number && (number == 0 || number == 1)) {
                return new BooleanValue(number != 0);
            }
            throw new DbException("Invalid SQLite boolean in " + column.slot().name().declared());
        }
    }

    static final class TypedValues extends JdbcValues {
        @Override Object binary(ResultSet rows, int index) throws SQLException { return rows.getBytes(index); }
        @Override String auditUser(Connection connection) throws SQLException { return connection.getMetaData().getUserName(); }
        @Override void bindAudit(PreparedStatement statement, int index, Timestamp time) throws SQLException {
            statement.setTimestamp(index, time);
        }
        @Override String timestampText(String value, String context) { return value.replace(' ', 'T'); }

        @Override void bindXml(PreparedStatement statement, int index, XmlFragment value) throws SQLException {
            statement.setObject(index, value.xml(), Types.OTHER);
        }

        @Override void bindUuid(PreparedStatement statement, int index, UUID value) throws SQLException {
            statement.setObject(index, value);
        }

        @Override void bindDate(PreparedStatement statement, int index, Text value, String context) throws SQLException {
            var date = date(value.value(), context);
            statement.setObject(index, date);
        }

        @Override void bindTime(PreparedStatement statement, int index, Text value, String context) throws SQLException {
            var time = time(value.value(), context);
            statement.setObject(index, time);
        }

        @Override void bindTimestamp(PreparedStatement statement, int index, Text value, String context, boolean ili2db) throws SQLException {
            var timestamp = timestamp(value.value(), context);
            statement.setObject(index, timestamp);
        }

        @Override NumberValue readDecimal(ResultSet rows, int index, String context) throws SQLException {
            var value = rows.getBigDecimal(index);
            return value == null ? null : new NumberValue(value.toPlainString(), value);
        }

        @Override void bindDecimal(PreparedStatement statement, int index, NumberValue number, String context) throws SQLException {
            statement.setBigDecimal(index, number.exactValue());
        }

        @Override List<?> readArray(ResultSet rows, int index, DbArray binding, String context) throws SQLException {
            var array = rows.getArray(index);
            if (array == null) return List.of();
            try {
                if (!(array.getArray() instanceof Object[] values)
                        || values.getClass().getComponentType().isArray()) {
                    throw new DbException("Expected a one-dimensional PostgreSQL array at " + context);
                }
                DbArray.checkCount(values.length, context);
                return Arrays.asList(values);
            } finally {
                array.free();
            }
        }

        @Override void bindArray(PreparedStatement statement, int index, DbArray binding, List<Object> values, String context)
                throws SQLException {
            if (values.isEmpty()) {
                statement.setNull(index, Types.ARRAY);
            } else {
                var array = statement.getConnection().createArrayOf(PostgisCatalog.elementType(binding), values.toArray());
                try {
                    // PostgreSQL JDBC encodes the parameter during setArray.
                    statement.setArray(index, array);
                } finally {
                    array.free();
                }
            }
        }

        @Override BooleanValue readBoolean(ResultSet rows, int index, Column column) throws SQLException {
            boolean value = rows.getBoolean(index);
            return rows.wasNull() ? null : new BooleanValue(value);
        }
    }
}
