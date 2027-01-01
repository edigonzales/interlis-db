package guru.interlis.db;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static guru.interlis.db.DbTestSupport.scalar;
import static org.junit.jupiter.api.Assertions.*;

final class PhysicalOrderTest extends DistributionJob {
    private static final PostgisTestServer SERVER = new PostgisTestServer();
    @AfterAll static void close() { SERVER.close(); }
    PhysicalOrderTest() { super(SERVER); }

    @Test void postgis() throws Exception {
        setup(true, "physical", "ReferenceExt24.ili");
        for (boolean original : List.of(true, true, true, false)) {
            db = db.peer("job" + sequence);
            run(original, 0, "--schemaimport", "--models", "ReferenceExt24", "ReferenceExt24.ili");
            try (var sql = db.connect(); var statement = sql.createStatement()) {
                for (String name : List.of("catarrayuno_liste", "catarraydue_liste")) {
                    String table = db.table(name);
                    statement.executeUpdate("INSERT INTO " + table + " VALUES (1,2,3,4,5)");
                    var positions = List.of(scalar(sql, "SELECT liste_itemone FROM " + table),
                            scalar(sql, "SELECT liste_itemtwo FROM " + table));
                    // ili2pg 5.5.2 can enumerate these two target classes in either order.
                    if (original) {
                        assertEquals(List.of("4", "5"), positions.stream().sorted().toList(), table);
                    } else {
                        assertEquals(List.of("5", "4"), positions, table);
                    }
                }
                statement.execute("SET enable_seqscan=off");
                for (String condition : List.of("t_ili2db_attrname WHERE colowner='itemone' AND sqlname='one'",
                        "t_ili2db_model WHERE modelname='ReferenceExt24' AND iliversion='2.4'")) {
                    var parts = condition.split(" WHERE ");
                    try (var plan = statement.executeQuery("EXPLAIN SELECT * FROM " + db.table(parts[0]) + " WHERE " + parts[1])) {
                        var text = new StringBuilder();
                        while (plan.next()) text.append(plan.getString(1));
                        assertTrue(text.toString().contains("Index Cond"), text.toString());
                    }
                }
            }
        }
    }
}
