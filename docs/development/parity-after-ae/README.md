# Gegenproben nach AE

[Priorisierter Plan](../feature-parity-plan.md) · [Schema und Bestände](mapping.csv) · [CLI und INI](cli.csv) · [SHA-256 der ZIPs](archives.sha256)

**Stand a623487, 31. Dezember 2026.** Die Auswahl prüft gezielt Kombinationen, bei denen der Code eine Einschränkung erkennen lässt. Sie misst keine Erfolgsquote für produktive Jobs. Jede Kombination mit einem Starter zählt einmal, unabhängig von der Zahl der ausgeführten Schritte.

| Auswahl je Anbieter | Kontrollen ohne gefundenen Unterschied | Referenzauftrag erfolgreich, Ersatz scheitert | Abbruch beim Original | Verlust beim Original |
|---|---:|---:|---:|---:|
| 24 Abbildungen auf GeoPackage | 10 | 8 | 5 | 1 |
| 24 Abbildungen auf PostGIS | 10 | 8 | 6 | 0 |
| 29 CLI-Varianten auf GeoPackage | 3 | 24 | 2 | 0 |
| 29 CLI-Varianten auf PostGIS | 3 | 24 | 2 | 0 |
| **Gesamt** | **26** | **64** | **15** | **1** |

Die 64 Unterschiede umfassen auch strengere Prüfungen. Die Spalte Etappe nennt die zuständige Arbeit. AL übernimmt die Kontrollen und die übrigen Referenzabbrüche in die Gesamtreihe. Diese Stichprobe ist unabhängig von den 72 Fällen aus AD.

## Umgebung und Wiederholung

Auf einer sauberen Kopie des Commits mit Temurin 25.0.5 und den veröffentlichten SDKs aus [gradle.properties](../../../gradle.properties) liefen folgende Befehle ohne lokale Build-Ersetzungen. Die Snapshots können sich ändern. Die Archivprüfsummen bezeichnen die untersuchten Builds.

```sh
./gradlew --refresh-dependencies :interlis-db:compileJava
./gradlew :interlis-db:check :interlis-db:ili2gpkgZip :interlis-db:ili2pgZip :interlis-db:ili2duckdbZip
./gradlew -PduckdbSpatial=true :interlis-db:dbInteropTest \
  --tests '*ScriptExchangeTest' --tests '*PhysicalOrderTest' --tests '*CoordinateExchangeTest' \
  --tests '*DuckDbOptionsDistributionInteropTest.namesAndScripts' \
  --tests '*DuckDbOptionsDistributionInteropTest.extendCustomKey'
```

66 JVM-Tests und neun Wechseltests bestanden ohne Auslassung. Die bereits heruntergeladenen Original-ZIPs wurden wiederverwendet. Der vollständige Lauf mit `--published-sdks` steht noch aus.

Die beiden CSVs stammen aus zusätzlichen temporären Prozessproben auf Basis von [DistributionJob](../../../interlis-db/src/dbInteropTest/java/guru/interlis/db/DistributionJob.java). Die obigen JUnit-Aufrufe erzeugen sie nicht. Zum Nachstellen die Eingaben aus dem ili2db-Commit `4607cc3a1171ed8a885ed83076c197a12559b41f` verwenden. Die Pfade in den CSVs sind relativ zum entpackten Archiv.

```sh
work=$(mktemp -d)
git -C ../ili2db archive 4607cc3a1171ed8a885ed83076c197a12559b41f test/data | tar -xf - -C "$work"
```

Original und Ersatz separat entpacken. Je Aufruf `java -jar <Installation>/<Starter>-5.5.2.jar --modeldir '<Suchpfad>' <Verbindung>` vor die Argumente der CSV setzen. GeoPackage verwendet je Ziel eine neue Datei mit `--dbfile`. Für PostGIS erzeugt Testcontainers die Instanz. Je Ziel ein eigenes Schema mit `--dbschema` und denselben Verbindungsparametern benutzen. Alle Versuche verwenden lokale Quellen. In den Tabellen steht 0 für einen erfolgreichen Prozess, 1 für einen fehlgeschlagenen Versuch und ein Strich für einen entfallenen Schritt oder Vergleich.

## Schema und Bestände

Für [mapping.csv](mapping.csv) besteht der Suchpfad aus dem absoluten Modellverzeichnis gefolgt von `;%ILI_FROM_DB`. Pro Zeile drei getrennte Ziele verwenden.

1. Das Original legt an und importiert. Beide Programme exportieren anschliessend diesen Bestand (`ExportRef`, `ExportDB`). `LeserVergleich` vergleicht die Ausgaben.
2. Der Ersatz legt selbst an (`AnlageDB`). Diese Probe vergleicht den Prozessstatus. Eine erfolgreiche Anlage allein belegt keine Kataloggleichheit.
3. Das Original legt nochmals an. Der Ersatz importiert (`ImportDB`). Das Original exportiert diesen Bestand (`Rueckexport`). `ImportVergleich` vergleicht die beiden Exporte des Originals aus 1 und 3.

