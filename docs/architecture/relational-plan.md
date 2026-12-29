# Der relationale Plan

[Zielarchitektur](../architecture.md) · [Backend-Vertrag](database-backends.md) · [Refactoring-Plan](../development/refactoring-plan.md)

Ein Import muss für jede Rolle wissen, welche Zeile sie speichert, welche Ziele zulässig sind und ob der Schlüssel beim ersten INSERT vorliegen muss. Diese Informationen gehören in den Plan. Ob der Benutzer Smart1 angefordert hat, ist an dieser Stelle bereits entschieden.

## Vom Modell und Katalog zum Plan

Seit Etappe B nutzen [DbMapping.planNew](../../interlis-db/src/main/java/guru/interlis/db/DbMapping.java) und [DbSchemaReader.read](../../interlis-db/src/main/java/guru/interlis/db/DbSchemaReader.java) dieselben [MappingRules](../../interlis-db/src/main/java/guru/interlis/db/MappingRules.java) für Rollen und Assoziationen. Die Vererbung bleibt in DbInheritance. StoredLayout liest die ili2db-Zuordnungen, CatalogFacts die physische Datenbank. SchemaSources begrenzt und kompiliert die Quellen. SchemaPlan plant daraus die SQL-Definitionen.

[SchemaDelta](../../interlis-db/src/main/java/guru/interlis/db/SchemaDelta.java) prüft die Erweiterung unter der Metadatensperre. Es hält die Bindungen betroffener bestehender Tabellen fest und gleicht nach der DDL den erneut gelesenen Bestand je Sprachversion mit den bisherigen und den neu geplanten Bindungen ab. Die Prüfung vergleicht deklarierte Pfade über Kompilationen hinweg. Sie umfasst auch Rückverweise, Hilfstabellen, Transformationsarten, Geometriespalten und bereits gebundene Enum-IDs. Der Commit bleibt beim Aufrufer.

Das Diagramm zeigt das Zielbild. Die gemeinsame Abbildung heisst im Code weiterhin DbMapping.

```mermaid
flowchart TD
    C["Compiler und TransferPlan"] --> M["MappingRules"]
    S["Neue Schemaoptionen"] --> N["Namen und Speicherformen wählen"]
    K["StoredLayout und CatalogFacts"] --> B["Bestehende Zuordnungen binden"]
    M --> N
    M --> B
    N --> P["RelationalPlan prüfen"]
    B --> P
    P --> D["SchemaDelta für Anlage oder Erweiterung"]
    P --> Q["RowLayout für Datentransfer"]
```

| Baustein | Enthält | Gültigkeit |
|---|---|---|
| `StoredLayout` | Sender, rohe SETTINGS, gespeicherte Modelle, CLASSNAME, ATTRNAME samt Eigentümer und Ziel, INHERITANCE, TRAFO, Tabellen- und Spalteneigenschaften, Enum-Zuordnungen | Katalogsicht eines Auftrags. Fehlend, unbekannt und explizit ausgeschaltet bleiben unterscheidbar. |
| `CatalogFacts` | Tatsächliche Namen, Schlüssel, Typen, Nullbarkeit, relevante Checks, FK-Prüfzeitpunkt, Index- und Geometrieregistrierung | Gelesene Datenbanksicht. Nach DDL neu ermitteln. |
| `MappingRules` | Regeln für effektive Slots, Vererbung, OIDs, Rollen, Strukturen, Domänen, Typzweige und zulässige Transformationen | Reine Funktionen über Transferplan, Optionen und wertbasierte Fähigkeiten. |
| `RelationalPlan` | Transferplan, Wurzeln, Speichertabellen, Zuordnung je konkretem Typ und wirksamem Mitglied, Referenzziele, Schlüsselregeln, CRS-Varianten | Unveränderlich für diese Modellrevision, Auswahl und dieses Schema. Keine JDBC-Objekte. |
| `SchemaDelta` | Neue Tabellen, Zusatzmetadaten, Modellquellen, Constraints, Geometrieregistrierung und Indizes samt Abhängigkeiten | Einmalige Änderung. Beim reinen Transfer gibt es kein Delta. |
| `RowLayout` | Geordnete Ausdrücke, Joins, Wertdecoder und Schreibparameter eines konkreten Zugriffs | Eine Abfrageform und physische Kodierung. Statements und Cursor gehören zur Sitzung. |

