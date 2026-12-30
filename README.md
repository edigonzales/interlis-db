# INTERLIS DB

Die CLI erstellt ili2db-kompatible Datenbankschemata für INTERLIS 2.3 und 2.4. Sie importiert und exportiert XTF mit GeoPackage und PostgreSQL/PostGIS. Das [Referenzprofil](docs/usage/database.md#referenzprofil) beschreibt die unterstützten Abbildungen für ili2db 5.5.2.

Für bestehende `java -jar`-Jobs gibt es drei [kompatible Starter für ili2gpkg, ili2pg und ili2duckdb 5.5.2](docs/usage/compatibility.md). Die [geprüften Auftragsfolgen](docs/development/parity-u/README.md) umfassen Anlage, Import, Update, Validierung, Export und Rückwechsel auf GeoPackage und PostGIS. Für DuckDB gelten die [geprüften XY-Jobs](docs/development/parity-v/README.md) und ein [eigenes Inventar mit 112 Optionen](docs/usage/ili2duckdb-5.5.2.md).

Der [Stand der Featureparität und der Plan für die verbleibenden Lücken](docs/development/feature-parity-plan.md) ergänzen den [Nachweis für 120 Referenzoptionen](docs/usage/ili2db-process.md).

## Voraussetzungen

Java 25, für den Build ein JDK 25 und der mitgelieferte Gradle-Wrapper. Unter Windows verwende `gradlew.bat` und `interlis-db.bat`. Das GeoPackage-Beispiel benötigt keinen Datenbankserver.

## Eine XTF-Datei über GeoPackage austauschen

Führe die Befehle in einer Shell im Repository aus. Das Beispiel legt ein neues temporäres Verzeichnis an.

```sh
./gradlew --include-build ../interlis-transfer --include-build ../interlis-validator :interlis-db:installDist
cli=interlis-db/build/install/interlis-db/bin/interlis-db
data=interlis-db/src/dbTestSupport/resources
work=$(mktemp -d)
"$cli" schemaimport --gpkg "$work/demo.gpkg" --model BaseMapping24 "$data/BaseMapping24.ili"
"$cli" import --gpkg "$work/demo.gpkg" --model BaseMapping24 "$data/BaseMapping24.xtf"
"$cli" export --gpkg "$work/demo.gpkg" --model BaseMapping24 "$work/export.xtf"
```

Die Datei `$work/export.xtf` enthält das Modell `BaseMapping24` und einen Basket des Topics `Data`. Ohne zusätzliche Identitätsspalten erzeugt der Export neue IDs.

## Dokumentation

[Übersicht](docs/README.md) · [CLI und Optionen](docs/usage/database.md) · [Architektur](docs/architecture.md) · [Datenbanktests](docs/development/testing.md)
