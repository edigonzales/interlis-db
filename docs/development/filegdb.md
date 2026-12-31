# File Geodatabase mit ili2filegdb

Der Entwicklungsstand umfasst den Starter `ili2filegdb`, den nativen Parameter
`--filegdb` und das FileGDB-Layout 1 für INTERLIS 2.3 und 2.4. Zum Ausprobieren
eine Arbeitskopie oder ein neues Verzeichnis verwenden. Massstab sind die
beiden Starter ili2gpkg und ili2pg aus diesem Projekt. Alle 104 auf FileGDB
anwendbaren Optionen sind mit Beispielen abgedeckt. Der Name 5.5.2 am ZIP
bezeichnet das CLI-Referenzprofil. Es gibt keine Freigabe durch Esri.
Der [Optionsvergleich](filegdb-options.md) enthält den Prüfstand für jede
der 120 Parameterformen aus dem gemeinsamen Inventar.

## Bauen und ausprobieren

Mit JDK 25 und dem parallel ausgecheckten Repository `filegdb4j` bauen. Der
Treiber wird über einen Gradle Composite Build eingebunden. Für den lokalen
Stand mit benachbarten Transfer- und Validator-Projekten gilt folgender Aufruf.

```sh
./gradlew --include-build ../interlis-transfer --include-build ../interlis-validator \
  -Pfilegdb4jDir=../filegdb4j :interlis-db:ili2filegdbZip :interlis-db:installDist
work=$(mktemp -d)
unzip -q interlis-db/build/distributions/ili2filegdb-5.5.2.zip -d "$work/app"
cp interlis-db/src/dbTestSupport/resources/BaseMapping24.ili "$work/"
cp interlis-db/src/dbTestSupport/resources/BaseMapping24.xtf "$work/"
cd "$work"
java -jar app/ili2filegdb-5.5.2.jar --schemaimport --dbfile base.gdb \
  --models BaseMapping24 --modeldir . --noSmartMapping --sqlEnableNull \
  --createBasketCol --createTidCol --createFkIdx --createGeomIdx \
  --defaultSrsCode 2056 BaseMapping24.ili
java -jar app/ili2filegdb-5.5.2.jar --import --dbfile base.gdb \
  --models BaseMapping24 --modeldir . --dataset test --importTid --importBid BaseMapping24.xtf
java -jar app/ili2filegdb-5.5.2.jar --export --dbfile base.gdb \
  --models BaseMapping24 --modeldir . --dataset test --exportTid output.xtf
```

Die entpackte JAR und das Verzeichnis `libs` gehören zusammen. Das Ergebnis ist
ein Verzeichnis `base.gdb`. In `place.aselect` und im Rückexport steht für
`legacy-place-1` der Wert `Brücke`. `--import --doSchemaImport` verbindet
Schemaanlage und Import zu einer Transaktion. Bei der nativen CLI aus dem
obigen Build ersetzt `--filegdb base.gdb` die Backend-Auswahl. Ohne die
Gradle-Property bleiben der Treiber und H2 ausserhalb der Standarddistribution.

## Dateiformat und Transaktionen

* Der Starter verwendet JDBC. H2 2.3.232 plant SQL-Abfragen über eine eigene
  TableEngine. Die Zeilen liegen in den FileGDB-Tabellen. H2 ist versionsgebunden,
  auch wegen interner Schnittstellen. Dateiformat und Geometrie bleiben in
  `filegdb4j`. Compiler und Transfer-SDK liefern Modellsemantik und XTF.
* Das Profil zielt auf ArcGIS Pro 3.2+ mit nativen INT64-Feldern. Die
  physische OBJECTID vergibt FileGDB. Die technische ID, Fremdschlüssel und
  Positionen sind BIGINT. TIDs und BIDs bleiben Zeichenketten. Bei
  `--t_id_Name objectid` weicht die physische ID auf `FID_1` aus.
  `T_KEY_OBJECT` enthält Layoutversion und Zähler. Der INTERLIS-Adapter
  setzt Version 1 voraus. Ein allgemeines JDBC-Programm kann geeignete
  Bestände ohne INTERLIS-Metadaten öffnen.
