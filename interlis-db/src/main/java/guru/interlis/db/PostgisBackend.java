package guru.interlis.db;

import guru.interlis.db.BackendProfile.Access;
import guru.interlis.db.BackendRegistry.ConnectionOptions;
import guru.interlis.execution.CancellationToken;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.EnumSet;
import java.util.Properties;
import java.util.TreeSet;

import static guru.interlis.db.Ili2dbLayout.SEQUENCE;

/** PostgreSQL transaction, namespace discovery and locking policy. */
final class PostgisBackend implements BackendProvider {
    static final BackendProfile PROFILE = new BackendProfile("postgis",
            new IdentifierRules(true, false, 63, Ili2dbLayout.PG_RELATIONS, "", "PostgreSQL limit"),
            BackendProfile.ArrayStorage.TYPED, true, EnumSet.allOf(Access.class), BackendProfile.FULL_GEOMETRY, 3, true);
    static final LayoutSettingsCodec.Format FORMAT = new LayoutSettingsCodec.Format("ili2pg", false, LayoutSettingsCodec.UUID_DEFAULT, PROFILE.names());

    @Override public BackendProfile profile() { return PROFILE; }

    @Override public Database open(ConnectionOptions options, Access access, String password) throws SQLException {
        int isolation = switch (access) {
            case REPLACE, UPDATE, DELETE, EXTEND -> Connection.TRANSACTION_READ_COMMITTED;
            default -> Connection.TRANSACTION_REPEATABLE_READ;
        };
        var properties = new Properties();
        properties.setProperty("user", options.user());
        if (password != null) {
            properties.setProperty("password", password);
        }
        properties.setProperty("connectTimeout", "10");
        properties.putAll(options.parameters());
        var connection = DriverManager.getConnection(options.url(), properties);
        try {
            // ili2pg commits each extension independently, even before read-only jobs.
            if (options.setupPgExt()) {
                try (var statement = connection.createStatement()) {
                    for (String extension : java.util.List.of("postgis", "uuid-ossp")) {
                        try {
                            statement.execute("CREATE EXTENSION IF NOT EXISTS " + Database.quote(extension));
                        } catch (SQLException failure) {
                            throw new DbException.Operational("Cannot enable PostgreSQL extension " + extension
                                    + " (SQL state " + failure.getSQLState() + ")", failure);
                        }
                    }
                }
            }
            connection.setTransactionIsolation(isolation);
            connection.setReadOnly(access == Access.EXPORT);
            connection.setAutoCommit(false);
            try (var statement = connection.createStatement();
                 var rows = statement.executeQuery("""
                         SELECT n.nspname, pg_catalog.current_schema() FROM pg_catalog.pg_extension e
                         JOIN pg_catalog.pg_namespace n ON n.oid = e.extnamespace
                         WHERE e.extname = 'postgis'
                         """)) {
                if (!rows.next()) {
                    throw new DbException("PostGIS extension is required");
                }
                String namespace = rows.getString(1);
                String schema = options.schema() != null ? options.schema() : rows.getString(2);
                if (schema == null) throw new DbException("No current PostgreSQL schema. Specify --dbschema");
                return new Database(this, connection, schema, access, new SqlDialect.ServerSql(namespace),
                        new JdbcValues.TypedValues(), new PostgisCatalog(),
                        new PostgisGeometry(connection, schema, namespace));
            }
        } catch (SQLException | RuntimeException | Error failure) {
            BackendProvider.closeAfterFailure(connection, failure);
            throw failure;
        }
    }

    @Override public void create(ConnectionOptions options, SchemaPlan plan, boolean indexes, String password,
                                 CancellationToken token, Work initial) throws java.io.IOException, SQLException {
        try (var db = open(options, Access.CREATE, password)) {
            PostgisSchema.create(db, plan, indexes, token);
            initial.run(db);
            token.throwIfCancellationRequested();
            db.commit();
            initial.published();
        }
    }

    @Override public void install(Database db, SchemaPlan plan, boolean indexes, CancellationToken token) throws SQLException {
        PostgisSchema.create(db, plan, indexes, token, true);
    }

    @Override public void extend(Database db, SchemaPlan plan, boolean indexes, CancellationToken token) throws SQLException {
        PostgisSchema.extend(db, plan, indexes, token);
    }

    @Override public void finish(Connection connection, boolean commit) throws SQLException {
        if (commit) connection.commit();
        else connection.rollback();
    }

    @Override public void lock(Database db, LockTargets tables) throws SQLException {
        try (var statement = db.connection().createStatement()) {
            statement.execute("LOCK TABLE " + String.join(", ", new TreeSet<>(tables.resolve())) + " IN SHARE ROW EXCLUSIVE MODE NOWAIT");
        } catch (SQLException failure) {
            if ("55P03".equals(failure.getSQLState())) {
                throw new DbException("Another writer is using the dataset tables", failure);
            }
            throw failure;
        }
    }

    @Override public PreparedStatement allocator(Database db) throws SQLException {
        var statement = db.connection().prepareStatement("SELECT pg_catalog.nextval(CAST(? AS pg_catalog.regclass))");
        try {
            statement.setString(1, db.technicalTable(SEQUENCE));
            return statement;
        } catch (SQLException failure) {
            try {
                statement.close();
            } catch (SQLException cleanup) {
                failure.addSuppressed(cleanup);
            }
            throw failure;
        }
    }
}
