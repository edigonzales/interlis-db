# Etappe M · Austausch der installierten Distributionen

Die Beurteilung gilt für die hier beschriebenen Aufrufe mit ili2gpkg und ili2pg 5.5.2 unter Java 25. Sie umfasst einen Rückwechsel ohne Migration und ohne Änderung der Argumente. Die [Optionsmatrix](../../usage/ili2db-process.md) bleibt für andere Aufrufe massgeblich. Aus einem einzeln geprüften Schalter ergibt sich keine Zusage für beliebige Kombinationen.

**Alle vier Kombinationen aus Datenbank und Mapping-Profil haben den Werkzeugwechsel bestanden.** 16 Folgen mit je zehn Aufrufen ergeben 144 erfolgreiche Prozesse und 16 absichtlich abgewiesene Updates. Hinzu kommen acht erfolgreiche grosse Importe und 16 erfolgreiche Exporte. Die [Startproben](runtime.csv) sind separat gezählt.

## Betriebsumgebung

Die [Startprobe](runtime.csv) ruft bei jedem Wechsel `java -jar installed/<starter>-5.5.2.jar --version` mit dem angegebenen Temurin aus derselben Arbeitsumgebung auf. Die Spalte `stderr` enthält die Ausgabe mit `\n` für Zeilenumbrüche und `\t` für Tabulatoren. Beide Originale starten mit Java 17, 21 und 25. Die beiden Ersatzstarter enthalten Klassen der Version 69. Unter Java 17 und 21 endet der Prozess mit Code 1 und `UnsupportedClassVersionError`, noch bevor der Starter Argumente auswertet. **Für einen unveränderten Job muss das tatsächlich verwendete Java bereits Version 25 haben.** Die Java-Version im Scheduler oder Container kann von der interaktiven Shell abweichen.

Bei der Umstellung das komplette entpackte Verzeichnis mit `libs` wechseln. Das bisherige Verzeichnis für den Rückwechsel aufheben. Die Jobs verwenden relative JAR-Pfade, ein eigenes Arbeitsverzeichnis und dieselbe JVM mit `-Xmx1g`. Der Benutzerordner bleibt über alle Aufrufe eines Tests erhalten. Die Messungen stammen von macOS 27.0.1 auf Apple M5 mit 24 GiB RAM und Temurin 25.0.5+8. PostGIS läuft isoliert in Testcontainers mit `sogis/postgis:16-3.4`. Die Prüfung trifft keine Aussage über fremde Scheduler, produktive Datenbestände oder andere Laufzeitumgebungen.

## Geprüfte Aufträge

[JobExchangeTest](../../../interlis-db/src/dbInteropTest/java/guru/interlis/db/JobExchangeTest.java) entpackt Original und Ersatz getrennt. Vor jedem Prozess verschiebt der Test eine der beiden Installationen an denselben Pfad. Das Standardprofil verwendet die Mapping-Vorgaben. Das angeglichene Profil ergänzt bei der Anlage `--noSmartMapping --sqlEnableNull --defaultSrsAuth EPSG --defaultSrsCode 2056`. Der lokale Modellpfad ist bei der Anlage `.`, beim Arbeiten auf Bestand `%ILI_FROM_DB`. Die Validierung bleibt aktiv.

Je Datenbank und Profil erzeugen beide Programme für INTERLIS 2.3 und 2.4 jeweils einen eigenen Bestand. In jeder Folge führt der Erzeuger A den ersten Import aus. B ist das jeweils andere Programm. Im Bericht steht `reference` für das Original, `replacement` für interlis-db.

| Programm | Aufruf mit dem Modell Lifecycle | Geprüfte Wirkung |
|---|---|---|
| A | `--import --doSchemaImport --createBasketCol --createTidCol --createImportTabs --dataset main --importTid --importBid live.xtf` | Ein Basket mit Asset, eingebetteter Note und Verweis auf Target. |
| B | `--export --dataset main --exportTid out.xtf` | BID, beide TIDs, Verweis, Nachricht und Wert `linked` stimmen. |
| B | Zweimal `--update --dataset main --importTid --importBid update.xtf` | Wert `updated`, dieselben technischen IDs für Datensatz, Basket und Objekte. Jeder Erfolg erzeugt einen Statistikdatensatz. |
| B | `--validate --dataset main` | Der aktualisierte Bestand ist gültig. |
| B | Derselbe Update-Aufruf mit `bad.xtf` | Die Änderung auf `wrong` verweist auf das fehlende Ziel `missing-target-42`. Exit 1, unveränderte Werte, Verweise, IDs und Statistik. |
| A | Derselbe Export nach dem Abbruch | Das erste Werkzeug liest den letzten gültigen Stand `updated`. |
| A | Derselbe Update-Aufruf mit `retry.xtf`, danach Validierung | Der Wert wechselt auf `retried`, alle geprüften IDs bleiben erhalten. |
| B | Erneuter Export | Der Folgeauftrag liest den neuen Stand einschliesslich des Verweises. |