* BOOLEAN nutzt SMALLINT, Festkomma nutzt Dezimaltext, UUID und XML nutzen
  Textfelder. Datum, Zeit und lokaler Zeitstempel bleiben typisiert. Die
  zeitliche Auflösung beträgt eine Millisekunde. Binärwerte sind VARBINARY.
  `--createSingleEnumTab`, `--createEnumTabs` und `--createEnumTabsWithId`
  steuern die Ablage von Aufzählungen. IDs der Aufzählungswerte werden aus
  demselben Zähler wie die technischen IDs vergeben.
  Array- und JSON-Abbildungen liegen als JSON-Text vor. Referenzarrays
  speichern vollständige IDs in Anführungszeichen. Die Suche in solchen
  Feldern kann bei grossen Zieltabellen teuer sein.
* Eine Feature-Class hat eine Geometriespalte. Weitere Geometrien erhalten
  eigene Tabellen mit Eigentümerschlüssel. Der lokale Katalog enthält
  3 919 horizontale EPSG-Definitionen. Der Treiber prüft die Verfügbarkeit
  vor der Anlage und transformiert keine Koordinaten. Die JDBC-Grenze
  verwendet SQL/MM-WKB. Bei Polygonen speichert ein zusätzliches Binärfeld
  `T_RingOrder` die für FileGDB gedrehten Ringe. Bei Namenskonflikten
  ergänzt der Treiber Unterstriche. Bei externen Änderungen der Ringfolge
  das Feld auf NULL setzen. Ohne passenden Eintrag gilt die WKB-Orientierung. Messfelder sind für Linien und Flächen standardmässig
  aktiv. `--disableGeometryFields` schaltet sie bei Neuanlage ab.
  Die Wahl bleibt in `T_ILI2DB_SETTINGS` gespeichert, wird bei einer
  Schemaerweiterung übernommen und mit `--exportMetaConfig` ausgegeben.
  Die Berechnung ist planar in den Einheiten des CRS. Bei vorhandenen Klassen
  entscheidet die Katalogregistrierung, welche Felder der Treiber aktualisiert.
* `--createGeomIdx` aktiviert räumliche Indizes. `--createFkIdx` erzeugt
  einfache Attributindizes für Fremdschlüssel und zusätzliche Suchschlüssel
  wie T_Id und T_Ili_Tid. Geänderte Indizes werden vor der Veröffentlichung
  neu aufgebaut. Die Sortierung benötigt Speicher proportional zur
  Eintragszahl. Der Treiber unterstützt ATX v1 für Integer und Text bis zu
  vier Baumebenen. Er prüft die Treffer nach dem Lesen der Zeile erneut.
  Bei geänderten Tabellen baut die erste Gleichheitsabfrage eines indizierten
  Ganzzahlfelds eine temporäre Zuordnung der Schlüssel zu den OBJECTIDs auf.
  Der zusätzliche Speicher hängt von der Anzahl der indizierten Werte ab.
* `--createFk` aktiviert die Prüfung der geplanten Referenzen vor dem
  Commit. `T_ILI2DB_FGDB_RULES` beschreibt zusätzlich Eindeutigkeit und
  bedingte Pflichtrollen. Mit `--createTextChecks`, `--createNumChecks` und
  `--createDateTimeChecks` bleiben die unterstützten Werteprüfungen nach dem
  Wiederöffnen aktiv. Diese Prüfungen gehören zum INTERLIS-Adapter.
  Fremde Schreiber und direkte SQL-Aufrufe können sie umgehen. Den Katalog
  und die Regel- und Modelltabellen vor Fremdänderungen schützen.
