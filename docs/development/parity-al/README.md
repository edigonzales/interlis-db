# AL · Austausch bestehender ili2db-Aufträge

Der [Fallbericht](after-ae.csv) ordnet je Starter alle 24 Abbildungen und 29 CLI-Aufträge aus der [Ausgangsmessung](../parity-after-ae/README.md) genau einmal ein. Die Spalten nennen die von bestandenen Prozesstests belegten Schritte. Anlage und Schreiben können bei reinen Leseaufträgen die Vorbereitung durch das Original sein. Beim Rückwechsel liest die erste Installation den Bestand nach dem Werkzeugwechsel. Ein reiner Leseauftrag verändert die Datenbank nicht. Die Fallnummer verweist auf die unveränderten [Abbildungsoptionen](../parity-after-ae/mapping.csv) und [Aufrufargumente](../parity-after-ae/cli.csv). Die Tests prüfen auch Gegenbeispiele und Varianten ausserhalb dieser Liste.

| Starter | Positiv geprüft | Erwartete Ablehnung beider | Gesperrt | Bewusst strenger |
|---|---:|---:|---:|---:|
| ili2gpkg | 44 | 3 | 5 | 1 |
| ili2pg | 44 | 3 | 5 | 1 |

* **read11, readBare und m2** sind Negativkontrollen. Ein widersprüchliches oder fehlendes Modell beim Export und die kleingeschriebene Autorität bei Geometrie scheitern bei beiden. Der positive Koordinatenfall prüft mit EPSG den SRID 2056 und den Rückexport.
* **m3, m5 und m8** bleiben auch für die reine Anlage offen. Das Original legt das Schema an. interlis-db lehnt die Kombination mit ITF-Codes bereits dabei ab. Beide Importe scheitern auf dem Originalbestand. Bei **m9** gelingt die Anlage beidseitig, der Import scheitert. Eine reine Anlage ist kein Nachweis für den Gesamtauftrag.
* **m7** bleibt mit einem mehrwertigen Array als Text gesperrt. Auf GeoPackage verliert das Original einen Wert, auf PostGIS scheitert der Import. Der Ersatz lehnt die Lieferung ab. Für eine verlustfreie Ablage ist ein anderes, geprüftes Mapping nötig.
* **read7** bleibt bewusst strenger. Wenn ein vorrangiger Datasetfilter den Basketfilter übergeht, liefert ili2db zusätzliche Daten. Der Ersatz erhält die bisherige Datei und bricht ab. Nur bei ausdrücklich gewünschtem Gesamtexport den engeren Filter entfernen.

## Arbeitsabläufe und Rückweg

[WorkflowExchangeTest](../../../interlis-db/src/dbInteropTest/java/guru/interlis/db/WorkflowExchangeTest.java) führt diese drei synthetischen Aufträge sowohl mit ili2gpkg als auch mit ili2pg in beiden Werkzeugreihenfolgen am gleichen Installationspfad aus. Anonymisierte Produktionsskripte lagen für diesen Lauf nicht vor.

| Auftrag | Prüfpunkt und Grenze | Rückweg |
|---|---|---|
| Simple23 mit Dataset first anlegen und befüllen, Enum23b ergänzen und Dataset second laden | Dieselbe SQL-Abfrage vor und nach der Ergänzung liefert Objekt-ID, Basket-ID und Fachwert unverändert. Additive Erweiterung, keine Änderung bestehender Attribute. | Erste Installation liest beide Modelle. Soll die Ergänzung selbst entfallen, die Sicherung vor der Anlage wiederherstellen. |
| ExtRef23 mit base und dependent laden, erst das Ziel ergänzen, dann den abhängigen Datensatz ändern | SQL prüft das konkrete externe UUID-Ziel und beide technischen Identitäten nach jedem Update. Zwei einzelne Transaktionen. | Erste Installation exportiert den neuen Stand samt REF. Für die Rücknahme beider Updates ist eine gemeinsame Sicherung vor dem ersten Update nötig. |
| Simple23 per INI anlegen, job.zip mit Text- und XTF-Protokoll zunächst ungültig, dann korrigiert einlesen | Gleiche Argumente für die Wiederholung. Nach Validierungsfehler und zusätzlichem spätem SQL-Fehler im Ersatz bleiben Tabellen und Katalog erhalten. Eine XTF ohne Beilagen. | Korrigiertes ZIP erneut einlesen und mit der ersten Installation BID, TID und Text prüfen. |

Für gesperrte Profile gibt es keine Freigabe zum Schreiben. Die bisherige Installation, die Originaleingaben und eine Sicherung des Bestands aufbewahren. Der Rückwechsel des Starters macht bereits abgeschlossene Transaktionen nicht rückgängig.

## Reproduktion

```sh
python3 tools/qualify_ili2db.py --published-sdks ../ili2db "$(mktemp -d)/qualification" --workers 4
```

JDK 25, ili2db 5.5.2 aus `4607cc3a1171ed8a885ed83076c197a12559b41f`, interlis-db 0.4.0-SNAPSHOT. Veröffentlichte SDKs gemäss [Gradle](../../../gradle.properties) mit Compiler und Validator 0.2.0-SNAPSHOT und Transfer 0.3.0-SNAPSHOT. Die [SHA-256-Prüfsummen](archives.sha256) bezeichnen die konkreten sechs Archive. Die enthaltenen [SDK-JARs](sdks.sha256) sind separat ausgewiesen, da Snapshot-Versionen veränderlich sind.

Am 31. Dezember 2026 bestanden [71 JVM-, 1 043 Datenbank- und 737 Wechseltests](suites.csv). Der im regulären Durchlauf ausgelassene `SchemaReplayTest` lief danach separat für beide Matrizen. Die Ergebnisdateien der [348 Schemafälle](../parity-i/schema.csv), die [Katalogdifferenzen](../parity-i/differences.csv) und die [364 Transfervarianten](../parity-s/transfer.csv) stimmen bytegenau mit ihren Referenzständen überein. Alle 1 456 Transferversuche wurden ausgeführt. Dieselben 297 Varianten mit aktiver Prüfung bleiben gleichwertig. Die [neun bekannten Ausschlüsse](../parity-s/README.md) gelten weiter.

Die [87 Betriebsprofile](../parity-ad/profiles.csv) blieben unverändert. 40 von 43 auf GeoPackage und 41 von 44 auf PostGIS sind austauschbar. Alle vier Volumenprotokolle enthalten jeweils sechs erfolgreiche Lastläufe. Die [104 Optionsnachweise für DuckDB](../parity-ae/duckdb.csv) blieben ebenfalls unverändert.
