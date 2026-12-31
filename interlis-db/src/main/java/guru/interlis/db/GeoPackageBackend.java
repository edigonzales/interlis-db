package guru.interlis.db;

import guru.interlis.db.BackendProfile.Access;
import guru.interlis.db.BackendRegistry.ConnectionOptions;
import guru.interlis.execution.CancellationToken;
import org.sqlite.SQLiteConfig;
import org.sqlite.SQLiteOpenMode;

import java.io.IOException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.EnumSet;
import java.util.HashSet;

import static guru.interlis.db.Ili2dbLayout.BASKET;
import static guru.interlis.db.Ili2dbLayout.CLASSNAME;
import static guru.interlis.db.Ili2dbLayout.DATASET;
import static guru.interlis.db.Ili2dbLayout.ID_COLUMN;
import static guru.interlis.db.Ili2dbLayout.KEY_OBJECT;

/** Native file transactions exclude concurrent writers from BEGIN IMMEDIATE until completion. */
final class GeoPackageBackend implements BackendProvider {
    @Override public boolean dataRejection(SQLException error) {
        if (!(error instanceof org.sqlite.SQLiteException sqlite)) return false;
        return switch (sqlite.getResultCode()) {
            case SQLITE_CONSTRAINT_CHECK, SQLITE_CONSTRAINT_FOREIGNKEY, SQLITE_CONSTRAINT_NOTNULL,
                    SQLITE_CONSTRAINT_PRIMARYKEY, SQLITE_CONSTRAINT_UNIQUE -> true;
            default -> false;
        };
    }

    static final BackendProfile PROFILE = new BackendProfile("gpkg",
            new IdentifierRules(false, true, Integer.MAX_VALUE, Ili2dbLayout.GPKG_TABLES, "sqlite_", "identifier limit"),
            BackendProfile.ArrayStorage.JSON_TEXT, false, EnumSet.allOf(Access.class), BackendProfile.FULL_GEOMETRY, 3, true);
    static final LayoutSettingsCodec.Format FORMAT = new LayoutSettingsCodec.Format("ili2gpkg", true, null, PROFILE.names());

    @Override public BackendProfile profile() { return PROFILE; }
    @Override public String displayName() { return "GeoPackage"; }

    @Override public Database open(ConnectionOptions options, Access access, String password) throws SQLException {
        boolean importing = access != Access.EXPORT;
        var config = new SQLiteConfig();
        // setReadOnly(true) already clears CREATE. A writable session must also require an existing file.
        config.setReadOnly(!importing);
        if (importing) config.resetOpenMode(SQLiteOpenMode.CREATE);
        config.setBusyTimeout(options.busyTimeout());
        config.enforceForeignKeys(true);
        var connection = DriverManager.getConnection("jdbc:sqlite:" + options.file().toUri(), config.toProperties());
        try {
            try (var statement = connection.createStatement()) {
                try (var rows = statement.executeQuery("PRAGMA application_id")) {
                    if (!rows.next() || switch (rows.getInt(1)) {
                        case 0x47503130, 0x47503131, 0x47504B47 -> false; // GP10, GP11, GPKG
                        default -> true;
                    }) {
                        throw new DbException("Expected a GeoPackage database");
                    }
                }
                statement.execute(importing ? "BEGIN IMMEDIATE" : "BEGIN");
            }
            return session(connection, access);
        } catch (SQLException | RuntimeException | Error failure) {
            BackendProvider.closeAfterFailure(connection, failure);
            throw failure;
        }
    }

    Database session(Connection connection, Access access) throws SQLException {
        return new Database(this, connection, "main", access, new SqlDialect.FileSql(),
                new JdbcValues.TextValues(), new GeoPackageCatalog(), new GeoPackageGeometry(connection, access != Access.EXPORT));
    }

    @Override public void create(ConnectionOptions options, SchemaPlan plan, boolean indexes, String password,
                                 CancellationToken token, Work initial) throws IOException, SQLException {
        GeoPackageSchema.create(options.file(), plan, indexes, token, initial, options.busyTimeout());
    }

