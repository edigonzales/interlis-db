# Eine CLI für interlis-db

**Entscheidungsentwurf · Variante C** · [Refactoring-Plan](../development/cli-refactoring-plan.md) · [Migrationstabelle](../development/cli-migration.csv)

Dieser Entwurf beschreibt die nächste inkompatible CLI-Version. Als Ausgangspunkt dient
[main, 13b037e](https://github.com/edigonzales/interlis-db/tree/13b037e0495410a7f133d9ef3e17a510cf5511a4)
einschliesslich FileGDB und der Korrektur des MetaConfig-Exports. Bis zur Umstellung gelten
[die native Bedienung](../usage/database.md) und [die bisherigen Starter](../usage/compatibility.md).

## Entscheidung

Es gibt künftig genau einen öffentlichen Programmeinstieg `interlis-db`, eine Grammatik
und einheitliche fachliche Vorgaben. Das Backend wird explizit gewählt. Ein zusätzliches
Backend braucht keinen eigenen Parser, kein neues Aufrufprofil und keinen neuen Programmnamen.

Wir geben die Austauschbarkeit **auf Prozessebene** auf. Skripte mit `java -jar ili2pg-5.5.2.jar`,
`--schemaimport` oder `--createBasketCol` müssen umgestellt werden. Auch bisherige native
Aufrufe benötigen eine Migration. Die alte und die neue Argumentliste dürfen sich nicht
unbemerkt mit unterschiedlichen Schreibwirkungen ausführen lassen. Dafür ist `--backend`
bei jeder Datenbankoperation verpflichtend. Es gibt weder automatische Syntaxerkennung
noch eine Option `--compatibility`.

Der entscheidende Grund liegt in den bisherigen Defaults. Derselbe fachliche Import
kann heute je nach Starter andere IDs speichern und eine andere Prüfung ausführen.
Einheitliche Optionsnamen allein würden diesen Unterschied verdecken. Mit einem
einzigen Einstieg lässt sich die Wirkung anhand des Auftrags, seiner Konfiguration
und des gespeicherten Schemas erklären. Der Preis ist die einmalige Skriptmigration.

| Vertrag | Was nach dem Umbau gelten soll |
|---|---|
| Bestand | Bestehende unterstützte ili2db-Datenbanken ohne Migration öffnen, ergänzen und weiterverwenden. Gespeicherte Namen und Modellquellen bleiben verbindlich. |
| Neuanlage | Bei gleichem fachlichem Auftrag möglichst gleiche physische Schemata. Bestehende dokumentierte Ausnahmen und Prüfungen bleiben sichtbar. |
| XTF | INTERLIS 2.3 und 2.4, Werkzeugwechsel in beide Richtungen, fachliche OIDs, Basketbezüge, Rollen und Reihenfolge erhalten. Unabhängig erzeugte technische IDs dürfen abweichen. |
| INI | Bestehende unterstützte ili2db-Auftragsprofile lesen. Wiederverwendbare Profile im bisherigen Format schreiben. Eine Validator-Konfiguration bleibt auch direkt mit `interlis-validator` verwendbar, soweit die jeweilige Funktion dort unterstützt ist. |
| Prozess | Neue Argumente, Defaults, Exitcodes und Ausgabekanäle sind ein versionierter Vertrag. Die DB-Kommandos liefern ihre eigenen Statusangaben. Die Ausgaben von Compiler und Validator bleiben unverändert. |

Der Referenzstand bleibt ili2db 5.5.2. Java 25 ist eine bewusste Plattformwahl.
INTERLIS 1, iliGML, Abbildungsregeln aus ili2db 3.x, GUI und externe Plugins bleiben ausgeschlossen.

## Konventionen der Werkzeugfamilie

Die beiden Geschwisterprojekte haben unterschiedliche Aufgaben. Für jede Gemeinsamkeit
ist festgelegt, welche Semantik die DB übernimmt.

| Thema | Beobachtung | Entscheidung für interlis-db |
|---|---|---|
| Aufruf | Der Compiler hat Befehle wie `check`, `help` und `version`. Der Validator prüft direkt die Positionsargumente und kennt `--help` und `--version`. | Unterbefehle wie im Compiler. `help [BEFEHL]`, `version`, `--help`, `BEFEHL --help` und `--version` sind ohne DB verfügbar. |
| Optionen | Beide verwenden lange Namen, überwiegend klein und mit Bindestrichen. Der Compiler kennt z. B. auch `--proxyPort`. | Einheitlich `--proxy-port`. Gemeinsame Namen wie `--config`, `--repository`, `--offline`, `--json` und `--explain-config` behalten. |
| Laufmeldungen | Der Compiler zeigt Fortschritt standardmässig und kennt `--quiet`. Er lehnt `--verbose` ab. Der Validator aktiviert Laufhinweise mit `--verbose`. | Wie beim Validator und beim bisherigen DB-Starter zusätzliche Laufhinweise mit `--verbose` anfordern. Auch `--xtflog` folgt dem Validator. |
| Modelle und Dateien | Compiler `--root`, Validator `--model`. Beim Validator bilden mehrere XTF-Dateien eine Lieferung. | Wiederholbares `--model` wie im Validator und der bisherigen nativen CLI. Ein gemeinsamer Modellabschluss und eine geordnete Lieferung pro Auftrag. |
| Suche | Beide kennen wiederholbares `--repository` und Offlinebetrieb. | Suchreihenfolge erhalten. Explizite Quellen ersetzen die Standardsuche. Für Bestände haben die gespeicherten Modelle Vorrang. Kein neuer automatischer Netzzugriff. |
| Konfiguration | Der Compiler liest über `--config` Java-Properties. Der Validator verwendet eine UTF-8-INI mit eigenem Resolver. Beide können die Herkunft der Werte erklären. | `--config` bleibt die Validator-INI. `--job-profile` bezeichnet ein DB-Auftragsprofil. `--explain-config` erklärt beide Quellen und verdeckt vertrauliche Werte. |
| Diagnosen | Textdiagnosen auf stderr, strukturierte Antworten auf stdout. Der Compiler hat eigene Sprach- und Farboptionen. Der Validator unterscheidet unvollständige Prüfungen. | JSON und Exitcodes siehe unten. Keine Änderungen an den Programmen oder Diagnosekatalogen der Geschwister. |

Grundlagen sind die [Compiler-CLI](https://github.com/edigonzales/interlis-compiler/blob/2febed35e80db538309f26de87932f6d0f02c369/docs/usage/cli.md),
ihr [Parser ohne Host-I/O](https://github.com/edigonzales/interlis-compiler/blob/2febed35e80db538309f26de87932f6d0f02c369/interlis-compiler-cli/src/main/java/guru/interlis/cli/DefaultCommandLineParser.java),
die [Validator-CLI](https://github.com/edigonzales/interlis-validator/blob/4f96ec4208182dd3a9ed3aebd91ea7eeb2f75962/docs/usage/validator.md)
und deren [ValidatorOptions](https://github.com/edigonzales/interlis-validator/blob/4f96ec4208182dd3a9ed3aebd91ea7eeb2f75962/interlis-validator-cli/src/main/java/guru/interlis/validator/cli/ValidatorOptions.java).
Die DB verwendet die SDKs. Eine Abhängigkeit auf die CLI-Module oder ein neues gemeinsames Framework ist dafür nicht erforderlich.

## Bedienung

Alle folgenden Befehle sind **Zielsyntax**. Die Beispiele verwenden [Assoc1.ili](../../interlis-db/src/dbInteropTest/resources/ili2db-5.5.2/Assoc1.ili)
und [Assoc1a.xtf](../../interlis-db/src/dbInteropTest/resources/ili2db-5.5.2/Assoc1a.xtf) im Arbeitsverzeichnis.

```sh
interlis-db schemaimport --backend gpkg --db-file original.gpkg \
  --model Assoc1 --mapping none --coalesce-json --expand-struct \
  --create-basket-col --create-tid-col Assoc1.ili

interlis-db export-job-profile --backend gpkg --db-file original.gpkg \
  --model Assoc1 --output schema.ini

interlis-db schemaimport --backend gpkg --db-file copy.gpkg \
  --job-profile schema.ini Assoc1.ili

interlis-db import --backend gpkg --db-file copy.gpkg \
  --dataset demo --import-tid --import-bid Assoc1a.xtf

interlis-db validate --backend gpkg --db-file copy.gpkg --dataset demo --json

interlis-db export --backend gpkg --db-file copy.gpkg \
  --dataset demo --export-id transfer --output result.xtf
```

| Befehl | Eingabe, Wirkung und Schutz |
|---|---|
| `schemaimport` | ILI-Datei oder auflösbare Modellnamen. `--schema-mode ensure` als Vorgabe legt an, prüft oder ergänzt additiv. `create` setzt eine Neuanlage voraus, `extend` ein bestehendes verwaltetes Schema. Kein impliziter Umbau oder Datenverlust. |
| `import` | Eine oder mehrere XTF-Quellen, auch die bisher unterstützten Katalog- und ZIP-Fälle. `--with-schema` verbindet die Anlage bzw. Ergänzung mit dem Import in einer Transaktion. `--clear-data` hat die bisherige Wirkung von `--import --deleteData` auf den **gesamten** abgedeckten Bestand. Nur direkt auf der CLI. |
| `update` | Genau ein expliziter Datensatz. Passende Basket- und Objekt-IDs erhalten. Stabile Basket-Identität erforderlich. |
| `replace` | Genau ein expliziter Datensatz. Ersetzt den ganzen Inhalt. Filter gelten für die neue Lieferung. Bei leerer Auswahl abbrechen. |
| `delete` | Genau ein expliziter Datensatz, keine Dateien, keine Basket- oder Topicfilter. Kein geerbter Löschumfang. |
| `export` | Modelle, Datensätze, Baskets oder Topics auswählen. `--output DATEI` ist Pflicht. Bei kombinierten Filtern gilt Datensatz vor Basket vor Topic. Wie heute mit `ExportBaskets.checkScope` prüfen, dass die Auswahl auch die übrigen Filter vollständig erfüllt. Sonst abbrechen. |
| `validate` | Prüft die gewählte DB-Sicht ohne XTF-Zieldatei und ohne fachliche Mutation. Keine Kombination unterschiedlicher Filterarten. |
| `export-job-profile` | Exportiert aus den gespeicherten SETTINGS nach `--output DATEI`. Keine Zugangsdaten. Ein explizites `--config` hinterlegt hier nur den zulässigen Verweis. Kein Einlesen eines Auftragsprofils als Ausgabeziel. |

**Grammatik.** Ein Befehl pro Prozess. Werte als eigenes Argument. Ein nackter boolescher
Schalter bedeutet `true`. `--schalter=true` und `--schalter=false` setzen den Wert ausdrücklich,
auch zum Überschreiben geerbter Werte. Für Enum-Werte gibt es einen Parameter je Wahl,
etwa `--enum-tables none|single|per-definition|with-id`. Wiederholte Einzelwerte sind
Bedienfehler. `--model`, `--model-file`, `--repository`, `--basket`, `--topic`, `--export-model`,
`--name-language`, `--model-epsg` und `--domain` sind wiederholbar, `--dataset` nur bei `export`.
Listen werden je Quelle als Ganzes ersetzt. Doppelte Einträge oder widersprüchliche
Zuordnungen desselben Namens werden abgelehnt. `--` beendet die Optionserkennung.
Semikolongetrennte Listen bleiben eine Eigenschaft des alten Dateiformats. Die CLI zerlegt
keine Dateinamen. Unbekannte, unpassende oder widersprüchliche Optionen scheitern vor der Mutation.

### Datenbankziele

| `--backend` | Verbindung | Grenzen |
|---|---|---|
| `gpkg` | `--db-file daten.gpkg` | Eine Datei, kein wählbares Schema. Mehrere Geometrien je Tabelle explizit wie bisher. |
| `postgis` | `--db-name gis --db-user editor [--db-host localhost] [--db-port 5432] [--db-schema demo]` oder `--db-url JDBC_URL` statt Host, Port und DB-Name | Bestehende JDBC-Prüfung erhalten. Ohne Schema gilt das wirksame PostgreSQL-Schema. `--setup-pg-extensions` bleibt explizit und ausserhalb der Auftragstransaktion. |
| `duckdb` | `--db-file daten.duckdb [--db-schema main]` | Bestehende XY-Grenzen, lokal verfügbare Spatial-Erweiterung und explizite Bogenlinearisierung mit `--stroke-arcs` bei der Anlage. |
| `filegdb` | `--db-file daten.gdb` | Verzeichnis, optionaler Treiber. Ausgaben ausserhalb des Verzeichnisses. Messfelder gemäss gespeicherter Wahl und `--disable-geometry-fields`. [Entwicklungsstand](../development/filegdb.md) beibehalten. |

`--db-params` bleibt eine zugelassene JDBC-Properties-Datei je Anbieter. Expliziter
Benutzer vor Properties. Für das Passwort zuerst `INTERLIS_DB_PASSWORD`, sonst der
zulässige Eintrag `password`. Passwörter in Argumenten und JDBC-URLs entfallen.
Zugangsdaten für die Authentisierung getrennt vom fachlichen Auftrag übergeben.
Keine vollständigen URLs, Passwörter oder rohen Argumentlisten in Fehlern, Logs
oder JSON. Ein fehlender optionaler Treiber darf die Hilfe und andere Backends nicht blockieren.
Ein Anbieter liefert Zielprüfung, Fähigkeiten, Schema-Default, Dateieigenschaften und Diagnosebezeichnung.
`BackendRegistry` wählt ihn einmal aus. CLI und Anwendungslogik verzweigen nicht nach dem Starter.

## Defaults und Migration der Wirkung

Die Grundlinie für neue Aufträge ist das bisherige ili2db-Verhalten, jeweils im
unterstützten Profil. Wer bisher `interlis-db` direkt aufgerufen hat, muss insbesondere
die folgenden Entscheidungen treffen. Der Wechsel des Programmnamens allein reicht auch
bei den bisherigen Startern nicht.

| Entscheidung | Neue Vorgabe | Bisherige native Wirkung gezielt wählen |
|---|---|---|
| Anlage und Erweiterung | `ensure`, ausschliesslich additive Änderungen | Für garantiert neue Ziele `--schema-mode create`. Für `--add-models` künftig `--schema-mode extend`. |
| Vererbung und Attribute | Smart1, alle neun globalen Transformationen des heutigen kompatiblen Starters | `--mapping none` für separate Klassen und leere Transformationsmenge. Danach einzelne Transformationen und bei Bedarf `--inheritance smart1` oder `smart2`. |
| Pflichtspalten | `--sql-nullability model` berücksichtigt auch Gruppen alternativer Geometriespalten | `nullable` für die bisher lockere Anlage. `strict` entspricht dem bisherigen nativen `--sql-not-null` und weist inkompatible Gruppen zurück. |
| Raumbezug | Domäne, dann Modellzuordnung, dann expliziter Fallback | Bei Abhängigkeit von der nativen LV95-Vorgabe `--default-epsg 2056` ergänzen. Kein Überschreiben expliziter Domänen. |
| ID-Import | Gewöhnliche TIDs und BIDs nur bei expliziter Anforderung, echte OIDs immer | `--import-tid --import-bid` beim Erstimport und bei Updates, wenn das Schema dies unterstützt. Spalten mit `--create-tid-col --create-basket-col` bei der Anlage vorsehen. |
| ID-Export | `--export-id row` für gewöhnliche IDs | `auto` übernimmt die bisherige native ID-Wahl. `transfer` verlangt gespeicherte Transferkennungen wie `--exportTid`. |
| Validierung und Rundung | Fachprüfung für Datentransfer und `validate` aktiv. Beim Schreiben unabhängig davon runden. | `--disable-validation` und bei Bedarf `--disable-rounding`. `--raw-scalar-text` nur beim Import mit explizit abgeschalteter Fachprüfung. |
| XTF | Bisherige Modellbindung der kompatiblen Reader, Warnung bei den unterstützten Versionsabweichungen in 2.3. Header, DOMAINS und XTF-2.4-Writer nach den geprüften Austauschregeln. | Die strengere native Versionsablehnung und die bisherige native Headerauswahl sind bewusste Änderungen. Wer sie als Eingangskontrolle nutzt, muss vor der Umstellung entsprechende Negativfälle prüfen. |

Die Vererbung `new-class` und `smart1|smart2` sind eigenständige Werte.
`--mapping smart` setzt den Ausgangspunkt Smart1 mit globalen Transformationen,
`--mapping none` den Ausgangspunkt `new-class` ohne diese Transformationen.
`--inheritance` ersetzt nur die Vererbungswahl. Einzelne Schalter ändern nur ihre
Transformation, auch bei `=false`. Die Reihenfolge innerhalb der **neuen CLI** spielt
keine Rolle. Die zwei Aufrufe

```text
--coalesce-json --mapping none --expand-struct
--mapping none --expand-struct --coalesce-json
```

erzeugen dasselbe Profil. Bei der Migration von alten Aufrufen muss die bisherige
Reihenfolge zuerst ausgewertet werden. So hat `--coalesceJson --noSmartMapping`
als altes Argumentpaar **keine** aktive JSON-Transformation. Die richtige Übersetzung
lautet hier allein `--mapping none`.

`--sql-nullability` ersetzt die heutige Kombination aus `CreateSchema.sqlNotNull`
und einer Abfrage des Starters durch einen typisierten Wert. `nullable` entspricht
`sqlEnableNull=true`. `model` und `strict` ergeben beide `sqlEnableNull=false`.
Bei `strict` muss der Plan zusätzlich ohne alternative Geometriespalten auskommen.
Diese Vorbedingung lässt sich aus SETTINGS allein nicht rekonstruieren. Wer sie bei
der Wiederanlage braucht, gibt sie erneut an. Das ili2db-Format bleibt unverändert.

## Zwei Dateien mit klarer Zuständigkeit

| | Validator-Konfiguration | DB-Auftragsprofil |
|---|---|---|
| Auswahl | `--config checks.ini` | `--job-profile job.ini` |
| Zweck | Prüfumfang, Zusatzmodelle, Parameter, Sprache und Meldungen | Modelle, Abbildung, erlaubte Transferoptionen und Verweis auf die Validator-Konfiguration |
| Leser | `ValidatorConfig` mit `ConfigurationResolver` aus `interlis-validation-host` | DB-eigener Leser für das unterstützte ili2db-INI-Format |
| Schreiber | Keiner in interlis-db | `export-job-profile` aus dem gebundenen DB-Layout, weiterhin `[ch.ehi.ili2db]` |
| Verweise | Validator-Regeln für Includes und Vererbung | Eigenständige ili2db-Regeln, einschliesslich `[CONFIGURATION]` und `[ch.ehi.ilivalidator]` |

Es entsteht **kein weiteres INI-Format**. Die bestehenden Namen im Profil bleiben
unabhängig von den Schaltern der neuen CLI. Ein Job kann eine Validator-Datei benennen.

```ini
[CONFIGURATION]
org.interlis2.validator.config=file:checks.ini

[ch.ehi.ili2db]
models=Assoc1
noSmartMapping=true
coalesceJson=true
expandStruct=true
createBasketCol=true
createTidCol=true
```

In `checks.ini` kann beispielsweise unter `[interlis.validator]` die Zeile
`language=fr` stehen. Dieselbe Datei lässt sich für beide Werkzeuge verwenden.

```sh
interlis-validator --config checks.ini --repository . Assoc1a.xtf
interlis-db import --backend gpkg --db-file copy.gpkg --config checks.ini \
  --dataset demo --import-tid --import-bid Assoc1a.xtf
```

Das ist eine Alternative zum Import im ersten Beispiel. Der DB-Lauf prüft selbst
über das SDK. Ein separater Validator-Prozess ist keine Voraussetzung für den Import.

### Was beim Einlesen Vorrang hat

1. **Syntaktisch prüfen.** Explizite CLI-Eingaben bleiben bis zur Auflösung von
   fehlenden Angaben unterscheidbar. Befehl, Backend, Zugangsdaten, DB-Ziel, Ausgabepfade,
   SQL-Skripte, `--clear-data` und `--setup-pg-extensions` dürfen nicht aus einem Profil stammen.
   Nur die bisher zugelassenen Profilschlüssel werden akzeptiert. Widersprüchliche
   Angaben oder aktive ausgeschlossene Optionen sind Fehler.
2. **DB-Profil lesen.** UTF-8 mit oder ohne BOM. `baseConfig` in bisheriger Breitensuche,
   erste Definition gewinnt, `NULL` blockiert einen geerbten Wert. Die bestehende
   Reihenfolge wirksamer ili2db-Schalter bleibt in diesem Leser erhalten.
   `noSmartMapping=true` löscht die bisherigen Smart-Vorgaben, ein einzelnes
   `coalesceJson=false` löscht keine aktivierte Vorgabe. Nur fest definierte
   inaktive Werte wie `ILIGML20=false` sind tolerierte Platzhalter. Dokumentierte
   wirkungslose Transferparameter beim Schemaimport bleiben inaktiv.
   Beim Import entspricht ein wirksames `doSchemaImport=true` dem kombinierten
   Auftrag. Wie heute zuerst mit `ver4-noSchemaImport` in Profilreihenfolge auswerten.
   `--with-schema=false` beschränkt diesen Auftrag explizit auf Daten. Bei `update`,
   `replace` und `delete` muss der Datensatz direkt auf der CLI stehen, auch wenn
   ein Profil `dataset` enthält. Diese strengere Regel betrifft neu auch `update`.
3. **CLI anwenden.** CLI-Werte ersetzen Profilwerte derselben fachlichen Option.
   Ein explizites `--mapping` setzt die ganze Mapping-Gruppe neu, dann folgen
   explizite Vererbung und Einzelwerte. Ohne diesen Reset bleiben sonstige
   Profilentscheidungen erhalten. Das obige Profil mit `--coalesce-json=false`
   ergibt `new-class`, nur Strukturexpansion und beide Identitätsspalten.
4. **Validator auswählen.** Eine direkte `--config` ersetzt den Verweis des Auftragsprofils.
   `--model` vor DB-Profil `models` vor Validator-`models`, danach die zur Operation
   passende ILI-, Header- oder Bestandsauswahl. Der Validator-Resolver wertet seine
   eigenen Basen, Includes, `NULL`, `additionalModels`, Modellbedingungen, Scope,
   Parameter, Sprache und übersetzten Constraint-Meldungen aus. Aktive Prüfmodelle
   müssen im gebundenen Schema verfügbar sein. Eine fehlerhafte native INI hat keinen
   zweiten Interpretationsversuch. Ein separates altes `type`/`multiplicity`-Regelprofil
   bleibt über die bisherige eindeutige Erkennung lesbar.
5. **Bestand binden.** Die effektive Anforderung behält die Herkunft jeder expliziten
   Einstellung. Zur Neuanlage fehlende Werte mit den Vorgaben ergänzen. Beim
   Weiterverwenden zuerst das gespeicherte Layout lesen. Weggelassene Schemawerte
   übernehmen, explizite wirksame Widersprüche bei `ensure` und `extend` ablehnen.
   Bei reinen Datenaufträgen bestimmen SETTINGS, TRAFO, CLASSNAME, ATTRNAME,
   Modelltexte und der Katalog die Abbildung. Schemaoptionen aus einem kombinierten
   Profil lösen keine DDL aus. Fehler bei der Bindung beenden den Auftrag vor DML.

Die DB unterstützt weiterhin den [dokumentierten Validator-Umfang](../usage/database.md#gemeinsame-validator-konfiguration).
Ein gemeinsamer Optionsname eröffnet keine zusätzlichen Datenzugriffe. Katalogkennungen
wie `ilidata:` laufen über die bisherigen DB-Ressourcenregeln. Keine automatische Übernahme
von CSV-Quellen, Plugins oder Online-Referenzdaten des Standalone-Validators.
`ch.interlis.referenceData` des DB-Profils behält die bisherige Rolle beim Import.
Nicht ausführbare aktive Einstellungen werden mit Quelle und Schlüssel abgewiesen.

Bei einfachen Pfaden in einem DB-Profil gilt das Arbeitsverzeichnis, bei `file:` die
deklarierende INI. Innerhalb einer Validator-INI gilt für beide Formen das Verzeichnis
der einbindenden Datei. Auch inaktive lokale Validator-Dateien und deren transitive
Includes bleiben vor Überschreiben geschützt. Pfaderkennung aktiviert keine Regeln.
`--offline` unterbindet Netzverkehr für die Modell-, Profil- und Datenauflösung
einschliesslich indirekter Verweise. Die explizite JDBC-Verbindung bleibt möglich.
Lokale Quellen und geeignete vorhandene Cache-Einträge sind erlaubt. Der explizite Repositorypfad
ersetzt die Standardliste, `%ILI_FROM_DB` bleibt für die Bestandsbindung verfügbar.

### Validierung darf nicht unbemerkt ausfallen

| Fall | Wirkung |
|---|---|
| Datenauftrag ohne Profil oder explizite Abschaltung | Validator aktiv, auch ohne `--config`. |
| Profil mit `disableValidation=true` | Beim Datentransfer wirksam und deutlich gemeldet, einschliesslich Quelle. `--disable-validation=false` aktiviert die Prüfung wieder. |
| Direkte `--config` und geerbtes `disableValidation=true` | Für Datentransfers als Widerspruch melden und explizites `--disable-validation=false` verlangen. So wird die ausdrücklich gelieferte Datei nie still übergangen. |
| `--disable-validation` und direkte `--config` im Datentransfer | Bedienfehler. Eine nur geerbte Validator-Datei wird bei Abschaltung ausschliesslich als Eingabe geschützt. |
| `validate` | Immer prüfen. Geerbte Abschaltung melden und ignorieren. Explizite Abschaltung ablehnen. |
| `schemaimport`, `delete` oder `export-job-profile` | Keine Fachprüfung. Bei Anlage und Löschung eine direkte `--config` ablehnen. Beim Profilexport nur den angegebenen Verweis schreiben. |

`disableValidation=true` bleibt im exportierten ili2db-Profil aus Kompatibilitätsgründen
erhalten. Für Datenaufträge mit einem solchen Profil gehört die ausdrückliche Wahl zur Migration.

### Korrigierte Smart-Mapping-Profile erhalten

Der Schreiber bildet die effektiven gespeicherten Einstellungen ab. Er schreibt bei
`new-class` oder einer unvollständigen Menge globaler Transformationen zuerst
`noSmartMapping=true` und danach die gewählte Vererbung und die einzelnen Schalter.
`expandStruct` und `coalesceJson` bleiben unabhängig. `EXPANDED_ARRAY` ist eine
attributbezogene TRAFO-Angabe. Sie ist kein globaler INI-Schalter.

Die verbindliche Gegenprobe verwendet `Assoc1.Test.ClassA1b`. Der direkte Auftrag oben
und die Wiederanlage aus dem korrigierten Profil müssen in interlis-db die eigene
Tabelle `classa1b` und die Vererbung `newClass` ergeben. Für die TID `a1b` wird die
Verknüpfung über `classa1.t_id = classa1b.t_id` und der XTF-Rückexport geprüft.
Quelle des korrigierten Profils darf auch eine mit dem Original angelegte DB sein.
Bei einer alten verlustbehafteten INI oder dem alten Leser 5.5.2 ist `superClass`
für diesen Fall weiterhin die bekannte Grenze. Fehlende Information wird nicht erraten.
Für identische Wiederanlage mit dem Original bleibt der ursprüngliche Aufruf massgeblich.
Ein exportiertes Profil ist keine vollständige Sicherung aller Parameter oder Daten.

## Architektur im DB-Modul

Heute erledigen `Main.NativeOptions` und `Ili2dbCli` ähnliche Aufgaben mit verschiedenen
Defaults. `JobConfig.merge` erzeugt aus INI-Schlüsseln künstliche CLI-Namen und ruft
`Ili2dbCli.configurable` auf. `MetaConfigExport` schneidet Bindestriche von CLI-Namen ab.
`DatabaseCommand.Profile` vermischt Anbieter, Syntax und Transferregeln. Der Umbau trennt
diese Entscheidungen an den bestehenden Übergängen.

```mermaid
flowchart TD
    A["Main und CommandLineParser"] --> B["Geprüfte Argumente"]
    B --> R["CommandResolver"]
    P["JobProfileReader"] --> R
    V["ValidatorConfig und SDK-Resolver"] --> R
    J["JobResources und BackendRegistry"] --> R
    R --> E["Erklärung ohne DB-Zugriff"]
    R --> Q["DatabaseCommand.Request"]
    Q --> H["DatabaseApplication"]
    H --> L["SchemaPlan oder StoredLayout"]
    H --> T["DbTransfer und DbEventSource"]
    T --> D["DbValidation und Transfer-SDK"]
    H --> W["MetaConfigExport"]
    H --> O["Ergebnis und Diagnoseausgabe"]
```

Die folgenden Namen bezeichnen interne Verantwortlichkeiten. Bestehende Records und
Enums werden weiterverwendet. Es braucht weder ein neues Gradle-Modul noch eine öffentliche
Options-API oder einen generischen Konfigurationsbaukasten.

| Baustein | Vertrag und Änderung |
|---|---|
| `Main`, `CommandLineParser` | `Main` stellt Umgebung, Streams, Arbeitsverzeichnis, Abbruchsignal und Anbieter zusammen. Parser prüft ausschliesslich Argumente, Kardinalitäten und Syntax. Keine Dateien, keine Netz- oder JDBC-Zugriffe. Hilfe und Parser verwenden dieselben Befehlsdefinitionen. |
| Optionsdefinitionen | Eine fachliche Identität pro Einstellung. CLI-Namen und zulässige Befehle gehören zum Parser. INI-Schlüssel und historische Auswertungsregeln gehören zum Profil. `Ili2dbLayout.SchemaOption` und `AttributeTransformation` verlieren die Bindung an native Schalternamen. `Ili2dbSchemaOptions.checkStored` arbeitet mit fachlichen Werten. |
| `JobProfileReader` und `MetaConfigExport` | Derselbe explizite Schlüsselbestand zum Lesen und Schreiben des DB-Profils, einschliesslich Ausnahmen. Keine Ableitung durch Gross-/Kleinschreibung oder `substring(2)`. Die generische INI-Lesehilfe für `iliMetaAttrs` und die alte Regelsyntax bleibt getrennt nutzbar. |
| `CommandResolver` | Führt Eingaben, Validator, Modellwahl, Dateischutz und Anbieterprüfung zusammen. Wert und Herkunft nur so lange halten, wie Überschreibung, Erklärungen oder Bestandsabgleich sie erfordern. Zuerst ohne DB auflösen, bestehende SETTINGS erst in der Transaktion binden. Keine zweite Ausführung für `--explain-config`. |
| `BackendRegistry.Target` und `BackendProvider` | Anbieter lösen Anschlussparameter und zulässige JDBC-Properties auf. `JdbcParameters` mutiert keine CLI-Map. Die Dateiprüfung einschliesslich FileGDB-Verzeichnisgrenzen gilt auch für Logs, Skripte und Anhänge. Passwörter bleiben ausserhalb des Auftrags und werden erst beim Öffnen übergeben. |
| `DatabaseCommand.Request` | Behält Ziel, Modellwahl, typisierten Auftrag und `ExecutionOptions`. `arguments` und das bisherige Starter-`Profile` entfallen. `CreateSchema.specified` wird eine Menge fachlicher Schlüssel. `Delivery`, `Query` und Auftragsarten tragen die tatsächlich benötigten Entscheidungen. |
| `DatabaseApplication` | Bleibt allein für Ausführung, Transaktionsabschluss und Veröffentlichung zuständig. `create` verlangt ein neues Ziel, `ensure` und `extend` teilen sich die Bestandsbindung und `SchemaDelta`. Nur `ensure` darf bei fehlendem Bestand anlegen. Kombinierte Importe behalten `ImportWithSchema`. |
| Transfer und Prüfung | `DbTransfer`, `ImportSession`, `DbEventSource` und `DbValidation` bekommen die benötigten Werte direkt. Ein einheitliches Verhalten wird fest implementiert. `IdPolicy.NATIVE` wird fachlich als Auto-Wahl benannt. `DbInheritance.Profile` und `BackendProfile` bleiben, beide beschreiben unverändert fachliche Eigenschaften. |

**Beispiel für die Grenze.** `--create-basket-col` und `createBasketCol` ergeben
`SchemaOption.BASKET_COLUMN`. Der Plan entscheidet über `T_basket`. Beim Öffnen eines
Bestands entscheidet das gespeicherte Layout über die Bindung der Spalte. Ob eine BID
übernommen wird, entscheidet separat `Delivery.importBid`. Kein SQL-Code liest die Herkunft
des Schalters. Dasselbe gilt für die Wahl der XTF-Kopfmodelle und Domainbindungen, die
von der ID-Strategie unabhängig bleibt.

`JobResources` bleibt auf einen Lauf beschränkt. Eingaben, Includes, Modellquellen und
bekannte DB-Pfade werden vor konkurrierenden Ausgaben geschützt. Die Ausführung
verwendet dieselben gebundenen Modelle über alle Dateien einer Lieferung und die
bestehende Ereigniskette. Ein Streamende bestätigt noch keinen fachlich vollständigen
Auftrag. Erst nach Quellenende, Referenzauflösung, geforderter Validierung und
Nachskript darf der Host committen. Der Export veröffentlicht nur die fertige Datei.
Ein später Logfehler nach einem bestätigten Commit darf keinen Rollback vortäuschen.
Die separate Installation von PostGIS und `uuid-ossp` bleibt ein ausdrücklich
ausgewiesener Seiteneffekt, auch wenn der Folgeauftrag scheitert.

## Prozessvertrag

`version --json` nennt Projektversion, `gitCommit` soweit verfügbar, CLI-Vertragsversion,
JSON-Formatversion, Referenzstand und verfügbare Anbieter. Die Referenznummer 5.5.2
ist keine Produktversion. `--json` liefert für Version, Erklärung und ausführbare
DB-Aufträge genau ein UTF-8-Dokument auf stdout. Statusmeldungen, Warnungen und
`--verbose` gehen auf stderr. Hilfe und lesbare Versionsauskunft sind Textausgaben.
XTF, Profile und SQL bleiben eigene Dateiziele. `--log` und `--xtflog` behalten die
DB-spezifischen Inhalte. Maschinenlesbare Ausgaben enthalten keine ANSI-Sequenzen.

| Exit | Status | DB-Bedeutung |
|---:|---|---|
| 0 | `ok` | Auftrag im gewählten Umfang abgeschlossen. Eine abgeschaltete Prüfung wird als solche ausgewiesen. |
| 1 | `rejected` | Fachliche Ablehnung, ungültiger Transfer, Modellfehler, Widerspruch zum gespeicherten Schema oder nicht darstellbare Abbildung. |
| 2 | `usage-error` | Falsche Syntax oder Optionskombination, ungültiger Profilwert oder unzulässiges Zielargument. |
| 3 | `operational-error` | I/O, Treiber, Verbindung, unerwarteter SQL- oder interner Fehler. Keine ungefilterte JDBC-Ausgabe. |
| 4 | `cancelled` | Kontrollierter Abbruch. Bisherige Skripte mit `130` anpassen. |
| 5 | `incomplete` | Eine geforderte Fachprüfung blieb offen, ohne nachgewiesene Verletzung. Keine Schreibfreigabe oder XTF-Veröffentlichung. |

Die Einteilung folgt bei Betriebsausfällen und offenen Regeln dem Validator. Sein
`passed` setzt eine bestandene Prüfung voraus. Die DB meldet den Erfolg einer Operation
als `ok` und weist das Prüfergebnis separat aus. Der Compiler
fasst gewisse Betriebsfehler unter 1. DB-Fehler werden am Entstehungsort typisiert.
`DbValidation` kann bereits zwischen Verstössen und offener Abdeckung unterscheiden.
Keine Klassifikation anhand gerenderter Fehlertexte. Ein nachgewiesener Verstoss geht
offenen Prüfungen vor, ein technischer Abbruch einer blossen Befundzählung.

So könnte die DB einen abgelehnten Import mit bestätigtem Rollback melden.

```json
{"formatVersion":1,"command":"import","status":"rejected","exitCode":1,
 "phase":"validation","commit":"rolled-back","validation":"rejected",
 "diagnostics":[{"source":"interlis-db","message":"Validation failed"}]}
```

Der Commitstatus unterscheidet mindestens `not-applicable`, `not-started`,
`rolled-back`, `committed` und `unknown`. Bei unklarem Commit-Ergebnis niemals automatisch
erneut schreiben. Ausgabestatus und vorherige Erweiterungsinstallation separat melden.
Die DB darf vorhandene strukturierte SDK-Diagnosen referenzieren, ohne deren Codes oder
Texte umzuschreiben. Ein Fehler beim Schreiben von stdout selbst kann keine vollständige
JSON-Antwort garantieren.

`--explain-config` zeigt wirksame Werte, Ursprung, Überschreibungen und Warnungen.
Es verwendet dieselbe Auflösung wie die Ausführung, endet aber vor Verbindung, DDL,
Skript, Logdatei oder Ausgabe. Für die Erklärung nur die benötigten lokalen Dateien und
vorhandenen Cache-Einträge lesen. Fehlende Remoteinformationen, Headerbedingungen und
Bestandswerte als offen markieren. Die Erklärung verspricht keine erfolgreich geprüfte
DB-Verbindung. Bei `--job-profile schema.ini --disable-validation=false` stammt
`validation=on` von der CLI und überschreibt `disableValidation=true` aus
`schema.ini`. `--explain-config --json` zeigt beide Angaben ohne Geheimnisse.

[Weiter zum Refactoring-Plan](../development/cli-refactoring-plan.md)
