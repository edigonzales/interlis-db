package guru.interlis.db;

import guru.interlis.db.Ili2dbLayout.AttributeTransformation;
import guru.interlis.db.Ili2dbLayout.SchemaOption;
import guru.interlis.db.LayoutSettingsCodec.Settings;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class LayoutSettingsCodecTest {
    @Test
    void roundTripsAllWritableFlagsAndProfiles() {
        var options = EnumSet.allOf(SchemaOption.class);
        options.remove(SchemaOption.SCALAR_TEXT);
        var transformations = EnumSet.allOf(AttributeTransformation.class);
        transformations.remove(AttributeTransformation.EXPANDED_ARRAY);
        for (boolean gpkg : List.of(false, true)) {
            for (var profile : DbInheritance.Profile.values()) {
                for (var lookup : DbEnumOptions.Lookup.values()) {
                    var settings = new Settings(gpkg, "EPSG", 2056, null, false, true,
                            Optional.of(new DbCrsPair.Models("Original", "Alternate")), true, true, profile, true,
                            transformations, new DbEnumOptions(true, true, true, lookup), options, "rowkey", true, SqlNames.Naming.DEFAULT);
                    assertRoundTrip(settings, gpkg);
                }
            }
            for (var flags : List.of(Set.<SchemaOption>of(), Set.of(SchemaOption.SCALAR_TEXT))) {
                assertRoundTrip(new Settings(!gpkg, "EPSG", 21781, null, false, false, Optional.empty(), false, false,
                        DbInheritance.Profile.NEW_CLASS, false, Set.of(), DbEnumOptions.DEFAULT, flags, "t_id", false,
                        new SqlNames.Naming(20, true, List.of("de", "it"), true)), gpkg);
            }
        }
    }

    private static void assertRoundTrip(Settings settings, boolean gpkg) {
        var format = gpkg ? GeoPackageBackend.FORMAT : PostgisBackend.FORMAT;
        var encoded = LayoutSettingsCodec.encode(settings, format);
        assertEquals(settings, LayoutSettingsCodec.decode(encoded, format, List.of("Original")));
    }

    @Test
    void readsSparseIli2gpkgSettingsWithoutInventingMissingFlags() {
        // ili2gpkg 5.5.2 with --noSmartMapping --createBasketCol --createTidCol --createFk.
        var settings = LayoutSettingsCodec.decode(Map.of(
                "ch.ehi.ili2db.sender", "ili2gpkg-5.5.2-4607cc3a1171ed8a885ed83076c197a12559b41f",
                "ch.ehi.ili2db.TidHandling", "property",
                "ch.ehi.ili2db.BasketHandling", "readWrite",
                "ch.ehi.ili2db.createForeignKey", "yes",
                "ch.ehi.ili2db.defaultSrsAuthority", "EPSG",
                "ch.ehi.ili2db.maxSqlNameLength", "60",
                "ch.ehi.ili2db.geomAttrPerTable", "oneGeomAttrPerTable"), GeoPackageBackend.FORMAT, List.of("Example"));
        assertEquals(Set.of(SchemaOption.TID_COLUMN, SchemaOption.BASKET_COLUMN, SchemaOption.FOREIGN_KEY),
                settings.schemaOptions());
        assertEquals(DbInheritance.Profile.NEW_CLASS, settings.inheritance());
        assertEquals(0, settings.defaultEpsg());
        assertTrue(settings.splitGeometries());
        assertFalse(settings.sqlEnableNull());
        assertTrue(settings.transformations().isEmpty());
    }

    @Test
    void distinguishesLegacyHeadersAndRejectsUnsupportedTransformationValues() {
        var values = new HashMap<String, String>();
        values.put("ch.ehi.ili2db.defaultSrsAuthority", "EPSG");
        values.put("ch.ehi.ili2db.sender", "ili2gpkg-5.5.1");
        assertFalse(LayoutSettingsCodec.decode(values, GeoPackageBackend.FORMAT, List.of()).referenceEpsgHeader());
        values.put("ch.ehi.ili2db.sender", "ili2gpkg-5.5.2");
        assertTrue(LayoutSettingsCodec.decode(values, GeoPackageBackend.FORMAT, List.of()).referenceEpsgHeader());
        values.put("ch.ehi.ili2db.multiPointTrafo", "invalid");
        assertThrows(DbException.class, () -> LayoutSettingsCodec.decode(values, GeoPackageBackend.FORMAT, List.of()));
    }
}
