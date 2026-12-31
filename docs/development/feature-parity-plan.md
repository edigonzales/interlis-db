# Drop-in-Kompatibilität mit ili2db 5.5.2 nach AE

**Stand 31. Dezember 2026 · interlis-db `a623487`** · [Plan W bis AE](feature-parity-plan-w-ae.md) · [Neue Messung und Reproduktion](parity-after-ae/README.md)

**Umgesetzt** · [AF](testing.md#etappe-af) · [AG](testing.md#etappe-ag) · [AH](testing.md#etappe-ah) · [AI](testing.md#etappe-ai) · [AJ](testing.md#etappe-aj) · [AK](testing.md#etappe-ak) · [AL](parity-al/README.md) · [AM](parity-am/README.md)

**Ausgangslage nach AE.** Ein Assoc1-Testbestand mit Typdiskriminator und Pflichtprüfungen lässt sich in den geprüften Varianten weder anlegen noch importieren oder exportieren. Der Fehler tritt auf GeoPackage und PostGIS auf. Die Behebung beseitigt einen konkreten Hinderungsgrund für den Wechsel in beiden Richtungen.

## Wie weit reicht der Austausch heute?

| Nachweis | Ergebnis | Reichweite |
|---|---|---|
| [Aufrufoptionen](../usage/ili2db-process.md) | GeoPackage 104/104, PostGIS 110/110 | Mindestens ein Prozessbeleg je vereinbartem Namen. Weder alle Werte noch alle Kombinationen sind belegt. |
| [Physische Anlage](parity-i/README.md) | Bei je 151 erfolgreichen Originalanlagen gelingen alle 151 auch mit dem Ersatz. Alle verglichenen Merkmale stimmen bei 32 GeoPackages und 60 PostGIS-Schemata überein. | 348 Versuche insgesamt. Bei 46 scheitert schon die Referenz. |
| [Transfer](parity-s/README.md) | 148/153 auf GeoPackage und 149/153 auf PostGIS in beiden Richtungen gleichwertig | Aktive Validierung und erfolgreicher Referenzimport. Acht Fälle mit zweitem Punkt in Attr8 und ein Rückwechsel mit geerbten Geometrien bleiben ausgeschlossen. |
| [Bestehende Aufträge](parity-ad/README.md) | 81 von 87 austauschbar, eine bewusste Abweichung, fünf Referenzfehler | Enthält 72 gezielte Gegenproben sowie die Erweiterungseinrichtung und 14 Betriebsprofile. |
| [DuckDB](parity-ae/README.md) | 103 positive Optionsnachweise, ein negativer Nachweis für `--coalesceArray` | XY mit `--strokeArcs`. Keine Zusage für XYZ, SQL-Arrays oder physische Fremdschlüssel. |
| [Veröffentlichte SDKs](parity-after-ae/README.md#umgebung-und-wiederholung) | Frischer Build aller drei ZIPs, 66 JVM-Tests und neun Wechseltests erfolgreich | Der Compile-Fehler aus AD ist mit den jetzt aufgelösten Snapshots nicht mehr reproduzierbar. Der letzte vollständige Lauf in AD verwendete lokale SDKs. |

Die neue Messung sucht Grenzfälle. Von **106 Varianten** sind 26 positive Kontrollen, 64 zeigen einen Abbruch des Ersatzes bei erfolgreichem Original, 15 scheitern im Original und eine verliert dort trotz Erfolg einen Wert. Je Hauptanbieter betreffen acht Abweichungen die Abbildung und 24 die Aufrufregeln. Die Varianten teilen sich Ursachen. Eine allgemeine Paritätsquote wäre aus diesen Reihen nicht ableitbar.

Bei den 210 abweichenden [Katalogvergleichen](parity-i/schema.csv) bleiben nach AC 187 Fälle ausschliesslich mit Metadatenschlüsseln und Indizes, 21 mit zusätzlichen GeoPackage-Registrierungen und zwei mit abweichendem SQL-Text neben den Schlüsselunterschieden. Die feste Spaltenreihenfolge der Metadatenschlüssel und die korrekten Geometrieregistrierungen bleiben erhalten. Einen weiteren Umbau rechtfertigen reproduzierbare Auswirkungen auf SQL, Indizes oder Clients.

## Prioritäten

Die Zahlen in der dritten Spalte bezeichnen die **64 beobachteten Abweichungen**, keine Schätzung der Verbreitung. AH ist ein zusätzlicher Fall mit Datenverlust und einem gescheiterten Referenzimport. Jede Etappe schliesst ihre Gegenproben, die Dokumentation und die Aktualisierung der Freigabeprüfung ein.

| Priorität | Etappe | Fälle | Fertig, wenn |
|---|---|---:|---|
| P0 | AF · Smart-Referenzen | 8 | Pflichtprüfungen und Typdiskriminatoren zusammen funktionieren, auch auf befüllten Originalschemata. |
| P0 | AG · Importstatistik und ID-Spalte | 8 | Statistik ohne Fachspalte `T_basket` und die explizite ID `objectid` in beiden Richtungen funktionieren. |
| P0 | AH · Array24 und Text | separat | kein freigegebener Schreibvorgang einen unlesbaren Bestand hinterlässt. |
| P0 | AI · MetaConfig und Validierung | 6 | Exportierte Profile wiederverwendbar sind und eine ausgeschaltete Prüfung erkennbar bleibt. |
| P1 | AJ · Gemeinsame Argumentlisten | 30 | Wiederholte und inaktive Optionen je Operation geklärt sind. |
| P1 | AK · Selektion, ZIP und Wertebereiche | 12 | Datenumfang, Dateiverhalten und Grenzwerte geprüft sind. |
| P1 | AL · Freigabe der primären Anbieter | gesamte Reihe | Die veröffentlichbaren ZIPs mit aufgelösten SDK-Artefakten und unveränderten Jobs die Prüfung bestehen. |
| P2 | AM · DuckDB | gesondert | Die für DuckDB relevanten Kombinationen mit Katalog und Rückwechsel belegt sind. |

**Beim Rückwechsel zum Original** die beiden Risiken aus AH und AI bei der Betriebsfreigabe beachten. Für Array24 mit Textspalten fehlt ein sicherer Rückwechsel. Eine exportierte INI kann beim Original die Validierung abschalten.

## AF · Smart1 und Smart2 mit Typdiskriminator und Pflichtprüfungen

[Mappingfälle](parity-after-ae/mapping.csv) m10, m20, m22 und m24. Mit m20 anfangen. Zu `--smart2Inheritance` kommen `--createTypeDiscriminator --createMandatoryChecks`. m17, m19 und m21 grenzen den Fehler ein. m22 prüft Smart1 mit weiteren Schaltern.

* Bei der Anlage verweigert [SchemaPlan](../../interlis-db/src/main/java/guru/interlis/db/SchemaPlan.java) die Prüfung für `Assoc1.Test.StructA2.refa2`. Die tatsächlichen NOT-NULL- und CHECK-Regeln je Anbieter ermitteln und auf dem bestehenden relationalen Plan abbilden. Keine allgemeine Abschaltung der Pflichtprüfungen.
* Beim Lesen scheitert [DbSchemaReader](../../interlis-db/src/main/java/guru/interlis/db/DbSchemaReader.java) an übrigen ATTRNAME-Zeilen. Im Original-GeoPackage m10 gibt es für denselben Pfad `refa2` mit Ziel classa2 und `refa21` ohne Ziel. Physisch vorhanden ist nur `refa2`. Die eindeutige Zuordnung über Besitzer, Ziel und Katalog prüfen. Bei zwei tatsächlich möglichen Zielspalten weiterhin abbrechen.
* Mit Assoc1b die beiden n:m-Links, die TIDs von Klasse und Unterklasse, die direkte Rolle und die Listenreferenz auf `a2` prüfen. Anschliessend Update, fehlendes Ziel und Rollback testen. Auch m15 bis m19, m21 und m23 müssen grün bleiben.

## AG · Importstatistik und technische ID

* **m1 und m13.** In [Ili2dbCli](../../interlis-db/src/main/java/guru/interlis/db/Ili2dbCli.java) und [ImportSession](../../interlis-db/src/main/java/guru/interlis/db/ImportSession.java) die Anlage von Importstatistiken von einer Basketspalte in jeder Fachtabelle trennen. Mit und ohne Transfer-ID prüfen. SQL muss die gleichen Fachspalten, Importläufe, Basketbezüge und Objektzahlen wie die Referenz enthalten. Bei fehlerhafter zweiter Lieferung dürfen keine verwaisten Protokollzeilen entstehen.
* **m12 und m14.** [SqlNames.Options](../../interlis-db/src/main/java/guru/interlis/db/SqlNames.java) behandelt `objectid` als reserviertes Wort. Explizite technische Namen getrennt von der automatischen Namensvergabe prüfen. Tatsächliche Kollisionen und unzulässige Bezeichner bleiben Fehler. Die Namensliste für alle automatisch erzeugten Spalten bleibt bestehen.
* Beide Starter müssen das Schema erzeugen, ergänzen, befüllen und zurücklesen können. Mit `fid`, `RowKey`, `T_ID`, `t_id` und einem gleichnamigen Fachattribut gegenprüfen. Bestehende Zuordnungen und IDs dürfen sich nicht ändern.

## AH · Array24 mit Textspalten vor Verlust schützen

**m7 bis zur Klärung vom Austausch ausnehmen.** Bei `--sqlColsAsText` bleibt beim Original auf GeoPackage von Rot und Blau nur Rot erhalten. Auf PostGIS scheitert der Originalimport. Auf beiden Anbietern meldet der Ersatz einen erfolgreichen Import, danach scheitert der Originalexport.

Die SQL-Werte von Farben, UUIDs, Boolean und Referenzlisten für leere, ein- und mehrwertige Eingaben vergleichen. m6 mit numerischen Enum-IDs als Kontrolle behalten. Nur nachweislich verlustfreie Kombinationen freigeben. Für inkompatible Werte vor dem Commit mit Modellpfad und Ursache abbrechen. Einen bestehenden Einzelwert nur bei eindeutigem Speicherformat lesen. Fehlende Werte niemals ergänzen. Import, Update, Replace und den Schutz einer vorhandenen Exportdatei prüfen.

## AI · Exportierte MetaConfig ohne stillen Prüfungsverlust

[CLI-Fälle](parity-after-ae/cli.csv) read1, validate und validateFalse. write4 ist die positive Importkontrolle. Das Original exportiert auch inaktive Schemaeinstellungen. Der Ersatz stoppt beim Lesen bereits an `beautifyEnumDispName=false`.

* In JobConfig und Ili2dbCli Herkunft, Vorrang und Wirkung je Operation auswerten. Beide Programme sollen das Profil des jeweils anderen bei Anlage, Import, Export und Prüfung verwenden können. Explizites `--disableValidation=false` muss die Prüfung einschalten.
* Die [61-Zeichen-Probe](parity-after-ae/README.md#bestehende-skripte) ist verbindlich. Als bewusste Abweichung empfehle ich, die Fachprüfung bei `--validate` immer auszuführen. Damit darf ein gespeichertes `disableValidation=true` keinen ungeprüften Erfolg bewirken. Den Konflikt in der DB-Diagnose kenntlich machen. Beim Export das wirksame Profil und die Warnung prüfen. Compiler- und Validatorausgaben bleiben unverändert.
* Falsche Schlüssel weiterhin melden. Eine INI darf weder Verbindungsziele ändern noch Löschungen, Skripte oder zusätzliche Netzwerkzugriffe auslösen.

## AJ · Wiederverwendete Argumentlisten in Skripten

Je Anbieter read2, read4, read5, read8 bis read10, schema0 bis schema4, write0, write1, write3 und write6. Aus diesen Fällen eine tabellengesteuerte Prüfung je Operation ableiten.

1. Identische Wiederholungen von `--models` und `--dataset` prüfen. Bei mehrfachen Suchpfaden mit zwei unterschiedlichen Modellversionen nachweisen, welche Quelle gewinnt. Keine pauschale Übernahme des letzten Parameters bei widersprüchlichen Zielen, Kennungen oder Ausgabepfaden.
2. Für inaktive Optionen wie `--importTid` beim Export oder `--disableValidation` bei der Anlage prüfen, ob die Referenz sie ignoriert, speichert oder an einen Folgeschritt weitergibt. Wirkung und Reihenfolge am Katalog und an den Daten belegen. Dasselbe gilt für `--logtime` ohne Logfile.
3. Die 15 Varianten je Anbieter ohne Änderung der Argumente wiederholen. Erfolg, Fehlerstatus, verwendete Modelle, Dateien und relevante DB-Meldungen prüfen. Keine Lockerung für unbekannte Optionen oder implizite Mutationen.

## AK · Filter, ZIP-Import und Parameterwerte

* **read6, read7.** Zwei Datensätze mit mehreren Topics und Baskets anlegen. Alle Auswahlkombinationen in beiden Reihenfolgen prüfen. Bei `--dataset main --baskets absent` exportierte das Original in der Einzelprobe trotzdem b1. Eine grössere als die angeforderte Datenmenge bleibt gesperrt, bis Vorrang und beabsichtigter Umfang eindeutig sind. Delete und Replace separat gegen unbeabsichtigte Ausweitung absichern.
* **write5.** ZIP mit genau einer XTF und ohne Beilagen ohne `--attachmentsPath` importieren. Bei mehreren XTFs, Beilagen ohne Ziel, unsicheren Namen und späten Fehlern kein stilles Verwerfen oder Überschreiben. Bestehende Schutzregeln für Dateipfade beibehalten.
* **read3, write2, schema5.** Null bei `--exportFetchSize` und `--importBatchSize` gegen fehlende Option, 1 und negative Werte prüfen. Die Referenz akzeptiert `--defaultSrsAuth epsg` bei Simple23 ohne Geometrie, scheitert aber in m2 mit echter Koordinate. SETTINGS, SRID und Rückexport prüfen, bevor die Schreibweise akzeptiert wird.

## AL · Freigabe für bestehende Arbeitsabläufe

Die Tests aus AF bis AK in [qualify_ili2db.py](../../tools/qualify_ili2db.py) zusammenführen. Jede der 106 Kombinationen aus Starter und Fall genau einmal klassifizieren. Pro Fall Anlage, Schreiben, Lesen, Rückwechsel und gegebenenfalls die bewusste Abweichung getrennt ausweisen. Ausgelassene Schritte brauchen einen Grund. Für m2, m3, m5, m8 und m9 zusätzlich die erfolgreiche Teilfunktion des Originals bewerten. Bei read11 und readBare die erwartete Ablehnung sichern.

Drei vollständige Arbeitsabläufe je Hauptanbieter sind Pflicht. Einen befüllten Bestand mit Modellergänzung und unverändertem Anwendungs-SQL übernehmen, zwei Datensätze mit externen Verweisen nacheinander aktualisieren und einen unbeaufsichtigten ZIP-Auftrag mit INI, Protokollen und Fehlerwiederholung durchspielen. Vorhandene anonymisierte produktive Skripte ergänzen, sobald sie verfügbar sind. Synthetische Beispiele als solche kennzeichnen.

Für die Freigabe prüft der folgende Aufruf einen unveränderten Satz von sechs ZIPs mit den veröffentlichten SDKs.

```sh
python3 tools/qualify_ili2db.py --published-sdks ../ili2db "$(mktemp -d)/qualification" --workers 4
```

**Abnahme.** Alle 348 Schemafälle samt Differenzliste prüfen. Alle 1 456 Transferversuche wiederholen. Die bisherigen 297 gleichwertigen Varianten einzeln erhalten. Die 87 AD-Profile, die Volumenaufträge und die 26 neuen Kontrollen absichern. Jede Änderung an Sollwerten erfordert einen fachlichen Beleg. Der Freigabebericht nennt pro Anbieter den genauen Auftrag, SDK- und Archivstand, die bekannte Einschränkung und den möglichen Rückweg. Ein offener Befund sperrt das betroffene Profil.

## AM · DuckDB mit denselben Arbeitsabläufen prüfen

Nach GeoPackage und PostGIS die übertragbaren Fälle aus AF bis AK auf DuckDB wiederholen. Zuerst Schema, Referenzen und Statistik, danach INI, ZIP und Filter. Die 48 Kombinationen aus N, die Aufträge aus V und die 104 Optionsnachweise aus AE erhalten. Dateisperre, Wiederöffnung nach DDL, Wiederholung nach Fehler und vollständigen Rollback mitprüfen. Die Änderungen am gemeinsamen Code erneut durch AL absichern. Die bisherigen Grenzen für XYZ, Arrays, `--strokeArcs` und fehlende physische Fremdschlüssel gelten weiter.

## Gemeinsames Abnahmekriterium

Der Austausch erfolgt am gleichen Installationspfad mit unveränderten Argumenten, Eingaben, Arbeitsverzeichnis und Datenbank. Für jedes freigegebene Profil müssen beide Werkzeugreihenfolgen funktionieren, einschliesslich des Rückwechsels auf einen befüllten Originalbestand. SQL-Katalog, SETTINGS, TRAFO, Zuordnungen, Nutzdaten und XTF vergleichen. Gespeicherte IDs, BIDs, TIDs, Referenzen, Präzision und Reihenfolge bleiben erhalten. Bei unabhängig generierten technischen IDs genügt eine funktional gleichwertige eindeutige Zuordnung. Nach einem späten Fehler müssen Daten, Metadaten und bisherige Ausgaben erhalten bleiben.

Der Umfang bleibt INTERLIS 2.3 und 2.4 mit XTF und ili2db 5.5.2. Java 25 ist gesetzt. INTERLIS 1, ILIGML, alte 3.x-Abbildungsregeln, GUI und externe Plugins bleiben ausgeschlossen. Die acht ausgeschlossenen [Optionsnamen](../usage/ili2db-process.md) bleiben unverändert. Modellierte Übersetzungen mit `TRANSLATION OF` bleiben im Umfang. Kein Nachbau von Datenverlust, Zeitstempeln oder Stacktraces.
