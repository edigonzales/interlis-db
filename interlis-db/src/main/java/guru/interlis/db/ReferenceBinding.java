package guru.interlis.db;

import guru.interlis.db.DbMapping.Column;
import guru.interlis.model.LanguageVersion;

import java.math.BigInteger;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.StringJoiner;

import static guru.interlis.db.Database.quote;

/** JDBC layout of one numeric reference. Only the key and optional position are stored on the source. */
final class ReferenceBinding {
    enum Forward { PATCH_NULL, RESERVE_KEY, EXISTING_KEY, REJECT }

    private enum Field { KEY, TID, TYPE, BID, POSITION }

    record Target(long id, String tid, String type, String bid, Optional<BigInteger> position) { }

    private final Column column;
    private final Forward forward;
    private final List<Field> projection;
    private final List<String> writeColumns;

    ReferenceBinding(Column column, LanguageVersion version, boolean discriminator, Forward forward) {
        if (column.kind() != DbMapping.Kind.REFERENCE) throw new IllegalArgumentException("Expected numeric reference");
        this.column = column;
        this.forward = forward;
        var fields = new ArrayList<>(List.of(Field.KEY, Field.TID));
        if (discriminator) fields.add(Field.TYPE);
        if (version == LanguageVersion.ILI23 && column.external()) fields.add(Field.BID);
        if (column.positionColumn().isPresent()) fields.add(Field.POSITION);
        projection = List.copyOf(fields);
        writeColumns = column.positionColumn().map(name -> List.of(column.name(), name)).orElseGet(() -> List.of(column.name()));
    }

    Forward forward() { return forward; }
    int readWidth() { return projection.size(); }
    boolean projectsTargetBid() { return projection.contains(Field.BID); }
    List<String> writeColumns() { return writeColumns; }

    void appendProjection(StringJoiner fields, String source, String target, String tid, String bid) {
        for (var field : projection) {
            fields.add(switch (field) {
                case KEY -> source + "." + quote(column.name());
                case TID -> tid;
                case TYPE -> target + "." + Ili2dbLayout.T_TYPE;
                case BID -> bid;
                case POSITION -> source + "." + quote(column.positionColumn().orElseThrow());
            });
        }
    }

    Target read(ResultSet rows, int start, String context) throws SQLException {
        int key = start + projection.indexOf(Field.KEY);
        boolean present = rows.getObject(key) != null;
        int offset = projection.indexOf(Field.POSITION);
        var position = offset < 0 ? Optional.<BigInteger>empty()
                : readPosition(rows.getObject(start + offset), present, context);
        if (!present) return null;
        return new Target(rows.getLong(key), rows.getString(start + projection.indexOf(Field.TID)),
                optionalString(rows, start, Field.TYPE), optionalString(rows, start, Field.BID), position);
    }

    private String optionalString(ResultSet rows, int start, Field field) throws SQLException {
        int offset = projection.indexOf(field);
        return offset < 0 ? null : rows.getString(start + offset);
    }

    private static Optional<BigInteger> readPosition(Object value, boolean hasTarget, String context) {
        if (value == null) return Optional.empty();
        if (!hasTarget) throw new DbException("Role position without a reference at " + context);
        if (value instanceof Long || value instanceof Integer || value instanceof Short) {
            long position = ((Number) value).longValue();
            if (position > 0) return Optional.of(BigInteger.valueOf(position));
        }
        throw new DbException("Expected a positive integer role position at " + context);
    }

    int bind(PreparedStatement statement, int start, Long id, Optional<BigInteger> position) throws SQLException {
        if (id == null) statement.setNull(start, Types.BIGINT);
        else statement.setLong(start, id);
        if (column.positionColumn().isPresent()) {
            if (position.isEmpty()) statement.setNull(start + 1, Types.BIGINT);
            else {
                try {
                    statement.setLong(start + 1, position.orElseThrow().longValueExact());
                } catch (ArithmeticException e) {
                    throw new DbException("Role position exceeds the 64-bit integer encoding of "
                            + column.slot().name().declared(), e);
                }
            }
        } else if (position.isPresent()) {
            throw new DbException("Unexpected role position at " + column.slot().name().declared());
        }
        return start + writeColumns.size();
    }
}
