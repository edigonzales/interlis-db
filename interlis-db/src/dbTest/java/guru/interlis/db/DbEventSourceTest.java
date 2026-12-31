package guru.interlis.db;

import guru.interlis.db.BackendProfile.Access;
import guru.interlis.db.PostgisTestServer.Backend;
import guru.interlis.execution.CancellationToken;
import guru.interlis.transfer.TransferEvent;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import static guru.interlis.db.DbTestSupport.assertCliSuccess;
import static guru.interlis.db.DbTestSupport.assertSchemaWithIdentityColumns;
import static guru.interlis.db.DbTestSupport.scalar;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

final class DbEventSourceTest {
    private static final PostgisTestServer POSTGIS = new PostgisTestServer();

    @AfterAll
    static void stopPostgis() {
        POSTGIS.close();
    }

    @Test void headerFollowsProfileIndependentlyOfObjectIds(@TempDir Path work) throws Exception {
        var fixture = new MultiModelFixtures(work, 23);
        var db = POSTGIS.target(work.resolve("header.gpkg"), Backend.GEOPACKAGE);
        fixture.schema(db);
        assertCliSuccess(db, "import", fixture.warehouse, "one", fixture.singleWarehouse);
        var token = CancellationToken.none();
        var models = List.of(fixture.warehouse, fixture.workshop);
        try (var read = db.open(Access.EXPORT)) {
            var mapping = DbSchemaReader.read(read, models, token);
            for (var profile : List.of(DatabaseCommand.Profile.NATIVE, DatabaseCommand.Profile.ILI2GPKG)) {
                for (var ids : DatabaseCommand.IdPolicy.values()) {
                    var events = new java.util.ArrayList<TransferEvent>();
                    new DbEventSource(read, mapping, events::add, token, profile, ids)
                            .emit(models, List.of("one"), List.of(), List.of(), List.of());
                    var header = (TransferEvent.StartTransfer) events.getFirst();
                    assertEquals(profile == DatabaseCommand.Profile.NATIVE ? 1 : 2, header.models().size(), profile + " " + ids);
                }
            }
        }
    }

    @ParameterizedTest(name = "{displayName} [{0}, XTF {1}]")
    @CsvSource({"GEOPACKAGE,23", "GEOPACKAGE,24", "POSTGIS,23", "POSTGIS,24"})
    void streamsTwoSelectionsIntoOneDeliveryWithoutAWriter(Backend backend, int version, @TempDir Path work) throws Exception {
        var fixture = new MultiFileImportFixtures(work, version);
        var source = POSTGIS.target(work.resolve("source.gpkg"), backend);
        var target = POSTGIS.target(work.resolve("target.gpkg"), backend);
        // Identical physical layouts, using one compiled plan for both ends of the event stream.
        for (var db : List.of(source, target)) {
            assertSchemaWithIdentityColumns(db, fixture.model, fixture.source, "--create-import-tabs");
        }
        var input = fixture.delivery("original", fixture.basket("left", fixture.externalSurvey("s", "p", "right")),
                fixture.basket("right", fixture.place("p", "Destination")), fixture.basket("skip", fixture.survey("other")));
        assertCliSuccess(source, "import", fixture.model, "original", input);
        var token = CancellationToken.none();
        var models = List.of(fixture.model);
        var options = new ImportSession.Options("copy", "unused", ImportSession.WriteMode.IMPORT, false, true,
                new ImportSession.InputSelection(Set.of(), Set.of()), true, true, false);
        try (var read = source.open(Access.EXPORT); var write = target.open(Access.IMPORT)) {
            var mapping = DbSchemaReader.read(read, models, token);
            try (var delivery = new ImportSession(write, mapping, options, token)) {
                for (String bid : List.of("left", "right")) {
                    var receiver = delivery.input(bid);
                    new DbEventSource(read, mapping, receiver, token)
                            .emit(models, List.of(), List.of(bid), List.of(), List.of());
                    assertThrows(DbException.class, delivery::finish, "EndTransfer does not confirm end of input");
                    receiver.endOfInput();
                }
                delivery.finish();
            }
            write.commit();
        }
        try (var sql = target.connect()) {
            assertEquals("2", scalar(sql, "SELECT count(*) FROM " + target.table("t_ili2db_import")));
            assertEquals("2", scalar(sql, "SELECT count(*) FROM " + target.table("t_ili2db_basket")));
            assertEquals("s:p:Destination", scalar(sql, """
                    SELECT s.t_ili_tid || ':' || p.t_ili_tid || ':' || p.label
                    FROM %s s JOIN %s r ON r.survey_pointervalue=s.t_id JOIN %s p ON p.t_id=r.destination
                    """.formatted(target.table("survey"), target.table("pointer"), target.table("place"))));
        }
    }
}
