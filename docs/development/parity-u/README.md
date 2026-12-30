# U · Austauschprüfung mit ili2db 5.5.2

Die Freigabe gilt pro Auftragsfolge auf GeoPackage und PostGIS. Beide Installationen müssen dieselben lokalen Eingaben und dieselbe Datenbank sehen. Ein abweichendes Schema aus [I](../parity-i/README.md) oder ein ausgeschlossener XTF-Fall aus [S](../parity-s/README.md) wird durch eine bestandene Wiederholung nicht automatisch freigegeben.

## Voraussetzungen

Mit Java 17.0.18, 21.0.10 und 25.0.5 wurde jeweils `java -jar <Starter>-5.5.2.jar --version` für ili2gpkg, ili2pg und ili2duckdb ausgeführt. Die drei Originale lieferten jeweils Exitcode 0. Alle drei Ersatzstarter beendeten sich unter 17 und 21 mit `UnsupportedClassVersionError` und Exitcode 1. Unter 25 meldeten alle drei die Version und Exitcode 0. Die Prüfung der Basisklassen in den ausgelieferten JARs ergab Klassenformat 69 für DB, Compiler, Transfer, XTF und Validator und 52 für die JDBC-Treiber. **Java 25 ist erforderlich.** Eine andere Zielversion allein für das DB-Modul würde keine ältere Laufzeit ermöglichen.

## Ablauf und Belege

