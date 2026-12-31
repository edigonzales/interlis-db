package guru.interlis.db;

import guru.interlis.db.BackendProfile.Access;
import guru.interlis.db.BackendRegistry.ConnectionOptions;
import guru.interlis.execution.CancellationToken;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.Collection;

/** Stateless backend operations. Statements, namespaces and index registrations belong to one Database. */
interface BackendProvider {
    BackendProfile profile();

    /** Invalid data or a violated integrity constraint. Other SQL failures are operational. */
    default boolean dataRejection(SQLException error) {
        return error.getSQLState() != null && (error.getSQLState().startsWith("22") || error.getSQLState().startsWith("23"));
    }

    default String displayName() { return profile().id(); }
    default boolean existingDatabase(Path path) { return Files.isRegularFile(path); }
    /** A null default means that a file target has no selectable schema. */
    default String defaultFileSchema() { return null; }

    Database open(ConnectionOptions options, Access access, String password) throws SQLException;
    @FunctionalInterface
    interface Work {
        void run(Database db) throws IOException, SQLException;

        /** Invoked immediately after the database becomes durable at its destination, before cleanup. */
        default void published() { }
    }

    void create(ConnectionOptions options, SchemaPlan plan, boolean indexes, String password, CancellationToken token, Work initial)
            throws IOException, SQLException;
    default void install(Database db, SchemaPlan plan, boolean indexes, CancellationToken token) throws SQLException {
        throw new DbException("This backend requires a new database for schema creation");
    }
    void extend(Database db, SchemaPlan plan, boolean indexes, CancellationToken token) throws SQLException;
    PreparedStatement allocator(Database db) throws SQLException;

    default DbException exhaustedKeys() {
        return new DbException(profile().id() + " returned no key from its ID allocator");
    }

    @FunctionalInterface
    interface LockTargets {
        Collection<String> resolve() throws SQLException;
    }

    void lock(Database db, LockTargets tables) throws SQLException;
    void finish(Connection connection, boolean commit) throws SQLException;

    static void closeAfterFailure(Connection connection, Throwable failure) {
        try {
            connection.close();
        } catch (SQLException cleanup) {
            failure.addSuppressed(cleanup);
        }
    }
}
