# Kompatible Starter für ili2gpkg und ili2pg 5.5.2

**Für die unten beschriebenen XTF-Jobs kann die entpackte Distribution ausgetauscht werden.** Die zwei ZIPs enthalten interlis-db und nennen die Implementierung bei `--version`. Die Namen der Archive und der ausführbaren JARs entsprechen der Referenz. Der Versionsbestandteil 5.5.2 bezeichnet das Aufrufprofil. Die [Optionsmatrix](ili2db-5.5.2.md) bleibt die Arbeitsliste für die übrigen Fälle.

## Bauen und starten

JDK 25 und die lokalen Versionen der beiden SDKs verwenden, bis die Änderungen in deren Snapshots verfügbar sind. Die drei Repositories liegen hier nebeneinander. Zum Ausführen genügt Java 25. Die Bibliotheken bleiben im Unterverzeichnis `libs` neben dem Starter.

```sh
./gradlew --include-build ../interlis-transfer --include-build ../interlis-validator \
  :interlis-db:ili2gpkgZip :interlis-db:ili2pgZip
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
| Quellen | Letztes Modell der ILI-Datei, XTF-Header oder explizit `--models 'A;B'`. Bei der Anlage lokale ILI-Dateien und Importabhängigkeiten über `--modeldir`, Dateiname je Modell `Name.ili`. `%XTF_DIR` bezeichnet den Eingabeordner. Bei Bestand ist das gespeicherte Modell verbindlich (`%ILI_FROM_DB`). |
| Auswahl | Eine Dateiliste als einzelnes Argument `'a.xtf;b.xtf'`. Export und Prüfung über Modelle, `--dataset`, `--baskets 'a;b'` oder `--topics 'M.T;M.U'`. Bei fehlenden Modellnamen liefern die ausgewählten Topics die Modellwurzeln. |
| IDs | Ohne Importoption bleiben gewöhnliche TID und BID in den optionalen Spalten leer. Ohne `--exportTid` werden SQL-IDs ausgegeben. Mit `--exportTid` müssen die IDs gespeichert sein. Konkrete OIDs bleiben verbindlich. Updates benötigen Datensatz, TID und BID. |
| Validierung | Standardmässig prüft der Dataset-Validator mit JTS alle Lieferdateien gemeinsam. `--disableValidation` lässt XML-, Sequenz- und Speicherprüfungen aktiv. `--disableRounding` steuert unabhängig davon die Rundung beim Import. `--validate` prüft die DB-Ereignisse ohne Ausgabe und ohne Schreibzugriff. |
| Prozess | `--help`, `--version`, Abschluss und Fehler auf stderr. `--log` schreibt die Abschlussmeldung oder den Ausführungsfehler. Erfolgsstatus 0, Fehler 1, Abbruch 130. Explizites `=false` deaktiviert einen Schalter. |

## Grenzen und offene Differenzen

- Der Prozessvergleich deckt Assoc1 und Rounding24 ab. Weitere Modelle, Einstellungen und Kombinationen brauchen eigene Nachweise. Unbekannte Optionen, wiederholte Schalter und nicht unterstützte Kombinationen werden vor der Mutation abgewiesen. Die native CLI behält ihre eigenen Defaults und ihre bisherigen Unterbefehle.
- Keine GUI bei leerem Aufruf. Bei einem fehlgeschlagenen kombinierten Import veröffentlicht interlis-db kein GeoPackage. Die Referenz kann einen leeren Container hinterlassen. Bei einem fehlgeschlagenen Export mit `--exportTid` hat 5.5.2 in beiden Datenbanken eine bestehende XTF-Datei überschrieben. interlis-db ersetzt das Ziel bewusst erst nach vollständigem Erfolg. [DistributionInteropTest](../../interlis-db/src/dbInteropTest/java/guru/interlis/db/DistributionInteropTest.java) sichert beide Beobachtungen mit vorbelegten Dateien.
- Logtexte und Diagnoselisten sind kürzer als beim Original. Die Prüfung verwendet Speicher im JVM-Prozess. Offene Prüfungen führen zum Fehler. Für Updates wird die Lieferung geprüft. Die SQL-Prüfungen des Endbestands ersetzen keine vollständige fachliche Prüfung zurückbehaltener Baskets.
- Lokale Modellauflösung, keine Online-Repositories oder MetaConfig. Keine Freigabe für Schemaergänzung durch den kompatiblen Starter, `--replace`, `--delete`, ITF oder GML. Die beiden CLI-Profile und ihre Einschränkungen getrennt beurteilen.