Der [lokale und manuelle CI-Aufruf](../testing.md#etappe-u) verwendet [dieses Skript](../../../tools/qualify_ili2db.py). Es liest die Eingaben per Git-Archiv aus `4607cc3a1171ed8a885ed83076c197a12559b41f`. Die sechs ZIP-Prüfsummen stehen in `archives.sha256`. Abweichungen während des Laufs, fehlende Berichte, unerwartet übersprungene Tests sowie Änderungen an den Vergleichstabellen führen zum Abbruch. Der vollständige Lauf von `dbInteropTest` enthält die Zusatzaufträge aus [O bis Q](../../../interlis-db/src/dbInteropTest/java/guru/interlis/db/SchemaExchangeDistributionInteropTest.java), CRS, Transfer, Betriebsfälle und DuckDB. `suites.csv` hält die Anzahl Tests vor den beiden gefilterten Matrixläufen fest. `schema/comparison.csv` und `schema/differences.csv` werden mit I verglichen, `transfer/transfer.csv` mit S.

| Ausführbare Aufträge | Eingaben und Optionen | Erwartetes Ergebnis je Anbieter und Richtung |
|---|---|---|
| [JobExchangeTest](../../../interlis-db/src/dbInteropTest/java/guru/interlis/db/JobExchangeTest.java) | Lifecycle 2.3 und 2.4, Standard und angeglichenes Mapping. Der Ersatz übernimmt den Originalbestand und umgekehrt. | Export, zwei Updates und Validierung, Fehler bei fehlendem Ziel mit unverändertem Bestand, Rückwechsel und Wiederholung mit stabilen IDs. |
| [VolumeJob](../../../interlis-db/src/dbInteropTest/java/guru/interlis/db/VolumeJob.java) | Ledger 2.3, 100 000 Einträge, beide Mappings | Beide Exporte enthalten alle Schlüssel und Werte. Laufzeit und Speicher werden gemessen. |
| [NetworkExchangeTest](../../../interlis-db/src/dbInteropTest/java/guru/interlis/db/NetworkExchangeTest.java) | Network 2.3, vier Baskets mit je 1 250 Paaren aus Asset und Site. Das Ziel folgt seiner Referenz. Im letzten Objekt ist die TID falsch. | Nach Fehler fehlen alle Nutz-, Dataset-, Basket- und Importzeilen. Katalog unverändert. Nach gültiger Wiederholung stimmen alle SQL-Verknüpfungen, BIDs, TIDs und 5 000 Koordinaten im Rückexport. |
| [CorpusExchangeTest](../../../interlis-db/src/dbInteropTest/java/guru/interlis/db/CorpusExchangeTest.java) | Zusätzliche Lieferungen aus dem Referenz-Tag sowie die lokalen CatalogueSurvey-Modelle 2.3 und 2.4 | Schema durch A, Import durch B, Rückexport durch A. Beide Werkzeugreihenfolgen. Bei CatalogueSurvey legt A auch den Katalog an. |

Die Java-Aufträge enthalten die vollständigen Argumentfolgen und erzeugen die Eingaben im jeweiligen Arbeitsverzeichnis. Für die bestehenden Lifecycle- und Ledger-Aufträge protokolliert `jobs/<Starter>-<Profil>.csv` zusätzlich Version, Argumente ohne Verbindungsparameter, Erzeuger, ausführende Installation, Exitcode und Laufzeit. Zugangsdaten bleiben im Prozess. Die Sollwerte für XML, Katalog und Zeilen stehen direkt beim jeweiligen Aufruf.

## Lokale Messung

Die [SHA-256-Prüfsummen der sechs ZIPs](archives.sha256) blieben während der Vergleiche gleich. Die vollständigen Reihen und die gezielten Wiederholungen liefen in getrennten Arbeitsverzeichnissen mit lokalen SDK-Checkouts auf JDK 25. Der manuelle GitHub-Lauf ist eine zusätzliche Wiederholungsmöglichkeit. Die Zeit- und Speicherangaben stammen aus einem parallelen Testlauf und sind kein Leistungsvergleich.

| Starter | Standard | Angeglichen |
|---|---|---|
| ili2gpkg | [46 Aufrufe](ili2gpkg-default.csv) | [46 Aufrufe](ili2gpkg-aligned.csv) |
| ili2pg | [46 Aufrufe](ili2pg-default.csv) | [46 Aufrufe](ili2pg-aligned.csv) |

Von 184 Prozessen beendeten sich 168 mit Exitcode 0 und 16 erwartungsgemäss mit Exitcode 1. Alle zwölf zusätzlichen Korpustests liefen erfolgreich. Bei allen 348 Schemafällen stimmen Vergleich und Katalogdifferenzen mit I überein. Das Original kann sein eigenes Schema für ExpandStruct24 im angeglichenen Profil auf beiden Datenbanken weiterhin nicht exportieren. Die 1 456 Kombinationen der Transfermatrix ergeben dieselbe Tabelle wie S, einschliesslich der acht Varianten ohne Validierung. Damit bleiben von 306 Varianten mit erfolgreichem Referenzimport und eingeschalteter Validierung 297 gleichwertig und neun ausgenommen.

## Einordnung des Korpus

[corpus.csv](corpus.csv) ordnet die 47 ILI- und 50 XTF-Pfade ausserhalb der beiden ursprünglichen Manifeste zu. Die Prüfung verlangt für jeden dieser Pfade genau eine Zeile. 26 Pfade gehören zu Vergleichsaufträgen, drei zu eingeschränkten Varianten. 30 sind andere Formate, Abhängigkeiten, Kopien oder Sollausgaben. Die übrigen 38 betreffen Compiler, Modellquellen und Mapping. Mehrere Pfade können zu demselben Auftrag gehören. Referenztest bezeichnet die zugehörige Testklasse des Tags, auch bei indirekt aufgelösten Abhängigkeiten. Ein Vergleich belegt jeweils die beschriebene Parameterwahl. Bei XtfVersion wird je ein passendes Paar aus Simple und Basis bereitgestellt. Die automatische Versionswahl in einem gemischten Repository bleibt ungeprüft.

Referenzfehler beziehen sich auf den angegebenen Einzelaufruf. Ein abweichender Modellsatz oder ein anderes Mapping kann das Ergebnis ändern. Insbesondere bleibt der unmodifizierte Auftrag mit `CatalogRef23` wegen der Compilerdiagnose zum abstrakten Verweisziel ausserhalb der Freigabe. Die Katalogprüfung mit CatalogueSurvey verwendet eigene Modelle und vergleicht die Fremdschlüssel auch in SQL. Beim Einzelimport der zweiten Lieferung aus Oid2 bzw. des Survey-Datensatzes findet der Validator die externen Ziele im ersten Datensatz nicht. Diese Aufrufe verwenden explizit `--disableValidation`. Bei CatalogueSurvey gilt dies auch für den einzelnen Survey-Export. Geprüft werden die gespeicherten Referenzen und die Validierung des gesamten Bestands. Dataset2 benötigt keine Ausnahme.

`XtfVersion/Simple24a.xtf` enthält in einem 2.4-Transfer die Headerattribute SENDER und VERSION aus 2.3. Das Original akzeptiert sie. Der Ersatz meldet den Fehler im XTF-Profil. Die positive Importprobe verwendet eine lokale Kopie mit dem Sender als 2.4-Element. Das Original des Korpus bleibt unverändert. Bei ExtendedModel werden beide Wurzelmodelle angegeben, da das Original sonst die Basistabelle nicht erzeugt. Bei MultiLine1 und MultiSurface1 fehlt im angeglichenen Profil dem Original eine Hilfstabelle. Im Standardprofil scheitert der Ersatz am Wiederladen der externen Modellquelle. Diese Aufträge bleiben ausserhalb der Freigabe.

Compiler und Validator wurden für diese Prüfung nicht geändert.
