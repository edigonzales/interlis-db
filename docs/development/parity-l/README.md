# Etappe L · Optionen und Betriebsverhalten

Die [Optionsmatrix](../../usage/ili2db-process.md) führt alle 120 Namen aus den drei Parsern von ili2db 5.5.2 mit Parameterform, Vorgabe, Wirkung, Ergebnis und Nachweis je Starter. [OptionContractTest](../../../interlis-db/src/test/java/guru/interlis/db/OptionContractTest.java) vergleicht die Zeilen mit dem [eingefrorenen Inventar](../../usage/ili2db-5.5.2.md), prüft die Anbieterzugehörigkeit und übergibt die Schalter an den Parser. Ausgenommene Namen müssen ausdrücklich scheitern. Bei unbekannten Namen, Parametern oder ungültigen Kombinationen gibt es keinen Rückfall auf einen erfolgreichen Standardauftrag.

| Starter | Zutreffende Namen | Mindestens ein Prozessvergleich | Bewusst ausgenommen |
|---|---:|---:|---:|
| ili2gpkg | 112 | 88 | 24 |
| ili2pg | 118 | 95 | 23 |

97 unterschiedliche Namen haben mindestens einen geprüften Aufruf. Das ist keine Zusage für sämtliche Werte, Kombinationen oder Anwendungen. Bei den zwei Sequenzgrenzen verwendet PostgreSQL eine echte Sequenz. GeoPackage verwendet einen Tabellenzähler. Die Referenz akzeptiert dort die Argumente, setzt aber keine Sequenzgrenzen durch. Der Ersatz lehnt sie bei GeoPackage ab. Das vollständige Jobprofil wird separat beurteilt.

## Was der Prozessvergleich misst

[OptionDistributionInteropTest](../../../interlis-db/src/dbInteropTest/java/guru/interlis/db/OptionDistributionInteropTest.java) entpackt die Archive des Originals und des Ersatzes. Pro Versuch wird ein neues GeoPackage oder ein eigenes PostGIS-Schema in Testcontainers angelegt. Der Test startet beide JARs in eigenen JVMs. Die [früheren Vergleiche](../testing.md) bleiben für die bereits abgenommenen Aufrufe massgeblich.

* **Repository.** Ein nur auf Loopback erreichbarer Proxy liefert `ilimodels.xml` und `sub/fixture.ili` für die ausdrücklich konfigurierte Adresse `http://repository.invalid/repo/`. Der Test prüft die angefragten Pfade und den von beiden Startern gespeicherten Dateinamen in MODEL. Die Suchreihenfolge innerhalb eines Index folgt der Compilerbibliothek. Der Starter sucht INTERLIS 2.4 vor 2.3. Er folgt keinen weiteren Site-Verweisen. Der Diensttest deckt HTTP über den Proxy ab. Externe HTTPS-Kataloge, TLS und Proxy-Authentisierung sind keine Bestandteile des Nachweises.
* **Konfiguration.** Beide Programme lesen einen lokalen DatasetIdx16-Katalog für INI und XTF, samt `baseConfig`. Die Kommandozeile geht vor der direkt angegebenen Datei, dann folgen die Basisdateien in Suchreihenfolge. Bereits gelesene Dateien werden nicht erneut geladen. Die Modell- und XTF-Dateien sind echte INTERLIS-2.3- und 2.4-Lieferungen. Lokale JDBC-Properties gelten in allen Aufrufen. Bei PostgreSQL stehen absichtlich falsche Zugangsdaten in der Datei, die expliziten Parameter müssen gewinnen.
* **Schema.** Jeder Starter erzeugt mit Assoc1 eine kombinierte Abbildung mit Prüfregeln und Transformationen. Beide exportieren aus jedem Bestand die Einstellungen mit `--exportMetaConfig --models Assoc1 --metaConfig ausgabe.ini`. Verglichen werden die Zeilen ohne Reihenfolge. Der Test prüft Schlüsselwerte zusätzlich und liest `structTrafo` direkt aus SETTINGS. Labels prüft den zentralen Enum-Katalog, ITF-Codes und Anzeigetexte. Ein separater Assoc1-Aufruf prüft `--noSmartMapping --sqlColsAsText`. Die Geometrieprobe zählt die Tabellen und Spalten im jeweiligen Katalog und exportiert mit dem anderen Programm. Der Sequenztest liest Minimum und Maximum aus `pg_sequences` und fordert als ersten Schlüssel 101.
* **Validierung und Logs.** Ein fehlendes Pflichtattribut führt mit beiden Startern zu Status 1, `Error:` und einem IliVErrors-Eintrag vom Typ Error. Erst `multiplicity=off` für genau dieses Attribut lässt die Lieferung durch. Es bleibt genau ein Datensatz mit der gelieferten TID und einem SQL-NULL. Beide Programme melden `...import done` mit Typ Info. Der jeweils andere Starter exportiert die Lieferung mit der gleichen Attributregel. Ein weiterer Versuch erzwingt die Typprüfung trotz `type=off`. Der Wertebereichsfehler muss die ganze Änderung zurückrollen. Die XTF-Logs werden als XML gelesen und auf Modellstruktur, Typ und Signal geprüft. Zeitstempel, Stacktraces und Umfang der Informationsmeldungen werden nicht gleichgesetzt.
* **Reihenfolge.** Bei `--import --doSchemaImport --ver4-noSchemaImport` scheitert der Auftrag auf einem fehlenden Schema. Die umgekehrte Reihenfolge legt den Bestand an. Die historische Option ist bei interlis-db mit einer Warnung verbunden. Bei mehreren lokalen Eingabedateien bezeichnet `%XTF_DIR` wie in `Ili2db.runUpdate` das Verzeichnis der letzten lokalen Datei.
* **Flächen.** Zwei Quadrate von (1,1) bis (8,8) und von (3,3) bis (10,10) überlappen sich. Die Standardprüfung meldet den Fehler. Bei `--disableAreaValidation` bleiben beide Flächen erhalten. Auch der Export mit dem anderen Werkzeug wird geprüft. Die Befunde überlappender Flächen stehen im Validator sowohl als Einzelfehler als auch im zusammengefassten Ergebnis der Regel. Die Ausnahme darf nur die vollständig ausgewertete Regel desselben Attributs betreffen.

