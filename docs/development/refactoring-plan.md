# Refactoring-Plan für interlis-db

[Zielarchitektur](../architecture.md) · [Audit](audit-2026-12-28.md) · [Optionsmatrix](../usage/ili2db-5.5.2.md) · [Testanleitung](testing.md)

**Erster Meilenstein ist ein nachweislich gleichwertiger Plan für neue, bestehende und ergänzte Schemata.** Dafür zuerst die beobachtbaren Verträge sichern, dann die Abbildungsregeln extrahieren. Mit der ersten funktionierenden Abbildung die Backend-Grenze erproben. So lässt sich die Architektur am realen Datenfluss überprüfen, bevor weitere Optionen in die CLI gelangen.

Die Etappen A bis F sind bearbeitet. Die Nachweise für F grenzen die unterstützten Aufrufe und die verbleibenden Paritätslücken ein. Die Reihenfolge ist eine Empfehlung für die Integration. Ein Arbeitspaket kann mehrere kleine Pull Requests benötigen. Bestehende Verbraucher bleiben bis zur Ablösung des jeweiligen Pfads funktionsfähig.

| Etappe | Arbeitspakete | Nachweis am Ende |
|---|---|---|
| A · Bestand schützen | R01–R03 | Gegenproben für beide Backends, geklärter Schutz gegen leeren Ersatz, gemeinsame Bindung der ersten geordneten Rolle |
| B · Abbildung vereinheitlichen | R04–R07 | Neu angelegte Schemata ergeben beim erneuten Lesen dieselbe Abbildung. MultiPoint-Erweiterung und Smart1-Vorwärtsreferenz funktionieren. |
| C · Anbieter austauschbar machen | R08–R10 | GeoPackage und PostGIS bestehen gemeinsame Verträge. Ein eingeschränktes drittes Fähigkeitsprofil erfordert keinen Anbieterzweig im Planer. |
| D · Datenfluss aufteilen | R11–R13 | Identitäten, Referenzen und Mutationen haben definierte Geltungsbereiche. DB-Lesen ist unabhängig von der Dateiausgabe. |
| E · Aufrufe kompatibel machen | R14–R17 | Erster unveränderter Referenzjob inklusive Validierung, Fehlerfall und nachfolgendem Werkzeugwechsel |
| F · Breite nachweisen | R18–R19 | Je Referenzaufruf dokumentierte Parität oder beschlossene Ausnahme. Neuer Anbieter über denselben Vertrag qualifizierbar. |

## A · Bestand schützen

