# Kompatible Starter für ili2gpkg, ili2pg und ili2duckdb 5.5.2

**Für die unten beschriebenen XTF-Jobs kann die entpackte Distribution ausgetauscht werden.** Die drei ZIPs enthalten interlis-db und nennen die Implementierung bei `--version`. Die Namen der Archive und der ausführbaren JARs entsprechen der Referenz. Der Versionsbestandteil 5.5.2 bezeichnet das Aufrufprofil. Der [Optionsnachweis](ili2db-process.md) und die [Korpusmessung](../development/parity-f/README.md) zeigen die Grenzen.

## Bauen und starten

JDK 25 und die lokalen Versionen der beiden SDKs verwenden, bis die Änderungen in deren Snapshots verfügbar sind. Die drei Repositories liegen hier nebeneinander. Zum Ausführen genügt Java 25. Die Bibliotheken bleiben im Unterverzeichnis `libs` neben dem Starter.

```sh
./gradlew --include-build ../interlis-transfer --include-build ../interlis-validator \
  :interlis-db:ili2gpkgZip :interlis-db:ili2pgZip :interlis-db:ili2duckdbZip
work=$(mktemp -d)
unzip -q interlis-db/build/distributions/ili2gpkg-5.5.2.zip -d "$work"
cp interlis-db/src/dbInteropTest/resources/ili2db-5.5.2/Assoc1* "$work/"
cd "$work"
java -jar ili2gpkg-5.5.2.jar --schemaimport --dbfile demo.gpkg Assoc1.ili
java -jar ili2gpkg-5.5.2.jar --import --dbfile demo.gpkg Assoc1b.xtf
java -jar ili2gpkg-5.5.2.jar --export --dbfile demo.gpkg --models Assoc1 result.xtf
```

Die Vorwärtsreferenzen der beiden Links führen in der Ausgabe zu zwei verschiedenen Objekten der A-Hierarchie und zum selben B-Objekt. Für PostgreSQL das ZIP `ili2pg-5.5.2.zip` verwenden, den Starter `ili2pg-5.5.2.jar` aufrufen und `--dbfile demo.gpkg` durch die Verbindung ersetzen. Zum Beispiel mit `--dbhost localhost --dbport 5432 --dbdatabase gis --dbschema demo --dbusr editor --dbpwd "$PGPASSWORD"`. Passwörter in Prozessargumenten können lokal sichtbar sein. PostGIS muss eingerichtet sein. Das Zielschema muss bei der Anlage neu sein.

## Stabile Identitäten und Prüfung

Diese Befehle laufen im selben Arbeitsverzeichnis mit einem weiteren, neuen Ziel.

```sh
java -jar ili2gpkg-5.5.2.jar --dbfile ids.gpkg --schemaimport --modeldir . --models Assoc1 \
  --createBasketCol --createTidCol --createImportTabs Assoc1.ili
java -jar ili2gpkg-5.5.2.jar --dbfile ids.gpkg --import --dataset test --importTid --importBid Assoc1b.xtf
java -jar ili2gpkg-5.5.2.jar --dbfile ids.gpkg --update --dataset test --importTid --importBid Assoc1a.xtf
java -jar ili2gpkg-5.5.2.jar --dbfile ids.gpkg --validate --dataset test
java -jar ili2gpkg-5.5.2.jar --dbfile ids.gpkg --export --dataset test --exportTid result.xtf
```

