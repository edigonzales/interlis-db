# Ein weiteres Datenbanksystem anbinden

[Zielarchitektur](../architecture.md) · [Relationaler Plan](relational-plan.md) · [Refactoring-Plan](../development/refactoring-plan.md)

**Ziel für den dritten Anbieter.** Ein weiterer JDBC-Adapter soll durch seine Implementierung, einen Registereintrag, die Anschlussparameter, Treiberpaketierung und Vertragstests hinzukommen. Für eine bereits unterstützte Abbildung bleiben Modellregeln, Transfer-SDK, Referenzauflösung, Update-Algorithmus und die anderen Adapter unverändert. Wo ein Anbieter eine bisher unbekannte Speicherform erfordert, wird diese als eigene Erweiterung des gemeinsamen Vertrags geprüft.

## Was heute an zwei Anbieter gebunden ist

Am Stand `353d769` gibt es im produktiven Java-Code 60 Fundstellen für `.gpkg()` in fünf Dateien und 46 für `boolean gpkg` in neun Dateien. Einige betreffen lediglich die interne Binärkodierung. [Database.gpkg()](../../interlis-db/src/main/java/guru/interlis/db/Database.java#L149-L151) leitet den Anbieter aus dem Fehlen eines PostGIS-Schemas ab. Auch [SchemaSql.Dialect](../../interlis-db/src/main/java/guru/interlis/db/SchemaSql.java#L652-L701) hat zwei fest eingebaute Wege. Ein dritter Treiber würde heute an vielen Stellen versehentlich den PostgreSQL-Zweig wählen.

Die erste Trennung verläuft zwischen drei Fragen.

| Frage | Zuständig | Beispiel |
|---|---|---|
| Was soll gespeichert werden? | Modell und Mappingregeln | LIST mit geordneter Folge externer Referenzen |
| Welche Darstellung gehört zum Austauschprofil? | Versioniertes Layout und ausgewählte Optionen | Hilfstabelle, explizit gewählte ARRAY-Abbildung oder externe Referenz als Text |
| Wie wird diese Darstellung auf diesem Ziel realisiert? | Backend | JSON-Text mit `json_each` oder typisiertes SQL-Array mit `unnest`, gebundene Parameter, Katalogtyp und Rücklesen |

Ein Backend darf eine angeforderte ARRAY-Abbildung nur dann als JSON speichern, wenn das festgelegte physische Profil genau diese Darstellung vorsieht. Bei existierenden Datenbanken gilt die verifizierte vorhandene Form.

## Schnittstellen und Eigentum

Zu Beginn genügt ein internes `BackendRegistry` mit explizit registrierten Fabriken für `gpkg` und `postgis`. Jeder Schlüssel ist eindeutig. Ein unbekannter Schlüssel bricht die Auflösung ab. Ein Starter kennt sein Backend, die native CLI bestimmt es aus dem eindeutigen Verbindungsziel. Die Anbindung eines neuen Anbieters erfordert zunächst einen gemeinsamen Build. Eine externe JPMS-Service-Schnittstelle wäre erst bei getrennter Auslieferung zu versionieren.

Die folgenden Signaturen sind der geplante interne Zuschnitt. Eine Fabrik kapselt ihren eigenen konkreten Zieltyp. Ein bereits gebundenes `DatabaseTarget` lässt sich deshalb ohne Typumwandlung öffnen.

```text
BackendProvider
    id()                                        -> BackendId
    bind(ConnectionOptions, SecretSource)       -> DatabaseTarget

DatabaseTarget
    requirements(Operation)                     -> AccessRequirements
    open(AccessIntent, CancellationToken)        -> BackendSession

BackendSession  [AutoCloseable]
    capabilities()                              -> BackendCapabilities
    catalog()                                   -> CatalogReader
    sql()                                       -> SqlDialect
    values()                                    -> JdbcValues
    schema()                                    -> SchemaWriter
    keys()                                      -> KeyAllocator
    locks()                                     -> WriteLocks
    commit()
    close()
```

- `ConnectionOptions` enthält bereits geprüfte Verbindungsparameter. `SecretSource` liefert Geheimnisse erst beim Öffnen. Keine Passwörter in generierten `toString()`-Ausgaben, Testlogs oder der Optionshistorie.
- `AccessIntent` beschreibt das benötigte Verhalten, etwa konsistentes Lesen, Anlegen, Erweitern oder das Ersetzen eines Bestands. Der Adapter verantwortet den dafür nötigen JDBC-Modus. Eine neue Datei entsteht in einem privaten Arbeitsziel. Nur der Host veröffentlicht sie.
- Eine Sitzung besitzt genau die Verbindung und Ressourcen des Auftrags. Sie leiht der gemeinsamen JDBC-Ausführung eine Verbindung ohne eigene Abschlussbefugnis. Unterkomponenten sehen nur die benötigten Dienste. Ausschliesslich die äussere Ausführung ruft `commit` auf. `close` rollt eine noch offene Transaktion zurück und schliesst auch vorbereitete Statements. Ein Aufräumfehler darf den ursprünglichen Fehler nicht verdecken.
- Fabriken sind zustandslos. Katalog, Schema, Erweiterungsnamespace, vorbereitete Anweisungen, Schlüsselreservierungen und erkannte Indizes sind sitzungslokal. Es gibt keinen globalen Zustand für die gerade gewählte Datenbank.

### Wie viel ist wirklich anbieterspezifisch?

| Dienst | Gemeinsame Verantwortung | Aufgaben des Adapters |
|---|---|---|
| `CatalogReader` | Umfang der Abfrage, Bedeutung der ili2db-Metadaten, Abgleich mit dem Modell | Tabellen, Typen, Primärschlüssel, Nullbarkeit, Checks, FKs samt Prüfzeitpunkt, SRS und Indizes ermitteln |
| `SqlDialect` | Reihenfolge von Projektionen und Joins, fachliche Prädikate, gebundene Werte | Identifikatoren quotieren, Namensvergleich, Typbezeichnungen, Zeilenbegrenzung, Casts, Array-Zugriff, Parametergrenzen, Cursor |
| `JdbcValues` | Exakte lexikalische und fachliche Konvertierung, NULL-Regeln, zulässige Verlustfreiheit | SQL-Typ und JDBC-Bindung, UUID, Dezimal- und Zeitwerte, XML, Binärdaten, JSON, Arrays, Geometrie |
| `SchemaWriter` | Inhalt und Reihenfolge des geprüften Deltas, Reihen für SETTINGS, TRAFO und weitere Metadaten | Physische DDL, Inline- oder nachträgliche FKs, Sequenzen, Initialisierung, SRS-Registrierung und Indexaufbau |
| `KeyAllocator` | Identitätsfamilie, Wiederverwendung, Reservierung und Zuordnung zu Objekten | Eindeutige Schlüssel im gemeinsamen Nummernraum beschaffen und Erschöpfung erkennen |
| `WriteLocks` | Betroffene Tabellen und eingehende Verweise auch ausserhalb der Modellauswahl bestimmen | Sperren in definierter Reihenfolge, Zeitlimit, Konflikterkennung und Abbildung auf fachliche Fehler |

Das sind Verantwortlichkeiten. Nur tatsächlich unterschiedliche Implementierungen brauchen ein Interface. Eine gemeinsame SQL-Operation wie das Prüfen eines eingehenden Verweises bleibt einmal implementiert. Ein Ausdruck wie `LIMIT 1` in [DbDatasetWrite](../../interlis-db/src/main/java/guru/interlis/db/DbDatasetWrite.java#L70-L83) muss auch dann durch den Dialekt gehen, wenn beide bisherigen Systeme ihn verstehen. Bei grösseren Unterschieden bietet der Adapter eine vollständige spezialisierte Abfrage mit demselben Resultatvertrag an.

**Namensvergabe.** [SqlNames](../../interlis-db/src/main/java/guru/interlis/db/SqlNames.java) behält Kürzung, Reihenfolge und Kollisionsstrategie der Referenz. Eine reine `IdentifierRules`-Beschreibung liefert zulässige Längen und deren Einheit, reservierte Namen und Vergleichsschlüssel. Originalschreibweise, Vergleichsschlüssel und gerenderter, qualifizierter SQL-Name bleiben getrennt. Schema, Tabelle und Spalte werden einzeln quotiert. Der gespeicherte technische Primärschlüssel stammt aus dem Plan. Ein veränderlicher globaler Name ist ausgeschlossen.

## Fähigkeiten statt Anbieterabfragen

Die Fabrik kennt die grundsätzlich implementierten Verfahren. Beim Öffnen ermittelt die Sitzung unter anderem verfügbare Erweiterungen, Rechte und Typen. Erst aus beidem entstehen die effektiven Fähigkeiten. Eine bestehende Tabelle kann enger sein. Der Planer prüft die konkrete Anfrage vor der ersten fachlichen Änderung.

| Entscheidung | GeoPackage heute | PostgreSQL/PostGIS heute | Konsequenz für den nächsten Anbieter |
|---|---|---|---|
| Neuanlage und DDL | Private Datei, `BEGIN IMMEDIATE`, Veröffentlichung per Hardlink ohne Überschreiben | Transaktionale Schemaanlage | Bei implizitem DDL-Commit nur mit nachgewiesen atomarer Veröffentlichung. Sonst Neuanlage, Erweiterung oder kombinierten Auftrag einzeln ablehnen. |
| Bestand ändern | Schreibtransaktion sperrt konkurrierende Schreiber | Bei Update, Replace und Delete `READ COMMITTED` und sortierte Tabellensperren mit `NOWAIT`. Bei Erweiterung Metadatensperren | Kein stilles Zurückfallen auf eine ungeschützte Prüfung vor dem Schreiben |
| Konsistent lesen | Lesetransaktion | Für Export `REPEATABLE READ` | Mehrere Cursor und Abfragen müssen dieselbe Sicht haben. Ressourcen und zulässige Cursorzahl testen. |
| Schlüssel | `T_KEY_OBJECT` mit Prüfung vorhandener IDs | `t_ili2db_seq`, Lücken nach Rollback möglich | Vorab reservierbare Schlüssel oder explizite Strategie für Vorwärtsreferenzen. Kein ungeschütztes `MAX(id)+1`. |
| Geometrie | GeoPackageBinary, SRS-ID und gegebenenfalls Hülle, RTree samt Triggern | WKB mit SRID, qualifizierte PostGIS-Funktionen, GiST | Je Typ, Dimension, Kurvenform, CRS und Indexart prüfen. Kein pauschales `supportsGeometry`. |
| Arrays und JSON | Profilabhängig JSON in TEXT | Typisierte Arrays und `jsonb` | Lesen, Schreiben und Suche nach eingehenden Referenzen getrennt belegen |
| Zeit, Zahlen und Binärwerte | Unter anderem DOUBLE für Dezimalspalten und BLOB | Unter anderem `numeric` und `bytea` | Grenzwerte, leere Inhalte, Zeitauflösung und Rücklesen mit echtem Treiber prüfen |

Der räumliche Adapter verantwortet Kodierung, Parameter und Registrierung zusammen. Die Entscheidung über `--strokeArcs`, die Toleranz aus dem Modell und die Domänenbindung des Baskets bleiben im gemeinsamen Plan. [GeometryBinary](../../interlis-db/src/main/java/guru/interlis/db/GeometryBinary.java) kann einen gemeinsamen WKB-Kern und eine GeoPackage-Hülle behalten. Die Wahl des Dateiformats erfolgt einmal an der Grenze. Grössenlimits gelten bereits für die SQL-Projektion.

### Beispiel für einen dritten Anbieter

Angenommen, ein neuer JDBC-Anbieter unterstützt transaktionale Datenänderungen, sofortige FKs und XY-Punkte. Er hat keine atomare DDL und keine Kurvenkodierung. Das ist ein Testprofil ohne Festlegung auf ein Produkt.

| Auftrag | Erwartete Entscheidung vor der Ausführung |
|---|---|
| Existierende, verifizierte Punkttabelle exportieren | Zulassen, wenn SRS, Kennungen und Lesesicht gebunden sind |
| Pflichtlink vor seinem Ziel importieren | Zeile bis zum Ziel zurückstellen, falls unterstützt. Eine reservierte Nummer allein erfüllt einen sofortigen FK nicht. |
| Standardprofil mit Kreisbögen anlegen | Fehlende Kurvenunterstützung und ungesicherte DDL melden. Keine automatische Linearisierung. |
| Bestehendes Schema erweitern oder `--doSchemaImport` ausführen | Mangels atomarem DDL-Verfahren vor der ersten Änderung ablehnen |
| Datensatz mit möglicher eingehender Array-Referenz löschen | Nur mit belegter Suche über alle Speicherformen zulassen, auch in nicht ausgewählten Modellen |

Eine Ablehnung nennt Operation, benötigte Fähigkeit, ermittelte Eigenschaft und nach Möglichkeit den Modellpfad. Der Test prüft den unveränderten Bestand. Die Fehlerklassifikation muss zwischen fehlender Fähigkeit, inkonsistentem Schema, fehlerhaften Daten und unterbrochener Verbindung unterscheiden.

## Anleitung für einen neuen Adapter

1. **Profil festlegen.** Anbieterkennung, unterstützte Server- und Treiberstände, Verbindungsparameter, Zieltyp und verfügbare Referenzdistribution festhalten. Existiert kein entsprechendes ili2db-Programm, wird zunächst die Einhaltung des gemeinsamen Speichervertrags ausgewiesen. Ein erfolgreicher Eigen-Roundtrip belegt keine Drop-in-Kompatibilität.
2. **Isolierte Tests aufsetzen.** Pro Server eine Testcontainers-Fixture, pro Fall eine frische Datenbank oder ein getrenntes Schema. Dateisysteme erhalten ein privates temporäres Ziel. Den heutigen [PostgisTestServer](../../interlis-db/src/dbTestSupport/java/guru/interlis/db/PostgisTestServer.java) und [TestDatabase](../../interlis-db/src/dbInteropTest/java/guru/interlis/db/TestDatabase.java) hinter einer gemeinsamen Test-Fabrik verwenden. Vertragsfälle bekommen eine Fabrik und ihre Fähigkeiten. Neue Fallunterscheidungen in jeder Testklasse vermeiden.
3. **Treiber anbinden.** Adapter im Register hinzufügen. JDBC-Treiber in [Gradle](../../interlis-db/build.gradle) als Laufzeitabhängigkeit, bei tatsächlich importierten Treibertypen zusätzlich explizit zur Kompilierung und in [JPMS](../../interlis-db/src/main/java/module-info.java) aufnehmen. Distribution, Lizenzdateien und Treiberauflösung in den installierten Startern prüfen. Ein fehlender optionaler Treiber darf die anderen Ziele nicht blockieren.
4. **Erst lesen.** Sitzung, Namensregeln und Kataloginspektion für ein bekanntes Schema implementieren. Gespeicherte Namen, Zusatzspalten, abweichende Primärschlüsselnamen, einen ungültigen Katalog und fehlende Berechtigungen prüfen. Darauf einen skalaren Export und anschliessend eine Punktgeometrie aufbauen.
5. **Dann schreiben.** Schlüsselerzeugung, DDL beziehungsweise vorhandenes Testschema, Import, Mutationen und Sperren aktivieren. Nach erstem Schreiben gezielt einen Fehler auslösen. Von einer zweiten Verbindung die Unverändertheit von Daten, Metadaten, Statistik und räumlicher Suche prüfen. Auch zwei konkurrierende Aufträge testen.
6. **Profil erweitern.** Geordnete Linkzeilen, Hierarchien, Strukturen, Sammlungen, externe Ziele, Übersetzungen und erweiterte Geometrien jeweils mit positiven und negativen Fällen aktivieren. Jede fehlende Fähigkeit hat einen eigenen Ablehnungstest. Zusätzliche Server bleiben ausserhalb von `check`.
7. **Austausch belegen.** Wenn eine Referenz existiert, beide Richtungen von Anlage, Schreiben und Lesen prüfen. Unveränderte Prozessargumente und den physischen Katalog vergleichen. Unterstützte Kombinationen, Grenzen und offene Abweichungen ins Nutzungsprofil übernehmen.

**Architekturtest vor dem dritten Produkt.** Das hypothetische Profil dienstfrei mit derselben Planungsfunktion durchspielen. Diagnose und leeres Delta bei Ablehnung prüfen. Für SQL und Transaktionsaussagen zählen nur die realen Datenbanktests. Die ersten beiden Adapter müssen dieselben Vertragstests bestehen, bevor ein dritter in den gemeinsamen Pfad aufgenommen wird.

**Wann ist eine Erweiterung lokal geblieben?** Ein zusätzlicher Anbieter für bereits modellierte Fähigkeiten ändert den Adapter, die Registrierung, dessen Anschlussoptionen, Build, Dokumentation und Testdaten. Ein neuer `switch` über alle Anbieter in `DbMapping`, `DbTransfer` oder dem SDK ist ein Hinweis auf eine fehlende fachliche Entscheidung oder Dialektoperation. Dann zuerst den konkreten fehlenden Vertrag mit einem Fall für beide bisherigen Adapter beschreiben.
