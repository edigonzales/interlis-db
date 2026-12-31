package guru.interlis.db;

import guru.interlis.db.BackendProfile.Access;
import guru.interlis.db.PostgisTestServer.Backend;
import guru.interlis.execution.CancellationToken;
import guru.interlis.transfer.TransferGeometry.Coordinate;
import guru.interlis.transfer.TransferValue.NumberValue;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.List;

import static guru.interlis.db.DbTestSupport.assertSchemaWithIdentityColumns;
import static guru.interlis.db.DbTestSupport.execute;
import static guru.interlis.db.DbTestSupport.scalar;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class BackendContractTest {
    private static final PostgisTestServer SERVER = new PostgisTestServer();

    @TempDir Path work;

    @AfterAll static void closeServer() { SERVER.close(); }

    @Test
    @org.junit.jupiter.api.condition.EnabledIfSystemProperty(named = "duckdbSpatial", matches = "true")
    void registerAdditionalProviderAndRollBackWithoutAnotherLauncher() throws Exception {
        var registry = new BackendRegistry(new GeoPackageBackend(), new PostgisBackend(), new DuckDbBackend());
        var file = work.resolve("contract.duckdb");
        try (var sql = java.sql.DriverManager.getConnection("jdbc:duckdb:" + file);
             var statement = sql.createStatement()) {
            statement.execute("CREATE TABLE marker (id INTEGER)");
        }
        var parsed = CommandLineParser.parse("validate", "--backend", "duckdb", "--db-file", file.toString(),
                "--model", "Contract");
        var target = CommandTarget.resolve(registry, parsed, java.util.Map.of(), null).target();
        assertEquals("main", target.options().schema());
        try (var writer = target.open(Access.IMPORT, null)) {
            execute(writer.connection(), "INSERT INTO marker VALUES (1)");
        }
        try (var reader = target.open(Access.EXPORT, null)) {
            assertEquals("0", scalar(reader.connection(), "SELECT count(*) FROM marker"));
        }
    }

    @Test
    void existingFileAccessNeverCreatesAnEmptyGeoPackage() {
        var target = BackendTestFactory.isolated(work.resolve("missing.gpkg"), Backend.GEOPACKAGE, SERVER);
        for (var access : List.of(Access.EXPORT, Access.IMPORT, Access.EXTEND)) {
            assertThrows(SQLException.class, () -> {
                try (var session = target.open(access)) {
                    throw new AssertionError("Opened missing file with " + session.access());
                }
            });
            assertFalse(Files.exists(target.file));
        }
    }

    @ParameterizedTest
    @EnumSource(Backend.class)
    void exportRejectsWrites(Backend backend) throws Exception {
        var target = BackendTestFactory.isolated(work.resolve("export.gpkg"), backend, SERVER);
        var fixture = new BaseDbFixture(work, 24);
        assertSchemaWithIdentityColumns(target, fixture.model(), fixture.source());
        try (var session = target.open(Access.EXPORT)) {
            var connection = session.connection();
            assertTrue(connection.isReadOnly());
            var error = assertThrows(SQLException.class, () -> execute(connection, "INSERT INTO "
                    + session.technicalTable(Ili2dbLayout.DATASET) + " (t_id, datasetname) VALUES (1, 'blocked')"));
            if (backend == Backend.GEOPACKAGE) assertEquals(8, error.getErrorCode());
            else assertEquals("25006", error.getSQLState());
        }
    }

    @ParameterizedTest
    @EnumSource(Backend.class)
    void geometryParametersKeysRollbackAndSessionLifetime(Backend backend) throws Exception {
        var target = BackendTestFactory.isolated(work.resolve("contract.gpkg"), backend, SERVER);
        var fixture = new BaseDbFixture(work, 24);
        assertSchemaWithIdentityColumns(target, fixture.model(), fixture.source());
        var session = target.open(Access.IMPORT);
        var connection = session.connection();
        try (session) {
            var mapping = DbSchemaReader.read(session, List.of(fixture.model()), CancellationToken.none());
            var column = mapping.tables().stream().flatMap(table -> table.columns().stream())
                    .filter(field -> field.slot().name().declared().toString().equals("BaseMapping24.Data.Place.Geometry"))
                    .findFirst().orElseThrow();
            var spatial = session.geometry();
            int width = backend == Backend.GEOPACKAGE ? 1 : 2;
            assertEquals(width, spatial.parameterCount());
            String query = "SELECT " + spatial.geometryProjection("v", column)
                    + " FROM (SELECT " + spatial.geometryParameter() + " AS v) sample";
            try (var statement = connection.prepareStatement(query)) {
                var point = new Coordinate(List.of(number("2600000.25"), number("1200000.125")));
                assertEquals(width + 1, spatial.bindGeometry(statement, 1, "place", column, point));
                try (var rows = statement.executeQuery()) {
                    assertTrue(rows.next());
                    assertEquals(point, spatial.readGeometry(rows, 1, column));
                }
            }
            long first = session.nextId();
            assertTrue(session.nextId() > first);
            execute(connection, "INSERT INTO " + session.technicalTable(Ili2dbLayout.DATASET)
                    + " (t_id, datasetname) VALUES (" + first + ", 'rolled-back')");
        }
        assertTrue(connection.isClosed());
        try (var retry = target.open(Access.UPDATE)) {
            assertEquals("0", scalar(retry.connection(), "SELECT count(*) FROM " + retry.technicalTable(Ili2dbLayout.DATASET)));
            retry.commit();
        }
    }

    private static NumberValue number(String value) {
        return new NumberValue(value, new BigDecimal(value));
    }
}