| Bereich | Verhalten des Profils |
|---|---|
| Anlage | Smart1, globale Referenztransformationen, Pflichtspalten im unterstützten Mapping. `--sqlEnableNull` schaltet die Pflichtabbildung aus. CRS aus dem Modell oder `--defaultSrsCode`. `--import --doSchemaImport` legt ein neues Schema mit Daten in derselben Transaktion an. |
| Quellen | Letztes Modell der ILI-Datei, XTF-Header oder explizit `--models 'A;B'`. Bei der Anlage lokale ILI-Dateien und Importabhängigkeiten über `--modeldir`, je Suchverzeichnis zuerst `Name.ili`, sonst eindeutige Deklaration in einer lokalen `.ili`-Datei. `%XTF_DIR` bezeichnet den Eingabeordner. Bei Bestand ist das gespeicherte Modell verbindlich (`%ILI_FROM_DB`). |
| Auswahl | Eine Dateiliste als einzelnes Argument `'a.xtf;b.xtf'`. Export und Prüfung über Modelle, `--dataset`, `--baskets 'a;b'` oder `--topics 'M.T;M.U'`. Bei fehlenden Modellnamen liefern die ausgewählten Topics die Modellwurzeln. |
| IDs | Ohne Importoption bleiben gewöhnliche TID und BID in den optionalen Spalten leer. Ohne `--exportTid` werden SQL-IDs ausgegeben. Mit `--exportTid` müssen die IDs gespeichert sein. Konkrete OIDs bleiben verbindlich. Updates benötigen Datensatz, TID und BID. |
| Validierung | Standardmässig prüft der Dataset-Validator mit JTS alle Lieferdateien gemeinsam. `--disableValidation` lässt XML-, Sequenz- und Speicherprüfungen aktiv. `--disableRounding` steuert unabhängig davon die Rundung beim Import. `--validate` prüft die DB-Ereignisse ohne Ausgabe und ohne Schreibzugriff. |
| Prozess | `--help`, `--version`, Abschluss und Fehler auf stderr. `--log` schreibt die Abschlussmeldung oder den Ausführungsfehler. Erfolgsstatus 0, Fehler 1, Abbruch 130. Einige Schalter setzen nur bei `=true` einen Wert. Bei Smart-Vorgaben hebt `=false` keine frühere Transformation auf. |

