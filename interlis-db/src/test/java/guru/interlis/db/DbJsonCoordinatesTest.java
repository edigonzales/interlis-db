package guru.interlis.db;

import guru.interlis.model.CollectionKind;
import guru.interlis.transfer.TransferGeometry.MultiCoordinate;
import guru.interlis.transfer.TransferValue.Repeated;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

final class DbJsonCoordinatesTest {
    @Test void rejectsCorruptCoordinatesAndEmptyMultiPoints() {
        var single = new DbJsonCoordinates(CollectionKind.LIST, 2, false);
        for (String invalid : List.of("""
                {"@type":[],"C1":1,"C2":2}
                """, """
                {"@type":"COORD","C1":1,"C1":3,"C2":2}
                """, """
                {"@type":"COORD","C1":1,"C2":2,"C3":3}
                """)) assertThrows(DbException.class, () -> single.decode(invalid, "Point"));
        var multi = new DbJsonCoordinates(CollectionKind.BAG, 2, true);
        assertThrows(DbException.class, () -> multi.decode("""
                {"coord":[],"@type":"MULTICOORD"}
                """, "Marks"));
        var empty = new MultiCoordinate(List.of());
        assertThrows(DbException.class, () -> multi.encode(new Repeated(CollectionKind.BAG, List.of(empty)), "Marks"));
    }
}
