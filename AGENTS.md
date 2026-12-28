# Arbeitsregeln für interlis-db

- Prüfe Branch, Index und Arbeitsbaum. Erhalte fremde Änderungen. Lies [Architektur](docs/architecture.md) und [Tests](docs/development/testing.md).
- Nutze den Gradle-Wrapper mit Java 25. Pflege JPMS, Gradle, englische APIs, Javadoc, Tests und öffentliche Verträge zusammen. Versioniere inkompatible Änderungen.
- Unterstütze INTERLIS 2.3 und 2.4. Reader und Writer sind Codecs. Modellvalidierung bleibt im Validator. Erhalte Reihenfolge, Revisionen, Herkunft, Abbruch und Ressourcenlimits.
- Wähle gezielte JUnit-Tests und echte ILI- und Transferfixtures. Erhalte fachliche Assertions und Lizenzangaben.
- Veröffentliche nur auf konkreten Auftrag als Maven-Snapshots über die CI auf main. Keine Releases oder Versionstags.

### Datenbanktests in `interlis-db`

- Prüfe SQL-Details, Fehlerfälle und Rollback in `dbTest` gegen echte
  Datenbanken. Der Push-Workflow führt die Suite auf GeoPackage und PostGIS aus.
- Prüfe den Katalog und den tatsächlichen Werkzeugwechsel mit der gepinnten
  ili2db-Referenz in `dbInteropTest`. Führe bei Mapping-Änderungen die
  betroffenen Mischfälle aus und erweitere die Fixture eines vorhandenen
  Mischlaufs, wenn er dasselbe Profil abdeckt. Führe die ganze Suite für
  DB-Freigaben und beim Wechsel der Referenzversion aus.
- Benenne Tests und Fixtures nach dem fachlichen Verhalten. Prüfe konkrete
  SQL- und XTF-Werte und formuliere Abweichungen so, dass der betroffene Fall
  im JUnit-Bericht erkennbar ist.

Befehle, Testselektion und Container-Isolation stehen in der
[Testanleitung für Datenbanktests](docs/development/testing.md#aufbau-der-datenbanktests).
