# Etappe I · Physische Schemas mit ili2db 5.5.2

Der [Prozessvergleich](schema.csv) enthält je Datenbank 81 Modelle in zwei Profilen und [zwölf zusätzliche Aufrufe](options.csv). Jede Zeile verwendet dieselben Argumente für zwei Originalanlagen und eine Anlage mit interlis-db. Die [Messung aus H](../parity-h/README.md) bleibt unverändert.

| Datenbank | Profil | Anlagen bei erfolgreicher Referenz | Alle geprüften Merkmale gleich | Abweichende Metadatenschlüssel | Zusätzliche Geometrieerweiterungen |
|---|---|---:|---:|---:|---:|
| GeoPackage | Standard | 68/68 | 18 | 48 | 9 |
| GeoPackage | angeglichen | 71/71 | 13 | 53 | 11 |
| GeoPackage | zusätzliche Optionen | 12/12 | 1 | 11 | 1 |
| PostGIS | Standard | 68/68 | 24 | 44 | 0 |
| PostGIS | angeglichen | 71/71 | 31 | 40 | 0 |
| PostGIS | zusätzliche Optionen | 12/12 | 5 | 7 | 0 |

Die Kategorien überlappen. Das angeglichene Profil ergänzt `--noSmartMapping --sqlEnableNull --defaultSrsAuth EPSG --defaultSrsCode 2056`. Pro Datenbank scheitern bereits im Original 13 Standardanlagen und 10 angeglichene Anlagen. Ihre Exportfelder bleiben leer. Die jeweilige Fehlerursache kann sich unterscheiden.

## Was sich geändert hat

* Der gemeinsame Plan berücksichtigt beim Anlegen der Strukturtabellen den Zeitpunkt, an dem das Modell die Besitzerspalte einführt. Bei Inheritance1 kommt die Besitzerspalte vor dem technischen Schlüssel. Bei StructAttr1 liegen die betroffenen Spalten innerhalb der gemeinsamen Tabelle von Struktur und Klasse.
* Smart2 speichert die verfeinerte Textdeklaration mit der passenden Länge und begrenzt die Besitzerverweise auf die ersten konkreten Tabellen je Strukturzweig. Der Leser erkennt auch die früheren Basispfade und zusätzlichen Besitzerverweise. Beim Test mit einem von H erzeugten GeoPackage lässt sich Inheritance1 weiterhin exportieren.
* GeoPackage erstellt die Eindeutigkeit von `gpkg_geometry_columns.table_name` bei einer Geometrie pro Tabelle als Tabellenbedingung. SQLite legt den Index an. GeoPackage übernimmt Tabellenbeschreibungen in `gpkg_contents`, PostGIS übernimmt Tabellen- und Spaltenkommentare. Bei der Projektion View23 entfällt der zusätzliche Eintrag `tableKind=VIEW`.
* Die Starter übernehmen `--nameByTopic` und `--t_id_Name` in Planung und SETTINGS. Im Mischtest erstellt ein Programm Assoc1 mit Topic-Präfix, RowKey, Basket- und Transferkennungen sowie Fremdschlüsseln und Indizes. Das andere importiert Assoc1b. Beide exportieren die gespeicherten Kennungen und Verknüpfungen. Das Setzen einer ungültigen Basketreferenz muss scheitern.
* Für Enum23b unterscheiden beide Programme in einer gemeinsamen Spalte die IDs von Enum1, Enum1a und Enum1b. SQL-Joins prüfen die Domänen der abgeleiteten Klasse. Der Rückexport prüft den verfeinerten XTF-Code. Die technischen IDs dürfen bei unabhängigen Anlagen abweichen.
* Bei MultiPoint2 macht `--noSmartMapping --coalesceMultiPoint` aus der Struktur eine Geometriespalte. Die umgekehrte Reihenfolge erhält die Strukturtabellen. Der Vergleich umfasst auch Arrays, mehrere CRS, Diskriminatoren und das strikte View23-Profil mit Transfer-ID.

## Einordnung der verbleibenden Unterschiede

[Alle abweichenden Katalogzeilen](differences.csv) sind nach Inhalt gruppiert. Minus steht für das Original, Plus für interlis-db. Die Fallnummern zählen die Datenzeilen von schema.csv ab 0. Die Prüfung erfasst auch Änderungen innerhalb derselben Kategorie. Die beiden Originalanlagen prüfen die Wiederholbarkeit.

