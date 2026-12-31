# Optionsnachweis für die Starter 5.5.2

Grundlage sind die 120 Namen und Parserstellen im [Inventar der Referenz](ili2db-5.5.2.md). Hier gelten die [kompatiblen Starter](compatibility.md) für INTERLIS 2.3 und 2.4. Der [Vergleich vollständiger Aufträge](../development/parity-m/README.md) zeigt die getesteten Kombinationen und Laufzeitvoraussetzungen. Für DuckDB gelten das [separate Inventar mit 112 Namen](ili2duckdb-5.5.2.md) und die [Wechseltests für ausgewählte Jobs](../development/parity-ae/README.md).

**112 Namen sind in mindestens einem Profil verwendbar, 8 sind ausgenommen.** GeoPackage hat 112 zutreffende Namen, davon 104 mit Vergleich. PostgreSQL/PostGIS hat 118 zutreffende Namen, davon 110 mit Vergleich. Die Zählung sagt nichts über den Anteil abgedeckter Jobs aus.

* Die Spalten G und P stehen für ili2gpkg und ili2pg. Ein Link bezeichnet den Prozessvergleich mit mindestens einem geprüften Aufruf. „Aus“ ist eine bewusste Ausnahme mit Fehlerstatus 1, „–“ gehört nicht zum Parser des jeweiligen Originals. Der ausführliche [Versuchsbericht](../development/parity-l/README.md) nennt die geprüften Kombinationen und Gegenbeispiele.
* Die Vorgabe beschreibt die Referenz ohne den Schalter. Die letzte Spalte nennt die Wirkung im geprüften Profil bzw. die Referenzwirkung und den Grund der Ausnahme. Für alle ausgeschlossenen Schreibweisen gilt, dass interlis-db die Arbeit vor dem Öffnen der Datenbank abbricht.
* `[=B]` steht für einen Schalter mit optionalem booleschem Wert. Der nackte Schalter aktiviert ihn. Die Angabe `=false` kann abhängig von der Option auch nur das Aktivieren unterlassen. Der Ersatz verlangt genau eine aktive Hauptoperation. Grossgeschriebene Parameter folgen als eigenes Argument, Listen als ein durch Semikolon getrenntes Argument.

