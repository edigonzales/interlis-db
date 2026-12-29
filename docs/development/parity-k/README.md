# Etappe K · Bestehende Daten sicher verändern

Für INTERLIS 2.3 und 2.4 laufen die installierten Distributionen von ili2gpkg und ili2pg 5.5.2 und die gleichnamigen Starter von interlis-db gegen temporäre GeoPackages und PostGIS in Testcontainers. Jeder Versuch beginnt auf einem eigenen Ziel. Die folgenden Aufrufe sind Ausschnitte aus den Tests und nur für isolierte Datenbanken bestimmt.

## Wechsel zwischen den Werkzeugen

[MutationDistributionInteropTest](../../../interlis-db/src/dbInteropTest/java/guru/interlis/db/MutationDistributionInteropTest.java) legt den Bestand pro Datenbank und Sprachversion einmal mit dem Original und einmal mit dem Ersatz an. Nach einem Schreibvorgang liest das jeweils andere Werkzeug die Daten als XTF. Die beiden Werkzeuge tauschen auch die Schreibrolle. Modell, Einstellungen und Zuordnungen der Klassen und Attribute werden direkt in SQL verglichen.

Das Modell Lifecycle enthält je Basket ein Objekt Asset mit Verweis RefAsset auf ein Target sowie eine eingebettete Note. Der Test verknüpft die drei Fachtabellen mit dem Basket, prüft TIDs und Werte und vergleicht im Export die REF mit der TID des Ziels. Der Datensatz main beginnt mit den Baskets live und keep. Der zweite Datensatz control dient als unabhängige Kontrolle. Die Anlage verwendet `--noSmartMapping --sqlEnableNull --createBasketCol --createTidCol --createImportTabs`. Bei gewöhnlichen Kennungen sind `--importTid --importBid` gesetzt, soweit unten nichts anderes steht.

| Schritt | Erwarteter Bestand | Importläufe | Basketstatistiken mit je zwei Objekten |
|---|---|---:|---:|
| `--import --doSchemaImport --dataset main both.xtf` | live und keep mit ihren eigenen Zielen | 1 | 2 |
| `--import --doSchemaImport --deleteData=false --dataset control control.xtf` | control zusätzlich im vorhandenen Schema | 2 | 3 |
| `--update --models Lifecycle --dataset main --topics Lifecycle.Data --baskets live-basket changed.xtf` | Nur live ändert seinen Wert. Alle bisherigen IDs bleiben erhalten. | 3 | 4 |
| `--update --dataset main --baskets missing both.xtf` | Unveränderte Fachdaten | 4 | 4 |
| `--replace --dataset main --baskets live-basket --topics Lifecycle.Data both.xtf` | Gleiche Datensatz-ID, neue Basket- und Objekt-IDs. keep entfällt, control bleibt. | 5 | 2 |
| `--delete --dataset main` | Nur control bleibt. Die Modelle ergeben sich aus den gespeicherten Topics. | 5 | 1 |
| `--schemaimport --deleteData Lifecycle.ili` | Unveränderter Bestand | 5 | 1 |
| `--import --deleteData --dataset control next.xtf` | Beide Programme melden den belegten Namen vor dem Löschen mit Status 1. | 5 | 1 |
| `--import --deleteData --models Lifecycle --dataset next next.xtf` | Nur next bleibt. Die bisherigen Protokolle bleiben auch für entfernte Baskets erhalten. | 6 | 2 |
| `--import --dataset again control.xtf` | next und again mit fortlaufender Schlüsselvergabe | 7 | 3 |

Ein anschliessendes `--update --dataset again --importBid extra.xtf` erhält die gespeicherten TIDs und fügt ein neues Target ohne gespeicherte TID ein. Für wiederholte Änderungen mit gewöhnlichen IDs empfiehlt sich deshalb durchgehend `--importTid`. Mit konkreten UUID-OIDs für Objekt und Basket prüfen separate Läufe beide Richtungen ohne diese beiden Importoptionen.

## Bewusste Grenzen

Die folgenden Gegenproben verwenden getrennte Datenbanken. Bei den Schutzabbrüchen liefert interlis-db Status 1 und erhält den vorherigen Bestand für Folgejobs.

