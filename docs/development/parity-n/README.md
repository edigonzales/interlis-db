# Etappe N · DuckDB mit ili2duckdb 5.5.2

**Freigabe für die unten geprüften XY-Aufträge.** Ein bestehender Auftrag kann zwischen den entpackten Distributionen wechseln, wenn er innerhalb dieses Umfangs bleibt. Voraussetzung sind Java 25 für den Ersatz, DuckDB JDBC 1.5.2.1 und die lokal installierte Erweiterung spatial für DuckDB 1.5.2. Beide ZIPs enthalten dieselbe Treiberversion. In der lokalen Prüfung meldete die Engine `v1.5.2` und spatial `dc1996b`. Die Referenz ist ili2duckdb 5.5.2 aus Commit `4607cc3a1171ed8a885ed83076c197a12559b41f`.

Das [Optionsinventar](../../usage/ili2duckdb-5.5.2.md) zählt 110 gemeinsame und zwei DuckDB-spezifische Namen. 32 haben einen Prozessbeleg, 52 sind nur im Parser nachgewiesen und 28 schliesst der Starter aus. Ein erfolgreicher Aufruf qualifiziert die jeweilige Kombination. Für beliebige ili2duckdb-Jobs bleibt eine Freigabelücke.

## Austausch und Katalog

Der [Prozesstest](../../../interlis-db/src/dbInteropTest/java/guru/interlis/db/DuckDbDistributionInteropTest.java) tauscht die Installation unter demselben Pfad aus. Jede Matrix umfasst zwei Schemaerzeuger, zwei Importeure auf separaten Kopien und zwei Exporteure je Bestand. Der Test wertet Prozessstatus, SQL und XTF aus.

| Modell | Profil und Prüfung |
|---|---|
| Places 2.3 | Die bisherigen acht Kombinationen bleiben erhalten. Spalten, Typen, XY-Punkt und Fachwerte werden geprüft. |
| Linear23 | Je acht Kombinationen mit Standardmapping und angeglichenem Mapping. Linie mit zwei Punkten und geschlossener Polygonring mit vier Punkten. |
| Rounding24 | Je acht Kombinationen mit beiden Mappings. MULTIPOINT, MULTILINESTRING und MULTIPOLYGON mit 2, 34 und 64 XY-Paaren nach Linearisierung der Bögen. |
| Assoc1 | Acht Kombinationen mit Basket- und Transferkennungen. Zwei Verknüpfungen und die Referenz in der Struktur werden beim Export aufgelöst. Ein Update durch das jeweils andere Werkzeug erhält die acht technischen Objekt- und Basketkennungen. |

Für die Geometrien sind `--strokeArcs` und in den beiden neuen Geometriematrizen `--createGeomIdx` gesetzt. Das angeglichene Mapping ergänzt `--noSmartMapping --sqlEnableNull --defaultSrsAuth EPSG --defaultSrsCode 2056`. Geprüft werden SQL-Typ, Dimension und Punktzahl sowie im XTF die Geometriestruktur und die Folge sämtlicher Koordinaten auf Modellpräzision (0,001 m). Der Ersatz kann mehr Nachkommastellen ausgeben. Unabhängig vergebene technische IDs werden über ihre Beziehungen verglichen.

Der [Katalogvergleich](../../../interlis-db/src/dbInteropTest/java/guru/interlis/db/DuckDbCatalogSnapshot.java) verwendet die von DuckDB erzeugten Tabellendefinitionen einschliesslich Spaltenreihenfolge, Typen, NULL-Regeln, Defaults und Constraints. Er erfasst Sequenz, Indizes, Modelltext, Namensabbildungen, Vererbung, Transformationen, Tabellen- und Spalteneigenschaften sowie Einstellungen. Für Places werden zusätzlich die Grenzen 101 und 9999, die erste Vergabe und elf Indizes einschliesslich eines benannten Unique-Index für `Label` geprüft. `--createFk` hinterlegt wie beim Original die Einstellung ohne physischen Fremdschlüssel. `--createFkIdx` wirkt unabhängig davon.

Als Abweichungen bleiben der Importzeitpunkt, die Absenderkennung und das Modellverzeichnis (lokal `.` beim Original, `%ILI_FROM_DB` beim Ersatz). Das Quoting der Sequenz, die Schreibweise von Indexnamen und die Qualifikation der Indexspalten können variieren. Die Primärschlüssel von T_ILI2DB_ATTRNAME und T_ILI2DB_MODEL sowie die zugehörigen Unique-Indizes können umgekehrt sortiert sein. Beispielsweise lieferte das Original bei Linear23 `SqlName, ColOwner`, der Ersatz `ColOwner, SqlName`. Die physische Schlüsselreihenfolge steht im Testprotokoll. Der Vergleich erlaubt für diese beiden Schlüssel beide Reihenfolgen. Ein abweichender Indexpräfix kann die Abfrageplanung beeinflussen.

## Bestehende Dateien und Fehler

