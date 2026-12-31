# AD · Bestehende Aufträge mit ili2db 5.5.2

## Ergebnis für GeoPackage und PostGIS

Die [Statusliste](profiles.csv) enthält die [72 Gegenproben nach V](../parity-after-v/probes.csv), die PostgreSQL-Erweiterungen aus Y und sieben Betriebsprofile pro Starter. Ein Eintrag gilt für die geprüfte Auftragsfolge mit den angegebenen Eingaben. Insgesamt sind 81 von 87 Einträgen austauschbar. Die Reihen aus I und S sind eigenständige Vergleiche.

| Starter | Austauschbar von 36 | Bewusst abweichend | Referenzfehler |
|---|---:|---:|---:|
| ili2gpkg | 33 | 1 | 2 |
| ili2pg | 33 | 0 | 3 |

Alle zehn positiven Kontrollen bleiben erhalten. Von den 57 auf dem Stand von V gescheiterten Aufträgen sind 56 austauschbar. Bei **label** auf GeoPackage lässt das Original zweimal den Wert von `attr1b` weg. interlis-db erhält `Test2` und `Test2.Test2a`. Die Prüfung verlangt beide Werte und vergleicht den restlichen Inhalt ohne weitere Ausnahmen. Auf PostgreSQL bricht derselbe Referenzimport mit einem unbelegten SQL-Parameter ab.

Bei **expand** scheitern beide Originale bei der Domänenauflösung für ExpandStruct24. Bei **custom** finden beide ohne Modellangabe InternationalCodes_V1 nicht. Der getrennt geprüfte Aufruf **customexplicit** mit Modellangabe funktioniert. Die fünf Referenzfehler sind nur bei der erwarteten Fehlerursache zulässig.

## Nachweis

[ProbeExchangeTest](../../../interlis-db/src/dbInteropTest/java/guru/interlis/db/ProbeExchangeTest.java) legt die Originalschemata frisch an. Nach dem Import lesen beide Starter denselben Bestand. Zusätzlich werden die unabhängig geschriebenen Bestände inklusive der gelieferten IDs verglichen. Bei Schemaergänzung und kombinierter Anlage werden die SQL-Werte direkt geprüft. Die Tests zu W bis AB prüfen die weiteren Wechselrichtungen. [ScriptExchangeTest](../../../interlis-db/src/dbInteropTest/java/guru/interlis/db/ScriptExchangeTest.java) ergänzt die [Betriebsaufträge und Prüfregeln](../testing.md#etappe-ad).

Der Lauf bestand 66 JVM-Tests, 1 042 Datenbanktests und 707 reguläre Wechseltests. `SchemaReplayTest` ist im allgemeinen Lauf deaktiviert und wird anschliessend für jede Matrix separat gestartet. Die vier Betriebsprofile umfassen jeweils 46 Aufrufe, darunter sechs Volumenaufträge. Alle 348 [Schemafälle](../parity-i/schema.csv) und die [Katalogunterschiede](../parity-i/differences.csv) stimmen bytegenau mit der in AC korrigierten Messung überein. Aus 1 456 Versuchen resultieren dieselben 364 Zeilen wie in [S](../parity-s/transfer.csv). Bei aktiver Prüfung und erfolgreichem Referenzimport bleiben 297 der 306 Varianten in beiden Richtungen gleichwertig. Die [neun Ausnahmen](../parity-s/README.md) bleiben bestehen.

Bei der vollständigen Prüfung fiel auch eine Regression aus X auf. Beim Hinzufügen eines Modells verwendete interlis-db den gefalteten Katalogschlüssel `t_id` als Namen der ID-Spalte in neuen DuckDB-Tabellen. Die Anlage verwendet nun wieder `T_Id`. Der Vergleich der Tabellen-DDL bleibt unverändert streng. Eigene Schreibweisen wie `T_ID` und `t_id` werden in SETTINGS gespeichert und beim Ergänzen übernommen.

## Distributionsgrenze

Die lokale Messung verwendet JDK 25 und die Quellstände interlis-compiler `8cc5062e`, interlis-transfer `a22c920` und interlis-validator `4f96ec4`. Die [Prüfsummen](archives.sha256) beziehen sich auf diesen Satz von ZIP-Dateien.

**Die Freigabe mit veröffentlichten SDKs ist offen.** Beim separaten Aufruf mit `--published-sdks` scheitert `compileJava` auch nach erneuter Auflösung der Snapshots. Unter anderem fehlen `TransferPlanner.planWithProjections`, die XTF-Leser für gebundene Modelle und `DatasetValidationSession.readEvents`. Sobald die deklarierten SDK-Artefakte diese Schnittstellen bereitstellen, muss der vollständige [Aufruf](../testing.md#etappe-u) mit `--published-sdks` in einem neuen Verzeichnis erfolgreich durchlaufen.