Die kompatiblen Starter lesen XTF 2.3 gegen das gebundene Modell und melden eine abweichende oder fehlende Version als Warnung. Direkt benachbarte BAG-Hüllen derselben Eigenschaft werden zusammengeführt. Der [Vertrag der Modellbindung](../architecture/operations.md#modellversionen-in-xtf-23) erklärt die Unterschiede zur nativen Eingabe.

## Optionen und Transaktionen

* Bei der Neuanlage in GeoPackage und PostGIS stellt `--nameByTopic` dem Tabellennamen den Topic-Namen voran. `--t_id_Name RowKey` wählt die technische Primärschlüsselspalte für Fach- und Systemtabellen. Erlaubt sind einfache ASCII-Bezeichner mit höchstens 60 Zeichen, beginnend mit einem Buchstaben oder Unterstrich, ohne SQL-Schlüsselwörter. Namen reservierter technischer Spalten wie `T_Basket` oder `T_Ili_Tid` werden unabhängig von der Schreibweise abgewiesen. Der Transfer übernimmt den Namen aus SETTINGS. Die native Erweiterung mit `--add-models` verlangt weiterhin den Standardnamen.
* Der [physische Vergleich](../development/parity-i/README.md) weist verbleibende Reihenfolge- und Katalogunterschiede je Aufruf aus.
* Die Anlage berücksichtigt die Reihenfolge der Abbildungsschalter. `--noSmartMapping` entfernt die Smart-Vorgaben. Danach können einzelne Transformationen und `--smart1Inheritance` oder `--smart2Inheritance` gesetzt werden. Ausschliesslich EPSG ist als `--defaultSrsAuth` möglich. Die [Namen der Schemaoptionen](../../interlis-db/src/main/java/guru/interlis/db/Ili2dbSchemaOptions.java) verweisen auf dieselbe Planung wie die native CLI. Die unterstützten Kombinationen hängen von Modell und Speicherprofil ab.
* `--metaConfig local.ini` liest lokale UTF-8-Dateien mit dem Abschnitt `[ch.ehi.ili2db]`. Je Zeile ein Schlüssel ohne führende Bindestriche, etwa `createBasketCol=true`. CLI-Optionen haben Vorrang. Erlaubt sind Schalter, models, modeldir, defaultSrsCode, defaultSrsAuth und die beiden Grössenparameter. Fremde Abschnitte, unbekannte Schlüssel, Skripte, Verbindungen und Vererbung in der INI werden abgewiesen. Ein leerer Abschnitt `[CONFIGURATION]` ist möglich.
* `--preScript` vor Import in ein bestehendes Schema, Update und Replace sowie `--postScript` nach diesen Operationen und nach der Anlage laufen innerhalb derselben Transaktion. Nur vertrauenswürdige lokale UTF-8-Dateien verwenden. Pro Zeile ein INSERT INTO, UPDATE oder DELETE FROM mit abschliessendem Semikolon. Leerzeilen und ganze Kommentarzeilen mit `--` sind zulässig. Explizite Transaktionssteuerung ist gesperrt. Ein Skriptfehler bricht den Auftrag ab.
* `--replace` und `--delete` verlangen einen expliziten Modell- und Datensatznamen. Keine Teilselektion. `--deleteData` ist gesperrt. `--exportModels` grenzt die Ausgabe im unterstützten Projektionsprofil ein.
* `--exportFetchSize N` übergibt eine positive JDBC-Hinweisgrösse. Der Treiber bestimmt das tatsächliche Leseverhalten. `--importBatchSize N` bündelt bei GeoPackage und PostGIS aufeinanderfolgende INSERTs in flache Klassen ohne abhängige Schreibvorgänge. Vor einem Statementwechsel und am Basketende werden offene Batches ausgeführt. Bei 1 bleibt es beim Einzelaufruf.
* `--verbose` ergänzt den Aufruf und die ausgewählten Modellnamen. `--logtime` setzt UTC-Zeitstempel im Logfile. Die Logs enthalten keine vollständigen Verbindungsargumente.

## DuckDB

Das ZIP `ili2duckdb-5.5.2.zip` enthält den Starter mit demselben Namen und der Endung `.jar`. Das [XY-Profil](../architecture/database-backends.md#duckdb-als-eingeschränktes-drittes-profil) benötigt die vorinstallierte DuckDB-Erweiterung spatial für Version 1.5.2. Beispiel für eine neue Datei mit den [Testdaten](../../interlis-db/src/dbTestSupport/resources/Places.ili) und [XTF](../../interlis-db/src/dbTestSupport/resources/Places.xtf) im Arbeitsverzeichnis.

```sh
java -jar ili2duckdb-5.5.2.jar --schemaimport --dbfile places.duckdb --dbschema survey \
  --modeldir . --models Places --noSmartMapping --strokeArcs --sqlEnableNull --defaultSrsCode 2056 Places.ili
java -jar ili2duckdb-5.5.2.jar --import --dbfile places.duckdb --dbschema survey --models Places Places.xtf
java -jar ili2duckdb-5.5.2.jar --export --dbfile places.duckdb --dbschema survey --models Places out.xtf
```

## Grenzen und offene Differenzen

- Der [Werkzeugwechsel mit 89 XTF-Lieferungen](../development/parity-j/README.md) zeigt die Grenzen für GeoPackage und PostGIS. Ein zweiter Punkt in einer einzelnen BAG-Geometriespalte führt zum Rollback. Bei MultiSurfaceArea24 blockiert die Topologieprüfung auch den Export des Originalbestands. Bei ExpandStruct24a im angeglichenen Profil kann das Original die Daten nicht zurücklesen. Der Bericht nennt auch Unterschiede bei XML-Fragmenten und geerbten Geometrien.
- Der Prozessvergleich umfasst zwei feste Profile. Weitere Modelle, Einstellungen und Kombinationen brauchen eigene Nachweise. Unbekannte Optionen, wiederholte Schalter und nicht unterstützte Kombinationen werden vor der Mutation abgewiesen. Die native CLI behält ihre eigenen Defaults und ihre bisherigen Unterbefehle.
- Keine GUI bei leerem Aufruf. Bei einem fehlgeschlagenen kombinierten Import veröffentlicht interlis-db kein GeoPackage. Die Referenz kann einen leeren Container hinterlassen. Bei einem fehlgeschlagenen Export mit `--exportTid` hat 5.5.2 in beiden Datenbanken eine bestehende XTF-Datei überschrieben. interlis-db ersetzt das Ziel bewusst erst nach vollständigem Erfolg. [DistributionInteropTest](../../interlis-db/src/dbInteropTest/java/guru/interlis/db/DistributionInteropTest.java) sichert beide Beobachtungen mit vorbelegten Dateien.
- Logtexte und Diagnoselisten sind kürzer als beim Original. Die Prüfung verwendet Speicher im JVM-Prozess. Offene Prüfungen führen zum Fehler. Beim Transfer mit den kompatiblen Startern bleibt ein fehlender Modellkontext für uneingeschränkte CLASS- und ATTRIBUTE-Werte als Warnung sichtbar. `--validate` bleibt strikt. Für Updates wird die Lieferung geprüft. Die SQL-Prüfungen des Endbestands ersetzen keine vollständige fachliche Prüfung zurückbehaltener Baskets.
- Lokale Modellauflösung, keine Online-Repositories oder ilidata-Verweise. Keine Freigabe für Schemaergänzung durch den kompatiblen Starter, ITF oder GML.
