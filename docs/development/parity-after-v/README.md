# Gegenproben nach V

[Plan und Abnahme](../feature-parity-plan-w-ae.md) · [Messwerte je Fall und Starter](probes.csv)

**31. Dezember 2026 · interlis-db `1b9c01c` · ili2db 5.5.2 · Temurin 25.0.5.** 36 Auftragsvarianten je Backend, 474 Prozessaufrufe einschliesslich der Einrichtung. Die fünf separaten Aufrufe zu `--setupPgExt` sind weiter unten ausgewiesen. Die Auswahl konzentriert sich auf Hinweise aus dem [Korpus U](../parity-u/corpus.csv), Abbrüche im Code und passende Kontrollfälle. Mehrere Varianten betreffen dieselbe Ursache.

| Ergebnis je Variante | GeoPackage | PostGIS |
|---|---:|---:|
| Mindestens ein Schritt des Originals scheitert | 2 | 3 |
| Original erfolgreich, mindestens ein Ersatzaufruf scheitert | 29 | 28 |
| Alle Aufrufe erfolgreich, beide Exporte des Originalbestands gleich | 5 | 5 |

Bei den 32 Varianten mit getrennter Neuanlage meldet das Original je Backend 32 Erfolge, der Ersatz 12. Bei 30 bzw. 29 erfolgreichen Erstimporten durch das Original gelingt dem Ersatz der Erstimport auf einem zweiten Originalschema jeweils achtmal. Auf 30 bzw. 29 befüllten Originalbeständen sind jeweils 14 Exporte mit dem Ersatz erfolgreich. Alle 28 erfolgreichen Exportpaare stimmen nach dem [XTF-Vergleich](../../../tools/compare_xtf.py) mit festen IDs überein. Die vier übrigen Varianten je Backend prüfen zwei Ergänzungen und zwei kombinierte Importe. Hier meldet jeweils nur das Original Erfolg.

Eine Zeile kann bei mehr als einer Operation scheitern. Diese Reihe vergleicht Prozessstatus und die beiden Exporte desselben Originalbestands. Sie enthält weder einen vollständigen Katalogvergleich noch den Rückweg nach einem Ersatzimport. Für eine Freigabe braucht es zusätzlich die Wechseltests im Plan.

## Versuch wiederholen