Für beide Vergleiche dient [document](../../../tools/compare_xtf.py) ohne Umnummerierung. Auch zwei gleiche Exporte können gegenüber der Eingabe Werte verlieren. Deshalb ist der Eingabevergleich Teil der Abnahme im Plan.

* **m10, m20, m22, m24** scheitern beim Ersatz in allen drei Schritten Anlage, Import und Export. **m20** grenzt den Fehler mit Smart2 auf das Zusammenspiel von Typdiskriminator und Pflichtprüfungen ein. m17 und m19 funktionieren einzeln, m21 funktioniert mit Typbedingung ohne expliziten Diskriminator. m22 belegt den Fehler im umfassenderen Smart1-Profil. Das Original liefert im XTF sowohl den direkten Verweis `a2` als auch `strA2 → StructA2 → refa2` auf das Objekt mit TID `a2`.
* **m1 und m13** trennen Importstatistik und Basketspalte. Bei m13 auf GeoPackage erzeugt das Original `T_ILI2DB_IMPORT`, `T_ILI2DB_IMPORT_BASKET` und einen Basket mit Objektzahl 1. `classa1` hat nur `T_Id` und `attr1`. Der Ersatz kann exportieren. Anlage und Import scheitern.
* **m12 und m14** isolieren `--t_id_Name objectid`. Beide Werkzeuge lesen den Bestand, der Ersatz kann ihn beschreiben. Nur die eigene Anlage scheitert.
* **m7** zeigt ein Rückwechselrisiko für Array24 mit `--sqlColsAsText`. Bei TID 13 enthält die Eingabe Rot und Blau. ili2gpkg schreibt im Rückexport nur Rot. Der Ersatz meldet beim Lesen ungültiges Array-JSON. ili2pg scheitert bereits beim Import an der Array-Spalte. Nach einem erfolgreichen Ersatzimport scheitert der Originalexport auf beiden Anbietern.
* **m2, m3, m5, m8, m9** scheitern schon im Original an `epsg/2056`, der Enum-Baumtyp-Konvertierung, fehlenden Lookup-Tabellen oder einer fehlenden Spalte. Ein funktionierender Teilaufruf wie die Schemaanlage ist gesondert zu beurteilen.

## Bestehende Skripte

Für [cli.csv](cli.csv) die Dateien Simple23.ili und Simple23a.xtf aus `test/data/Simple` ins Arbeitsverzeichnis kopieren. Der Suchpfad lautet `.;%ILI_FROM_DB`. Die zweite Angabe von `--modeldir` in read10 ist beabsichtigt. Mit dem Original die folgenden Argumentfolgen auf demselben Ziel ausführen.

```text
--schemaimport --createTidCol --createBasketCol --models Simple23 Simple23.ili
--import --importTid --importBid --dataset main Simple23a.xtf
--exportMetaConfig --models Simple23 --metaConfig saved.ini
```

Für read und validate diesen Bestand mit beiden Startern verwenden. Für schema je ein leeres Ziel nehmen. Für write vor jedem Aufruf nur die erste Zeile mit dem Original ausführen. `simple.zip` enthält ausschliesslich Simple23a.xtf im Wurzelverzeichnis. Nach jedem erfolgreichen Import wurde in SQL `classa1.attr1 = 'gugus'` für `t_ili_tid = 'o1'` geprüft. OK beim Export bedeutet, dass die Ausgabe den Wert gugus, BID b1 und TID o1 enthielt. Die beiden Fälle read11 und readBare scheitern schon im Original bei der Modellauswahl.

**Separate Negativprobe auf GeoPackage.** Im befüllten Testbestand `UPDATE classa1 SET attr1=printf('%061d',1)` ausführen. Das Modell begrenzt den Text auf 60 Zeichen. Jeweils `--validate --models Simple23` und `--export --models Simple23 --exportTid out.xtf` prüfen. Zusätzliche Optionen vor den Dateinamen stellen.

| Varianten für beide Aufträge | ili2gpkg 5.5.2 | interlis-db |
|---|---|---|
| Ohne INI | Längenfehler | Längenfehler |
| Mit `--metaConfig saved.ini` | Erfolg trotz 61 Zeichen | Abbruch bei `beautifyEnumDispName=false` |
| Zusätzlich `--disableValidation=false` | Längenfehler | Derselbe Abbruch beim Auflösen der INI |

Die exportierte Datei enthält `disableValidation=true`. Ein erfolgreiches `--validate` belegt hier keine ausgeführte Fachprüfung. Die Negativprobe zählt nicht zu den 106 Varianten.