Für jeden Aufruf prüft der Test den Exitcode, leeres stdout und das Abschlusskennzeichen auf stderr. Beim Fehler müssen auch `Error:` und das fehlende Ziel erscheinen. Das XML wird nach Löschen der vorigen Ausgabe neu eingelesen. Die SQL-Prüfung folgt `Asset.RefAsset` über `asset.refasset = target.t_id` im selben Basket. Das zugehörige XTF muss `live-target` als TID und als REF enthalten. Die separate [Prüfung der Protokolle](../parity-l/README.md) deckt Text- und XTF-Logs ab.

Der Test vergleicht den physischen Katalog nach den beiden Updates und nach dem erfolgreichen Rückwechsel mit dem Zustand nach der Anlage. Vor und nach dem abgewiesenen Update werden alle Zeilen der drei Fachtabellen, der Basket- und Datensatzregister und beider Importstatistiken verglichen. Das schliesst den Schlüssel der eingebetteten Note ein. Eine Note hat keine eigene XTF-Identität. Bei erfolgreichen Updates dürfen Strukturen neu geschrieben werden. Einen Fehler in einer späteren Eingabedatei und die Wiederherstellung beider Baskets prüft zusätzlich [MultiFileMutationStorageTest](../../../interlis-db/src/dbTest/java/guru/interlis/db/MultiFileMutationStorageTest.java).

## Grosser Transfer

[VolumeJob](../../../interlis-db/src/dbInteropTest/java/guru/interlis/db/VolumeJob.java) erzeugt eine XTF-2.3-Datei mit einem Basket und 100 000 Objekten der Klasse Ledger.Data.Entry. Jedes Objekt hat eine eindeutige Nummer und die dazugehörige Beschriftung. Die Anlage verwendet `--import --doSchemaImport bulk.xtf` ohne zusätzliche Identitätsspalten. Auf jedem der beiden unabhängigen Importe starten beide Leser `--export --models Ledger out.xtf`. Der Test prüft alle Zeilen in SQL sowie jede Nummer und Beschriftung im XTF. Für denselben Bestand muss jede exportierte TID dem SQL-Schlüssel entsprechen. Unabhängig erzeugte Schlüssel dürfen sich unterscheiden.

Die Eingabe umfasst 10 767 012 Bytes. Die Zeit umfasst den vollständigen Prozess einschliesslich JVM-Start. Die Importzeit enthält die Schemaanlage. Die separate Prüfung der Daten ist ausserhalb der Messung. Die maximale residente Speichermenge (RSS) stammt aus `/usr/bin/time -l` auf macOS oder GNU time auf Linux. Im CSV steht sie in Bytes. Sie umfasst auch nativen Speicher der JVM. Der Speicher des Testprozesses und des PostGIS-Servers bleibt ausserhalb der Messung. SQLite läuft im gemessenen Prozess. Vor beiden Exporten liest die SQL-Prüfung alle 100 000 Zeilen. Diese vollständige Lektüre und die feste Reihenfolge können die Datenbank- und Dateisystem-Caches vorwärmen. Die kleineren Jobs haben keine RSS-Messung. Einzelmessungen bei laufenden Tests eignen sich als Funktionsnachweis unter Last. Sie erlauben keine belastbare Prognose der Geschwindigkeit auf anderen Systemen oder bei Geometrien und komplexen Verweisen.

Die Tabelle zeigt den Export des eigenen Imports. Die verlinkten Messdateien enthalten ausserdem beide Exporte des jeweils fremden Imports und alle Aufrufe mit Lifecycle. Jeder Prozess lief einmal je Position in der Folge. Die Reihenfolge der Zeilen entspricht dem Ablauf.

