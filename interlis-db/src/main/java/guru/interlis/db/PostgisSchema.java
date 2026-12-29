package guru.interlis.db;

import guru.interlis.execution.CancellationToken;

import java.sql.Connection;
import java.sql.SQLException;

import static guru.interlis.db.Database.quote;
import static guru.interlis.db.LayoutSettingsCodec.UUID_DEFAULT;

/** PostgreSQL schema lifecycle and extension checks before DDL. */
final class PostgisSchema {
    private PostgisSchema() { }

    static void extend(Database db, SchemaPlan plan, boolean indexes, CancellationToken token) throws SQLException {
        SchemaSql.apply(db.connection(), plan, postgresDialect(db, plan, token), false, indexes, token);
        comments(db, plan, token);
    }

    static void create(Database db, SchemaPlan plan, boolean createGeometryIndexes, CancellationToken token) throws SQLException {
        create(db, plan, createGeometryIndexes, token, false);
    }

    static void create(Database db, SchemaPlan plan, boolean createGeometryIndexes, CancellationToken token,
                       boolean reuseNamespace) throws SQLException {
        String schema = db.schema();
        checkPostgresSchemaName(db.connection(), schema);
        var dialect = postgresDialect(db, plan, token);
        try (var statement = db.connection().createStatement()) {
            // Only the namespace may already exist. Every CREATE TABLE remains exclusive, so a
            // concurrent installation or a partially present layout aborts before any data is removed.
            statement.execute("CREATE SCHEMA " + (reuseNamespace ? "IF NOT EXISTS " : "") + quote(schema));
        } catch (SQLException failure) {
            if ("42P06".equals(failure.getSQLState()) || "23505".equals(failure.getSQLState())) {
                throw new DbException("PostgreSQL schema already exists: " + schema, failure);
            }
            throw failure;
        }
        SchemaSql.apply(db.connection(), plan, dialect, true, createGeometryIndexes, token);
        comments(db, plan, token);
    }

    private static void comments(Database db, SchemaPlan plan, CancellationToken token) throws SQLException {
        try (var statement = db.connection().createStatement()) {
            statement.execute("SET LOCAL standard_conforming_strings = on");
            for (String command : commentSql(db, plan, token)) statement.execute(command);
        }
    }

    static java.util.List<String> commentSql(Database db, SchemaPlan plan, CancellationToken token) {
        var commands = new java.util.ArrayList<String>();
        for (var table : plan.addedTables()) {
            token.throwIfCancellationRequested();
            var name = db.table(table.name());
            String doc = plan.documentation(table.object().symbol());
            if (doc != null) commands.add("COMMENT ON TABLE " + name + " IS " + SchemaSql.literal(doc));
            for (var column : table.columns()) {
                var text = plan.documentation(column.slot().symbol());
                if (text != null && column.physicalNames().contains(column.name())) {
                    commands.add("COMMENT ON COLUMN " + name + "." + quote(column.name()) + " IS " + SchemaSql.literal(text));
                }
            }
        }
        return commands;
    }

    private static SchemaDialect postgresDialect(Database db, SchemaPlan plan, CancellationToken token) throws SQLException {
        for (int epsg : plan.geometryEpsgCodes()) {
            token.throwIfCancellationRequested();
            checkPostgresSrs(db, epsg);
        }
        if (plan.addedTables().stream().anyMatch(DbMapping.Table::uuidIdentity)) requireUuidDefault(db.connection());
        return new SchemaDialect.Postgres(db.schema(), db.sql(), plan.enumOptions(), plan.sequence());
    }

    private static void checkPostgresSchemaName(Connection connection, String schema) throws SQLException {
        // ili2pg addresses the target schema using an unquoted identifier.
        if (schema.length() > 63 || !schema.matches("[a-z_][a-z0-9_$]*")) {
            throw new DbException("Expected a lowercase unquoted PostgreSQL schema name of at most 63 characters");
        }
        try (var statement = connection.prepareStatement(
                "SELECT word FROM pg_catalog.pg_get_keywords() WHERE word = ? AND catcode IN ('R', 'T')")) {
            statement.setString(1, schema);
            try (var rows = statement.executeQuery()) {
                if (rows.next()) throw new DbException("PostgreSQL schema name is a reserved word: " + schema);
            }
        }
    }

    private static void requireUuidDefault(Connection connection) throws SQLException {
        try (var statement = connection.prepareStatement("SELECT pg_catalog.to_regprocedure(?)")) {
            statement.setString(1, UUID_DEFAULT);
            try (var rows = statement.executeQuery()) {
                if (!rows.next() || rows.getString(1) == null) {
                    throw new DbException("UUID identity columns require uuid_generate_v4() from the PostgreSQL uuid-ossp extension");
                }
            }
        }
    }

    private static void checkPostgresSrs(Database db, int epsg) throws SQLException {
        String sql = "SELECT srid FROM " + db.sql().extensionObject("spatial_ref_sys")
                + " WHERE srid = ? AND auth_name = 'EPSG' AND auth_srid = ?";
        try (var statement = db.connection().prepareStatement(sql)) {
            statement.setInt(1, epsg);
            statement.setInt(2, epsg);
            try (var rows = statement.executeQuery()) {
                if (!rows.next()) throw new DbException("PostGIS is missing the EPSG:" + epsg + " SRS");
            }
        }
    }
}
