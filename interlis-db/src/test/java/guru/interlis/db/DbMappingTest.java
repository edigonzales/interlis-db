package guru.interlis.db;

import guru.interlis.execution.CancellationToken;
import guru.interlis.model.NumericType;
import guru.interlis.source.SourceId;
import guru.interlis.source.SourceRevision;
import guru.interlis.source.SourceText;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class DbMappingTest {
    @Test
    void distinguishesLegacyCommentFromUnreadableModel(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir)
            throws Exception {
        var bad = java.nio.file.Files.write(dir.resolve("Broken.ili"), new byte[]{(byte) 0xff});
        String source = "/* FÜR */\nINTERLIS 2.3; MODEL Example AT \"https://example.org\" VERSION \"1\" = END Example.";
        var valid = java.nio.file.Files.writeString(dir.resolve("Library.ili"), source, java.nio.charset.StandardCharsets.ISO_8859_1);
        assertEquals(source, SchemaSources.readSource(valid).text());
        var unreadable = new ArrayList<String>();
        assertEquals(valid, ModelSelection.locate("Example", dir, CancellationToken.none(), unreadable));
        assertEquals(List.of("Broken.ili"), unreadable);
        var rejection = assertThrows(DbException.class, () -> SchemaSources.readSource(bad));
        assertTrue(rejection.getMessage().contains("Invalid UTF-8 in model file Broken.ili"));
    }

    @Test
    void orderedReferencesKeepTheOriginalSelectAndParameterOrder() {
        for (String version : List.of("2.3", "2.4")) {
            var source = new SourceText(new SourceId("test:/Ordered.ili"), new SourceRevision(1), """
                    INTERLIS %s;
                    MODEL Ordered (en) AT "https://example.org" VERSION "1" =
                      TOPIC Data =
                        CLASS Member = END Member;
                        CLASS Team = END Team;
                        ASSOCIATION Membership =
                          Member (ORDERED) -- {0..*} Member;
                          Team (ORDERED) -- {0..*} Team;
                        END Membership;
                        CLASS Folder = END Folder;
                        CLASS Document = END Document;
                        ASSOCIATION Filing =
                          WrittenIn -- {0..1} Folder;
                          Documents (ORDERED) -- {0..*} Document;
                        END Filing;
                      END Data;
                    END Ordered.
                    """.formatted(version));
            for (boolean gpkg : List.of(false, true)) {
                var mapping = DbMapping.planNew("Ordered", source, gpkg ? GeoPackageBackend.PROFILE : PostgisBackend.PROFILE, false, 2056, CancellationToken.none());
                var columns = mapping.tables().stream().flatMap(table -> table.columns().stream())
                        .filter(column -> column.positionColumn().isPresent()).toList();
                assertEquals(List.of("amember", "team", "writtenin"), columns.stream().map(DbMapping.Column::name).sorted().toList());
                for (var column : columns) {
                    var binding = mapping.referenceBinding(column);
                    var fields = new ArrayList<String>();
                    binding.appendProjection(fields, "src", "dst", "dst.t_ili_tid", null);
                    String key = column.name();
                    String sequence = key + (gpkg ? "_T_Seq" : "_t_seq");
                    assertEquals("src.\"" + key + "\", dst.t_ili_tid, src.\"" + sequence + "\"", String.join(", ", fields));
                    assertEquals(3, binding.readWidth());
                    assertEquals(List.of(key, sequence), binding.writeColumns());
                }
            }
        }
    }

    @Test
    void rejectsEnumerationOverridesWithItfCodes() {
        for (String version : List.of("2.3", "2.4")) {
            var source = new SourceText(new SourceId("test:/Readings.ili"), new SourceRevision(1), """
                    INTERLIS %s;
                    MODEL Readings (en) AT "https://example.org" VERSION "2026-11-25" =
                      TOPIC Data =
                        CLASS Meter = State : (idle, active); END Meter;
                        CLASS SmartUnit EXTENDS Meter =
                          State (EXTENDED) : (active(ready), paused);
                        END SmartUnit;
                      END Data;
                    END Readings.
                    """.formatted(version));
            var token = CancellationToken.none();
            var plan = DbModelSources.compile(List.of("Readings"), List.of(source), "test model", token).plan();
            var options = new DbEnumOptions(true, false, false, DbEnumOptions.Lookup.NONE);
            var rejected = assertThrows(DbException.class, () -> DbMapping.planNew(plan, PostgisBackend.PROFILE, false, DbMapping.CrsDefaults.parse(2056, null), false,
                    Optional.empty(), new SqlNames(), DbInheritance.Profile.NEW_CLASS, Set.of(), false, options,
                    Set.of(), false, token));
            assertTrue(rejected.getMessage().contains("extended attribute in inheritance at Readings.Data.SmartUnit.State"),
                    rejected::getMessage);
        }
    }

    @Test
    void copiesInheritedNumericOverrideInDeclaringClassOrderInSmart2() {
        for (String version : List.of("2.3", "2.4")) {
            var source = new SourceText(new SourceId("test:/Readings.ili"), new SourceRevision(1), """
                    INTERLIS %s;
                    MODEL Readings (en) AT "https://example.org" VERSION "2026-11-25" =
                      TOPIC Data =
                        CLASS Meter =
                          Counter : 0..100;
                          Label : TEXT*16;
                          Tilt : -90.00..90.00;
                        END Meter;
                        CLASS SmartUnit EXTENDS Meter =
                          Badge : TEXT*12;
                          Counter (EXTENDED) : 0..49;
                          Tilt (EXTENDED) : -9.99..9.99;
                        END SmartUnit;
                        CLASS SpecializedUnit EXTENDS SmartUnit =
                          Plug : TEXT*12;
                        END SpecializedUnit;
                      END Data;
                    END Readings.
                    """.formatted(version));
            var token = CancellationToken.none();
            var plan = DbModelSources.compile(List.of("Readings"), List.of(source), "test model", token).plan();
            var mapping = DbMapping.planNew(plan, PostgisBackend.PROFILE, false, DbMapping.CrsDefaults.parse(2056, null), false, Optional.empty(), new SqlNames(),
                    DbInheritance.Profile.SMART2, Set.of(), false, DbEnumOptions.DEFAULT, Set.of(), false, token);
            var concrete = mapping.tables().stream().filter(table -> table.name().equals("specializedunit"))
                    .findFirst().orElseThrow();
            assertEquals(List.of("plug", "badge", "counter", "tilt", "label"),
                    concrete.columns().stream().map(DbMapping.Column::name).toList());
            assertEquals("Readings.Data.SmartUnit.Counter", concrete.columns().get(2).slot().name().declared().toString());
            var tilt = (NumericType) concrete.columns().get(3).effectiveType().orElseThrow();
            assertEquals(new DbDecimal(3, 2), DbDecimal.describe(tilt));
        }
    }

    @Test
    void rejectsIntegerOverrideWithDifferentStorageKind() {
        for (String version : List.of("2.3", "2.4")) {
            var source = new SourceText(new SourceId("test:/Readings.ili"), new SourceRevision(1), """
                    INTERLIS %s;
                    MODEL Readings (en) AT "https://example.org" VERSION "2026-11-25" =
                      TOPIC Data =
                        CLASS Reading =
                          Value : 0 .. 5000000000;
                        END Reading;
                        CLASS LocalReading EXTENDS Reading =
                          Value (EXTENDED) : 0 .. 49;
                        END LocalReading;
                      END Data;
                    END Readings.
                    """.formatted(version));
            var rejected = assertThrows(DbException.class,
                    () -> DbMapping.planNew("Readings", source, PostgisBackend.PROFILE, false, 2056, CancellationToken.none()));
            assertTrue(rejected.getMessage().contains("extended attribute in inheritance at Readings.Data.LocalReading.Value"),
                    rejected::getMessage);
        }
    }

    @Test
    void rejectsDecimalOverrideWithDifferentScale() {
        var source = new SourceText(new SourceId("test:/Readings.ili"), new SourceRevision(1), """
                INTERLIS 2.3;
                MODEL Readings (en) AT "https://example.org" VERSION "2026-11-25" =
                  TOPIC Data =
                    CLASS Reading =
                      Value : -90.00 .. 90.00;
                    END Reading;
                    CLASS LocalReading EXTENDS Reading =
                      Value (EXTENDED) : -9.999 .. 9.999;
                    END LocalReading;
                  END Data;
                END Readings.
                """);
        var rejected = assertThrows(DbException.class,
                () -> DbMapping.planNew("Readings", source, PostgisBackend.PROFILE, false, 2056, CancellationToken.none()));
        assertTrue(rejected.getMessage().contains("extended attribute in inheritance at Readings.Data.LocalReading.Value"),
                rejected::getMessage);
    }

    @Test
    void storesExternalOneToOneRoleOnLocalOwner() {
        for (String version : List.of("2.3", "2.4")) {
            var source = new SourceText(new SourceId("test:/Location.ili"), new SourceRevision(1), """
                    INTERLIS %s;
                    MODEL Location (en) AT "https://example.org" VERSION "2026-11-21" =
                      TOPIC Catalog = CLASS Site = END Site; END Catalog;
                      TOPIC Surveys =
                        DEPENDS ON Location.Catalog;
                        CLASS Report = END Report;
                        ASSOCIATION SurveySite =
                          SiteRole (EXTERNAL) -- {0..1} Location.Catalog.Site;
                          ReportRole -- {0..1} Report;
                        END SurveySite;
                      END Surveys;
                    END Location.
                    """.formatted(version));
            var mapping = DbMapping.planNew("Location", source, PostgisBackend.PROFILE, false, 2056, CancellationToken.none());
            var owner = mapping.tables().stream().filter(t -> t.name().equals("report")).findFirst().orElseThrow();
            var role = owner.columns().stream().filter(c -> c.name().equals("siterole")).findFirst().orElseThrow();
            assertTrue(role.external());
            assertEquals("site", mapping.referenceRoot(role).name());
        }
    }

    @Test
    void rejectsOwnAttributesOnAggregationsAndCompositions() {
        for (String version : List.of("2.3", "2.4")) {
            for (String strength : List.of("-<>", "-<#>")) {
                var source = new SourceText(new SourceId("test:/Ownership.ili"), new SourceRevision(1), """
                        INTERLIS %s;
                        MODEL Ownership (en) AT "https://example.org" VERSION "2026-11-20" =
                          TOPIC Data =
                            CLASS Parent = END Parent;
                            CLASS Child = END Child;
                            ASSOCIATION OwnershipLink =
                              Whole %s {0..1} Parent;
                              Part -- {0..*} Child;
                              Note : TEXT*40;
                            END OwnershipLink;
                          END Data;
                        END Ownership.
                        """.formatted(version, strength));
                var rejected = assertThrows(DbException.class,
                        () -> DbMapping.planNew("Ownership", source, PostgisBackend.PROFILE, false, 2056, CancellationToken.none()));
                assertTrue(rejected.getMessage().contains("attributes on an aggregation or composition at Ownership.Data.OwnershipLink"),
                        rejected::getMessage);
            }
        }
    }

    @Test
    void rejectsCyclicStructureCompositionDuringPlanning() {
        for (String version : List.of("2.3", "2.4")) {
            var source = new SourceText(new SourceId("test:/Tree.ili"), new SourceRevision(1), """
                    INTERLIS %s;
                    MODEL Tree (en) AT "https://example.org" VERSION "2026-11-20" =
                      TOPIC Data =
                        STRUCTURE Node =
                          Children : LIST {0..*} OF Node;
                        END Node;
                        CLASS Root =
                          Entry : Node;
                        END Root;
                      END Data;
                    END Tree.
                    """.formatted(version));
            var rejected = assertThrows(DbException.class,
                    () -> DbMapping.planNew("Tree", source, PostgisBackend.PROFILE, false, 2056, CancellationToken.none()));
            assertTrue(rejected.getMessage().contains("cyclic structure composition at Tree.Data.Node.Children"),
                    rejected::getMessage);
        }
    }

    @Test
    void mapsEachPredefinedPolylineFormToCompoundCurve() {
        for (String version : List.of("2.3", "2.4")) {
            var source = new SourceText(new SourceId("test:/Routes.ili"), new SourceRevision(1), """
                    INTERLIS %s;
                    MODEL Routes (en) AT "https://example.org" VERSION "2026-11-20" =
                      DOMAIN Position = COORD 2460000 .. 2870000, 1045000 .. 1310000;
                      TOPIC Data =
                        CLASS StraightRoute =
                          Trace : POLYLINE WITH (STRAIGHTS) VERTEX Position;
                        END StraightRoute;
                        CLASS ArcRoute =
                          Trace : POLYLINE WITH (ARCS) VERTEX Position;
                        END ArcRoute;
                        CLASS MixedRoute =
                          Trace : POLYLINE WITH (STRAIGHTS, ARCS) VERTEX Position;
                        END MixedRoute;
                      END Data;
                    END Routes.
                    """.formatted(version));
            var mapping = DbMapping.planNew("Routes", source, PostgisBackend.PROFILE, false, 2056, CancellationToken.none());
            var geometryTypes = mapping.tables().stream()
                    .map(table -> table.columns().getFirst().kind().geometryType()).toList();
            assertEquals(List.of("COMPOUNDCURVE", "COMPOUNDCURVE", "COMPOUNDCURVE"), geometryTypes,
                    "INTERLIS " + version);
        }
    }

    @Test
    void uniqueKeyWithTwoIndependentlyBoundDomains() {
        var source = new SourceText(new SourceId("test:/SingleBindings.ili"), new SourceRevision(1), """
                INTERLIS 2.4;
                MODEL SingleBindings AT "https://example.org" VERSION "1" =
                  DOMAIN
                    StartPos (GENERIC) = COORD NUMERIC, NUMERIC;
                    EndPos (GENERIC) = COORD NUMERIC, NUMERIC;
                    Start95 EXTENDS StartPos = COORD 2460000.0 .. 2870000.0, 1045000.0 .. 1310000.0 REFSYS "EPSG:2056";
                    End03 EXTENDS EndPos = COORD 460000.0 .. 870000.0, 45000.0 .. 310000.0 REFSYS "EPSG:21781";
                  CONTEXT Defaults =
                    StartPos = Start95;
                    EndPos = End03;
                  TOPIC Data =
                    CLASS Segment =
                      FirstPoint : StartPos;
                      LastPoint : EndPos;
                      UNIQUE FirstPoint, LastPoint;
                    END Segment;
                  END Data;
                END SingleBindings.
                """);
        var token = CancellationToken.none();
        var compiled = DbModelSources.compile(List.of("SingleBindings"), List.of(source), "test", token);
        var plan = SchemaPlan.plan(new SchemaSources(compiled, List.of()), PostgisBackend.PROFILE, false,
                2056, true, Optional.empty(), new SqlNames(), DbInheritance.Profile.NEW_CLASS, Set.of(),
                false, DbEnumOptions.DEFAULT, Set.of(Ili2dbLayout.SchemaOption.UNIQUE), true, token);
        assertEquals(List.of(List.of("firstpoint_2056", "lastpoint_21781")), plan.uniqueKeys().get("segment"));
    }
}