* Pro Schreibauftrag gibt es eine exklusive Arbeitskopie neben dem Ziel.
  Genügend freien Platz vorsehen und fremde Anwendungen vorher schliessen.
  Commit prüft den Ausgangsbestand und verwendet protokollierte atomare
  Verzeichniswechsel. Ein schreibfähiges Öffnen kann einen unterbrochenen
  Wechsel auflösen. Journal, Sicherung und Arbeitskopie zusammen aufbewahren.
  Die Sperre koordiniert filegdb4j-Schreiber. In der Properties-Datei für
  `--dbparams` steuert `busy_timeout` die Wartezeit in Millisekunden.
  Vorgabe ist 5000. Mit 0 scheitert ein zweiter Schreiber sofort.
  Für gleichzeitig schreibende
  Fremdprogramme oder Netzlaufwerke gibt es keine Freigabe.
* SQL und Dateipfade dürfen nur aus vertrauenswürdigen Quellen stammen.
  XTF-Dateien, Logs, Skriptziele und Anhänge ausserhalb des GDB-Verzeichnisses
  halten. Die CLI prüft auch symbolisch verknüpfte Elternverzeichnisse. Die Skripte
  `--preScript` und `--postScript` erlauben die gemeinsamen DML-Befehle.
  `--createscript` und `--dropscript` sind für den FileGDB-Treiber bestimmt.
  Beim Trennen der Anweisungen Semikolons in Modelltexten beachten.

## Prüfungen

Die isolierten Fälle in [FileGdbStorageTest](../../interlis-db/src/dbTest/java/guru/interlis/db/FileGdbStorageTest.java)
verwenden echte ILI- und XTF-Daten und temporäre Datenbanken. Der optionale
Treiber wird mit der Gradle-Property für `dbTest` aktiviert. Der JVM-Check
bleibt dienstfrei. Die Vergleichsläufe mit PostGIS benötigen Docker.

```sh
./gradlew -Pfilegdb4jDir=../filegdb4j :interlis-db:dbTest --tests '*FileGdbStorageTest'
./gradlew :interlis-db:check
./gradlew :interlis-db:dbTest --tests '*BackendContractTest' \
  --tests '*BaseMappingStorageTest' --tests '*MultiFileMutationStorageTest' --tests '*SqlConstraintTest'
./gradlew :interlis-db:dbInteropTest --tests '*BaseMappingInteropTest' \
  --tests '*EnumerationInteropTest.*EnumIdExtension*'
```

In `filegdb4j` für den unabhängigen Gegenversuch `GDAL_PREFIX` auf die
GDAL-Installation setzen und `$GDAL_PREFIX/bin` dem PATH voranstellen.
Dort müssen ogrinfo und Python mit osgeo verfügbar sein.

```sh
./gradlew -PtestJavaVersion=25 check verifyApiCompatibility \
  :filegdb4j-jdbc:gdalTest :filegdb4j-jdbc:driverZip
```

Java und GDAL bilden die Prüfumgebung. Die [Testregeln für die bisherigen
Backends](testing.md) gelten weiterhin.

## Ergebnisse des lokalen Entwicklungslaufs

Basis der Arbeitsbäume waren `interlis-db` bei `8005a85` und `filegdb4j` bei
`bf25cd0`, jeweils mit lokalen Änderungen. Die Ergebnisse stammen aus einer
macOS-Umgebung mit JDK 25 und GDAL 3.13.3. Das ist eine Auswahl der
Abnahmefälle. Ein erfolgreicher Test belegt jeweils nur die beschriebene
Eigenschaft.

