# V · DuckDB mit ili2duckdb 5.5.2

Die [48 Kombinationen aus N](../parity-n/README.md) bleiben Teil des Vergleichs. Hinzu kommen die unten aufgeführten Aufträge. Sie wechseln das Installationsverzeichnis bei unverändertem Starterpfad. Für jeden positiven Auftrag erzeugt einmal das Original und einmal der Ersatz das Schema. Das andere Werkzeug schreibt, der Erzeuger liest zurück. Die Prozesse verwenden Java 25, DuckDB JDBC 1.5.2.1 und die vorinstallierte Erweiterung spatial für DuckDB 1.5.2. Jede Datei liegt in einem eigenen Testverzeichnis.

**Die Freigabe bleibt auf XY mit `--strokeArcs` begrenzt.** Bei `--createFk` hinterlegen beide Werkzeuge lediglich die Einstellung. Die Datenbank erzwingt keinen Fremdschlüssel. `--skipReferenceErrors` hebt die Prüfung fehlender oder mehrdeutiger SQL-Ziele im Ersatz nicht auf. Für `--disableBoundaryRecoding` gibt es bei diesen XTF-Aufträgen keine zusätzliche Umkodierung.

## Geprüfte Aufträge

| Auftrag | Nachweis |
|---|---|
| Places und Simple23 | Zu einem befüllten Schema kommt ein unabhängiges Modell hinzu. Getrennter Schemaimport und `--import --doSchemaImport` werden jeweils auf demselben Ausgangsstand geprüft. Objekt- und Basket-ID, TID, BID, Name und XY des vorhandenen Orts bleiben erhalten. Der Rückexport enthält das neue Objekt o1 mit dem Wert gugus. |
| Enum23b | `--disableNameOptimization --maxNameLength 20` mit Textspalten und Enum-Tabellen. Der Join von `en3btesta_classa1` mit `enum23b_enum1b` und der Rückexport liefern den erweiterten Code `Test2.Test2a`. |
| AssocNtoN_Extended | Basistopic und erweitertes Topic enthalten je eine Verknüpfung. Beide Paare werden über die gespeicherten IDs und Basket-Zuordnungen geprüft. Der Rückexport enthält die Links im jeweiligen Topic. |
| CrsCoord23 | Drei XY-Spalten für EPSG 21781, 2056 und 4326 mit R-Tree-Indizes. Zwei Objekte enthalten Punkte und Linien, ein drittes hat keine Geometrie. Geprüft werden Metadaten, SQL-Werte und die Reihenfolge aller exportierten Koordinaten je TID. |
| Places mit INI und SQL | Die Metakonfiguration aktiviert TID und Basket. Vor- und Nachskript ändern unterschiedliche Zeilen. Ein fehlerhaftes Nachskript rollt auch das Vorskript zurück. Geprüft werden Log, beide Änderungen, Export, anschliessender Gesamtimport mit `--deleteData` und erneuter Rückexport. |

Die [Tests für Ergänzung, CRS und Betrieb](../../../interlis-db/src/dbInteropTest/java/guru/interlis/db/DuckDbExchangeDistributionInteropTest.java) und die [Abbildungstests](../../../interlis-db/src/dbInteropTest/java/guru/interlis/db/DuckDbMappingDistributionInteropTest.java) prüfen auch Schreibversuche bei belegter Datei, Fehler und Wiederholung. Der [Katalogvergleich](../../../interlis-db/src/dbInteropTest/java/guru/interlis/db/DuckDbCatalogSnapshot.java) verwendet die in N dokumentierten Regeln für Primärschlüssel, Indizes und Installationspfade. Bei verkürzten Indexnamen erfolgt dieselbe Prüfung der zwei zulässigen Schlüsselreihenfolgen. Bei Ergänzungen reserviert der Ersatz bestehende Indexnamen. Der Speichertest prüft die Kollision mit 100 belegten Namen und die Längengrenze von 19 Zeichen. Die Referenz speichert zusätzlich `ch.ehi.ili2db.metaConfigFileName=meta.ini`. Der Ersatz speichert die wirksamen Einstellungen ohne diesen lokalen Dateinamen. Der Test prüft diese Abweichung einzeln.

## Grenzen

* Der gemeinsame Schemaabgleich akzeptiert neue Modellquellen, die vorhandene Tabellen und Bindungen unverändert lassen. Widersprüchliche explizite Optionen und geänderte Modelltexte werden abgewiesen. Das Original meldet beim Ergänzen mitunter die vorhandene Sequenz trotz erfolgreichem Abschluss. Der Ersatz prüft die Sequenz im ausgewählten Schema ohne Vergabe einer ID. Lücken nach einem Rollback sind zulässig.
* `--deleteData` beim Import ersetzt den gesamten Datenbestand der vollständigen Modellauswahl. Vor Einsatz eine Sicherung anlegen. `--importBatchSize` ist auf flache Klassen ohne abhängige Schreibvorgänge beschränkt. Die Proben mit Batch- und Fetch-Grösse 2 belegen die Kompatibilität der Aufrufe. Eine bestimmte Beschleunigung ist nicht zugesagt.
* Beim Referenzauftrag Array23 legt das Original `auto.farben` als VARCHAR an und schreibt `[Rot, Blau]`. Der eigene Export endet mit Exitcode 1, weil der Treiber einen String statt eines JDBC-Arrays liefert. Der Ersatz lehnt die Anlage ab und bewahrt beim abgelehnten Export die vorhandene Zieldatei. SQL-Arrays bleiben ausgeschlossen. Für XYZ gilt weiterhin der in N nachgewiesene Z-Verlust beim Original.
* Das [Optionsinventar](../../usage/ili2duckdb-5.5.2.md) unterscheidet Prozessbelege, Parserabdeckung und ausgeschlossene Optionen. Die Freigabe umfasst weder beliebige Kombinationen noch die gesamte GeoPackage- und PostGIS-Matrix. Insbesondere sind NLS, der Wechsel zwischen CRS-Modellen und ZIP-Anhänge in diesem Profil offen.

Die [Testanleitung](../testing.md#etappe-v) beschreibt die Wiederholung.
