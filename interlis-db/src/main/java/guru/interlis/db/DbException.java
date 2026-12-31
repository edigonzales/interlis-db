package guru.interlis.db;

/** An unsupported or inconsistent database mapping or an unencodable transfer value. */
class DbException extends RuntimeException {
    static final class InvalidInput extends DbException {
        InvalidInput(String message) { super(message); }
    }

    static final class Operational extends DbException {
        Operational(String message) { super(message); }
        Operational(String message, Throwable cause) { super(message, cause); }
    }

    static final class Validation extends DbException {
        Validation(String message) { super(message); }
    }

    static final class Incomplete extends DbException {
        Incomplete(String message) { super(message); }
    }

    DbException(String message) {
        super(message);
    }

    DbException(String message, Throwable cause) {
        super(message, cause);
    }
}
