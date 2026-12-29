# Wie weit ersetzt interlis-db die CLI von ili2db 5.5.2?

Ausgangsstand 28. Dezember 2026 mit [Fortschreibung bis Etappe B](../development/refactoring-plan.md) · interlis-db `353d769` · interlis-transfer `71c81e6` · [Audit und Gegenproben](../development/audit-2026-12-28.md)

**Etappe I.** Die [Kompatibilitätsprofile](compatibility.md#optionen-und-transaktionen) für GeoPackage und PostGIS unterstützen nun `--nameByTopic` und `--t_id_Name` bei der Anlage. Die [Katalogmessung](../development/parity-i/README.md) ergänzt die Nachweise der Optionen.

**Etappe F.** Für die kompatiblen Starter gelten jetzt der [Nachweis pro Optionsname](ili2db-process.md) und der [Vergleich über 81 ILI- und 89 XTF-Dateien](../development/parity-f/README.md). Die historische Bewertung der nativen CLI unten bleibt getrennt.

**Stand nach Etappe E.** Der [Prozessvergleich](../../interlis-db/src/dbInteropTest/java/guru/interlis/db/DistributionInteropTest.java) prüft unveränderte Aufrufe mit beiden entpackten Distributionen. Für Assoc1 sind Schemaanlage, Import, Update, Export, Prüfung, fehlerhafte Referenzen und Werkzeugwechsel abgedeckt. Rounding24 ergänzt die Speicherprüfung. Die [Anleitung für beide Starter](compatibility.md) führt die unterstützten Optionen und Grenzen auf.

Die folgenden Zahlen und Einzelbewertungen vergleichen die **native CLI** mit ili2db. Sie enthalten die separaten Kompatibilitätsprofile nicht. Ein akzeptierter Optionsname allein zählt nicht als Nachweis der Referenzwirkung.

## Was die Zahlen aussagen

| Stand | Anzahl | Wertung pro Optionsname |
|---|---:|---|
| Ja | 18 | Entsprechende wählbare Hauptfunktion im dokumentierten DB-Profil. Schreibweise und Aufruf können abweichen. |
| Teil | 47 | Verwandte Funktion mit einer relevanten Einschränkung oder anderer Wirkung. |
| Fest | 10 | Ein bestimmter Zustand ist vorgegeben. Der Nutzer kann ihn nicht wie in der Referenz wählen. |
| Fehlt | 45 | Keine entsprechende Funktion in der DB-CLI. |
| Gesamt | 120 | 110 gemeinsame Namen, 2 nur für ili2gpkg, 8 nur für ili2pg. |

Die Namen und Parameter stammen aus dem Quellcode der Parser. Die Bewertung stützt sich auf Implementierung, Profil, bestehende Tests und gezielte Gegenproben. Nicht jede Kombination wurde ausgeführt.

Die Zählung gewichtet `--logtime` genauso wie `--validate`. Sie ist **keine Prozentangabe zur Featureparität**. Sie beschreibt die verfügbare Funktion, keine Zusage für alle Modelle, Kombinationen oder Daten. Die beiden Parser teilen nur **zwei exakte Optionsnamen**, `--help` und `--dataset`. Auch `--dataset` braucht einen anders aufgebauten Befehl. Nativ gibt es sechs Unterbefehle und 54 Optionsnamen einschliesslich `--help`.

## Wo die Lücken liegen

| Bereich | Ja | Teil | Fest | Fehlt |
|---|---:|---:|---:|---:|
| [Operationen und Ausführung](#operationen-und-ausführung) | 1 | 6 | 1 | 7 |
| [Datenbank und Anmeldung](#datenbank-und-anmeldung) | 4 | 5 | 0 | 2 |
| [Modelle, Daten und Selektion](#modelle-daten-und-selektion) | 0 | 7 | 0 | 7 |
| [Schlüssel, IDs und technische Spalten](#schlüssel-ids-und-technische-spalten) | 3 | 3 | 3 | 2 |
| [Abbildung und SQL-Namen](#abbildung-und-sql-namen) | 0 | 13 | 3 | 3 |
| [Constraints, Indizes und Metadaten](#constraints-indizes-und-metadaten) | 7 | 4 | 0 | 2 |
| [Aufzählungen](#aufzählungen) | 3 | 3 | 0 | 0 |
| [CRS, Geometrie und Rundung](#crs-geometrie-und-rundung) | 0 | 6 | 1 | 4 |
| [Validierung und Fehlerbehandlung](#validierung-und-fehlerbehandlung) | 0 | 0 | 1 | 7 |
| [Konfiguration, Skripte, Protokoll und Durchsatz](#konfiguration-skripte-protokoll-und-durchsatz) | 0 | 0 | 1 | 11 |

Für ili2gpkg sind 112 Optionsnamen relevant, für ili2pg 118. Gemeinsam genutzte Optionen werden in der obigen Tabelle einmal gezählt. Die grössten Gruppen fehlender Schalter betreffen Konfiguration, Betrieb und Validierung. Bei der Abbildung gibt es für viele Aufgaben bereits einen Ansatz, der nur in bestimmten Kombinationen funktioniert. Siehe auch [Aufrufbeispiel](#beispiel-für-einen-werkzeugwechsel) und [Abnahmetests](#wie-eine-freigabe-als-ersatz-geprüft-werden-kann).

## Aufrufe und Defaults

| Vertrag | ili2gpkg und ili2pg 5.5.2 | interlis-db |
|---|---|---|
| Start | `java -jar ili2gpkg-5.5.2.jar` bzw. `ili2pg-5.5.2.jar`, jeweils mit Bibliotheken | Installiertes Startskript, JPMS und Java 25. Das Modul-JAR allein hat keine `Main-Class`. |
| Operation | Schalter wie `--schemaimport` zwischen den Optionen. Ohne Argumente GUI. | Erstes Argument ist ein Verb wie `schemaimport`. Ohne Argumente Aufruffehler. |
| Auswahl | Modell aus Datei bzw. XTF ermittelbar. Export unter anderem allein über Dataset, Topics oder BIDs. | Mindestens ein explizites `--model` für jede DB-Operation. Schemaimport verlangt eine lokale ILI-Datei. |
| Listen | Etwa `--models 'A;B'`, `--baskets 'a;b'` oder ein Positionsargument `'eins.xtf;zwei.xtf'`. | `--model A --model B`, `--basket a --basket b`, mehrere einzelne Dateipfade. |
| Auflösung | Standardpfad mit `%ILI_FROM_DB`, `%XTF_DIR`, Modellrepository und `%JAR_DIR`. Unterstützung für MetaConfig und ilidata. | Beim Anlegen explizite Dateien, danach Kompilation aus gespeicherten Quellen. |
| Neue Tabellen | Smart1 sowie standardmässig aktivierte Strukturtransformationen, Pflichtspalten je Abbildung. | newClass, optionale Transformationen aus, `SqlNull=enable`. Smart1 und die explizite Aktivierung der Transformationen lassen sich nicht zusammen wählen. |
| Geometrien | Ohne expliziten oder modellierten CRS fehlt ggf. der Code. GeoPackage teilt mehrere Geometriespalten auf, PostGIS standardmässig nicht. | Dieselben Standardlayouts, zusätzlicher Fallback EPSG:2056. |
| Prüfung | Modellvalidierung standardmässig aktiv. Daten können beim Import und Export zurückgewiesen werden. | Separate Validierung. Die CLI prüft Protokoll und Speicherbarkeit. SQL-Constraints decken einen Teil der Modellregeln ab. |
| Rundung | Standardmässig gemäss Modell. | Beim geprüften MultiCoord blieben zusätzliche Stellen erhalten, wie mit `--disableRounding`. |
| Gewöhnliche IDs | Spaltenwahl und Verwendung separat. `--importBid`, `--importTid` und `--exportTid` sind standardmässig aus. | BID wird eingetragen, TID bei vorhandener Spalte. Export nutzt vorhandene IDs und generiert gegebenenfalls Ersatz. Fachliche OIDs gesondert betrachten. |
| Schemafortschreibung | Erneuter Schemaimport auf dasselbe Ziel möglich. | Explizit `--add-models`, keine Änderung existierender Fachtabellen. Neue Klassen übernehmen seit R04 auch die gespeicherte MultiPoint-Regel. |
| Fehler und Ausgabe | Unbekannter Schalter im Versuch Exit 1. Hilfe und Versionsausgabe auf stderr. | Aufruffehler 2, Operationsfehler 1, Abbruch 130. Hilfe auf stdout, `--version` fehlt. Kein gleichwertiges Referenzlog. |

Die Referenzdefaults stehen in [Ili2db.initDefaultConfig](https://github.com/claeis/ili2db/blob/4607cc3a1171ed8a885ed83076c197a12559b41f/src/ch/ehi/ili2db/base/Ili2db.java#L219-L244) und [Config](https://github.com/claeis/ili2db/blob/4607cc3a1171ed8a885ed83076c197a12559b41f/src/ch/ehi/ili2db/gui/Config.java#L617-L632). Der [native Parser](../../interlis-db/src/main/java/guru/interlis/db/Main.java#L273-L482) und [Ili2dbLayout](../../interlis-db/src/main/java/guru/interlis/db/Ili2dbLayout.java#L87-L165) liefern die Gegenprobe. Die Werte von bestehenden Schemata liest [DbSchemaReader](../../interlis-db/src/main/java/guru/interlis/db/DbSchemaReader.java#L703-L795). Dabei wird auch der Sender geprüft. Ein fremder Sender mit physisch ähnlichem Layout kann deshalb abgewiesen werden.

## Beispiel für einen Werkzeugwechsel

Diese Aufrufe zeigen das bewusst angeglichene Profil. Für die beiden Schemaimporte sind jeweils **neue** Dateien vorgesehen. Die Befehle laufen vom Projektstamm nach `./gradlew :interlis-db:installDist :interlis-db:downloadIli2dbReferences`. Das Beispiel verwendet das Referenz-ZIP und eine lokale Fixture.

```sh
work=$(mktemp -d)
unzip -q interlis-db/build/ili2db-reference/ili2gpkg-5.5.2.zip -d "$work/ref"
jar="$work/ref/ili2gpkg-5.5.2.jar"
cli=interlis-db/build/install/interlis-db/bin/interlis-db
data=interlis-db/src/dbTestSupport/resources

java -jar "$jar" --schemaimport --dbfile "$work/ref.gpkg" \
  --noSmartMapping --sqlEnableNull --defaultSrsAuth EPSG --defaultSrsCode 2056 \
  --createBasketCol --createTidCol --models OrderedInterop24 "$data/OrderedInterop24.ili"
"$cli" schemaimport --gpkg "$work/native.gpkg" --model OrderedInterop24 \
  --create-basket-col --create-tid-col "$data/OrderedInterop24.ili"

"$cli" import --gpkg "$work/ref.gpkg" --model OrderedInterop24 \
  --dataset demo "$data/OrderedInterop24.xtf"
java -jar "$jar" --export --dbfile "$work/ref.gpkg" --modeldir '%ILI_FROM_DB' \
  --dataset demo --exportTid --disableValidation "$work/ref.xtf"
"$cli" export --gpkg "$work/ref.gpkg" --model OrderedInterop24 \
  --dataset demo "$work/native.xtf"
```

Die Referenzvalidierung ist hier ausdrücklich für den Vergleich der Rollenkodierung ausgeschaltet. Der native Export schrieb acht `order_pos`-Attribute, der Referenzexport keines. Ein erfolgreicher Prozess allein belegt keine Wertgleichheit. Für einen Referenzimport mit Erhalt der gewöhnlichen Kennungen braucht es zusätzlich `--importTid --importBid`.

Für PostgreSQL wird beispielsweise `--dbhost localhost --dbport 5432 --dbdatabase gis --dbschema demo --dbusr editor` zu `--pg-url jdbc:postgresql://localhost:5432/gis --schema demo --user editor`. Die native CLI liest ein benötigtes Passwort aus `INTERLIS_DB_PASSWORD`. Ein Skript mit `--dbpwd` läuft nicht unverändert.

## Leseschlüssel für die Einzelmatrix

Massgeblich sind die Parser aus dem [Referenztag 5.5.2](https://github.com/claeis/ili2db/tree/4607cc3a1171ed8a885ed83076c197a12559b41f). Die Nummer nach dem Buchstaben ist die Quellzeile. **A** verweist auf [AbstractMain](https://github.com/claeis/ili2db/blob/4607cc3a1171ed8a885ed83076c197a12559b41f/src/ch/ehi/ili2db/AbstractMain.java#L75-L507), **G** auf [GpkgMain](https://github.com/claeis/ili2db/blob/4607cc3a1171ed8a885ed83076c197a12559b41f/ili2gpkg/src/ch/ehi/ili2gpkg/GpkgMain.java#L95-L107) und **P** auf [PgMain](https://github.com/claeis/ili2db/blob/4607cc3a1171ed8a885ed83076c197a12559b41f/ili2pg/src/ch/ehi/ili2pg/PgMain.java#L113-L148). Ein gemeinsamer Parserzweig bedeutet keine identische Wirkung auf beiden Backends. Zur Gegenprüfung dienten die ausgelieferten Hilfen und das [Referenzhandbuch](https://github.com/claeis/ili2db/blob/4607cc3a1171ed8a885ed83076c197a12559b41f/docs/ili2db.rst). Andere DB-Produkte, GUI-Felder, JVM-Optionen und reine INI-Schlüssel sind ausserhalb dieser CLI-Zählung.

- `[=B]` erlaubt den blossen Schalter oder ein angehängtes `=true` bzw. `=false` unabhängig von der Grossschreibung des Werts. Beispielsweise überspringt `--createTidCol=false` das Aktivieren der Spalte. `--importTid=false` setzt den Wert hingegen explizit zurück. Auch die Reihenfolge zählt. `--noSmartMapping` setzt mehrere Einstellungen zurück. Der native Parser kennt diese Bool-Syntax nicht.
- Grossgeschriebene Platzhalter stehen für das nächste Argument. Listen und mehrere `MODELL=CODE`-Paare werden in der Referenz als ein Argument übergeben. `--exportFetchSize` und `--importBatchSize` lesen die Zahl aus dem Folgeargument.
- Die Referenzhilfe nennt `--createTypeConstraints` im Plural. Der Parser akzeptiert nur den Singular. Die GeoPackage-Hilfe nennt `--dbschema`, der GeoPackage-Parser weist ihn zurück. `--attachmentsPath`, `--export3` und der veraltete Alias `--skipPolygonBuildingErrors` fehlen in beiden Hilfen. Diese Abweichungen sind in den Zählungen berücksichtigt.
- Bei der nativen CLI gelten die Schemaoptionen für `schemaimport`. Die Regeln zur Auswertung bestehender SETTINGS und Einschränkungen bei Erweiterungen stehen im [Datenbankprofil](database.md). Ein Gedankenstrich in der vierten Spalte bedeutet, dass es keinen eigenen Schalter gibt.

## Operationen und Ausführung

| ili2db 5.5.2 | Parser | Stand | interlis-db | Wirkung und Grenzen |
|---|---|---|---|---|
| `--schemaimport[=B]` | A157 | Teil | `schemaimport` | Lokale ILI-Datei und Modellauswahl erforderlich. Für vorhandene Schemata zusätzlich `--add-models`, nur additive Änderungen. |
| `--import[=B]` | A126 | Teil | `import` | FULL in ein bestehendes Schema. Unterschiede bei Prüfung, Namensauflösung, Rundung und IDs. |
| `--update[=B]` | A130 | Teil | `update` | Vollständiger Inhalt der gewählten Baskets, expliziter Datensatz und gespeicherte IDs. Kein inkrementeller XTF-Reader. |
| `--replace[=B]` | A138 | Teil | `replace` | Ersatz im benannten Datensatz. Seit [R02](../architecture/operations.md#bewusste-abweichungen) schützt der native Aufruf den Bestand bei einer und mehreren Dateien ohne Basket. ili2db entfernt ihn. |
| `--delete[=B]` | A134 | Teil | `delete` | Löscht den benannten Datensatz. Erfordert auch dessen Modelle. Eingehende Verweise verhindern die Löschung. |
| `--export[=B]` | A142 | Teil | `export` | FULL. Modellangabe auch bei Datensatz- oder Basketauswahl nötig. Abweichende IDs und Validierung. |
| `--validate[=B]` | A122 | Fehlt | — | Keine DB-Validierung. Eine separate XTF-Prüfung deckt den Befehl allein nicht ab. |
| `--exportMetaConfig[=B]` | A146 | Fehlt | — | Kein Export eines INI-Profils aus einem Schema. |
| `--export3` | A151 | Fehlt | — | Kein Export aus ili2db-3.x-Schemata. |
| `--doSchemaImport[=B]` | A460 | Fehlt | — | Schema und Import sind zwei eigenständige Transaktionen. Zwei CLI-Aufrufe sind kein atomarer Ersatz. |
| `--ver4-noSchemaImport[=B]` | A454 | Fest | `import` | Separates Schema ist bereits Voraussetzung. Veralteter Referenzschalter. |
| `--deleteData[=B]` | A169 | Fehlt | — | Keine Leerung aller betroffenen Tabellen vor Import. Andere Reichweite als `delete` und `replace`. |
| `--gui[=B]` | A119 | Fehlt | — | Keine GUI, auch nicht bei leerer Argumentliste. |
| `--help` | A507 | Ja | `--help` | Allein aufgerufen. Eigene Hilfe auf stdout, Referenz auf stderr. |
| `--version` | A490 | Fehlt | — | Referenz liefert die Version und Exit 0. Die native CLI liefert Exit 2. |

## Datenbank und Anmeldung

| ili2db 5.5.2 | Parser | Stand | interlis-db | Wirkung und Grenzen |
|---|---|---|---|---|
| `--dbfile DATEI` | G98 | Ja | `--gpkg DATEI` | GeoPackage. Neuanlage erwartet einen freien Pfad und Hardlink-Unterstützung. |
| `--gpkgMultiGeomPerTable[=B]` | G102 | Ja | `--gpkg-multi-geom-per-table` | Mehrere Geometriespalten in einer GeoPackage-Tabelle als Sonderprofil. |
| `--dbhost HOST` | P116 | Teil | `--pg-url URL` | Host in der JDBC-URL. Bei der Referenz standardmässig localhost. |
| `--dbport PORT` | P120 | Teil | `--pg-url URL` | Port in der JDBC-URL. Standardport 5432. |
| `--dbdatabase DB` | P124 | Teil | `--pg-url URL` | Datenbankname in der JDBC-URL. Kein separater Parameter. |
| `--dbusr BENUTZER` | P128 | Ja | `--user BENUTZER` | Bei PostgreSQL erforderlich. |
| `--dbpwd PASSWORT` | P132 | Teil | `INTERLIS_DB_PASSWORD` | Umgebungsvariable für PostgreSQL. Kein gleichnamiges Argument. |
| `--dbschema SCHEMA` | P136 | Teil | `--schema SCHEMA` | PostgreSQL verlangt explizites Schema. Neuanlage mit unquotiert nutzbarem Kleinbuchstabennamen. |
| `--oneGeomPerTable[=B]` | P140 | Ja | `--one-geom-per-table` | Sekundärtabellen bei mehreren Geometrien unter PostGIS. In GeoPackage bereits Standard. |
| `--setupPgExt[=B]` | P143 | Fehlt | — | PostGIS muss vorhanden sein. Für UUID-Defaults muss auch `uuid_generate_v4()` verfügbar sein. |
| `--dbparams DATEI` | A176 | Fehlt | — | Keine separate UTF-8-Datei für JDBC-Eigenschaften. Parameter in der PostgreSQL-URL ersetzen das Dateiformat nicht. |

## Modelle, Daten und Selektion

| ili2db 5.5.2 | Parser | Stand | interlis-db | Wirkung und Grenzen |
|---|---|---|---|---|
| `--modeldir PFADLISTE` | A87 | Teil | `--model-file DATEI` | Nur einzelne lokale Zusatzquellen bei Schemaimport. Kein Verzeichnis-, Repository- oder Platzhalterresolver der CLI. |
| `--models MODELLLISTE` | A91 | Teil | `--model NAME` | Wiederholen, explizit erforderlich. Kein `%XTF` oder implizites letztes Modell einer ILI-Datei. |
| `--dataset NAME` | A107 | Teil | `--dataset NAME` | Gleich geschrieben. Mehrfach nur bei Export. Erfordert Basket-Spalte und explizite Modellwahl. |
| `--baskets BIDLISTE` | A111 | Teil | `--basket BID` | Wiederholbar für Import, Update und Export. Export benötigt Basket-Spalte und eindeutige gespeicherte BIDs. |
| `--topics TOPICLISTE` | A115 | Teil | `--topic MODELL.TOPIC` | Wiederholbar. Eingabefilter mit BID kombinierbar. Export hat genau eine Auswahlart. |
| `--exportModels MODELLLISTE` | A95 | Teil | `--export-model NAME` | Basistopic-Projektion und 2.3-Übersetzungen im Profil. 2.4 verwendet das Original. |
| `--exportCrsModels MODELL` | A99 | Fehlt | — | Keine erzwungene CRS-Ausgabesprache. Bei Modellpaaren bestimmt das gespeicherte Topic die Ausgabe. |
| `--translation PAARE` | A472 | Fehlt | — | Externe INTERLIS-1-Zuordnung. Modelliertes `TRANSLATION OF` ist separat unterstützt. |
| `--ver3-translation[=B]` | A469 | Fehlt | — | Kein 3.x-Übersetzungsmodus. |
| `--ver4-translation[=B]` | A463 | Teil | — | Originalabbildung für Übersetzungen im Modell. Kein Moduswechsel. Referenzschalter veraltet. |
| `--ILIGML20[=B]` | A450 | Fehlt | — | Kein eCH-0118-2.0-Transfer. |
| `--attachmentsPath VERZEICHNIS` | A226 | Fehlt | — | Kein Pfad für die Ablage von Begleitdateien. |
| `--proxy HOST` | A476 | Fehlt | — | Keine konfigurierbaren HTTP-Modellabrufe. |
| `--proxyPort PORT` | A480 | Fehlt | — | Kein Proxy-Port. |

## Schlüssel, IDs und technische Spalten

| ili2db 5.5.2 | Parser | Stand | interlis-db | Wirkung und Grenzen |
|---|---|---|---|---|
| `--createBasketCol[=B]` | A442 | Ja | `--create-basket-col` | Legt `T_basket` an. Für Datensatzmutationen und bestimmte Topic-/CRS-Profile erforderlich. |
| `--createTidCol[=B]` | A421 | Ja | `--create-tid-col` | Legt die Spalte für gewöhnliche TIDs an. Konkrete OIDs haben eigene Regeln. |
| `--importTid[=B]` | A425 | Fest | `import` | Gewöhnliche TID wird bei vorhandener Spalte geschrieben. Referenz aktiviert das separat. |
| `--importBid[=B]` | A431 | Fest | `import` | Gelieferte BID wird gespeichert. Referenzschalter für gewöhnliche BIDs separat. |
| `--exportTid[=B]` | A428 | Fest | `export` | Nutzt gespeicherte TIDs, sonst synthetische ID für gewöhnliche Objekte. Kein Abschalten. |
| `--createDatasetCol[=B]` | A446 | Teil | `--create-dataset-col` | Indexierte `T_datasetname` mit Basket-Spalte. Unterstützt auch automatisch benannte Datensätze. |
| `--createStdCols[=B]` | A351 | Ja | `--create-std-cols` | Erstellung, Änderung und Benutzer. Update erhält die Erstellungszeit bestehender Zeilen. |
| `--createImportTabs[=B]` | A348 | Teil | `--create-import-tabs` | Statistik pro Datei und Basket. Schreiben nur im Profil mit Basket-Spalte. |
| `--t_id_Name NAME` | A355 | Teil | — | Abweichender Primärschlüssel aus SETTINGS beim Transfer. Keine Wahl bei Neuanlage und Erweiterung. |
| `--idSeqMin LONG` | A359 | Fehlt | — | Keine konfigurierbare Untergrenze der PostgreSQL-Sequenz. |
| `--idSeqMax LONG` | A363 | Fehlt | — | Keine konfigurierbare Obergrenze der PostgreSQL-Sequenz. |

## Abbildung und SQL-Namen

| ili2db 5.5.2 | Parser | Stand | interlis-db | Wirkung und Grenzen |
|---|---|---|---|---|
| `--noSmartMapping[=B]` | A277 | Fest | `schemaimport` | Natives Ausgangsprofil ist newClass ohne optionale Strukturtransformationen. Nullbarkeit und CRS separat abgleichen. |
| `--smart1Inheritance[=B]` | A281 | Teil | `--inheritance smart1` | Seit R06 auch Links vor ihren Zielen im Referenzschema. Explizite Strukturtransformationen und Bogensegmentierung mit Smart1 abgewiesen. |
| `--smart2Inheritance[=B]` | A285 | Teil | `--inheritance smart2` | Konkrete Tabellen. Einschränkungen bei JSON, Pflichtprüfungen und Erweiterungen. |
| `--coalesceCatalogueRef[=B]` | A289 | Teil | `--coalesce-catalogue-ref` | CHBase V1 in newClass und Smart2, einschliesslich alternativer Smart2-Ziele. |
| `--coalesceMultiSurface[=B]` | A293 | Teil | `--coalesce-multi-surface` | Kompakte XY-/XYZ-Strukturen in newClass und Smart2. |
| `--coalesceMultiLine[=B]` | A297 | Teil | `--coalesce-multi-line` | MultiLine und MultiDirectedLine in newClass und Smart2. |
| `--coalesceMultiPoint[=B]` | A301 | Teil | `--coalesce-multi-point` | Markierte XY-/XYZ-Punktstrukturen in newClass und Smart2, auch bei `--add-models`. |
| `--coalesceArray[=B]` | A305 | Teil | `--coalesce-array` | Markierte Arrays in newClass und Smart2. GeoPackage als JSON, PostgreSQL als typisiertes Array. |
| `--coalesceJson[=B]` | A309 | Teil | `--coalesce-json` | Markierte JSON-Werte bei Neuanlage in newClass, auch kombiniert mit EXPAND. |
| `--expandStruct[=B]` | A313 | Teil | `--expand-struct` | Markierte Strukturen in newClass und Smart2. Einschränkungen bei Enum-Optionen und Textprofil. |
| `--expandMultilingual[=B]` | A317 | Teil | `--expand-multilingual` | CHBase V1/V2. Basistext und Sprachspalten de, fr, rm, it, en. |
| `--expandLocalised[=B]` | A321 | Teil | `--expand-localised` | CHBase V1/V2. Basistext und Sprachspalte. |
| `--disableNameOptimization[=B]` | A375 | Fehlt | — | Keine erzwungene volle Qualifikation bei Neuanlage. |
| `--nameByTopic[=B]` | A379 | Fehlt | — | Kein erzwungener Topic-Präfix. |
| `--nameLang SPRACHE` | A103 | Fehlt | — | Keine Sprachwahl für SQL-Namen. XTF-Übersetzung ist davon unabhängig. |
| `--maxNameLength LÄNGE` | A383 | Fest | — | Namensvergabe mit Grenze 60, entsprechend dem Referenzstandard. Keine Wahl der Länge. |
| `--sqlEnableNull[=B]` | A391 | Fest | `schemaimport` | Standard ist nullable. Die Gegenrichtung `--sql-not-null` hat Profilgrenzen. |
| `--sqlColsAsText[=B]` | A387 | Teil | `--sql-cols-as-text` | Einfache Attribute als Text. Für defekte Lexeme zusätzlich `import --raw-scalar-text`. Keine Kombination mit Enum-Optionen oder EXPAND. |
| `--sqlExtRefCols[=B]` | A395 | Teil | `--sql-ext-ref-cols` | Text-REF für unterstützte externe Attribute und Rollen. XTF-2.3-Ziel-BID geht dabei verloren. |

## Constraints, Indizes und Metadaten

| ili2db 5.5.2 | Parser | Stand | interlis-db | Wirkung und Grenzen |
|---|---|---|---|---|
| `--createFk[=B]` | A325 | Ja | `--create-fk` | Aufgeschobene Fremdschlüssel, auch für unterstützte Rollen, Fragmente und Hilfstabellen. |
| `--createFkIdx[=B]` | A329 | Ja | `--create-fk-idx` | Indizes auf Verweisen. Unabhängig von der FK-Erzeugung. |
| `--createGeomIdx[=B]` | A371 | Ja | `--create-geom-index` | RTree samt Triggern in GeoPackage, GiST in PostGIS. |
| `--createTypeDiscriminator[=B]` | A367 | Ja | `--create-type-discriminator` | Erzwingt T_Type auf Wurzeltabellen auch mit einem konkreten Typ. |
| `--createTypeConstraint[=B]` | A497 | Ja | `--create-type-constraint` | Prüft vorhandene T_Type-Spalten. Parser verlangt Singular. |
| `--createUnique[=B]` | A333 | Teil | `--create-unique` | Direkte, unbedingte Schlüssel auf einer Tabelle. UNIQUE (BASKET) mit Basket-Spalte, im geprüften Fall weiter als die Referenz. |
| `--createNumChecks[=B]` | A336 | Teil | `--create-num-checks` | Direkte Ganzzahl- und Festkommaspalten. Grenzen der Dezimalchecks wie bei der Referenz in Binary64. |
| `--createTextChecks[=B]` | A339 | Ja | `--create-text-checks` | PostGIS prüft Text. In GeoPackage wird die Einstellung gespeichert. |
| `--createDateTimeChecks[=B]` | A342 | Ja | `--create-date-time-checks` | PostGIS prüft Zeitbereiche. In GeoPackage wird die Einstellung gespeichert. |
| `--createMandatoryChecks[=B]` | A345 | Teil | `--create-mandatory-checks` | Bei nullable inaktiv. In PostGIS nur für bestimmte strikte newClass-Layouts aktiv. |
| `--createMetaInfo[=B]` | A484 | Teil | `--create-meta-info` | Modellmetadaten, Rollen und Kardinalitäten im Profil, kein externer TOML-Import. |
| `--createNlsTab[=B]` | A487 | Fehlt | — | Keine NLS-Hilfstabelle für übersetzte Modellelemente. |
| `--iliMetaAttrs DATEI` | A493 | Fehlt | — | Kein Laden zusätzlicher Meta-Attribute aus TOML. |

## Aufzählungen

| ili2db 5.5.2 | Parser | Stand | interlis-db | Wirkung und Grenzen |
|---|---|---|---|---|
| `--createSingleEnumTab[=B]` | A253 | Ja | `--create-single-enum-tab` | Zentrale T_ILI2DB_ENUM. Bei gemeinsam genutzten Spalten können Erweiterungscodes fehlen. |
| `--createEnumTabs[=B]` | A257 | Ja | `--create-enum-tabs` | Eigene Tabelle pro Definition. Die Spaltenkodierung bleibt separat wählbar. |
| `--createEnumTabsWithId[=B]` | A261 | Teil | `--create-enum-tabs-with-id` | Lookup-IDs, Einschränkungen bei geteilten Spalten und erweiterten Inline-Enums. |
| `--createEnumTxtCol[=B]` | A265 | Teil | `--create-enum-txt-col` | Zusätzliche Texte für skalare Enums und Boolean. Bei expandierten Feldern eingeschränkt. |
| `--createEnumColAsItfCode[=B]` | A269 | Teil | `--create-enum-col-as-itf-code` | Numerische Enum-Codes, Einschränkungen bei Erweiterungen. Kein ITF-Dateileser. |
| `--beautifyEnumDispName[=B]` | A273 | Ja | `--beautify-enum-disp-name` | Unterstriche im abgeleiteten Anzeigenamen werden Leerzeichen. Explizite Labels haben Vorrang. |

## CRS, Geometrie und Rundung

| ili2db 5.5.2 | Parser | Stand | interlis-db | Wirkung und Grenzen |
|---|---|---|---|---|
| `--defaultSrsAuth AUTH` | A199 | Fest | — | Nur EPSG. Die Referenz akzeptiert auch andere Behörden und den speziellen Wert `NULL`. |
| `--defaultSrsCode CODE` | A207 | Teil | `--default-epsg CODE` | Positiver EPSG-Code, nativ ohne Angabe 2056. Referenz hat keinen festen Standardcode. |
| `--modelSrsCode PAARE` | A211 | Teil | — | Liest gespeicherte modellspezifische Fallbacks. Kein Parameter zur Neuanlage. Modell-Metaattribute sind ein anderer Mechanismus. |
| `--multiSrs[=B]` | A215 | Teil | `--multi-srs` | EPSG-Suffixe, mehrere CRS und aufgeschobene Domänen im Profil. Varianten mit wechselndem Basket-CRS brauchen nullable. |
| `--domains ZUORDNUNG` | A218 | Fehlt | — | Kein Überschreiben der gespeicherten generischen Domänen beim Export. |
| `--altSrsModel A=B` | A222 | Teil | `--alt-srs-model A=B` | Mit `--multi-srs` und einem Originalmodell. Strukturidentische flache 2.3-Modelle im Profil. |
| `--strokeArcs[=B]` | A399 | Teil | `--stroke-arcs` | Linearisierung von XY-Linien und -Flächen in newClass und Smart2. Keine allgemeine XYZ-Segmentierung. |
| `--disableRounding[=B]` | A244 | Teil | — | Keine Umschaltung. Geprüfte MultiCoord-Werte bleiben wie beim deaktivierten Referenzrunden erhalten. SQL-Typen können Präzision ändern. |
| `--disableBoundaryRecoding[=B]` | A247 | Fehlt | — | Keine konfigurierbare Korrektur sich berührender Randlinien. |
| `--skipPolygonBuilding[=B]` | A403 | Fehlt | — | Kein Import von ITF-Linientabellen anstelle von Polygonen. |
| `--keepAreaRef[=B]` | A417 | Fehlt | — | Keine ITF-AREA-Referenzpunktspalte. |

## Validierung und Fehlerbehandlung

| ili2db 5.5.2 | Parser | Stand | interlis-db | Wirkung und Grenzen |
|---|---|---|---|---|
| `--validConfig DATEI` | A230 | Fehlt | — | Keine Validatorkonfiguration in der DB-CLI. |
| `--disableValidation[=B]` | A238 | Fest | — | Keine integrierte Modellvalidierung. XML-, Protokoll-, Speicher- und SQL-Prüfungen bleiben aktiv. |
| `--disableAreaValidation[=B]` | A241 | Fehlt | — | Keine selektive Abschaltung der AREA-Prüfung. |
| `--forceTypeValidation[=B]` | A250 | Fehlt | — | Keine Steuerung der Typprüfung bei abweichenden Validierungsregeln. |
| `--skipReferenceErrors[=B]` | A411 | Fehlt | — | Unauflösbare numerische Ziele können den Import abbrechen. Externe Textspalten ändern das Schema. |
| `--skipGeometryErrors[=B]` | A414 | Fehlt | — | Kein allgemeiner Modus zum Überspringen von Geometriefehlern. |
| `--skipPolygonBuildingErrors[=B]` | A407 | Fehlt | — | Veralteter Alias von `--skipGeometryErrors` im Referenzparser. |
| `--plugins VERZEICHNIS` | A503 | Fehlt | — | Kein Verzeichnis für Funktions-Plugins. |

## Konfiguration, Skripte, Protokoll und Durchsatz

| ili2db 5.5.2 | Parser | Stand | interlis-db | Wirkung und Grenzen |
|---|---|---|---|---|
| `--metaConfig DATEI` | A234 | Fehlt | — | Keine INI-, Basisprofil- oder ilidata-Auflösung. |
| `--preScript DATEI` | A161 | Fehlt | — | Keine SQL-Ausführung vor der Operation. |
| `--postScript DATEI` | A165 | Fehlt | — | Keine SQL-Ausführung nach der Operation. |
| `--createscript DATEI` | A184 | Fehlt | — | Kein DDL-Skriptexport, auch nicht im alleinigen Skriptmodus. |
| `--dropscript DATEI` | A180 | Fehlt | — | Kein DROP-Skriptexport. |
| `--log DATEI` | A188 | Fehlt | — | Keine Logdatei im Referenzformat. |
| `--logtime` | A192 | Fehlt | — | Keine Zeitstempeloption für Logs. |
| `--xtflog DATEI` | A195 | Fehlt | — | Kein XTF-Fehlerprotokoll. |
| `--verbose` | A500 | Fehlt | — | Keine ausführlichen Validierungsresultate. |
| `--trace[=B]` | A173 | Fehlt | — | Keine Trace-Option. |
| `--exportFetchSize INT` | A434 | Fest | — | Fest 256 in den gepufferten PostGIS-Abfragen von DbTransfer. Keine allgemeine Einstellung. |
| `--importBatchSize INT` | A438 | Fehlt | — | Wiederverwendung von PreparedStatements, kein wählbares JDBC-Batching im Datenimport. |

## Umgekehrte Richtung

Für diese nativen Optionen gibt es keine einfache Rückübersetzung als einen einzelnen Referenzschalter.

| Nativ | Entsprechung bei der Referenz |
|---|---|
| `--add-models` | Erneuter Schemaimport mit existierendem Ziel. Der native Weg hat engere Schutzregeln für bereits bestehende Tabellen. |
| `--model-file` | Explizite Quelle in der lokalen Kompilation. Die Referenz findet zusätzliche Modelle unter anderem über `--modeldir`. |
| `--raw-scalar-text` | Nativ nur bei Import in ein Textschema für ausgewählte direkt gespeicherte Skalare. Weder `--disableValidation` noch `--sqlColsAsText` allein beschreibt die ganze Wirkung. |
| `--sql-not-null` | Im passenden Fall die Referenz ohne `--sqlEnableNull` aufrufen. Strict-Layouts einzeln prüfen. |
| `--pg-url` | Auf Host, Port, DB und ggf. JDBC-Einstellungen aufteilen. Die CLI bildet nicht jede mögliche URL-Variante direkt ab. |

## Wie eine Freigabe als Ersatz geprüft werden kann

Ein Kompatibilitätsmodus muss ein unverändertes Argumentfeld verarbeiten können. Darunter fallen auch typische Aufrufe wie `--export --dataset demo --dbfile data.gpkg result.xtf`, in denen Modell und Übersetzungen erst aus der Datenbank hervorgehen. Das reine Umschreiben von Schaltern kann keine fehlende Modellauflösung, Validierung oder Transaktionsgrenze ersetzen.

| Abnahmetest | Beobachtbare Kriterien |
|---|---|
| Starter und Argumente | Nur die Distribution austauschen. Gleicher Aufruf, gleiche Dateiauswahl und gleiche Bedeutung von Defaults, booleschen Werten und Listen. Hilfe, Version, Logkanal und Exitcode vergleichen. |
| Schema | Leeres Ziel mit Referenzdefaults, ausdrücklich konfiguriertes Profil und Erweiterung getrennt prüfen. SETTINGS, TRAFO, Klassen, Spalten, Constraints, Geometrieregistrierung und Sequenzen vergleichen. |
| Import und Export | Auf Kopien derselben DB beide Werkzeuge mit identischen Argumenten starten. SQL-Werte und unabhängige XTF-Auswertung mit TID, BID, Rollen, Reihenfolge, Rundung und Leerwerten vergleichen. |
| Mutationen | Unveränderte Schlüssel nach Update, betroffene Baskets, Löschumfang, Referenzen und Statistik prüfen. Bei späten Fehlern den Altbestand, bei Exportfehlern die Zieldatei vergleichen. |
| Bewusste Ausnahme | Den betroffenen Aufruf, beobachteten Unterschied, Grund, Entscheidung und einen Test festhalten. Einen nicht unterstützten Schalter vor jeder Mutation ablehnen. |

**Geltungsbereich.** Der Vergleich betrifft CLI und Datenaustausch von ili2gpkg und ili2pg. Das Referenzprojekt bietet ausserdem weitere Backends, INTERLIS 1/ITF, GML, die GUI und die Java-Aufrufoberfläche unter `ch.ehi.ili2db`. Das [DB-Modul](../../interlis-db/src/main/java/module-info.java) exportiert keine entsprechende Java-API. Das ist für eingebettete Java-Aufrufer eine eigene Migrationsfrage. Eine Ausnahme von der angestrebten Parität ist damit noch nicht beschlossen.