| Parameterform | G | P | Vorgabe | Wirkung, Ergebnis und Grenzen |
|---|---|---|---|---|
| `--schemaimport[=B]` | [Austausch][proc] | [Austausch][proc] | keine Aktion | Legt Schema und Modellmetadaten an. [Wiederholung und additive Ergänzung](compatibility.md#bestehende-schemata-ergänzen) sind für geprüfte Profile möglich. |
| `--import[=B]` | [Austausch][proc] | [Austausch][proc] | keine Aktion | Importiert eine XTF-Lieferung in einer Transaktion. |
| `--update[=B]` | [Austausch][mutation] | [Austausch][mutation] | keine Aktion | Aktualisiert ausgewählte Baskets des benannten Datensatzes unter Erhalt bestehender Identitäten. |
| `--replace[=B]` | [Austausch][mutation] | [Austausch][mutation] | keine Aktion | Ersetzt den Datensatzinhalt. Filter gelten für die neue Lieferung. |
| `--delete[=B]` | [Austausch][mutation] | [Austausch][mutation] | keine Aktion | Löscht einen Datensatz. Filter werden zum Schutz vor vollständiger Löschung abgewiesen. |
| `--export[=B]` | [Austausch][proc] | [Austausch][proc] | keine Aktion | Schreibt eine XTF-Datei. Bei Fehler bleibt die vorherige Ausgabe erhalten. |
| `--validate[=B]` | [Austausch][proc] | [Austausch][proc] | keine Aktion | Prüft die DB-Auswahl ohne Ausgabe einer Datendatei. |
| `--exportMetaConfig[=B]` | [L][ops], [T][Ttests] | [L][ops], [T][Ttests] | keine Aktion | Schreibt die aus SETTINGS abgeleitete INI über --metaConfig. |
| `--export3` | Aus | Aus | aus | Liest das alte 3.x-Layout mit anderer Modellablage. Es fehlt ein Leser für die alte Struktur. Bestehende 3.x-Jobs bleiben beim Original. |
| `--doSchemaImport[=B]` | [Austausch][mutation] | [Austausch][mutation] | aus | Erzeugt, bindet oder ergänzt das Schema und importiert in derselben Transaktion. |
| `--ver4-noSchemaImport[=B]` | [L][ops] | [L][ops] | aus | Schaltet die implizite Anlage beim Import in Argumentreihenfolge aus. Veraltet. |
| `--deleteData[=B]` | [Austausch][mutation] | [Austausch][mutation] | aus | Leert beim Import das ganze abgedeckte Schema. Schutz vor unvollständiger Modellauswahl und leerer Lieferung. Beim Schemaimport bleiben Daten erhalten. |
| `--gui[=B]` | Aus | Aus | ohne Argumente GUI | Startet den grafischen Dialog. Die Starter sind für nichtinteraktive Jobs ausgelegt. Auch ohne Argumente erscheint keine GUI. |
| `--help` | [Austausch][proc] | [Austausch][proc] | aus | Gibt die verfügbaren Aufrufformen auf stderr aus. |
| `--version` | [Austausch][proc] | [Austausch][proc] | aus | Meldet Profilversion 5.5.2 und kennzeichnet interlis-db auf stderr. |
| `--dbfile DATEI` | [Austausch][proc] | – | kein Pfad | Wählt das GeoPackage. |
| `--gpkgMultiGeomPerTable[=B]` | [L][ops] | – | aus | Erlaubt mehrere Geometriespalten pro Tabelle anstelle der Auslagerung. |
| `--dbhost HOST` | – | [Austausch][proc] | localhost | Wählt den PostgreSQL-Server. |
| `--dbport PORT` | – | [Austausch][proc] | 5432 | Wählt den PostgreSQL-Port. |
| `--dbdatabase DB` | – | [Austausch][proc] | keine Datenbank | Bestimmt die JDBC-Datenbank. |
| `--dbusr BENUTZER` | – | [Austausch][proc] | kein Benutzer | JDBC-Benutzer. Expliziter Wert hat Vorrang vor user in der Property-Datei. |
| `--dbpwd PASSWORT` | – | [Austausch][proc] | kein Passwort | JDBC-Passwort. Expliziter Wert hat Vorrang vor password in der Property-Datei. |
| `--dbschema SCHEMA` | – | [Austausch][proc] | nicht gesetzt | Wählt den PostgreSQL-Namensraum. Ohne Angabe gilt das aktuelle Schema der Verbindung. |
| `--oneGeomPerTable[=B]` | – | [L][ops] | aus | Lagert weitere Geometriespalten in eigene Tabellen aus. |
| `--setupPgExt[=B]` | – | [Y][Ytests] | aus | Aktiviert `postgis` und `uuid-ossp` vor der Auftragstransaktion. [Rechte und Teilfehler](compatibility.md#postgresql-erweiterungen). |
| `--dbparams DATEI` | [L][ops] | [L][ops] | keine Datei | UTF-8-Properties für JDBC. Nur die dokumentierten Treiberoptionen werden zugelassen. |
| `--modeldir PFADLISTE` | [L][ops] | [L][ops] | Suchpfad laut L | Lokale Verzeichnisse, Platzhalter und explizite HTTP(S)-Indizes für Modelle. DatasetIdx16 für ilidata. |
| `--models MODELLLISTE` | [L][ops] | [L][ops] | aus Quelle | Setzt die Modellwurzeln aus der Liste, sonst aus ILI, XTF-Header oder ausgewähltem Bestand. |
| `--dataset NAME` | [Austausch][proc] | [Austausch][proc] | automatisch oder alle | Benennt beim Import den Datensatz, wählt ihn für die Abfrage und ist Pflicht bei Update, Replace und Delete. |
| `--baskets BIDLISTE` | [Austausch][proc] | [Austausch][proc] | alle | Filtert anhand der BID-Liste. Abfragefilter schliessen sich gegenseitig aus. |
| `--topics TOPICLISTE` | [Austausch][mutation] | [Austausch][mutation] | alle | Filtert anhand qualifizierter Topic-Namen. |
| `--exportModels MODELLLISTE` | [L][ops] | [L][ops] | wie Auswahl | Projiziert die Ausgabe auf die ausgewählten unterstützten Modellwurzeln. |
| `--exportCrsModels MODELL` | [R][Rtests] | [R][Rtests] | keine Umleitung | Wählt das Ausgabemodell des gespeicherten CRS-Paars. Eine belegte inaktive Geometriespalte führt zum Abbruch. |
| `--translation PAARE` | Aus | Aus | keine Paare | Ordnet externe Übersetzungen von INTERLIS 1 zu. Ohne ITF-Abbildung ist diese Zuordnung nicht möglich. Nur modellierte Übersetzungen verwenden. |
| `--ver3-translation[=B]` | Aus | Aus | aus | Erzeugt getrennte Tabellen für Übersetzungen nach älteren Regeln. Die gemeinsame Originalabbildung kann dieses Layout nicht lesen. |
| `--ver4-translation[=B]` | [L][ops] | [L][ops] | Originalabbildung | Veraltete Wahl der gemeinsamen Abbildung von TRANSLATION OF. Bei der Anlage mit Hinweis akzeptiert. |
| `--ILIGML20[=B]` | Aus | Aus | aus | Wählt ILIGML 2.0. Das Transferprofil enthält keinen GML-Codec. Kein Ersatzformat wird ausgegeben. |
| `--attachmentsPath VERZEICHNIS` | [T][Ttests] | [T][Ttests] | kein eigener Pfad | Lokaler ZIP-Import mit genau einem XTF. Anhänge unter XTF-Name und erster Basket-ID ablegen. Kollisionen führen zum Abbruch. |
| `--proxy HOST` | [L][ops] | [L][ops] | JVM-Einstellung | Wählt den HTTP-Proxy pro Auftrag für explizite Repository-URLs. |
| `--proxyPort PORT` | [L][ops] | [L][ops] | HTTP-Standard 80 | Setzt den Port zum Proxy. Erfordert --proxy. |
| `--createBasketCol[=B]` | [Austausch][proc] | [Austausch][proc] | aus | Erzeugt T_Basket und ermöglicht Datensatzselektion. |
| `--createTidCol[=B]` | [Austausch][proc] | [Austausch][proc] | aus | Erzeugt T_Ili_Tid für gewöhnliche Transferkennungen. |
| `--importTid[=B]` | [Austausch][proc] | [Austausch][proc] | aus | Speichert gewöhnliche TIDs bei vorhandener Spalte. |
| `--importBid[=B]` | [Austausch][proc] | [Austausch][proc] | aus | Speichert gewöhnliche BIDs in der Basket-Tabelle. |
| `--exportTid[=B]` | [Austausch][proc] | [Austausch][proc] | aus | Gibt gespeicherte Transferkennungen aus. Konkrete OIDs bleiben verbindlich. |
| `--createDatasetCol[=B]` | [L][ops] | [L][ops] | aus | Ergänzt die Datensatznamensspalte der Fachtabellen. |
| `--createStdCols[=B]` | [L][ops] | [L][ops] | aus | Ergänzt Benutzer und Zeitstempel. |
| `--createImportTabs[=B]` | [Austausch][proc] | [Austausch][proc] | aus | Führt Import- und Basketstatistik. Erfordert Basketspalten. |
| `--t_id_Name NAME` | [Schema][physical] | [Schema][physical] | T_Id | Wählt die physische Primärschlüsselspalte. |
| `--idSeqMin LONG` | [T][Ttests] | [L][ops] | keine Vorgabe | Untere Grenze der PostgreSQL-Sequenz. GeoPackage prüft die Zahl und verwendet den normalen Tabellenzähler. |
| `--idSeqMax LONG` | [T][Ttests] | [L][ops] | keine Vorgabe | Obere Grenze der PostgreSQL-Sequenz. GeoPackage prüft die Zahl und verwendet den normalen Tabellenzähler. |
| `--noSmartMapping[=B]` | [L][ops] | [L][ops] | aus | Setzt Vererbung auf newClass und entfernt die automatischen Transformationen. |
| `--smart1Inheritance[=B]` | [Schema][physical] | [Schema][physical] | ein | Wählt Smart1 für die Vererbung. |
| `--smart2Inheritance[=B]` | [Schema][physical] | [Schema][physical] | aus | Wählt Smart2 für die Vererbung. |
| `--coalesceCatalogueRef[=B]` | [L][ops] | [L][ops] | ein | Fasst unterstützte Katalogreferenzen in der Eigentümertabelle zusammen. |
| `--coalesceMultiSurface[=B]` | [L][ops] | [L][ops] | ein | Speichert unterstützte Flächensammlungen in einer Geometriespalte. |
| `--coalesceMultiLine[=B]` | [L][ops] | [L][ops] | ein | Speichert unterstützte Liniensammlungen in einer Geometriespalte. |
| `--coalesceMultiPoint[=B]` | [Schema][physical] | [Schema][physical] | ein | Speichert unterstützte Punktsammlungen in einer Geometriespalte. |
| `--coalesceArray[=B]` | [Schema][physical] | [Schema][physical] | ein | Wählt die Array-Abbildung geeigneter Listen. |
| `--coalesceJson[=B]` | [L][ops] | [L][ops] | ein | Wählt die JSON-Abbildung passender Strukturen. |
| `--expandStruct[=B]` | [L][ops] | [L][ops] | ein | Aktiviert die Expansion geeigneter Strukturwerte in Spalten. SQL-Nachweis über structTrafo. |
| `--expandMultilingual[=B]` | [L][ops] | [L][ops] | ein | Expandiert unterstützte mehrsprachige Werte in Sprachspalten. |
| `--expandLocalised[=B]` | [L][ops] | [L][ops] | ein | Expandiert unterstützte lokalisierte Werte. |
| `--disableNameOptimization[=B]` | [Q][names] | [Q][names] | aus | Qualifiziert Tabellen mit Modell und gegebenenfalls Thema. |
| `--nameByTopic[=B]` | [Schema][physical] | [Schema][physical] | aus | Stellt den Topic-Namen bei der Tabellenbildung voran. |
| `--nameLang SPRACHE` | [Q][names] | [Q][names] | keine Wahl | Wählt SQL-Namen in der Reihenfolge der Sprachen, etwa `de;it`. Die INTERLIS-Pfade bleiben kanonisch. |
| `--maxNameLength LÄNGE` | [Q][names] | [Q][names] | 60 | Verkürzt SQL-Namen. Unterstützt werden Längen von 16 bis 60, geprüft mit 20 und 60. |
| `--sqlEnableNull[=B]` | [L][ops] | [L][ops] | aus | Unterdrückt die Erzeugung obligatorischer NOT-NULL-Spalten. |
| `--sqlColsAsText[=B]` | [L][ops] | [L][ops] | aus | Speichert skalare Codes als Text, auch mit Smart-Vorgaben und Lookup-Tabellen. [Grenzen bei EXPAND und Enum-Labels](compatibility.md#textspalten-und-aufzählungen). |
| `--sqlExtRefCols[=B]` | [L][ops] | [L][ops] | aus | Speichert unterstützte externe Referenzen als Text. |
| `--createFk[=B]` | [Schema][physical] | [Schema][physical] | aus | Erzeugt Fremdschlüssel für die unterstützten Beziehungen. |
| `--createFkIdx[=B]` | [Schema][physical] | [Schema][physical] | aus | Erzeugt Indizes auf Fremdschlüsselspalten. |
| `--createGeomIdx[=B]` | [L][ops] | [L][ops] | aus | Aktiviert RTree bzw. räumliche Indizes für die Geometriespalten. |
| `--createTypeDiscriminator[=B]` | [Schema][physical] | [Schema][physical] | nach Bedarf | Erzwingt die Typkennzeichnung im unterstützten Mapping. |
| `--createTypeConstraint[=B]` | [Schema][physical] | [Schema][physical] | aus | Erzeugt eine Prüfung für zulässige Typkennungen. |
| `--createUnique[=B]` | [L][ops] | [L][ops] | aus | Erzeugt abbildbare Eindeutigkeitsregeln. |
| `--createNumChecks[=B]` | [L][ops] | [L][ops] | aus | Erzeugt Bereichsprüfungen für numerische Spalten. |
| `--createTextChecks[=B]` | [L][ops] | [L][ops] | aus | Erzeugt Prüfungen für Textspalten. |
| `--createDateTimeChecks[=B]` | [L][ops] | [L][ops] | aus | Erzeugt die unterstützten Zeit- und Datumsprüfungen. |
| `--createMandatoryChecks[=B]` | [L][ops] | [L][ops] | aus | Aktiviert [Pflichtprüfungen](compatibility.md#bestehende-schemata-ergänzen) für die geprüften lokalen Referenzen mit Smart1, Smart2 und newClass. |
| `--createMetaInfo[=B]` | [L][ops] | [L][ops] | aus | Speichert zusätzliche Modellmetadaten. |
| `--createNlsTab[=B]` | [Q][names] | [Q][names] | aus | Legt T_ILI2DB_NLS an und ergänzt die Bezeichnungen bei weiteren Modellen. |
| `--iliMetaAttrs DATEI` | [Q][names] | [Q][names] | keine Datei | Liest lokale Abschnitte mit skalaren Metadaten. Inline-Werte haben Vorrang. Externe Änderungen von CRS, ili2db.mapping oder ili2db.oid sind ausgenommen. |
| `--createSingleEnumTab[=B]` | [L][ops] | [L][ops] | aus | Erzeugt eine gemeinsame Enumerationstabelle. |
| `--createEnumTabs[=B]` | [Schema][physical] | [Schema][physical] | aus | Erzeugt Tabellen je Enumeration. |
| `--createEnumTabsWithId[=B]` | [Schema][physical] | [Schema][physical] | aus | Erzeugt Enumerationstabellen mit technischen Schlüsseln. |
| `--createEnumTxtCol[=B]` | [Schema][physical] | [Schema][physical] | aus | Ergänzt lesbare Enum-Texte. |
| `--createEnumColAsItfCode[=B]` | [L][ops] | [L][ops] | aus | Speichert die numerische ITF-Codierung der Enumeration im XTF-Profil. |
| `--beautifyEnumDispName[=B]` | [L][ops] | [L][ops] | aus | Erzeugt Anzeigetexte mit ersetzten Unterstrichen. |
| `--defaultSrsAuth AUTH` | [L][ops] | [L][ops] | EPSG | Bestimmt die CRS-Behörde. Unterstützt ist EPSG. |
| `--defaultSrsCode CODE` | [L][ops] | [L][ops] | aus Modell | Ergänzt den fehlenden EPSG-Code. |
| `--modelSrsCode PAARE` | [R][Rtests] | [R][Rtests] | keine Zuordnung | Modellbezogene EPSG-Codes als A=2056;B=21781. Eine explizite Domänenangabe hat Vorrang. |
| `--multiSrs[=B]` | [Schema][physical] | [Schema][physical] | aus | Aktiviert die unterstützte Abbildung mehrerer räumlicher Bezugssysteme. |
| `--domains ZUORDNUNG` | [R][Rtests] | [R][Rtests] | keine Zuordnung | Wählt beim Export zulässige Bindungen generischer Domänen in XTF 2.4. Mehrere Paare durch Leerzeichen trennen. |
| `--altSrsModel A=B` | [R][Rtests] | [R][Rtests] | kein Modellpaar | Ein Paar strukturgleicher flacher Modelle in INTERLIS 2.3 mit --multiSrs und Auswahl des Originals. |
| `--strokeArcs[=B]` | [L][ops] | [L][ops] | aus | Linearisiert Kreisbögen in den unterstützten Geometrien. |
| `--disableRounding[=B]` | [Austausch][proc] | [Austausch][proc] | aus | Deaktiviert die Rundung beim Import. |
| `--disableBoundaryRecoding[=B]` | [S][Stests] | [S][Stests] | aus | Wie im XTF-Vergleich bleiben die Stützpunkte unverändert. Exakte Kontakte berücksichtigt nur die Topologieprüfung. |
| `--skipPolygonBuilding[=B]` | Aus | Aus | aus | Unterdrückt den Polygonaufbau aus ITF-Linientabellen. Diese Eingabe ist im XTF-Profil ausgeschlossen. |
| `--keepAreaRef[=B]` | Aus | Aus | aus | Erhält die ITF-Flächenreferenz. Die zusätzliche ITF-Abbildung fehlt. |
| `--validConfig DATEI` | [L][ops], [T][Ttests] | [L][ops], [T][Ttests] | keine Datei | Liest lokale oder über ilidata aufgelöste Prüfregeln. Unbekannte Einstellungen führen zum Fehler. |
| `--disableValidation[=B]` | [Transfer][transfer] | [Transfer][transfer] | aus | Überspringt die fachliche Prüfung. Transfer-, Speicher- und Integritätsprüfungen bleiben aktiv. |
| `--disableAreaValidation[=B]` | [L][ops] | [L][ops] | aus | Nimmt die Meldung über überlappende AREA-Flächen aus der Fehlerwertung. |
| `--forceTypeValidation[=B]` | [L][ops] | [L][ops] | aus | Beschränkt die Lockerung in Prüfprofilen auf Multiplizitäten. |
| `--skipReferenceErrors[=B]` | [S][Stests] | [S][Stests] | aus | Kompatibler Aufruf mit Warnung. Verspätete Ziele werden aufgelöst. Fehlende oder mehrdeutige SQL-Ziele bleiben Fehler. |
| `--skipGeometryErrors[=B]` | [L][ops] | [L][ops] | aus | Nimmt ausgewählte geometrische Prüfbefunde aus der Wertung. Keine Abschaltung der Speicherprüfung. |
| `--skipPolygonBuildingErrors[=B]` | [L][ops] | [L][ops] | aus | Veralteter Alias für skipGeometryErrors im XTF-Profil. |
| `--plugins VERZEICHNIS` | Aus | Aus | kein eigener Pfad | Lädt zusätzliche Funktionen aus einem Verzeichnis. Der Starter besitzt keinen kompatiblen Plugin-Lader. Unbekannte Funktionen werden nicht ausgeführt. |
| `--metaConfig DATEI` | [L][ops], [T][Ttests] | [L][ops], [T][Ttests] | keine Datei | Liest INI-Vorgaben samt Basisprofilen. Beim Konfigurationsexport bezeichnet der Parameter das Ziel. |
| `--preScript DATEI` | [Austausch][proc] | [Austausch][proc] | kein Skript | Führt zugelassene DML vor der Änderung innerhalb der Transaktion aus. |
| `--postScript DATEI` | [Austausch][proc] | [Austausch][proc] | kein Skript | Führt zugelassene DML nach der Änderung vor dem Commit aus. |
| `--createscript DATEI` | [T][Ttests] | [T][Ttests] | keine Datei | Zusätzlich zur Neuanlage SQL für eine leere Datenbank erzeugen. Zieldatei muss neu sein. |
| `--dropscript DATEI` | [T][Ttests] | [T][Ttests] | keine Datei | Entfernt nur Tabellen, Sequenz und Katalogeinträge des Schemaplans. Zieldatei muss neu sein. |
| `--log DATEI` | [Austausch][proc] | [Austausch][proc] | keine Datei | Protokolliert Ausführung und Abschluss als UTF-8-Text. |
| `--logtime` | [Austausch][proc] | [Austausch][proc] | aus | Ergänzt UTC-Zeitstempel im Textlog. |
| `--xtflog DATEI` | [L][ops] | [L][ops] | keine Datei | Schreibt IliVErrors in XTF 2.3. Der Test liest Typ und Abschlussmeldung für Erfolg und Fehler. |
| `--verbose` | [Austausch][proc] | [Austausch][proc] | aus | Gibt zusätzliche Angaben zu Auftrag und Modellwahl aus. |
| `--trace[=B]` | [L][ops] | [L][ops] | aus | Gibt Auftrag und Herkunft der Modellwahl aus. Keine vollständige SQL-Spur. |
| `--exportFetchSize INT` | [Austausch][proc] | [Austausch][proc] | kein expliziter Wert | Übergibt dem JDBC-Treiber einen positiven Hinweis zur Abrufgrösse. |
| `--importBatchSize INT` | [Austausch][proc] | [Austausch][proc] | kein expliziter Wert | Bündelt geeignete INSERTs. Ersatz ohne Vorgabe mit Einzelaufrufen. |

[ops]: ../../interlis-db/src/dbInteropTest/java/guru/interlis/db/OptionDistributionInteropTest.java
[proc]: ../../interlis-db/src/dbInteropTest/java/guru/interlis/db/DistributionInteropTest.java
[physical]: ../development/parity-i/README.md
[transfer]: ../development/parity-j/README.md
[mutation]: ../development/parity-k/README.md

[names]: ../development/testing.md#etappe-q
[Rtests]: ../development/testing.md#etappe-r
[Stests]: ../development/testing.md#etappe-s
[Ttests]: ../development/testing.md#etappe-t
[Ytests]: ../../interlis-db/src/dbInteropTest/java/guru/interlis/db/PgExtensionDistributionInteropTest.java
