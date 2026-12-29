# Gegenproben nach Etappe N

[Plan und Prioritäten](../feature-parity-plan.md) · [Aufrufe und Exitcodes](probes.csv)

**29. Dezember 2026, interlis-db `9168f4c`, Referenz ili2db 5.5.2.** Für jede Datenbank wurden 23 gezielt ausgewählte Aufrufe des Originals mit dem Ersatz verglichen. Das Original meldete 23 Erfolge, der Ersatz 12. Dieselben elf Fälle scheiterten auf beiden Datenbanken. Diese Auswahl untersucht vermutete Lücken. Daraus lässt sich keine Erfolgsquote für beliebige Aufträge ableiten.

## Aufrufe wiederholen

Temurin 25.0.5, je Fall ein neues GeoPackage (G) oder ein isoliertes PostgreSQL-Schema (P) in Testcontainers mit `sogis/postgis:16-3.4`. Die [ZIPs](../../usage/compatibility.md#bauen-und-starten) jeweils vollständig an denselben Ort entpacken. Pro Prozess in dieser Reihenfolge aufrufen, mit der Aktion aus Spalte `Argumente` an erster Stelle nach dem JAR.

```sh
java -XX:TieredStopAtLevel=1 -jar "installed/$starter-5.5.2.jar" "$aktion" \
  --modeldir '.;%ILI_FROM_DB' "${verbindung[@]}" "${argumente[@]}"
```

* `starter` ist `ili2gpkg` oder `ili2pg`. Die Verbindung enthält `--dbfile` bzw. `--dbhost --dbport --dbdatabase --dbusr --dbpwd --dbschema` mit ihren Werten. `[G]` steht bei GeoPackage für `--gpkgMultiGeomPerTable` und entfällt bei PostGIS. Ausgabedateien sind in der CSV einheitlich als `out.xtf` bezeichnet. Für jeden Export eine eigene, neue Datei verwenden.
* [Places.ili](../../../interlis-db/src/dbTestSupport/resources/Places.ili) und [Places.xtf](../../../interlis-db/src/dbTestSupport/resources/Places.xtf) sowie [Enum23b.ili](../../../interlis-db/src/dbInteropTest/resources/ili2db-5.5.2/Enum23b.ili) kommen aus diesem Repository. Alle weiteren Dateien aus `test/data` von ili2db, Tag `ili2db-5.5.2` (`4607cc3a1171ed8a885ed83076c197a12559b41f`), ins Arbeitsverzeichnis kopieren. Für Simple23 das Verzeichnis `Simple`, für EnumOk `Translation` und für die übrigen Modelle die Pfade aus der [ILI-Liste](../audit-2026-12-28/schema.csv) verwenden. `Model` bezeichnet `BagOfTopicInheritance.ili`.
* Pro Tabellenzeile und Datenbank zählt ein Paar aus Original und Ersatz. Einrichtung, Wiederholungen, Kontrollimporte, Exporte aus leeren Schemas und Kontrollen des Altbestands zählen separat. Die Spalten G und P enthalten die tatsächlichen Exitcodes. Bei Erfolg wurde kein allgemeiner Katalog- oder Datenvergleich durchgeführt.

## Welche Folgejobs betroffen sind

**Bestehende Schemas.** Für `repeat`, `more` und `combined` vor jedem Versuch mit dem Original `--schemaimport --defaultSrsCode 2056 Places.ili` und `--import --models Places Places.xtf` ausführen. `repeat` wiederholt die Anlage. `more` ergänzt Simple23. `combined` ergänzt und importiert in einem Aufruf. Der Ersatz scheitert bei allen drei Varianten.

Nach `more` mit dem Original gelingt dem Ersatz `--import --models Simple23 Simple23a.xtf`. Wie bei `combined` mit dem Original steht danach `gugus` in `classa1.attr1`. Vor und nach den Versuchen wurden `site.t_id`, `site.label` und die registrierten Modelle geprüft. Die vorhandene Zeile mit `Bern` behielt ihre ID. Das Original konnte sie anschliessend jeweils exportieren. Ein vollständiger Rollback aller Metadaten ist damit noch nicht belegt.

**Optionen und Modellwahl.** Die zehn Fälle von `AssocNtoN_Extended` bis `UniqueIndex24` stammen aus den fehlgeschlagenen Referenzanlagen des angeglichenen Profils aus [I](../parity-i/README.md). Mit der in der CSV angegebenen Modellwahl und den Zusatzoptionen gelingen dem Original alle zehn und dem Ersatz neun. Bei `UniqueIndex24` gelingt dem Ersatz die Variante mit `--sqlEnableNull`. In `generics` scheitert er bei der Ermittlung der Pflichtspalten am optionalen Attribut `attr2`. `limited` scheitert bereits am Parser. Diese Varianten unterscheiden sich in mehreren Parametern.

Die GeoPackage-Kataloge des Originals liefern konkrete Sollwerte. Bei `generics` sind in `classa` die Spalten `attr2_2056` und `attr2_21781` beide als `POINT NULL` definiert. In `classc` gibt es je CRS eine eigene Eindeutigkeitsbedingung mit `attr1`. Bei `mix` sind `classa1.attr1`, `attr1a` und `attr1b` Textspalten. Daneben existieren unter anderem die Tabellen `enum1`, `enum1a` und `enum1b`.

**Übersetzte Modelle.** Für `nosmart` und `enumImport` legt jedes Werkzeug seinen eigenen Bestand an und befüllt ihn mit `EnumOka.xtf`. Danach exportieren beide Werkzeuge zuerst aus dem Originalbestand (`exportRef`) und dann aus dem Ersatzbestand (`exportDB`). Nur beim Lesen des Originals scheitert der Ersatz an der Vererbungsabbildung von `Basis.Struct2`.

Beide GeoPackages führen `Basis.Struct2` in `T_ILI2DB_CLASSNAME` als `struct2`. Nur der Ersatz schreibt auch die Beziehung von `Basis.Struct2` zu `Basis.Struct` in `T_ILI2DB_INHERITANCE`. Bei der Lesekorrektur ist zwischen dieser Referenzvariante und widersprüchlichen Metadaten zu unterscheiden.

Bei `exportDB` enden beide Prozesse erfolgreich. Auf beiden Datenbanken ist die `DATASECTION` nach [XTF-Vergleich](../../../tools/compare_xtf.py) mit festen Kennungen gleich. Das Original deklariert im Header `EnumOkA` und `EnumOkB`, der Ersatz nur `EnumOkA`. Die Lieferung enthält einen Basket von `EnumOkA`. Diese Abweichung ist in den Exitcodes unsichtbar.

## Verwendete Archive

| Starter | SHA-256 Original | SHA-256 Ersatz |
|---|---|---|
| ili2gpkg | `5dfb49879e03240d35db04ecfbee7864899efd635fdeada58cc61a4581a133f2` | `f0a5bfbf826a3c8be5a4742cbf1a6be88efcffbb6a91ff13a8dfb2f6ff6ce746` |
| ili2pg | `f923ba7e7f0c09724d3b7bda004441d1b41712384332201faffb8b873baabce4` | `0a4841d50b1cb9c472f33ff324d137ad4be0f8e8546de249c36e875053b057b8` |
