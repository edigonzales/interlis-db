# Etappe H · Schemaanlage und gegenseitiges Lesen

Die [Messung](schema.csv) wiederholt den [Vergleich aus G](../parity-g/README.md) mit denselben Argumenten. Beide Programme lesen jedes erfolgreich angelegte, noch leere Schema mit `--export --models <Modell> --modeldir %ILI_FROM_DB`. Die erste Originalanlage dient als Bestand. Die zweite kontrolliert die Wiederholbarkeit. Ein erfolgreicher Export erfordert Exitcode 0 und eine nicht leere XTF-Datei.

| Datenbank | Profil | Gemeinsame Anlagen / erfolgreiche Originalanlagen | Originalanlage gescheitert | Ersatz liest Original / eigenes Schema | Original liest eigenes / Ersatzschema |
|---|---|---:|---:|---:|---:|
| GeoPackage | Standard | 68/68 | 13 | 68 / 68 | 68 / 68 |
| GeoPackage | angeglichen | 71/71 | 10 | 71 / 71 | 70 / 70 |
| PostGIS | Standard | 68/68 | 13 | 68 / 68 | 68 / 68 |
| PostGIS | angeglichen | 71/71 | 10 | 71 / 71 | 70 / 70 |

Das angeglichene Profil ergänzt `--noSmartMapping --sqlEnableNull --defaultSrsAuth EPSG --defaultSrsCode 2056`. Bei `ExpandStruct24` fragt das Original in diesem Profil auf beiden Datenbanken die fehlende Spalte `farben0_t_type` ab, auch auf der eigenen Anlage. Der Ersatz liest beide Varianten. Die 46 fehlgeschlagenen Originalanlagen sind im CSV separat erkennbar. Leere Exportfelder bedeuten, dass kein Schema vorlag. In den letzten vier Spalten bezeichnet der Teil vor `Aus` das lesende Programm, der Teil danach den Erzeuger.

## Abdeckung und Grenzen

* Die vorher blockierten Fälle umfassen die OR-Rollen, Assoc4, StructAttr1, Oid6, die beiden Basismodelle, die Projektion in View/View23 und die Pflichtspalten von AssocNtoN_OR, ExpandStruct24, Assoc23, MultiLine2, MultiPoint2, MultiSurface2 und ReferenceExternal24. Die Standardläufe verwenden weiterhin die Vorgaben der Programme.
* DistributionInteropTest prüft mit beiden Erzeugern fehlende Pflichtwerte bei MultiPoint2 und AssocNtoN_OR. Das jeweils andere Programm importiert beide gültigen OR-Alternativen. SQL-Joins prüfen die Ziele.
* Der Vergleich belegt keine vollständige physische Gleichheit. Die in G gemessenen Katalogmerkmale stimmen bei PostGIS in 24 bzw. 30 Fällen vollständig überein, bei GeoPackage in keinem. Die Spalte `Unterschiede` dient der weiteren Arbeit an Indizes, Schlüsseln und Metadaten.
* Leere Exporte belegen keinen allgemeinen Datentransfer. Gegenproben mit Assoc4a, StructAttr1a und Oid6a auf GeoPackage zeigen weiterhin Grenzen bei eingebetteten Assoziationsuntertypen und gemeinsamen Tabellen für Klassen und Strukturen.

## Wiederholen

Voraussetzungen wie in [G](../parity-g/README.md#Wiederholen), einschliesslich der lokalen Änderungen an interlis-transfer und interlis-validator.

```sh
work=$(mktemp -d)
git -C ../ili2db archive 4607cc3a1171ed8a885ed83076c197a12559b41f test/data | tar -xf - -C "$work"
python3 tools/replay_ili2db.py --schema-matrix --cross-export "$work" "$work/results" --workers 8
```

Der Lauf prüft die Vollständigkeit und die Referenzanlagen gegen G. Er verlangt bei jeder erfolgreichen Originalanlage die Ersatzanlage und beide Exporte des Ersatzes. Gelingt der Originalexport auf der eigenen Anlage, muss er auch auf dem Ersatzschema gelingen. Die Exportprotokolle in den Fallverzeichnissen heissen `0-reference.log`, `0-replacement.log`, `2-reference.log` und `2-replacement.log`.

## Review und Gegenproben

OpenCode 2.6.7 mit DeepSeek Flash über die DeepSeek-API wies auf die strikte Anlage von Projektionen hin. Im Standardlauf scheitert View23 bereits am fehlenden CRS. Mit `--defaultSrsCode 2056 --createTidCol` erreicht der Test die Pflichtspaltenprüfung. Die Sicht benötigt den technischen Schlüssel `T_Id` und zusätzlich `T_Ili_Tid` für die Transfer-ID. Der Schlüssel war vorhanden. Die optionale Transfer-ID und die Behandlung der Pflichtattribute wurden ergänzt. Der Validatortest prüft ausserdem, dass die Sicht keine Klassenregel der Quelle erbt.

Den Vorschlag, alle Rollen mit Untergrenze 0 in Verknüpfungstabellen nullable zu machen, widerlegen die Originalschemata von Assoc4 und AssocNtoN_OR. Die Untergrenze erlaubt, dass die Verknüpfung fehlt. Existiert die Zeile, verlangt ili2db die eindeutigen Endpunkte. Bei einer OR-Rolle darf jede einzelne Alternative leer sein.

Die SQL-Gegenprobe zeigte zudem, dass bei direkter Projektion der Pflichtstatus am Quellattribut steht. Nach der Korrektur stimmen in GeoPackage bei View23 die Spalten und ihre Nullbarkeit mit dem Original überein. Die Nachprüfung bestätigte den direkten Pfad. Die beiden vollständigen Vergleichsläufe vor der letzten Sichtkorrektur ergaben identische CSV-Dateien. Die betroffenen View23-Fälle wurden separat wiederholt.
