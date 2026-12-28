# INTERLIS DB

Das Java-25-Kommando bildet INTERLIS 2.3 und 2.4 auf GeoPackage und PostgreSQL/PostGIS ab.
Die [Anleitung](docs/usage/database.md) beschreibt Schemaerzeugung, Import, Export und das Kompatibilitätsprofil für ili2db 5.5.2.

```sh
./gradlew check :interlis-db:installDist
interlis-db/build/install/interlis-db/bin/interlis-db --help
```

Für [Datenbanktests](docs/development/testing.md) benötigst du Docker.
`./gradlew :interlis-db:dbTest` prüft beide Backends.
`./gradlew :interlis-db:dbInteropTest` prüft den Austausch mit ili2pg und ili2gpkg.

## Build und Veröffentlichung

Die [Compiler-Bibliotheken](https://github.com/edigonzales/interlis-compiler) werden über `interlisVersion` gewählt. Die [Transferbibliotheken](https://github.com/edigonzales/interlis-transfer) haben ihre eigene `transferVersion`.
Die Versionen stehen in `gradle.properties`. Die CI veröffentlicht nach erfolgreichen Tests auf `main` Maven-Snapshots unter [SOGEO](https://jars.sogeo.services/snapshots/).
Für lokale Änderungen kannst du dem Wrapper `--include-build ../interlis-compiler` und `--include-build ../interlis-transfer` mitgeben.

Die Historie stammt aus dem [geprüften Merge](https://github.com/edigonzales/interlis-compiler/commit/49cfd24717ed7c7fac3737b10671382bb1d8173d). Die ursprünglichen Commit-IDs bleiben dort erhalten.
