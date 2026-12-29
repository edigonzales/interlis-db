package guru.interlis.db;

import guru.interlis.db.DbMapping.Column;
import guru.interlis.transfer.TransferValue.Enumeration;
import guru.interlis.transfer.TransferValue.NumberValue;

import java.math.BigDecimal;
import java.util.List;

/** Exact SQL and JSON scalar encodings, independent of the surrounding transfer. */
final class DbScalarValues {
    private DbScalarValues() { }

    static NumberValue readInteger(String value, Column column) {
        return readInteger(value, column.slot().name().declared().toString());
    }

    static NumberValue readInteger(String value, String context) {
        if (value == null) {
            return null;
        }
        try {
            int integer = new BigDecimal(value).intValueExact();
            return new NumberValue(Integer.toString(integer), BigDecimal.valueOf(integer));
        } catch (NumberFormatException | ArithmeticException e) {
            throw new DbException("Invalid 32-bit integer in " + context, e);
        }
    }

    static NumberValue readBigInt(String value, String context) {
        if (value == null) return null;
        try {
            long integer = new BigDecimal(value).longValueExact();
            return new NumberValue(Long.toString(integer), BigDecimal.valueOf(integer));
        } catch (NumberFormatException | ArithmeticException failure) {
            throw new DbException("Invalid 64-bit integer in " + context, failure);
        }
    }

    static long bigIntValue(NumberValue value, String context) {
        try {
            return value.exactValue().longValueExact();
        } catch (ArithmeticException failure) {
            throw new DbException("Value exceeds the 64-bit integer encoding of " + context, failure);
        }
    }

    static int integerValue(NumberValue value, String context) {
        try {
            return value.exactValue().intValueExact();
        } catch (ArithmeticException failure) {
            throw new DbException("Value exceeds the 32-bit integer encoding of " + context, failure);
        }
    }

    static Enumeration readEnumeration(String value, Column column) {
        return readEnumeration(value, column.slot().name().declared().toString());
    }

    static Enumeration readEnumeration(String value, String context) {
        if (value == null) {
            return null;
        }
        try {
            return new Enumeration(List.of(value.split("\\.", -1)));
        } catch (IllegalArgumentException e) {
            throw new DbException("Invalid enumeration encoding in " + context, e);
        }
    }
}