| Etappe | Geprüftes Verhalten | Nachweis |
| --- | --- | --- |
| 1 | Inner/Left Join, Anfragen mit 256 Positionen, UTF-16-Update und Rollback, Batch A/A/B mit Ergebnis 1/0/1 | `DriverTest` |
| 2 | Alter und neuer Verzeichnisstand, fünf simulierte Journalzustände, abrupter JVM-Abbruch vor Commit mit erfolgreicher Wiederholung, zweiter Leser, Rollback nach Batchfehler | `TransactionTest` |
| 3 | Dienstregistrierung, einfacher JDBC-Zugriff ohne INTERLIS, getrennte OBJECTID, maskierter Unterstrich in Tabellenfiltern | `Example.java`, `TransactionTest` |
| 4 | Getrennte und kombinierte Anlage, fehlerhafte XTF-Neuanlage ohne Ziel, Wiederöffnung und Rückexport | `roundTrip`, `baseMapping` und drei separate Java-Prozesse |
| 5 | GDAL-Index auf 2 200 Zeilen, Schlüssel oberhalb 2⁵³, genau ein physischer Lesezugriff gegenüber 2 200 beim Scan, Neuaufbau nach Änderung, fehlende ATX blockiert Update | `readsMultiPageIndex`, `rebuildsIndexesAfterUpdatesAndDeletes`, `missingIndexBlocksUpdate` |
| 6 | Rechteck von 200 auf 250 m² und 60 auf 70 m, Rollback, schrumpfende Ausdehnung, Geschäftsattribut 197, Innenring, NULL, EPSG 4326 und Kreis | `measuredPolygon`, `editsGdalFeatureClass`, `FeatureTest`, `circleIsMeasuredAnalytically` |
| 7 | Java und GDAL schreiben wechselseitig. Codierte Domäne, 1:1, 1:n und befüllte n:m mit Linkattribut, abgewiesenes Editor Tracking | `DriverTest` |
| 8 | Schemaerweiterung per erneutem Schemaimport und nativem `--add-models`, physischer Namenskonflikt, Skriptwiederholung, doppelte technische IDs | `extendsWithoutReplacingExistingData`, `nativeMultiFileRollback`, `replayScriptsWithCustomId`, `scriptsAndInvalidMetadata` |
| 9 | Min./Max. INT64, Millisekunden, Festkomma, UUID, XML, Binärwert, Rollenpositionen, Referenz- und Skalararrays, XYZ mit Kreisbogen, gemischte CRS, zusätzliche Geometrien, CHBase-Mehrfachgeometrien, mehrsprachige Texte und drei Enum-Varianten | `scalars`, `ordered`, `referenceArrays`, `scalarArrays`, `xyz`, `mixedCrs`, `smartGeometry`, `chbaseGeometry`, `chbaseText`, `enumLookups` |
| 10 | Update, Replace, Delete, blockierter Verweis auf 10 neben 0010, spätes Versagen der zweiten Datei und Bytevergleich aller ursprünglichen Dateien | `protectedExternalReferences`, `updateReplaceDelete`, `nativeMultiFileRollback` |
| 11 | Start aus ZIP, nativer Export, DML-Skripte, Erzeugen und Löschen per SQL, MetaConfig, Basketfilter, ZIP-Anhänge und Validierungsregeln | `optionsAttachmentAndDelete`, `optionsValidation` und lokale Prozessläufe |
| 12 | Begrenzter Heap, blockweise Abfragen, API-Kompatibilität und ausgewählte Mischfälle mit ili2gpkg/ili2pg 5.5.2 | `LookupTest`, `Benchmark.java`, `FileGdbTransferCheck.java`, `verifyApiCompatibility`, `BaseMappingInteropTest`, `EnumerationInteropTest` (EnumIdExtension) |

Im ersten Lauf von `filegdb4j` bestanden 70 Tests in den Modulen Core, JDBC, JTS und Test-Support.
Die 20 JDBC-Fälle liefen zusätzlich mit aktiviertem GDAL-Vergleich. Der Test
`abruptWriterExit` beendet eine separate JVM mit `halt(73)` nach dem Update.
Die erneute Verbindung sah den alten Wert. Der nächste Schreibversuch und
die Kontrolle nach erneutem Öffnen waren erfolgreich.

`CommitInterruptionTest` startet über das Java Debug Interface für jeden
Abbruchpunkt eine eigene JVM mit dem echten JDBC-Schreiber. Der Test hält
sie anhand der Zeileninformationen von `FileGdbEditSession.commit` an und
beendet den Prozess ohne Aufräumen. Der nächste schreibfähige Zugriff
muss die Datenbank öffnen und eine weitere Änderung speichern können.