* Beide Werkzeuge können in einer Datei mit der Endung `.ddb` neben dem befüllten Standardschema `main` ein weiteres Schema `survey` anlegen. Bei einem ungültigen zweiten Objekt rollt `--import --doSchemaImport` auch das neue Schema zurück. Der Wiederholungsversuch mit gültiger Lieferung gelingt. Wiederholtes `--schemaimport` bindet das vorhandene Layout. Das Original meldet dabei die vorhandene Sequenz trotz Exitcode 0. Der Ersatz prüft den Bestand ohne erneutes DDL.
* Der Test wechselt auf einem indizierten Places-Bestand zwischen Import, Update, Validierung, Export, Replace und Delete. Eine belegte Datei führt zum Fehler, nach Freigabe gelingt derselbe Aufruf. Ein fehlgeschlagenes Replace lässt Fachzeilen, Basket, Datensätze, Einstellungen und Importstatistik unverändert. Ein zweiter Datensatz bleibt bis zum Schluss erhalten.
* Die [Speichertests](../../../interlis-db/src/dbTest/java/guru/interlis/db/DuckDbStorageTest.java) prüfen ausserdem den lokalen Schreibschutz, den Rollback bei ausgeschöpfter Sequenz und in einem bereits vorhandenen leeren Schema und den Schutz bestehender Ausgaben bei inkonsistenten Geometriemetadaten. Lücken in der Sequenz sind zulässig.

## Bewusste Grenzen

Das Original importiert das getestete XYZ-Modell erfolgreich, deklariert drei Dimensionen und speichert einen Punkt ohne Z. Der anschliessende Export mit demselben Modell scheitert mit `C3 expected`. Der Ersatz lehnt das Modell bereits vor Anlage ab und verweigert Import und Export auch dann, wenn der Bestand einen echten Z-Wert enthält.

Für vorhandene Dateien sind neue, leere Zielschemata und geprüfte ili2db-Layouts vorgesehen. Fremde Tabellen im Zielschema ohne Layout und abweichende Modellquellen beim erneuten Schemaimport führen zum Abbruch. Die Erweiterung eines bestehenden Modells, SQL-Arrays, nicht linearisierte Kurven, eine freie Kombination aller Schalter und parallele Schreibaufträge sind nicht freigegeben. Die Publikation einer neuen Datei setzt Hardlinks voraus.

## Wiederholen

Mit JDK 25, den lokalen SDK-Checkouts, Docker, den drei Referenz-ZIPs und passendem spatial gelten die [Anleitung und gezielte Auswahl](../testing.md). Für den Gesamtlauf werden die folgenden Aufgaben ausgeführt.

```sh
JAVA_TOOL_OPTIONS="-XX:TieredStopAtLevel=1 -XX:ActiveProcessorCount=2" \
./gradlew --include-build ../interlis-validator --include-build ../interlis-transfer \
  --max-workers=3 -PduckdbSpatial=true :interlis-db:check :interlis-db:dbInteropTest :interlis-db:dbTest --continue
```

## Review

OpenCode 2.6.7 mit DeepSeek Flash über die DeepSeek-API wies auf die Schreibweise vorhandener Schemata hin. Der Adapter löst den gespeicherten Namen nun für die gesamte Sitzung auf. Für die Schemaanlage in bestehenden Dateien unterscheidet er zwischen leerem Schema und vollständigem Satz von Metadatentabellen. Eine View mit dem Namen der Einstellungstabelle genügt nicht.

Zwei weitere Hinweise wurden durch Gegenproben präzisiert. Der gemeinsame Profilcheck in `DbSchemaReader` lehnt XYZ bereits vor dem Transfer ab. Das ist nun für Import und Export mit einem tatsächlich vorhandenen Z-Wert getestet. Die Eindeutigkeitsregel der Anwendungstabelle war wirksam, wurde aber inline angelegt. Der DuckDB-Adapter erzeugt bei `--createUnique` nun den benannten Index der Referenz. Weitere Prüfungen betreffen das räumliche Suchfenster auf EPSG:2056-Daten und die Transaktionsgrenze im leeren Bestand.

Der zweite Reviewdurchgang zeigte, dass der Vergleich lokal mitgelieferter Modellquellen beim kombinierten Import auf bestehendem Layout fehlte. Die Prüfung läuft jetzt auch dort vor dem ersten Schreibzugriff. Für einen ungültigen kombinierten Import bestätigt der Test im leeren Bestand, dass weder Tabellen noch Sequenzen oder Indizes zurückbleiben.

## Testergebnis

Der abschliessende Lauf mit JDK 25 und aktiviertem DuckDB Spatial dauerte 35 min 57 s. Die Referenz-ZIPs lagen lokal vor, daher lief Gradle zusätzlich mit `--offline`. Zwei vor dem Abschluss der Reviewkorrekturen gestartete Gesamtläufe wurden abgebrochen. Die Zahlen stammen vollständig aus dem neuen Lauf.

| Aufgabe | Bestanden | Übersprungen |
|---|---:|---:|
| `check` | 58 | 0 |
| `dbTest` | 1 036 | 0 |
| `dbInteropTest` | 622 | 5 |

Darin enthalten sind fünf DuckDB-Speichertests und elf DuckDB-Prozesstests. Alle 48 Kombinationen aus Anlage, Import und Export waren erfolgreich. Die vier optionalen Fälle in `JobExchangeTest` und die Korpusmessung in `SchemaReplayTest` für GeoPackage und PostGIS wurden in Etappe N nicht erneut aktiviert. Die [Ergebnisse aus Etappe M](../parity-m/README.md) gelten für den damaligen Stand. Die fünf Python-Tests in `tools` bestanden ebenfalls.
