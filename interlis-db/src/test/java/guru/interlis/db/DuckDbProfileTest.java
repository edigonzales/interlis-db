package guru.interlis.db;

import guru.interlis.db.BackendProfile.Access;
import guru.interlis.execution.CancellationToken;
import guru.interlis.source.SourceId;
import guru.interlis.source.SourceRevision;
import guru.interlis.source.SourceText;
import guru.interlis.transfer.TransferGeometry.Coordinate;
import org.junit.jupiter.api.Test;

import java.sql.DriverManager;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Test-only DuckDB profile. No spatial extension, installation, server or implicit DDL fallback. */
final class DuckDbProfileTest {
    private static final BackendProfile DUCKDB = new BackendProfile("unregistered",
            new IdentifierRules(false, true, Integer.MAX_VALUE, Set.of(), "", "identifier limit"),
            BackendProfile.ArrayStorage.NONE, false, Set.of(Access.EXPORT), Set.of("POINT"), 2, false);

    private static DbMapping mapping(String type) {
        var source = new SourceText(new SourceId("test:/Survey.ili"), new SourceRevision(1), """
                INTERLIS 2.4;
                MODEL Survey (en) AT "https://example.org" VERSION "1" =
                  DOMAIN Position = COORD 2460000.000 .. 2870000.000, 1045000.000 .. 1310000.000;
                  TOPIC Data =
                    CLASS Place = Geometry : %s; END Place;
                  END Data;
                END Survey.
                """.formatted(type));
        return DbMapping.planNew("Survey", source, DUCKDB, false, 2056, CancellationToken.none());
    }

    @Test
    void restrictedProfileGuardsThePlanBeforeAnyMutation() throws Exception {
        var point = mapping("Position");
        var curve = mapping("POLYLINE WITH (STRAIGHTS, ARCS) VERTEX Position");
        try (var connection = DriverManager.getConnection("jdbc:duckdb:"); var sql = connection.createStatement()) {
            // A known WKB fixture and an explicit EPSG column, independent of any spatial extension.
            sql.execute("CREATE TABLE place AS SELECT 1 AS t_id, 2056 AS epsg, "
                    + "from_hex('01010000000000002020d6434100000020804f3241') AS ageometry");
            for (var intent : Set.of(Access.CREATE, Access.EXTEND, Access.DELETE, Access.UPDATE, Access.REPLACE)) {
                var failure = assertThrows(DbException.class, () -> {
                    DUCKDB.validate(intent, point, false);
                    sql.execute("DROP TABLE place");
                });
                assertTrue(failure.getMessage().contains(intent.toString()), failure::getMessage);
                assertTrue(failure.getMessage().contains(intent == Access.CREATE || intent == Access.EXTEND
                        ? "atomic schema" : "incoming reference"), failure::getMessage);
            }
            var unsupported = assertThrows(DbException.class, () -> DUCKDB.validate(Access.EXPORT, curve, false));
            assertTrue(unsupported.getMessage().contains("COMPOUNDCURVE at Survey.Data.Place.Geometry"), unsupported::getMessage);
            DUCKDB.validate(Access.EXPORT, point, false);
            var table = point.tables().getFirst();
            var column = table.columns().getFirst();
            try (var rows = sql.executeQuery("SELECT t_id, epsg, " + Database.quote(column.name())
                    + " FROM " + Database.quote(table.name()))) {
                assertTrue(rows.next());
                assertEquals(1, rows.getLong(1));
                assertEquals(column.epsgCode(), rows.getInt(2));
                var value = (Coordinate) GeometryBinary.decode(rows.getBytes(3), false, column.srsId(),
                        column.kind(), column.dimensions());
                assertEquals(2600000.25, value.ordinates().getFirst().exactValue().doubleValue());
                assertEquals(1200000.125, value.ordinates().getLast().exactValue().doubleValue());
            }
        }
    }

    @Test
    void registryRejectsDuplicatesAndUnregisteredTargets() {
        assertThrows(IllegalArgumentException.class, () -> new BackendRegistry(new PostgisBackend(), new PostgisBackend()));
        var options = new BackendRegistry.ConnectionOptions(null, "jdbc:duckdb:", null, null);
        assertThrows(DbException.class, () -> BackendRegistry.STANDARD.bind(DUCKDB.id(), options));
    }
}