| Letzter erreichter Schritt | Erwarteter und gelesener Stand |
| --- | --- |
| Absicht im Journal gespeichert | alter Wert |
| Bisheriges Verzeichnis in Sicherung verschoben | alter Wert |
| Arbeitskopie am Ziel installiert | alter Wert |
| Commit im Journal bestätigt | neuer Wert |

Nach jeder Wiederherstellung fehlen Arbeitskopie, Sicherung und Journal.
Der Test benötigt ein JDK mit `jdk.jdi` und Debug-Zeileninformationen.

Im ersten Lauf von `interlis-db` bestanden 71 dienstfreie Tests, 45 FileGDB-Fälle, 118 ausgewählte
Regressionstests der bisherigen Anbieter und acht Mischfälle mit ili2db.
Die Zahlen stammen aus mehreren gezielten Läufen. Es gab in den genannten
erfolgreichen Läufen keine übersprungenen Fälle. Die vollständige
Interoperabilitätssuite steht für eine Freigabe noch aus.

Bei ChbaseGeometry24 lieferte die erste Implementierung die Aussenringe
in FileGDB-Umlaufrichtung zurück. Am WKB-Übergang kehrt der Treiber nun
die bei der Ablage gedrehten Aussen- und Innenringe samt Kreisbögen um. Die gemeinsamen
CHBase-Prüfungen für 2.3 und 2.4 bestehen damit. GDAL liest die Fläche mit
Innenring als Teil einer MULTISURFACE mit Shape_Area 494,889877812752 und
Shape_Length 137,324516073771. Der XTF-Rückexport erhält beide Bögen der
Lieferung. Mit `--strokeArcs` enthält er 176 Koordinaten und keinen Bogen.

Beim BaseMapping24-Lauf erzeugten die gewählten Optionen 214 ATX- und 12
SPX-Dateien. GDAL las `T_Id` und `T_basket` als Integer64 und unterschied
für `aselect` Leertext und NULL. Der gefilterte Rückexport mit
`--baskets legacy-basket-1` liefert mit `--disableValidation` einen Basket
mit `Brücke`. Bei aktiver Validierung meldet diese Teilauswahl einen
unvollständigen Prüfumfang. Die absichtlich lückenhaften Rollenpositionen
des OrderedInterop-Beispiels lösen `ORDER_POSITION_GAP` aus. Der separate
Speichertest schaltet die Validierung für diesen Fall explizit ab.

### Messwerte

Der JDBC-Test verwendet 10 000 unsortierte numerische Schlüssel. Er zählt
Zugriffe für wiederholte und verschiedene Schlüssel direkt im Treiber. Die
SQL-Blöcke werden im Test gebildet. Die Werte messen diesen Join und erlauben
keine Hochrechnung auf einen vollständigen XTF-Export.

| Angefragte Positionen | SQL-Blöcke | Indexzugriffe | Gelesene Zeilen |
| ---: | ---: | ---: | ---: |
| 1 | 1 | 1 | 1 |
| 10 | 1 | 10 | 10 |
| 100 | 1 | 100 | 100 |
| 256 | 1 | 256 | 256 |
| 257 | 2 | 257 | 257 |
| 500 | 2 | 500 | 500 |

Ein separater JDBC-Lauf mit `Benchmark.java` und `-Xmx128m` schrieb 50 000
unsortierte Zeilen in Batches zu 500. Einlesen dauerte 5,33 s, Indexaufbau
0,46 s, Wiederöffnen und TSV-Ausgabe 0,44 s, Kopieren und punktuelle
Änderung 0,10 s, Neuaufbau und Commit 0,52 s. Gesamtlaufzeit 8,37 s,
maximaler residenter Prozessspeicher 165 216 256 Byte. Die Arbeitskopie
umfasste vor dem Indexneuaufbau 1 580 908 Byte. GDAL fand für `code=-42`
die OBJECTID 42519 mit `Brücke 42`. Reproduktion im entpackten Treiber-ZIP
mit einem noch freien Zielpfad unter macOS.