Die bestehenden `DbMapping.Table`, `ObjectStorage`, `CompositionColumn` und `DirectCollection` sind Ausgangspunkte. `DbMapping` kann zunächst die Rolle von `RelationalPlan` übernehmen. `SchemaPlan` entwickelt sich schrittweise zum Delta. Ein zweites vollständiges Klassenmodell würde die Gefahr auseinanderlaufender Regeln erhöhen.

### Drei Aufträge, ein geprüftes Ergebnis

1. **Anlegen.** Gewählte Wurzeln und ihre Quellen gemeinsam kompilieren. In Deklarationsreihenfolge Namen vergeben, physische Varianten anhand der Fähigkeiten wählen und den Plan prüfen. Das Delta umfasst die ganze Anlage. Metadaten, DDL und Prüfbedingungen entstehen daraus.
2. **Öffnen.** Zunächst die für die Auswahl benötigten Metadaten lesen. Gespeicherte Importe und Übersetzungen auflösen. Bei Smart1 und Smart2 auch ausserhalb der Auswahl benötigte Typzweige ermitteln. Falls dafür neu kompiliert wird, alle Symbole aus dem endgültigen Snapshot beziehen. Gespeicherte Namen und TRAFO-Einträge an die tatsächlichen Spalten binden. Fehlende Bindungen dürfen nicht durch neu vergebene Namen kaschiert werden.
3. **Erweitern.** Metadaten sperren, Bestand neu lesen und mit den zusätzlichen Quellen gemeinsam planen. Bereits gebundene Namen, Transformationen und Enum-IDs fixieren. Die globalen gespeicherten Regeln auf neue Elemente anwenden. Das Delta vor dem ersten DDL auf Additivität prüfen. In derselben Transaktion ausführen, erneut lesen und alte sowie neue Zuordnungen je Sprachversion abgleichen. Ein neuer Rückverweis auf einer alten Tabelle oder ein zu erweiternder Typcheck führt im heutigen additiven Profil zum Abbruch.

Bei gemischten Sprachversionen darf die Schemaerzeugung physische Namen gemeinsam vergeben. Ein einzelner FULL-Transfer bleibt an genau eine Sprachversion gebunden. Angeforderte Modelle, zusätzlich benötigte Speichertypen und gewünschte Exportmodelle bleiben getrennte Mengen.

**Gleichheit prüfen.** Im Test fachliche Pfade, deklarierende und effektive Typen, Tabellenpfade, Namen, Spaltenreihenfolge, Pflichtbedingungen, Zielzweige, CRS und Kodierung vergleichen. Zwei Kompilationen haben unterschiedliche Snapshot-IDs. Der Test vergleicht ihre Ergebnisse anhand qualifizierter Pfade und Modellversionen. Im laufenden Auftrag bleibt die Snapshot-Prüfung strikt. Zusätzliche Anwendungsspalten dürfen bestehen bleiben. Widersprüchliche Eigentümer und unbelegte Mappingzeilen im betroffenen Umfang sind explizit zu klären.

## Ein Slot kann mehrere Spalten oder Zeilen belegen

Die Zuordnung beginnt beim konkreten Objekt, dem Fragment und dem Slot. Bei expandierten Strukturen kommt der Eigentümerpfad mit der Elementposition hinzu. Eine Map allein nach `SymbolRef` des Slots verliert beispielsweise Smart2-Kopien.

