# Streaming und datensatzweite Validierung

[Aufträge](operations.md) · [Refactoring-Plan](../development/refactoring-plan.md) · [Vertrag des Validators](https://github.com/edigonzales/interlis-validator/blob/9408da4853b2d49f452dc21642e4d945c0833426/docs/contracts/transfer-and-validation.md)

**Stand nach Etappe E.** [DbValidation](../../interlis-db/src/main/java/guru/interlis/db/DbValidation.java) verwendet die Datensatzsitzung des Validators. Die XTF-Seite arbeitet mit dem vorhandenen Reader. Die Datenbank liefert die gleichen Ereignisse über den additiven Eingang `DatasetValidationSession.readEvents`. Beide Varianten verwenden denselben Transferplan wie das Mapping. JDBC, Dateien, Abbruch und Transaktionsabschluss bleiben im DB-Modul.

## Was schon geht

| Fall | Vorhandener Einstieg | Wer treibt die Schleife? |
|---|---|---|
| Lokale Regeln | [ValidationSession.accept](https://github.com/edigonzales/interlis-validator/blob/9408da4853b2d49f452dc21642e4d945c0833426/interlis-validation/src/main/java/guru/interlis/validation/ValidationSession.java#L103-L126) und `finish()` | Der Host liefert Ereignisse und bestätigt das Quellenende. |
| Regeln über eine oder mehrere Lieferungen | [DatasetValidationSession.readInput](https://github.com/edigonzales/interlis-validator/blob/9408da4853b2d49f452dc21642e4d945c0833426/interlis-validation/src/main/java/guru/interlis/validation/DatasetValidationSession.java#L117-L183) je Quelle und `finish(token)` für den Lauf | Die Sitzung liest je einen `TransferReader` vollständig und kann Baskets filtern. |
| Abfrage ohne XTF-Datei | `DatasetValidationSession.readEvents` mit neutraler Ereignisquelle | Die DB-Abfrage liefert synchron einen vollständigen Transfer pro Eingang. |
| Ein zweiter Verbraucher derselben Ereignisse | [TransferReader.observeEvents](https://github.com/edigonzales/interlis-transfer/blob/71c81e68fe74990355b7e4fca85c606ef09eb9dc/interlis-transfer/src/main/java/guru/interlis/transfer/TransferReader.java#L68-L133) | Ein synchroner Beobachter erhält jedes vom Reader akzeptierte Ereignis einschliesslich `EndTransfer`. |

Die lokale Prüfung allein deckt beispielsweise keine Eindeutigkeit über zwei Dateien ab. Der Dataset-Validator hat heute intern eine Ereignisverarbeitung. Er verwaltet zusätzlich Input-ID, Eingaberolle, Namensräume, Kodierung, Auswahl und einen eigenen Speicher. Seine private Methode `accept` öffentlich zu machen würde diese Invarianten umgehen.

## Import mit dem bestehenden Reader

[DbTransfer](../../interlis-db/src/main/java/guru/interlis/db/DbTransfer.java) öffnet die Dateien in Argumentreihenfolge. Pro Datei erhält die Datensatzsitzung eine neue Input-ID. [ImportSession.InputSession](../../interlis-db/src/main/java/guru/interlis/db/ImportSession.java) empfängt jedes geprüfte SDK-Ereignis über den synchronen Beobachter des Readers. Dieselbe Basketwahl gilt für beide Verbraucher. Fehler aus JDBC werden bis zum Austritt aus der Leseschleife mit Ursache weitergereicht.

```mermaid
sequenceDiagram
    participant H as DB-Host
    participant V as DatasetValidationSession
    participant R as TransferReader
    participant W as ImportSession
    loop Je Eingabedatei
        H->>R: Beobachter vor dem ersten Lesen registrieren
        H->>V: readInput mit Quelle und Auswahl
        loop Bis zum leeren Ergebnis
            V->>R: readNext
            opt Ereignis einschliesslich EndTransfer
                R->>W: Ereignis synchron zustellen
                W-->>R: übernommen oder Fehler
            end
            R-->>V: Ereignis oder bestätigtes Ende
        end
        V-->>H: Quelle vollständig gelesen
        H->>W: Datei abschliessen
    end
    H->>W: Endbestand und Verweise prüfen
    H->>V: finish
    V-->>H: Befunde und Prüfumfang
    H->>H: Commit nur bei Erfolg
```

Der Beobachter erhält den unveränderten Transferwert. Mit Rundung erzeugt `ValidationPlan.roundNumbers` die numerische Sicht des aktuellen Baskets für den Schreibpfad. So verwendet auch ein Import mit `--disableValidation` die Modellgenauigkeit, ausser `--disableRounding` wurde gewählt. Die native CLI speichert weiter nach ihren eigenen Regeln.

## Vergleich der DB-Eingänge

[ValidationStorageTest](../../interlis-db/src/dbTest/java/guru/interlis/db/ValidationStorageTest.java) liest auf derselben Verbindung denselben Bestand mit einer Bereichsverletzung zweimal. Ein Testcursor über die gesammelten Ereignisse liefert den Bericht über `readInput`. Danach treibt [DbEventSource](../../interlis-db/src/main/java/guru/interlis/db/DbEventSource.java) den Validator direkt an. Verglichen wird der ganze Bericht einschliesslich Diagnosen, Reihenfolge, Zählern und Prüfumfang.

Der Testcursor materialisiert die Auswahl. Für einen fortsetzbaren JDBC-Cursor müssten die verschachtelten Abfragen für Objekte, Vererbung, Strukturen und Sammlungen nach jedem Ereignis wiederaufgenommen werden. Im Produkt bleibt dagegen der synchrone Aufrufstapel erhalten. Diese Entscheidung begrenzt den zusätzlichen Speicher für Ereignisse. Der Validierungsspeicher für Identitäten, Regeln und Geometrien wächst mit dem Datenumfang.

`readEvents` erhält den Input-Deskriptor, den Quellplan, die Basketwahl, den Produzenten und ein Abbruchsignal. Der Produzent liefert einen neutralen Transfer ohne XTF-Kodierung und Alias-Namensräume. Der SDK-Typ `TransferWriter` prüft die Sequenz vor dem Filter. Bei der Rückkehr müssen EndTransfer und der erfolgreiche Abschluss des Produzenten vorliegen. Ein Cursorfehler nach EndTransfer verhindert den Checkpoint. Das SDK hält keine DB-Ressourcen und kennt keine Transaktionen.

Beim Export schreibt derselbe Empfänger in die temporäre XTF-Datei. `--validate` hat keinen Writer. In beiden Fällen läuft die DB-Abfrage in einer konsistenten Lesetransaktion. Eine fehlerhafte oder unvollständige Prüfung verhindert die Veröffentlichung.

## Was validiert wird

Der technische Ereignisstrom und der fachliche Prüfumfang sind getrennte Entscheidungen. `InputRole.PRIMARY` liefert zu prüfende Objekte. `REFERENCE` liefert unterstützende Daten. `DatasetScope.PARTIAL_DATASET` hält Schlussfolgerungen über fehlende Daten offen. `SUPPLIED_DATASET` setzt einen entsprechend abgegrenzten vollständigen Lieferumfang voraus. `PASSED_CHECKED_SCOPE` belegt nur die tatsächlich geprüften Regeln.

Der Kompatibilitätsstarter verwendet `InMemoryValidationStorage` und die JTS-Geometrieengine. Basket- und Topicfilter markieren eine Teilauswahl. Offene Regeln, fehlende Laufzeitvoraussetzungen und Verstösse verhindern den Erfolg. Der Import prüft die Lieferung gemeinsam über alle Dateien. Die fachliche Prüfung schliesst keine fremden Bestände als Referenzinput ein.

| Operation | Offene Fragen für weitere Austauschfälle |
|---|---|
| Import mehrerer Dateien | Eine Sitzung mit getrennten Input-IDs. Externe Ziele in Folgeeingaben und im Bestand. DB-seitige Prüfung der gemeinsam exportierbaren BIDs und TIDs bleibt erforderlich. |
| Selektives Update oder Replace | Eingabeprüfung und Prüfung des resultierenden Bestands unterscheiden. Gelöschte Zwischenstände dürfen keine Ziele liefern. Wenn der Endbestand geprüft werden muss, diesen in derselben unbestätigten Transaktion neu lesen. Keine zweite Verbindung mit veralteter Sicht. |
| Export und `--validate` | Prüfung vor oder nach Basisprojektion und Rundung explizit festlegen. Dieselbe Projektion und Auswahl für fachlich gleiche Befehle nutzen. Nach fehlgeschlagener Prüfung keine Zieldatei veröffentlichen. |
| Fehlende Regeln, Funktionen oder Referenzdaten | Unerfüllte Anforderungen vorab melden, offenen Prüfumfang und Verstösse getrennt auswerten. Ohne die für das Kompatibilitätsprofil verlangte Abdeckung keinen erfolgreichen Prüflauf behaupten. |

Ereignisweise Verarbeitung begrenzt die Zahl gleichzeitig benötigter Objektbäume. Identitäten, aufgeschobene Referenzen, Eindeutigkeitsindizes und Geometrieprüfungen können mit dem Datenumfang wachsen. Für grosse Läufe einen expliziten, je Sitzung isolierten `ValidationStorage` vorsehen, beispielsweise das vorhandene MVStore-Modul. Spitzenbedarf, temporären Speicher, Durchsatz und Aufräumen nach Abbruch getrennt messen.
