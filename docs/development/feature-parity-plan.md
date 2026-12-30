# Vom Stand nach N zum Drop-in-Replacement für ili2db

**Ausgangsmessung vom 29. Dezember 2026 · interlis-db `9168f4c` · Referenz 5.5.2**

**O bis V sind umgesetzt.** Die [Mischtests](testing.md#etappe-o) und die [CRS-Gegenproben](testing.md#etappe-r) prüfen den Werkzeugwechsel. Die [Transferreihe S](parity-s/README.md) zeigt bei 297 von 306 Varianten mit erfolgreichem Referenzimport gleichwertige Ergebnisse. Neun Varianten sind bewusst ausgeschlossen. Der [Optionsnachweis](../usage/ili2db-process.md) umfasst nach den [Betriebsaufträgen in T](testing.md#etappe-t) 111 von 120 Namen, davon 104 von 112 für GeoPackage und 109 von 118 für PostGIS. Das ist noch keine allgemeine Austauschfreigabe. [U](parity-u/README.md) prüft vollständige Einsatzprofile. Java 25 bleibt Voraussetzung.

Der Massstab ist ein vollständiger Auftrag. Wir tauschen das entpackte Verzeichnis am selben Pfad aus. Argumente, Konfiguration, Arbeitsverzeichnis, Laufzeit und Datenbank bleiben gleich. Das Original muss danach ohne Migration wieder übernehmen können. GeoPackage und PostGIS haben für INTERLIS 2.3 und 2.4 gleichen Vorrang. [DuckDB](parity-v/README.md) behält die bisherigen 48 Kombinationen und ergänzt Prüfungen für bestehende Schemata, SQL-Namen, Betrieb und weitere XY-Geometrien.

## Ausgangslage nach N

| Nachweis | GeoPackage | PostGIS | Aussage |
|---|---:|---:|---|
| [Schemaanlage](parity-i/schema.csv) | 151/151 | 151/151 | Erfolgreiche Neuanlagen des Originals, die auch dem Ersatz gelingen |
| [Physischer Katalog](parity-i/README.md) | 32/151 | 60/151 | Alle verglichenen Merkmale gleich |
| [Import mit Validierung](parity-j/transfer.csv) | 147/153 | 147/153 | Erfolgreiche Importe des Originals, die auch dem Ersatz gelingen |
| [Lesen des Originalimports](parity-j/README.md) | 151/153 | 151/153 | Ersatz kann exportieren, unabhängig vom Inhaltsvergleich |
| [Vergleich in beiden Richtungen](parity-j/transfer.csv) | 146/153 | 147/153 | Alle vier Vergleiche von Exporten und unabhängigen Importen ergeben `gleich` |
| [CLI-Optionen](../usage/ili2db-process.md) | 88/112 | 95/118 | Mindestens ein Prozessvergleich je Optionsname |
| [Neue gezielte Gegenproben](parity-after-n/README.md) | 12/23 | 12/23 | Ersatz meldet wie das Original Erfolg. Bewusst auf Lücken ausgerichtete Auswahl |

Die Reihen haben verschiedene Nenner. I prüfte 81 ILI-Dateien in zwei Profilen und zwölf zusätzliche Aufrufe je Datenbank. 46 der insgesamt 348 Referenzanlagen scheiterten und zählen nicht als Erfolg. J prüfte 89 XTF-Dateien in zwei Profilen. Die acht Zusatzfälle mit abgeschalteter Validierung sind oben ausgenommen. Die beiden Profile sind Standard und `--noSmartMapping --sqlEnableNull --defaultSrsAuth EPSG --defaultSrsCode 2056`. Ein Test mehrerer Varianten derselben Lieferung ist kein Nachweis für weitere Modelle.

* **Physische Gleichheit.** Von 210 abweichenden Anlagen unterscheiden sich 186 ausschliesslich bei Metadatenschlüsseln und Indizes. Bei weiteren 21 registriert GeoPackage zusätzliche Geometrieerweiterungen, bei zwei weicht der SQL-Text ab. Bei einer PostGIS-Anlage (`ReferenceExt24`) sind zwei Spalten in Hilfstabellen anders geordnet. Die [Entscheidungen aus I](parity-i/README.md) bleiben sichtbar. Indexpräfixe und positionale SQL-Zugriffe können relevant sein. Die wechselnde Schlüsselreihenfolge des Originals künstlich nachzubauen hat geringe Priorität.
* **Werkzeugwechsel.** [K](parity-k/README.md) prüft Änderungen an Beständen. [M](parity-m/README.md) dokumentiert 16 Auftragsfolgen einschliesslich Fehler, Rollback und Wiederholung sowie Transfers mit 100 000 einfachen Objekten. Alle 184 Prozesse endeten wie erwartet. Für komplexe Geometrien und Referenzgraphen fehlt der Volumennachweis.
* **Aktualität.** I und J sind die letzten vollständigen Vergleichsreihen ihrer Etappen. M wiederholte zehn der 89 XTF-Lieferungen. [N](parity-n/README.md) meldet 1 716 bestandene Tests und fünf ausgelassene optionale Tests. Für diesen Plan wurden die Tabellen neu ausgewertet und die [23 Aufrufe](parity-after-n/probes.csv) je Datenbank separat gemessen. Eine vollständige Wiederholung auf dem Stand N steht aus.
* **Betrieb.** Die [Startprobe](parity-m/runtime.csv) zeigt eine harte Grenze. Das Original startet auch unter Java 17 und 21, der Ersatz benötigt Java 25. Für einen Auftrag mit älterer JVM ist der Austausch heute ausgeschlossen.

## Priorisierter Plan O bis V

P0 beseitigt reproduzierte Blocker für Bestände und bereits angebotene Funktionen. P1 schliesst weitere Lücken im XTF-Profil. P2 erweitert anschliessend DuckDB. Jede Etappe liefert die Funktion, die Mischtests beider Werkzeuge und den aktualisierten Optionsnachweis zusammen.

### O · P0 · Schema erneut anwenden und ergänzen

**Erster Test.** Das Original legt `Places` an und importiert `Bern`. Auf je einem frischen solchen Bestand denselben Schemaimport wiederholen, `Simple23.ili` ergänzen oder `--import --doSchemaImport --models Simple23` mit `Simple23a.xtf` ausführen. Heute scheitern alle sechs Ersatzaufrufe. Nach einer Ergänzung durch das Original kann der Ersatz bereits importieren.

* In [Ili2dbCli](../../interlis-db/src/main/java/guru/interlis/db/Ili2dbCli.java) und [DatabaseApplication](../../interlis-db/src/main/java/guru/interlis/db/DatabaseApplication.java) Neuanlage, kompatible Wiederholung, additive Ergänzung und Konflikt unterscheiden. Für kompatible Starter die vorhandene Logik aus `StoredLayout`, `SchemaDelta` und dem nativen `--add-models` verwenden. Der Nutzer braucht keinen neuen Schalter.
* Vorhandene Namen, SETTINGS, Modellquellen und Bindungen prüfen. Die Einschränkungen der nativen Erweiterung für Smart-Mapping und Pflichtspalten mit dem Referenzkatalog abgleichen. Keine automatische Änderung bestehender Fachspalten. Ergänzung und kombinierter Import gehören in dieselbe Transaktion.

**Abnahme.** `repeat`, `more` und `combined` bestehen auf beiden Datenbanken, auch mit vertauschten Werkzeugen. Das Original liest anschliessend beide Modelle, die alte ID bleibt erhalten und `classa1.attr1` enthält beim Import `gugus`. Konflikt, geänderte Modellquelle, fremde Tabelle und später XTF-Fehler hinterlassen weder Teilschema noch geänderte Fach- oder Registerdaten. Der korrigierte Auftrag gelingt.

### P · P0 · Lücken bei bekannten Optionen und Originalbeständen schliessen

Vier Fälle aus den [Gegenproben](parity-after-n/README.md) als feste Regressionstests aufnehmen. Die ersten drei betreffen die Abbildung, der vierte den Rückweg.

| Fall | Zu klärende Regel | Abnahme |
|---|---|---|
| `AssocNtoN_Extended` | Identität und Vererbung des Links `Gebaeude_BesitzerIn` | Links, Ziel-IDs und Typdiskriminator über SQL und beide Leser prüfen |
| `UniqueIndex24` mit `--createUnique --multiSrs` | Die Prüfung in `SchemaPlan.requiredColumns` scheitert am optionalen `ClassA.attr2` mit zwei CRS | Nullbarkeit und eindeutige Schlüssel je CRS mit dem Original vergleichen, gültige und ungültige Belegung testen |
| `Enum23b` mit `--sqlColsAsText --createEnumTabs` | Vorrang der Textabbildung und tatsächliche Enum-Tabellen | Spaltentypen, Codes und Metadaten sowie beide Importe prüfen |
| `EnumOkA;EnumOkB` | `INHERITANCE` für `Basis.Struct2` aus Originalbestand und Modellliste im XTF-Header | Beide Leser exportieren beide Bestände mit der angeforderten Modellliste, denselben BIDs, TIDs und Strukturen |

**Abnahme.** Die Gegenproben `mix`, `generics`, `AssocNtoN_Extended` und `exportRef` bestehen auf beiden Backends. `exportDB` muss zusätzlich den Headervergleich bestehen. Die zehn mit passender Modellwahl und Optionen ausführbaren Referenzanlagen aus den bisherigen Fehlerfällen bleiben als eigene Reihe erhalten. Beschädigte Metadaten müssen weiterhin scheitern.

### Q · P1 · Physische Namen und übersetzte Modelle

`--disableNameOptimization`, `--maxNameLength`, `--nameLang`, `--createNlsTab` und `--iliMetaAttrs` über dieselbe Namensplanung für Anlage und Ergänzung abbilden. Mit `Simple23`, `UniqueIndex24` und `EnumOk` beginnen. Für lange Namen, gleiche Präfixe, Sprachreihenfolge, reservierte Wörter und widersprüchliche externe Metadaten jeweils die Referenzwirkung erheben. Beim Lesen gelten die gespeicherten Zuordnungen.

**Abnahme.** `plain`, `limited`, `transnames` und `nls` bestehen auf beiden Datenbanken. Alle elf heute abgewiesenen Aufrufe je Datenbank aus der Zusatzreihe sind damit abgedeckt. SQL-Namen, Fremdschlüssel, Indizes, CLASSNAME, ATTRNAME und Übersetzungstabellen vergleichen. Ein bestehender SQL-Join und ein Originalexport funktionieren nach dem Wechsel unverändert.

### R · P1 · CRS und Domänen durchgängig unterstützen

`--modelSrsCode`, `--domains`, `--altSrsModel` und `--exportCrsModels` zusammen mit `--multiSrs` prüfen. Die vorhandene Paarzuordnung in `DbCrsPair` als Ausgangspunkt nehmen. An `CrsCoord23`, `MultiCrs24` und `GenericValueRanges24` die Rangfolge von Optionen, Modellangaben, generischen Domänen und gespeicherten Einstellungen bestimmen.

**Abnahme.** Beide Erzeuger und Leser stimmen bei Geometriespalten, SRID, Dimension, Koordinaten, Basket-Domänen und Modellnamen im Export überein. Falsche oder mehrdeutige Zuordnungen scheitern vor dem Schreiben. Keine stillschweigende Umdeklaration eines CRS.

### S · P1 · Die 13 offenen Varianten aus J entscheiden

* Viermal `MultiSurfaceArea24` blockieren berührende Ringe den Import und das Lesen des Originals. Geometrie vor und nach der Grenzkorrektur vergleichen. `--disableBoundaryRecoding`, `--skipGeometryErrors` und `--forceTypeValidation` mit gültigen und tatsächlich fehlerhaften Gegenbeispielen testen. Die Validierung bleibt standardmässig aktiv.
* Achtmal `BagOfPrimTypes24` und `ListOfPrimTypes24` verliert das Original beim Rückweg den zweiten Punkt von `Attr8`. Prüfen, ob beide Werkzeuge beide Punkte mit derselben Ablage erhalten können. Sonst den expliziten Abbruch mit Rollback beibehalten. XML-Fragmente in `Attr5` nach dem Parsen vergleichen.
* Einmal `MultipleGeomAttrsExtendedClass_a` fehlen dem Original im angeglichenen GeoPackage-Export die geerbte Linie und Fläche. Eingabewerte erhalten und die Auswirkung des Rückwechsels dokumentieren. Separat bleibt `ExpandStruct24a` im angeglichenen Profil wegen der fehlenden Spalte `farben0_t_type` bereits beim Original eingeschränkt.

**Abnahme.** Alle 306 Varianten mit erfolgreichem Referenzimport erneut vergleichen. Jeden Restfall als gleichwertig, bewusst ausgeschlossen oder offen ausweisen. Zusätzlich `--skipReferenceErrors` mit fehlenden, verspäteten und mehrdeutigen Zielen prüfen. Keine verwaisten Referenzen und kein stiller Datenverlust. Ein ausgeschlossener Job bleibt aus der Austauschzusage herausgenommen.

### T · P1 · Bestehende Betriebsabläufe abdecken

* `--createscript` und `--dropscript` aus demselben Schemaplan ableiten. Erzeugtes SQL auf einer leeren zweiten Datenbank ausführen, Originalimport und Export prüfen. Rückbau muss fremde Objekte erhalten.
* Bei `--attachmentsPath` Dateipfade, Kollisionen, Abbruch und Wiederholung prüfen. Bei Repositorys, MetaConfig und Validierung die [Teilprofile aus L](parity-l/README.md) anhand realer Jobs erweitern. Priorität haben `ch.interlis.referenceData`, Suchreihenfolge, `--validConfig` und die Wiederverwendung von `--exportMetaConfig`. Die Referenz schreibt hier auch `disableValidation=true`. Den wirksamen Prüfmodus beim Folgeimport ausdrücklich testen.
* GeoPackage akzeptiert im Original `--idSeqMin` und `--idSeqMax` ohne wirksame Begrenzung. Nach Gegenprobe dieselben gültigen Parameter und Fehlerfälle übernehmen und die Wirkung dokumentieren. PostGIS muss weiterhin echte Sequenzgrenzen durchsetzen.

**Abnahme.** Je ein vollständiger Konfigurations-, Skript- und Anhangsauftrag mit Fehler und Wiederholung pro Anbieter. Exitcode, stdout, stderr, Logdateien, SQL und erzeugte Dateien prüfen. Bei interlis-db die von Skripten ausgewerteten Signale angleichen. Compiler- und Validatorausgaben bleiben unverändert.

### U · P1 · Austausch für benannte Einsatzprofile freigeben

**Ab O mitführen.** Java 25 als heutige Voraussetzung ausweisen. Für Zielumgebungen mit Java 17 oder 21 früh die niedrigste gemeinsame Laufzeit von DB, Compiler, Transfer, Validator und Treibern prüfen. Wenn eine ältere JVM erforderlich ist, das gesamte ausgelieferte Paket damit testen. Der Build bleibt auf JDK 25. Bis zum Nachweis gilt die Einschränkung weiter.

Den [bestehenden CI-Lauf](../../.github/workflows/database-tests.yml) um einen getrennten, wiederholbaren Vergleich vor einer Freigabe ergänzen. Die vollständigen Matrizen aus I und J, die Zusatzreihe, [JobExchangeTest](../../interlis-db/src/dbInteropTest/java/guru/interlis/db/JobExchangeTest.java) und die [DB-Suiten](testing.md) mit denselben Archiven ausführen. Den normalen JVM-Check dienstfrei halten. Erwartungswerte nur nach erklärtem Vergleich ändern.

Unter `test/data` des Referenz-Tags liegen 128 ILI- und 139 XTF-Dateien. 47 bzw. 50 Pfade fehlen in I bzw. J. Darunter sind auch Abhängigkeiten, Mehrfachkopien und andere Sprachversionen. Die Dateien den ursprünglichen Testaufträgen zuordnen. Ausführbare 2.3/2.4-Fälle wie Katalogreferenzen, mehrteilige Lieferungen und CRS-Varianten in die jeweilige Vergleichsreihe aufnehmen. Ein fehlender Pfad allein belegt keine Funktionslücke.

**Abnahme.** Für jeden freigegebenen Job je Backend mindestens einen Wechsel Original → Ersatz → Original und die Gegenrichtung nachweisen. Einen komplexen Volumenfall mit mehreren Baskets, Geometrien, Vorwärtsreferenzen und spätem Fehler ergänzen. Bestehende Jobskripte mit Version, Argumenten, Eingaben und erwarteten Ausgaben aufnehmen. Korpuslücken und Referenzfehler getrennt ausweisen. Keine ungeklärte Abweichung innerhalb des freigegebenen Profils.

### V · P2 · DuckDB erweitern

[N](parity-n/README.md) belegt 48 Kombinationen für ausgewählte XY-Jobs. Vor V hatten von [112 Optionen](../usage/ili2duckdb-5.5.2.md) 32 einen Prozessbeleg, 52 nur einen Parsernachweis und 28 waren ausgeschlossen. [V](parity-v/README.md) erreicht 52 Prozessnachweise, 39 Parsernachweise und 21 Ausnahmen. Zuerst die in O bis U tatsächlich benötigten Varianten mit DuckDB wiederholen, dann Layout-Ergänzung, Arrays und weitere Geometrien prüfen.

**Abnahme.** Die bisherigen 48 Kombinationen bleiben grün. Neue Zusagen brauchen Katalog-, SQL-, XTF- und Rückwechselprüfung einschliesslich Dateisperre und Rollback. XYZ bleibt ausgeschlossen, solange der Rückweg die Z-Koordinate verliert. `--strokeArcs` und die fehlende physische FK-Erzwingung bleiben im Profil sichtbar.

## Was bewusst ausserhalb des nächsten Ausbaus bleibt

Von den 120 Namen der [Optionsmatrix](../usage/ili2db-process.md) sind nach Q noch 18 auf beiden Datenbanken ausgenommen. R bis T behandeln davon neun. Acht Ausnahmen bleiben bestehen. Die Installation von Erweiterungen ist separat eingeplant.

| Bereich | Optionen | Begründung |
|---|---|---|
| INTERLIS 1 und ILIGML | `--translation`, `--skipPolygonBuilding`, `--keepAreaRef`, `--ILIGML20` | Eigene Transferformate und Abbildungsregeln ausserhalb des XTF-2.3/2.4-Profils |
| Ältere Datenbanklayouts | `--export3`, `--ver3-translation` | Eigene Lese- und Zuordnungsregeln für Altbestände |
| Laufzeit | `--gui`, `--plugins` | Interaktive Oberfläche und externe Laufzeiterweiterungen bleiben ausgeschlossen |

Die [Schutzregeln für Änderungen am Bestand](parity-k/README.md) und die atomare Veröffentlichung von Exporten bleiben erhalten. Für jede Ausnahme den konkreten Aufruf, die Referenzwirkung, die Entscheidung, den betroffenen Folgejob und eine Gegenprobe festhalten. Gespeicherte IDs, BIDs, TIDs, Verweise und geordnete Inhalte bleiben fest. Nur bei unabhängigen Neuanlagen oder Importen dürfen neu vergebene technische IDs mit eindeutiger Zuordnung abweichen.


## Eingeplant für PostgreSQL

`--setupPgExt` soll wie in ili2pg 5.5.2 nur auf expliziten Wunsch nach dem Verbindungsaufbau zuerst `postgis` und dann `"uuid-ossp"` mit `CREATE EXTENSION IF NOT EXISTS` in der Zieldatenbank aktivieren. Voraussetzung sind die serverseitig verfügbaren Erweiterungen. Der Starter installiert keine Systempakete und erhöht keine Rechte. Ohne Schalter bleibt das heutige Verhalten bestehen.

Vor Freigabe beide Werkzeuge in isolierten Testcontainern gegen eine leere Datenbank, bereits vorhandene Erweiterungen und einen Benutzer ohne Installationsrecht prüfen. Beim zweiten Versuch sowie bei Fehlern während der zweiten Installation und der anschliessenden Schemaanlage die Transaktionsgrenzen des Originals, Exitcode, `pg_extension`, Katalog und bestehende Nutzdaten vergleichen. Danach Schema, Import und Rückexport in beiden Werkzeugreihenfolgen prüfen und die Optionsmatrix aktualisieren. Bis dahin bleibt der Schalter ausgeschlossen.