Die 21 Komponenten von [DbMapping.Column](../../interlis-db/src/main/java/guru/interlis/db/DbMapping.java#L115-L208) lassen sich nach zusammengehörigen Entscheidungen zerlegen. Der folgende Java-Ausschnitt beschreibt den ersten Schritt für numerische und externe Textreferenzen. Er verwendet `TransferSlot` und `SymbolRef` des SDK sowie `List` und `Optional`.

```java
enum ForwardAction { RESERVE_KEY, PATCH_NULL, DEFER_ROW, REJECT }

record KeyBranch(SymbolRef declaredTarget, SymbolRef relation,
                 String keyColumn, boolean nullable, ForwardAction onMissing) {
    KeyBranch {
        if (!nullable && onMissing == ForwardAction.PATCH_NULL)
            throw new IllegalArgumentException("Cannot patch a mandatory column");
    }
}

sealed interface ReferenceStorage permits KeyReference, ExternalText {}

record KeyReference(List<KeyBranch> branches, Optional<String> positionColumn)
        implements ReferenceStorage {
    KeyReference {
        branches = List.copyOf(branches);
        if (branches.isEmpty() || (positionColumn.isPresent() && branches.size() != 1))
            throw new IllegalArgumentException("Invalid reference branches");
    }
}

record ExternalText(String column, SymbolRef declaredTarget)
        implements ReferenceStorage {}

record ReferenceBinding(TransferSlot slot, ReferenceStorage storage) {}
```

Der Konstruktor verhindert lokale Widersprüche. Die Planprüfung kontrolliert zusätzlich Snapshot, Eigentümer, effektiven Referenztyp, Eindeutigkeit der Zweige, Spaltenkollisionen und Zuordnung der Position. `ExternalText` ist nur für das passende externe Textprofil zulässig. Dort kann eine Ziel-BID aus XTF 2.3 verloren gehen. Diese Einschränkung muss dem gewählten Austauschprofil bekannt sein.

| Weitere Variante | Zusammengehörige Angaben |
|---|---|
| Skalar und Aufzählung | Effektiver Typ, Speichertyp der Basisdeklaration, Code oder Lookup-ID, mögliche Textspalte, Leerwertregeln |
| Geometrie | Fachtyp und Achsen, erlaubte Domänenbindungen, EPSG-Code, gespeicherte SRS-ID, Kodierung und gegebenenfalls Segmentierung |
| Struktur | Eigentümer, Diskriminator und Rückverweise oder feste Gruppen expandierter Felder |
| Sammlung | LIST oder BAG, Elementbindung, Besitzer, inline oder Hilfszeilen mit Folge, Array- oder JSON-Kodierung |

Zuerst die Referenz migrieren und weitere Varianten erst bei der Arbeit am jeweiligen Pfad extrahieren. `DbInheritance`, `DbTranslations`, `DbDomains` und `DbBaseProjection` bleiben eigene Fachbausteine.

### Lese- und Schreibseite aus einer Bindung

Für numerische Referenzen kennt [ReferenceBinding](../../interlis-db/src/main/java/guru/interlis/db/ReferenceBinding.java) bereits die Projektion, ihre Breite, die Auslesereihenfolge, Schreibparameter und die Aktion bei fehlendem Ziel.

Im Ziel erzeugt jede Bindung eine geordnete Leseliste und eine eigene Schreibliste. Der Builder vergibt beim Anhängen jedes SELECT-Ausdrucks dessen einsbasierten Index und übergibt dem Decoder die konkreten Indizes. Er erzeugt auch die erforderlichen Joins und eindeutigen Aliase. Die Anzahl der Parameter entsteht aus den einzelnen Parameterbindungen des Schreibausdrucks. Fragezeichen im fertigen SQL zu zählen wäre fehleranfällig.

| Bindung | Fachspalten | Gelesene Felder | Gebundene Parameter |
|---|---:|---|---|
| Lokale geordnete Rolle mit einem Ziel ohne Diskriminator | 2 | FK, Ziel-TID, Position | Ziel-ID, Position |
| Externe numerische Referenz in 2.3 auf eine Wurzel mit Diskriminator, ohne Position | 1 | FK, Ziel-TID, Zieltyp, Ziel-BID | Ziel-ID |
| Direkte PostGIS-Geometrie | 1 | Begrenztes WKB | WKB und SRID |
| Direkte GeoPackage-Geometrie | 1 | Begrenztes GeoPackageBinary | Ein BLOB mit Header |

Zu prüfen sind auch leere Ergebnisse, NULL, mehrfache Referenzen in einer Zeile und ein gewöhnliches Feld direkt nach einer variablen Bindung. Ein vorhandener FK mit fehlendem Ziel ist ein Fehler. Zwei leere Felder einer optionalen Rolle sind ein fehlender Wert.

## Beispiel 1. Geordnete Rolle

**Stand nach R03.** [ReferenceBinding](../../interlis-db/src/main/java/guru/interlis/db/ReferenceBinding.java)
beschreibt eine physische numerische Referenz. `DbMapping` erzeugt die Bindung
für jede dieser Spalten beim Planen und beim Lesen des Katalogs. Dieselbe
Feldliste bestimmt SELECT, Lesebreite und JDBC-Offsets. Die Bindung liefert
auch die Spalten für INSERT und UPDATE und setzt Schlüssel und Position.
Die Zielauflösung, die Zuordnung der Gegenrolle und die XML-Ausgabe bleiben
beim bestehenden Adapter. Die Zusammenfassung mehrerer Zielzweige und
Textreferenzen im oben gezeigten Zielmodell steht noch aus.

[OrderedInterop24.ili](../../interlis-db/src/dbTestSupport/resources/OrderedInterop24.ili) und [OrderedInterop24.xtf](../../interlis-db/src/dbTestSupport/resources/OrderedInterop24.xtf) enthalten eine `Membership` mit zwei geordneten Enden.

| Schritt | `Member` | `Team` |
|---|---|---|
| XTF 2.4 | `i:ref="ordered-beta" i:order_pos="9"` | `i:ref="ordered-blue" i:order_pos="3"` |
| Transfer-SDK | `Reference` auf `ordered-beta`, Position 9 | `Reference` auf `ordered-blue`, Position 3 |
| Plan der Linkzeile | Zielzweig Member mit `amember` und `amember_T_Seq` | Zielzweig Team mit `team` und `team_T_Seq` |
| Zeile in `membership` | Interner Schlüssel des Mitglieds und 9 | Interner Schlüssel des Teams und 3 |
| Rückweg | Schlüssel im erlaubten Basket auflösen, TID und 9 zurückgeben | Schlüssel im erlaubten Basket auflösen, TID und 3 zurückgeben |

Die Positionsspalte ist abgeleitet. Sie erzeugt keinen zusätzlichen Eintrag in ATTRNAME oder COLUMN_PROP. Das prüft [OrderedRoleFixtures](../../interlis-db/src/dbTestSupport/java/guru/interlis/db/OrderedRoleFixtures.java#L42-L55). Der Adapter übernimmt nur positive, exakt als `long` darstellbare Werte. Eine fehlende Position bleibt SQL NULL. Eine Position ohne Ziel, 0 oder ein Überlauf lassen den ganzen Auftrag scheitern. [XTF 2.3](../../interlis-db/src/dbTestSupport/resources/OrderedInterop23.xtf) verwendet `ORDER_POS` bei derselben Speicherform.

Bei eingebetteten Links kann die Gegenrolle die Position tragen. Der Plan bestimmt den physischen Eigentümer aus der effektiven Rollenabbildung. Die Reihenfolge der gelieferten Links liefert keinen Ersatz für die explizite Position. Für das Weglassen von Positionen durch die Referenz gilt der [Ausnahmeprozess](operations.md#bewusste-abweichungen).

### Vorwärtsreferenzen

Für einen bekannten Schlüssel sind Identität, konkreter Typ und Basket zu prüfen. Fehlt das Ziel beim ersten Schreiben, bestimmt die physische Bedingung die erlaubte Aktion.

| Situation | Aktion und Abschluss |
|---|---|
| NULL bis zur Nachführung zulässig, auch gemäss Checks | `PATCH_NULL`. Lokales Ziel bis Basketende, externes Ziel bis zur Auflösung im Endbestand nachführen. |
| Pflichtspalte, eindeutige Zielfamilie, Schlüssel vorab verfügbar, FK aufgeschoben oder fehlend | `RESERVE_KEY`. Bei Update vorhandene ID bevorzugen. Das spätere Ziel muss die Reservierung im richtigen Basket und Typzweig einlösen. |
| Sofort geprüfter FK mit Pflichtspalte | `EXISTING_KEY` nutzt beim Update einen vorhandenen Schlüssel. Fehlt dieser, bricht der Import vor dem betroffenen INSERT ab. Eine Warteschlange für ganze Zeilen ist nicht implementiert. |
| Keine sichere Aktion, z. B. unauflösbarer Pflichtzyklus mit sofortigen FKs | `REJECT`. Bekannte Einschränkungen vor dem Schreiben melden, erst in den Daten erkennbare Konflikte zurückrollen. |

Für den [Smart1-Fall aus dem Audit](../development/audit-2026-12-28.md#6-smart1-mit-pflichtrollen-scheitert-bei-vorwärtsreferenzen) darf `a2b1.a1` niemals mit NULL beginnen. `strictStandaloneLink` kann die DDL einer neuen Tabelle steuern. Beim Öffnen einer existierenden Tabelle entscheiden die gelesenen Bedingungen. Aufgeschobene Fremdschlüssel heben ein `NOT NULL` nicht auf.

## Beispiel 2. MultiPoint bei Erweiterung

[ChbasePoints24](../../interlis-db/src/dbTestSupport/resources/chbase/ChbasePoints24.ili) kennzeichnet `PinGroup` mit `ili2db.mapping=MultiPoint`. Die globale Einstellung `multiPointTrafo=coalesce` bestimmt bei einer Erweiterung, wie **neue** geeignete Slots geplant werden. Für **vorhandene** Slots zählt die konkrete Bindung in TRAFO und Katalog.

1. Ein unabhängiges Modell mit aktivierter MultiPoint-Transformation anlegen. Dasselbe Ziel um `ChbasePoints24` ergänzen. Als Kontrolle beide Modelle gemeinsam neu anlegen.
2. Beide Wege müssen für `Data.PinSet.Shape` dieselbe TRAFO, die Geometriespalte `pinset.shape`, Typ MULTIPOINT, Dimension 2 und das CRS EPSG:2056 ergeben. Bestehende Tabellen und Schlüssel bleiben unberührt.
3. Beim Import die Positionen aus `Shape → PinGroup → Members → PinPart → Position` in der gelieferten Folge binden. Auf dem Rückweg dieselben Strukturtypen und Duplikate wiederherstellen. Die [XTF-Fixture](../../interlis-db/src/dbTestSupport/resources/chbase/ChbaseGeometry24.xtf) enthält drei Punkte, darunter zwei identische, sowie ein Objekt ohne `Shape`. Für den Einzelmodelltest nur den passenden Basket mit passendem Header verwenden oder alle drei Modelle der Fixture anlegen.
4. Mit [ChbasePoints23](../../interlis-db/src/dbTestSupport/resources/chbase/ChbasePoints23.ili) wiederholen. Zusätzlich einen Katalog mit widersprüchlicher Geometrieregistrierung öffnen und die Erweiterung ohne Seiteneffekte ablehnen.

[LayoutSettingsCodec](../../interlis-db/src/main/java/guru/interlis/db/LayoutSettingsCodec.java) enthält die Regeln für das Profil 5.5.2 und die lesbaren Altvarianten. Der dienstfreie [Codec-Test](../../interlis-db/src/test/java/guru/interlis/db/LayoutSettingsCodecTest.java) prüft die schreibbaren Einstellungen in Kombination. Expandierte Arrays teilen sich einen Tag mit kompakten Arrays und werden nur pro Attribut in TRAFO festgehalten.
