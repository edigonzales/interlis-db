# Aufruf, Kompatibilität und Transaktionsgrenzen

[Zielarchitektur](../architecture.md) · [Optionsmatrix](../usage/ili2db-5.5.2.md) · [Validator und Streaming](validation.md) · [Umsetzung](../development/refactoring-plan.md)

## Was Drop-in bedeutet

Die erste Referenz sind die CLI-Distributionen ili2gpkg und ili2pg [5.5.2](https://github.com/claeis/ili2db/tree/4607cc3a1171ed8a885ed83076c197a12559b41f). Ein bestehender Job tauscht die Distribution aus. Der Name des aufgerufenen Starters, die Argumente, ihre Reihenfolge, Arbeitsverzeichnis, Umgebung, Verbindungsangaben und Eingabedateien bleiben gleich. Auch der nachfolgende Job muss mit Ergebnisdaten, Fehlersignalen und Metadaten weiterarbeiten können. Die aktuelle native CLI bleibt ein eigener Zugang.

Ein ausführbares JAR braucht eine `Main-Class` und auflösbare Abhängigkeiten. Der Build erzeugt drei dünne JAR-Starter mit eigener Manifest-Einstiegsklasse und relativen Bibliothekspfaden im jeweiligen Auslieferungsverzeichnis. Alle rufen dieselbe DB-Anwendung mit festem Aufrufprofil auf. `java -jar` muss in der entpackten Distribution auf dem Klassenpfad funktionieren. Der bestehende modulare Start bleibt separat getestet. Treibererkennung, Ressourcen, Lizenzdateien und die benötigte Java-Version gehören zum Installationstest. Das Austauschen eines Skripts durch einen Aufruf mit zusätzlichen JVM-Optionen wäre eine Abweichung. Ein als Referenzname verpacktes Kompatibilitäts-JAR muss seine tatsächliche Implementierung in den Produktinformationen erkennbar machen.

Der Projektauftrag umfasst zunächst INTERLIS 2.3 und 2.4, XTF und die beiden heutigen Datenbanken. Ein Austausch der Java-Pakete `ch.ehi.ili2db`, GUI, ITF, GML und weitere Referenzprodukte benötigen eigene Abnahmekriterien. Der Zuschnitt erklärt die Reihenfolge der Arbeit. Offene Punkte bleiben im Paritätsvergleich sichtbar.

## Vom Argument zum Auftrag

[Main](../../interlis-db/src/main/java/guru/interlis/db/Main.java) und [Ili2dbCli](../../interlis-db/src/main/java/guru/interlis/db/Ili2dbCli.java) erzeugen [DatabaseCommand.Request](../../interlis-db/src/main/java/guru/interlis/db/DatabaseCommand.java). Der Auftrag enthält Profil, geordnete Argumente, Ziel, Herkunft der Modellwahl und eine typisierte Operation. Die CLI übergibt das Passwort separat. Die gespeicherte Auswahl aus Baskets wird innerhalb derselben Lesetransaktion aufgelöst. Die folgende Skizze zeigt die fachlichen Schritte.

```text
Invocation(profile, operation, orderedArguments, sources)
    -> ResolvedRequest(target, modelSelection, optionsWithOrigin)
    -> DatabaseCommand
         CreateSchema / ExtendSchema
         ImportData / ReplaceDataset / UpdateBaskets / DeleteDataset
         ExportData / ValidateData
         ImportWithSchema
```

`CreateSchema` besitzt Modellquellen und Schemaoptionen. `UpdateBaskets` besitzt einen Datensatz, eine geordnete Liste von Lieferdateien und einen Eingabefilter. `ExportData` besitzt genau eine Auswahl und das Dateiziel. `ValidateData` teilt die Abfrage mit dem Export und hat kein Dateiziel. `ImportWithSchema` ist ein zusammengesetzter, vom Host abgeschlossener Auftrag. Bei `--import --doSchemaImport` laufen DDL und DML in derselben Transaktion. Auf einem vorhandenen ili2db-Schema liest der Auftrag das gespeicherte Mapping. Bei PostgreSQL erkennt der Katalog das Layout an der Settings-Tabelle. Der Provider kann das Schema auch in einem vorhandenen Namensraum installieren. Kollisionen mit fremden Tabellen führen zum Rollback. `EnsureSchema` bildet `--schemaimport --deleteData` ohne Löschung ab. Einen bei der Referenz beobachteten leeren GeoPackage-Container veröffentlicht der neue Starter bei Fehlern bewusst nicht.

### Optionen und Herkunft

Der [Stand der beiden Starter](../usage/compatibility.md) umfasst lokale und explizit gewählte HTTP(S)-Repositorys, INI-Dateien und JDBC-Parameter. `JobResources` besitzt die Zugriffe und temporären Quelldateien genau eines Auftrags. `JobConfig` löst die Vorrangregeln vor der Auftragsbildung auf. `ValidationPolicy` bewertet bei angepassten Regeln alle Diagnosen über den Sink der Validator-API. Sie ändert weder die Diagnoseerzeugung noch die Prüfung der Abdeckung. `JobLog` schreibt die Prozessmeldungen in die ausgewählten Ausgabeformate. Die folgenden Regeln beschreiben auch noch offene Quellen wie MetaConfig und Repositories.

1. **Lexikalisch lesen.** Operation und Optionen je Starter, wiederholte Vorkommen, Schalter mit `=false`, Listen, Positionsargumente und den Originalpfad für die Statistik erhalten. Eine einfache Map würde Duplikate und Reihenfolge verlieren. Ein unbekannter Schalter scheitert vor dem Öffnen eines Schreibziels.
2. **Quellen auflösen.** Für native Aufrufe die heutigen Anforderungen beibehalten. Im Referenzprofil explizite Modellnamen, ILI-Dateien, XTF-Header, `%ILI_FROM_DB`, Modellpfade, MetaConfig und die Auswahl aus der Datenbank gemäss der jeweiligen Operation auswerten. Bei `--export --dataset demo` können die Wurzeln erst aus den gespeicherten Topics folgen. Lokale Dateien und Repository-Cache gehören zum Host.
3. **Fachliche Optionen ableiten.** Pro Option den Wert samt Herkunft aufbewahren, beispielsweise `DEFAULT`, `META_CONFIG`, `COMMAND_LINE`, `STORED` oder `MODEL`. Ein fehlendes Argument bleibt bis zur Auflösung fehlend. Explizites `false` kann je Parserzweig eine Zuweisung oder das Auslassen einer Aktivierung bedeuten. Die Reihenfolge von `--noSmartMapping` und einzelnen Transformationen wird durch Vergleichsaufrufe festgelegt. Es gibt keine universelle Vorrangliste für alle Schalter.
4. **Bestand binden.** Gespeicherte Namen und tatsächliche Speichertypen sind verbindlich. Eine Benutzeroption kann diese Fakten nicht überschreiben. Abweichende Wünsche pro Operation gegen die Referenz prüfen und inkompatible Kombinationen begründet ablehnen. Bei Neuanlage gilt der passende Satz von Defaults.
5. **Vorbereiten und ausführen.** Erst wenn Ziel, Modellrevision, unterstützte Operation, benötigte Fähigkeiten und erforderliche Prüfungen geklärt sind, dürfen fachliche Änderungen beginnen. Bei schreibenden Bestandsoperationen müssen die relevanten Fakten unter den vorgesehenen Sperren noch gültig sein.

| Eingabe oder Regel | Nativ heute | Ziel des Kompatibilitätsprofils |
|---|---|---|
| Operation und Verbindung | `schemaimport --gpkg … --model …` oder `--pg-url` | `--schemaimport --dbfile …` bzw. Host, Port, Datenbank, Schema, Benutzer und Passwort wie beim Referenzprogramm |
| Neuanlage ohne Mappingoptionen | newClass, nullable, EPSG:2056 als Fallback | Smart1, Referenztransformationen und Pflichtspalten. Fehlenden CRS-Code gemäss Referenz behandeln. |
| IDs | Gewöhnliche Transfer-ID bei vorhandener Spalte speichern und wiederverwenden | `--createTidCol`, `--importTid`, `--importBid` und `--exportTid` getrennt steuern. OID-Regeln separat prüfen. |
| Datenprüfung | Speicherbarkeit, fachliche Validierung mit `--config` | Validierung standardmässig aktiv. `--disableValidation` hebt XML-, Protokoll- und Speichergrenzen nicht auf. |
| Rundung | Geprüfte MultiCoord-Werte bleiben präziser | Wert vor Speicherung nach Referenzregel bilden. `--disableRounding` separat behandeln. Eine intern gerundete Prüfsicht des Validators ändert den gespeicherten Wert nicht. |

**Beispiel für eine neue Option.** Bei `--importTid` erhält der Parser einen geordneten Eintrag. Der Resolver entscheidet über die Übernahme gewöhnlicher Kennungen. Der Schema-Reader liefert unabhängig davon, ob die Spalte vorhanden ist und welcher OID-Typ gilt. Der Import muss Ziele innerhalb der Lieferung auch bei ausgeschalteter Speicherung anhand der gelieferten ID auflösen. Die Wirkung bei fehlender Spalte, Update, explizitem `false` und konkreten OIDs wird gegen die Referenz geprüft. Dazu ist keine neue Vendor-Methode nötig.

## Verträge mit interlis-transfer

[Transfervertrag](https://github.com/edigonzales/interlis-transfer/blob/71c81e68fe74990355b7e4fca85c606ef09eb9dc/docs/contracts/transfer-and-validation.md) und [Modellauswahl im DB-Modul](../../interlis-db/src/main/java/guru/interlis/db/DbModelSources.java#L54-L134) bleiben die Grundlage. Der Compiler liefert das geprüfte Schema. `TransferPlanner` projiziert die ausgewählten Wurzeln inklusive benötigter Importe und Übersetzungsoriginale. DB und Validator verwenden denselben Schema-Snapshot.

- `XtfHeaderProbe.inspect` unterstützt die Vorabfrage. Den geliehenen Stream schliessen und dieselbe, unveränderte Eingabe ab Byte null für den vollständigen Reader öffnen. Bei nicht erneut lesbaren Quellen braucht der Host eine begrenzte temporäre Kopie. Die Vorabfrage ersetzt keine vollständige Prüfung.
- Die Fabriken `Xtf23Reader.forIli2db` und `Xtf24Reader.forIli2db` kapseln die heutige Lesart. Die Auswahl unveränderter Text-Slots, Headerregeln und zugelassener Sammlungsformen getrennt beschreiben. Standardleser anderer Verbraucher bleiben strikt. XTF 2.4 verwendet Originalnamen bei Übersetzungen und überträgt keine Ziel-BID wie 2.3.
- Ein `Malformed`-Wert ist ein geliefertes Vorkommen. Fehler in ausgewählten, nicht speicherbaren Werten lösen Rollback mit Dateinummer, Modellpfad und verfügbarer Position aus. XML- und Protokollfehler bleiben auch in übersprungenen Baskets wirksam. Ob ausgefilterte Wertverletzungen zu melden sind, hängt vom geprüften Validierungsumfang ab. `--raw-scalar-text` braucht einen expliziten Vertrag für die Prüfsicht.
- `XmlFragment.namespaceBindings`, exakte Lexeme, Herkunft, fehlende und leere Werte bleiben bis zur Bindung erhalten. Falls die Spalte eine für QName-Text relevante Bindung nicht darstellen kann, ist eine dokumentierte Ablehnung oder eine versionierte Speicherform erforderlich. Keine stillen Zusatzspalten im Referenzschema.

### Modellversionen in XTF 2.3

Im [Audit](../development/audit-2026-12-28.md#vergleich-mit-referenzdateien) betrafen 25 von 53 blockierten Standardimporten eine abweichende Modellversion. Ein isoliertes Abschalten des Vergleichs im Reader würde scheitern. [Xtf23Reader](https://github.com/edigonzales/interlis-transfer/blob/71c81e68fe74990355b7e4fca85c606ef09eb9dc/interlis-xtf/src/main/java/guru/interlis/xtf23/Xtf23Reader.java#L241-L272), [TransferSequence](https://github.com/edigonzales/interlis-transfer/blob/71c81e68fe74990355b7e4fca85c606ef09eb9dc/interlis-transfer/src/main/java/guru/interlis/transfer/TransferSequence.java#L129-L140) und die [Datensatzprüfung](https://github.com/edigonzales/interlis-validator/blob/9408da4853b2d49f452dc21642e4d945c0833426/interlis-validation/src/main/java/guru/interlis/validation/DatasetValidationSession.java#L185-L203) prüfen jeweils die Revision. Bei fehlender VERSION oder URI scheitert bereits die heutige Vorabfrage.

Seit Etappe F verwendet die kompatible Modellwahl `XtfHeaderProbe.inspectIli2db`. Erst nach Bindung an das kompilierte DB-Modell ruft der Import `Xtf23Reader.forBoundIli2db` mit einer Quellkennung auf. Die ursprünglichen Angaben einschliesslich fehlender Attribute bleiben über `headerModels()` verfügbar. Eine abweichende Version wird im neutralen StartTransfer als leer gemeldet. Der Starter meldet die abweichende oder fehlende Version und die gebundene Version als Warnung. Sequenz und Validator behalten ihre Regeln. Unbekannte Modelle und falsche Sprachversionen bleiben Fehler. Nur dieses Profil fasst unmittelbar aufeinanderfolgende BAG-Hüllen in Eingabereihenfolge zusammen. Die [Prozessprobe](../../interlis-db/src/dbInteropTest/java/guru/interlis/db/DistributionInteropTest.java) verwendet unveränderte Quelldateien für beide Eingabeprofile.

## Ausführung und Zustand

| Geltungsbereich | Eigentümer und Ende |
|---|---|
| Auftrag | Host mit Sitzung, Plan, Abbruchtoken und Ausgabestrategie. Genau ein erfolgreicher Abschluss oder Abbruch. |
| Lieferung | `ImportSession` mit Datensatz-ID, ursprünglichen und endgültigen Objekten, externen Zielen, wiederholten Baskets und Statistik. Ende nach der letzten Datei. |
| Datei | `InputSession` mit Quelle, Reader, Header, Auswahlergebnis und Statistiklauf. Erst das leere Ergebnis nach `EndTransfer` bestätigt das Ende. |
| Basket | `BasketSession` mit Topic, Domänen, lokalen Zielschlüsseln, Reservierungen, Strukturpositionen und Zähler. Bei `EndBasket` lokale Verweise abschliessen. |
| SQL-Zugriff | Die aufrufende Operation schliesst Cursor und Statements. Keine Ressource über die zugehörige Sitzung hinaus halten. |

Bei kombinierten Exportfiltern prüft `ExportBaskets.checkScope` die ursprüngliche Auswahl, bevor der erste Datensatz ausgegeben wird. `Query.hasCombinedFilters()` entscheidet anhand der angeforderten Datasets, Baskets und Topics, ob diese Prüfung nötig ist.

Das Aufrufprofil bestimmt, welche Modelle der XTF-2.3-Kopf nennt und wie XTF 2.4 die Domainbindungen ausgibt. Die ID-Strategie kann unabhängig davon wechseln.

Die ID-Prüfung hat drei verschiedene Aufgaben. Der Codec prüft den jeweiligen FULL-Transfer, die DB ordnet Objekte den richtigen Identitätsfamilien und Zeilen zu, der Export braucht eine kollisionsfreie Menge der endgültigen BIDs und TIDs. Dabei UUID-Schreibweisen und synthetische IDs berücksichtigen. Die im Auftrag gemeinsam zu erhaltenden Kennungen vor dem Commit zusammen prüfen. Eine globale Eindeutigkeit über alle unabhängigen Datensätze würde gültige Fälle ausschliessen. Beim späteren Zusammenführen unabhängiger Datensätze erneut vor Veröffentlichung prüfen.

| Operation | Abschlussbedingung |
|---|---|
| `import` | Ein Auftrag für alle Dateien in Argumentreihenfolge. Gesamtmenge der ausgewählten BIDs und TIDs prüfen. Externe Ziele können in späteren Dateien oder im Bestand liegen. |
| `--import --deleteData` | `ImportSession` prüft im Modus `RESET` zuerst den Datensatznamen. `DbDatasetWrite` prüft die Modellabdeckung unter Sperre und leert einmalig die Fachtabellen sowie die Basket- und Datensatzregister. Historie und Schlüsselvergabe laufen weiter. Bei fehlendem Basket folgt ein Rollback. |
| `replace` | Bisherigen Inhalt einmal innerhalb der Transaktion entfernen. Bestehende Datensatz-ID erhalten, neue Zeilen neu schlüsseln. Eingehende Verweise auf zu entfernende Ziele prüfen. Über vollständige Leere erst nach allen Dateien entscheiden. |
| `update` | Letzter ausgewählter Stand pro BID gewinnt. Ursprüngliche IDs über Zwischenstände hinweg behalten. Ausgelassene Baskets bleiben. Verworfene Zwischenobjekte sind keine gültigen Ziele. |
| `delete` | Modellauswahl und eingehende Verweise auch aus fremden Datensätzen, Sammlungen und Strukturen prüfen. Kein implizites Löschen weiterer Daten. |
| `export` | DB-Sicht konsistent lesen, Objekte in der festgelegten Reihenfolge projizieren, Transfer vollständig schreiben und geforderte Validierung abschliessen. Writer und Stream schliessen, Lesetransaktion beenden, Abbruch prüfen, Zieldatei atomar ersetzen. |
| `--validate` | Dieselbe Auswahl und DB-Ereignisquelle wie beim Export verwenden. Ohne XTF-Zieldatei und ohne fachliche Änderung abschliessen. Prüfbericht und Abdeckung auswerten. |

Bei `import`, `replace` und `update` müssen alle lokalen und externen Ziele, die Löschmenge, die endgültigen Identitäten und die [Validierung](validation.md) vor dem Commit geklärt sein. Statistik und Daten werden zusammen bestätigt. Die Vorabprüfung eines bestehenden Datenbestands muss dieselben Sperr- und Sichtbarkeitsregeln verwenden wie die anschliessende Mutation. Bei Verbindungsabbruch während `commit` ist der Ausgang potenziell unbekannt. Der Host meldet das gesondert und wiederholt keine Mutation automatisch.

Ein neues GeoPackage wird im Zielverzeichnis fertiggestellt und ohne Überschreiben veröffentlicht. Ein Aufräumfehler nach der Veröffentlichung ist als solcher zu melden. Bei einem abgebrochenen Export bleibt die vorhandene Zieldatei bytegleich. Fehler aus SQL, XTF, Validierung und Abbruch werden intern unterschieden. Der jeweilige Starter setzt Exitcode, Kanal, Logs und Meldungsform um. Keine ungefilterte JDBC-Ausnahme mit Verbindungsdaten ausgeben.

## Ereignisverarbeitung im DB-Modul

[TransferReceiver](../../interlis-db/src/main/java/guru/interlis/db/TransferReceiver.java) nimmt synchron ein `TransferEvent` entgegen. Quelle und Empfänger verwenden denselben kompilierten Plan. Der Aufrufer besitzt Sitzung, Transaktion und allfällige Dateien. Der Vertrag bleibt modulintern.

- **Import.** [DbTransfer](../../interlis-db/src/main/java/guru/interlis/db/DbTransfer.java) öffnet die XTF-Reader in Argumentreihenfolge. [ImportSession](../../interlis-db/src/main/java/guru/interlis/db/ImportSession.java) prüft den ersten Header vor dem Anlegen oder Leeren des Datensatzes. Jede `InputSession` verwaltet einen Statistiklauf und die Auswahl. Der Reader verarbeitet auch übersprungene Baskets bis zum physischen Dateiende.
- **Basket.** [BasketSession](../../interlis-db/src/main/java/guru/interlis/db/BasketSession.java) führt lokale IDs, Reservierungen und ausstehende Verweise. Sie schliesst lokale Rollen und Arrays mit dem Basket ab. Bei wiederholter BID ersetzt der letzte ausgewählte Stand die offenen externen Verweise und Löschkandidaten der früheren Version. Die Prüfung auf doppelt gelieferte TIDs gilt weiterhin über alle ausgewählten Dateien.
- **Lieferung.** Nach allen Quellen prüft `finish()` die Löschmenge und den verbleibenden Bestand und löst offene externe Ziele auf. [ImportStatements](../../interlis-db/src/main/java/guru/interlis/db/ImportStatements.java) hält vorbereitete SQL-Anweisungen bis zum Schliessen der Lieferung. Erst danach bestätigt der Host Daten und Statistik gemeinsam.
- **Export.** [DbEventSource](../../interlis-db/src/main/java/guru/interlis/db/DbEventSource.java) prüft die Auswahl und führt die geordneten Cursor für Vererbung, Strukturen und Sammlungen zusammen. [ReadProjection](../../interlis-db/src/main/java/guru/interlis/db/ReadProjection.java) ermittelt die Spaltenbreiten aus den erzeugten SELECT-Ausdrücken. [RowValues](../../interlis-db/src/main/java/guru/interlis/db/RowValues.java) dekodiert die aktuelle Zeile. Basismodellprojektion oder Übersetzung erfolgen vor der Übergabe an den Empfänger. Nur der CLI-Pfad benötigt den XTF-Writer und die temporäre Zieldatei.

[IdentityMapping](../../interlis-db/src/main/java/guru/interlis/db/IdentityMapping.java) behandelt die Schreibweise von UUIDs sowie die Zuordnung von TID, OID und BID. Die SQL-Ausdrücke liegen in [JdbcIdentity](../../interlis-db/src/main/java/guru/interlis/db/JdbcIdentity.java). [DbScalarValues](../../interlis-db/src/main/java/guru/interlis/db/DbScalarValues.java) liefert die gemeinsamen Ganzzahl- und Enumerationsregeln für Spalten, Arrays und JSON.

**Beispiel mit externem Ziel.** In `MultiFileImport24.Data.Pointer.Destination` liefert der Reader die Zielkennung. Ist der Place erst in der zweiten Datei enthalten, ergänzt der Import den numerischen Schlüssel in `pointer.destination` beim Lieferabschluss. Beim Export des Survey ohne seinen Place prüft [ExternalExportReferences](../../interlis-db/src/main/java/guru/interlis/db/ExternalExportReferences.java) vor dem Header die ausserhalb liegenden Ziele. [ReferenceLookup](../../interlis-db/src/main/java/guru/interlis/db/ReferenceLookup.java) löst bis zu 256 Anforderungen pro Typzweig auf. Jede hat eine eigene Position und gegebenenfalls eine Ziel-BID für XTF 2.3. Der gefundene Schlüssel muss derselben Zielzeile gehören. Die TID darf nicht mit einem ausgewählten Objekt kollidieren. Die Projektion liefert die Zielkennung für das XTF-Attribut zurück. Die [Messreihe](../development/testing.md#sql-aufrufe-bei-externen-zielen) prüft die Zahl der SQL-Aufrufe.

## Bewusste Abweichungen

Die [Optionsmatrix](../usage/ili2db-5.5.2.md) bewertet Funktionen. Abgenommen wird ein Aufruf mit beobachtbaren Folgen. Für jede geplante Ausnahme sind Referenzversion, Anbieter, Eingabe, Referenzwirkung, gewünschte Wirkung, Begründung, Freigabe und Test festzuhalten. Bis zum Entscheid bleibt sie eine offene Differenz. Eine Änderung der Referenzversion öffnet die betroffenen Vergleiche erneut.

**Entscheid für den nativen Ersatz (R02).** Eine Lieferung ohne jeden Basket bricht `replace` ab. Sonst könnte das Aufteilen einer leeren Lieferung den bisherigen Bestand löschen. Ein ausdrücklich gelieferter leerer Basket ist ein gültiger Ersatz. Die Schutzregel gilt für eine und mehrere Dateien auf beiden Backends. Die Gegenproben stehen in `MultiFileMutationStorageTest` und `MultiFileMutationInteropTest`.

| Offene Entscheidung | Vorschlag für die Abnahme |
|---|---|
| Die Referenz lässt Rollenpositionen weg. | Verlustfreie native Ausgabe bewahren. Über das kompatible Profil nach Gegenprobe mit beiden Folgewerkzeugen entscheiden. |
| ili2db 5.5.2 entfernt bei einer und mehreren leeren Ersatzdateien den bisherigen Inhalt. | Die native Schutzregel im kompatiblen Starter nur mit ausdrücklich freigegebener Abweichung übernehmen. |
| `--dbpwd` und `--deleteData` haben heute keinen identischen nativen Aufruf. | Die [Abnahme des Löschumfangs](../development/parity-k/README.md) gilt für die kompatiblen Starter. `--deleteData` niemals auf `delete --dataset` umdeuten. |

Die [heutige Testhilfe](../../interlis-db/src/dbInteropTest/java/guru/interlis/db/ReferenceTool.java) ergänzt unter anderem `--modeldir` und verbindet stdout und stderr. Für die neue Prozessprüfung die Referenz und den Kandidaten in isolierten, gleich aufgebauten Arbeitsverzeichnissen mit unveränderten Argumenten starten. Nur die Distribution wechseln. Für PostgreSQL dasselbe logische Ziel zwischen den Läufen frisch herstellen. Kanäle getrennt erfassen, Secrets maskieren, DB-Inhalt und Folgeaufrufe vergleichen. Der gewöhnliche Mischtest mit passenden Profiloptionen bleibt zusätzlich bestehen.
