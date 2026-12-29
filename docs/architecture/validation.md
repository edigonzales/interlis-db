# Streaming und datensatzweite Validierung

[Aufträge](operations.md) · [Refactoring-Plan](../development/refactoring-plan.md) · [Vertrag des Validators](https://github.com/edigonzales/interlis-validator/blob/9408da4853b2d49f452dc21642e4d945c0833426/docs/contracts/transfer-and-validation.md)

**Die erste Integration braucht keine Änderung der Validator-API.** Für die dauerhafte Integration einer ereigniserzeugenden DB-Abfrage empfehle ich einen zusätzlichen, synchronen Eingang für Datensatzereignisse. Die Entscheidung betrifft hier das lokale Projekt `interlis-validator`, Modul `guru.interlis.validation`. Der Referenzprozess von ili2db bleibt unverändert.

## Was schon geht

| Fall | Vorhandener Einstieg | Wer treibt die Schleife? |
|---|---|---|
| Lokale Regeln | [ValidationSession.accept](https://github.com/edigonzales/interlis-validator/blob/9408da4853b2d49f452dc21642e4d945c0833426/interlis-validation/src/main/java/guru/interlis/validation/ValidationSession.java#L103-L126) und `finish()` | Der Host liefert Ereignisse und bestätigt das Quellenende. |
| Regeln über eine oder mehrere Lieferungen | [DatasetValidationSession.readInput](https://github.com/edigonzales/interlis-validator/blob/9408da4853b2d49f452dc21642e4d945c0833426/interlis-validation/src/main/java/guru/interlis/validation/DatasetValidationSession.java#L117-L183) je Quelle und `finish(token)` für den Lauf | Die Sitzung liest je einen `TransferReader` vollständig und kann Baskets filtern. |
| Ein zweiter Verbraucher derselben Ereignisse | [TransferReader.observeEvents](https://github.com/edigonzales/interlis-transfer/blob/71c81e68fe74990355b7e4fca85c606ef09eb9dc/interlis-transfer/src/main/java/guru/interlis/transfer/TransferReader.java#L68-L133) | Ein synchroner Beobachter erhält jedes vom Reader akzeptierte Ereignis einschliesslich `EndTransfer`. |

Die lokale Prüfung allein deckt beispielsweise keine Eindeutigkeit über zwei Dateien ab. Der Dataset-Validator hat heute intern eine Ereignisverarbeitung. Er verwaltet zusätzlich Input-ID, Eingaberolle, Namensräume, Kodierung, Auswahl und einen eigenen Speicher. Seine private Methode `accept` öffentlich zu machen würde diese Invarianten umgehen.

## Erste Integration mit der bestehenden API

Seit Etappe D ruft im nativen Import allein [DbTransfer](../../interlis-db/src/main/java/guru/interlis/db/DbTransfer.java) die Methode `readNext` auf. [ImportSession.InputSession](../../interlis-db/src/main/java/guru/interlis/db/ImportSession.java) empfängt die Ereignisse einer Datei über `accept`. Erst nach dem leeren Leseergebnis bestätigt der Host mit `endOfInput()` das Quellenende. Für die geplante Validierung kann die Datensatzsitzung die Leseschleife übernehmen. [DbEventSource](../../interlis-db/src/main/java/guru/interlis/db/DbEventSource.java) liefert die ausgewählten DB-Ereignisse bereits unabhängig vom Writer. Die Validator-Anbindung bleibt offen.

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

Das folgende Bindeglied verwendet ausschliesslich vorhandene öffentliche SDK-Typen. `importer` ist der **vorgeschlagene** Empfänger im DB-Modul. Die Sitzung, Reader, Streams und Transaktion bleiben beim Aufrufer.

```java
final class ValidationBridge {
    static void readPrimary(DatasetValidationSession run, InputDescriptor input,
                            TransferReader reader,
                            Predicate<TransferEvent.StartBasket> include,
                            BiConsumer<TransferEvent, CancellationToken> importer,
                            CancellationToken token) {
        if (input.role() != InputRole.PRIMARY)
            throw new IllegalArgumentException("Expected primary input");
        reader.observeEvents(importer);
        run.readInput(input, reader, include, token);
    }
}
```

- Der Beobachter wird **vor** dem Filter der Datensatzsitzung aufgerufen. Der Importempfänger muss die identische, zustandsfreie Auswahl beim Basketstart selbst anwenden. Beim Auslassen bis zum passenden Basketende weiterlesen. Ein reiner Referenzinput erhält keinen schreibenden Beobachter.
- `EndTransfer` löst keinen Commit aus. Erst nach Rückkehr von `readInput` ist das leere Ergebnis bestätigt. Danach dürfen Dateiressourcen freigegeben werden. Bei Ausnahme oder Abbruch sind die Sitzung und der Auftrag zu verwerfen. Ein SQL-Fehler im `BiConsumer` braucht eine interne Laufzeitausnahme mit erhaltener Ursache, die der Host wieder als DB-Fehler einordnet.
- Der Schreibpfad sieht die ursprünglichen Werte **vor** der fachlichen Prüfung. Der Host muss die Speicherregeln einschliesslich Rundung selbst anwenden. Wenn die Referenz für einen Auftrag eine vollständige Fehlerliste verlangt, kann eine frühe SQL-Ablehnung zu wenig Diagnostik liefern. Dann zunächst die unveränderte, erneut lesbare Lieferung validieren und danach importieren. Die Abnahme entscheidet dies je Operation.
- Für Export und `--validate` kann ein `DbEventReader extends TransferReader` Daten aus derselben konsistenten DB-Sicht liefern. Beim Export schreibt ein Beobachter die temporäre Datei. `--validate` hat keinen Writer. Der heutige Export ruft den Writer aktiv auf. Die Wahl zwischen einem fortsetzbaren Cursor und dem nachfolgenden API-Vorschlag fällt vor einer umfassenden Umstellung dieser Schleife.

### Praktische Gegenprobe

Am 29. Dezember 2026 liefen ausserhalb des Produktionscodes zwei kleine FULL-Dateien je Fall mit INTERLIS 2.3 und 2.4. Das Modell enthielt `Item.code` als `MANDATORY TEXT*3` mit `UNIQUE code`. Der Test las den Transferplan aus dem frisch angelegten GeoPackage über `DbSchemaReader`, erstellte daraus einen DATASET-Prüfplan und verwendete `DatasetOptions.defaults()` und `InMemoryValidationStorage`. Der Beobachter schrieb pro Objekt dessen TID per JDBC in eine separate Tabelle ohne UNIQUE-Constraint. Die beiden Eingaben hatten unterschiedliche BIDs, TIDs und Input-IDs. Nur ein erfolgreicher Bericht durfte die Transaktion bestätigen.

| Zwei Dateien pro Auftrag | Beobachtete Ereignisse | Bereits ausgeführte Inserts | Dauerhaft zusätzliche Zeilen |
|---|---:|---:|---:|
| Codes A und B | 10 | 2 | 2 |
| Codes A und A | 10 | 2 | 0 |
| Zweite Datei mit zusätzlichem XML-Element nach Dokumentende | 9 | 2 | 0 |
| Ausnahme des Beobachters nach dem zweiten INSERT | 8 | 2 | 0 |

In beiden Sprachversionen meldete `findings()` im Duplikatfall vor dem Abschluss null Fehler, `finish(token)` danach genau einen. Nach jedem Fehler waren die zwei zuvor bestätigten Zeilen über eine neue Verbindung sichtbar. Das belegt das Zusammenspiel von Reader, Validator und JDBC-Abschluss. Die Gegenprobe ersetzte den eigentlichen Objektmapper durch einen kleinen Empfänger. Der reguläre DB-Import ist damit noch nicht an den Validator angebunden.

## Empfohlene Erweiterung für einen vom Host gesteuerten Lauf

Wenn die Datenbank Ereignisse erzeugt, ist der Host der natürliche Aufrufer. Er soll die nächste Zeile erst nach der synchronen Verarbeitung des vorigen Ereignisses anfordern. Für diesen Fall würde ich im Projekt `interlis-validator` einen kleinen, additiven Vertrag neben `readInput` entwerfen. So kann der DB-Export seine heutige Ausgaberichtung behalten.

```text
DatasetValidationSession.beginInput(descriptor, sourcePlan, include, token)
    -> DatasetInput

DatasetInput.start(header, namespaces, encoding, token)
DatasetInput.accept(event, token)
DatasetInput.endOfInput(token)
DatasetInput.close()

DatasetValidationSession.finish(token)
    -> ValidationReport
```

- Nur ein aktiver Eingang je Sitzung. `beginInput` prüft Input-ID und dieselbe `CompiledSchema`-Instanz. `start` nimmt genau ein `StartTransfer` samt verfügbaren Namensräumen und optionaler XTF-Kodierung entgegen. Diese Angaben sind bei manchen Readern erst nach dem Header bekannt.
- `accept` übernimmt Basketstart, Objekte, Basketende und `EndTransfer` in der Protokollreihenfolge. Ein anderer Header und Ereignisse nach `EndTransfer` sind Fehler. Der Adapter muss die neutralen Sequenzregeln gewährleisten, auch für ausgefilterte Baskets. Für direkt erzeugte Ereignisse die bestehende Sequenzprüfung des Transferkerns nutzbar machen, falls nötig über eine kleine geprüfte SDK-Erweiterung. Die private Sequenzlogik nicht in drei Projekten kopieren.
- `endOfInput` bestätigt nach `EndTransfer` das tatsächliche Quellenende. Bei einer DB-Abfrage bedeutet das, dass alle abhängigen Cursor vollständig verarbeitet wurden. Erst dann Input abschliessen, Speicher-Checkpoint setzen und den nächsten Eingang zulassen. Vorzeitiges Close, Fehler oder Abbruch machen den Lauf unvollständig und verhindern `finish`. Nach erfolgreichem Abschluss gibt `close` nur noch Ressourcen frei.
- `readInput` bleibt verfügbar und delegiert nach der Umstellung an dieselbe interne Zustandsmaschine. Identische Eingaben müssen über beide Varianten dieselben Diagnosen samt Quelle und Reihenfolge, Zähler, Prüfumfang und Ergebnisse liefern. Tests auch mit Filter, Referenzeingaben, falscher Revision, abgebrochenem zweitem Eingang und zu frühem Abschluss.
- Das SDK erhält keinen JDBC-Typ und keinen Commit-Hook. Der DB-Host entscheidet über den SQL-Abschluss. Eine reaktive Laufzeit oder eine unbeschränkte Ereigniswarteschlange ist dafür unnötig.

**Entscheidungspunkt.** Für einen ersten Import genügt der vorhandene Reader. Für den SQL-getriebenen Export und eine DB-Validierung zuerst denselben realen Fall als Cursor und als Ereigniseingang vergleichen. Wenn der Cursor nur mit umfangreichem manuellem Zustandsautomaten oder Zwischenmaterialisierung möglich ist, den additiven Eingang vorziehen. Eine Variante produktiv pflegen.

## Was validiert wird

Der technische Ereignisstrom und der fachliche Prüfumfang sind getrennte Entscheidungen. `InputRole.PRIMARY` liefert zu prüfende Objekte. `REFERENCE` liefert unterstützende Daten. `DatasetScope.PARTIAL_DATASET` hält Schlussfolgerungen über fehlende Daten offen. `SUPPLIED_DATASET` setzt einen entsprechend abgegrenzten vollständigen Lieferumfang voraus. `PASSED_CHECKED_SCOPE` belegt nur die tatsächlich geprüften Regeln.

| Operation | Vor der Freischaltung mit der Referenz zu klären |
|---|---|
| Import mehrerer Dateien | Eine Sitzung mit getrennten Input-IDs. Externe Ziele in Folgeeingaben und im Bestand. DB-seitige Prüfung der gemeinsam exportierbaren BIDs und TIDs bleibt erforderlich. |
| Selektives Update oder Replace | Eingabeprüfung und Prüfung des resultierenden Bestands unterscheiden. Gelöschte Zwischenstände dürfen keine Ziele liefern. Wenn der Endbestand geprüft werden muss, diesen in derselben unbestätigten Transaktion neu lesen. Keine zweite Verbindung mit veralteter Sicht. |
| Export und `--validate` | Prüfung vor oder nach Basisprojektion und Rundung explizit festlegen. Dieselbe Projektion und Auswahl für fachlich gleiche Befehle nutzen. Nach fehlgeschlagener Prüfung keine Zieldatei veröffentlichen. |
| Fehlende Regeln, Funktionen oder Referenzdaten | Unerfüllte Anforderungen vorab melden, offenen Prüfumfang und Verstösse getrennt auswerten. Ohne die für das Kompatibilitätsprofil verlangte Abdeckung keinen erfolgreichen Prüflauf behaupten. |

Ereignisweise Verarbeitung begrenzt die Zahl gleichzeitig benötigter Objektbäume. Identitäten, aufgeschobene Referenzen, Eindeutigkeitsindizes und Geometrieprüfungen können mit dem Datenumfang wachsen. Für grosse Läufe einen expliziten, je Sitzung isolierten `ValidationStorage` vorsehen, beispielsweise das vorhandene MVStore-Modul. Spitzenbedarf, temporären Speicher, Durchsatz und Aufräumen nach Abbruch getrennt messen.
