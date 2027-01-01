# INTERLIS DB

Die CLI erstellt ili2db-kompatible Datenbankschemata für INTERLIS 2.3 und 2.4. Sie importiert und exportiert XTF mit GeoPackage und PostgreSQL/PostGIS. Das [Referenzprofil](docs/usage/database.md#referenzprofil) beschreibt die unterstützten Abbildungen für ili2db 5.5.2.

Ab **CLI 2** gibt es einen Starter `interlis-db`. Bestehende ili2db-Datenbanken und
unterstützte INI-Profile bleiben verwendbar. Skripte müssen einmalig umgestellt werden.
Die [Migrationstabelle](docs/development/cli-migration.csv) ordnet den bisherigen Optionen
ihre neuen Namen und Wirkungen zu. [Beispiele und Prozessvertrag](docs/architecture/cli.md)
beschreiben insbesondere die Vorgaben für IDs, Validierung und Rundung.
Das ZIP enthält die JDBC-Treiber für GeoPackage, PostgreSQL/PostGIS, DuckDB und
[FileGDB](docs/development/filegdb.md). DuckDB benötigt zusätzlich Spatial.

## Voraussetzungen

Java 25, für den Build ein JDK 25 und der mitgelieferte Gradle-Wrapper. Unter Windows verwende `gradlew.bat` und `interlis-db.bat`. Das GeoPackage-Beispiel benötigt keinen Datenbankserver.

## Eine XTF-Datei über GeoPackage austauschen

Führe die Befehle in einer Shell im Repository aus. Das Beispiel legt ein neues temporäres Verzeichnis an.

```sh
./gradlew :interlis-db:installDist
cli=interlis-db/build/install/interlis-db/bin/interlis-db
data=interlis-db/src/dbTestSupport/resources
work=$(mktemp -d)
"$cli" schemaimport --schema-mode create --mapping none --sql-nullability nullable --default-epsg 2056 --backend gpkg --db-file "$work/demo.gpkg" --model BaseMapping24 "$data/BaseMapping24.ili"
"$cli" import --backend gpkg --db-file "$work/demo.gpkg" --model BaseMapping24 "$data/BaseMapping24.xtf"
"$cli" export --backend gpkg --db-file "$work/demo.gpkg" --model BaseMapping24 --output "$work/export.xtf"
```

Die Datei `$work/export.xtf` enthält das Modell `BaseMapping24` und einen Basket des Topics `Data`. Ohne zusätzliche Identitätsspalten erzeugt der Export neue IDs.

`interlis-db help import` zeigt die Optionen pro Befehl. `interlis-db version --json`
nennt die Produktversion, CLI- und JSON-Version und die verfügbaren Anbieter.
Für PostgreSQL kommt das Passwort aus `INTERLIS_DB_PASSWORD` oder der über
`--db-params` gewählten lokalen Datei. Eine Validator-Konfiguration wird mit
`--config` angegeben. Das Auftragsprofil für die DB bleibt getrennt unter `--job-profile`.

## Dokumentation

[Übersicht](docs/README.md) · [CLI und Optionen](docs/usage/database.md) · [Architektur](docs/architecture.md) · [Datenbanktests](docs/development/testing.md)
