# Etappe G · Schemavergleich mit ili2db 5.5.2

Die [Messung](schema.csv) enthält 81 ILI-Eingaben aus dem [ursprünglichen Audit](../audit-2026-12-28/schema.csv), jeweils für zwei Datenbanken und zwei Profile. Für jede der 324 Zeilen laufen die installierten Originalprogramme zweimal und der Ersatz einmal. Die 972 Prozesse erzeugen jeweils ein frisches Schema. Die [Messung aus Etappe F](../parity-f/README.md) bleibt unverändert.

| Programm | Einstellungen | Original erfolgreich | Beide erfolgreich | Beide abgelehnt | Gleiche geprüfte Katalogmerkmale bei gemeinsamer Anlage |
|---|---|---:|---:|---:|---:|
| ili2gpkg | Standard | 68/81 | 54/68 | 13 | 0/54 |
| ili2gpkg | Profil | 71/81 | 65/71 | 10 | 0/65 |
| ili2pg | Standard | 68/81 | 54/68 | 13 | 16/54 |
| ili2pg | Profil | 71/81 | 65/71 | 10 | 29/65 |

Standard verwendet die Vorgaben der Programme. Profil ergänzt `--noSmartMapping --sqlEnableNull --defaultSrsAuth EPSG --defaultSrsCode 2056`. Die 14 bzw. sechs fehlgeschlagenen Anlagen bei erfolgreicher Referenz betreffen auf beiden Datenbanken dieselben Modelle. Das ist die Arbeitsliste für Etappe H.

## Interpretation

`Ref`, `Ref2` und `DB` geben die Prozessresultate an. `Referenzvariation` vergleicht die zwei Originalanlagen und `Unterschiede` die erste mit dem Ersatz. Links steht jeweils der erste Originallauf. Nur einseitig erfolgreiche Anlagen tragen den Hinweis `nur links erfolgreich` oder `nur rechts erfolgreich`. Bei zwei Fehlern bleibt das Vergleichsfeld leer. Zwei Fehler beweisen keine gleiche Ursache. Im vorliegenden Lauf stimmen alle Referenzpaare im Exitstatus und bei Erfolg in den erhobenen Merkmalen überein. Das garantiert keine stabile Reihenfolge für andere Laufzeitumgebungen.

Der [Katalogvergleich](../../../interlis-db/src/dbTestSupport/java/guru/interlis/db/DbSchemaCatalog.java) prüft Spalten mit Position, ili2db-Metadaten einschliesslich COLUMN_PROP und TRAFO, Schlüssel, Indizes und räumliche Kataloge. Er verwendet Mengen für Metadatenzeilen, normalisiert die Reihenfolge von Modellimporten und lässt Importzeit, Sender und Modellverzeichnis ausser Betracht. Der strengere Vergleich ergänzt die bisherige Prüfung der Eindeutigkeit um die tatsächliche Reihenfolge. Die Kategorien können sich überschneiden.

* In GeoPackage weicht die Primärschlüsselreihenfolge bei 39 bzw. 48 Anlagen ab. `indexes` berücksichtigt auch Namen und Herkunft der Indizes. `rule SQL` enthält die SQL-Texte von Indizes, Triggern und Tabellen mit CHECK. Schon eine abweichende Schreibweise oder ein explizit benannter Index kann Unterschiede erklären. Bei `Assoc1` legt der Ersatz beispielsweise den Index `uk_gc_table_name` explizit an. Deshalb bedeuten die Nullen in der letzten Spalte keine generelle Unbrauchbarkeit. Bei sieben bzw. elf Anlagen unterscheiden sich die Einträge in gpkg_extensions. Bei Docu23 weicht gpkg_contents ab.
* Auf PostGIS unterscheiden sich Constraint- und Indexdefinitionen bei 38 bzw. 36 Anlagen. Bei `Inheritance1` und `ReferenceExt24` weichen im Standardlauf auch Spaltenmerkmale ab. Die Definitionen stammen aus dem PostgreSQL-Katalog. Ein SQL-Unterschied allein belegt keine andere Wirkung.
* Bei `Enum23b` fehlten im angeglichenen GeoPackage-Profil drei Domänenzuordnungen für ClassA2. Die gemeinsame Planung ermittelt nun die Domäne je konkreter Klasse. Bei `Enum23b` und `Enum23c` stimmt COLUMN_PROP auf beiden Datenbanken in beiden Profilen überein.

Die [Prozesstests](../../../interlis-db/src/dbInteropTest/java/guru/interlis/db/DistributionInteropTest.java) prüfen zusätzlich beide Schreibrichtungen, XTF-Werte und gezielt abgeänderte Schlüssel, Spalten und Prüfbedingungen. Die Matrix allein misst weder den Datenaustausch noch alle SQL-Eigenschaften.

## Review

OpenCode 2.6.7 und DeepSeek Flash über die DeepSeek-API wiesen auf einseitige Ergebnisse und auf die Grenzen des Enum-Vergleichs hin. Der Bericht berücksichtigt nun die Vereinigung der beiden Kataloge und weist einseitige Erfolge aus. Die Nachprüfung bestätigte die Korrektur und fand im geänderten skalaren Fall keine Regression.

Die Korrektur betrifft skalare Aufzählungen mit benannten Domänen. Eine zusätzliche [Gegenprobe mit einer verfeinerten Liste](Palette.ili) zeigt eine separate Lücke. Bei `--schemaimport --models Palette --modeldir . Palette.ili` legt ili2gpkg 5.5.2 die Domänen RGB und RGB2 an. Der Ersatz lehnt die verfeinerte Liste schon bei der Abbildungsprüfung ab. Das gilt auch mit `--noSmartMapping --sqlEnableNull`. Die pauschale Übertragung der skalaren Regel auf Arrays würde die fehlende Abbildung nicht beheben. Der Fall bleibt für die Arbeit an den Abbildungsoptionen erhalten und gehört nicht zu den 81 ursprünglichen Eingaben.

## Wiederholen

JDK 25, Python 3, Docker, die beiden lokalen SDK-Checkouts und den Gradle-Wrapper wie in der [Testanleitung](../testing.md) verwenden. Der Test startet einen eigenen PostGIS-Container. Die Ergebnisablage muss neu sein.

```sh
work=$(mktemp -d)
git -C ../ili2db archive 4607cc3a1171ed8a885ed83076c197a12559b41f test/data | tar -xf - -C "$work"
python3 tools/replay_ili2db.py --schema-matrix "$work" "$work/results" --workers 6
```

`comparison.csv` enthält den Vergleich. `case0` gehört zur ersten Datenzeile, `case1` zur zweiten usw. Die Dateien `0.log`, `1.log` und `2.log` enthalten die Ausgaben der jeweiligen Prozesse. Der Lauf entfernt die isolierten Datenbanken. Die Arbeitsverzeichnisse enthalten entpackte Distributionen und lokale Pfade und bleiben ausserhalb des Repositorys.
