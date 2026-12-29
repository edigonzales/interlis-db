package guru.interlis.db;

import guru.interlis.execution.CancellationToken;
import org.sqlite.SQLiteConfig;
import org.sqlite.SQLiteOpenMode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;

/** Builds the ili2gpkg container and publishes the completed database to a new path. */
final class GeoPackageSchema {
    private GeoPackageSchema() { }

    static void create(Path target, SchemaPlan plan, boolean createGeometryIndexes, CancellationToken token) throws IOException, SQLException {
        create(target, plan, createGeometryIndexes, token, db -> { }, 5000);
    }

    static void create(Path target, SchemaPlan plan, boolean createGeometryIndexes, CancellationToken token,
                       BackendProvider.Work initial, int busyTimeout) throws IOException, SQLException {
        token.throwIfCancellationRequested();
        Path destination = target.toAbsolutePath().normalize();
        if (Files.exists(destination, LinkOption.NOFOLLOW_LINKS)) {
            throw new DbException("GeoPackage already exists: " + destination);
        }
        Path temporary = Files.createTempFile(destination.getParent(), ".interlis-db-", ".gpkg");
        try {
            build(temporary, plan, createGeometryIndexes, token, initial, busyTimeout);
            token.throwIfCancellationRequested();
            try {
                // Linking publishes the completed file without overwriting a concurrent target.
                Files.createLink(destination, temporary);
                initial.published();
            } catch (UnsupportedOperationException failure) {
                throw new IOException("File system does not support publishing a new GeoPackage without replacing existing files",
                        failure);
            }
        } catch (IOException | SQLException | RuntimeException failure) {
            try {
                Files.deleteIfExists(temporary);
            } catch (IOException cleanup) {
                failure.addSuppressed(cleanup);
            }
            throw failure;
        }
        try {
            Files.delete(temporary);
        } catch (IOException failure) {
            throw new IOException("GeoPackage was created but temporary file cleanup failed: " + temporary, failure);
        }
    }