| Datenbank | Profil | Programm | Import in s | RSS in MiB | Export in s | RSS in MiB |
|---|---|---|---:|---:|---:|---:|
| GeoPackage | [Standard](ili2gpkg-default.csv) | Original | 27,37 | 428,0 | 10,38 | 362,0 |
| GeoPackage | [Standard](ili2gpkg-default.csv) | interlis-db | 10,65 | 398,9 | 16,21 | 275,7 |
| GeoPackage | [angeglichen](ili2gpkg-aligned.csv) | Original | 12,39 | 414,7 | 11,25 | 356,7 |
| GeoPackage | [angeglichen](ili2gpkg-aligned.csv) | interlis-db | 5,92 | 389,0 | 3,14 | 354,3 |
| PostGIS | [Standard](ili2pg-default.csv) | Original | 196,60 | 389,0 | 5,83 | 390,8 |
| PostGIS | [Standard](ili2pg-default.csv) | interlis-db | 101,96 | 329,3 | 3,35 | 351,0 |
| PostGIS | [angeglichen](ili2pg-aligned.csv) | Original | 214,41 | 383,0 | 8,25 | 366,8 |
| PostGIS | [angeglichen](ili2pg-aligned.csv) | interlis-db | 397,04 | 271,2 | 4,25 | 345,9 |

Die PostGIS-Importzeiten schwanken stark. Unter Last war der Ersatz im angeglichenen Profil langsamer, im Standardprofil schneller. Während des längeren Laufs zeigte eine JVM-Stichprobe die Abfrage der nächsten Sequenznummer in `Database.nextId`. Aus der Stichprobe lässt sich der Anteil an der Gesamtlaufzeit nicht ableiten. Für Jobs mit Zeitlimit ist eine Messung auf dem Zielsystem erforderlich.

## Korrekturen an interlis-db

* In allen vier Varianten von [TopicInheritanceInteropTest](../../../interlis-db/src/dbInteropTest/java/guru/interlis/db/TopicInheritanceInteropTest.java) stand `station_inspection` vor den technischen Spalten der Tabelle `inspection`. TownParent importiert die Struktur aus TownShared. Bei ili2db sind die Spalten der importierten Struktur schon angelegt, wenn die Klasse Station verarbeitet wird. Der Plan setzt die Besitzerspalte jetzt nur bei früher deklarierten Eltern im selben Modell an den Anfang. Die Tests vergleichen die Positionen unverändert mit dem Original. Bestehende Tabellen werden nicht umgeordnet.
* Eine Stichprobe aus dem JVM-Stack während des grossen Exports zeigte direkte Dateischreibzugriffe für einzelne Bytes aus dem XTF-Writer. Der Host puffert nun beide XTF-Versionen beim Schreiben der temporären Datei. Erst nach dem Schliessen von Writer und Puffer, einschliesslich der abschliessenden Fehlerprüfung, darf die Datei das Ziel atomar ersetzen. Die Messwerte gelten für den gepufferten Export.

## Grenzen der Austauschbarkeit

