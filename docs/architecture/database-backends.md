# Ein weiteres Datenbanksystem anbinden

[Zielarchitektur](../architecture.md) · [Relationaler Plan](relational-plan.md) · [Refactoring-Plan](../development/refactoring-plan.md)

**Ziel für den dritten Anbieter.** Ein weiterer JDBC-Adapter soll durch seine Implementierung, einen Registereintrag, die Anschlussparameter, Treiberpaketierung und Vertragstests hinzukommen. Für eine bereits unterstützte Abbildung bleiben Modellregeln, Transfer-SDK, Referenzauflösung, Update-Algorithmus und die anderen Adapter unverändert. Wo ein Anbieter eine bisher unbekannte Speicherform erfordert, wird diese als eigene Erweiterung des gemeinsamen Vertrags geprüft.

## Stand nach Etappe F

Die CLI wählt über [BackendRegistry](../../interlis-db/src/main/java/guru/interlis/db/BackendRegistry.java) ein Ziel für `gpkg`, `postgis` oder `duckdb`. Doppelte und unbekannte Schlüssel werden abgewiesen. Das Passwort wird erst beim Öffnen übergeben. Die Parameter für URL und Benutzer erscheinen nicht in der Textdarstellung der Verbindungsoptionen.

[BackendProfile](../../interlis-db/src/main/java/guru/interlis/db/BackendProfile.java) enthält die für die Planung benötigten Namensregeln, Array-Abbildung, Prüfmöglichkeiten, Geometrietypen, Dimensionen, Indexunterstützung und freigegebenen Operationen. Die Auswahl des Profils bleibt ausserhalb von `DbMapping`, `SchemaPlan`, `DbDatasetWrite` und `DbTransfer`. Das Profil begrenzt die Ausführung. Die konkrete Sitzung prüft zusätzlich die vorhandenen Tabellen, Erweiterungen und Raumbezüge.

Die erste Trennung verläuft zwischen drei Fragen.

| Frage | Zuständig | Beispiel |
|---|---|---|
| Was soll gespeichert werden? | Modell und Mappingregeln | LIST mit geordneter Folge externer Referenzen |
| Welche Darstellung gehört zum Austauschprofil? | Versioniertes Layout und ausgewählte Optionen | Hilfstabelle, explizit gewählte ARRAY-Abbildung oder externe Referenz als Text |
| Wie wird diese Darstellung auf diesem Ziel realisiert? | Backend | JSON-Text mit `json_each` oder typisiertes SQL-Array mit `unnest`, gebundene Parameter, Katalogtyp und Rücklesen |

Ein Backend darf eine angeforderte ARRAY-Abbildung nur dann als JSON speichern, wenn das festgelegte physische Profil genau diese Darstellung vorsieht. Bei existierenden Datenbanken gilt die verifizierte vorhandene Form.

## Schnittstellen und Eigentum

Die produktiven Implementierungen [GeoPackageBackend](../../interlis-db/src/main/java/guru/interlis/db/GeoPackageBackend.java) und [PostgisBackend](../../interlis-db/src/main/java/guru/interlis/db/PostgisBackend.java) implementieren [BackendProvider](../../interlis-db/src/main/java/guru/interlis/db/BackendProvider.java). Die Schnittstellen bleiben intern im bestehenden JPMS-Modul.

| Einstieg | Verantwortung |
|---|---|
| `BackendRegistry.Target` | Prüft die Operation vor dem Öffnen und die Abbildung vor der Neuanlage. |
| [Database](../../interlis-db/src/main/java/guru/interlis/db/Database.java) | Besitzt Verbindung, Transaktion, vorbereitete Schlüsselabfrage und die für die Sitzung gebundenen Dienste. |
| [CatalogReader](../../interlis-db/src/main/java/guru/interlis/db/CatalogReader.java) und `CatalogFacts` | Prüfen gemeinsame JDBC-Metadaten, konkrete SQL-Typen, Pflichtspalten und FK-Prüfzeitpunkte. |
| [SqlDialect](../../interlis-db/src/main/java/guru/interlis/db/SqlDialect.java) und `IdentifierRules` | Liefern Projektionen, Array-Zugriffe, Cursorverhalten, Zeilenbegrenzung und Namensvergleich. |
| [JdbcValues](../../interlis-db/src/main/java/guru/interlis/db/JdbcValues.java) und [GeometryStorage](../../interlis-db/src/main/java/guru/interlis/db/GeometryStorage.java) | Binden und lesen Werte. Für `BaseMapping24.Data.Place.Geometry` bindet GeoPackage einen Binärparameter und PostGIS WKB sowie die geprüfte SRID. |
| [SchemaDialect](../../interlis-db/src/main/java/guru/interlis/db/SchemaDialect.java), `GeoPackageSchema` und `PostgisSchema` | Liefern DDL, Initialisierung, Veröffentlichung, Registrierung und Indexaufbau. `SchemaSql` koordiniert die gemeinsamen Schritte. |
| `BackendProvider.displayName`, `existingDatabase` und `defaultFileSchema` | Bestimmen bei Dateizielen die Bezeichnung, die Prüfung eines vorhandenen Datenbestands und die Schemaauswahl. GeoPackage hat keine Schemaauswahl, DuckDB verwendet standardmässig `main`. |
| `BackendProvider.allocator` und `lock` | Liefern die Schlüsselabfrage und setzen Sperren. Die Liste der zu sperrenden Tabellen wird nur bei Bedarf aufgelöst. |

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

