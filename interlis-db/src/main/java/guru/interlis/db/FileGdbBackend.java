package guru.interlis.db;

import guru.interlis.db.BackendProfile.Access;
import guru.interlis.db.BackendRegistry.ConnectionOptions;
import guru.interlis.execution.CancellationToken;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.*;
import java.util.*;

/** FileGDB layout v1. One exclusive directory transaction spans the entire write job. */
final class FileGdbBackend implements BackendProvider {
    private static final String MEASUREMENT_SETTING = "guru.interlis.filegdb.geometryFields";
    static final BackendProfile PROFILE =
            new BackendProfile(
                    "filegdb",
                    new IdentifierRules(
                            false,
                            true,
                            64,
                            Set.of("t_key_object", "t_ili2db_fgdb_rules"),
                            "gdb_",
                            "FileGDB identifier limit"),
                    BackendProfile.ArrayStorage.JSON_TEXT,
                    true,
                    EnumSet.allOf(Access.class),
                    BackendProfile.FULL_GEOMETRY,
                    3,
                    true);
    static final LayoutSettingsCodec.Format FORMAT =
            new LayoutSettingsCodec.Format("ili2filegdb", true, null, PROFILE.names());

    @Override
    public BackendProfile profile() {
        return PROFILE;
    }

    @Override
    public String displayName() {
        return "FileGDB";
    }

    @Override
    public boolean existingDatabase(Path path) {
        return Files.isDirectory(path);
    }

    /** Protect all files belonging to a directory transaction, including symlinked parents. */
    static void requireOutside(Path database, Path path) throws IOException {
        var directory = database.toAbsolutePath().normalize();
        var candidate = path.toAbsolutePath().normalize();
        if (candidate.startsWith(directory)
                || resolveExistingParent(candidate).startsWith(resolveExistingParent(directory))) {
            throw new DbException("Job files must be outside the FileGDB directory");
        }
    }

