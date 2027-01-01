# Architektur von interlis-db

> **Neuer Entwurf für die CLI.** [Variante C](architecture/cli.md) sieht einen einzigen Programmeinstieg vor. Der [Refactoring-Plan AN–AT](development/cli-refactoring-plan.md) beschreibt den Wechsel. Die folgenden Abschnitte dokumentieren das bisherige Ziel mit austauschbaren Startern.

Die [CLI 2](architecture/cli.md) löst die bisherigen Starter ab. `Main` ruft
`CommandLineParser` und `CommandResolver` auf. Eine typisierte `DatabaseCommand.Request`
enthält Ziel, Modellauswahl, Operation und Ausführungsoptionen. Kennwörter und
die ursprüngliche Argumentliste gehören nicht in den Auftrag. `DatabaseApplication`
steuert Transaktion und Veröffentlichung, `DbTransfer` und `DbValidation`
verarbeiten die Transferereignisse. Die Datenbankadapter werden über
`BackendRegistry` gebunden. Der Datenbank- und XTF-Austausch mit ili2db bleibt
das Kompatibilitätsziel. Skripte verwenden die [neue Syntax](usage/database.md).

| Wer eine Änderung plant | Einstieg |
|---|---|
| Neue Abbildung, Schemaerkennung oder Erweiterung | [Relationaler Plan und durchgängige Beispiele](architecture/relational-plan.md) |
| Neue Datenbank, SQL-Funktion oder Speicherform | [Backend-Vertrag und Anleitung für einen weiteren Vendor](architecture/database-backends.md) |
| CLI, Validierung, Import, Export oder Transfer-SDK | [Aufruf, Kompatibilität und Transaktionsgrenzen](architecture/operations.md) |
| Validator-API für Dateien und DB-Ereignisse | [Streaming und datensatzweite Validierung](architecture/validation.md) |
| Umbau der Architektur | [Refactoring-Plan mit Abnahmetests](development/refactoring-plan.md) |
| Nächster Schritt zum Austausch von ili2db | [Stand nach AE und Plan für die Featureparität](development/feature-parity-plan.md) |

## Wo der Umbau beginnt