Die [beiden kompatiblen ZIPs](../../usage/compatibility.md#bauen-und-starten) wurden mit dem Gradle-Wrapper, `--include-build ../interlis-transfer --include-build ../interlis-validator` und den lokalen Ständen `0a2cbdc` und `4f96ec4` gebaut. Die Originale stammen aus `interlis-db/build/ili2db-reference`. Dateien und Verzeichnisse im Folgenden sind relativ zu einem leeren Arbeitsverzeichnis je Variante. Das unveränderte Eingabeverzeichnis liegt daneben.

```sh
work=$(mktemp -d)
git -C ../ili2db archive 4607cc3a1171ed8a885ed83076c197a12559b41f test/data | tar -xf - -C "$work"
```

Aufruf mit `java -XX:TieredStopAtLevel=1 -Duser.home="$PWD" -jar <Pfad>/<Starter>-5.5.2.jar` und den Verbindungsargumenten zuerst. Pro Ziel ein neues `--dbfile` bzw. ein eigener Schemaname mit `--dbhost --dbport --dbdatabase --dbusr --dbpwd --dbschema` in Testcontainers mit `sogis/postgis:16-3.4`. Getrennt entpackte Installationen, dieselben Fachdaten und Argumente. Verbindungen und Cache bleiben lokal.

**CSV-Legende.** Ref bezeichnet das Original, DB den Ersatz. 0 und 1 sind die Exitcodes. Leer bedeutet, dass der Schritt entfiel. `ILI` und `Eingabe` sind relativ zu `../test/data/`. Modelllisten sind jeweils ein Argument. Die Spalte `Etappe` ordnet die Gegenprobe dem Plan zu. Keiner der Versuche schaltet die Validierung ab.

1. Für die regulären Fälle das Schema einmal mit dem Ersatz und zweimal mit dem Original anlegen. Die Originalanlagen A und B müssen beide gelingen. Die CSV nennt ihren gemeinsamen Exitcode. Argumente sind `--schemaimport --modeldir DIR --models MODELLE --createTidCol --createBasketCol --defaultSrsCode 2056`, dann die Zusatzoptionen und der ILI-Pfad. DIR ist das Verzeichnis der ILI-Datei. Für `meta` lautet es `../test/data/MetaInfo;../test/data`.
2. A mit dem Original und B mit dem Ersatz befüllen, unabhängig vom Ergebnis der Ersatzanlage. Aufruf mit `--import --modeldir %ILI_FROM_DB`, bei `ImportMitModels=ja` zusätzlich `--models MODELLE`, dann `--importTid --importBid XTF`. Die beiden Eingaben von `oid` nacheinander in getrennten Prozessen importieren.
3. Nach erfolgreichem Originalimport auf A erst mit dem Original und dann mit dem Ersatz `--export --modeldir %ILI_FROM_DB --exportTid --models MODELLE AUSGABE` in verschiedene Dateien ausführen. Bei zwei Erfolgen beide Dateien mit `compare_xtf.document` vergleichen, `independent=False`.
4. Für `rowkey` und `mandatory` auf A und B mit dem Original `--schemaimport --modeldir ../test/data/Simple --models Simple23 --createBasketCol --createTidCol` mit Zusatzoption und ILI-Pfad ausführen. Danach auf beiden mit dem Original wie unter 2 importieren. Alle Vorbereitungen endeten mit 0. Nun A mit dem Original, B mit dem Ersatz ergänzen. Der Aufruf lautet `--schemaimport --modeldir '../test/data/Enum23;%ILI_FROM_DB' --models Enum23b ../test/data/Enum23/Enum23b.ili`.
5. Für `mixed23` und `mixed24` pro Werkzeug auf einem neuen Ziel `--import --doSchemaImport --modeldir ../test/data/XtfVersion/repos --createTidCol --createBasketCol --importTid --importBid XTF` ausführen. Es wird ausschliesslich die angegebene 2.3- bzw. 2.4-Lieferung eingelesen.

## Befunde für die nächsten Tests

| Fälle | Beobachtung |
|---|---|
| `text`, `textnosmart`, `control`, `controlnosmart` | Die Standardtransformation EXPAND genügt für die Ablehnung auch bei Simple23 ohne Strukturen. Mit `--noSmartMapping` funktionieren Simple23 und Enum23b mit `--createEnumTabs`. |
| `enum`, `enumnosmart`, `single`, `itfcode`, `label` | Mit Lookup-IDs scheitert der Ersatz auch ohne Smart-Mapping. Im GeoPackage des Originals sind `attr1a` und `attr1b` Text mit `Test2.Test2a` für TID 2, auch bei Lookup-IDs und numerischer Enum-Option. Bei `label` meldet das Original auf PostGIS einen fehlenden Parameter 8. Beim GeoPackage bleiben mehrere Textzusatzspalten leer. |
| `strict`, `smarttwo`, `rel` und die newClass-Kontrollen | Der Ersatz verweigert aktive Mandatory-Checks mit Smart1 und Smart2. Bei Assoc1 scheitert zusätzlich das Lesen des Originalschemas an ATTRNAME. GeoPackage enthält für `StructA2.refa2` die Zielspalte `refa2` und den Namen `refa21` ohne Ziel. Beide Zeilen stehen auch im lesbaren newClass-Schema. |
| `rowkey`, `mandatory` | Das Original ergänzt `enum23btesta_classa1`. Im GeoPackage von `rowkey` hat diese Tabelle den Primärschlüssel `RowKey`. Die alte Zeile enthält weiterhin `o1` und `gugus`. Der Ersatz lehnt die Erweiterungen in `DatabaseApplication.applyAddition` ab. |
| `mixed23`, `mixed24` | Die Referenz speichert `a23` bzw. `a24`. Der Ersatz erwartet bei der 2.3-Datei den Wurzelknoten von 2.4. Die 2.4-Datei enthält die alten Attribute SENDER und VERSION. Das ist ein eigener Befund. |
| `line`, `surface`, `lang` und Varianten mit `explicit` | Beim Import ohne Modellliste scheitert die Abbildung bei `CoordSys.CoordsysTopic.MapProjection` bzw. `Dictionaries_V1.Dictionaries.Entry`. Mit `--models` sind zusätzliche Modellnamen im Header unbekannt. Der Export aus dem Originalbestand gelingt in allen sechs Fällen. |
| `oid`, `assoc`, `translation` | Bei Oid2 ist das UUID-Ziel `c34c86ec-2a75-4a89-a194-f9ebc422f8bc` in der ersten Lieferung auch auf B vorhanden. Der Ersatz meldet bei der zweiten `REFERENCE_TARGET_MISSING`. Im GeoPackage A verweist `classdb.a` auf `classda.t_id`. Assoc2 scheitert an der topicübergreifenden 1:1-Rolle, Translation23 am Referenzattribut in der Struktur. |
| `lang`, `lang24`, `customexplicit` | Die Anlage scheitert bei der Pflichtabbildung von `ClassA1.atext` bzw. der geerbten Komposition `Localisation_V2.MultilingualUri.LocalisedText`. Bei `customexplicit` gelingt die Anlage, der Ersatz weist die Textabbildung beim Lesen des Originals ab. |
| `catalog`, `ext`, `catobj`, `meta` | Compilerdiagnosen betreffen u. a. das abstrakte Referenzziel, Namensauflösung und EXTENDED. Bei `meta` scheitert die Neuanlage bereits beim Lesen des Suchpfads mit `Input length = 1`. Das Lesen des Originalbestands zeigt zusätzlich den Compilerbefund. |

Die übrigen Referenzfehler betreffen `custom` ohne explizite Modellwahl (InternationalCodes_V1 fehlt) und `expand` (das Original bricht beim Import der expandierten Struktur mit Textspalten ab). Der Fall `plain` ist die Positivkontrolle ohne zusätzliche Abbildungsoptionen.

## PostgreSQL-Erweiterungen

Separater Versuch im selben Image, mit einer neuen Datenbank aus `template0` und dem administrativen Testbenutzer. Aufruf jeweils mit `--dbschema demo --schemaimport --setupPgExt --modeldir ../test/data/Simple --models Simple23`, optionalem `--postScript fail.sql` und `../test/data/Simple/Simple23.ili`. Das Nachskript enthält `INSERT INTO missing_probe_table (n) VALUES (1);`. Nach jedem Prozess wurden `pg_extension` und `to_regclass('demo.classa1')` über eine separate Verbindung abgefragt.

| Werkzeug und Schritt | Exitcode | Erweiterungen zusätzlich zu plpgsql | demo.classa1 |
|---|---:|---|---|
| Ersatz auf leerer Datenbank | 1 | keine | fehlt |
| Original mit fehlerhaftem Nachskript | 1 | postgis, uuid-ossp | fehlt |
| Original ohne Nachskript | 0 | postgis, uuid-ossp | vorhanden |
| Original wiederholt | 0 | postgis, uuid-ossp | vorhanden |
| Ersatz auf vorhandenem Ziel | 1 | postgis, uuid-ossp | vorhanden |

Der Ersatz weist in beiden Fällen den unbekannten Schalter ab. Der Versuch belegt die getrennte Wirkung der Einrichtung und der nachfolgenden Schemaoperation. Der Abbruch während der zweiten Erweiterung und eingeschränkte Rechte sind noch zu prüfen.

## SHA-256 der ZIPs

| Starter | Original | Ersatz |
|---|---|---|
| ili2gpkg | `5dfb49879e03240d35db04ecfbee7864899efd635fdeada58cc61a4581a133f2` | `1a0d25e5585da14f1e835a1fb880c4409b0d56c29b3bb475fdd80ab8cca625c8` |
| ili2pg | `f923ba7e7f0c09724d3b7bda004441d1b41712384332201faffb8b873baabce4` | `5aa2722517679bb5cff106918e152197bc58d35f8767b8e82e4c0e91ab3a2986` |