    private static void build(Path file, SchemaPlan plan, boolean createGeometryIndexes, CancellationToken token, BackendProvider.Work initial, int busyTimeout) throws IOException, SQLException {
        var config = new SQLiteConfig();
        config.resetOpenMode(SQLiteOpenMode.CREATE);
        config.enforceForeignKeys(true);
        config.setBusyTimeout(busyTimeout);
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + file.toUri(), config.toProperties());
             var transaction = connection.createStatement()) {
            transaction.execute("BEGIN IMMEDIATE");
            try (var db = new GeoPackageBackend().session(connection, BackendProfile.Access.CREATE)) {
                bootstrap(transaction, plan.splitGeometries(), token);
                checkSrs(connection, plan, token);
                SchemaSql.apply(connection, plan, new SchemaDialect.GeoPackage(plan.enumOptions()), true,
                        createGeometryIndexes, token);
                registerContents(connection, plan, true, createGeometryIndexes, token);
                token.throwIfCancellationRequested();
                initial.run(db);
                token.throwIfCancellationRequested();
                db.commit();
            }
        }
    }

    static void addModels(Database db, SchemaPlan plan, boolean createGeometryIndexes, CancellationToken token)
            throws SQLException {
        checkSrs(db.connection(), plan, token);
        SchemaSql.apply(db.connection(), plan, new SchemaDialect.GeoPackage(plan.enumOptions()), false,
                createGeometryIndexes, token);
        registerContents(db.connection(), plan, false, createGeometryIndexes, token);
    }

    private static void bootstrap(Statement statement, boolean singleGeometry, CancellationToken token) throws IOException, SQLException {
        for (String sql : bootstrapSql(singleGeometry).split(";\\R")) {
            token.throwIfCancellationRequested();
            if (!sql.isBlank()) statement.execute(sql);
        }
    }

    static String bootstrapSql(boolean singleGeometry) throws IOException {
        try (var resource = GeoPackageSchema.class.getResourceAsStream("bootstrap-gpkg.sql")) {
            if (resource == null) throw new IOException("Missing GeoPackage bootstrap resource");
            return new String(resource.readAllBytes(), StandardCharsets.UTF_8)
                    .replace("/* geometry uniqueness */", singleGeometry ? "CONSTRAINT uk_gc_table_name UNIQUE (table_name)," : "");
        }
    }

    private static void checkSrs(Connection connection, SchemaPlan plan, CancellationToken token) throws SQLException {
        try (var statement = connection.prepareStatement("""
                SELECT srs_id FROM gpkg_spatial_ref_sys
                WHERE srs_id = ? AND organization = 'EPSG' AND organization_coordsys_id = ?
                """)) {
            for (int epsg : plan.geometryEpsgCodes()) {
                token.throwIfCancellationRequested();
                statement.setInt(1, epsg);
                statement.setInt(2, epsg);
                try (var rows = statement.executeQuery()) {
                    if (!rows.next()) throw new DbException("GeoPackage is missing the EPSG:" + epsg + " SRS");
                }
            }
        }
    }

    private static void registerContents(Connection connection, SchemaPlan plan, boolean newSchema, boolean createGeometryIndexes,
                                         CancellationToken token)
            throws SQLException {
        try (var attributes = connection.prepareStatement("""
                 INSERT INTO gpkg_contents (table_name, data_type, identifier, description)
                 VALUES (?, 'attributes', ?, ?)
                 """);
             var feature = connection.prepareStatement("""
                 INSERT INTO gpkg_contents
                     (table_name, data_type, identifier, description, min_x, min_y, max_x, max_y, srs_id)
                 VALUES (?, 'features', ?, ?, ?, ?, ?, ?, ?)
                 """);
             var geometry = connection.prepareStatement("""
                 INSERT INTO gpkg_geometry_columns (table_name, column_name, geometry_type_name, srs_id, z, m)
                 VALUES (?, ?, ?, ?, ?, 0)
                 """);
             var extension = connection.prepareStatement("""
                 INSERT INTO gpkg_extensions (table_name, column_name, extension_name, definition, scope)
                 VALUES (?, ?, ?, 'https://www.geopackage.org/spec131/#extension_geometry_types',
                         'read-write')
                 """)) {
            if (newSchema) {
                for (String table : Ili2dbLayout.METADATA_TABLES) {
                    token.throwIfCancellationRequested();
                    registerAttributes(attributes, table);
                }
                registerAttributes(attributes, Ili2dbLayout.KEY_OBJECT);
                if (plan.schemaOptions().contains(Ili2dbLayout.SchemaOption.IMPORT_TABS)) {
                    registerAttributes(attributes, Ili2dbLayout.IMPORT_RUN);
                    registerAttributes(attributes, Ili2dbLayout.IMPORT_BASKET);
                }
                if (plan.schemaOptions().contains(Ili2dbLayout.SchemaOption.META_INFO)) {
                    registerAttributes(attributes, Ili2dbLayout.META_ATTRS);
                }
            }
            for (var lookup : plan.enumLookups()) {
                token.throwIfCancellationRequested();
                if (lookup.create()) registerAttributes(attributes, lookup.table());
            }
            var descriptions = new java.util.HashMap<String, String>();
            for (var table : plan.addedTables()) {
                descriptions.put(table.name(), plan.documentation(table.object().symbol()));
            }
            for (String table : plan.addedStorageTables()) {
                token.throwIfCancellationRequested();
                var geometries = plan.geometryColumns().get(table);
                if (geometries == null) {
                    registerAttributes(attributes, table, descriptions.get(table));
                } else {
                    registerFeature(feature, table, geometries.getFirst(), descriptions.get(table));
                    for (var spatial : geometries) {
                        token.throwIfCancellationRequested();
                        var column = spatial.column();
                        registerGeometry(geometry, table, column);
                        if (createGeometryIndexes) GeoPackageRtree.create(connection, table, column.name(), plan.names().rowId());
                        var kind = column.kind();
                        if (column.geometryEncoding() == DbMapping.GeometryEncoding.STANDARD
                                && (kind == DbMapping.Kind.POLYLINE || kind == DbMapping.Kind.SURFACE
                                    || kind == DbMapping.Kind.MULTICURVE || kind == DbMapping.Kind.MULTISURFACE)) {
                            extension.setString(1, table);
                            extension.setString(2, column.name());
                            extension.setString(3, "gpkg_geom_" + column.geometryType());
                            extension.executeUpdate();
                        }
                    }
                }
            }
        }
    }

    private static void registerAttributes(PreparedStatement statement, String table) throws SQLException {
        registerAttributes(statement, table, null);
    }

    private static void registerAttributes(PreparedStatement statement, String table, String description) throws SQLException {
        statement.setString(1, table);
        statement.setString(2, table);
        statement.setString(3, description);
        statement.executeUpdate();
    }

    private static void registerFeature(PreparedStatement contents, String table, SchemaPlan.GeometryColumn spatial, String description)
            throws SQLException {
        contents.setString(1, table);
        contents.setString(2, table);
        contents.setString(3, description);
        contents.setObject(4, spatial.minX());
        contents.setObject(5, spatial.minY());
        contents.setObject(6, spatial.maxX());
        contents.setObject(7, spatial.maxY());
        contents.setInt(8, spatial.column().srsId());
        contents.executeUpdate();
    }

    private static void registerGeometry(PreparedStatement geometry, String table, DbMapping.Column column)
            throws SQLException {
        geometry.setString(1, table);
        geometry.setString(2, column.name());
        geometry.setString(3, column.geometryType());
        geometry.setInt(4, column.srsId());
        geometry.setInt(5, column.dimensions() - 2);
        geometry.executeUpdate();
    }
}