| Aufruf | Beobachtung mit ili2db 5.5.2 | Entscheidung für interlis-db |
|---|---|---|
| `--delete --dataset old --baskets missing` | Das Original löscht den gesamten Datensatz trotz Filter. | Filter bei Delete ablehnen, damit der Aufrufer keine Teillöschung annimmt. |
| `--replace --dataset old --topics Lifecycle.Missing next.xtf` | Die alte Lieferung geht ohne Ersatz verloren. | Mindestens einen ausgewählten Basket verlangen. Ein ausdrücklich gelieferter leerer Basket ist zulässig. |
| `--import --deleteData --dataset new --baskets missing next.xtf` | Das Original leert den Bestand auch ohne Treffer. | Ohne ausgewählten Basket die gesamte Transaktion zurückrollen. Bei Treffern gilt die Löschung weiterhin schemaweit. |
| `--update --dataset old live.xtf` mit gewöhnlicher BID ohne `--importBid` | Der bisherige Basket verliert die Datensatzzuordnung. | Eine stabile Basket-OID oder `--importBid` verlangen, damit Folgejobs dieselben Baskets finden. |
| `--import --deleteData --models DbWarehouse23 --dataset next DbWarehouse23.xtf` im Schema mit DbWorkshop23 | Die Workshop-Zeile bleibt bestehen, ihr Basket geht verloren. | Alle gespeicherten Modelle der Klassen und Baskets verlangen. Sonst würde ein Folgeexport die verwaiste Zeile übergehen. |

Die Löschoption ist nur für Import und Schemaimport direkt auf der Kommandozeile der GeoPackage- und PostGIS-Starter freigegeben. Eine INI darf die Löschung nicht implizit einschalten. `--doSchemaImport` verwendet eine vorhandene Abbildung, erweitert sie aber nicht um weitere Modelle. Ein leerer PostgreSQL-Namensraum ist ein zulässiges Ziel. Bei Namenskollisionen bleiben fremde Tabellen unberührt.

## Fehler und Wiederholung

[MutationSafetyTest](../../../interlis-db/src/dbTest/java/guru/interlis/db/MutationSafetyTest.java) vergleicht Fachzeilen, Baskets, Datensätze, Importtabellen, Einstellungen und eine unabhängige SQL-Tabelle vor und nach einem späten XML-Fehler in der zweiten Datei, einem fehlerhaften Nachskript und einem Abbruch während des Nachskripts. Die Gegenprobe führt den Import mit korrigiertem Skript erneut aus. Weitere Fälle prüfen konkurrierende Schreibzugriffe unter PostgreSQL, unvollständige Modellauswahl, eine leere Datensatzhülle und wiederholtes Leeren ohne Basketspalte.

Bei gemeinsamer Ablage von Klassen und Strukturen identifiziert der Typdiskriminator die Objektzeilen. Der Test für INTERLIS 2.3 ersetzt die Struktur zweimal und prüft jedes Mal die unveränderte Objekt-ID. Beim zusätzlichen GeoPackage-Versuch mit `Inheritance/StructAttr1a.xtf` und `--update --dataset d --importTid --importBid` nach gleichartigem Import endet das Original in `TransferFromXtf.getStructs_Helper` mit einem `StackOverflowError`. interlis-db erhält die vier Objekt-IDs und kann anschliessend exportieren. Für ein Update mit dem Original ist dieser Sonderfall weiterhin ungeeignet.

## Wiederholen

JDK 25, Docker und die lokalen SDKs gemäss [Testanleitung](../testing.md) verwenden.

```sh
./gradlew --include-build ../interlis-validator --include-build ../interlis-transfer \
  :interlis-db:check :interlis-db:dbTest --tests '*Mutation*Test' --tests '*CompatibilityStorageTest'
./gradlew --include-build ../interlis-validator --include-build ../interlis-transfer \
  :interlis-db:dbInteropTest --tests '*MutationDistributionInteropTest' \
  --tests '*DatasetMutationInteropTest' --tests '*MultiFileMutationInteropTest' --tests '*SmartMutationInteropTest'
```

## Abschlussreview

OpenCode 2.6.7 mit DeepSeek Flash über die DeepSeek-API fand einen Fehler bei der Erkennung eines vorhandenen, aber leeren PostgreSQL-Namensraums. Der Katalog prüft jetzt auf die Settings-Tabelle. Nur der Namensraum darf bei der Installation schon bestehen. Eine Gegenprobe erzwingt eine Kollision mit einer vorhandenen Fachtabelle und prüft, dass ihr Inhalt und der übrige Katalog unverändert bleiben.

Die Vermutungen zu belegten Datensatznamen und neuen TIDs wurden direkt gegen 5.5.2 geprüft. Die beiden Fälle sind Teil des Werkzeugwechsels. Zwei weitere Hinweise bestätigten sich bei der Nachprüfung mit den vollständigen Methoden nicht. Die SQL-Verknüpfung zur Erkennung von BID/TID-Kollisionen trifft bei NULL-TIDs nicht zu. Der Regressionstest verwendet zwei Strukturzeilen ohne TID. Vor dem Löschen eines Datensatzes prüft `clearDataset` jedes gespeicherte Topic gegen die ausgewählten Modelle. Der Test mit zwei Modellen verlangt die entsprechende Fehlermeldung und kontrolliert danach die ursprünglichen IDs beider Baskets und Objekte.