    private static Path resolveExistingParent(Path path) throws IOException {
        Path parent = path;
        while (parent != null && !Files.exists(parent, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            parent = parent.getParent();
        }
        return parent == null ? path : parent.toRealPath().resolve(parent.relativize(path));
    }

    @Override
    public Database open(ConnectionOptions options, Access access, String password)
            throws SQLException {
        var properties = new Properties();
        properties.setProperty("busy_timeout", Integer.toString(options.busyTimeout()));
        properties.setProperty("create", Boolean.toString(access == Access.CREATE));
        properties.setProperty("exclusive", Boolean.toString(access != Access.EXPORT));
        properties.setProperty("readOnly", Boolean.toString(access == Access.EXPORT));
        var connection = DriverManager.getConnection("jdbc:filegdb:" + options.file(), properties);
        try {
            connection.setAutoCommit(false);
            String explicit = options.parameters().get("measurements");
            boolean measurements = explicit == null || Boolean.parseBoolean(explicit);
            if (access != Access.CREATE) {
                try (var s = connection.createStatement();
                        var r =
                                s.executeQuery(
                                        "SELECT layout_version FROM "
                                                + Database.quote(Ili2dbLayout.KEY_OBJECT))) {
                    if (!r.next() || r.getInt(1) != 1 || r.next())
                        throw new DbException("Expected FileGDB layout v1");
                }
                boolean stored = storedMeasurements(connection);
                if (explicit != null && measurements != stored)
                    throw new DbException(
                            "Disabling geometry fields conflicts with the existing FileGDB layout");
                measurements = stored;
            }
            var db =
                    new Database(
                            this,
                            connection,
                            "PUBLIC",
                            access,
                            new Sql(measurements),
                            new Values(),
                            new FileGdbCatalog(),
                            new Geometry(connection));
            return db;
        } catch (SQLException | RuntimeException | Error e) {
            BackendProvider.closeAfterFailure(connection, e);
            throw e;
        }
    }

    private static boolean storedMeasurements(Connection connection) throws SQLException {
        try (var statement =
                connection.prepareStatement(
                        "SELECT setting FROM "
                                + Database.quote(Ili2dbLayout.SETTINGS)
                                + " WHERE tag=?")) {
            statement.setString(1, MEASUREMENT_SETTING);
            try (var rows = statement.executeQuery()) {
                if (!rows.next()) return true;
                String value = rows.getString(1);
                if (!("true".equals(value) || "false".equals(value)) || rows.next())
                    throw new DbException("Invalid FileGDB geometry field setting");
                return Boolean.parseBoolean(value);
            }
        }
    }

    @Override
    public void create(
            ConnectionOptions options,
            SchemaPlan plan,
            boolean indexes,
            String password,
            CancellationToken token,
            Work initial)
            throws IOException, SQLException {
        try (var db = open(options, Access.CREATE, password)) {
            install(db, plan, indexes, token);
            initial.run(db);
            token.throwIfCancellationRequested();
            db.commit();
            initial.published();
        }
    }

    @Override
    public void install(Database db, SchemaPlan plan, boolean indexes, CancellationToken token)
            throws SQLException {
        SchemaSql.apply(
                db.connection(),
                plan,
                new FileGdbSchema(plan, indexes, ((Sql) db.sql()).measurements),
                true,
                indexes,
                token);
        try (var insert =
                db.connection()
                        .prepareStatement(
                                "INSERT INTO "
                                        + db.technicalTable(Ili2dbLayout.SETTINGS)
                                        + " (tag,setting) VALUES(?,?)")) {
            insert.setString(1, MEASUREMENT_SETTING);
            insert.setString(2, Boolean.toString(((Sql) db.sql()).measurements));
            insert.executeUpdate();
        }
        FileGdbIntegrity.store(db, plan, true, token);
    }

    @Override
    public void extend(Database db, SchemaPlan plan, boolean indexes, CancellationToken token)
            throws SQLException {
        SchemaSql.apply(
                db.connection(),
                plan,
                new FileGdbSchema(plan, indexes, ((Sql) db.sql()).measurements),
                false,
                indexes,
                token);
        FileGdbIntegrity.store(db, plan, false, token);
    }

    @Override
    public PreparedStatement allocator(Database db) throws SQLException {
        return db.connection()
                .prepareStatement(
                        FileGdbSchema.allocatorQuery(db.technicalTable(Ili2dbLayout.KEY_OBJECT)));
    }

    @Override
    public void lock(Database db, LockTargets tables) {
        /* Exclusive session acquired before discovery. */
    }

    @Override
    public void finish(Connection connection, boolean commit) throws SQLException {
        if (commit && !connection.isReadOnly()) FileGdbIntegrity.validate(connection);
        if (commit) connection.commit();
        else connection.rollback();
    }

    static final class Sql extends SqlDialect {
        final boolean measurements;

        Sql(boolean measurements) {
            this.measurements = measurements;
        }

        @Override
        LayoutSettingsCodec.Format settings() {
            return FORMAT;
        }

        @Override
        String positionFunction() {
            return "instr";
        }

        @Override
        String allocatorName() {
            return Ili2dbLayout.foldedName(Ili2dbLayout.KEY_OBJECT);
        }

        @Override
        String referenceRequests(String requests) {
            return " JOIN (VALUES " + requests + ") req(slot, tid, bid)";
        }

        @Override
        String jsonParameter() {
            return "?";
        }

        @Override
        String jsonText(String field) {
            return field;
        }

        @Override
        String xmlProjection(String field) {
            return field;
        }

        @Override
        String binaryProjection(String field) {
            return field;
        }

        @Override
        String referenceArrayJoin(String field, String target, String rowId) {
            // DbArray serializes reference IDs as quoted decimal strings. Match complete tokens.
            return " JOIN (SELECT "
                    + rowId
                    + " AS ref_id FROM "
                    + target
                    + ") element"
                    + " ON position('\"' || CAST(element.ref_id AS VARCHAR) || '\"' IN "
                    + field
                    + ") > 0";
        }

        @Override
        String referenceArrayElement() {
            return "element.ref_id";
        }

        @Override
        void fetchInPages(PreparedStatement statement) {}
    }

    private static final class Values extends JdbcValues.TypedValues {
        @Override
        String auditUser(Connection connection) {
            // Local FileGDB jobs use the same OS identity as GeoPackage.
            return System.getProperty("user.name");
        }

        @Override
        void bindXml(
                PreparedStatement s, int i, guru.interlis.transfer.TransferValue.XmlFragment value)
                throws SQLException {
            s.setString(i, value.xml());
        }

        @Override
        void bindUuid(PreparedStatement s, int i, UUID value) throws SQLException {
            s.setString(i, value.toString());
        }

        @Override
        List<?> readArray(ResultSet rows, int i, DbArray binding, String context)
                throws SQLException {
            return binding.readJson(rows.getString(i), context);
        }

        @Override
        void bindArray(
                PreparedStatement s, int i, DbArray binding, List<Object> values, String context)
                throws SQLException {
            s.setString(i, values.isEmpty() ? null : binding.writeJson(values, context));
        }
    }

    private static final class Geometry extends GeometryStorage {
        private final Connection connection;

        Geometry(Connection connection) {
            super(false, false, "?");
            this.connection = connection;
        }

        @Override
        String geometryProjection(String field, DbMapping.Column column) {
            return field;
        }

        @Override
        DbMapping.Column bindColumn(String table, DbMapping.Column column, boolean legacy)
                throws SQLException {
            var meta = connection.getMetaData();
            String escape = meta.getSearchStringEscape();
            try (var rows =
                    meta.getColumns(
                            null,
                            "PUBLIC",
                            CatalogFacts.searchPattern(table, escape),
                            CatalogFacts.searchPattern(column.name(), escape))) {
                if (rows.next()) {
                    String spec = rows.getString("REMARKS");
                    if (spec != null && spec.startsWith(FileGdbSchema.geometryPrefix(column)))
                        return column;
                }
            }
            throw unsupportedGeometry(table, column);
        }
    }
}
