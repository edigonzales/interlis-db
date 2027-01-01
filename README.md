# INTERLIS DB

Die CLI erstellt ili2db-kompatible Datenbankschemata für INTERLIS 2.3 und 2.4. Sie importiert und exportiert XTF mit GeoPackage und PostgreSQL/PostGIS. Das [Referenzprofil](docs/usage/database.md#referenzprofil) beschreibt die unterstützten Abbildungen für ili2db 5.5.2.

**CLI 3** verwendet vier separate ZIPs mit je einem Programm. Wähle
`interlis-db-gpkg`, `interlis-db-postgis`, `interlis-db-duckdb` oder `interlis-db-filegdb`.
Beim Wechsel von CLI 2 den Starter ersetzen und `--backend` samt Wert entfernen. Bestehende ili2db-Datenbanken und
unterstützte INI-Profile bleiben verwendbar. Skripte müssen einmalig umgestellt werden.
Die [Migrationstabelle](docs/development/cli-migration.csv) ordnet den bisherigen Optionen
ihre neuen Namen und Wirkungen zu. [Beispiele und Prozessvertrag](docs/architecture/cli.md)
beschreiben insbesondere die Vorgaben für IDs, Validierung und Rundung.
Die ZIPs enthalten jeweils den passenden JDBC-Treiber für GeoPackage, PostgreSQL/PostGIS, DuckDB und
[FileGDB](docs/development/filegdb.md). DuckDB installiert Spatial beim ersten Datenbankzugriff automatisch. Mit `--offline` muss die passende Erweiterung bereits lokal vorhanden sein.

## Maven-Snapshots

Nach erfolgreichen Unit-Tests und allen vier Datenbankjobs publiziert die CI auf `main` gemeinsam
in [Maven](https://jars.sogeo.services/snapshots/guru/interlis/). Für den Download der CLI
verwende die Gruppe `guru.interlis`, den Programmnamen als Artefakt-ID, Typ `zip` und
Klassifikator `bin`. Das gemeinsame `interlis-db`-JAR und das Quellen-JAR bleiben separat.

Der Push-Lauf bewahrt die geprüften ZIPs sieben Tage und das Manifest `snapshot-manifest`
bis zu 90 Tage auf. Die tatsächliche Verfügbarkeit der zeitgestempelten Maven-Dateien hängt
von der Bereinigung des Maven-Servers ab. Ein abgebrochener Upload kann einzelne Artefakte
hinterlassen. Nur das nach der Downloadprüfung ausgestellte Manifest belegt einen vollständigen Satz.

## Voraussetzungen

Java 25, für den Build ein JDK 25 und der mitgelieferte Gradle-Wrapper. Unter Windows verwende `gradlew.bat` und z. B. `interlis-db-gpkg.bat`. Das GeoPackage-Beispiel benötigt keinen Datenbankserver.

## Eine XTF-Datei über GeoPackage austauschen

Führe die Befehle in einer Shell im Repository aus. Das Beispiel legt ein neues temporäres Verzeichnis an.

```sh
./gradlew :interlis-db:testInstall
cli=interlis-db/build/test-install/gpkg/bin/interlis-db-gpkg
data=interlis-db/src/dbTestSupport/resources
work=$(mktemp -d)
"$cli" schemaimport --schema-mode create --mapping none --sql-nullability nullable --default-epsg 2056 --db-file "$work/demo.gpkg" --model BaseMapping24 "$data/BaseMapping24.ili"
"$cli" import --db-file "$work/demo.gpkg" --model BaseMapping24 "$data/BaseMapping24.xtf"
"$cli" export --db-file "$work/demo.gpkg" --model BaseMapping24 --output "$work/export.xtf"
```

Die Datei `$work/export.xtf` enthält das Modell `BaseMapping24` und einen Basket des Topics `Data`. Ohne zusätzliche Identitätsspalten erzeugt der Export neue IDs.

`interlis-db-gpkg help import` zeigt die Optionen pro Befehl. `interlis-db-gpkg version --json`
nennt die Produktversion, CLI- und JSON-Version und die verfügbaren Anbieter.
Für PostgreSQL kommt das Passwort aus `INTERLIS_DB_PASSWORD` oder der über
`--db-params` gewählten lokalen Datei. Eine Validator-Konfiguration wird mit
`--config` angegeben. Das Auftragsprofil für die DB bleibt getrennt unter `--job-profile`.

## Dokumentation

[Übersicht](docs/README.md) · [CLI und Optionen](docs/usage/database.md) · [Architektur](docs/architecture.md) · [Datenbanktests](docs/development/testing.md)