| Entscheidung | Auswirkung auf bestehende Jobs | Gegenprobe |
|---|---|---|
| Vom Import neu erzeugte technische IDs dürfen bei unabhängigen Läufen abweichen. | Zahlen aus zwei verschiedenen Anlagen sind keine fachlichen Schlüssel. Bereits gespeicherte IDs müssen bei einem Update erhalten bleiben. Bei Abhängigkeit von TIDs und BIDs das geprüfte Identitätsprofil verwenden. | SQL und XTF im vorliegenden Lauf sowie [Identitätsvergleich aus J](../parity-j/README.md) |
| Die physische Reihenfolge von Metadatenschlüsseln und einzelnen Spalten kann abweichen. Zusätzliche GeoPackage-Erweiterungen bleiben registriert. | Keine Zusage für positionsabhängige SQL-Verbraucher oder vorgegebene Indexpläne. Bestehende Tabellen werden beim Austausch nicht umgebaut. | [Katalogdifferenzen aus I](../parity-i/README.md#einordnung-der-verbleibenden-unterschiede) |
| Strikte Geometrieprüfung und Schutz vor Datenverlust gehen vor. | Zweiter BAG-Punkt, berührende Ringe in MultiSurfaceArea24 und die Kombination aus erzwungener Typprüfung und gelockerten Geometriefehlern sind nicht allgemein austauschbar. Die Prüfung wird nie automatisch abgeschaltet. | [Transferfälle aus J](../parity-j/README.md) und [Validierungsoptionen aus L](../parity-l/README.md) |
| Einseitig lesbare oder unterschiedlich ausgegebene Inhalte sind ausgenommen. | Kein Rückwechselversprechen bei ExpandStruct24 im angeglichenen Profil. Bei geerbten Zusatzgeometrien und XML-Fragmenten erhält interlis-db mehr Struktur als der Originalexport. | [Vergleich beider Leser aus J](../parity-j/README.md) |
| Unklare Löschumfänge und unvollständige Ausgaben werden abgewiesen. | Bei problematischen Filterkombinationen dürfen Skripte nicht auf einen Erfolg mit Löschung vertrauen. Ein abgebrochener Export lässt die bisherige Datei bestehen. Den Exitcode vor dem Weiterverarbeiten prüfen. | [Mutationsproben aus K](../parity-k/README.md) und [Fehlerverhalten der Starter](../../usage/compatibility.md) |
| Nur belegte Aufrufe und Kombinationen sind freigegeben. | Die dokumentierten Optionsausnahmen gelten weiter, ebenso die Grenzen von INI-Dateien, SQL-Skripten und Repositorys. Bei übernommenen Profilen mit `disableValidation=true` die Validierung für Datenimporte explizit einschalten. Meldungstexte und Banner können abweichen. Compiler und Validator bleiben unverändert. | [Einzelentscheidungen je Starter](../../usage/ili2db-process.md) und [Kombinationsproben aus L](../parity-l/README.md) |

## Vergleich mit den bisherigen Nachweisen

Die [Archivprüfsummen](archives.sha256) bezeichnen die getesteten Dateien unter `interlis-db/build`. Alle Prozessläufe nach der Korrektur verwenden dieselben Archive. Die lokalen SDK-Stände sind interlis-transfer `18e357b` und interlis-validator `4ccf3d5`. Die [Referenzdaten](../parity-j/README.md) stammen aus ili2db `4607cc3a1171ed8a885ed83076c197a12559b41f`.

Der Lauf mit `--schema-matrix --verify-physical` verglich 348 Kombinationen. Alle 91 unterschiedlichen Katalogdifferenzen und ihre Fallnummern stimmen mit [Etappe I](../parity-i/differences.csv) überein. Bei einem der Prozesse meldete PostgreSQL im Standardprofil von Rounding24 beim Lesen von `geometry_columns` den Fehler `cache lookup failed for index` (XX000). Der Ersatz brach den Export des Originalschemas ab. Dadurch schlug die erste Gesamtprüfung fehl.

Parallele Aufträge verwendeten verschiedene Schemata im selben Server und löschten diese nach dem Versuch. Damit kann eine andere Sitzung während eines Katalogzugriffs einen Index entfernen. [SchemaReplayTest](../../../interlis-db/src/dbInteropTest/java/guru/interlis/db/SchemaReplayTest.java) reserviert nun je parallel arbeitendem Thread einen eigenen Testcontainer für PostGIS. Der Ersatz wiederholt keine fehlgeschlagenen SQL-Befehle. In der [isolierten Wiederholung](isolated.csv) stimmen alle zwölf Kombinationen von Rounding23, Rounding24 und ModelA mit Etappe I überein, einschliesslich der Katalogdifferenzen und Exporte. Die übrigen 336 Kombinationen stammen aus dem ersten Lauf. Der bekannte Fehler beim Originalexport von ExpandStruct24 im angeglichenen Profil bleibt sichtbar.

Für die zusätzliche [Transferprüfung](transfer.csv) wurden zehn der 89 Lieferungen aus J wiederholt. Den vollständigen zusätzlichen Korpuslauf habe ich wegen hoher Rechnerlast beim Start abgebrochen. Die Auswahl deckt Referenzen, Vererbung, Enumerationen, Geometrien, strukturierte Werte und Fehlerfälle ab. Pro Datenbank und Profil wurden beide Schemaerzeuger, beide Importeure und bei erfolgreichem Import beide Leser geprüft. Für Datatypes23Attr und MultiSurfaceArea24 gibt es zusätzlich getrennte Aufrufe mit `--disableValidation`. Die 192 Versuche ergeben 48 Vergleichszeilen, die mit [Etappe J](../parity-j/transfer.csv) übereinstimmen. Daraus folgt keine erneute Prüfung der übrigen 79 Lieferungen.

## Testläufe

Der vollständige Gradle-Lauf mit JDK 25 und `-PduckdbSpatial=true` war erfolgreich. Die normalen Tests liefen mit `JAVA_TOOL_OPTIONS="-XX:TieredStopAtLevel=1 -XX:ActiveProcessorCount=2"`. Für die Messungen von JobExchangeTest galten diese zusätzlichen JVM-Optionen nicht.

| Prüfung | Ergebnis |
|---|---|
| `check` | 57 JVM-Tests bestanden |
| `dbTest` | 1 033 Tests bestanden |
| `dbInteropTest` | 612 Tests bestanden, fünf über Umgebungsvariablen gesteuerte Tests separat ausgeführt |
| `JobExchangeTest` | Vier Tests mit 184 Prozessen bestanden |
| `SchemaReplayTest` | Katalogmessung mit der oben beschriebenen Abweichung, isolierte Wiederholung und Transferauswahl bestanden |
| `python3 -m unittest discover -s tools` | Fünf Tests bestanden |

Die drei vorhandenen DuckDB-Tests mit Spatial sind im Gradle-Lauf enthalten. Die Zählung umfasst keine neue Qualifikation von DuckDB. Vorläufe vor der Korrektur der Spaltenreihenfolge und der Dateiausgabe wurden abgebrochen und mit den korrigierten ZIPs neu gestartet. Der optionale Korpusvergleich hat eine eigene Auswertung ausserhalb von JUnit. Ein grüner Gradle-Lauf allein belegt dort keine Gleichheit.

## Abschlussreview

OpenCode 2.6.7 mit DeepSeek Flash über die DeepSeek-API prüfte die Änderungen. Die Gegenprobe mit `bad.xtf` verlangt die genaue fehlende Kennung und vergleicht die vollständigen Zeilen der sieben genannten Tabellen. Sie prüft weder den Sequenzstand noch den Katalog unmittelbar nach dem Fehler. Eine unveränderte nächste Sequenznummer ist kein Abnahmekriterium. Bereits gespeicherte Objekt- und Basket-IDs bleiben verbindlich. Die Folgeschreibvorgänge und die [Schlüsselvergabe aus K](../parity-k/README.md) ergänzen diese Prüfung.

Die Messgrenzen und Java-Ausgaben sind oben ergänzt. Die im Review vermutete Verschiebung bei BagOfPrimTypes24 liess sich nicht bestätigen. Der CSV-Parser liest in allen 49 Zeilen einschliesslich Kopfzeile jeweils 17 Felder. In den vier betreffenden Zeilen ist `FehlerRef` leer, `VergleichRef` enthält `XML-Text`, `SchemaDB` enthält `OK` und `FehlerDB` enthält `BAG`. Alle 48 Datenzeilen stimmen feldweise mit J überein.

## Wiederholen

JDK 25, Docker, die lokalen SDK-Checkouts und für die vollständigen Suiten die [DuckDB-Erweiterung](../testing.md) bereitstellen. Der separate Prozessvergleich benötigt macOS mit BSD time oder Linux mit GNU time unter `/usr/bin/time`. Für jede Wiederholung ein neues, leeres Verzeichnis verwenden. Ein Bericht wird erst nach allen erfolgreichen Prüfungen des betreffenden Profils geschrieben.

```sh
./gradlew --include-build ../interlis-transfer --include-build ../interlis-validator \
  -PduckdbSpatial=true :interlis-db:check :interlis-db:dbTest :interlis-db:dbInteropTest

reports=$(mktemp -d)
ILI2DB_JOB_REPORT="$reports" ./gradlew --include-build ../interlis-transfer --include-build ../interlis-validator \
  -PduckdbSpatial=true :interlis-db:dbInteropTest --rerun --tests '*JobExchangeTest'
ls "$reports"
python3 -m unittest discover -s tools
```

Die optionale Korpusprüfung ist unter [Etappe I](../parity-i/README.md#wiederholen) und [Etappe J](../parity-j/README.md#wiederholen) beschrieben. Die Anzahl paralleler PostGIS-Container pro Korpuslauf ist durch `--workers` begrenzt.

Die zweite Ausführung ersetzt die JUnit-Ergebnisse von `dbInteropTest`. Vor dem Wiederholen die Ergebnisse des vollständigen Laufs sichern. Für die Startprobe dieselben beiden ZIPs nacheinander an derselben Stelle entpacken und jeweils mit dem absoluten Pfad zu Java 17, 21 und 25 aufrufen. Dabei das Installationsverzeichnis bei jedem Wechsel komplett ersetzen.