```sh
javac Benchmark.java
/usr/bin/time -l java -Xmx128m -cp '.:*' Benchmark /tmp/benchmark.gdb
ogrinfo -al -where 'code = -42' /tmp/benchmark.gdb parcels
```

Ein separater XTF-Lauf mit 10 000 unsortierten Objekten aus DbMutation24
brauchte für Schema und Import 8,97 s, für den Export 2,24 s. Bei 128 MiB
Java-Heap lag der maximale residente Prozessspeicher bei 244 547 584 bzw.
189 399 040 Byte. Die Datenbank belegte 3,0 MiB. Der Vergleich prüfte
alle TIDs und ihre Beschriftungen sowie die Basket-ID. GDAL las für
`item-42` den Text `Brücke 2518`, T_Id 2521 und T_basket 2.

Zur Wiederholung [FileGdbTransferCheck.java](../../tools/FileGdbTransferCheck.java)
und [DbMutation24.ili](../../interlis-db/src/dbTestSupport/resources/DbMutation24.ili)
in ein frisch entpacktes CLI-Verzeichnis kopieren und dort ausführen.

```sh
javac FileGdbTransferCheck.java
java FileGdbTransferCheck generate
java -Xmx128m -jar ili2filegdb-5.5.2.jar --import --doSchemaImport \
  --createTidCol --createBasketCol --createFkIdx --dataset parcel --importTid \
  --importBid --models DbMutation24 --modeldir . --dbfile batch.gdb input.xtf
java -Xmx128m -jar ili2filegdb-5.5.2.jar --export --exportTid --dataset parcel \
  --models DbMutation24 --modeldir . --dbfile batch.gdb output.xtf
java FileGdbTransferCheck verify
```

## Reproduzierbarer Vergleich

Für die 81 Modelle und 89 XTF-Lieferungen gelten die Eingaben aus
`docs/development/audit-2026-12-28` und dem ili2db-Commit `4607cc3a1171ed8a885ed83076c197a12559b41f`.
Der Lauf prüft jeweils Standard und Profil sowie vier Varianten mit deaktivierter
Validierung. Er benötigt JDK 25, das gebaute ZIP, Python 3 und für PostGIS Docker.
Das Ergebnisverzeichnis darf noch nicht existieren.

```sh
work=$(mktemp -d)/vergleich
python3 -B tools/filegdb_corpus.py ../ili2db "$work"
FILEGDB_CORPUS="$work" ./gradlew -Pfilegdb4jDir=../filegdb4j \
  :interlis-db:dbInteropTest --tests '*FileGdbPostgisCorpusTest'
python3 -B tools/filegdb_corpus.py --postgis "$work"
# Mit Python-Bindings für GDAL und OpenFileGDB
python3 -B tools/filegdb_gdal.py "$work"
ILI2DB_U_SOURCES="$work/test/data" ./gradlew -Pfilegdb4jDir=../filegdb4j \
  :interlis-db:dbInteropTest --tests '*FileGdbMappingTest' --tests '*FileGdbNetworkTest' \
  --tests '*FileGdbOptionsTest' --tests '*FileGdbParityTest'
```

Der Vergleich verwendet die drei Adapter desselben Builds. Bei Erfolg wird
der strukturierte XTF-Inhalt einschliesslich Identitäten verglichen. Bei
Abweisung müssen Phase und Diagnose übereinstimmen. Die CSV-Dateien
`comparison.csv` und `matrix.csv` enthalten die Ergebnisse für zwei bzw. drei
Adapter. Der [Dreiervergleich](filegdb-corpus.csv) enthält 344 Fälle ohne
Abweichung unter UTC.

| Eingabe | Gleicher Export | Übereinstimmende Abweisung | Gesamt |
| --- | ---: | ---: | ---: |
| Schema und Export ohne Daten | 139 | 23 | 162 |
| Schema, XTF-Import und Export | 154 | 28 | 182 |
| Gesamt | 293 | 51 | 344 |

