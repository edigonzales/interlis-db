package guru.interlis.db;

import guru.interlis.db.BackendProfile.Access;
import guru.interlis.db.BackendRegistry.ConnectionOptions;
import guru.interlis.execution.CancellationToken;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.EnumSet;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Embedded DuckDB. The engine excludes other writer processes, the registry excludes overlapping local writes. */
final class DuckDbBackend implements BackendProvider {
    static final BackendProfile PROFILE = new BackendProfile("duckdb",
            new IdentifierRules(false, true, Integer.MAX_VALUE, Set.of(), "", "identifier limit"),
            BackendProfile.ArrayStorage.NONE, false, EnumSet.allOf(Access.class),
            Set.of("POINT", "LINESTRING", "POLYGON", "MULTIPOINT", "MULTILINESTRING", "MULTIPOLYGON"), 2, true);
    static final LayoutSettingsCodec.Format FORMAT = new LayoutSettingsCodec.Format("ili2duckdb", false, "uuid()", PROFILE.names());
    private static final Set<Path> WRITERS = ConcurrentHashMap.newKeySet();

    @Override public BackendProfile profile() { return PROFILE; }
    @Override public String displayName() { return "DuckDB"; }
    @Override public String defaultFileSchema() { return "main"; }

    @Override public Database open(ConnectionOptions options, Access access, String password) throws SQLException {
        Path file;
        try {
            file = access == Access.CREATE ? options.file() : options.file().toRealPath();
        } catch (IOException failure) {
            throw new SQLException("Cannot open DuckDB file", failure);
        }
        boolean write = access != Access.EXPORT;
        if (write && !WRITERS.add(file)) throw new DbException("Concurrent DuckDB write");
        var properties = new Properties();
        properties.putAll(options.parameters());
        if (!write) properties.setProperty("duckdb.read_only", "true");
        Connection connection = null;
        try {
            connection = DriverManager.getConnection("jdbc:duckdb:" + file, properties);
            try (var sql = connection.createStatement()) {
                sql.execute("SET autoinstall_known_extensions=false");
                boolean installed;
                try (var rows = sql.executeQuery(
                        "SELECT installed FROM duckdb_extensions() WHERE extension_name = 'spatial'")) {
                    installed = rows.next() && rows.getBoolean(1);
                }
                if (!installed) {
                    if (options.offline()) throw new DbException.Operational("DuckDB Spatial is missing. Run once online to install it.");
                    try {
                        sql.execute("INSTALL spatial FROM core");
                    } catch (SQLException failure) {
                        throw new DbException.Operational("Cannot install DuckDB Spatial from core", failure);
                    }
                }
                sql.execute("LOAD spatial");
            }
            connection.setAutoCommit(false);
            String schema = DuckDbCatalog.storedSchema(connection, options.schema());
            return new Database(this, connection, schema, access, new DuckDbSql(), new JdbcValues.TypedValues(),
                    new DuckDbCatalog(), new DuckDbSql.Geometry(connection, schema), () -> { if (write) WRITERS.remove(file); });
        } catch (SQLException | RuntimeException | Error failure) {
            if (connection != null) BackendProvider.closeAfterFailure(connection, failure);
            if (write) WRITERS.remove(file);
            if (connection == null && failure instanceof SQLException && failure.getMessage() != null
                    && failure.getMessage().contains("Could not set lock on file")) {
                throw new DbException("DuckDB file is locked by another process", failure);
            }
            throw failure;
        }
    }

    @Override public void create(ConnectionOptions options, SchemaPlan plan, boolean indexes, String password,
                                 CancellationToken token, Work initial) throws IOException, SQLException {
        Path target = options.file();
        if (Files.exists(target)) throw new DbException("DuckDB creation requires a new file");
        Path directory = Files.createTempDirectory(target.getParent(), ".interlis-db-");
        Path staged = directory.resolve(target.getFileName());
        try {
            try (var db = open(new ConnectionOptions(staged, null, options.schema(), null, options.parameters(), false, options.offline()), Access.CREATE, password)) {
                install(db, plan, indexes, token);
                initial.run(db);
                token.throwIfCancellationRequested();
                db.commit();
            }
            token.throwIfCancellationRequested();
            Files.createLink(target, staged);
            initial.published();
        } finally {
            Files.deleteIfExists(staged);
            Files.deleteIfExists(directory.resolve(staged.getFileName() + ".wal"));
            Files.deleteIfExists(directory);
        }
    }

    @Override public void install(Database db, SchemaPlan plan, boolean indexes, CancellationToken token) throws SQLException {
        try (var sql = db.connection().createStatement()) {
            sql.execute("CREATE SCHEMA IF NOT EXISTS " + Database.quote(db.schema()));
        }
        SchemaSql.apply(db.connection(), plan, new DuckDbSchema(db.schema(), plan, Set.of()), true, indexes, token);
    }

    @Override public void extend(Database db, SchemaPlan plan, boolean indexes, CancellationToken token) throws SQLException {
        var dialect = new DuckDbSchema(db.schema(), plan, DuckDbCatalog.indexNames(db));
        SchemaSql.apply(db.connection(), plan, dialect, false, indexes, token);
    }

    @Override public PreparedStatement allocator(Database db) throws SQLException {
        return db.connection().prepareStatement("SELECT " + nextId(db.technicalTable(Ili2dbLayout.SEQUENCE)));
    }

    static String nextId(String sequence) { return "nextval('" + sequence.replace("'", "''") + "')"; }

    @Override public void lock(Database db, LockTargets tables) {
        // The writer reservation spans the entire transaction, including discovery of incoming references.
    }

    @Override public void finish(Connection connection, boolean commit) throws SQLException {
        if (commit) connection.commit();
        else connection.rollback();
    }
}
