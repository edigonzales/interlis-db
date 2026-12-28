# Arbeitsregeln für interlis-db

- Prüfe Branch, Index und Arbeitsbaum. Erhalte fremde Änderungen. Lies [Architektur](docs/architecture.md) und [Datenbankprofil](docs/usage/database.md).
- Unterstütze INTERLIS 2.3 und 2.4, GeoPackage und PostgreSQL/PostGIS. Nutze Compiler und Transfer-SDK für Modellsemantik und XTF. JDBC und SQL-Abbildung bleiben im DB-Modul.
- Erhalte IDs, Basketbezüge, Reihenfolge und Transaktionsgrenzen. Prüfe Fehler und Rollback gegen echte isolierte Datenbanken. Der normale JVM-Check bleibt dienstfrei.
- Nutze [check-db](.agents/skills/check-db/SKILL.md) für Änderungen an Mapping, Schema, Import oder Export. Testcontainers isoliert die Datenbankserver. Prüfe betroffene Mischfälle mit ili2db und die vollständige Suite bei DB-Freigaben und Wechsel der Referenzversion.
- Verwende den Gradle-Wrapper mit JDK 25, gezielte JUnit-Tests und echte ILI- und XTF-Fixtures. Erhalte fachliche Assertions und Lizenzangaben.
- Halte Produktionscode und API-Namen englisch. Pflege Javadoc, JPMS, Gradle, Tests, Dokumentation und Verbraucher zusammen. Versioniere inkompatible Vertragsänderungen.
- Veröffentliche nur auf konkreten Auftrag als Maven-Snapshots über die CI auf `main`. Keine Releases oder Versionstags.