[CompatibilityStorageTest](../../../interlis-db/src/dbTest/java/guru/interlis/db/CompatibilityStorageTest.java) ergänzt die Prozessläufe um SQL-Prüfungen. Ein Fall liefert 210 Objekte mit gelockerter Multiplizität, dann einen Wertebereichsfehler. Die Auswertung muss auch diesen späteren Befund berücksichtigen. Eine explizite Warnstufe lässt denselben Wert zu. `--forceTypeValidation` verhindert diese Lockerung. Weitere Prüfungen lesen eine exportierte INI zur Schemaanlage ein, vergleichen das Ergebnis eines mehrzeiligen DML-Skripts und kontrollieren den unveränderten Bestand nach abgewiesener Transaktionssteuerung.

## Grenzen und Folgejobs

* Die [dokumentierten Teilprofile](../../usage/compatibility.md) begrenzen die INI-Schlüssel, Treiberoptionen, Prüfregeln und SQL-Skripte. Eine INI darf keine Skripte starten oder eine schemaweite Löschung einschalten. Lokale Skripte sind vertrauenswürdige Eingaben. Die Prüfung der Anweisungsform ist keine Sandbox.
* Beim Export des Profils schreibt das Original für Assoc1 `disableValidation=true`. Der Ersatz übernimmt diesen Wert. Für die Wiederverwendung zum Import ist die Validierung ausdrücklich einzustellen. Aus SETTINGS allein lassen sich weder die ursprüngliche Kommandozeile noch alle lokalen Regeln rekonstruieren. Der Referenzschreiber überschreibt `coalesceJson` mit der Einstellung für die Strukturexpansion. Bei unterschiedlichen Werten gibt interlis-db zusätzlich `expandStruct` aus. Ein unveränderter Rückimport beliebiger Mischprofile ist damit nicht belegt.
* `--sqlColsAsText` zusammen mit Enum-Optionen oder Strukturexpansion kann das Original anlegen. Die abweichende physische Abbildung wird im Ersatz abgewiesen. Gleiches gilt für aktive Mandatory-Checks ausserhalb der unterstützten newClass-Abbildung und einzelne erweiterte Enum-Attribute. Die getrennten Nachweise in der Tabelle sind nicht kombinierbar.
* Im zusätzlichen GeoPackage-Versuch mit `MultiSurfaceArea24.xtf` aus dem [Korpus](../parity-j/README.md) akzeptiert das Original sowohl `--skipGeometryErrors` als auch die Kombination mit `--forceTypeValidation`. Der Ersatz akzeptiert die erste Variante. Mit erzwungener Typprüfung bleiben die vier lokalen Selbstüberschneidungen Fehler. Die aktive Prüfung hat Vorrang vor einer Lockerung. Bei diesem Modell ist der strengere Job kein direkter Ersatz.
* Die Ausnahmen für Altformate, separate Übersetzungstabellen, zusätzliche CRS-Zuordnungen, Plugins, GUI und SQL-Skripterzeugung sind pro Option begründet. So erzeugt das Original bei `--schemaimport --models Assoc1 --createscript create.sql --dropscript drop.sql` ein Schema samt zwei Skripten. Der Ersatz weist den Auftrag vor der Anlage ab. Ein Folgejob erhält niemals versehentlich eine Erfolgsmeldung für fehlende Skripte.

## Abschlussreview

OpenCode 2.6.7 mit DeepSeek Flash über die DeepSeek-API prüfte die Änderungen. Beide Logziele werden vor dem Kürzen geöffnet. Ein Verzeichnis als zweites Ziel darf das vorherige Textlog nicht zerstören. Mehrzeiliger SQL-Text behält Leerzeilen und CRLF. Kommentarzeichen innerhalb einer laufenden Anweisung führen zum Fehler. Die Tests vergleichen den aufgelösten Text und den Zustand nach einem Abbruch.

Die Hinweise zur Reihenfolge der Schemaoptionen und zur Wirkung von `allowOnlyMultiplicityReduction` wurden am Original überprüft. 5.5.2 setzt die globalen Vorgaben für Geometrie-, Flächen- und Typprüfung nach dem Lesen der INI. Der Starter macht diesen Vorrang sichtbar. Die Ausgaben und die Implementierungen von Compiler und Validator bleiben unverändert.

## Wiederholen

JDK 25, die lokalen SDK-Checkouts und Docker gemäss [Testanleitung](../testing.md) verwenden. Für DuckDB wird die dort beschriebene Spatial-Erweiterung benötigt.

```sh
./gradlew --include-build ../interlis-transfer --include-build ../interlis-validator \
  :interlis-db:check :interlis-db:dbTest --tests '*CompatibilityStorageTest' --tests '*ValidationStorageTest'
./gradlew --include-build ../interlis-transfer --include-build ../interlis-validator -PduckdbSpatial=true \
  :interlis-db:dbInteropTest --tests '*OptionDistributionInteropTest' --tests '*DuckDbDistributionInteropTest' \
  --tests 'guru.interlis.db.DistributionInteropTest.geoPackage' --tests 'guru.interlis.db.DistributionInteropTest.postgis' \
  --tests '*DistributionInteropTest.*MappingOptions'
```
