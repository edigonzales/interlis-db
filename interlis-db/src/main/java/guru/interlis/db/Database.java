package guru.interlis.db;

import guru.interlis.db.BackendProfile.Access;
import guru.interlis.execution.CancellationToken;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;

import static guru.interlis.db.Ili2dbLayout.T_ID;

/** Facade owning one connection, its transaction and all session-local bindings. */
final class Database implements AutoCloseable {
    private final BackendProvider provider;
    private final Connection connection;
    private final String schema;
    private final Access access;
    private final SqlDialect sql;
    private final JdbcValues values;
    private final CatalogReader catalog;
    private final GeometryStorage geometry;
    private String rowIdColumn = T_ID;
    private PreparedStatement allocateId;
    private Runnable release;
    private ExecutionOptions options = ExecutionOptions.DEFAULT;

    void configure(ExecutionOptions options) { this.options = options; }
    int batchSize() { return options.batchSize(); }
    void fetchInPages(PreparedStatement statement) throws SQLException {
        if (options.fetchSize() > 0) statement.setFetchSize(options.fetchSize());
        else sql.fetchInPages(statement);
    }

    private boolean active = true;

    Database(BackendProvider provider, Connection connection, String schema, Access access,
             SqlDialect sql, JdbcValues values, CatalogReader catalog, GeometryStorage geometry) {
        this(provider, connection, schema, access, sql, values, catalog, geometry, () -> { });
    }

    Database(BackendProvider provider, Connection connection, String schema, Access access,
             SqlDialect sql, JdbcValues values, CatalogReader catalog, GeometryStorage geometry, Runnable release) {
        this.release = release;
        this.provider = provider;
        this.connection = connection;
        this.schema = schema;
        this.access = access;
        this.sql = sql;
        this.values = values;
        this.catalog = catalog;
        this.geometry = geometry;
    }

    BackendProfile profile() { return provider.profile(); }
    Access access() { return access; }
    SqlDialect sql() { return sql; }
    JdbcValues values() { return values; }
    CatalogReader catalog() { return catalog; }
    GeometryStorage geometry() { return geometry; }
    Connection connection() { return connection; }
    String schema() { return schema; }

    void lock(BackendProvider.LockTargets tables) throws SQLException { provider.lock(this, tables); }

    void extend(SchemaPlan plan, boolean indexes, CancellationToken token) throws SQLException {
        profile().validate(Access.EXTEND, plan.mapping(), indexes);
        provider.extend(this, plan, indexes, token);
    }

    String table(String name) {
        return qualified(schema, name);
    }

    String technicalTable(String name) {
        return table(profile().names().stored(name));
    }

    void setRowIdColumn(String name) {
        rowIdColumn = name;
    }

    String rowIdColumn() {
        return rowIdColumn;
    }

    String rowId() {
        return quote(rowIdColumn);
    }

    static String quote(String name) {
        return "\"" + name.replace("\"", "\"\"") + "\"";
    }

    static String qualified(String schema, String name) {
        return quote(schema) + "." + quote(name);
    }

    long nextId() throws SQLException {
        if (allocateId == null) {
            allocateId = provider.allocator(this);
        }
        try (var rows = allocateId.executeQuery()) {
            if (rows.next()) {
                return rows.getLong(1);
            }
        }
        throw provider.exhaustedKeys();
    }

    void rollback() throws SQLException {
        provider.finish(connection, false);
        active = false;
    }

    void commit() throws SQLException {
        provider.finish(connection, true);
        active = false;
    }

    @Override public void close() throws SQLException {
        var allocator = allocateId;
        try (connection; allocator) {
            if (active) provider.finish(connection, false);
        } finally {
            if (release != null) {
                release.run();
                release = null;
            }
        }
    }

    static void closeStatements(Iterable<PreparedStatement> statements) throws SQLException {
        SQLException failure = null;
        for (var statement : statements) {
            try {
                statement.close();
            } catch (SQLException error) {
                if (failure == null) {
                    failure = error;
                } else {
                    failure.addSuppressed(error);
                }
            }
        }
        if (failure != null) {
            throw failure;
        }
    }
}