**Umgesetzt mit R01–R03.** Der [Smart1-Mischfall](../../interlis-db/src/dbInteropTest/java/guru/interlis/db/Smart1ForwardInteropTest.java)
sichert die funktionierenden Aufrufrichtungen. Der native Import mit vorangestellten
Links ist seit R06 ebenfalls abgedeckt. Für den [nativen Ersatz](../architecture/operations.md#bewusste-abweichungen)
entscheidet die gesamte Lieferung. Kollisionen zwischen BID und Objekt-TID
werden vor dem Commit geprüft. Die [Bindung der numerischen Referenzen](../architecture/relational-plan.md#beispiel-1-geordnete-rolle)
umfasst beide Membership-Enden und eingebettete Rollen.

**Abnahme der Etappe A.** Mit JDK 25 bestanden 39 JVM-Tests, 289 ausgewählte
DB-Tests und 68 Mischtests mit ili2db 5.5.2 auf GeoPackage und PostGIS.
Das Review mit OpenCode 2.6.7 und DeepSeek Flash über die DeepSeek-API
gab Anlass, die Reihenfolge der Update-Dateien im Test zu verdeutlichen,
den Kontrollbestand samt Statistik zu vergleichen und UUID-Kollisionen auch
in Einzeldateien zu prüfen. Die Gegenproben bestätigten das Verhalten.
Die Nachprüfung des modellübergreifenden Teilupdates ergab keinen Blocker.

### R01 · Referenzfälle vor der Umstrukturierung festhalten

1. In `dbTestSupport` die vorhandenen [OrderedRoleFixtures](../../interlis-db/src/dbTestSupport/java/guru/interlis/db/OrderedRoleFixtures.java), [MultiFileImportFixtures](../../interlis-db/src/dbTestSupport/java/guru/interlis/db/MultiFileImportFixtures.java) und CHBase-Modelle nutzen. Einen kleinen Vergleich für fachliche Tabellen, Spalten, Metadaten und Zielpfade ergänzen. Reihenfolge und Duplikate als Listen prüfen. Zeitstempel und neu vergebene interne IDs zwischen unabhängigen Neuanlagen nur dort normalisieren, wo sie keine fachliche Bedeutung haben.
2. Neben [InteropCommands](../../interlis-db/src/dbInteropTest/java/guru/interlis/db/InteropCommands.java) einen exakt parametrisierten Referenzaufruf ohne ergänzte Mapping- und ID-Schalter vorbereiten. Den [Assoc1-Nachweis](audit-2026-12-28.md#kurzer-nachweis-der-smart1-vorwärtsreferenz) als Mischfall aufbauen. Referenzdaten aus dem festgelegten Tag samt Lizenz und Herkunft sichern oder ein kleines gleichwertiges eigenes ILI/XTF-Paar verwenden.
3. Zuerst das bestehende Verhalten der erfolgreichen Fälle sichern. Bei bekannten Fehlern den neuen fachlichen Test lokal fehlschlagen lassen und mit der zugehörigen Korrektur integrieren. Keine dauerhafte Assertion auf ein falsches Ergebnis, keine deaktivierten Dauertests.

**Abnahme.** Der unveränderte Produktionscode besteht die positiven Vergleichsfälle. Eine absichtlich verschobene Positionsspalte, eine falsch gelesene TID und ein fehlender TRAFO-Eintrag fallen im Vergleich jeweils auf. `check` startet weder Datenbankserver noch Referenzprozesse.

### R02 · Verlust- und Kollisionsfälle abgrenzen

- **R02a.** In `MultiFileMutationStorageTest` und `MultiFileMutationInteropTest` den vorhandenen Datensatz mit einer und mehreren vollständig leeren Lieferungen ersetzen. Leeren Basket, gefüllten ersten und leeren letzten Teil sowie ungültiges XML am Ende separat prüfen. Die [Entscheidung zum Löschumfang](../architecture/operations.md#bewusste-abweichungen) vor einer Verhaltensänderung festhalten. Die Prüfung der gesamten Lieferung aus `DbTransfer.importData` herauslösen. Die Dateianzahl darf nicht über den Schutz entscheiden.
- **R02b.** In `MultiFileImportStorageTest` BID und TID verschiedener Dateien kollidieren lassen. Beide Reihenfolgen, UUID-Schreibweisen, Filter und Update mit wiederholter BID prüfen. Für die gemeinsam zu erhaltenden IDs vor dem Commit eine gemeinsame Kollisionsprüfung ergänzen. Keine Eindeutigkeit über beliebige unabhängige Datensätze einführen.

**Abnahme.** Bei Abbruch dieselben Dataset-, Basket- und Fachzeilen samt IDs und Statistik wie vor dem Auftrag. Anschliessend erneuter Import und Export mit unverändertem Kontrollbestand.

### R03 · Eine Rolle vollständig migrieren

Im [Beispiel Membership](../architecture/relational-plan.md#beispiel-1-geordnete-rolle) mit `Member` beginnen. Aus der vorhandenen Spalte eine `ReferenceBinding` erzeugen. Im Test deren Leseausdrücke und Schreibparameter mit dem alten Weg vergleichen. Danach beide Enden der Linkzeile umstellen. Anschliessend die eingebettete Position an `Filing.WrittenIn` prüfen. Der alte Pfad bleibt nur für noch nicht migrierte Formen zuständig.

**Abnahme.** `OrderedRoleStorageTest` und `CoreTransferInteropTest.*Ordered*`. In SQL stehen 9 und 3 am richtigen Ende. Im XTF 2.3 und 2.4 stimmen Attributname, Ziel und Position. Fehlende Position, `Long.MAX_VALUE`, Überlauf, verwaiste Position und Erhalt einer vorhandenen Zieldatei sind abgedeckt. Keine zweite Berechnung der SELECT-Breite für die migrierte Rolle.

## B · Abbildung vereinheitlichen

**Umgesetzt mit R04–R07.** [LayoutSettingsCodec, MappingRules und SchemaDelta](../architecture/relational-plan.md) verbinden die Planung neuer Tabellen mit dem Katalog. Die Mischtests decken beide Linkreihenfolgen mit Referenzdefaults und die MultiPoint-Erweiterung ab. Die Datenbanktests vergleichen gemeinsame Anlage und Erweiterung und erzwingen einen Fehler beim erneuten Binden vor dem Commit. Bei sofort geprüften Pflicht-FKs benötigt der Import ein bereits vorhandenes Ziel.

| Schritt und Voraussetzung | Änderung | Abnahme vor dem Entfernen des alten Pfads |
|---|---|---|
| R04 nach R01 | `Ili2dbLayout` in Optionsnamen und versionierte Einstellungsregeln trennen. `DbSchemaReader.readSettings` und `SchemaSql.writeSettings` über denselben `LayoutSettingsCodec` führen. In einem eigenen Korrekturschritt MultiPoint für neue Klassen übernehmen. | Dienstfreier Vergleich für alle schreibbaren Einstellungen. [MultiPoint-Gegenprobe](../architecture/relational-plan.md#beispiel-2-multipoint-bei-erweiterung) je Sprache und Backend. `ChbaseGeometryStorageTest` und `ChbaseGeometryInteropTest` ergänzen. |
| R05 nach R04 | Katalogzugriff aus `DbSchemaReader` in `StoredLayout` und `CatalogFacts` auslagern. Zuerst PK, Nullbarkeit und Namen, danach Geometrien, Checks, Zielspalten und Vererbungszweige. Lesereihenfolge und begrenzten Modellumfang erhalten. | `BaseMappingStorageTest`, `CustomRowIdInteropTest`, `ModelSourcesStorageTest`, `TranslationInteropTest`. Umbenannte Spalten werden gebunden, beschädigte und mehrdeutige Kataloge abgelehnt. |
| R06 nach R03 und R05 | `DbMapping.planNew` und den Katalogbinder mit denselben Regeln für Vererbung, Rollen und Identitätsfamilien versorgen. Physische Pflichtspalten und FK-Prüfzeitpunkt bei der Schreibstrategie berücksichtigen. Smart1-Korrektur isoliert integrieren. | `Assoc1a` und `Assoc1b` mit Referenzdefaults liefern zwei fachlich gleiche Links. Fehlendes Ziel, falscher Typzweig und vorhandene Update-ID prüfen. `SqlConstraintTest` und `SmartReferenceInteropTest`. |
| R07 nach R06 | In `SchemaPlan.read` Quellen und Kompilation herauslösen. `Main.appendModels` auf Planung mit fixiertem Bestand und additivem `SchemaDelta` umstellen. Bindungen nach DDL transaktional erneut lesen. Weitere Varianten einzeln migrieren, zuerst Skalare und Enums, dann Geometrien, Strukturen und Sammlungen. | `ModelExtensionStorageTest` und `ModelExtensionInteropTest`. Neue Klassen mit gemeinsamer Anlage vergleichen. Bei fehlendem Rückverweis oder Konflikt bleibt der alte Katalog samt Fachwerten unverändert. Ein später DDL-Fehler muss einen zweiten Versuch erlauben. |

**Abnahme der Etappe B.** Mit JDK 25 bestanden 42 JVM-Tests, 411 ausgewählte DB-Tests und 102 Mischtests mit ili2db 5.5.2. Zusätzlich wurden die unveränderten ili2db-Dateien `Assoc1a.xtf` und `Assoc1b.xtf` in einer isolierten Testkopie auf beiden Backends importiert, exportiert und anhand der aufgelösten Linkziele verglichen. Die integrierten Tests verwenden eigene ILI- und XTF-Daten ohne Abhängigkeit von einem ili2db-Checkout.

Das Review mit OpenCode 2.6.7 und DeepSeek Flash über die DeepSeek-API führte zu einer erweiterten Erkennung benannter SQLite-Fremdschlüssel und einem Test mit wenigen SETTINGS-Zeilen aus ili2gpkg. Die Gegenprobe für eingebettete Assoziationen bestätigt den vorhandenen CLASSNAME-Eintrag. Nach der Korrektur bestanden die betroffenen Tests erneut. Das abschliessende Review ergab keine Blocker.

**Entscheid am Ende von B.** Der gemeinsame Plan heisst weiterhin `DbMapping`. Für Bestand und Neuanlage bleiben getrennte Konstruktionen mit gemeinsamen Regeln bestehen.

## C · Anbieter austauschbar machen

| Schritt | Änderung | Abnahme |
|---|---|---|
| R08 nach R05 | `Database` zunächst als Fassade belassen. Die beiden Sitzungsfabriken, Dateiveröffentlichung, Transaktionsmodus, Schlüsselvergabe und Sperren hinter dem [Backend-Vertrag](../architecture/database-backends.md) extrahieren. Pro kleiner Änderung beide Implementierungen umstellen. | `DatasetMutationTest`, `MultiFileMutationStorageTest`, `IdentityColumnStorageTest`. Abbruch, konkurrierender Schreiber, vergebene IDs, vorheriges Dateiziel und freigegebene Ressourcen prüfen. |
| R09 nach R07 und R08 | `SchemaSql.Dialect` aufteilen. Namen und SQL-Ausdrücke, Katalog, DDL und JDBC-Werte in getrennten Schritten migrieren. Mit `BaseMapping24.Place.Geometry` beginnen. Danach XML, Datum, Dezimalwerte, JSON, Arrays und Indizes. `DbTransfer` und `DbDatasetWrite` erhalten gebundene Operationen. | `BaseMappingInteropTest`, `SpatialIndexStorageTest`, `SpatialIndexInteropTest`, `TypedArrayInteropTest`, `ArrayReferenceStorageTest`. Geometrieparameter 1 bzw. 2, tatsächliche räumliche Treffer, ungültige SRS-ID und eingehende Array-Verweise prüfen. |
| R10 nach R09 | Gemeinsame Testfabrik für GeoPackage und PostGIS aus `PostgisTestServer.Backend`, `TestDatabase` und `DbTestSupport` entwickeln. Interne Registereinträge und dienstfreien Test für einen eingeschränkten dritten Anbieter ergänzen. | Derselbe Test prüft beide realen Adapter. Im Planer und den fachlichen Abläufen keine Anbieterabfrage für migrierte Fähigkeiten. Das Testprofil lehnt ungesicherte DDL, Kurven und ungeprüfte Löschungen vor dem ersten Schreibzugriff ab. |

**Umgesetzt mit R08–R10.** [Die Backend-Verträge](../architecture/database-backends.md) trennen die Anbieterwahl von der Abbildung. `Database` verwaltet weiterhin den Lebenszyklus der Sitzung. Die beiden produktiven Adapter teilen den [Vertragstest](../../interlis-db/src/dbTest/java/guru/interlis/db/BackendContractTest.java). [DuckDB](../../interlis-db/src/test/java/guru/interlis/db/DuckDbProfileTest.java) ist das dritte, bewusst eingeschränkte Testprofil. Für eine Freigabe als CLI-Ziel wären ein vollständiger Adapter und reale Austauschtests erforderlich.

**Abnahme der Etappe C.** Die gezielten Läufe mit JDK 25 deckten 44 JVM-Tests, 343 DB-Tests und 21 Mischtests mit ili2db 5.5.2 ab. Wiederholungen derselben Fälle sind einmal gezählt. Die Tests verwenden GeoPackage und PostGIS mit INTERLIS 2.3 und 2.4. Die DuckDB-Gegenprobe läuft innerhalb der JVM-Tests mit einer lokalen In-Memory-Datenbank.

Im Review mit OpenCode 2.6.7 und DeepSeek Flash über die DeepSeek-API fiel ein JDBC-Array in der PostGIS-Katalogabfrage auf. Es wird nun nach dem Binden freigegeben. Die Prüfung des SQLite-Treibers und reale Schreibversuche bestätigten den Schreibschutz beim Export. Auch beim direkten Öffnen eines fehlenden GeoPackage für Export, Import oder Erweiterung entsteht keine Datei. Die Nachprüfung ergab keine Blocker.

## D · Datenfluss aufteilen

**R11 · Gemeinsame Wert- und Identitätsregeln, nach R06.** `DbArray`, `DbJsonCollection` und `DbScalarText` von statischen Konvertierungen in `DbTransfer` lösen. `storedTid` und die fachliche UUID-Normalisierung in eine `IdentityMapping` verschieben. Die zugehörigen SQL-Ausdrücke bleiben im JDBC-Teil. `DbDatasetWrite` verwendet dieselbe Zuordnung. `ObjectIdStorageTest`, `NumericIdentityInteropTest`, `TextOidInteropTest` und `CollectionIdentityStorageTest` müssen stabile OIDs, synthetische IDs und die alte Schlüsselfamilie nach Updates bestätigen.

**R12 · Import zerlegen, nach R02, R08 und R11.** `DbTransfer.Import` zuerst hinter einem Empfänger für einzelne Ereignisse betreiben. Danach Datei-, Basket- und Lieferzustand trennen. Lokale Reservierungen, alternative Rollen und ausstehende Array-Referenzen zum Basketende auflösen. Externe Ziele und Löschkandidaten am Endbestand prüfen. Statistik je Datei und gemeinsame Transaktion erhalten. Mit `MultiFileImportStorageTest`, `MultiFileMutationInteropTest`, `InputSelectionStorageTest` und `SmartMutationStorageTest` insbesondere den zuletzt gelieferten Stand einer BID, verworfene Zwischenziele und einen späten Fehler prüfen.

**R13 · Export und DB-Lesen trennen, nach R09 und R11.** Erst die Projektion aus den Bindungen vollständig nutzen, dann `HierarchyRows`, `StructureRows` und `DirectCollectionRows` in die DB-Ereignisquelle verschieben. `DbBaseProjection` und Übersetzungen bleiben kontrollierte Verarbeitungsschritte. Die Ausgabe in einen Writer ist ein Verbraucher. Separat die externen Verweise blockweise auflösen und gegen die exportierten Kennungen prüfen. Für die [Messreihe 1, 10, 100 und 500](audit-2026-12-28.md#8-der-export-externer-referenzen-kostet-zusätzliche-abfragen-je-ziel) muss die Abfragezahl mit Blöcken und beteiligten Zieltabellen statt mit jedem Ziel wachsen. `ExportSelectionStorageTest`, `ExternalReferenceStorageTest` und `TopicRefinementInteropTest` prüfen Filter, Typzweige und bytegleichen Erhalt der Ausgabe bei Fehlern.

**Umgesetzt mit R11–R13.** Die [Ereignisverarbeitung](../architecture/operations.md#ereignisverarbeitung-im-db-modul) trennt Wertregeln, Lieferabschluss, Datei- und Basketzustand sowie den lesenden DB-Zugriff. Das SDK und die CLI-Optionen bleiben unverändert. Die [Gegenprobe](testing.md#sql-aufrufe-bei-externen-zielen) benötigt bei 500 verschiedenen externen Zielen 62 SQL-Aufrufe. Die DB-Ereignisquelle kann ohne Writer an eine Importsitzung liefern.

**Abnahme der Etappe D.** Die gezielten Läufe mit JDK 25 und lokal eingebundenem `interlis-transfer` deckten 44 JVM-Tests, 411 DB-Tests und 70 Mischtests mit ili2db 5.5.2 ab. Wiederholte Fälle sind einmal gezählt. Geprüft wurden GeoPackage und PostGIS mit INTERLIS 2.3 und 2.4.

Das Review mit OpenCode 2.6.7 und DeepSeek Flash über die DeepSeek-API führte zu zwei Änderungen. Die Ereignisquelle erkennt kollidierende Ersatz-BIDs auch ohne Writer. Unterklassenfragmente erhalten die Geometrieauswahl des Baskets. Die Gegenproben bestätigen die unveränderte Schreibweise externer UUID-Textverweise und die Kollisionsprüfung gegen gelieferte TIDs auch in XTF 2.3. Die Nachprüfung ergab keine verbleibenden Blocker.

## E · Einen Referenzjob unverändert ausführen

| Schritt | Änderung | Abnahme |
|---|---|---|
| R14 nach R04 und R08 | `Main.Options` schrittweise auf [typisierte Aufträge](../architecture/operations.md#vom-argument-zum-auftrag) abbilden. Zuerst Export und Neuanlage, danach Mutationen. Die native CLI verwendet weiter die bisherigen Defaults. Herkunft und Reihenfolge der Optionen erhalten. | Bestehende CLI-Tests und zusätzlicher dienstfreier Vergleich von Aufträgen einschliesslich ungültiger Kombinationen. Dieselben Exitcodes und Diagnosen für native Aufrufe. |
| R15 nach R14 | Zwei kompatible Starter und einen Prozessvergleich implementieren. `--help`, `--version`, Starter ohne Operation, Fehler, Backend-Parameter, Listen, `=false` und die erste Kombination aus Anlage, Import und Export abdecken. Modellwahl ab ILI, XTF-Header und Datenbank getrennt ergänzen. | Entpackte Distribution mit identischer Argumentliste starten. Unfertige Funktionen vor jeder Mutation ablehnen. Eine reine Syntaxübersetzung darf noch keine Paritätsfreigabe auslösen. |
| R16 nach R12 und R13 | [Validator integrieren](../architecture/validation.md). Zunächst echte Importereignisse mit `readInput` und synchronem Beobachter verarbeiten. Für die DB-Quelle Cursor und zusätzlichen Ereigniseingang vergleichen. Falls der zweite Weg gewählt wird, die additive API im Validator samt Javadoc und Tests zuerst bereitstellen. Erst dann Gradle und JPMS im DB-Verbraucher ergänzen. | Bereich 0..10 mit Wert 99, dateiübergreifendes UNIQUE, unvollständiger Prüfbereich, fehlendes externes Ziel, Abbruch des Schreibers und ungültiges Dateiende. Nach Fehler keine neuen Zeilen, keine geänderte Statistik, keine überschriebene Ausgabe. `--validate` schreibt keine Nutzdaten. |
| R17 nach R06, R15 und R16 | Erste komplette Referenzstrecke über `Assoc1`. Referenzdefaults für Mapping, IDs, Modellwahl und Validierung verwenden. Danach Rundung mit der Rounding-Fixture, Negativfall mit ungültigem Ziel und ein Update mit stabilen IDs ergänzen. | Beide Anbieter. Dasselbe Skript läuft mit beiden Distributionen. SQL-Verknüpfungen, Auflösung nach vorne, exportierte Ziele, Fehler- und Logkanäle sowie Rollback stimmen überein. Anschliessend das Werkzeug für den nächsten Schritt wechseln. |

**R17 ist ein erster funktionsfähiger Austauschfall.** Der Prozessvergleich braucht ein Positivbeispiel mit und ohne ausdrückliche Modellwahl. Archivnamen, Dateinamen und relative Pfade müssen im Test der vorgesehenen Installation entsprechen. Erfolgreiche Aufrufe mit still ignorierten Optionen gelten als Fehler.

**Abnahme der Etappe E.** [Beide ZIPs](../usage/compatibility.md) enthalten einen ausführbaren Starter im Wurzelverzeichnis. Die native CLI und die kompatiblen Parser erzeugen typisierte Aufträge. `--doSchemaImport` bindet den ersten Datenimport in die Schemaanlage ein. Der Import verwendet einen synchronen Beobachter. Für Abfragen fiel die Wahl nach dem [Vergleich mit einem Testcursor](../architecture/validation.md#vergleich-der-db-eingänge) auf den additiven Validator-Eingang `readEvents`. An `interlis-transfer` waren keine Änderungen nötig.

Der [Prozessvergleich](../../interlis-db/src/dbInteropTest/java/guru/interlis/db/DistributionInteropTest.java) verwendet dieselben Dateinamen, Argumente und relativen Installationspfade für die Referenz und den Ersatz. Er prüft Assoc1, Rounding24, stabile Schlüssel, beide Richtungen des Werkzeugwechsels und die Fehlerkanäle. Das [Rollback der Daten und Statistik](../../interlis-db/src/dbTest/java/guru/interlis/db/ValidationStorageTest.java) wurde auch mit einer späten UNIQUE-Verletzung und einem SQL-Fehler des Beobachters geprüft.

Mit JDK 25 und den lokal eingebundenen SDKs bestanden alle 50 dienstfreien Tests, 1 002 DB-Tests und 329 Tests des Validator-Kerns sowie dessen `packageTest`. Die acht gezielten Mischtests umfassen `DistributionInteropTest`, `Smart1ForwardInteropTest` und `MultiFileImportInteropTest`. Die vollständige Interoperabilitätssuite wurde für diese Etappe nicht ausgeführt.

Das Review mit OpenCode 2.6.7 und DeepSeek Flash über die DeepSeek-API ergab zwei Testlücken. Der dienstfreie Vergleich prüft nun die Diagnosen und Exitcodes ungültiger Aufrufe tabellarisch. Die Prozessprüfung vergleicht normalisierte Abschluss- und Fehlersignale in stderr und Logdatei. Sie belegt das Exportziel vor Fehlerfällen mit bekannten Bytes. Anders als 5.5.2 erhält interlis-db bei einem Fehler die bisherige Datei. Die Nachprüfung fand für die abgedeckten Fälle keine verbleibenden Blocker. Die übrigen Optionen bleiben Gegenstand von R18.

## F · Parität und zusätzliche Datenbanken

**Stand R18 und R19.** [Korpus und Gegenbeispiele](parity-f/README.md) sowie der [vierstufige Optionsnachweis](../usage/ili2db-process.md) dokumentieren die Profile. Der [DuckDB-Adapter](../architecture/database-backends.md#duckdb-als-eingeschränktes-drittes-profil) ist über einen eigenen Starter für das geprüfte Teilprofil verfügbar. Eine allgemeine Freigabe als Ersatz für sämtliche Jobs bleibt offen.

**R18 · Paritätslücken schliessen, nach R17.** Die [Optionsmatrix](../usage/ili2db-5.5.2.md) als Arbeitsliste nach beobachteter Wirkung bearbeiten. Die [81 Schemakandidaten](audit-2026-12-28/schema.csv) und [89 XTF-Kandidaten](audit-2026-12-28/xtf.csv) nach ursprünglichem Pfad und Profil wieder abspielen. Die Referenzdefaults und das angeglichene Profil getrennt auswerten. Nicht alle Dateien sind positive Fälle. Die ursprünglichen Messdateien bleiben als historischer Stand erhalten.

1. XTF-2.3-Modellversionen und BAG-Hüllen im Transferprojekt gezielt absichern. Dieselben unveränderten Quelldateien in Standard- und Kompatibilitätsprofil testen. [Grenzen der Versionsprüfung](../architecture/operations.md#modellversionen-in-xtf-23) einschliesslich der Verbraucherverträge beachten.
2. Externe Rollen, verfeinerte Attribute, abweichende Metadaten, Typzweige, OIDs und direkte Geometriesammlungen bearbeiten. Für jeden Fall die beiden Schreibrichtungen und den Export aus bestehendem Referenzschema abdecken.
3. Konfiguration, Repository-Auflösung, Skripte, Fehlerbehandlung, Logs und Durchsatzoptionen in kleinen Gruppen ergänzen. `--doSchemaImport` gesondert mit spätem Fehler testen. Löschoptionen nur gegen isolierte Datenbanken samt unabhängigen Kontrollzeilen prüfen.

Je Referenzoption die Zustände **Parser**, **aufgelöste Wirkung**, **SQL/XTF-Ergebnis** und **Prozessvergleich** getrennt ausweisen. Getestete Kombinationen und Gegenbeispiele verlinken. Erst wenn alle für die zugesagte Version und das Backend relevanten Fälle belegt oder ausdrücklich ausgenommen sind, ist eine allgemeine Drop-in-Aussage vertretbar.

**R19 · Dritten Anbieter qualifizieren, ab R10.** Das erste reale Ziel nach Bedarf auswählen. Zuerst den Katalog lesen und eine Klasse mit skalaren Werten sowie eine XY-Punktklasse exportieren. Danach die [Anleitung für neue Adapter](../architecture/database-backends.md#anleitung-für-einen-neuen-adapter) vollständig abarbeiten. Ausweisen, welche Operationen, Geometrien, Transaktionsgarantien und Referenzprogramme geprüft wurden. Der Adapter kann vor Abschluss von R18 separat entwickelt werden.

**Review mit OpenCode 2.6.7 und DeepSeek Flash über die DeepSeek-API.** Die Prüfung führte zu Tests für Versionswarnungen, Pflichtspalten, Datenbankwechsel zwischen Original und Ersatz, verfeinerte Strukturreferenzen und einen direkten BAG mit einem Punkt. Der [Korpusvergleich](parity-f/README.md) berücksichtigt jetzt physische Spalten und Schlüssel, XTF-Inhalte mit IDs und die erste Fehlerkategorie vor dem Kürzen der Meldung. Die Nachprüfung bestätigt den lokalen DuckDB-Prozesslauf. Der CI-Lauf auf GitHub steht aus. Vollständige Diagnosegleichheit, alle Pflichtabbildungen und mehrwertige Geometrie-BAGs sind nicht belegt.

## Prüfungen und Rückweg

- **Reine Extraktion.** Alten und neuen Plan bzw. die Projektion über dieselben Eingaben vergleichen. Einmal schreiben und unabhängig per JDBC und XML prüfen. Im Vergleich niemals beide Implementierungen nacheinander in denselben Bestand schreiben. Nach Gleichheit den alten Pfad entfernen.
- **Verhaltensänderung.** Eigener Commit mit reproduziertem Fehler, erwarteter Wirkung, betroffenen Profilen und erfolgreichem Negativtest. Bei noch ungeklärtem Referenzverhalten den betreffenden Kompatibilitätsfall offenlassen.
- **Rückweg.** Bis zur Umstellung delegiert die bisherige Fassade je migriertem Fall an genau einen Pfad. Während eines laufenden Auftrags kein automatischer zweiter Versuch mit der alten Implementierung. Reine Refactorings ändern keine gespeicherten Formate. Falls ein späteres Paket das doch verlangt, vor Integration die Vertragsversion, Lesbarkeit alter Schemata und Rückkehr zur Vorgängerversion belegen.
- **Build.** `check` bleibt dienstfrei. Geänderte SQL-Pfade gegen isolierte GeoPackages und PostGIS-Testcontainer prüfen, Mischfälle mit den betroffenen Referenzprozessen. Bei DB-Freigabe oder Referenzwechsel die vollständige `dbInteropTest`-Suite und die Prozessvergleiche ausführen.

### Startbefehle für die ersten Schritte

Im DB-Repository mit JDK 25 und lokalem Transfer-Checkout. Der Gradle-Wrapper beschafft bei Bedarf die Referenzarchive.

```sh
./gradlew --include-build ../interlis-transfer :interlis-db:check
./gradlew --include-build ../interlis-transfer :interlis-db:dbTest \
  --tests '*OrderedRoleStorageTest' --tests '*MultiFileMutationStorageTest' \
  --tests '*ModelExtensionStorageTest.strictSchemaAddsNewTableWithMandatoryColumns' \
  --tests '*ChbaseGeometryStorageTest'
./gradlew --include-build ../interlis-transfer :interlis-db:dbInteropTest \
  --tests '*CoreTransferInteropTest.*Ordered*' --tests '*ChbaseGeometryInteropTest' \
  --tests '*ModelExtensionInteropTest.smart1Roles*'
```

Diese Auswahl prüft vorhandene Pfade. Die im Plan beschriebenen neuen Regressionstests kommen beim jeweiligen Arbeitspaket dazu. Die [bestehende Testanleitung](testing.md) nennt weitere Selektoren und den vollständigen Prüfablauf.