    @Override public void extend(Database db, SchemaPlan plan, boolean indexes, CancellationToken token) throws SQLException {
        GeoPackageSchema.addModels(db, plan, indexes, token);
    }

    @Override public void finish(Connection connection, boolean commit) throws SQLException {
        try (var statement = connection.createStatement()) {
            statement.execute(commit ? "COMMIT" : "ROLLBACK");
        }
    }

    @Override public void lock(Database db, LockTargets tables) {
        // The whole file is already locked for writing.
    }

    @Override public DbException exhaustedKeys() {
        return new DbException("GeoPackage T_KEY_OBJECT has an invalid or exhausted T_Id counter");
    }

    @Override public PreparedStatement allocator(Database db) throws SQLException {
        String counter = db.technicalTable(KEY_OBJECT);
        long highestStoredId = highestGeoPackageId(db);
        try (var statement = db.connection().createStatement()) {
            // ili2gpkg creates the counter row on the first import into a fresh schema.
            statement.executeUpdate("""
                    INSERT INTO %1$s
                        (T_Key, T_LastUniqueId, T_CreateDate, T_LastChange, T_User)
                    SELECT '%2$s', 0, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 'interlis-db'
                    WHERE NOT EXISTS (SELECT 1 FROM %1$s WHERE T_Key = '%2$s')
                        AND NOT EXISTS (SELECT 1 FROM %3$s)
                        AND NOT EXISTS (SELECT 1 FROM %4$s)
                    """.formatted(counter, ID_COLUMN, db.technicalTable(DATASET), db.technicalTable(BASKET)));
        }
        try (var statement = db.connection().prepareStatement("UPDATE " + counter
                + " SET T_LastUniqueId = ? WHERE T_Key = ? AND typeof(T_LastUniqueId) = 'integer'"
                + " AND T_LastUniqueId >= 0 AND T_LastUniqueId < ?")) {
            statement.setLong(1, highestStoredId);
            statement.setString(2, ID_COLUMN);
            statement.setLong(3, highestStoredId);
            statement.executeUpdate();
        }
        return db.connection().prepareStatement("""
                UPDATE %s SET T_LastUniqueId = T_LastUniqueId + 1,
                    T_LastChange = CURRENT_TIMESTAMP, T_User = 'interlis-db'
                WHERE T_Key = '%s' AND typeof(T_LastUniqueId) = 'integer'
                    AND T_LastUniqueId >= 0 AND T_LastUniqueId < 9223372036854775807
                RETURNING T_LastUniqueId
                """.formatted(counter, ID_COLUMN));
    }

    private static long highestGeoPackageId(Database db) throws SQLException {
        // SQLite assigns an omitted INTEGER PRIMARY KEY per table. Advance the ili2db counter
        // past rows inserted directly in SQL before reserving IDs in this write transaction.
        var tables = new HashSet<String>();
        String sql = """
                SELECT DISTINCT s.name FROM sqlite_schema s
                JOIN %s c ON lower(c.sqlname) = lower(s.name)
                JOIN pragma_table_info(s.name) p ON p.name = ? COLLATE NOCASE AND p.pk = 1
                WHERE s.type = 'table'
                """.formatted(db.technicalTable(CLASSNAME));
        try (var statement = db.connection().prepareStatement(sql)) {
            statement.setString(1, db.rowIdColumn());
            try (var rows = statement.executeQuery()) {
                while (rows.next()) tables.add(db.table(rows.getString(1)));
            }
        }
        tables.add(db.technicalTable(BASKET));
        tables.add(db.technicalTable(DATASET));
        long highest = 0;
        try (var statement = db.connection().createStatement()) {
            for (String table : tables) {
                try (var rows = statement.executeQuery("SELECT MAX(" + db.rowId() + ") FROM " + table)) {
                    if (rows.next()) highest = Math.max(highest, rows.getLong(1));
                }
            }
        }
        return highest;
    }
}
