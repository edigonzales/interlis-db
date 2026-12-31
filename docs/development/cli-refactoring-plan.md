# Refactoring-Plan AN–AT · Eine CLI für interlis-db

**Vorschlag für die nächste inkompatible CLI-Version** · [Architektur und Zielsyntax](../architecture/cli.md) · [Vollständige Migrationstabelle](cli-migration.csv)

Ausgangslage ist [main, 13b037e](https://github.com/edigonzales/interlis-db/tree/13b037e0495410a7f133d9ef3e17a510cf5511a4).
Die Etappennamen setzen die [bisherige Paritätsarbeit](feature-parity-plan.md) fort.
Der Wechsel betrifft die öffentliche Prozessschnittstelle. Bestehende Datenbanken,
SDK-Verträge und die INI-Dateiformate brauchen keine neue Version.

## Stand nach AS

AN bis AS sind intern umgesetzt. [Tests und Gegenproben](testing.md#cli-umbau-ab-an)
beschreiben den geprüften Stand. Die bisherigen Starter und die native CLI bleiben
öffentlich unverändert. Die neue Grammatik ist ausschliesslich aus dem Modul heraus
erreichbar. `CommandLineParser` und `CommandResolver` erzeugen bereits alle Auftragsarten
ohne Datenbankzugriff. Die Ausführung verwendet dieselbe Anwendungsschicht.
`extend` erfordert einen verwalteten Bestand, `ensure` kann ihn anlegen.
`UnifiedCommandStorageTest` prüft beide Anbieter, Profilwiederholung, bestehende IDs,
Basketbezüge, abgelehnte Nachskripte und die atomare Veröffentlichung.

`CommandHostTest` und `CommandOutcomeTest` prüfen den Prozessvertrag einschliesslich
Exitcodes 0–5, Offline-Erklärung, Protokollzielen und Rollback. Für die
[Prüfinstallation](testing.md#cli-2-mit-dem-installierten-archiv-vergleichen) startet
die Austauschmatrix das entpackte `bin/interlis-db`. Die bisherige öffentliche
Distribution bleibt für den Rückwechsel erhalten.

Die Kennung des bisherigen Starters bleibt bis zur Vereinheitlichung der Ausführung
ein eigener Parameter der bisherigen Aufrufwege. Der neue Auftrag trägt keine
Starterkennung und keine rohen Argumente. Repositorys aus einem Auftragsprofil
dürfen weiterhin keinen Netzzugriff freischalten. Online erfordern entfernte Quellen
eine direkte Angabe per `--repository`. Offline sind geprüfte SDK-Cacheinträge zulässig.
Für PostgreSQL akzeptiert der Entwurf einfache JDBC-Ziele ohne eingebettete Parameter.
Zulässige Treibereinstellungen gehören in `--db-params`.

## Reihenfolge und Lieferumfang

| Etappe | Priorität | Abgeschlossen, wenn … |
|---|---|---|
| AN · Vergleichsbasis | P0 | dieselbe fachliche Aufgabe mit unterschiedlichen Programmen und Argumenten vergleichbar ist. |
| AO · Optionen und INI | P0 | die beiden INI-Leser und der Profilschreiber ohne CLI-Parser arbeiten und die korrigierte Wiederanlage bestehen bleibt. |
| AP · Grammatik und Ziele | P0 | ein Parser alle acht DB-Aufträge und alle vier Backend-Ziele typisiert und fehlerhafte Kombinationen früh abweist. |
| AQ · Ausführung | P0 | die neue Syntax auf GeoPackage und PostGIS alle Daten- und Schemaoperationen einschliesslich Fehlerfällen trägt. |
| AR · Prozess und Diagnose | P1 | Exitcodes, Status, Protokolle und Konfigurationserklärung auch bei Fehlern und Abbruch konsistent sind. |
| AS · Distribution und Gegenprüfung | P1 | die installierte neue Anwendung die vereinbarte Prüfung für alle Anbieter besteht und Verbraucher umgestellt sind. |
| AT · Umschaltung | P1 | die neue Version ausgeliefert werden kann und alte Einstiegspunkte und Verhaltensverzweigungen entfernt sind. |

P0 beseitigt die Risiken für Daten, Schemata und bestehende Konfigurationen. P1 ist für
die öffentliche Ablösung ebenfalls verbindlich. Je Etappe ein separat prüfbarer Commit mit
Tests und aktualisierter Dokumentation. Keine weiteren Zwischenetappen. Bei einem Befund
wird die laufende Etappe korrigiert und erneut geprüft.

**Integrationsstrategie.** Bis AS bleibt die bestehende Auslieferung benutzbar.
Während der Umstellung darf ein interner, nur aus Tests bzw. einer Prüfinstallation
erreichbarer Einstieg die neue Grammatik aufrufen. Beide Wege nutzen dieselbe
Anwendungsschicht. Keine öffentlich verfügbare dritte CLI, kein permanenter
Umschalter und keine Übersetzung neuer Argumente in eine alte Kommandozeile.
Die öffentliche Umstellung erfolgt einmal in AT. Reguläre Entwicklungsstände
auf `main` dürfen bis dahin keine halbfertige neue Schnittstelle als Ersatz ausliefern.

## AN · Vergleichsbasis vor dem Umbau

1. Die [Migrationstabelle](cli-migration.csv) gegen das [Inventar der 120 Formen](../usage/ili2db-process.md),
   das [DuckDB-Inventar](../usage/ili2duckdb-5.5.2.md), den [FileGDB-Vergleich](filegdb-options.md)
   und die native Hilfe prüfen. Für jeden bisherigen Aufruf Wirkung, Backend und bekannte
   Abweichungen festhalten. Die unterschiedlichen Vorgaben beider CLIs für denselben Auftrag erfassen.
2. In `OptionContractTest` die Prüfung des **Referenzinventars** von der Prüfung der
   eigenen Befehle trennen. `DatabaseCommandTest` vergleicht effektive Aufträge
   einschliesslich Modellursprung, ID-Strategie, Rundung, Validierung und Filter.
   Kennwörter gehören in keinen Vergleichsausdruck.
3. `DistributionJob`, `DistributionInteropTest`, `ReferenceTool` und die anbieterspezifischen
   Testhelfer auf getrennte Programmaufrufe vorbereiten. Jeder Fall hat dieselben
   Fixtures, Zielmerkmale und fachlichen Assertions. Bestehende Originalargumente
   unverändert als Referenz behalten. Keine Ableitung der Test-Erwartung aus dem
   Produktionsparser und kein automatisches Ersetzen von CamelCase durch Bindestriche.
4. [AL](parity-al/README.md) und [AM](parity-am/README.md) als historische Messungen
   festhalten. Die bisherigen Auftrags-IDs bleiben referenzierbar. Ein alter Negativfall
   prüft weiterhin den fachlichen Ablehnungsgrund, auch wenn die neue Syntax anders ist.

### Abnahme

Der bisherige Stand ist grün. Für `Assoc1`, `Simple23` und einen 2.4-Fall
sind direkte Anlage, mindestens ein Werkzeugwechsel und ein Rückwechselfall reproduzierbar.
Die Messung unterscheidet eine Referenzvariation, einen Produktfehler, eine fehlende
Testvoraussetzung und einen bewussten Vertragswechsel.

## AO · Optionen und Profile von der Syntax entkoppeln

1. Aus `Ili2dbSchemaOptions`, `Ili2dbLayout` und `JobConfig` eine eindeutige Zuordnung
   zwischen INI-Schlüsseln und bestehenden fachlichen Enums bzw. typisierten Werten
   gewinnen. Zwischen nicht gesetzt, explizit falsch, aktiv und geerbtem `NULL`
   unterscheiden. `CreateSchema.specified` auf fachliche Schlüssel umstellen.
   Die drei Pflichtspaltenmodi trennen. Prüfen, welche Werte in SETTINGS abbildbar
   sind und welche zusätzliche Prüfung `strict` vor dem Schreiben auslöst.
2. `JobConfig.merge` aufteilen. Der Profilleser übernimmt zulässige INI-Schlüssel,
   Reihenfolge, Basisdateien, Aliasregeln und abgeschaltete Werte. Er erzeugt keine
   `--`-Namen. Der Resolver wendet anschliessend Vorrang und Operationsregeln an.
   Das bisherige Starterverhalten bleibt bis AT nur am alten Eingang verfügbar.
3. `MetaConfigExport` schreibt aus `LayoutSettingsCodec.Settings`. Leser und Schreiber
   verwenden dieselben INI-Schlüssel. Der Reset steht vor den Einzelschaltern.
   Keine Ableitung von `expandStruct` aus `coalesceJson`. Attributeinträge für expandierte
   Arrays bleiben bei ihrer vorhandenen TRAFO-Bindung.
4. `ValidatorConfig`, `ValidationPolicy` und `JobResources` gemeinsam prüfen.
   `ConfigurationResolver` aus dem Validator-Host bleibt für aktive native Validator-Dateien
   zuständig. Alte Regeln nur bei eindeutiger Erkennung. Inaktive Dateien und Includes
   ausschliesslich zum Schutz vor Überschreiben auflösen.

### Abnahme

Dienstfreie Tests für alle drei Vererbungsstrategien und alle 512 Teilmengen
der neun globalen Transformationen prüfen die semantische Wiederanlage aus dem
serialisierten Profil. Dafür den reinen Mapping-Teil ohne JDBC testen. Ergänzend
`CompatibilityStorageTest` mit echten EXPAND- und JSON-Attributen und
`ProfileReplayExchangeTest` auf GeoPackage und PostGIS. `ValidationStorageTest`
prüft BOM, relative Includes, `NULL`, französische Meldungen, alte Mischformen,
inaktive Eingaben, Pfadkollisionen und Rollback. Die DB darf Compiler und Validator
weder forken noch eigene Sprachregeln nachbilden.

## AP · Ein Parser und eine Zielauswahl

1. Einen internen `CommandLineParser` mit Befehlsdefinitionen für Syntax, Hilfe,
   Wiederholbarkeit und Werte einführen. Argumente lassen sich ohne Dateisystem, Netz,
   Treiber und Datenbank parsen. Werte wie `--db-file` sind zu diesem Zeitpunkt Pfade.
2. Die Auflösung von `Main.NativeOptions` und `Ili2dbCli.resolve` in den gemeinsamen
   `CommandResolver` überführen. Bestehende Records in `DatabaseCommand` weiterverwenden.
   Auftragsarten und erlaubte Optionen positiv definieren. Geerbte Einstellungen eines
   umfassenderen Profils von direkt angegebenen, unzulässigen Schaltern unterscheiden.
3. Ziele aus `BackendRegistry` und den Backend-Verträgen binden. `JdbcParameters`
   erhält das Ziel statt eines Programmprofils. Schlüsselwörter, Dateipfade, optionale
   Treiber, Schemanamen und JDBC-Properties pro Backend prüfen. DB-Passwörter aus der
   Umgebung oder der zugelassenen Datei getrennt vom Auftrag beziehen.
4. `ModelSelection` und `JobResources` mit den SDKs verbinden. Suchpfade, Arbeitsverzeichnis,
   Platzhalter, Reihenfolge der XTF-Dateien, Modellwurzeln, `ilidata:`, ZIP und Offlinebetrieb
   explizit testen. Quellen und temporäre Dateien gehören genau einem Lauf.

### Abnahme

Die neue Hilfe enthält genau die implementierte Zielsyntax. Ein Test je
Befehl und je Anbieter weist positive und negative Formen nach. Alte Starteroptionen
am neuen Eingang, doppelte Einzelwerte, fremde Anbieteroptionen und widersprüchliche
Mapping-Angaben scheitern ohne Änderung an DB oder Ausgabedateien. Ein permutierter
neuer Aufruf produziert denselben fachlichen Auftrag. Geordnete Listen bleiben geordnet.

## AQ · Dieselbe Ausführung für alle DB-Operationen

1. Zuerst `schemaimport` mit `create`, `ensure` und `extend` sowie `export-job-profile`
   auf GeoPackage und PostGIS prüfen. Den Unterschied zwischen Vorgabewert und
   explizitem Wunsch beim Abgleich mit SETTINGS erhalten. `SchemaDelta` bleibt additiv.
   Den gesonderten Pfad `appendModels` für `ExtendSchema` durch die Bestandsbindung
   von `EnsureSchema` mit zwingend vorhandenem Ziel ersetzen. Ein fehlender Bestand
   muss bei `extend` ohne Neuanlage zum Fehler führen.
2. Danach `import`, `--with-schema`, `export` und `validate` über dieselben
   `DatabaseApplication`-, `DbTransfer`- und `DbValidation`-Pfade führen. Die bisher
   am Programmprofil hängenden Entscheidungen zu IDs, Modellbindung, Headern,
   Domainbindungen, offenen Referenzen, SQL-Pflichtspalten und Rundung einzeln festlegen.
   Keine pauschale Löschung aller Prüfungen durch Ersetzen von `compatible` mit `true`.
3. Für `update`, `replace`, `delete` und `import --clear-data` den tatsächlichen
   Zielumfang vor dem Schreiben prüfen. Die Prüfung eingehender Referenzen,
   Sperren und die vorhandenen Grenzen der Backends beibehalten. Unbekannte oder
   mehrdeutige SQL-Ziele bleiben fatal.
4. Die alte öffentliche Syntax kann bis AT ihre zusätzlichen Entscheidungen am
   bisherigen Rand liefern. Neue Aufträge werden vollständig ohne Starteridentität
   ausführbar. Ein neuer globaler Modusschalter wäre ein offener Befund.

### Abnahme

Direkte Anlage und Wiederanlage per INI, leerer und gefüllter Originalbestand,
beide Wechselrichtungen und Rückwechsel. Mindestens `BackendContractTest`,
`DbEventSourceTest`, `DatasetMutationTest`, `ExportSelectionStorageTest`,
`SchemaExchangeDistributionInteropTest`, `FilterExchangeTest` und die Tests aus AO.
Ein fehlendes spätes Referenzziel, ein Fehler in Datei zwei, eine ungelöste
Prüfregel, ein abgelehntes Nachskript und Abbruch lassen den alten Inhalt
einschliesslich IDs, Basketbezügen und vorheriger Ausgabedatei intakt. Bei kombinierter
Neuanlage bleibt kein veröffentlichter Teilbestand. Separat bestätigte
PostgreSQL-Erweiterungen werden als Ausnahme ausgewiesen.

## AR · Bedienung, Fehler und Diagnose

1. `Main.run`, `Ili2dbCli.run`, `JobLog` und `DbValidation` auf ein gemeinsames
   Ergebnis mit Phase, Status, Diagnosewerten, Abbruch- und Commit-Zustand ausrichten.
   Bestehende fachliche Befunde unverändert transportieren. Texte nur am Rand rendern.
2. `help`, `version`, `--json`, `--verbose`, `--log` und `--xtflog` mit den
   [Prozessregeln](../architecture/cli.md#prozessvertrag) testen. Die vorhandene
   JSON-Bibliothek genügt. Abbruch, unvollständige Prüfung und technischer Fehler
   sind verschiedene Ausgänge.
3. `--explain-config` als vorzeitigen Abschluss derselben Auflösung implementieren.
   Ein konkreter Test zeigt, warum ein Profil die Validierung abschaltet und wie
   `--disable-validation=false` sie wieder aktiviert. `--offline` und Erklärung
   mit gesperrtem Netz und ohne erreichbare DB testen.

### Abnahme

Für 0 bis 5 je ein reproduzierbarer Prozessfall. JSON auf stdout ist
ein einzelnes Dokument. Bei abgeschnittenem Ausgabestrom wird korrekt abgebrochen.
Keine Geheimnisse in Diagnosen, JSON, Erklärung, Kommandoanzeige oder Logs.
Ein absichtlich fehlschlagender Logabschluss nach Commit weist den bereits erfolgten
Commit aus. Keine Änderungen der Referenzausgabe von Compiler oder Validator.

## AS · Installierte Anwendung und Werkzeugwechsel

1. Eine getrennte Prüfinstallation des künftigen `interlis-db` mit dem bestehenden
   Gradle-Application-Plugin erzeugen. JDK 25, JPMS, Treiber und native Zugriffsrechte
   auf Unix und Windows berücksichtigen. FileGDB bleibt optional. Einen zusätzlichen
   Anbieter über die Registrierung und den Backend-Vertrag testen, ohne ihn über
   eine neue öffentliche Distribution einzuführen.
2. Alle aktiven Prozessfälle auf getrennte Aufrufe aus AN umstellen. Die
   Referenz-ZIPs weiterhin unverändert entpacken. Produktseitig den installierten
   `interlis-db`-Starter aus dem Archiv aufrufen. Kein Umbenennen der neuen JAR in
   eine ili2db-JAR und kein alter Starter als versteckte Testhilfe.
3. Nach GeoPackage und PostGIS die bestehenden DuckDB-Fälle mit Spatial sowie die
   [FileGDB-Prüfungen](filegdb.md#prüfungen) mit dem optionalen Treiber durchführen.
   Für FileGDB die dokumentierten GeoPackage-/PostGIS-Vergleiche verwenden. Fehlende
   optionale Laufzeitumgebungen separat als ungeprüft melden.
4. `tools/qualify_ili2db.py`, `tools/replay_ili2db.py`, `tools/filegdb_corpus.py`,
   Gradle-Systemproperties, CI, Beispiele, Archive und bekannte Aufrufer im Workspace
   inventarisieren und die neue Aufrufseite vorbereiten. Jeder bisher erforderliche
   positive oder negative Test bleibt zugeordnet. Alte Messberichte unverändert lassen.

### Abnahme

Vergleichsbericht pro Fall mit Backend, Version, Ausgangslage, Original-
und Zielaufruf ohne Zugangsdaten, Ergebnis, fachlichen Assertions und begründeter
Abweichung. Keine stillen Auslassungen durch Testnamensfilter. Für dieses Vorhaben
insbesondere `ProfileReplayExchangeTest` einschliessen. Er fällt nicht unter den
bisherigen CI-Filter `*DistributionInteropTest`. Die Testläufe verwenden die
Prüfinstallation und keine Klassen aus dem lokalen Projekt-Classpath.

## AT · Einmaliger öffentlicher Wechsel

1. Voraussetzung ist eine grüne AS-Abnahme. CLI-Vertragsversion 2 und
   JSON-Formatversion 1 als Vorschlag festschreiben. Die Projektversion folgt der
   Versionsführung des Projekts. Der Plan löst keine Veröffentlichung und keinen Tag aus.
2. `Main` an die neue Anwendung binden. `NativeOptions`, `Ili2dbCli`, `Ili2gpkg`,
   `Ili2pg`, `Ili2duckdb` und `Ili2filegdb` sowie die alten produktseitigen
   Launcher- und ZIP-Tasks entfernen. Die normalen `installDist`- und `distZip`-Artefakte
   tragen den Produktnamen. Die Referenzdownloads bleiben für die Tests.
3. `DatabaseCommand.Profile`, die rohe Argumentliste und nur noch für die alten
   Starter nötige Verzweigungen entfernen. Abhängigkeitstest gegen CLI-Namen in
   Ausführung, Schema- und Transferlogik ergänzen. Legacy-Schlüssel bleiben
   ausschliesslich an den Dateiformat- und Referenztestgrenzen.
4. README, Architekturübersicht, Bedienung, Migrationsbeispiele, Hilfetexte,
   CI und Verbraucher zusammen umstellen. Vor Freigabe den vollen Vergleich mit
   dem tatsächlich ausgelieferten Archiv wiederholen. Keine automatischen DDL- oder
   Datenmigrationen beim ersten Start.

### Abnahme

Eine ausführbare Produktoberfläche, ein Satz Defaults, kein alter
Launcher im Produktarchiv. Alte Skripte scheitern vor einer Mutation. Die in AS
geprüften Anwendungen und Referenzwerkzeuge lesen die in AT angelegten Bestände.
Ein Rückwechsel auf die vorherige Distribution wurde mit einer Kopie des Bestands
geprüft. Bei einer Regression bleiben bisherige Distribution und ursprüngliche
Aufrufe verfügbar. Eine bereits bestätigte Datenänderung wird durch einen
Programmwechsel nicht rückgängig gemacht.

## Was die Migrationstabelle leistet

[cli-migration.csv](cli-migration.csv) ist eine Entscheidungshilfe, kein ausführbarer
Übersetzer. Die ersten 120 Zeilen nach dem Header entsprechen in Reihenfolge und
Schreibweise dem ili2db-Inventar. Danach folgen die zusätzliche FileGDB-Option und
native Sonderfälle. Die Spalte „Bisher nativ“ nennt auch beide Werte von
`--inheritance`. Der alte positionale Ausgabepfad wird bei `export` zu `--output`.
`--backend` kommt bei allen DB-Befehlen hinzu.

„Nachweis“ nennt die Anbieter mit einer bisherigen Gegenprobe pro **Parameterform**.
G steht für GeoPackage, P für PostGIS, D für DuckDB und F für FileGDB. Die Werte stammen
aus den bisherigen Inventaren. Ein leerer Wert kennzeichnet
ausgeschlossene oder rein native Formen. Ein Eintrag belegt keine beliebige Kombination.
„Entfällt“ bedeutet, dass die historische Schreibweise keine eigene neue Option erhält.
Der jeweilige Effekt und die Alternative stehen im Hinweis. Abgelehnte Altfunktionen
werden nicht durch ähnlich klingende neue Optionen freigeschaltet.

### Zwei Beispiele für die Skriptmigration

**PostGIS-Import mit zwei Dateien.** Der bisherige Starter erhält zwei Listen und ein Auftragsprofil.

```sh
java -jar ili2pg-5.5.2.jar --dbhost localhost --dbdatabase gis --dbusr editor \
  --dbschema land --import --models 'A;B' --dataset demo \
  --importTid --importBid --metaConfig job.ini --disableValidation=false 'a.xtf;b.xtf'
```

Der neue Aufruf benennt Modelle und Dateien einzeln. Er fordert dieselbe Prüfung ausdrücklich an.

```sh
interlis-db import --backend postgis --db-host localhost --db-name gis \
  --db-user editor --db-schema land --model A --model B --dataset demo \
  --import-tid --import-bid --job-profile job.ini --disable-validation=false a.xtf b.xtf
```

**GeoPackage mit nativen Vorgaben.** Der bisherige Aufruf nutzt implizite Werte für die Anlage.

```sh
interlis-db schemaimport --gpkg demo.gpkg --model Assoc1 \
  --create-basket-col --create-tid-col Assoc1.ili
```

Im Entwurf werden die bisherigen Vorgaben für Vererbung, Pflichtfelder und Raumbezug explizit.

```sh
interlis-db schemaimport --backend gpkg --db-file demo.gpkg --model Assoc1 \
  --schema-mode create --mapping none --sql-nullability nullable --default-epsg 2056 \
  --create-basket-col --create-tid-col Assoc1.ili
```

Bei der Umstellung zuerst mit einem neuen Ziel oder einer Kopie prüfen. Ein Vergleich
der erfolgreichen Exitcodes allein würde den Verlust der Tabelle `classa1b` übersehen.

## Prüfkommandos

Ab AN mit dem Wrapper unter JDK 25. `check` bleibt dienstfrei. Testcontainers stellt
isolierte Server für die DB-Läufe bereit. Die Namen beziehen sich auf die bestehenden
Testklassen und sollen bei der Umstellung erhalten bleiben.

```sh
./gradlew :interlis-db:check

./gradlew :interlis-db:dbTest \
  --tests '*BackendContractTest' --tests '*CompatibilityStorageTest' \
  --tests '*ValidationStorageTest' --tests '*DbEventSourceTest' \
  --tests '*DatasetMutationTest' --tests '*ExportSelectionStorageTest'

./gradlew :interlis-db:dbInteropTest \
  --tests '*ProfileReplayExchangeTest' --tests '*OptionDistributionInteropTest' \
  --tests '*SchemaExchangeDistributionInteropTest' --tests '*FilterExchangeTest'
```

Für AS und AT alle zugehörigen Suites gemäss [Testanleitung](testing.md) mit
vorbereiteter Spatial-Erweiterung und separat der optionalen FileGDB-Laufzeit ausführen.
Die folgenden Befehle ersetzen keine externen Korpusvergleiche.

```sh
./gradlew -PduckdbSpatial=true check :interlis-db:dbTest :interlis-db:distZip :interlis-db:dbInteropTest
./gradlew -Pfilegdb4jDir=../filegdb4j :interlis-db:dbTest --tests '*FileGdbStorageTest'
./gradlew -Pfilegdb4jDir=../filegdb4j :interlis-db:dbInteropTest --tests '*FileGdb*Test'
```

**AN beginnt mit `Assoc1` als durchgängigem Vergleichsfall.**
Die heutigen zwei Aufrufe, die gespeicherten Merkmale, das exportierte Profil und
das Resultat des erneuten Einlesens je Werkzeug werden zusammen festgehalten.
So ist vor dem ersten Parserumbau messbar, ob sich die Wirkung verändert.
