# Datenbanktests

Für das FileGDB-Backend gibt es [Bau- und Prüfanweisungen](filegdb.md#prüfungen)
und einen [Vergleich mit GeoPackage und PostGIS](filegdb.md#reproduzierbarer-vergleich).
Das FileGDB-ZIP enthält den Treiber. Mit `-Pfilegdb4jDir=../filegdb4j` lässt sich ein lokaler Treiber testen.

## Reguläre CI

Jeder Push und Pull Request baut vier ZIPs und führt `check` einmal dienstfrei aus. Vier parallele Jobs
verwenden dieselben ZIPs über `INTERLIS_DB_ARCHIVES`. Lokal ohne diese Variable baut Gradle das
gewählte Paket selbst. Beispiel für einen einzelnen Job mit Docker und JDK 25

```sh
./gradlew -Pvendor=postgis -PduckdbSpatial=true :interlis-db:vendorTest :interlis-db:dbTest
```

Gültig sind `gpkg`, `postgis`, `duckdb` und `filegdb`. Ohne `-Pvendor` laufen alle Anbieter.
`vendorTest` prüft das entpackte Paket, inklusive Schemaanlage und XTF-Rundlauf.
Der DuckDB-Rundlauf befüllt vor `dbTest` den Spatial-Cache. `dbTest` arbeitet direkt mit Java.
Gemeinsame Fälle nutzen `@DatabaseCases`, einzelne Datenbankfälle den JUnit-Tag des Anbieters.
`dbInteropTest` ist ausschliesslich für manuelle Referenzvergleiche vorgesehen.

## Referenzjob aus Etappe E

Die lokale Validator-API und die passende Version des Transfer-SDK werden gemeinsam eingebunden. JDK 25, Docker und die Referenzarchive wie unten beschrieben verwenden.

```sh
./gradlew --include-build ../interlis-transfer --include-build ../interlis-validator \
  :interlis-db:check :interlis-db:dbTest --tests '*ValidationStorageTest' \
  :interlis-db:dbInteropTest --tests '*DistributionInteropTest'
```

Gradle entpackt das Produktarchiv, der Test entpackt die unveränderte Referenz je Anbieter. Er prüft Programmstatus, Kanäle, Daten, Logs und Werkzeugwechsel. Die Fixtures mit Lizenz liegen unter `interlis-db/src/dbInteropTest/resources/ili2db-5.5.2`. Die Referenzarchive bleiben getrennt vom Produktarchiv. Mehrere Gradle-Aufrufe im selben Projekt nacheinander ausführen, damit sie sich die JARs und Ergebnisdateien nicht während des Tests ersetzen.

Der [Schemavergleich aus Etappe G](parity-g/README.md) prüft beide installierten Distributionen mit 81 Modellen pro Profil auf GeoPackage und PostGIS.
[Etappe H](parity-h/README.md) ergänzt mit `--cross-export` die gegenseitige Leseprüfung auf frisch angelegten Schemata.

[Etappe I](parity-i/README.md) prüft zusätzlich mit `--verify-physical` die Abbildungsoptionen, den Inhalt der Katalogdifferenzen und die gegenseitigen Exporte.

[Etappe J](parity-j/README.md) vergleicht mit `--transfer-matrix` für 89 XTF-Dateien beide Leser desselben Bestands, die unabhängigen Importe sowie beide Schemaerzeuger. Die Prüfung verwendet echte GeoPackages und isolierte PostGIS-Schemata.

[Etappe K](parity-k/README.md) wechselt nach Änderungen an bestehenden Daten zwischen beiden Installationen. Die Gegenproben prüfen den Löschumfang, die Wiederholung nach Fehlern und den Abbruch vor dem Commit.

[Etappe L](parity-l/README.md) bindet den Optionsnachweis an den Parser und prüft Konfigurationsdateien, Proxy, Repository, Prüfregeln und Protokolle mit installierten Distributionen.

[Etappe M](parity-m/README.md) prüft den Wechsel am festen Installationspfad. Der separate Lauf mit `ILI2DB_JOB_REPORT` erzeugt pro Datenbank und Mapping-Profil einen Bericht mit Werkzeugfolge, Exitcodes, Laufzeiten und Spitzenspeicher für den grossen Transfer.

## Aufbau der Datenbanktests

Die Testquellen liegen unter `interlis-db/src/`.

| Testquellen | Gradle-Aufgabe | Inhalt |
| --- | --- | --- |
| `test` | `:interlis-db:check` | Modultests für CLI-Optionen, SQL-Abbildung und interne Verträge ohne Datenbankserver |
| `dbTest` | `:interlis-db:dbTest` | Eigene CLI und JDBC gegen echte Datenbanken, mit gezielten SQL-Prüfungen, Fehlerfällen und Rollback |
| `dbInteropTest` | `:interlis-db:dbInteropTest` | Katalogvergleich und Austausch mit ili2gpkg und ili2pg als separaten Java-Prozessen |
| `dbTestSupport` | Gemeinsame Testquellen | JDBC-, CLI- und XTF-Helfer sowie gemeinsam verwendete `.ili`- und `.xtf`-Fixtures |

`DuckDbProfileTest` verwendet ein absichtlich auf Lesen begrenztes Testprofil. Der Test öffnet eine private In-Memory-Datenbank, liest einen
WKB-Punkt und prüft die Ablehnung von Kurven, DDL und Mutationen. Es wird
keine räumliche Erweiterung geladen.

Die reale DuckDB-Suite verlangt eine vorinstallierte lokale spatial-Erweiterung passend zu DuckDB 1.5.2. Mit `-PduckdbSpatial=true` werden die Tests und der zusätzliche Download von ili2duckdb 5.5.2 aktiviert. Ohne diesen Schalter bleiben die räumlichen DuckDB-Tests aus. Die [DuckDB-Qualifikation](parity-n/README.md) beschreibt Katalogvergleich, Werkzeugwechsel und Negativfälle. Die übrigen beiden Distributionen und der JVM-Check bleiben unabhängig davon.

```sh
./gradlew --include-build ../interlis-transfer --include-build ../interlis-validator \
  -PduckdbSpatial=true :interlis-db:dbTest --tests '*DuckDbStorageTest' \
  :interlis-db:dbInteropTest --tests '*DuckDb*DistributionInteropTest'
```

Für GeoPackage und PostGIS ergänzen `CompatibilityStorageTest` und `DistributionInteropTest` die [wiederholbare Korpusprüfung](parity-f/README.md).

`BackendTestFactory` liefert die isolierten Ziele beider DB-Suiten.
`BackendContractTest` prüft mit demselben Modell und denselben Assertions
die Geometrieparameter, Schlüsselvergabe, den Rollback beim Schliessen und
den nächsten Schreibzugriff auf GeoPackage und PostGIS. Beide Exportsitzungen
müssen echte Schreibversuche ablehnen. Bei einem fehlenden GeoPackage dürfen
Export, Import und Erweiterung keine leere Datei anlegen.

`dbTest` prüft die Anwendung über `Main.run` im JUnit-Prozess. `dbInteropTest` startet für CLI-Aufträge das installierte Programm.
Die Mischläufe prüfen beispielsweise den Import mit ili2db und den Export
mit `interlis-db` in derselben Datenbank. DB-Tests legen GeoPackage-Dateien in
`@TempDir` an. Für PostgreSQL 16 mit PostGIS 3.4 startet Testcontainers
einen Container pro Klasse. Die Fälle erhalten getrennte Schemata.
Tests, die während des Laufs Schemata löschen, benötigen getrennte Kataloge.
`DistributionInteropTest` startet deshalb pro PostGIS-Testmethode einen eigenen
Container. So kann ein `DROP SCHEMA CASCADE` keine parallele Abfrage von
`geometry_columns` stören. JUnit führt standardmässig zwei Fälle parallel aus,
in der vollständigen Qualifikation drei Interoperabilitätsfälle.

Der [Linux-Push-Workflow](../../.github/workflows/database-tests.yml) führt
`dbTest` und `dbInteropTest` ohne Namensfilter aus. Externe Korpora benötigen die unten beschriebenen Voraussetzungen.

```sh
./gradlew :interlis-db:check
./gradlew :interlis-db:dbTest --tests '*BackendContractTest'
./gradlew :interlis-db:dbTest --tests '*BaseMappingStorageTest.storesBaseMappingsAndRejectsDamagedAttribute'
./gradlew :interlis-db:dbInteropTest --tests '*BaseMappingInteropTest.geoPackage*'
```

`--tests '*InputSelectionInteropTest.geoPackageImport*'` und
`--tests '*InputSelectionInteropTest.postgisImport*'` vergleichen die
BID-/Topic-Filter, leere Auswahlen und leere FULL-Dateien mit ili2db.
`InputSelectionStorageTest` prüft den Import ohne Basket-Spalte, externe
Zielauflösung und Rollback bei fehlerhaftem XML in einem ausgelassenen Basket.
`--tests '*InputSelectionInteropTest.*Update*'` prüft den selektiven
Basket-Ersatz und stabile IDs. Der eigene DB-Test prüft den Rollback bei
einer Referenz aus einem ausgelassenen Basket.
`--tests '*MultiFileImportInteropTest'` prüft den Werkzeugwechsel mit mehreren
XTF-Dateien, dateiübergreifende `EXTERNAL`-Referenzen und die Importstatistik.
`MultiFileImportStorageTest` prüft den Rollback bei Fehlern in einer späteren
Datei sowie BID/TID-Kollisionen in beiden Reihenfolgen, mit UUID, Filter und
wiederholter BID. `Smart1ForwardInteropTest` legt das Schema mit den
ili2db-Standardoptionen an. Der native Import liest beide Linkreihenfolgen.
Die Exporte beider Werkzeuge werden über die tatsächlichen Zielklassen
verglichen. Mit gespeicherten TIDs folgen Update, fehlendes Ziel und falscher
Typzweig. `SqlConstraintTest` prüft zusätzlich sofort geprüfte Fremdschlüssel.

`ChbaseGeometryStorageTest` vergleicht die MultiPoint-Erweiterung mit der
gemeinsamen Anlage und erzwingt per Trigger eine falsche SRID vor dem Commit.
Nach dem Rollback muss der zweite Versuch gelingen. `ModelExtensionStorageTest`
vergleicht auch die Abbildung von Enum und Strukturliste. Der Werkzeugwechsel
wird in `ChbaseGeometryInteropTest` und `ModelExtensionInteropTest` geprüft.

`--tests '*MultiFileMutationInteropTest.*Update*'` prüft den Werkzeugwechsel
nach einem gefilterten Mehrdatei-Update. `MultiFileMutationStorageTest` prüft
den Rollback bei fehlerhaftem XML in einer späteren Datei.
`--tests '*MultiFileMutationInteropTest.*Replace*'` prüft den Werkzeugwechsel
nach einem Mehrdatei-Ersatz. Bei einer oder mehreren Dateien ohne jeden
Basket leert ili2db den Datensatz. Der native Aufruf muss den Bestand samt
IDs und Statistik erhalten. Eine leere letzte Datei nach einem Basket ist zulässig.
`--tests '*MultiFileMutationInteropTest.*RepeatedBasket*'` prüft dieselbe
BID über mehrere Update-Dateien. Die eigenen DB-Fälle prüfen den Rollback
bei Referenzen auf verworfene Zwischenobjekte.
`--tests '*InputSelectionInteropTest.*UnpartitionedImport*'` vergleicht die
Datensatz- und Basketmetadaten sowie die Fachwerte beim Werkzeugwechsel
in Schemata ohne `T_basket`.

Der GeoPackage-Selektor läuft ohne Docker. JUnit-XML liegt pro Aufgabe unter
`interlis-db/build/test-results/` und der HTML-Bericht unter
`interlis-db/build/reports/tests/`.

## SQL-Aufrufe bei externen Zielen

[ExternalExportQueryTest](../../interlis-db/src/dbTest/java/guru/interlis/db/ExternalExportQueryTest.java) wiederholt die [Messung des Audits](audit-2026-12-28.md#8-der-export-externer-referenzen-kostet-zusätzliche-abfragen-je-ziel) mit `MultiFileImport24`. Ein eigener PostgreSQL-16-Container mit PostGIS 3.4 lädt `pg_stat_statements`. Der Test setzt die Statistik vor jedem Export zurück und zählt SQL-Aufrufe des Benutzers in der Testdatenbank ohne Statistikabfragen.

| Surveys | Ein gemeinsames Ziel | Verschiedene Ziele | Verschiedene Ziele im Audit |
|---:|---:|---:|---:|
| 1 | 59 | 59 | 58 |
| 10 | 59 | 59 | 85 |
| 100 | 59 | 59 | 355 |
| 500 | 59 | 62 | 1’555 |

Die absolute Grundlast kann sich mit dem Schema-Reader ändern. Der Test prüft den Zuwachs gegenüber einem Ziel im selben Lauf. Je weiterem Block kommen im Beispiel eine Zielabfrage für Place und zwei Kollisionsprüfungen für Place und Survey hinzu. Eine provozierte TID-Kollision muss die vorherige Ausgabedatei bytegleich erhalten. Die Zahlen beschreiben die externe Referenzprüfung in dieser Fixture. Sie sind keine Laufzeitmessung.

[DbEventSourceTest](../../interlis-db/src/dbTest/java/guru/interlis/db/DbEventSourceTest.java) überträgt zwei ausgewählte Baskets ohne XTF-Zwischendatei in eine andere Datenbank mit derselben Abbildung. Die erste Auswahl verweist auf einen Place in der zweiten. Der Test prüft das bestätigte Quellenende, zwei Statistikläufe und den Zielschlüssel auf beiden Backends für XTF 2.3 und 2.4.

```sh
./gradlew :interlis-db:dbTest --tests '*ExternalExportQueryTest' --tests '*DbEventSourceTest'
```

`ExternalReferenceStorageTest` prüft zwei externe Ziele mit gleicher TID in unterschiedlichen Baskets im selben Block. Die Ziel-BIDs unterscheiden sie in XTF 2.3. In XTF 2.4 muss der Export wegen Mehrdeutigkeit abbrechen. `ExportSelectionStorageTest` prüft zusätzlich die Kollision einer dezimalen Ersatz-BID mit einer gespeicherten BID ohne Writer. `ExternalTextReferenceInteropTest` prüft die Schreibweise eines UUID-Verweises mit `--sqlExtRefCols` beim Werkzeugwechsel in beide Richtungen.

## Eigene Datenbanktests

`./gradlew :interlis-db:dbTest` führt alle eigenen DB-Tests aus. Die
Suite benötigt keine ili2db-Distributionen.

`ArrayStorageTest` prüft XTF 2.3 und 2.4. Die Fälle vergleichen Text und
Leertext, SQL `NULL`, leere Arrays, Boolean- und Integer-Werte direkt in der
Datenbank. Für Exportprüfungen setzen sie die Arraywerte per JDBC. Sie prüfen
auch den Erhalt einer bestehenden XTF-Datei bei falschen SQL-Typen,
beschädigten Elementen oder einem `NULL`-Element in einem direkten XTF-2.4-Array.
Der Integerfall prüft den Rollback von Objektzeilen, Basket und Datensatz,
wenn ein späteres Element die 32-Bit-Kodierung übersteigt.
Ein paralleler Import mit denselben IDs in einem zweiten PostgreSQL-Schema
prüft, dass der Rollback die dort gespeicherten Zeilen intakt lässt. Die Fälle prüfen auch umbenannte
Array-Spalten samt gespeicherten Zuordnungen und den Erhalt der XTF-Datei
bei mehreren Elementen für eine optionale Einzelstruktur.

`ArrayReferenceStorageTest` prüft Rollback bei fehlenden Array-Zielen,
den Erhalt der Exportdatei bei basketfremden Referenzen und den Schutz
referenzierter Objekte bei Update, Replace und Delete. Die Gegenprobe
umfasst auch gespeicherte Referenzen aus einem Modell ausserhalb der
CLI-Auswahl.

`ArraySmart2StorageTest` prüft stabile Objekt-, Basket- und Datensatz-IDs
beim Kürzen und Leeren von Listen, die ID-Vergabe bei Replace und den
Erhalt des unabhängigen Datensatzes bei Delete.

`ScalarCollectionStorageTest` prüft direkte XTF-2.4-Listen und -Bags in
Hilfstabellen. Die Fälle prüfen Rollback, stabile Eltern-IDs und die
Bereinigung der Zeilen bei Update, Replace und Delete. Die Exportfälle
prüfen umbenannte Spalten, Leertext, SQL `NULL` sowie den Erhalt der
Exportdatei bei widersprüchlichen Zuordnungen und Positionen.

`SqlConstraintTest` prüft für beide XTF-Versionen globale und zusammengesetzte
Schlüssel, SQL `NULL`, Ganzzahl- und Festkommabereiche sowie die gerundete
Dezimalgrenze oberhalb von `2^53`. Die Fälle prüfen Rollback und die
Constraint-Wirkung für neu hinzugefügte Modelle direkt in der Datenbank.
Die strikten Fälle prüfen Vorwärtsreferenzen und stabile IDs bei flachen
Rollen und Rollen in Klassenhierarchien. Fehlende Pflichtfelder prüfen den
Rollback über verschachtelte Strukturzeilen, Klassenfragmente und
Geometriehilfstabellen. Räumliche Treffer belegen die Aktualisierung der Indizes.

`ForeignKeyProfileTest` prüft für beide XTF-Versionen die genauen
Fremdschlüsselziele, Vorwärtsreferenzen, Strukturzeilen und den Rollback
beim Import und beim Commit. Ein zweiter Fall vergleicht Indexspalten im
Profil ohne Fremdschlüssel. Beide Fälle prüfen den Zuwachs bei `--add-models`.

`DatasetAuditProfileTest` prüft die Datasetzuordnung und die Auditspalten
nach Import, Update und Replace. Es kontrolliert die Objekt-IDs, die
Zeitstempel und den Benutzer auf Fach-, Struktur- und Geometriehilfszeilen.
Ein zweiter Datensatz prüft die Isolation der Änderungen.

`HierarchyProfileTest` prüft Hierarchieschlüssel, Geometriehilfszeilen und
Beziehungstabellen in `newClass` und Smart2. Ein eingehender Verweis aus einem
zweiten Datensatz blockiert Replace und Delete. Nach dem Entfernen des
Verweises prüft der Test den erfolgreichen Replace und Delete sowie den
Erhalt des unabhängigen Datensatzes. Die `T_Type`-Fälle prüfen die Werte
auf Fach-, Struktur- und Linkzeilen und die SQL-Checks nach `--add-models`.

`GeometryStorageTest` prüft explizite Radien, offene Flächenringe und leere
XTF-2.4-Geometriesammlungen nach bereits geschriebenen Objekten. Beim
Rollback prüft er Zeilen und ID-Vergabe. Beschädigte gespeicherte Geometrien
führen zur Attributdiagnose und lassen die bestehende Exportdatei intakt.

`BaseMappingStorageTest` prüft den Abbruch der Schemaerzeugung, den Erhalt
belegter Ziele und den Rollback nach bereits geschriebenen Objekten.
SQL-Gegenproben prüfen beschädigte Strukturzeilen, Sequenzen, Rollenziele,
Vererbungsfragmente und Zuordnungen. Der GeoPackage-Fall für XTF 2.4 prüft
die Projektion mit 32 polymorphen Referenzen.

`ExternalReferenceStorageTest` prüft externe Ziele über Basket-, Topic-
und Datensatzgrenzen. Es vergleicht TIDs und BID-Zuordnungen in SQL und XTF
und prüft fehlende, mehrdeutige und typfremde Ziele. Abgewiesene Imports
erhalten die gespeicherten Zeilen. Fehler beim Export erhalten die Datei.
`ExternalTextReferenceStorageTest` prüft den unveränderten `REF`-Text
ohne Zielbestand, Updates, Rollback für fehlende lokale Linkziele und
den Erhalt der bisherigen XTF-Datei bei mehreren eingebetteten Links.
`AlternativeRoleStorageTest` prüft die Zielspalte einer `OR`-Rolle,
einen ungeeigneten Typ und den Export bei gleichzeitig belegten Spalten.

`OrderedRoleStorageTest` prüft die Positionsspalten eigenständiger,
eingebetteter und attributierter Rollen direkt per JDBC. Es prüft den
64-Bit-Grenzwert, fehlende Positionen, den Rollback bei Überlauf und den
Erhalt der Ausgabedatei bei verwaisten oder ungültigen Positionswerten.

`ObjectIdStorageTest` prüft UUID-Identitäten in XTF 2.3 und 2.4, den
Rollback bei ungültigen UUIDs und mehrdeutigen Zielen sowie den Erhalt der
Exportdatei bei fehlenden OID-Metadaten. Für XTF 2.4 prüft er zusätzlich
die Gross- und Kleinschreibung von Text-OIDs und die Diagnose bei Leerwerten.

`DatasetMutationTest` prüft `update`, `replace` und `delete` mit stabilen
und gespeicherten Identitäten. Das Update ohne `--create-tid-col` prüft
UUIDOID und STANDARDOID sowie die Abweisung eines Topics mit einer Klasse
ohne Objekt-OID. Die Fälle vergleichen Fach-, Struktur- und
Linkzeilen, unabhängige Datensätze und referenzierte Ziele. Sie prüfen auch
Schreibkonkurrenz und Rollback bei fehlerhaftem XTF oder blockierenden Referenzen.

`SpatialIndexStorageTest` prüft die Treffer und den Indexinhalt nach
Punkt- und Sammlungsupdates, Replace, Delete und Rollback. Die Fälle prüfen
die Hülle von Kreisbögen und die Diagnose eines fehlenden GeoPackage-Triggers.

`ScalarStorageTest` prüft 64-Bit-Grenzen, Dezimalpräzision, Kalender- und
Zeitwerte, FORMAT, UUID-Fachattribute sowie BLOB- und XML-Werte. Der
Zeitzonentest startet getrennte JVM-Prozesse. SQL-Gegenproben prüfen
den Rollback und den Erhalt der Exportdatei, insbesondere bei Überlauf,
ungültigem Datum und übergrossen Binär- oder XML-Werten.

`EnumerationStorageTest` prüft Code 0, SQL `NULL`, geänderte Anzeigetexte,
umbenannte Lookup-Tabellen und unbekannte oder mehrdeutige Lookup-IDs.
Er prüft den Rollback bei fehlerhaften Spalten- und Arraywerten sowie bei
einem SQL-Konflikt nach der Schemaerweiterung. Die Fälle prüfen den Erhalt
der Exportdatei bei beschädigten Lookup-Zeilen und Arraywerten.

`StructureMappingStorageTest` prüft gespeicherte Positionen, eine
umbenannte EXPAND-Spalte, Rollback bei zu langen Listen und den Erhalt
der Exportdatei bei beschädigten Typmarkierungen oder JSON-Werten.
Weitere Fälle prüfen die JSON-Typen und leere gespeicherte Sammlungen,
die stabilen IDs beim Update und das Freigeben belegter Spalten.

`StructurePointStorageTest` prüft XY- und XYZ-Punkte in Einzel- und Listenstrukturen
und die räumlichen Treffer nach einem Update und nach einem Rollback.
`StructureMultiPointStorageTest` prüft die Hülle einer Punktsammlung
nach einem Update und einem späten Rollback.
`StructureMultiLineStorageTest` prüft nach einem Update die Listenfolge
und räumliche Treffer des zweiten Linienteils sowie den Rollback.
`StructureMultiSurfaceStorageTest` prüft nach einem Replace und einem
späten Rollback die Flächenteile, Innenringe und räumlichen Treffer.
`StructureLineStorageTest` prüft die Reihenfolge und räumlichen Treffer nach
einem Linienupdate und einem Rollback. `StructureGeometryLayoutStorageTest`
prüft das gezielte Ändern und Leeren von Geometriespalten derselben
Strukturzeile. Für Hilfstabellen prüft er das Kürzen einer Liste,
die Zuordnung der Hilfszeilen, räumliche Treffer, Rollback und den
Erhalt der Exportdatei bei einer basketfremden Hilfszeile.
`StructureSurfaceStorageTest` prüft die gespeicherten Ringe und räumlichen
Treffer nach dem Ersetzen eines Strukturwerts und einem späten Rollback.
`StructureGeometryHierarchyStorageTest` prüft den Wechsel des konkreten
Strukturtyps beim Update, die stabile Eltern-ID und das Entfernen alter
Tabellenfragmente und räumlicher Treffer. Der Hilfstabellenfall prüft
zusätzlich die Zuordnung zum Kindfragment, eine Hilfszeile mit SQL `NULL`
und den Rollback nach bereits geschriebenen Hilfszeilen.
`Smart1StructureGeometryStorageTest` prüft beim Typwechsel die stabile
Eltern-ID, die typspezifischen Hilfszeilen und die bereinigten
räumlichen Indexeinträge.
`Smart1StructureBranchesStorageTest` prüft die Listenpositionen über
mehrere Strukturtabellen und den Erhalt der Exportdatei bei doppelter
Position.
`Smart2StructureGeometryStorageTest` prüft den Typwechsel zwischen
konkreten Strukturtabellen, stabile Eltern-IDs, Indexbereinigung und
Rollback nach einem späten Transferfehler.
`Smart2InheritedStructureStorageTest` prüft getrennte Rückverweise
bei zwei Elterntabellen sowie den Erhalt der Exportdatei bei mehrfacher
Eigentümerzuordnung oder mehrfach belegtem Einzelwert.

`CrsDefaultsStorageTest` prüft die Schema-Standards EPSG:21781 und 4326,
fehlende oder widersprüchliche CRS-Metadaten und statische generische
Domain-Zuweisungen. Der GeoPackage-Fall prüft konkurrierende lokale SRS-IDs.
Der Fall für Änderungen am PostGIS-Katalog `spatial_ref_sys` verwendet pro
Sprachversion einen eigenen Container.

`MultiSrsStorageTest` prüft räumliche Treffer und gespeicherte SRIDs nach
Update, Replace und Delete sowie den Rollback nach einem Fehler beim zweiten
Objekt. Er prüft auch widersprüchliche Zuordnungen und die Auflösung einer
umbenannten EPSG-Spalte. Im strikten Profil prüft er den vollständigen
Rollback bei einem spät fehlenden Pflichtwert in einer Geometriehilfstabelle
sowie die Ablehnung einer CRS-Wahl pro Basket.

`BasketCrsStorageTest` prüft stabile IDs beim Update, Rollback, den
Wechsel der CRS-Wahl beim Replace und Indexbereinigung beim Delete. Die
Fälle prüfen auch inkompatible Alternativmodelle, fehlendes `--multi-srs`,
mehrdeutige EPSG-Zuordnungen und den Erhalt der Exportdatei bei
beschädigten Topics oder Domänenzuweisungen.

`SmartMutationStorageTest` prüft stabile Objekt- und Basket-IDs in Smart1
und Smart2, den Rollback bei Klassenwechseln und eingehenden Referenzen sowie
Replace und Delete nach Auflösung der Referenz. Er prüft auch das Entfernen
optionaler Geometrien und die Bereinigung der GeoPackage-Hilfszeilen.

`SmartClassStorageTest` prüft Leertext und SQL `NULL`, einen beschädigten
Smart1-Diskriminator und eine umbenannte Smart2-Spalte. Die Referenzfälle
prüfen den Rollback bei falschem Zieltyp und den Erhalt der Exportdatei
bei mehreren belegten Zielspalten.

`SmartPayloadStorageTest` prüft Eigentümer und Reihenfolge in
Strukturtabellen sowie SRID und Zuordnung der Geometriehilfszeilen.
Mehrfach belegte Eigentümer und fehlende GeoPackage-Hilfszeilen werden
per JDBC hergestellt und müssen die bestehende Exportdatei erhalten.

`ChbaseTextStorageTest` prüft die gespeicherten Sprachspalten, einen
umbenannten Spaltenstamm, Leertext und SQL-`NULL` sowie Rollback bei
Sprachfehlern und atomaren Export bei einer fehlenden Spalte.

`ChbaseGeometryStorageTest` prüft SQL-`NULL`, leere Strukturtabellen,
Geometrieteile und atomaren Export bei beschädigten Geometrien. Die
Smart2-Fälle prüfen stabile IDs, Hilfszeilen und räumliche Treffer nach
Update und Delete.

`CatalogueReferenceStorageTest` prüft fehlende und mehrdeutige Katalogziele
mit Rollback, widersprüchliche Fremdschlüsselmetadaten, doppelt belegte
Smart2-Zielspalten sowie den Schutz referenzierter Katalogdatensätze.

`ModelSourcesStorageTest` prüft fehlende lokale Modellimporte, fehlende und
mehrdeutige gespeicherte Modellquellen sowie den Erhalt der Exportdatei.
Eine manipulierte Topiczuordnung prüft, dass ein Datensatz mit einem
Basket ausserhalb der Auswahl erhalten bleibt.

`MultiModelStorageTest` prüft Modellauswahl, getrennte Sprachversionen im
selben Schema, Rollback bei einem späteren fremden Basket oder einem
mehrdeutigen Ziel sowie Datensatzänderungen mit eingehenden Referenzen.

`ModelExtensionStorageTest` prüft widersprüchliche Modellquellen und
Einstellungen sowie Erweiterungen, die bestehende Tabellen ändern würden.
Die Gegenproben prüfen die konkrete Zuordnung in der Diagnose und erhalten
Katalog, Metadaten, Fachzeilen und IDs. Beim Abbruch während einer
additiven DDL und der anschliessenden Wiederholung prüft der Test die
Transaktion. Ein per SQL aufgebautes Smart2-Layout mit unsuffigierter
Zielspalte prüft den Zielwechsel beim Update und den anschliessenden Export.

## ili2db-Interoperabilität

Die separate Gradle-Suite verwendet die offiziellen Distributionen von ili2gpkg
und ili2pg in Version 5.5.2. Der Task `:interlis-db:downloadIli2dbReferences`
lädt beide ZIPs von `downloads.interlis.ch` nach
`interlis-db/build/ili2db-reference/`. `dbInteropTest` ruft den Download-Task
automatisch auf. Mit vorhandenen ZIPs und Gradle-Abhängigkeiten im lokalen
Cache kann Gradle mit `--offline` laufen. Docker lädt fehlende Container-Images
bei Bedarf separat.

Die PostgreSQL-Tests benötigen Docker und verwenden das Image
`sogis/postgis:16-3.4`.
Jeder Fall entpackt sein Referenzwerkzeug in ein eigenes temporäres
Arbeitsverzeichnis. JUnit löscht dieses Verzeichnis samt GeoPackage-Dateien,
Prozesslogs und temporären Dateien des Referenzwerkzeugs auch bei Testfehlern.

`CoreTransferInteropTest` verwendet einen PostGIS-Container für die Klasse
und getrennte Schemata pro Fall. Die Option
`--tests '*CoreTransferInteropTest.*External*'` prüft externe Referenzen in
beiden Werkzeugrichtungen und Schematypen, auch bei getrennt gelieferten
Topics. Ein Folgeimport mit ili2db prüft die ID-Vergabe im eigenen Schema.
Mit `--tests '*CoreTransferInteropTest.*Ordered*'` prüft dieselbe Klasse
Katalog und Rollen in beiden Richtungen. Die Referenzfälle halten fest,
welche Positionswerte ili2db 5.5.2 beim Import und Export auslässt.
`--tests '*CoreTransferInteropTest.*Oid*'` prüft UUID-Identitäten und externe
Ziele in beiden Richtungen und Schematypen. Ein Folgeimport mit ili2db prüft
die ID-Vergabe im eigenen Schema.

`--tests '*AlternativeRoleInteropTest'` prüft je Backend und XTF-Version
beide Zielzweige einer lokalen `OR`-Rolle in newClass, Smart1 und Smart2.
Die Auswahl `*EmbeddedTargets*` prüft den eingebetteten 1:n-Fall in
newClass mit Katalogvergleich und tatsächlichen Fremdschlüsseln.
`*EmbeddedOwners*` prüft die Spalte und den Fremdschlüssel in beiden
alternativen Eigentümertabellen. `AlternativeRoleStorageTest` prüft den
Zielwechsel, stabile IDs und voneinander unabhängige Rollenupdates.
`--tests '*ExternalTextReferenceInteropTest'` bündelt externe Attribute,
eingebettete Rollen und beide Formen von Linktabellen im
`--sql-ext-ref-cols`-Profil. Die Mischläufe prüfen den `REF`-Wert ohne
geladenes Ziel und den Export ohne Ziel-`BID` in XTF 2.3.

`--tests '*IdentityColumnInteropTest'` vergleicht in NewClass die Profile
mit beiden und ohne beide Identitätsspalten. XTF 2.4 ergänzt Smart1 und Smart2
mit beiden Spalten. `IdentityColumnStorageTest` prüft die vollständige
Schaltermatrix, direkte SQL-Inserts, gespeicherte und erzeugte TIDs, Referenzen,
konkrete OIDs und den Rollback nach einer Schemaerweiterung.

`--tests '*IlisMeta16SchemaInteropTest'` prüft die drei Vererbungsprofile
der Referenzwerkzeuge mit `--createBasketCol`, die gespeicherten Strategien
und die Basket- und OID-Spalten der Assoziation.
`IlisMeta16SchemaStorageTest` prüft die erforderliche Option
`--create-basket-col` für `BASKET OID AS` und die Diagnose für die
Strukturkomposition `UnaryExpr.SubExpression`. Beide Fehler lassen das
Datenbankziel unverändert.

`--tests '*TextOidInteropTest'` prüft Modell- und Topicdomänen,
geerbte Objekt-OIDs, Assoziations-OIDs und ein skalares `OID TEXT`-Attribut.
`--tests '*NumericIdentityInteropTest.*ObjectOid*'` prüft numerische
Objekt-OIDs mit UUID-Baskets und modellierten Objektkennungen ohne
`--create-tid-col`. Die Mischläufe prüfen den Katalog, den XTF-Wert,
das Update und das datensatzübergreifende Referenzziel.
`--tests '*NumericIdentityInteropTest.*BasketOid*'` prüft denselben
Werkzeugwechsel mit numerischen Basket-OIDs und UUID-Objekt-OIDs ohne
Import- oder Exportoptionen zur Übernahme von Transferkennungen.
Der Katalogvergleich und der native XTF-Transfer über Referenzschemata
decken alle drei Vererbungsprofile ab. `ObjectIdStorageTest` prüft diese
Profile in eigenen Schemata.

`--tests '*CustomRowIdInteropTest'` prüft in beiden Werkzeugrichtungen
Referenzschemata mit `--t_id_Name Row_Custom`. Der Austausch enthält eine
Struktur, eine Rolle und indizierte Punkte in Haupt- und Hilfstabelle.
`CustomRowIdStorageTest` prüft Update, Replace und Delete, die GeoPackage-
ID-Vergabe oberhalb eines manuell gesetzten Werts und die Ablehnung
inkonsistenter Primärschlüssel.

Die SQL-Profilfälle liegen in `SchemaProfileInteropTest`. Für diese Auswahl
verwende `./gradlew :interlis-db:dbInteropTest --tests '*SchemaProfileInteropTest'`.

Die `*ProfileNullability*`-Fälle tauschen Pflichtskalare und optionale
Werte in Referenzschemata ohne `--sqlEnableNull` aus. Sie prüfen den
Rollback bei einer verletzten SQL-Pflichtspalte.
Die `*ProfileRequiredRoles*`- und `*ProfileRequiredGeometries*`-Fälle
vergleichen strikte Referenz- und eigene Schemata und prüfen den
Werkzeugwechsel in beiden Richtungen. `*ProfileStrictLinks*` prüft beide
Rollenspalten und Vorwärtsreferenzen eigenständiger n:m-Links im strikten
Schema. `SqlConstraintTest` prüft die stabilen IDs und den Rollback beim
fehlenden oder falschen Ziel. `*ProfileStrictSmart1*` prüft ein
gemeinsames Pflichtfeld und die nullable Spalten zweier Geschwistertypen in
einer Smart1-Tabelle. `*ProfileStrictSmart2*` prüft kopierte
Pflichtfelder und eine zwingend belegte Rollenspalte auf einer konkreten
Tabelle. `SqlConstraintTest` prüft stabile IDs beim Update und den Rollback
bei einem fehlenden Pflichtfeld. `*ProfileMandatoryChecks*` vergleicht die
aktiven PostgreSQL-Prüfungen und nullable GeoPackage-Spalten. Der Mischlauf
bindet Vorwärtsreferenzen mit Strukturattribut, eingebetteter Rolle und in
XTF 2.4 direktem Klassenattribut. `SqlConstraintTest` prüft die Rollbacks
bei fehlenden Zielen und bei der Verletzung eines SQL-Checks.
`*ProfileNestedStructures*` prüft Einzelwerte, Listen und Bags in
Strukturen. `*ProfileRequiredHierarchy*` prüft Pflichtfelder und zwei
Rollen auf dasselbe Ziel in einer `newClass`-Hierarchie.
`*ProfileRequiredGeometryFragments*` prüft Pflichtgeometrien und
optionale Werte in aufgeteilten Geometrietabellen.
Die `*ProfileForeignKeys*`-Fälle vergleichen die beiden Einzelprofile für
Fremdschlüssel und referenzierende Indizes, auch nach `--add-models`.
Der gemeinsame Austausch für beide Optionen läuft in
`*ProfileMetaInformation*`.
Die `*ProfileHierarchyKeys*`-Fälle vergleichen Fremdschlüssel in
`newClass`- und Smart2-Schemata sowie den Austausch von Geometriehilfszeilen,
Beziehungstabellen und polymorphen Verweisen.
Die `*ProfileDiscriminator*`-Fälle prüfen `T_Type` in flachen Klassen,
Hierarchien, Struktur- und Linktabellen nach dem Austausch in beiden Richtungen.
Die `*ProfileStandardColumns*`-Fälle vergleichen das Einzelprofil für
`T_datasetname` samt Indexzuwachs bei `--add-models`. Der gemischte Austausch
verwendet das kombinierte Profil mit Auditspalten. Die Fälle vergleichen die
Datasetzuordnung, den Benutzer und die gespeicherten Zeitstempel nach beiden
Imports.
Die `*ProfileUniqueBasket*`-Fälle reproduzieren den Fehler bei der
ili2db-Schemaerzeugung für `UNIQUE (BASKET)` in INTERLIS 2.4 und tauschen
Daten in einem mit `interlis-db` erzeugten Schema aus.
Die `*ProfileMetaInformation*`-Fälle vergleichen `T_ILI2DB_META_ATTRS`
einschliesslich einer inversen Rolle. Die Mischläufe kombinieren Smart2,
Fremdschlüssel, Indizes, zusammengesetzte Schlüssel, SQL-Bereichsprüfungen
und Aufzählungsmetadaten. Sie prüfen die gespeicherten Constraints und den
Austausch ganzzahliger und dezimaler Grenzwerte in beiden Richtungen.

`--tests '*ScalarInteropTest'` bündelt die skalaren Werte in je einem
Schema pro Backend und XTF-Version. Die Fälle vergleichen Katalog und
Fachwerte in beiden Werkzeugrichtungen und Schematypen. Sie prüfen auch
die Dezimalrundung beim ili2db-Import, den gespeicherten SQL-Namen einer
umbenannten FORMAT-Spalte und den Unicode-Exportfehler von ili2gpkg
in XTF 2.3. Modellnamenswerte und Alignment-Codes werden im Standard- und
im Textprofil geprüft. Die Alignment-Fälle vergleichen auch die benannte
Domäne und die Anzeigetextspalten.
Bei numerischen OID-Attributen prüfen die Fälle die unveränderte
Schreibweise, SQL `NULL` und `typeKind=OID`.
Die Dezimalarrays verwenden ein eigenes `--coalesceArray`-Profil
und prüfen die Reihenfolge, Duplikate, SQL `NULL` und die numerische Kodierung.

`--tests '*EnumerationInteropTest'` prüft den Katalog und beide
Werkzeugrichtungen für SQL-ITF-Codes, Anzeigetexte, gemeinsame und
getrennte Lookup-Tabellen sowie gespeicherte Lookup-IDs. Der ID-Fall
kombiniert geerbte und erweiterte Definitionen, abweichende gespeicherte
IDs und einen ili2db-Folgeimport. Inline-Aufzählungen mit `EXTENDED`
prüfen geteilte und kopierte Spalten, die Lookup-Zeilen je Deklaration
sowie Lookup-IDs mit Fremdschlüssel und Anzeigetext. Weitere Fälle prüfen
den Werkzeugwechsel nach `--add-models` sowie Arrays mit ITF-Codes oder Lookup-IDs.
Die Alignment-Fälle prüfen gespeicherte Codes und Lookup-IDs, Anzeigetexte
und die Reihenfolge der vordefinierten Lookup-Werte.

`--tests '*ArrayScalarInteropTest'` bündelt skalare LIST- und BAG-Arrays,
optionale Einzelstrukturen sowie EXPAND und JSON in einem Modell pro
Sprachversion. Katalog und Datenaustausch werden in beiden Schematypen
geprüft. Ein ili2db-Import nach `--add-models` prüft die Array-Einstellung
und die gemeinsame ID-Vergabe. Eine Gegenprobe erhält den bekannten
ili2db-Exportfehler bei umhüllten `NULL`-Elementen und prüft den erfolgreichen
Export mit `interlis-db`.

`--tests '*ScalarCollectionInteropTest'` vergleicht die Kataloge und den
Werkzeugwechsel für die normalen XTF-2.4-Hilfstabellen skalarer Listen,
Bags und lokaler Referenzsammlungen. Der ili2db-Export nach einem nativen
Update prüft gekürzte, umsortierte und geleerte Sammlungen. Ein
Referenzimport im eigenen Schema prüft die gemeinsame ID-Vergabe.
`ReferenceCollectionStorageTest` prüft stabile IDs, Rollback bei
fehlenden Zielen und Schutz bei einem gespeicherten basketfremden Verweis.
Der Mischlauf prüft auch Sammlungen mit Obergrenze eins in Fachtabellenspalten
und liest nach Updates beider Werkzeuge den gespeicherten Zustand.
`SingleCollectionStorageTest` prüft insbesondere SQL `NULL` und Leertext,
Vorwärtsreferenzen, stabile IDs und den Rollback bei einem zweiten Element.
Die numerischen Fälle vergleichen 64-Bit-Ganzzahlen und Festkommawerte
in Hilfstabellen und Fachtabellenspalten. `NumericCollectionStorageTest`
prüft die Genauigkeit je Backend und Rollback bei einem späten Überlauf.
Die Datums- und Formatfälle prüfen Schaltjahrdaten, führende Nullen
und fehlende Werte in beiden Speicherformen. `DateFormatCollectionStorageTest`
prüft die JDBC-Werte und den Rollback bei einem späten ungültigen SQL-Datum.
Die Uhrzeit- und Datumszeitfälle prüfen Millisekunden in beiden
Speicherformen mit ili2db in UTC. `TimeCollectionStorageTest` prüft
die SQL-Werte und den Rollback bei einem späten Datumszeitwert mit
Submillisekunden.

`--tests '*ExternalReferenceCollectionInteropTest'` prüft den Katalog,
den Werkzeugwechsel über zwei Baskets und den Export des Quellbaskets
für direkte `EXTERNAL`-Referenzsammlungen in Hilfstabellen und
Einzelwertspalten. Der Mischlauf prüft auch das Referenzupdate der
Einzelwerte.
`ExternalReferenceCollectionStorageTest` prüft bereits gespeicherte
Ziele, mehrdeutige oder fehlende Treffer, Rollback und Löschschutz.
`--tests '*DependentReferenceCollectionInteropTest'` prüft dieselben
Speicherformen über ein importiertes `DEPENDS ON`-Topic.
`DependentReferenceCollectionStorageTest` prüft den Löschschutz bei
alleiniger Auswahl des Zielmodells.
`--tests '*ExternalTextCollectionInteropTest'` prüft Textreferenzen in
beiden Speicherformen bei leerer Zieltabelle, einschliesslich Indizes
und Fremdschlüsseln. `ExternalTextCollectionStorageTest` prüft die
Referenzwerte nach Update und Löschen der Zielobjekte.

`--tests '*Smart1DirectCollectionInteropTest'` prüft skalare Hilfstabellen
mit gemeinsamem und mit getrennten physischen Eigentümern. Der
Referenzexport liest den Zustand nach einem nativen Update.
`Smart1DirectCollectionStorageTest` prüft stabile IDs und eine beschädigte
Hilfszeile, die einem Geschwistertyp zugeordnet ist.
`--tests '*Smart2DirectCollectionInteropTest'` prüft den Katalog und
Werkzeugwechsel für kopierte Sammlungen in zwei konkreten Tabellen.
Beide Smart-Mischläufe prüfen auch geerbte numerische Sammlungen und
Sammlungen mit `DATE`, `FORMAT`, `TIMEOFDAY` und `DATETIME`.
`Smart2DirectCollectionStorageTest` prüft stabile IDs beim Update
und die Bereinigung der Hilfszeilen bei Replace und Delete.

`--tests '*ArraySmart2InteropTest'` vergleicht die geerbten Array-Spalten
in den konkreten Tabellen und prüft beide Werkzeugrichtungen in beiden
Schematypen. Der ili2db-Export nach einem nativen Update prüft eine gekürzte
und eine geleerte Liste.

`--tests '*ArrayReferenceInteropTest'` vergleicht die Kataloge und prüft
Vorwärtsreferenzen sowie Reihenfolge und doppelte Ziele im XTF und in den
SQL-Arrays beider Schematypen. Ein ili2db-Folgeimport prüft die gemeinsame
ID-Vergabe.

`AssociationCollectionInteropTest` prüft Sammlungen auf eigenständigen
und eingebetteten Links. Die Strukturhüllen laufen mit XTF 2.3 und 2.4.
`ReferenceOwnerCollectionInteropTest` und `ExternalHierarchyCollectionInteropTest`
prüfen Referenzsammlungen in Hierarchien und Strukturen. Der Katalogvergleich
berücksichtigt die Referenzspalten nach SQL-Namen, weil ili2db deren
physische Reihenfolge variieren kann.

`ExpandedCollectionInteropTest`, `TypedArrayInteropTest` und
`ExternalArrayInteropTest` prüfen direkte XTF-2.4-Sammlungen mit
EXPAND und ARRAY. `JsonCollectionInteropTest` prüft direkte Skalare
und Referenzen sowie verschachtelte Struktur-LISTs und -BAGs in JSON
mit XTF 2.3 und 2.4. Bei einer inneren Sammlung mit einem Element
prüft der Mischlauf den erwarteten Referenzfehler und den Export des
von `interlis-db` gespeicherten Arrays mit ili2db.

`--tests '*StructureMappingInteropTest'` prüft EXPAND für Einzelwerte,
LIST, BAG, Verschachtelung und die Rückkehr zur Strukturtabelle bei
Obergrenze sechs in einem Modell. Der Smart2-Lauf prüft die beiden
Eigentümertabellen und den gemischten Export nach Update. Das JSON-Schema
kombiniert JSON und expandierte Spalten in derselben Tabelle und
unterscheidet SQL `NULL` vom leeren Objekt. Die Schemafälle prüfen
`--add-models` und einen weiteren ili2db-Import zur ID-Vergabe.

`--tests '*StructurePointInteropTest'` vergleicht die Kataloge für XY- und
XYZ-Punkte in regulären Strukturtabellen. Die Mischläufe prüfen Dimension,
SRID, Koordinaten, SQL-`NULL`, Rückverweise und Listenpositionen in beiden
Werkzeugrichtungen.
`--tests '*StructureLineInteropTest'` prüft entsprechend gerade Linien
und Kreisbögen in XY und XYZ. `StructureSurfaceInteropTest` prüft Flächen
mit und ohne Innenring und eine fehlende Geometrie. `StrokeGeometryInteropTest`
prüft die segmentierte XY-Linie und XY-Fläche in Strukturtabellen.
`--tests '*StructureGeometryLayoutInteropTest'` prüft mehrere direkte
Geometriespalten im PostGIS-Standardlayout und in GeoPackage mit
`--gpkg-multi-geom-per-table`. Derselbe Datensatz prüft in beiden
Werkzeugrichtungen das aufgeteilte Layout mit GeoPackage-Standardoptionen
und mit PostGIS `--one-geom-per-table`.
`--tests '*StructureGeometryHierarchyInteropTest'` prüft in beiden
Werkzeugrichtungen einen geerbten Punkt in der Strukturbasistabelle und
eine im Untertyp deklarierte Linie in der zugehörigen Kindtabelle.
Die Fälle mit `--tests '*StructureGeometryHierarchyInteropTest.*FragmentHelper'`
prüfen die ausgelagerte Linie am Kindfragment mit Referenzimport, nativem
Export und Referenzreimport im selben Schema. Sie reproduzieren den
Referenzexportfehler `max one POLYLINE value allowed` mit ili2db 5.5.2.
`--tests '*Smart1StructureGeometryInteropTest'` prüft Smart1-Punkte in
der gemeinsamen Strukturtabelle sowie Punkte und Linien im aufgeteilten
Layout mit dem Werkzeugwechsel in beide Richtungen.
`--tests '*Smart1StructureBranchesInteropTest'` prüft die Rückverweise
und die Reihenfolge einer Liste mit zwei konkreten Strukturzweigen.
`--tests '*Smart2StructureGeometryInteropTest'` prüft kopierte Geometrien
in beiden Tabellenlayouts und die gemeinsame Listenfolge aus den Tabellen
der Basis und ihrer Untertypen.
`--tests '*Smart2InheritedStructureInteropTest'` prüft für ein geerbtes
Einzelattribut und eine geerbte Liste die Rückverweise auf zwei physische
Elterntabellen und den Werkzeugwechsel.
`--tests '*StructureCollectionInteropTest'` prüft den Katalog und den
Werkzeugwechsel für XTF-2.4-Sammlungen in Strukturen. Bei `MULTICOORD`
prüft er Punktfolge, Duplikat, XYZ-Höhen, SQL-`NULL` und Rückverweise.
Bei `MULTIPOLYLINE` prüft er die Reihenfolge der Linienteile, Bogenstützpunkte
und XYZ-Endpunkte. Bei `MULTISURFACE` prüft er mehrere Flächenteile mit
Bogen und Innenring sowie die Besitzerzuordnung. Der XTF-2.4-Fall in
`StrokeMultiGeometryInteropTest` prüft die segmentierten XY-Linien- und
Flächensammlungen in den Strukturtabellen.

<a id="ili2db-json-export-reproduzieren"></a>

Für die Reproduktion des JSON-Exportfehlers genügen die vier Fälle unten.
Das jeweilige Referenzwerkzeug erstellt das Schema mit `--coalesceJson`,
importiert den Datensatz mit einer leeren inneren Struktur und versucht,
ihn mit `--exportTid` zu exportieren. Der Test bestätigt den Fehlertext
und prüft den erfolgreichen Export aus derselben Datenbank mit
`interlis-db`. [Fehlerbeschreibung und Beispielwert](../usage/database.md#ili2db-json-exportfehler)

```sh
./gradlew :interlis-db:dbInteropTest --tests '*StructureMappingInteropTest.*JsonCollections*'
```

`--tests '*CatalogueReferenceInteropTest'` prüft die CHBase-V1-Katalog-
referenzen mit `--coalesceCatalogueRef` und einem separaten Katalogdatensatz.
Die Gruppen `*NewClass*` und `*Smart2*` vergleichen den Katalog, die
SQL-Zielspalten und beide Werkzeugrichtungen in beiden Schematypen.
Ein ili2db-Folgeimport prüft die gemeinsame ID-Vergabe. Die Gruppe
`*Direct24*` prüft ein direktes `REFERENCE TO` im Referenzschema.

`--tests '*ChbaseTextInteropTest'` prüft `--expandMultilingual` und
`--expandLocalised` im selben Schema und in einer XTF-Lieferung mit zwei
Baskets. Katalogvergleich, beide Werkzeugrichtungen in beiden Schematypen
und ein ili2db-Folgeimport decken die SQL-Abbildung und die ID-Vergabe ab.
`--tests '*ChbaseGeometryInteropTest'` bündelt Multipunkte, Multilinien und
Multiflächen in einer Lieferung mit drei Baskets. Katalogvergleich und beide
Werkzeugrichtungen in beiden Schematypen prüfen doppelte Punkte, gerichtete
Linien, Kreisbögen, Innenringe und die SRIDs. Ein ili2db-Folgeimport prüft
die gemeinsame ID-Vergabe. Die separat auswählbaren Smart2-Fälle verbinden
geerbte Sprachwerte mit einer Multipunkt-Hilfstabelle und prüfen den
ili2db-Export nach einem nativen Update. Die Auswahl `*Xyz*` in
`ChbaseGeometryInteropTest` prüft alle drei kompakten XYZ-Geometrien
in Hilfstabellen sowie Z-Werte an Punkten und Bogenendpunkten.
`ChbaseGeometryStorageTest` prüft die Z-Grenzen, das Leeren einer
Geometrie, stabile IDs und den Rollback bei einer späten fehlenden Ordinate.

`--tests '*SmartClassInteropTest'` prüft skalare Werte, polymorphe
Referenzen und den Katalog beider Schemaerzeuger. Die Smart1-Skalarfälle
verwenden die Standardwahl von ili2db. Der Smart2-Folgeimport prüft die
gemeinsame ID-Vergabe. Beim Smart2-Katalogvergleich wird die Reihenfolge
innerhalb eines Satzes alternativer Fremdschlüsselspalten normalisiert.

`--tests '*SmartPayloadInteropTest'` verbindet Struktur- und Geometriemodell
in einem Schema pro Smart-Profil und einer Lieferung mit zwei Baskets.
Die Fälle vergleichen die Kataloge und prüfen Struktureigentümer und
Geometriezuordnungen in beiden Werkzeugrichtungen. Die XTF-Prüfung ordnet
die Baskets über Modell und BID zu.

`--tests '*SmartMutationInteropTest'` prüft in beiden Layouts einen
ili2db-Import, ein natives Update und den anschliessenden ili2db-Export. SQL
und XTF belegen stabile IDs, den geerbten Wert und die Änderung.

`--tests '*ModelSourcesInteropTest'` bündelt gemeinsam und transitiv
gespeicherte Modellquellen sowie importierte Strukturen in einer Lieferung
mit drei Baskets. Der Katalogvergleich prüft die Modellzeilen und die
Abbildung. Nach dem Entfernen der lokalen Modelldateien laufen beide
Werkzeugrichtungen in beiden Schematypen.

`--tests '*MultiModelInteropTest.*Mixed*'` prüft gleichnamige Klassen,
gemischte Datensätze und die SQL-Zuordnungen in beiden Schematypen. Der
ili2db-Export folgt auf ein selektives natives Update. Ein Folgeimport
überprüft die gemeinsame ID-Vergabe. Die Auswahl `*ImportedTopic*` prüft
`DEPENDS ON` mit einem separaten Zieldatensatz und zwei Referenzformen.

`--tests '*ModelExtensionInteropTest'` vergleicht additive Erweiterungen
eines befüllten Schemas mit dem gestuften ili2db-Schemaimport. Die
Mischläufe prüfen unabhängige Modelle, gemeinsame Domänen, externe
Rollen in neuen Tabellen, Smart2-Untertypen mit eigener Tabelle und
einen Smart1-Untertyp mit passendem `T_Type`. Der strikte Fall prüft
`NOT NULL` in der hinzugefügten Tabelle. Beide Werkzeuge lesen die
bestehenden Daten und tauschen Daten im erweiterten Schema aus.
Ein ili2db-Folgeimport prüft die gemeinsame ID-Vergabe.

Der Transfer von Smart1-Fragmenten, gemeinsam genutzten Strukturlisten
und polymorphen Smart2-Referenzen verwendet vollständig aufgebaute
Schemata. `--tests '*SmartReferenceInteropTest'` prüft eingebettete Rollen,
Referenzattribute und anonyme n:m-Linkzeilen.
Im Smart1-Fragmentfall wird der Basket des Basismodells mit `interlis-db`
importiert, da ili2db 5.5.2 bei diesem Import `T_Type` leer lässt. Die
Fragmente werden in beiden Werkzeugrichtungen ausgetauscht.

`--tests '*ExportSelectionInteropTest.*Baskets*'` vergleicht die
Basket-Auswahl mit ili2db `--baskets` und importiert die XTF-Dateien mit
dem jeweils anderen Werkzeug.
`--tests '*ExportSelectionInteropTest.*Topics*'` vergleicht die exakte
Topic-Auswahl über mehrere Datensätze und den leeren Transfer mit
ili2db `--topics`.
`--tests '*ExportSelectionInteropTest.*Models*'` prüft automatisch benannte
Importe und den Modellexport über Datensatzgrenzen hinweg aus derselben
Referenzdatenbank. Die Auswahl `*MissingBid*` vergleicht den BID-Ersatzwert
nach einem Referenzimport ohne `--importBid` und die Auflösung externer
Verweise auf enthaltene und ausgelassene Zielbaskets.
`--tests '*ExportSelectionInteropTest.*Datasets*'` prüft den gemeinsamen
Export mehrerer Datensätze samt datensatzübergreifender Referenz und
gegenseitigem Wiederimport.

`--tests '*TranslationInteropTest'` bündelt skalare und verschachtelte
Baskets im Katalogvergleich und Werkzeugwechsel. Ein weiterer Fall
ergänzt ein befülltes ili2db-Schema und prüft die erhaltenen IDs, den
Austausch neuer Lieferungen und die explizite Ausgabesprache. XTF 2.3
prüft den Sprachwechsel in beide Richtungen. XTF 2.4 exportiert mit den
Namen des Originals. `TranslationStorageTest` prüft beschädigte oder
fehlende Quellen und die abgewiesene Ausgabesprache mit bytegenau
erhaltener Zieldatei. Nach einem nativen Update liest ili2db die
geänderte Übersetzung. Stabile IDs, falsche Modellauswahl, Replace und
Delete prüft `TranslationStorageTest` direkt.

`--tests '*TopicInheritanceInteropTest'` bündelt geerbte Klassen,
Klassenfragmente, Attributverfeinerung und Referenzen in fünf Baskets.
Der Mischlauf vergleicht den Katalog und prüft den Werkzeugwechsel in
beiden Schematypen. `TopicInheritanceStorageTest` prüft unzulässige
Geschwistertypen, gespeicherte abstrakte Baskets und den Rollback bei
einer Referenz in den falschen Basket. Ein ili2db-Export nach nativem
Update prüft die aktualisierten Werte der Fragmente. Der eigene DB-Test
prüft stabile IDs, eingehende Referenzen und den Erhalt unabhängiger
Datensätze bei Mutationen im NewClass-Layout. Der Basismodell-Export
vergleicht `--export-model` mit ili2db `--exportModels`. Beide Werkzeuge
importieren die Ausgabe des jeweils anderen in ein reines Basisschema.
Der Mischlauf prüft Koordinaten und SRID eines geerbten Punkts sowie
vorhandene und ausgelassene Struktur-Einzelwerte, die Listenreihenfolge
sowie BAG-Duplikate, leere Strukturen und ein ausgelassenes BAG. Bei
verschachtelten Strukturen aus einem Modellimport prüft er die qualifizierten
Typnamen, die Listenreihenfolge und die Rückverweise im Basisschema.
Strukturreferenzen mit `RESTRICTION` und direkte Klassenreferenzen in XTF 2.4
verweisen lokal auf ein zum Basistyp reduziertes Objekt. Die Mischläufe
prüfen die Fremdschlüssel und ausgelassene Werte nach dem Reimport.
Eigene DB-Tests prüfen den Zielabgleich auch ohne Assoziationen oder
Strukturreferenzen und den Dateierhalt bei einem entfallenden Ziel.
Eine geerbte 1:n-Rolle und ein anonymer n:m-Link werden über ihre Zielverweise
im XTF und die Fremdschlüssel im Ziel kontrolliert. Der eigene Test prüft
die unveränderte Zieldatei bei doppeltem `T_Seq`, einem unerreichbaren Basistopic und einem
bei der Projektion entfallenden Rollenziel.

`--tests '*BaseRoleInteropTest'` prüft beim Basismodellexport beide
Zielalternativen einer eingebetteten `OR`-Rolle im XTF und in den
Fremdschlüsselspalten nach dem Reimport. Ein Untertyp der zweiten
Alternative wird von ili2db importiert, mit `interlis-db` projiziert und
von ili2db ins Basisschema übernommen. `BaseRoleStorageTest` prüft die
bytegenau erhaltene Zieldatei, wenn das zweite Ziel bei der Projektion
entfällt. Bei alternativen Eigentümern prüfen die Mischläufe die Rolle
an beiden projizierten Klassen. Der eigene DB-Test leert den Verweis
auf dem zweiten Eigentümer und prüft die ausgelassene Rolle sowie den
erhaltenen Verweis auf dem ersten Eigentümer.
Bei anonymen n:m-Links mit einem `OR`-Ende prüft der Mischlauf die
Endpunktpaare, skalaren Werte und belegten Fremdschlüsselspalten.
Der kombinierte Reimport enthält Untertypen der zweiten Alternative
sowohl für die eingebettete Rolle als auch für den n:m-Link.
`BaseRoleStorageTest` prüft auch den atomaren Abbruch bei einem
entfallenden Linkende.
Bei anonymen Links mit drei Rollen vergleicht der Mischlauf die Zieltripel
und ihre Attributwerte im XTF und nach dem Reimport. Der eigene DB-Test
prüft den atomaren Abbruch, wenn das dritte Ziel bei der Projektion entfällt.
Für lokale n:m-Links mit eigener OID vergleicht der Mischlauf UUID,
Text-OID, Endpunkte und Attribute im XTF und im reimportierten Basisschema.
Ein eigener DB-Fall prüft den Dateierhalt bei einem entfallenden Ziel.

`--tests '*BaseExternalRoleInteropTest'` prüft externe Rollen und
Referenzattribute mit und ohne exportierten Zielbasket. Beim separaten
Reimport ist der Zielbasket bereits geladen. XTF 2.3 prüft auch die nur
vom nativen Export erhaltene Ziel-BID. `BaseExternalRoleStorageTest`
prüft den Dateierhalt, wenn das Zieltopic selbst projiziert werden müsste.

`--tests '*TopicRefinementInteropTest'` vergleicht Enum-,
Text-, Ganzzahl- und Festkommaverfeinerungen im abgeleiteten Topic in beiden Werkzeugrichtungen.
`TopicRefinementStorageTest` prüft die unveränderte SQL-Identität beim
Update der Enum- und Ganzzahlwerte sowie die Textbreite der Basisspalte.
Die Mischläufe prüfen einen exakten Ganzzahlwert oberhalb von 2^53. Ein
PostGIS-Fall prüft zehnstellige Modellgrenzen mit numerischen SQL-Prüfungen.
Beim verfeinerten Festkommawert vergleichen die Mischläufe den Zahlenwert
und die SQL-Abbildung. Der eigene DB-Test prüft die SQL-Basisgrenzen.
Der anschliessende Basismodell-Export reduziert unterteilte Enum-Blätter.
Die Mischläufe importieren die Ausgabe des jeweils anderen Werkzeugs ins
Basisschema. Der Mischlauf prüft für einen verfeinerten optionalen
Strukturwert auch Rückverweis, gemeinsames `T_Id` und `T_Basket` sowie den
Strukturtyp im normalen und im projizierten Export. Der eigene Test prüft
die unveränderte Zieldatei bei einem Code ohne Basiswert und bei einer
Strukturzeile ausserhalb des verfeinerten Typzweigs. Für verfeinerte Listen
und BAGs prüft der Mischlauf die SQL-Positionen und Duplikate im Basisschema.
XTF-Listen werden in Reihenfolge geprüft, BAGs nach Elementhäufigkeit.
Der eigene Test kürzt und sortiert die Liste um und leert das BAG bei
stabiler Eltern-ID. Für beide Sammlungsarten prüft ein falscher Elementtyp
in einem späteren Objekt den Rollback.
Ein weiterer DB-Fall prüft, dass der Export auf ein Zwischenmodell dessen
geerbten Strukturtyp für Einzelwert und Liste erhält.

`--tests '*DatasetMutationInteropTest'` prüft in beiden Schematypen den
Werkzeugwechsel über `update`, `replace` und `delete`. SQL und XTF belegen
die stabilen IDs beim Update und den Ersatz der Daten beim Replace. Ein
weiterer ili2db-Import prüft die gemeinsame ID-Vergabe. Eine Gegenprobe
prüft die Behandlung der `ORDERED`-Position beim gemischten Update. In
einem Schema ohne `--createTidCol` vergleichen beide Werkzeugrichtungen
ausserdem die stabilen Basket- und Objekt-OIDs und die erhaltenen SQL-IDs.
Der Mischlauf vergleicht auch die Tabellen zu `--createImportTabs` und
prüft die Statistik beider Werkzeuge einschliesslich leerer Baskets.
`DatasetMutationTest` prüft ihren Rollback bei einem späten Fehler.
`--tests '*SpatialIndexInteropTest'` vergleicht die RTree- und GiST-Definitionen
beider Schemaerzeuger. Die Fälle tauschen gerade und gebogene Geometrien
gemeinsam aus und prüfen die räumlichen Treffer nach einem Update durch
ili2db. Die XTF-2.4-Fälle prüfen zusätzlich die Reihenfolge der Geometrieteile.

`--tests '*XyzGeometryInteropTest'` vergleicht die Kataloge und die
Z-Werte von Punkten, Bögen, Linien und Flächen in beiden Werkzeugrichtungen.
Die XTF-2.4-Fälle prüfen auch die Reihenfolge der XYZ-Sammlungen.
`XyzGeometryStorageTest` prüft XY-Indexhüllen, den Z-Platzhalter für
Bogenstützpunkte in PostGIS und den Rollback bei fehlenden Höhen oder
gemischten Dimensionen.

`--tests '*GeometryLayoutInteropTest'` vergleicht die Kataloge für gemeinsame
Geometriespalten und für Hilfstabellen. Klassen mit mehreren Geometrien
und die Klassenhierarchie teilen sich je Layout dasselbe Schemapaar.
Der Mischlauf prüft auch Updates. Bei Hilfstabellen bleiben der
Referenzimport mit nativem Export und der dokumentierte
[Fehler des Referenzexports](../usage/database.md#referenzprofil) abgedeckt.
`GeometryLayoutStorageTest` prüft räumliche Indizes, stabile IDs,
SQL-`NULL`, beschädigte Basketzuordnungen und Rollback per JDBC.

`--tests '*CrsDefaultsInteropTest'` prüft Schema- und Modellstandards und
bündelt Punkte und Geometrien mit `VERTEX`-Domänen. Eigene Fälle prüfen
den statischen generischen Kontext in XTF 2.4 und die lokale GeoPackage-ID
gegen den EPSG-Code im Geometrie-Header.

`--tests '*MultiSrsInteropTest'` prüft gemischte SRIDs und feste EPSG-Suffixe
mit Geometriespalten in der Fachtabelle und in Hilfstabellen. Die Fälle
vergleichen die Kataloge und prüfen beide Werkzeugrichtungen in beiden
Schematypen. Im eigenen Schema liest ili2db auch den Zustand nach einem Update.
Feste EPSG-Suffixe werden auch mit `--sql-not-null` geprüft. Der
Katalogvergleich umfasst Pflichtspalten und optionale Geometrien.

`--tests '*BasketCrsInteropTest'` prüft alternative Topics in XTF 2.3 und
aufgeschobene Domänen in XTF 2.4. Die Punktfälle vergleichen die Kataloge
und prüfen beide Werkzeugrichtungen, den Wechsel nach Replace und in XTF 2.4
einen leeren Basket und den Folgeimport. Die XTF-2.4-Fälle mit `DeferredMulti`
und `DeferredCurves` prüfen 3D-Sammlungen beziehungsweise Kurven und Flächen.

Die Tests zu aufgeschobenen `VERTEX`-Domänen prüfen den Werkzeugwechsel
mit `--disableValidation` auf der ili2db-Seite. Der Validator von 5.5.2
bricht bei generischen Stützpunktdomänen mit offenen Achsgrenzen ab.

Für `EXTERNAL`-Referenzattribute prüft die Suite frühere und spätere Ziele
im selben Datensatz, den konkreten Zieltyp, die Datensatzisolierung und
den Rollback bei fehlendem Ziel oder falscher BID. Sie liest auch einen
XTF-2.3-Referenzexport ohne Ziel-BID erneut ein.
Ein separat importierter Katalog prüft zusätzlich die Suche im selben Schema,
den Wiederimport des Quellexports und den Fehler bei mehrdeutigem Ziel.
Die UUID-Mischläufe vergleichen die physische Identitätsspalte,
die `oidDomain` und die normalisierte UUID in SQL und XTF.
Bei eingebetteten 1:n- und 1:1-Rollen ohne eigene Attribute prüft sie die
Rollenspalten am Eigentümer, ausgelassene Rollen und Rollback bei einem
Ziel ausserhalb des deklarierten Hierarchiezweigs.
Bei eigenständigen n:m-Links prüft sie die beiden SQL-Schlüssel und
die anonymen XTF-Links. Eine basketfremde lokale Rolle löst einen Rollback aus.
Bei attributierten eingebetteten 1:n-Links vergleicht sie die verschachtelte
Nutzlast, die direkte Referenz mit SQL `NULL` und das Fehlen der Rolle.
Eine zusätzliche Linkzeile zum selben Eigentümer lässt den Export scheitern.
Ein eigenes Modell mit `DEPENDS ON` prüft die Baskets beider Topics,
die Zuordnung zur deklarierten Zielklasse und die konkrete Ziel-TID.
Bei eingebetteten 1:n-Rollen zwischen Topics prüft es die Rollenspalte
am lokalen Eigentümer und die eingebettete Nutzlast aus einer Linktabelle.
Bei eigenständigen n:m-Links und 1:n-Links mit fremder n-Seite prüft es
den Basket des Links, beide Ziel-TIDs und die eigenständigen XTF-Objekte.

```sh
./gradlew :interlis-db:dbInteropTest
```

`--tests '*StrokeGeometryInteropTest'` bündelt gerade und segmentierte
XY-Polylinien, Punkte, `SURFACE` mit Innenring und benachbarte `AREA`-Objekte
in einer Lieferung pro Sprachversion. Der Mischlauf prüft den Katalog,
die Bogenstützpunkte und Koordinatentoleranzen, den gemeinsamen gebogenen
Rand sowie einen mehrteiligen Rand in XTF 2.3. Ein ili2db-Folgeimport prüft
die gemeinsame ID-Vergabe. Die Schemaerweiterung übernimmt `--strokeArcs`
für eine weitere Flächenspalte. `StrokeGeometryStorageTest` prüft
umbenannte Spalten, grosse Bögen, Vollkreise, kollineare Stützpunkte,
Sehnentoleranz und Rollback am Koordinatenlimit. Dazu kommen die
Ablehnung von XYZ und der Erhalt der XTF-Datei bei fehlerhaften
Spaltenmetadaten, Katalogtypen oder WKB-Werten.

`--tests '*StrokeMultiGeometryInteropTest'` prüft den Katalog und den
Werkzeugwechsel für CHBase-`MultiLine`, `MultiDirectedLine` und
`MultiSurface` mit zwei Baskets derselben Lieferung. XTF 2.4 ergänzt
einen Basket mit `MULTIPOLYLINE`, `MULTISURFACE` und `MULTIAREA`.
Die Prüfungen umfassen Reihenfolge, Richtung, Bogenstützpunkte,
Innenringe sowie EPSG:2056 und EPSG:21781.
`StrokeMultiGeometryStorageTest` prüft den Export leerer
`MULTIPOLYGON`-Werte neben befüllten Sammlungen.

`--tests '*StrokeSmart2InteropTest'` prüft geerbte, segmentierte
Geometrien in einer indizierten Hilfstabelle. Der ili2db-Export nach
einem nativen `update` prüft Punkt, Linie und Text.
`StrokeSmart2StorageTest` prüft stabile Objekt- und Basket-IDs,
räumliche Treffer und die Bereinigung beim Löschen. PostgreSQL
weist den GiST-Zugriff mit `EXPLAIN` nach, GeoPackage prüft den RTree.

Die Auswahl `--tests '*BaseMappingInteropTest.geoPackage*'` läuft ohne Docker.
Der Basislauf vergleicht vor dem ersten Datenimport den SQL-Katalog und die
Metadaten der erzeugten Schemata. Die GeoPackage-Erweiterungseinträge für
Polylinien und Flächen werden separat geprüft. Die Tests vergleichen Punkte,
gerade und gebogene Segmente, Aussen- und Innenringe, die gemeinsame Kante
benachbarter `AREA`-Objekte, SRS und `NULL` für XTF 2.3 und 2.4 in beiden
Werkzeugrichtungen. In 2.3 prüfen sie auch die Zusammenführung eines
geteilten Randes. In 2.4 prüfen sie die geordneten Teile von
`MULTICOORD`, `MULTIPOLYLINE`, `MULTISURFACE` und `MULTIAREA`. Nach einem
weiteren Referenzimport im eigenen Schema prüft JDBC die gemeinsame ID-Vergabe,
die Basket-Zuordnung und einen Marker mit seiner Verknüpfung. `GeometryStorageTest`
prüft Rollback und Exportfehler für Geometrien sowie den Export leerer
SQL-Sammlungen.

Der Referenz-Basislauf enthält zusätzliche Anwendungsspalten in einer
Fach-, einer Struktur- und einer Linktabelle. Der Test
`BaseMappingStorageTest.applicationColumnsKeepValuesAndDatabaseDefaults`
prüft Anwendungswerte auf erhaltenen Zeilen, SQL-Defaults auf neuen
Zeilen und den Rollback bei einer zusätzlichen Pflichtspalte.

Der Basislauf prüft die XTF-Ergebnisse. `BaseMappingStorageTest` prüft
die physischen Zeilen, ihre Binärkodierung und Zuordnungen per JDBC.
Eine beschädigte Zuordnung für `Place.Select` erhält die Exportdatei.
Ein direkter PostgreSQL-Insert prüft den Default der gemeinsamen Sequenz.
Beide Tests prüfen optionale
Einzelstrukturen, `LIST OF` und `BAG OF` mit demselben
Strukturtyp, Rückverweisspalten, `T_Seq`, Reihenfolge und Duplikate.
Bei verschachtelten Strukturen prüft sie Rückverweise auf den direkten
Elternteil, die Reihenfolge bei vertauschten SQL-IDs und den Rollback
nach geschriebenen Enkelzeilen.
Bei Strukturreferenzen prüft sie das bereits gespeicherte SQL-Ziel,
Vorwärtsauflösung, fehlende Werte, Rollback bei fehlendem Ziel und
eine Diagnose für ein basketfremdes Ziel beim Export.
In Quellhierarchien prüft die Suite Referenzspalten auf der Wurzel, einer
Zwischenstufe und dem Blatt. Die Vorwärtsauflösung muss die jeweilige
Deklarationstabelle aktualisieren. Ein fehlendes Ziel rollt auch bereits
geschriebene Erweiterungszeilen zurück.
Sie löst einen Rollback nach geschriebenen Strukturzeilen aus und prüft den
Erhalt der Zieldatei bei einer beschädigten Rückverweiszuordnung.
Bei eingebetteten 1:n-Assoziationen prüft sie die Rollenmetadaten, eine
SQL-Namenskollision, Vorwärtsreferenzen, SQL `NULL` und den Rollback bei
einem unauflösbaren Ziel. Bei n:m-Assoziationen prüft sie die physische
Beziehungstabelle, anonyme Links, beide Rollenziele, Vorwärtsreferenzen,
skalare Attribute je Zielpaar und den Rollback bei einem fehlenden Ziel.
Bei eigenständigen Links mit Hierarchie-Enden prüft sie polymorphe
Vorwärtsreferenzen an beiden Rollen, die TIDs und die skalaren Werte.
Ein Endpunkt aus einem Geschwisterzweig rollt den Datensatz zurück. Beim
Export bleibt die bisherige Datei bei typ- oder basketfremden Zielen erhalten.
Bei eigenständigen Links mit drei Rollen prüft die Suite die Spalten und
die XTF-Reihenfolge aller Rollen sowie die skalaren Werte. Ein Ziel ausserhalb
des deklarierten Zweigs der dritten Rolle führt zu Rollback oder Exportabbruch.
Für binäre n:m-Links mit einer oder zwei `ORDERED`-Rollen prüft die Suite
die Sequenzspalten und die Rollenziele in beiden Werkzeugrichtungen.
`OrderedRoleStorageTest` setzt Positionen direkt im SQL-Schema und prüft
exakte Werte, SQL `NULL`, Rollback und Erhalt der Ausgabedatei.
Bei eingebetteten 1:n-Rollen ohne eigene Attribute prüft sie die
Sequenzspalte auf der n-Seite, die Position auf der Gegenrolle im XTF,
ein vorwärts aufgelöstes Ziel und die Diagnose einer Position ohne Referenz.
Bei 1:n-Rollen mit eigenen Attributen prüft sie die Positionsspalte am
Rückverweis der Linktabelle und die Kombination aus Position, Referenz
und Attributwerten. Die Fixtures enthalten direkte, eingebettete und
ausgelassene Rollen.
Für 1:n mit Attributen prüft sie eingebettete Attributwerte, direkte Referenzen,
fehlende Rollen und den Erhalt der Zieldatei bei mehreren Linkzeilen zum Objekt.
Polymorphe Ziele werden mit einer Zwischenklasse und einem konkreten
Nachfahren aus derselben Hierarchie geprüft.
Bei einer Blattklasse als Eigentümer prüft die Suite die Linknutzlast am
Blatt und einen beschädigten Rückverweis auf ein Geschwisterobjekt.
Attribuierte 1:1-Assoziationen werden mit beiden Deklarationsrichtungen
und mit direkter, eingebetteter und fehlender Rolle geprüft.
Bei 1:1-Assoziationen kehren die beiden Sprachfixtures die Deklarationsreihenfolge
um. Die Tests prüfen die jeweilige Rollenspalte, deren SQL-Nullbarkeit und die
gespeicherte Ziel-ID.
Für eingebettete 1:n- und 1:1-Assoziationen mit Hierarchie-Enden prüft die Suite
die Rollenspalte auf der abstrakten Basis und auf einem Zwischenfragment,
Referenzen am konkreten XTF-Objekt, Selbstbezüge und fehlende Werte. Ziele im
falschen Zweig oder Basket werden diagnostiziert.
Die Suite prüft ausserdem eine eigenständige Aggregation und eine eingebettete
Komposition mit Hierarchie-Enden anhand ihrer SQL-Zuordnungen und XTF-Rollen.
Bei Klassenvererbung prüft die Suite konkrete und abstrakte Basisklassen,
Geschwistertypen, mehrstufige Pfade, den Diskriminator und die gemeinsame ID
der Teilzeilen. Beschädigte Daten und Vererbungsmetadaten müssen den
Export abbrechen und eine bestehende Zieldatei erhalten.
Bei einer erweiterten eigenständigen Assoziation prüft die Suite
die gemeinsame `T_Id`, den konkreten Linktyp ohne TID, beide physischen
Rollenzuordnungen und die Attributwerte der beiden Deklarationstabellen.
Fehlt eine Erweiterungszeile, bleibt die bisherige XTF-Datei erhalten.
Geometrien in Klassenhierarchien werden anhand ihrer Deklarationstabellen,
der räumlichen Katalogeinträge, der Koordinaten und der Werte im XTF-Objekt
geprüft. Die Suite deckt mehrere Geometrien auf einem Tabellenpfad, fehlende
Geometrien und eine beschädigte Geometrie in einer Teilzeile ab.
Bei geerbten Strukturattributen prüft die Suite die Deklarationstabelle,
Listenpositionen und verschachtelte Einzelwerte. Ein Rückverweis auf die
ID eines Basisobjekts ohne die erforderliche Erweiterungszeile wird
diagnostiziert.
Bei Strukturvererbung prüft die Suite Einzelwerte, `LIST OF` und `BAG OF`,
die konkreten XTF-Typen, die gemeinsame `T_Id` und den Basket der Teilzeilen
sowie `T_Seq` und die Rückverweise auf der Strukturwurzel. Ein Typ ausserhalb
des deklarierten Zweigs bricht den Export ab und erhält die bisherige Datei.
Bei polymorphen Referenzen prüft die Suite die Metadaten für den
deklarierten Zieltyp und die XTF-TID von konkreten Nachfolgern. Die
Fixtures prüfen Vorwärtsreferenzen, SQL `NULL` sowie ungültige Typzweige
und basketfremde Referenzen. Ein GeoPackage-Fall prüft den Export eines
Objekts mit 32 polymorphen Referenzfeldern.
Das Originalwerkzeug lädt das Modell für das neue Schema aus der Datenbank.

Die JUnit-Rohberichte stehen unter `interlis-db/build/test-results/dbInteropTest/`.

## Etappe O

[SchemaExchangeDistributionInteropTest](../../interlis-db/src/dbInteropTest/java/guru/interlis/db/SchemaExchangeDistributionInteropTest.java) prüft auf beiden Datenbanken die Wiederholung und Ergänzung eines befüllten Places-Schemas, den kombinierten Import, den Rückwechsel und den Katalog nach einem späten Fehler. Eine 2.4-Lieferung wählt ein vorhandenes und ein neues Modell zusammen. Die [Ausgangsmessung](parity-after-n/README.md) bleibt unverändert.

Der Review mit OpenCode 2.6.7 und DeepSeek Flash über die DeepSeek-API führte zur gemeinsamen Modellauswahl, zum Erhalt der bisherigen Importisolation und zur Prüfung des früheren Abbruchs bei fremden Tabellen. Inaktive Smart-Schalter verändern wie in der Referenz keine aktive Abbildung.

## Etappe P

Die Methoden `mappingGeoPackage` und `mappingPostgis` im selben Prozessvergleich prüfen die erweiterten n:m-Links, eindeutige Geometrien je CRS, Enum-Tabellen mit Textspalten und beide Leser des übersetzten Modells. Ein manipulierter Originalkatalog muss scheitern und die publizierte XTF-Datei unverändert lassen. Die beiden `profile`-Tests prüfen die zehn Referenzanlagen aus der Ausgangsmessung mit der passenden Auswahl und den zugehörigen Optionen.

Nach dem Review mit OpenCode 2.6.7 und DeepSeek Flash über die DeepSeek-API prüft der Leser das Layout erst nach der Erkennung ungenutzter, nur namentlich reservierter Strukturen. Ein zusätzlicher Test deckt eindeutige Schlüssel über verschiedene Domänen mit je einer Bindung ab. Die Modellliste im XTF-2.3-Header der kompatiblen Starter ist unabhängig von der Anzahl gelieferter Körbe. Der native Export behält seine bisherige Auswahl.

## Etappe Q

Die Methoden `namingGeoPackage`, `namingPostgis`, `languageGeoPackage` und `languagePostgis` in [SchemaExchangeDistributionInteropTest](../../interlis-db/src/dbInteropTest/java/guru/interlis/db/SchemaExchangeDistributionInteropTest.java) prüfen die Starter gegen 5.5.2. Die Messung nach N bleibt als Ausgangspunkt erhalten.

| Gegenprobe | Prüfung |
|---|---|
| `plain` | Qualifizierter Tabellenname, Import mit dem anderen Werkzeug, SQL-Wert und Originalexport |
| `limited` | Namenslänge 20 und eindeutige Indizes pro CRS einschliesslich der PostGIS-Ausdrücke |
| `transnames` | Sprachreihenfolgen `de;it` und `fr;de`, kanonische Pfade, physische Fremdschlüssel und SQL-Join über die n:m-Tabelle |
| `nls` | 125 Übersetzungen und 90 Metaattribute, beide Leser, reservierte Namen ohne leere Subtyptabellen |
| `LongNames` | Gleiche Präfixe, Schlüsselwort, Vorrang der Inline-Beschriftung, externe Beschriftung und Ergänzung mit geerbten Einstellungen |

Die [Einschränkungen](../usage/compatibility.md#sql-namen-und-übersetzungen) gelten für beide Starter. Der Optionsnachweis zählt verwendbare Namen und macht keine Zusage für beliebige Kombinationen.

Im Review mit OpenCode 2.6.7 und DeepSeek Flash über die DeepSeek-API wurde die spätere Nutzung reservierter Namen geprüft. Der Zusatzfall `UseStruct23` erfordert eine weitere Eigentümerspalte in `struct`. Die Erweiterung muss mit unverändertem Katalog abbrechen. Eine physische Tabelle ohne zugehörige Vererbungszeile gilt weiterhin als Fehler.

Die Zuordnung der Topics verwendet den vollständigen Modell- und Topic-Pfad. Bei zwei Review-Hinweisen entscheidet der Originalvergleich. META_ATTRS enthält übersetzte Deklarationspfade, NLS verwendet den Originalpfad mit Sprache. 5.5.2 lässt `mnemonic`, `tooltip` und `symbol` bei der Anlage leer. Der Vergleich liest alle acht NLS-Spalten.

Der gemeinsame Lauf für O bis Q verwendet JDK 25 und lokale SDKs. Die zwölf Methoden der Prozessreihe und die 124 ausgewählten Datenbanktests bestanden ohne Auslassungen. Die vollständige Freigabesuite mit allen historischen Varianten wurde für diese Änderung nicht wiederholt.

```sh
./gradlew --include-build ../interlis-transfer --include-build ../interlis-validator -PduckdbSpatial=true \
  :interlis-db:check \
  :interlis-db:dbInteropTest --tests '*SchemaExchangeDistributionInteropTest' \
  :interlis-db:dbTest --tests '*TranslationStorageTest' --tests '*ModelExtensionStorageTest' --tests '*HierarchyProfileTest'
```

## Etappe R

`CrsDistributionInteropTest` startet beide Distributionen und ili2db 5.5.2 auf getrennten GeoPackages und PostGIS-Schemata. Für CrsCoord23, MultiCrs23, MultiCrs24 und GenericValueRanges24 vergleicht der Test die Geometriekataloge, importiert mit dem jeweils anderen Werkzeug und liest mit beiden. Die Gegenproben prüfen auch die gespeicherten Domänen, belegte Spalten, einzelne Koordinaten und den Schutz einer vorhandenen Ausgabedatei. Bei expliziter Auswahl beider 2.3-Modelle nennt auch der Originalkopf beide Namen. Im Basket steht das gewählte Ziel.

`MultiSrsStorageTest` und `ModelExtensionStorageTest` prüfen die Speicherverträge. Die Kompatibilitätsanpassung für einen INTERLIS-2.4-Typmodellblock mit ausschliesslich Domänen und CONTEXT betrifft nur die Compiler-Eingabe in interlis-db. Originalsyntax und gespeicherter Modelltext bleiben erhalten.

## Etappe S

Die [Transfermatrix und Fallentscheidungen](parity-s/README.md) ergänzen den Prozessvergleich. Für die gezielten Gegenproben mit beiden Anbietern gelten dieselben Voraussetzungen wie für R.

```sh
./gradlew --include-build ../interlis-transfer --include-build ../interlis-validator -PduckdbSpatial=true \
  :interlis-db:check :interlis-db:dbInteropTest --tests '*BoundaryDistributionInteropTest' --tests '*CrsDistributionInteropTest' \
  :interlis-db:dbTest --tests '*DirectGeometryCollectionStorageTest' --tests '*BaseExternalRoleStorageTest'
```

## Etappe T

`OperationsDistributionInteropTest` entpackt die beiden ZIPs je Anbieter. Die Tests vergleichen Exitstatus, leeres stdout, Erfolg und Fehler auf stderr sowie Signale der Logdateien. Für ungültige Zahlen beendet sich das Original mit NumberFormatException, interlis-db meldet den Eingabefehler mit Status 1.

* Die Anlage von Places mit Geometrieindex schreibt zwei SQL-Dateien. Ein belegter Zielpfad und ein fehlerhaftes Post-Skript prüfen den Abbruch und die Wiederholung. Eine zweite Datei bzw. ein zweiter PostGIS-Server führt das SQL aus. Das Original importiert, beide Werkzeuge exportieren Bern. Eine fremde Tabelle mit dem Wert 42 bleibt beim Rückbau erhalten. Die Daten eines kombinierten Imports dürfen nicht im Erzeugungsskript stehen.
* Simple23a enthält in der ZIP eine Beilage in einem Unterverzeichnis. Beide Starter verwenden den XTF-Namen und die erste Basket-ID. Falsche Pfade, eine fehlerhafte Lieferung und eine blockierte Ablage hinterlassen keine Fachobjekte. `JobOutputsTest` prüft zusätzlich die Kollision mit einem vorhandenen Schlüssel und die Bereinigung vor bzw. nach dem Commit.
* ExtRef23 liest zwei Referenzlieferungen über DatasetIdx16 in einem Auftrag mit der Hauptdatei. Ein zweiter Katalog enthält dieselben IDs. Die beiden per SQL geprüften Verbindungen zwischen drei Objekten belegen die Auflösung. Bei fehlendem Ziel und fehlendem Pflichtwert bleibt die Datenbank leer. Der Folgetest verwendet den Export des jeweils anderen Programms und ergänzt die Referenzliste und Sequenzparameter. Erst die explizite Wahl von `--disableValidation=false` aktiviert wieder die Prüfung. Eine separate Wiederholung über `--validConfig ilidata:…` hebt nur die Pflicht des geprüften Attributs auf.
* Bei GeoPackage gelten weder 99 als Minimum noch −1 als Maximum. Ungültige Ziffern oder Überlauf verhindern die Anlage. `OptionDistributionInteropTest` prüft weiterhin die effektiven PostgreSQL-Grenzen in `pg_sequences`.

Der Review mit OpenCode 2.6.7 und DeepSeek Flash führte zur Unterstützung der Skripte bei kombinierter Anlage, zur Behandlung inaktiver Sequenzparameter und zum Schutz der Ergebnisse bei Fehlern nach Commit oder Dateiveröffentlichung. Live-Kommentare und SQL-Dateien verwenden für PostgreSQL dieselbe Auslegung von Rückstrichen.

```sh
./gradlew --include-build ../interlis-transfer --include-build ../interlis-validator -PduckdbSpatial=true \
  :interlis-db:check :interlis-db:dbInteropTest --tests '*OperationsDistributionInteropTest' --tests '*OptionDistributionInteropTest' \
  :interlis-db:dbTest --tests '*CompatibilityStorageTest' --tests '*ValidationStorageTest' --tests '*DuckDbStorageTest'
```

Der gemeinsame Abschlusslauf für R bis T mit JDK 25 bestand aus 63 dienstfreien JVM-Tests, 18 Prozesstests und 155 ausgewählten Datenbanktests. Kein Test wurde ausgelassen. Zusätzlich bestanden die 161 Tests des XTF-Moduls und die fünf Python-Tests. Der vollständige Transfervergleich ergab 364 Zeilen aus 1 456 isolierten Versuchen. Nach den Review-Korrekturen lief die Auswahl der neun Lieferungen mit Flächen, Innenringen oder Mehrfachflächen nochmals auf dem Stand von T. Alle 160 Versuche für diese 40 Varianten bestätigten die Werte aus S. Die vollständige Freigabesuite mit der separaten Schemamatrix ist Gegenstand von U.

## Etappe U

Die [Freigabeprüfung](parity-u/README.md) benötigt JDK 25, Python ab 3.9, Docker, das zu DuckDB 1.5.2 passende spatial und einen lokalen Git-Klon von ili2db mit dem Commit von 5.5.2. Das Zielverzeichnis muss neu sein und ausserhalb des Projekts liegen. Für eine lokale Messung mit den benachbarten SDK-Checkouts gilt folgender Aufruf.

```sh
# Im Checkout des ausgewählten Commits mit dem heruntergeladenen Manifest
export INTERLIS_DB_ARCHIVES="$(mktemp -d)"
java tools/VendorSnapshots.java fetch "$RUN_ID" "$(git rev-parse HEAD)" "$INTERLIS_DB_ARCHIVES" snapshots.tsv
python3 tools/qualify_ili2db.py ../ili2db "$(mktemp -d)/qualification" --workers 3
```

Mit `--published-sdks` verwendet Gradle die im Build deklarierten Artefakte. In GitHub Actions startet **Run workflow** im Workflow **ili2db qualification** diesen Vergleich und den FileGDB-Dreiervergleich. Die automatische Snapshot-Publikation bleibt auf Pushes nach main beschränkt. Die CI archiviert Prüfsummen und CSV-Dateien. Das private Arbeitsverzeichnis enthält auch temporäre Datenbanken und Prozessprotokolle. Nicht als Ganzes hochladen.

Für eine gezielte Wiederholung der Zusatzfälle im lokalen Checkout von 5.5.2 kann man die beiden Verzeichnisse vorgeben. Die Freigabeprüfung selbst extrahiert die Eingaben aus dem festgelegten Commit und prüft die Zuordnung der Dateien.

```sh
ILI2DB_JOB_REPORT="$(mktemp -d)" ILI2DB_U_SOURCES="$(cd ../ili2db/test/data && pwd)" \
  ./gradlew --include-build ../interlis-transfer --include-build ../interlis-validator \
  :interlis-db:dbInteropTest --tests '*JobExchangeTest' --tests '*NetworkExchangeTest' --tests '*CorpusExchangeTest'
```

`JobExchangeTest` legt die vier CSV-Dateien neu an. Ein bereits verwendetes Berichtsverzeichnis führt absichtlich zum Fehler. Die XTF- und Schemamatrizen laufen anschliessend separat mit `SchemaReplayTest`. Der normale JVM-Check verlangt weder Docker noch den Referenzklon.

## Etappe V

Die [DuckDB-Aufträge](parity-v/README.md) setzen JDK 25 und das lokal installierte spatial für DuckDB 1.5.2 voraus. Der folgende Lauf prüft auch die zuvor unterstützten 48 Kombinationen. Ohne `-PduckdbSpatial=true` bleiben die Tests mit spatial deaktiviert.

```sh
./gradlew --include-build ../interlis-transfer --include-build ../interlis-validator -PduckdbSpatial=true \
  :interlis-db:check :interlis-db:dbTest --tests '*DuckDbStorageTest' \
  :interlis-db:dbInteropTest --tests '*DuckDb*DistributionInteropTest'
```

## Etappe W

`TextMappingDistributionInteropTest` prüft Simple23 und Enum23b im Standardprofil und mit `--noSmartMapping`. Beide Werkzeuge legen auf GeoPackage und PostGIS an, das jeweils andere importiert und beide exportieren. SQL und XTF prüfen die Codes pro TID, die Lookup-Tabellen und die [Grenzen der Referenz](../usage/compatibility.md#textspalten-und-aufzählungen). Ein später XML-Fehler lässt Fach- und Registertabellen leer. Die Wiederholung verwendet dieselben Kennungen. ExpandStruct24 mit Textspalten dient als Gegenbeispiel für eine tatsächlich expandierte Struktur. Der Originalimport scheitert bei der Attributauflösung. Der Ersatz erhält bei abgelehntem Export die bestehende Datei.

## Etappe X

[`MandatoryDistributionInteropTest`](../../interlis-db/src/dbInteropTest/java/guru/interlis/db/MandatoryDistributionInteropTest.java) prüft die beiden Starterschreibweisen für die Schemaergänzung mit Simple23 und Enum23b. Der Test kontrolliert den bisherigen Schlüssel, die neue Primärschlüsselspalte und den Katalog nach einem späten Fehlschlag. Bei Assoc1 wechseln beide Distributionen zwischen Lesen und Schreiben unter Smart1, Smart2 und newClass. Separate Negativproben betreffen ungültige Ziele, fehlende Prüfmetadaten und leere Gruppen von PostGIS-Zielspalten.

## Etappe Y

[`PgExtensionDistributionInteropTest`](../../interlis-db/src/dbInteropTest/java/guru/interlis/db/PgExtensionDistributionInteropTest.java) legt je Versuch eine Datenbank aus `template0` im Testcontainer an. Eine unabhängige Verbindung kontrolliert `pg_extension` und `to_regclass`. Eine gleichnamige Funktion erzwingt den Abbruch bei der zweiten Erweiterung. Für Import, Validierung und Export wird `uuid-ossp` im isolierten Ziel jeweils vorher entfernt. So erkennt der Test auch einen Schalter, der nur bei der Schemaanlage wirkt. Ein Konto ohne Installationsrechte scheitert auf dem leeren Ziel und kann bei vorbereiteten Erweiterungen mit Leserechten exportieren.

## Etappe Z

`CorpusExchangeTest.versions*` verwendet das unveränderte gemischte Repository in `XtfVersion/repos` für Simple und Basis. Die Sprachversion kommt aus dem XTF-Namensraum. Die unterschiedlichen Modellversionen im 2.3-Header und im Modell bleiben sichtbar. `geometryHeaders*` vergleicht MultiLine1 und MultiSurface1 mit und ohne explizite Modellwahl in beiden Richtungen, einschliesslich der leeren SurfaceStructure, der Koordinaten, des SRID 21781 und eines ungültigen Baskets. Wie bei U ist `ILI2DB_U_SOURCES` auf den entpackten Ordner `test/data` des festgelegten Commits zu setzen.

## Etappe AA

Mit derselben Quelle wie bei Z prüfen `CorpusExchangeTest.splitOid*`, `catalogues*`, `externalRoles*` und `translatedReferences*` getrennte Importe, den Survey-Einzelexport, alle vier Assoc2-Lieferungen und acht Translation23-Dateien. Die Tests vergleichen den SQL-Zielschlüssel und nach einem Update die Rollen und Strukturreferenzen in der Sprache des jeweiligen Baskets. Oid2 prüft vor dem erfolgreichen Import auch falsche BID, falschen Typ und fehlende UUID mit Rollback.

## Etappe AB

`CorpusExchangeTest.languages*` vergleicht die Sprachwerte in SQL und XTF aus MultilingualText1, MultilingualText_V2 und MultilingualTextCustom. Das Original benötigt bei Custom `--models MultilingualTextCustom1`. `CorpusExchangeTest.chbase*` prüft die unveränderten Dateien für MetaInfo23, CatalogueObjects1, CatalogRef23 und ExtRef1 einschliesslich beider Schreibweisen von UUIDs, der separaten Kataloglieferung sowie der externen Textspalten mit Smart1 und Smart2. Die Freigabequelle ist derselbe entpackte Stand von `test/data` wie bei U. Die beiden Werkzeuge tauschen die Rollen als Schemaerzeuger und Importeur und lesen jeweils beide Bestände.

Für die gemeinsame Entwicklung vor der Veröffentlichung der zugehörigen Snapshots die drei Nachbarprojekte einbinden.

```sh
./gradlew --include-build ../interlis-compiler --include-build ../interlis-transfer \
  --include-build ../interlis-validator :interlis-db:check :interlis-db:dbInteropTest \
  --tests '*CorpusExchangeTest.languages*' --tests '*CorpusExchangeTest.chbase*'
```

Die zentrale Datei `test/data/CHBase_Part3_CATALOGUEOBJECTS_20110830.ili` enthält das Latin-1-Byte DC im einleitenden Kommentar. Die Kopien in CatalogueObjects und ExtRef enthalten dort bereits das UTF-8-Ersatzzeichen. Der Test mit MetaInfo verwendet die zentrale Datei. Die ursprüngliche Kodierung ist deshalb am Kommentar in MODEL.content erkennbar. ili2db 5.5.2 speichert dort auch für die zentrale Datei ein Ersatzzeichen.

## Etappe AC

* `PhysicalOrderTest` legt ReferenceExt24 dreimal mit ili2pg und einmal mit dem Ersatz an. Ein INSERT ohne Spaltenliste prüft in beiden Smart1-Hilfstabellen die Positionen 4 und 5. ili2pg 5.5.2 erzeugt beide Reihenfolgen. interlis-db legt ItemTwo an Position 4 und ItemOne an Position 5 an. Für portables SQL die Spalten explizit angeben. Die Leselogik bindet weiterhin die gespeicherten Namen. EXPLAIN mit abgeschaltetem sequentiellem Scan prüft die Nutzbarkeit der beiden zusammengesetzten Metadatenschlüssel bei vollständiger Gleichheitsbedingung. Das belegt keine identischen Pläne für einzelne Schlüsselpräfixe.
* `CoordinateExchangeTest` wechselt Erzeuger, Schreiber und Leser bei XY, XYZ und einer geordneten MULTICOORD. Der Test ersetzt den Bestand, leert ihn per Update und schützt eine vorhandene Exportdatei vor einer beschädigten XYZ-Spalte.
* `DerivedCrsExchangeTest` prüft zwei belegte Varianten in derselben Lieferung. In 2.3 erben Klassen die Koordinaten im jeweiligen Modell. In 2.4 erben sie diese im newClass-Profil mit DEFERRED GENERICS. Die Domänenbindung des Baskets gilt auch in der geordneten Liste von Messungen. Die explizite Auswahl exportiert jeweils nur den passenden Basket. `TopicRefinementInteropTest` prüft die Rückprojektion auf das Basismodell zusätzlich vollständig mit dem Original.
* Für Hierarchie-Enden, EXTENDED und OID dienen `AlternativeRoleInteropTest`, `TopicRefinementInteropTest`, `TextOidInteropTest` und die S-Fälle AssocNtoN_OR, Oid1a und MultipleGeomAttrsExtendedClass_a als Gegenproben. Oid1c scheitert beim Originalimport. Zwei weitere Originalproben mit ili2gpkg 5.5.2 ergeben keine verlustfreien Aufträge. Bei einem eigenen LINE FORM über einer Erweiterung von INTERLIS.LineSegment scheitert die Schemaanlage. Bei Simple23a mit KIND UPDATE, STARTSTATE 0, ENDSTATE 1 und OPERATION UPDATE fehlen diese vier Angaben nach Import und Export. Beide Varianten bleiben ausserhalb des Austauschprofils.

## Etappe AD

Die [Freigabeprüfung](../../tools/qualify_ili2db.py) läuft wie in [U](#etappe-u). Der lokale Aufruf bindet die drei Geschwisterprojekte interlis-compiler, interlis-transfer und interlis-validator ein. Für die Distributionsprüfung mit veröffentlichten Artefakten `--published-sdks` hinzufügen. Der Lauf startet jeweils mit einem neuen Arbeitsverzeichnis. Die sieben Archive müssen bis zum Ende dieselben SHA-256-Werte behalten.

* `ProbeExchangeTest` liest die 72 Aufträge aus [der Messung nach V](parity-after-v/probes.csv). Die Prüfung vergleicht beide Leser und die unabhängig geschriebenen Bestände einschliesslich der gespeicherten Identitäten. Bei Ergänzungen und kombinierten Importen prüft sie die SQL-Werte. Die bestehenden Wechseltests prüfen zusätzlich die umgekehrte Richtung mit einem von interlis-db erzeugten Schema.
* Die drei BAG-Attribute aus LocalisationCH_V2 dürfen in XTF 2.4 ihre Einträge in einem oder mehreren LocalisedText-Elementen gruppieren. Der Vergleich erhält Typ, Reihenfolge und Inhalt jedes Eintrags. MetaInfo23a liefert absichtlich nur einen leeren Basket mit BID b1. Die Metadaten prüft `CorpusExchangeTest`.
* `ScriptExchangeTest` prüft mit den ZIPs die Standard-Schemawahl über den PostgreSQL-Suchpfad, wiederholte Schalter, INI-Vorrang, JDBC-Einstellungen und die Weiterverwendung eines exportierten Validierungsprofils. `OperationsDistributionInteropTest`, `OptionDistributionInteropTest`, `NetworkExchangeTest` und `JobExchangeTest` decken SQL, Anhänge, Repository, Protokolle und die beiden Volumenprofile ab. Zugangsdaten und Verbindungen stammen aus den isolierten Testumgebungen.
* `profiles.csv` gibt je Auftrag und Starter den Status an. `qualified` erscheint erst nach erfolgreicher Prüfung von Tests, Archiven, Katalog, Transfers und Zusatzaufträgen. Eine fehlende Datei bedeutet keine Freigabe. Die Profile mit Referenzfehler und bewusster Abweichung bleiben vom uneingeschränkten Austausch ausgeschlossen.

Der manuelle Vergleich behält die Rohberichte `comparison.csv` und `differences.csv`.
Er wertet die Ergebnisse aller 348 Schemafälle nach Anbieter, Profil und Modell aus. Die
Position von Spalten und die Reihenfolge zusammengesetzter Schlüssel dürfen abweichen.
Fremdschlüssel behalten die Zuordnung der Quell- und Zielspalten. Die 364 Transfervarianten
und die 344 FileGDB-Vergleiche prüfen Nutzdaten und erwartete Ablehnungen weiterhin separat.

## Etappe AE

Die [DuckDB-Prozessnachweise](parity-ae/README.md) entstehen bei der Freigabeprüfung aus [AD](#etappe-ad). Jeder erfolgreiche Test protokolliert pro Prozess die übergebenen Optionsnamen, den Starter, den geprüften Exitcode und die Testklasse. Parameterwerte und deaktivierte Schalter werden ausgelassen. Die Prüfung verlangt für alle 104 Namen einen Beleg beider Starter. Nur bei `--coalesceArray` wird für den Ersatz Exitcode 1 verlangt. Die CI archiviert die Zusammenfassung `duckdb.csv`.

Der gezielte Abschlusslauf mit JDK 25 und installiertem spatial bestand 66 JVM-Tests, sieben Datenbanktests und 35 Wechseltests einschliesslich der Betriebsoptionen auf GeoPackage und PostGIS. Für die lokale Wiederholung mit den drei SDK-Checkouts gilt folgender Aufruf.

```sh
./gradlew --include-build ../interlis-compiler --include-build ../interlis-transfer \
  --include-build ../interlis-validator -PduckdbSpatial=true :interlis-db:check \
  :interlis-db:dbTest --tests '*DuckDb*' \
  :interlis-db:dbInteropTest --tests '*DuckDb*' --tests '*OptionDistributionInteropTest' --tests '*ScriptExchangeTest'
```

## Etappe AF

[DiscriminatorExchangeTest](../../interlis-db/src/dbInteropTest/java/guru/interlis/db/DiscriminatorExchangeTest.java) prüft m10 und m15 bis m24 auf GeoPackage und PostGIS mit beiden Schemaerzeugern und vertauschten Schreibern. Bei m10, m20, m22 und m24 folgt ein Update mit Gegenprobe für fehlende Ziele, Basket- und Attributmetadaten. Der Typ ist in beiden Datenbanken obligatorisch. Nur PostGIS setzt die bedingte Pflichtprüfung der Referenz in SQL durch. Eine zweite physische Spalte zur zusätzlichen ATTRNAME-Zeile bricht den Export ab.

## Etappe AG

[ImportProfileExchangeTest](../../interlis-db/src/dbInteropTest/java/guru/interlis/db/ImportProfileExchangeTest.java) prüft die vier Profile m1, m12, m13 und m14 mit Simple23 und einer Schemaergänzung durch Enum23b. Ohne Basketspalte müssen sowohl die Anzahl der Fachspalten als auch die Beziehungen zwischen Import, Basket, Statistik und Datensatz stimmen. Ein spätes fehlerhaftes SQL-Kommando muss die zweite Lieferung vollständig zurückrollen. Bei benannten Primärschlüsseln werden die IDs vor und nach der Ergänzung verglichen. Die Starter wechseln zwischen Anlage, Schreiben, Ergänzen und Lesen.

## Etappe AH

[ArrayTextExchangeTest](../../interlis-db/src/dbInteropTest/java/guru/interlis/db/ArrayTextExchangeTest.java) verwendet die Originaldaten Array24a für m6 und m7 und abgeleitete Lieferungen mit leeren, einzelnen und mehrfachen Werten. Die Kontrolle mit Enum-IDs erhält beide Farben. Im Textprofil prüfen SQL und XTF den einzelnen Wert, UUID, Boolean, geordnete Referenzen sowie den Abbruch bei Import, Update und Replace. Der Negativtest für früheren JSON-Inhalt schützt das vorhandene Exportziel.

## Etappe AI

[ProfileReplayExchangeTest](../../interlis-db/src/dbInteropTest/java/guru/interlis/db/ProfileReplayExchangeTest.java) gibt die Profile beider Starter an den jeweils anderen weiter. Die Prüfung umfasst Schemaanlage, Import, Export und Validierung. Die GeoPackage-Gegenprobe mit 61 Zeichen unterscheidet die tatsächliche Fachprüfung vom blossen Abbruch beim Lesen von SETTINGS. Ein fehlgeschlagener Export muss die vorhandene XTF-Datei erhalten.

Die Fälle `mixedMappingGeoPackage` und `mixedMappingPostgis` prüfen die Wiederanlage von
`Assoc1` mit einem von interlis-db exportierten Profil. Sie vergleichen den physischen
Katalog inklusive SETTINGS und TRAFO der direkten interlis-db-Anlage mit der Wiederanlage
aus beiden Datenbankbeständen. Beim Vergleich der direkten Anlagen beider Werkzeuge
prüfen sie die Schlüssel ohne die [variable Reihenfolge der Metadatenschlüssel](parity-i/README.md).
Beide Gegenrichtungen mit einer INI oder einem Leser aus 5.5.2 prüfen die alte
`superClass`-Abbildung getrennt. Beim anschliessenden Werkzeugwechsel muss die TID `a1b` über die gemeinsame Zeilen-ID von `classa1` und
`classa1b` bis in das XTF erhalten bleiben. `CompatibilityStorageTest` prüft bei INTERLIS 2.4
zusätzlich die getrennten Schalter für JSON und Strukturexpansion mit Smart1 und Smart2.
Die [Abweichung vom Referenzexport](../usage/compatibility.md#smart-mapping-mit-einem-exportierten-profil-wiederherstellen)
ist auf die für die Abbildung benötigten Schlüssel begrenzt.

[ValidationStorageTest](../../interlis-db/src/dbTest/java/guru/interlis/db/ValidationStorageTest.java) prüft dieselbe lokale Validator-Datei über die native CLI, den ili2db-Starter und einen INI-Verweis. Basisdatei, bedingte Modellaktivierung, `NULL`, Meldungssprache, Rollback und der Schutz eingebundener Dateien sind Teil des Tests.

## Etappe AJ

[ArgumentExchangeTest](../../interlis-db/src/dbInteropTest/java/guru/interlis/db/ArgumentExchangeTest.java) liest die 15 Aufrufe je Hauptanbieter direkt aus [cli.csv](parity-after-ae/cli.csv). Bei der Anlage schreibt der andere Starter die erste Lieferung. Auf bestehenden Datenbanken kontrolliert der Test Datensatz, BID, TID und Nutzdaten bis zum Rückexport. Zwei Modellversionen mit unterschiedlichen Fachspalten belegen in beiden Reihenfolgen, welcher Suchpfad wirksam ist.

## Etappe AK

`FilterExchangeTest` vergleicht auf beiden Hauptanbietern zwei Datensätze mit je zwei Topics in beiden Argumentreihenfolgen. Es prüft BIDs, TIDs, den Erhalt der Ausgabedatei bei zu weiter Auswahl, die Ablehnung gefilterter Löschungen und den Rollback bei leerer Ersatzlieferung. Der vollständige Ersatz mit gefiltertem **Eingang** bleibt durch `MutationDistributionInteropTest` abgedeckt.

`SizeAndArchiveExchangeTest` prüft JDBC-Hinweise, ZIP-Import samt Schlüssel, unzulässige Einträge, späten SQL-Fehler, SETTINGS, INI und Rückexport mit und ohne Koordinaten. Bewusste Grenzen sind negative Grössen und der erweiternde Filter in read7. Bei m2 lehnen beide Werkzeuge die Anlage mit kleingeschriebener Autorität ab.

## Etappe AL

Der [Freigabebericht](parity-al/README.md) verknüpft 106 Fälle mit den laufenden Tests. `ControlExchangeTest` benötigt die aus dem Referenz-Commit extrahierten Eingaben. `WorkflowExchangeTest` prüft Modellergänzung, zwei Updates mit externem Verweis und einen ZIP-Auftrag mit Fehlerwiederholung. `--workers` steuert in der Qualifikation auch die Zahl paralleler Interop-Tests. Der normale dienstfreie JVM-Lauf bleibt unverändert.

## Etappe AM

[DuckDB-Prozessnachweis](parity-am/README.md) für die übertragenen Arbeitsabläufe, Fehlerfälle und die fortgeführten 104 Optionsnachweise. Die vollständige Prüfung erfolgt mit demselben Qualifikationsbefehl wie AL.

## CLI-Umbau ab AN

[AL](parity-al/README.md) und [AM](parity-am/README.md) bleiben historische Messungen mit den damaligen Auftrags-IDs.
Die [Migrationstabelle](cli-migration.csv) beschreibt die künftige Syntax.
`OptionContractTest` prüft Referenzinventar, bisherige Starter und native Hilfe getrennt.
`DatabaseCommandTest` hält die unterschiedlichen Vorgaben für ID-Übernahme, Rundung,
Modellwahl, Filter und Fachprüfung fest.

Bei einem Werkzeugwechsel kann `ToolCall` zwei explizite Argumentlisten enthalten.
Installation, Verbindung, Rückgabewert und fachliche Assertions bleiben beim jeweiligen Test.
Der Produktaufruf für Assoc1 nennt das Modell explizit. Die Referenz erhält ihre bisherigen
Argumente. Bis AS starten beide weiterhin die ausgelieferte Syntax.
`ProfileReplayExchangeTest` prüft die eigene Tabelle für ClassA1b, die Verknüpfung mit
ClassA1 über T_id und die TID a1b im XTF sowie den Rückwechsel mit Simple23.
`ArrayTextExchangeTest` prüft für 2.4 unter anderem Farben und UUIDs nach dem Wechsel.

Im Bericht eine Schwankung zwischen zwei unveränderten Originalläufen als Referenzvariation
ausweisen. Eine Abweichung zur vereinbarten fachlichen Erwartung ist ein Produktfehler.
Fehlende Treiber oder Container getrennt als ungeprüft melden. Bewusste Vertragsänderungen
mit dem jeweiligen Eintrag der Migrationstabelle belegen. Fehlerfälle behalten ihre
fachlichen Prüfungen.

### AO · Auftragsprofile

`JobProfileReaderTest` liest 1’536 serialisierte Kombinationen der drei Vererbungsstrategien
und neun globalen Transformationen über den Profilleser zurück. Er prüft zusätzlich die
Herkunft von Werten aus Basisdateien und den Unterschied zwischen `NULL` und `false`.
Die Profile bleiben im bisherigen INI-Format. Nur die bisherigen Starter bilden die
gelesenen Schlüssel auf ihre Argumentnamen ab.

Bei der Anlage bezeichnen `MODEL` und `STRICT` dieselbe physische Pflichtabbildung.
Die Zusatzprüfung von `STRICT` auf alternative Geometriespalten erfolgt vor dem Schreiben.
Sie wird nicht als eigene Einstellung gespeichert. Der Negativfall steht in
`MultiSrsStorageTest.strictFixedSrsDoesNotAcceptSelectableBasketCrs`.

### AP · Interne CLI

`CommandResolverTest` prüft die neue Grammatik dienstfrei. Die Hilfe stammt aus den
Optionsdefinitionen. Jeder Zielschalter der Migrationstabelle muss darin vorkommen.
`CommandLineParser.parse` arbeitet auch ohne installierten JDBC-Treiber und ohne
erreichbare Quellen. `CommandResolver.resolve` bindet den Auftrag in einem
`try`-Block mit automatischer Freigabe. Das Ende des Blocks entfernt temporäre
Kopien und ZIP-Inhalte. Bei einer Ausnahme während der Auflösung erfolgt die
Freigabe im Resolver. Das Passwort bleibt ausserhalb von `DatabaseCommand.Request`.

Die Fälle verwenden Assoc1, Simple23, Array24, lokale Validator-Dateien und einen
DatasetIdx16-Katalog. Sie prüfen unter anderem die XTF-Reihenfolge, die Priorität
von explizitem `false`, gemischte Sprachversionen und Pfadkollisionen.
`FileGdbStorageTest.resolvesFileGdbWithoutCreatingTheDirectory` prüft, dass die Auflösung das Zielverzeichnis unverändert lässt.

Die öffentlichen Programme behalten bis AT ihre bisherigen Argumente. Die
Ausführungs- und Prozessprüfungen der neuen Syntax folgen in AQ und AR.
Für AP reichen zum gezielten Wiederholen der internen Verträge die folgenden Tests.

```sh
./gradlew :interlis-db:test --tests '*CommandResolverTest' --tests '*JobProfileReaderTest' \
  --tests '*OptionContractTest' --tests '*DatabaseCommandTest'
```

### Reviews der Etappen AN bis AP

Die Reviews liefen über OpenCode 2.x mit `deepseek/deepseek-flash` über die
DeepSeek-API. In AN führten die Befunde zu eigenen Erwartungen für die nativen
Sonderfälle, alle vier Importprofile und den Rückwechsel mit Simple23. In AO
blieben die beiden vermuteten Fehler bei `config=NULL` und der expliziten
Wiederaktivierung von `coalesceJson` nach einem Profilreset in der Gegenprobe
aus. Beide Fälle sind jetzt durch Tests abgedeckt.

In AP ist `doSchemaImport` auf den Import begrenzt. Repositorys und Datensätze
bleiben als geordnete Listen verfügbar. Die Pfadprüfung berücksichtigt auch das
Anhangsverzeichnis. Die Gegenprobe kombiniert jeden der acht Aufträge mit jedem
der vier Anbieter und prüft jeweils eine gültige und eine fremde Zieloption.
Die Nachprüfung meldete keine weiteren Blocker.

## CLI 3 mit dem installierten Archiv vergleichen

Der Workflow `ili2db qualification` läuft nur manuell. Als `run_id` die numerische ID eines
erfolgreichen `JVM snapshots`-Push-Laufs auf `main` eingeben. Der Workflow prüft die Herkunft,
verwendet die Testwerkzeuge des zugehörigen Commits und verifiziert die vier Downloads anhand
des Manifests, des eingebetteten Anbieters und der Git-Revision. Ohne Manifest oder bei fehlenden
Maven-Dateien bricht die Qualifikation ab. Die regulären Tests sind im Push-Lauf dokumentiert.

`:interlis-db:testInstall` entpackt die ZIPs unter `build/test-install/<vendor>`.
Die Prozesstests starten `bin/interlis-db-<vendor>` bzw. die zugehörige Batchdatei und öffnen
dieselben Testbestände abwechselnd mit den unveränderten Referenz-JARs.
Die FileGDB-Tests nutzen denselben Treiber wie die Distribution. Für DuckDB
Spatial gilt weiterhin `-PduckdbSpatial=true`. Die Testfälle geben jeweils
Ausgangsdaten, Wechselreihenfolge, SQL- und XTF-Assertions sowie Abweichungen vor.
`FixtureArguments` ordnet ausschliesslich in den Tests die bisherigen
Referenzfixtures den Produktaufrufen zu. Beim Wechsel entfällt die alte
CLI-Reihenfolge als Steuerung der Transformationen. In der Produktsyntax
fordert der Test explizit den effektiven Zustand an.

`interlis-db/build/reports/interop-calls.tsv` ordnet die Aufrufe über Testmethode,
Backend und temporäre Arbeitsverzeichnisse dem JUnit-Bericht unter
`interlis-db/build/reports/tests/dbInteropTest` zu. `python3 tools/cli_report.py` erzeugt aus beiden Quellen `reports/cli-comparison.tsv`. Die Aufrufliste enthält
Optionsnamen und ausgewählte nicht vertrauliche Werte. Der Quellverweis führt
zu den jeweiligen Assertions. Wiederholte identische Modell- und Datensatzauswahlen
sowie wirkungslose Schreiboptionen bei Leseaufrufen entfallen im Produktaufruf.
Die Referenz erhält die unveränderten Argumente. Positive und negative Fälle verwenden eigene
Erwartungen für Prozessstatus. Eine Abweichung beim erwarteten Ergebnis schlägt
im JUnit-Bericht fehl. Die Referenz bleibt 5.5.2.

Für den Rückwechsel vor dem Umbau eine Kopie von `ili2gpkg-5.5.2.zip` aus der
**vorigen interlis-db-Distribution** aufbewahren. `python3 tools/verify_cli_switch.py
PFAD_ZU_BIN/interlis-db-gpkg PFAD_ZUR_KOPIE/ili2gpkg-5.5.2.zip` prüft Anlage, Import,
abgewiesene alte Syntax und den Rückwechsel auf einer temporären GeoPackage-Kopie.

Beim Vergleich von `SqlColsAsText` bleiben bereits gespeicherte UUID-Texte unverändert.
Der gebundene XTF-2.3-Reader normalisiert UUID-OID-Attribute beim Einlesen auf
Kleinbuchstaben. `ScalarInteropTest` prüft beide Richtungen in SQL und XTF.
Bei GeoPackage bleibt die lokale Uhrzeit erhalten. Der Referenzprozess wird
für Zeitvergleiche mit `-Duser.timezone=UTC` gestartet.