1. Die Reihenfolge der beiden Schlüsselspalten in `T_ILI2DB_ATTRNAME` und `T_ILI2DB_MODEL` hängt beim Original vom Aufruf ab. Betroffen sind auch die zugehörigen Indizes und deren Namen. interlis-db verwendet durchgängig `ColOwner, SqlName` und `modelName, iliversion`. Die Eindeutigkeit ist dieselbe. Die nutzbare erste Indexspalte und damit mögliche Abfragepläne unterscheiden sich. Wir behalten die feste Reihenfolge bei und bilden keine interne Hash-Reihenfolge des Referenzgenerators nach.
2. Bei ReferenceExt24 im Standardprofil auf PostGIS war die Reihenfolge der beiden Zielspalten vertauscht. Seit [AC](../testing.md#etappe-ac) folgt interlis-db in beiden Hilfstabellen der damals beobachteten Reihenfolge. [Ein weiterer CI-Lauf](https://github.com/edigonzales/interlis-db/actions/runs/53127651637) zeigte die umgekehrte Reihenfolge bei ili2pg 5.5.2. Die aktualisierte Vergleichsbasis entfernt ausschliesslich die acht Plus- und Minuszeilen für Fall 130 und dessen Kategorie `columns`. Die abweichenden Metadatenschlüssel bleiben sichtbar.
3. Bei nichtlinearen Geometrien registriert interlis-db zusätzlich die typbezogenen Erweiterungen in `gpkg_extensions`. Diese bewusste Ergänzung für GeoPackage-Clients bleibt erhalten. Die Geometriespalten, Dimensionen und SRIDs stimmen überein.
4. Bei den GeoPackage-Aufrufen RowKey und Discriminator weicht der gespeicherte SQL-Text ab. Unterschiede betreffen Bezeichnerquotierung, Gross- und Kleinschreibung, Leerraum und das explizite NULL bei optionalen Spalten. Die Indexmerkmale und die erlaubten Diskriminatorwerte stimmen überein.

Für jedes erfolgreich angelegte leere Schema prüft der Lauf den Export mit beiden Programmen über `%ILI_FROM_DB`. In den vier Ergebnisspalten bezeichnet der Teil vor `Aus` den Leser. Die einzige Ausnahme bleibt ExpandStruct24 im angeglichenen Profil. Das Original fragt auf beiden Datenbanken bei beiden Erzeugern eine fehlende Spalte ab. Die Abnahme gilt für den geprüften Schemaumfang. Die vollständige Messung befüllter Transfers folgt in J.

## Review

Im Abschlussreview mit OpenCode 2.6.7 und DeepSeek Flash über die DeepSeek-API fiel auf, dass `--t_id_Name` mit technischen Spalten kollidieren konnte. Die Namensprüfung weist solche Bezeichner vor der SQL-Ausführung ab. [SqlNamesTest](../../../interlis-db/src/test/java/guru/interlis/db/SqlNamesTest.java) deckt auch gemischte Schreibweisen ab.

Die Nachprüfung bestätigte die Reihenfolge der Smart-Mapping-Optionen anhand beider Aufrufe und die Trennung der beiden Kommandozeilen. Nur die kompatiblen Starter unterstützen `--t_id_Name` bei der Anlage. Die native Erweiterung verlangt den Standardschlüssel. Für den Smart2-Bestand ergänzte ein direkter Export des mit der vorigen Version angelegten GeoPackages die automatisierte Prüfung.

## Wiederholen

JDK 25, Docker und die lokalen SDK-Checkouts gemäss [Testanleitung](../testing.md) verwenden. Die Ergebnisablage muss neu sein.

```sh
work=$(mktemp -d)
git -C ../ili2db archive 4607cc3a1171ed8a885ed83076c197a12559b41f test/data | tar -xf - -C "$work"
python3 tools/replay_ili2db.py --schema-matrix --verify-physical "$work" "$work/results" --workers 8
```

Die Prüfung vergleicht `comparison.csv` und `differences.csv` mit den hinterlegten Ergebnissen. Die Fallverzeichnisse enthalten zusätzlich die Prozessprotokolle und die Unterschiede zwischen den beiden Referenzläufen. Änderungen am Referenzstand erfordern eine erneute fachliche Bewertung.

[DistributionInteropTest](../../../interlis-db/src/dbInteropTest/java/guru/interlis/db/DistributionInteropTest.java) führt die Mischfälle als installierte Prozesse aus. [ModelExtensionStorageTest](../../../interlis-db/src/dbTest/java/guru/interlis/db/ModelExtensionStorageTest.java) prüft bei einer abgelehnten Erweiterung den physischen Katalog, die bestehenden IDs, die Strukturwerte und den Rückexport. [ModelExtensionInteropTest](../../../interlis-db/src/dbInteropTest/java/guru/interlis/db/ModelExtensionInteropTest.java) prüft die Ergänzung bestehender Datenbanken im Werkzeugwechsel.