Das CLI-Modul `guru.interlis.db` kompiliert die Modellauswahl, plant die relationale Abbildung und führt SQL über JDBC aus. Der Import nutzt die ili2db-Profile der XTF-Reader. Nicht speicherbare Werte brechen die Transaktion ab. Die native CLI aktiviert die Fachprüfung mit `--config`. Die kompatiblen Starter prüfen standardmässig. Alle verwenden `interlis-validation`, `interlis-validation-host` und `interlis-validation-jts` über `validatorVersion`. [Compiler und Modell](https://github.com/edigonzales/interlis-compiler) werden über `interlisVersion` gewählt, die [Transferbibliotheken](https://github.com/edigonzales/interlis-transfer) über `transferVersion`.

Etappe B behebt zwei Befunde aus dem [Audit](development/audit-2026-12-28.md). Neue Klassen übernehmen die gespeicherte MultiPoint-Transformation. Für Smart1-Links bestimmt der physische Katalog, ob ein Schlüssel bereits beim Einfügen vorliegen muss. Der [relationale Plan](architecture/relational-plan.md) beschreibt die gemeinsame Abbildung und ihre Grenzen.

Seit Etappe C verantworten die [Backend-Adapter](architecture/database-backends.md) Sitzungen, Sperren, Schlüsselvergabe, SQL-Typen und Wertebindung. Neben den nativen Zielen GeoPackage und PostGIS verwendet der Starter ili2duckdb ein eingeschränktes Profil für DuckDB mit derselben Planung.

Etappe D trennt die [Ereignisverarbeitung](architecture/operations.md#ereignisverarbeitung-im-db-modul) von den XTF-Dateien. Dieselben SDK-Ereignisse lassen sich direkt aus der Datenbank an einen Empfänger liefern. Die CLI verwendet beim Export weiterhin einen XTF-Writer.

In Etappe E erzeugen beide Parser gemeinsame [Aufträge](../interlis-db/src/main/java/guru/interlis/db/DatabaseCommand.java). [DatabaseApplication](../interlis-db/src/main/java/guru/interlis/db/DatabaseApplication.java) führt sie aus. Beim kombinierten Import übergibt der Host die initiale Datenübernahme an die laufende Schemaanlage. Das Backend schliesst die Transaktion erst nach erfolgreicher Übernahme und Prüfung ab.

## Zielbild

**Das Aufrufprofil bestimmt die gewünschte Wirkung. Der relationale Plan beschreibt die gültige Abbildung. Der Datenbankadapter setzt sie auf dem konkreten Ziel um.** Die drei Entscheidungen haben verschiedene Eingaben und eigene Tests.

```mermaid
flowchart TB
    N["interlis-db"] --> R["Auftrag und Optionen"]
    I["ili2gpkg / ili2pg"] --> R
    R --> H["Ausführung eines Auftrags"]
    H --> M["Modellauswahl und Compiler"]
    M --> T["TransferPlan"]
    T --> P["Relationale Planung"]
    H --> P
    A["Backend und Katalog"] -->|Fakten und Fähigkeiten| P
    P --> L["RelationalPlan"]
    L --> S["Schemaänderung und Metadaten"]
    L --> D["Objekte lesen und schreiben"]
    X["XTF-Codecs"] <-->|TransferEvent| D
    D <-->|TransferReader| V["Validierung im Host"]
    S --> J["SQL und JDBC im Backend"]
    D --> J
    J --> B["GeoPackage / PostGIS / weitere"]
```

Die Pfeile zeigen den Datenfluss. Im Code erzeugt der Einstiegspunkt die Adapter. Der Planer bekommt unveränderliche Werte. Er öffnet weder Verbindungen noch Dateien. Die Ausführung verbindet die einzelnen Schritte und besitzt Abschluss, Abbruch und Freigabe der Ressourcen.

### Bausteine und Abhängigkeiten

Zunächst bleibt der vorhandene Gradle- und JPMS-Zuschnitt erhalten. Die Namen in der ersten Spalte bezeichnen interne Verantwortlichkeiten unter `guru.interlis.db`. Während der Extraktion dürfen sie im heutigen Paket bleiben. Beim Verschieben in Unterpakete bleiben deren Typen im Modul gekapselt. Die [Moduldeklaration](../interlis-db/src/main/java/module-info.java) exportiert heute kein DB-Paket.

| Bereich | Besitzt | Darf verwenden |
|---|---|---|
| `cli` | Starter, Argumentreihenfolge, Hilfe, Ein- und Ausgabekanäle | Auftragstypen und Aufruf des Hosts |
| `application` | Auflösung der Quellen, Ausführungsreihenfolge, Validierung, Transaktions- und Dateigrenzen | Compiler, Transfer-SDK, XTF, Validator, Planung und DB-Verträge |
| `mapping` | Modellregeln, effektive Slots, Speichervarianten, Prüfung von Katalogfakten und Schemaänderungen | Modell, Transferplan und reine Werttypen |
| `ili2db` | Versioniertes Layout, Namen, Regeln für SETTINGS und TRAFO, Abgleich mit gespeicherten Quellen | Werttypen der Planung und des Katalogs |
| `transfer` im DB-Modul | SQL-Zeilen in Transferereignisse übersetzen und umgekehrt, Identitäten, Referenzen, Mutationen | Transfer-SDK, fertiger Plan, gebundene Lese- und Schreiboperationen |
| `jdbc` und `backend` | Gemeinsame SQL-Abläufe, Typbindung, Katalogabfragen, Sperren und konkrete Implementierungen | Planwerte, JDBC und im jeweiligen Adapter benötigte Treiber |

Die **gemeinsamen Werttypen** für Plan, Katalogfakten, Namensregeln und Fähigkeiten liegen auf der Seite ihrer Verbraucher. Der Host übergibt z. B. die aus SETTINGS dekodierten Regeln an die Planung. Die Planung importiert weder den SETTINGS-Reader noch eine konkrete Vendor-Klasse. `jdbc` setzt Aufträge der DB-Transferlogik über kleine Schnittstellen um. Der Startcode ist der einzige Ort, der die konkreten Implementierungen zusammenstellt.

Die Trennung wird nach den ersten Extraktionen über einen dienstfreien Abhängigkeitstest geprüft. Unter anderem dürfen `mapping` und die reinen Layoutregeln keine Abhängigkeiten zu `java.sql`, dem CLI-Parser, Treibern oder den XTF-Codecs haben. Das Transfer-SDK bleibt frei von DB-, JDBC- und Validator-Abhängigkeiten. Für vorhandene Klassen gilt die Grenze jeweils ab ihrem Umzug. Dadurch kann jede Änderung einzeln integriert werden.

## Entscheidungen und Folgekosten

| Entscheidung | Begründung und Grenze |
|---|---|
| Ein Modul mit internen Backend-Verträgen | Zwei vorhandene Anbieter reichen zum Prüfen des Zuschnitts. Ein zusätzliches Backend wird zunächst mit der Anwendung gebaut. Für separat ausgelieferte Anbieter wäre eine versionierte SPI mit eigenem Kompatibilitätstest nötig. |
| Ein gemeinsames Ergebnis für Neuanlage und Kataloglesen | Bindung an ein bestehendes Schema und Vergabe neuer Namen bleiben getrennte Schritte. So bleiben umbenannte Spalten und vorhandene IDs gültig. |
| Ein Slot darf mehrere Spalten oder Zeilen belegen | Geordnete Rollen, Vererbungsfragmente, Sammlungen und ausgelagerte Geometrien können gemeinsam beschrieben werden. Eine neue Transformation muss Lesen, Schreiben, Metadaten und Änderung eines bestehenden Schemas abdecken. |
| Getrennte native und kompatible Aufrufprofile | Die native CLI behält ihre dokumentierten Defaults. Die [120 Referenzoptionen](usage/ili2db-5.5.2.md) werden je Wirkung auf dieselben Auftragstypen abgebildet. Ein unbekannter Schalter löst vor jeder Mutation einen Fehler aus. |
| Explizite Zuständigkeit für SQL | Die SQL-Abbildung ist Teil der Kompatibilität mit bestehenden Datenbanken. Direkte JDBC-Abfragen bleiben an der DB-Grenze prüfbar. Ein ORM oder eine vollständige eigene SQL-Sprache würde diese Kontrolle erschweren. |
| Gezielte Änderungen am Transfer-SDK | `TransferPlan`, `TransferEvent`, `TransferObject` und `TransferValue` bleiben der Vertrag. Zusätzliche Leseregeln gehören in die betroffenen Codecs. Ein inkompatibler SDK-Vertrag braucht eine neue Version und gemeinsame Verbrauchertests. |

## Was nach jedem Schritt gelten muss

1. Ein Auftrag arbeitet mit genau zugeordneten Schema-Revisionen. Keine `SymbolRef` aus einer früheren Kompilation gelangt in einen neuen Plan. Eine erweiterte Modellauswahl wird gemeinsam neu gebunden.
2. Die Reihenfolge der Modellmitglieder, der Lieferdateien, der Sammlungen und der geordneten Rollen bleibt getrennt erkennbar. Interne Schlüssel, gewöhnliche TIDs, fachliche OIDs und BIDs behalten je ihren Geltungsbereich.
3. Jede Mutation hat einen verantwortlichen Abschluss. Erst nach bestätigtem Quellenende, Referenzprüfung und allen geforderten Prüfungen darf sie sichtbar werden. Eine fehlgeschlagene Ausgabe lässt die bisherige Datei unverändert.
4. Eine nicht unterstützte Kombination aus Auftrag, Schema und Datenbank wird mit Ursache und betroffenem Modellpfad gemeldet. Ein neuer Anbieter darf keine unbemerkte Herabstufung der Genauigkeit oder Transaktionsgarantien einführen.
5. Jede Abweichung vom Referenzverhalten braucht einen [dokumentierten Entscheid und eine Gegenprobe](architecture/operations.md#bewusste-abweichungen). Dieser Entwurf genehmigt keine Ausnahme.

[Zum Refactoring-Plan](development/refactoring-plan.md) · [Aktuelles Datenbankprofil](usage/database.md) · [Tests](development/testing.md)