Das sind Verantwortlichkeiten. Nur tatsächlich unterschiedliche Implementierungen brauchen ein Interface. Eine gemeinsame SQL-Operation wie das Prüfen eines eingehenden Verweises bleibt einmal implementiert. Ein Ausdruck wie `LIMIT 1` in [DbDatasetWrite](../../interlis-db/src/main/java/guru/interlis/db/DbDatasetWrite.java) muss auch dann durch den Dialekt gehen, wenn beide bisherigen Systeme ihn verstehen. Bei grösseren Unterschieden bietet der Adapter eine vollständige spezialisierte Abfrage mit demselben Resultatvertrag an.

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

### DuckDB als eingeschränktes drittes Profil

[DuckDbProfileTest](../../interlis-db/src/test/java/guru/interlis/db/DuckDbProfileTest.java) prüft die gemeinsame Planung gegen eine lokale DuckDB im Speicher. Die Fixture besitzt einen technischen Schlüssel, eine EPSG-Spalte und einen XY-Punkt als WKB. Der Test prüft beide Koordinaten. Die räumliche Erweiterung wird dafür nicht benötigt. Die Einschränkungen bezeichnen die hier belegten Adapterfähigkeiten. Sie sind keine Aussage über die allgemeinen Fähigkeiten von DuckDB.

Der [DuckDB-Adapter](../../interlis-db/src/main/java/guru/interlis/db/DuckDbBackend.java) verwendet dieselbe JDBC-Version 1.5.2.1 wie ili2duckdb 5.5.2. Im Gegenversuch konnte die Referenz eine mit 2.0.1 erzeugte Datei nicht öffnen. Nur das DuckDB-ZIP enthält diesen Treiber. Beim Öffnen deaktiviert der Adapter implizite Installationen, prüft `duckdb_extensions()` und installiert fehlendes Spatial mit `INSTALL spatial FROM core`. DuckDB bestimmt Plattform und Version. `--offline` verbietet diesen Download. Fehler beim Laden einer vorhandenen Erweiterung führen zum Abbruch.

| Bereich | Getesteter Vertrag und Grenzen |
|---|---|
| Bindung | `--dbfile`, `--dbschema survey`, Schemaerzeugung mit `--strokeArcs`. SQL-Namen sind unabhängig von der Grossschreibung, JDBC-Katalogmuster benötigen die gespeicherte Schreibweise. |
| Spalten | BIGINT-Schlüssel aus der gemeinsamen Sequenz, VARCHAR, INTEGER, GEOMETRY. Punkte, lineare Linien, Polygone und ihre Mehrfachgeometrien über WKB in XY. EPSG, Typ und Dimension aus COLUMN_PROP. R-Tree über `--createGeomIdx`. Z und SQL-Arrays bleiben ausgeschlossen. |
| Anlage | Neue Datei im privaten Unterordner, Publikation durch Hardlink erst nach Commit und Schliessen. In bestehenden Dateien nutzt die Installation eines weiteren Schemas die laufende Transaktion. Ein belegtes Zielschema ohne ili2db-Layout wird abgewiesen. Für den kompatiblen Starter ergänzt `SchemaDelta` zusätzliche Modelle im bestehenden Layout. Der DuckDB-Katalog prüft die Sequenz separat über `duckdb_sequences()`, weil die JDBC-Tabellenliste keine Sequenzen enthält. |
| Lesen | Read-only-Verbindung, Export und Validierung. Bei widersprüchlichen Geometriedaten bleibt die bestehende Ausgabedatei erhalten. |
| Schreiben | Import, Update, Replace und Delete mit Basket und TID im Speichertest. Ein später Fehler lässt Nutzdaten, Metadaten und Importstatistik unverändert. Sequenzlücken sind zulässig. |
| Konkurrenz | Eine Schreibsitzung je kanonischem Dateipfad im Prozess. Weitere Schreibaufträge scheitern, solange diese offen ist. Prozessübergreifend gilt die DuckDB-Dateisperre. Keine Zusage für Hardlink-Aliase oder fremde JDBC-Verbindungen im selben Prozess. |
| Referenz | [Prozesstest](../../interlis-db/src/dbInteropTest/java/guru/interlis/db/DuckDbDistributionInteropTest.java) mit eigener und originaler Anlage, beiden Importeuren und beiden Exporteuren für [die Modelle aus Etappe N](../development/parity-n/README.md). [Ergänzende Prüfungen in V](../development/parity-v/README.md) für Schemaergänzung, Namen, Verknüpfungen, mehrere CRS und Betriebsaufträge. [Speichertest](../../interlis-db/src/dbTest/java/guru/interlis/db/DuckDbStorageTest.java) für Transaktionen und Mutationen. Kein Übertrag dieser Aussage auf alle Modelle oder die vollständige Optionsliste. |

