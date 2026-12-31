# Featureparität mit ili2db 5.5.2 ab Etappe W

[Aktueller Stand und Plan nach AE](feature-parity-plan.md) · Diese Seite dokumentiert die damalige Planung und die Abnahme von W bis AE.

**Ausgangsmessung vom 31. Dezember 2026 · interlis-db `1b9c01c`** · [Abgeschlossener Plan O bis V](feature-parity-plan-o-v.md) · [Neue Gegenproben](parity-after-v/README.md)

**W bis AE sind lokal umgesetzt und geprüft.** [AD](parity-ad/README.md) weist 66 austauschbare Gegenproben, eine bewusste Abweichung und fünf Referenzfehler aus. [AE](parity-ae/README.md) dokumentiert für DuckDB 103 positive Optionsnachweise und eine bewusst gesperrte Array-Abbildung. **Die Freigabe mit veröffentlichten SDKs bleibt offen.**

[W](testing.md#etappe-w) prüft Textspalten und Aufzählungen, [X](testing.md#etappe-x) Pflichtprüfungen und Schemaergänzungen. Mit [Y](testing.md#etappe-y) sind alle 112 vereinbarten Optionsnamen durch Aufrufe belegt, 104 von 104 für GeoPackage und 110 von 110 für PostGIS. Die Tests belegen ausgewählte Kombinationen. [Referenzfehler beim Textmapping](../usage/compatibility.md#textspalten-und-aufzählungen) begrenzen den Rückwechsel. [Z](testing.md#etappe-z) ergänzt die Modellwahl aus dem XTF-Header und den gespeicherten Quellen. [AA](testing.md#etappe-aa) prüft Teillieferungen und Übersetzungen, [AB](testing.md#etappe-ab) die CHBase-Originalmodelle. [Grenzen bei externen Textverweisen und Kodierung](../usage/compatibility.md#chbase-und-externe-textverweise) bleiben dokumentiert. [AC](testing.md#etappe-ac) ergänzt die physische Abbildung, optionale JSON-Koordinaten und die CRS-Auswahl in Klassen und Strukturen.

## Ausgangslage nach V

| Messung | GeoPackage | PostGIS | Bedeutung |
|---|---:|---:|---|
| [Optionsnamen im vereinbarten Umfang](../usage/ili2db-process.md) | 104/104 | 109/110 | Mindestens ein Prozessvergleich je Name. Bei V fehlte `--setupPgExt`. |
| [Schemaanlage](parity-i/schema.csv) | 151/151 | 151/151 | Erfolgreiche Originalanlagen, die auch dem Ersatz gelingen |
| [Identische Katalogmerkmale](parity-i/README.md) | 32/151 | 60/151 | Alle verglichenen physischen Merkmale stimmen überein |
| [Export des Originalimports](parity-s/transfer.csv) | 153/153 | 153/153 | Erfolgreicher Prozess mit dem Ersatz, unabhängig vom Inhalt |
| [Gleichwertiger Transfer](parity-s/README.md) | 148/153 | 149/153 | Beide Leser und beide Schreiber mit aktiver Validierung |
| [Neue Gegenproben](parity-after-v/probes.csv) | 29 von 34 | 28 von 33 | **Abweichungen** bei mindestens einem Aufruf mit erfolgreicher Referenzfolge |

[U](parity-u/README.md) wiederholte 348 Schemafälle und 1 456 Transferkombinationen. Diese Zahlen beschreiben den Stand von U vor den folgenden Änderungen. Für [V](parity-v/README.md) folgten gezielte Prüfungen. Die neue Messung auf V umfasst 36 bewusst schwierige Varianten pro Anbieter. Bei fünf der insgesamt 72 Varianten scheitert bereits die Referenz. **57 der 67 übrigen Varianten zeigen mindestens einen Abbruch beim Ersatz.** Dazu zählen wiederholte Ursachen in unterschiedlichen Kombinationen. Die Zahlen lassen sich weder zur S-Reihe addieren noch als Erfolgsquote für fremde Jobs lesen.

* **Physisches Schema.** Bei 186 der 210 abweichenden Anlagen unterscheiden sich ausschliesslich Schlüssel und Indizes der Metadaten. 21 betreffen zusätzlich oder ausschliesslich GeoPackage-Erweiterungen, zwei den DDL-Text und eine die physische Spaltenreihenfolge bei `ReferenceExt24`. Die [Unterschiede](parity-i/differences.csv) bleiben sichtbar. Reproduzierbare Unterschiede mit Auswirkung auf bestehendes SQL haben Vorrang.
* **Transfer.** Die neun Ausnahmen aus S bleiben erhalten. Acht Varianten verlieren beim Original den zweiten Punkt von `Attr8`, bei einer fehlen dem Originalexport geerbte Geometrien. `ExpandStruct24a` im angeglichenen Profil scheitert schon beim Referenzimport und liegt ausserhalb der 306. Das Nachbilden eines Datenverlusts ist kein Abnahmeziel.
* **Weitere Modelle.** [U](parity-u/corpus.csv) ordnete 97 zusätzliche Pfade zu. 25 betreffen Mapping, elf Compiler und zwei Modellquellen. Drei weitere sind Teilprofile. Es handelt sich um Dateien, teils mehrere pro Auftrag. Z bis AB übernehmen diese Fälle.
* **DuckDB.** Die Freigabe umfasst die [48 bisherigen Kombinationen](parity-n/README.md) und die [Zusatzfälle aus V](parity-v/README.md). [52 von 112 Namen](../usage/ili2duckdb-5.5.2.md) haben Prozessbelege. Nach Abzug derselben acht Ausschlüsse bleiben 104 Namen im Vergleich, davon 39 nur im Parser und 13 zusätzlich gesperrt.

## Umfang und gemeinsames Abnahmekriterium

**Java 25 ist die bewusst gewählte Laufzeit.** Die Java-Version zählt weder als Paritätslücke noch als künftige Arbeit. Vergleichsgegenstand sind die ausgelieferten Starter 5.5.2 mit INTERLIS 2.3/2.4 und XTF. INTERLIS 1, ILIGML, die Abbildungsregeln von ili2db 3.x, GUI und externe Plugins bleiben ausgeschlossen. Das betrifft `--translation`, `--skipPolygonBuilding`, `--keepAreaRef`, `--ILIGML20`, `--export3`, `--ver3-translation`, `--gui` und `--plugins`. Modellierte Übersetzungen mit `TRANSLATION OF` bleiben im Umfang. Für die zwei primären Anbieter verbleiben damit 112 unterschiedliche Optionsnamen von insgesamt 120.

Ein Auftrag ist austauschbar, wenn der Wechsel der entpackten Distribution am selben Pfad genügt. Argumente, Dateien, Konfiguration, Arbeitsverzeichnis und Datenbank bleiben gleich. Ein zusätzlicher Schalter, eine korrigierte Eingabe oder eine abgeschaltete Validierung zählt nur als Diagnosehilfe. Jede Etappe enthält ihre Tests und die Aktualisierung der Nachweise.

1. Den unveränderten Aufruf zuerst mit dem Original prüfen. Bei jedem betroffenen Anbieter das Schema mit dem Original anlegen, mit dem Ersatz schreiben und mit beiden lesen. Danach die Rollen tauschen. Auch einen befüllten Originalbestand übernehmen und wieder an das Original übergeben.
2. SQL-Katalog, SETTINGS, TRAFO, Zuordnungstabellen, Nutzdaten und XTF einschliesslich Header vergleichen. Gespeicherte IDs, TIDs, BIDs, Referenzen und Reihenfolgen bleiben erhalten. Bei unabhängigen Neuanlagen dürfen neu erzeugte technische IDs mit eindeutiger Zuordnung abweichen.
3. Einen späten Fehler provozieren, Daten, Metadaten und bisherige Ausgabedatei kontrollieren und korrigiert wiederholen. Die [Schutzregeln aus K](parity-k/README.md) bleiben bestehen. Exitcodes und von Skripten genutzte Meldungen von interlis-db prüfen. Compiler- und Validatorausgaben bleiben unverändert.
4. Jede Abweichung pro Aufruf mit Ursache, betroffenem Folgejob und Gegenprobe festhalten. Offene Befunde verhindern die Freigabe dieses Auftrags. Ein Referenzfehler bleibt separat ausgewiesen.

## Reihenfolge

P0 behebt belegte Abbrüche bei der Schemaanlage und der Weiterverwendung von Originalbeständen. P1 deckt weitere Abbildungen und Betriebsabläufe ab und prüft den gesamten Stand. P2 erweitert DuckDB. Die Zahlen beziehen sich auf die 57 abweichenden Varianten der neuen Reihe, jeweils über beide Anbieter zusammen. Die [CSV](parity-after-v/probes.csv) ordnet jede Variante genau einer Etappe zu. Abhängigkeiten wie die Modellwahl für CHBase werden bereits in Z behandelt.

| Priorität | Etappe | Gegenstand | Messbarer Ausgangspunkt |
|---|---|---|---|
| P0 | W | Textspalten und Aufzählungen | 13 Abweichungen |
| P0 | X | Pflichtprüfungen und Schemaerweiterung | 10 Abweichungen |
| P0 | Y | PostgreSQL-Erweiterungen | Separater Test, einziger fehlender Optionsname |
| P0 | Z | Modellwahl, XTF-Header und Abhängigkeiten | 12 Abweichungen |
| P0 | AA | Externe Referenzen, Assoziationen und Übersetzungen | 6 Abweichungen |
| P0 | AB | CHBase, Mehrsprachigkeit und Kataloge | 16 Abweichungen |
| P1 | AC | Physisches Schema, Geometrien und CRS | Katalogbefunde aus I und offene Abbildungen |
| P1 | AD | Bestehende Skripte und vollständige Austauschprüfung | Teilprofile und Wiederholung mit denselben ZIPs |
| P2 | AE | DuckDB | 39 Parsernachweise und 13 zusätzliche Sperren |

### W · Textspalten mit den tatsächlichen Smart-Vorgaben

`DbScalarText.checkProfile` weist `EXPANDED_STRUCTURE` schon als aktive Voreinstellung ab. `Ili2dbCli` aktiviert sie standardmässig. Zuerst `text` und `textnosmart` aus der [CSV](parity-after-v/probes.csv) als Regressionstests übernehmen. Die Entscheidung an der tatsächlichen Abbildung des Attributs treffen. Dieselbe Regel bei Neuanlage, in `DbSchemaReader` und beim Ergänzen verwenden.

Für Enum23b die physische Textspalte von der zusätzlichen Lookup-Tabelle, den IDs, ITF-Codes und Anzeigespalten unterscheiden. `--createEnumTabs`, `--createEnumTabsWithId`, `--createSingleEnumTab`, `--createEnumColAsItfCode` und `--createEnumTxtCol` je mit Standardmapping und `--noSmartMapping` vergleichen.

**Abnahme.** Simple23 enthält `gugus` und Enum23b liefert für TID 2 den Code `Test2.Test2a` aus den richtigen Spalten. Zuordnung, Lookup-Zeilen und Rückexport stimmen. Die Referenzfehler bei `expand` auf beiden Anbietern und bei `label` auf PostGIS gesondert prüfen. Ein leerer Zusatztext darf keinen Fachwert vernichten.

### X · Smart1, Smart2 und Ergänzungen bestehender Schemata

In `SchemaPlan` und `StoredLayout` die wirksamen `--createMandatoryChecks` mit Simple23 und Assoc1 für Smart1, Smart2 und newClass abgleichen. Bei `Assoc1.Test.StructA2.refa2` den zusätzlichen ATTRNAME-Eintrag für die Prüfbedingung von der Zielspalte unterscheiden. Ein beschädigtes Mapping muss weiterhin scheitern.

`DatabaseApplication.applyAddition` und `SchemaDelta` sollen den gespeicherten Schlüssel und die aktiven Prüfungen auch bei einer unabhängigen Ergänzung übernehmen. `rowkey` und `mandatory` erweitern ein befülltes Simple23 um Enum23b. Zusätzlich `--import --doSchemaImport` und eine Wiederholung prüfen.

**Abnahme.** Der alte Schlüssel, `o1` und `gugus` bleiben erhalten. Bei `RowKey` führen auch die neuen Tabellen den richtigen Primärschlüssel. Beide Werkzeuge können anschliessend beide Modelle lesen und ändern. Unzulässige Referenzen, abweichende Schlüssel und fehlgeschlagene kombinierte Importe hinterlassen keinen Teilbestand. Bestehende Fachtabellen werden nicht stillschweigend umgebaut.

<a id="eingeplant-für-postgresql"></a>

### Y · Automatische Einrichtung von PostgreSQL-Erweiterungen

`--setupPgExt[=B]` nur für ili2pg durch den Verbindungsauftrag bis `PostgisBackend.open` führen. Vor der PostGIS-Prüfung bei expliziter Aktivierung zuerst `postgis`, dann `"uuid-ossp"` mit `CREATE EXTENSION IF NOT EXISTS` in der Zieldatenbank aktivieren. Keine Rechteerhöhung und keine Installation von Systempaketen. Ohne Schalter und mit `=false` bleibt die Einrichtung aus.

**Abnahme.** [Die beobachtete Transaktionsgrenze](parity-after-v/README.md#postgresql-erweiterungen) nachweisen. Nach einem fehlerhaften Nachskript bleiben die Erweiterungen beim Original installiert. Die Fachtabelle fehlt. Zusätzlich leere und vorbereitete Datenbanken, fehlende Rechte, Abbruch bei der zweiten Erweiterung, wiederholte Aufrufe, Import, Export und `--validate` im Testcontainer vergleichen. Bei Erfolg den Optionsnachweis auf 110/110 für PostGIS und 112/112 gemeinsame und anbieterspezifische Namen aktualisieren.

### Z · Modellwahl aus der Lieferung und gespeicherten Quellen ableiten

`ModelSelection.header` behält derzeit die Modellnamen. `JobResources.model` sucht im Index zuerst 2.4, dann 2.3. Die Sprachversion der Lieferung über die vorhandene Headerprüfung des Transfer-SDK bis zur Auflösung der Wurzelmodelle und ihrer Importe erhalten. Gemischte Indexe mit Simple und Basis testen. Modellversion und INTERLIS-Sprachversion getrennt behandeln.

Bei MultiLine1, MultiSurface1 und MultilingualText1 die im Header genannten Modelle, die für die Kompilation benötigten Quellen und die zu speichernden Fachklassen unterscheiden. `%ILI_FROM_DB` und die explizite Modellwahl müssen beide funktionieren. Unbekannte Objekte, nicht auflösbare Abhängigkeiten und widersprüchliche Quellen bleiben Fehler.

**Abnahme.** `mixed23` speichert `a23`. Für `mixed24` die alten Attribute im 2.4-Header gezielt im kompatiblen Leser des Transfer-SDK gegen das Original prüfen. Die unveränderte Datei mit `a24` ist der Massstab. Eine Sonderbehandlung darf das strikte native Profil nicht ändern. Bei `line` und `surface` mit und ohne explizite Modellwahl alle Teile, Punkte, SRIDs und die Nullvariante prüfen. Der funktionierende Export aus Originalbeständen bleibt erhalten.

### AA · Externe Ziele bei Teillieferungen und Übersetzungen

Zuerst `Oid2a.xtf` und `Oid2b.xtf` separat mit eingeschalteter Validierung importieren. `ReferenceLookup` und `DbValidation` müssen dasselbe Ziel im gültigen Transaktionsstand sehen. Die Referenzdaten über den vorgesehenen Validatorvertrag bereitstellen. Dabei nur die erforderlichen Objekte lesen. Keine pauschale Unterdrückung von `REFERENCE_TARGET_MISSING`. Bei CatalogueSurvey 2.3 und 2.4 auch den einzelnen Survey-Export prüfen.

Dann in `DbMapping` die topicübergreifende 1:1-Beziehung von Assoc2 und in `DbTranslations` die kanonische Zuordnung von Rollen und Strukturreferenzen in Translation23 behandeln. Die vier Assoc2-Dateien und die acht Kombinationen aus Ursprungs- und Übersetzungssprache aus U verwenden.

**Abnahme.** Der SQL-Join `classdb.a → classda.t_id` trifft die gespeicherte UUID. In Assoc2 zeigt `b2` auf `a2`. Beide Leser erhalten Identität, Sprache und Basketzuordnung auch nach einem Update. Falsche BID, falscher Typ, uneindeutiges, gelöschtes oder fehlendes Ziel führen zum Rollback. Der korrigierte Folgejob gelingt ohne `--disableValidation`.

### AB · CHBase mit unveränderten Originalmodellen

Auf Z aufbauen. Bei MultilingualText1 die Nullbarkeit der Sprachspalten, bei MultilingualText_V2 die geerbte Komposition und bei MultilingualTextCustom die explizite Abbildung in `DbTextExpansion` mit den Referenztabellen vergleichen. Für `meta` die betroffene Datei und Kodierung isolieren. Ein unlesbares, tatsächlich benötigtes Modell muss eindeutig gemeldet werden.

Bei CatalogueObjects1, ExtRef1, CatalogRef23 und MetaInfo23 zuerst genau die vom Original benutzten Quellen und Versionsstände im Compiler reproduzieren. Quellenfehler im DB-Modul korrigieren. Bleibt ein semantischer Compilerbefund, diesen mit minimalem Beispiel im zuständigen Projekt klären. Keine textuelle Umschreibung der Modelle und keine ausgeblendeten Diagnosen. Bis zur Klärung bleibt der konkrete Auftrag offen.

**Abnahme.** Alle belegten Sprachen und der Wert ohne Sprachangabe sind aus SQL und XTF rekonstruierbar. Die Originaldateien aus U einschliesslich der Schreibweisen von UUIDs, separaten Kataloglieferungen und Metadaten mit beiden Werkzeugen prüfen. Das eigene CatalogueSurvey-Modell bleibt eine ergänzende Kontrolle. `custom` ohne Modellauswahl scheitert auch im Original, `customexplicit` muss funktionieren.

### AC · Physische Abbildung und Geometrien

* Bei `ReferenceExt24` auf PostGIS die Reihenfolge von `liste_itemone` und `liste_itemtwo` in beiden Hilfstabellen bei wiederholter Anlage und positionalem SQL prüfen. Ist die Reihenfolge stabil, diese bei Neuanlagen übernehmen. Bestehende Schemata weiter über gespeicherte Namen lesen. Für die beiden Metadatenschlüssel die relevante Indexnutzung prüfen. Wechselnde Reihenfolgen der Referenz, zusätzliche korrekte GeoPackage-Registrierungen und reine Formatierung rechtfertigen keinen Umbau.
* Die [noch offene JSON-Abbildung](../usage/database.md#referenzprofil) für optionale LIST- und BAG-Attribute mit `COORD` oder `MULTICOORD` ergänzen. Die Obergrenze ist eins. Einfügen, Ersetzen, Leeren und Rückexport mit Dimension, Präzision und Reihenfolge prüfen. Mehrwertige Verlustfälle aus S bleiben gesperrt.
* Die [CRS- und Projektionsprofile](../usage/compatibility.md#referenzsysteme) mit abgeleiteten Klassen, Strukturen, zwei belegten Varianten und gemischten Baskets erweitern. `--multiSrs`, `--altSrsModel`, `--domains`, `--exportCrsModels` und `--exportModels` gegen Originalbestände prüfen. Daneben fehlende Hierarchie-Enden, EXTENDED- und OID-Varianten, eigene Linienformen und inkrementelle XTF-Aufträge zunächst mit dem Original auf einen funktionierenden Hin- und Rückweg prüfen.

**Abnahme.** Katalogvergleich I vollständig wiederholen. Jede geänderte Differenz begründen. Bei zusätzlichen Modellformen nur nachgewiesen ausführbare 5.5.2-Aufträge als Ziel werten und für diese den Wechseltest verlangen. Kein stiller Wechsel des CRS, keine entfallene Geometrie und kein Verlust von Reihenfolgen.

### AD · Bestehende Skripte prüfen und die Freigabe absichern

1. Für die [Betriebsoptionen](../usage/compatibility.md) je einen unveränderten Job für Repository und MetaConfig, Validierung und Logs, SQL-Skripte sowie ZIP-Anhänge ausführen. Als Grundlage die Fälle aus L und T verwenden, vorhandene reale Auftragsdateien mit anonymisierten Verbindungen ergänzen. Fehlende Standardparameter wie `--dbschema`, wiederholte Schalter, `=false`, INI-Vorrang und Kombinationen von `--validConfig`, `--dbparams` und `--exportMetaConfig` testen. Funktionen des Originals und bisherige Schutzentscheidungen jeweils getrennt belegen.
2. DB-eigene Exitcodes, stdout, stderr, Text- und XTF-Log sowie Dateien prüfen. Wo bestehende Skripte auf eine abweichende Meldung oder einen fehlenden Parameterwert angewiesen sind, die Schnittstelle angleichen. Keine Nachahmung von Zeitstempeln oder internen Stacktraces. Keine impliziten Löschvorgänge oder neuen Netzwerkzugriffe aus einer Konfigurationsdatei.
3. Die neuen Fälle als ausführbare Mischtests in die [Freigabeprüfung U](../../tools/qualify_ili2db.py) aufnehmen. Mit einem einzigen Satz der auszuliefernden ZIPs `check`, `dbTest`, `dbInteropTest`, I und S, die Zusatzfälle und die beiden Volumenaufträge wiederholen. Den Lauf auch mit den für die Distribution vorgesehenen SDK-Artefakten ohne lokale Build-Ersetzungen prüfen.

**Abnahme.** Die zehn positiven Kontrollen müssen erfolgreich bleiben. Für die 57 Abweichungen ist das Ziel jeweils derselbe erfolgreiche Auftrag mit geprüftem Inhalt. Jede verbleibende Ausnahme braucht einen ausdrücklichen Entscheid. Die fünf Referenzfehler separat erneut prüfen. Je Anbieter und Auftrag einen Status ausweisen. Möglich sind **austauschbar**, **bewusst abweichend**, **Referenzfehler** oder **offen**. Die PostgreSQL-Probe aus Y gehört ebenfalls in diesen Bericht. Kein ungeklärter Fehler in einem freigegebenen Auftrag. Die 297 erfolgreichen Transfervergleiche bleiben mindestens erhalten. Unerwartete Auslassungen, Archivwechsel und unerklärte Katalogänderungen müssen die Prüfung abbrechen. Die Freigabe gilt je Einsatzprofil.

### AE · DuckDB nach den beiden primären Anbietern

Die [Optionsliste](../usage/ili2duckdb-5.5.2.md) pro Name abarbeiten. Zuerst Smart1 und Smart2, Text, Enum, Pflichtprüfungen und Referenzen mit den erfolgreich abgeschlossenen Fällen aus W bis AB prüfen. Danach Validierungsprofile, Proxy und Protokolle. Für die 13 zusätzlich gesperrten Namen jeweils die Wirkung des Originals nachweisen und die funktionierenden Varianten übernehmen.

| Bereich | Zusätzlich gesperrte Optionen |
|---|---|
| Namen und Metadaten | `--t_id_Name`, `--nameByTopic`, `--nameLang`, `--createNlsTab`, `--iliMetaAttrs` |
| CRS | `--domains`, `--altSrsModel`, `--exportCrsModels` |
| Betrieb | `--dbparams`, `--exportMetaConfig`, `--createscript`, `--dropscript`, `--attachmentsPath` |

**Abnahme.** Alle 104 im Umfang liegenden Namen mit Prozessbeleg oder konkret begründeter Abweichung dokumentieren. Die 48 Kombinationen aus N und die Aufträge aus V bleiben grün. Zusätzlich Katalog, Rückwechsel, Dateisperre und Rollback prüfen. Für XYZ und SQL-Arrays bleiben die [nachgewiesenen Verluste bzw. Exportfehler](parity-v/README.md#grenzen) massgeblich. `--strokeArcs` bleibt Voraussetzung für die bisherige XY-Freigabe. `--createFk` garantiert dort weiterhin keine physische Fremdschlüsselprüfung.
