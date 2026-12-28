# INTERLIS DB – Dokumentation

- [Schemaerzeugung, Import, Export und Optionen](usage/database.md)
- [Unterstütztes ili2db-Profil](usage/database.md#referenzprofil)
- [Architektur](architecture.md)
- [Tests](development/testing.md)

## Build und Veröffentlichung

`./gradlew check` führt die JVM-Tests ohne Datenbankserver aus.
Die [Compiler-Bibliotheken](https://github.com/edigonzales/interlis-compiler) werden über `interlisVersion` gewählt. Die [Transferbibliotheken](https://github.com/edigonzales/interlis-transfer) haben ihre eigene `transferVersion`.
Die Versionen stehen in `gradle.properties`. Die CI veröffentlicht nach erfolgreichen Tests auf `main` Maven-Snapshots unter [SOGEO](https://jars.sogeo.services/snapshots/).
Für lokale Änderungen kannst du dem Wrapper `--include-build ../interlis-compiler` und `--include-build ../interlis-transfer` mitgeben.

Die Historie stammt aus dem [geprüften Merge](https://github.com/edigonzales/interlis-compiler/commit/49cfd24717ed7c7fac3737b10671382bb1d8173d). Die ursprünglichen Commit-IDs bleiben dort erhalten.