25 Aufträge endeten bei der Schemaanlage und 26 beim Import. Die 51
gemeinsamen Abweisungen zählen nicht als unterstützte Datenübernahmen.
Für die XML-Auswertung gelten die Regeln von
[compare_xtf.py](../../tools/compare_xtf.py). Die Reihenfolge innerhalb
von Listen und Geometrien bleibt relevant. Objekte innerhalb eines Baskets
werden anhand ihrer ID zugeordnet. Der Sender wird ausgeklammert.

Mit OpenFileGDB aus GDAL 3.13.3 liessen sich alle 293 erzeugten Datenbanken
wieder öffnen. Der [GDAL-Lauf](filegdb-gdal.csv) umfasst 4 766 Tabellen,
darunter 233 Feature-Classes, 21 931 Zeilen einschliesslich Metadaten und
109 Geometrien. Die Zeilenzahlen stimmen mit den Angaben des Treibers überein.
Jede gelesene Geometrie wurde in ISO-WKB ausgegeben.

Der Lauf setzt die JVM-Zeitzone auf UTC. Bei Europe/Zurich verschiebt der
GeoPackage-Adapter in sechs Fällen den lokalen Zeitstempel von 12:30 auf
11:30 UTC. FileGDB bewahrt die lokale Uhrzeit. Die Einstellung betrifft
nur den Vergleichslauf.

Der JVM-Check umfasste 74 Tests. In der vollständigen Datenbanksuite bestanden
1 089 Tests mit aktiviertem DuckDB Spatial und FileGDB. Anschliessend lief
die FileGDB-Speicherklasse mit allen bisherigen Fällen sowie einem zusätzlichen
Test zum Verzeichnisschutz erneut durch. Damit sind es 46 FileGDB-Speicherfälle.
Im Abnahmelauf bestanden die 77 FileGDB-Prozessfälle ohne Auslassungen.
Die 24 ausgewählten Mischfälle decken das Basismapping, Randgeometrien, CRS,
Pflichtfelder, CLI-Optionen und die expandierte sowie die JSON-Abbildung von
Strukturen ab. Der GDAL-Lauf im Treiberprojekt wiederholt 25 der 75 Java-Tests.

Der Netztest verwendet dieselbe Fixture wie `NetworkExchangeTest` mit
vier Baskets, 5 000 Standorten und 5 000 Objekten mit Vorwärtsreferenz.
Für die erste Lieferung fehlt das letzte Ziel. Der Test deaktiviert für
diesen Fehler die vorgelagerte Validierung, damit die Datenbanktransaktion
den Fall verarbeiten muss. Vor dem erneuten Import werden die sechs
Fach- und Verwaltungstabellen auf Leerstand geprüft.

`FileGdbParityTest` führt 24 Mapping- und 29 CLI-Fälle aus den
Referenztabellen mit dem entpackten Starter aus. Der Test prüft die beiden
Befehlssätze und übernimmt die Abweisungen des lokalen Profils. In m7 lehnt
der Import ein verlustbehaftetes Array ab. Die Originalprogramme 5.5.2
verhalten sich hier unterschiedlich.

### Grenzen der Abnahme

* Für die externen Referenzprogramme 5.5.2 gibt es ausgewählte Mischfälle
  mit GeoPackage und PostGIS. Kombinationen aller Optionen sind nicht erschöpfend
  getestet. Die FileGDB-Prüfungen im Adapter gelten nur für dessen Schreibpfad.
* Offen bleiben Lasttests mit grossen gemischten Geometrien und vielen
  Indizes, Stromausfälle und Dateisystemfehler, parallele Leser über den
  Wechselzeitpunkt sowie Betriebssystemwechsel.
* Die Tests mit GDAL belegen die geprüften Lese- und Schreibfälle. Die
  Unterstützung aller Varianten von ArcGIS-Geodatabases bleibt offen.
  Verwaltete GlobalIDs, Editor Tracking, komplexe Abhängigkeiten und
  unbekannte Indexvarianten sind keine allgemeinen Schreibziele.