## Anleitung für einen neuen Adapter

1. **Profil festlegen.** Anbieterkennung, unterstützte Server- und Treiberstände, Verbindungsparameter, Zieltyp und verfügbare Referenzdistribution festhalten. Existiert kein entsprechendes ili2db-Programm, wird zunächst die Einhaltung des gemeinsamen Speichervertrags ausgewiesen. Ein erfolgreicher Eigen-Roundtrip belegt keine Drop-in-Kompatibilität.
2. **Isolierte Tests aufsetzen.** Pro Server eine Testcontainers-Fixture, pro Fall eine frische Datenbank oder ein getrenntes Schema. Dateisysteme erhalten ein privates temporäres Ziel. Die gemeinsame [BackendTestFactory](../../interlis-db/src/dbTestSupport/java/guru/interlis/db/BackendTestFactory.java) mit [PostgisTestServer](../../interlis-db/src/dbTestSupport/java/guru/interlis/db/PostgisTestServer.java) und [TestDatabase](../../interlis-db/src/dbTestSupport/java/guru/interlis/db/TestDatabase.java) verwenden. Vertragsfälle bekommen eine Fabrik und ihre Fähigkeiten. Neue Fallunterscheidungen in jeder Testklasse vermeiden.
3. **Treiber anbinden.** Adapter im Register hinzufügen. JDBC-Treiber in [Gradle](../../interlis-db/build.gradle) als Laufzeitabhängigkeit, bei tatsächlich importierten Treibertypen zusätzlich explizit zur Kompilierung und in [JPMS](../../interlis-db/src/main/java/module-info.java) aufnehmen. Distribution, Lizenzdateien und Treiberauflösung in den installierten Startern prüfen. Ein fehlender optionaler Treiber darf die anderen Ziele nicht blockieren.
4. **Erst lesen.** Sitzung, Namensregeln und Kataloginspektion für ein bekanntes Schema implementieren. Gespeicherte Namen, Zusatzspalten, abweichende Primärschlüsselnamen, einen ungültigen Katalog und fehlende Berechtigungen prüfen. Darauf einen skalaren Export und anschliessend eine Punktgeometrie aufbauen.
5. **Dann schreiben.** Schlüsselerzeugung, DDL beziehungsweise vorhandenes Testschema, Import, Mutationen und Sperren aktivieren. Nach erstem Schreiben gezielt einen Fehler auslösen. Von einer zweiten Verbindung die Unverändertheit von Daten, Metadaten, Statistik und räumlicher Suche prüfen. Auch zwei konkurrierende Aufträge testen.
6. **Profil erweitern.** Geordnete Linkzeilen, Hierarchien, Strukturen, Sammlungen, externe Ziele, Übersetzungen und erweiterte Geometrien jeweils mit positiven und negativen Fällen aktivieren. Jede fehlende Fähigkeit hat einen eigenen Ablehnungstest. Zusätzliche Server bleiben ausserhalb von `check`.
7. **Austausch belegen.** Wenn eine Referenz existiert, beide Richtungen von Anlage, Schreiben und Lesen prüfen. Unveränderte Prozessargumente und den physischen Katalog vergleichen. Unterstützte Kombinationen, Grenzen und offene Abweichungen ins Nutzungsprofil übernehmen.

**Architekturtest vor dem dritten Produkt.** Das DuckDB-Profil dienstfrei mit derselben Planungsfunktion durchspielen. Diagnose und leeres Delta bei Ablehnung prüfen. Für SQL und Transaktionsaussagen zählen nur die realen Datenbanktests. Die ersten beiden Adapter müssen dieselben Vertragstests bestehen, bevor ein dritter in den gemeinsamen Pfad aufgenommen wird.

**Wann ist eine Erweiterung lokal geblieben?** Ein zusätzlicher Anbieter für bereits modellierte Fähigkeiten ändert den Adapter, die Registrierung, dessen Anschlussoptionen, Build, Dokumentation und Testdaten. Ein neuer `switch` über alle Anbieter in `DbMapping`, `DbTransfer` oder dem SDK ist ein Hinweis auf eine fehlende fachliche Entscheidung oder Dialektoperation. Dann zuerst den konkreten fehlenden Vertrag mit einem Fall für beide bisherigen Adapter beschreiben.
