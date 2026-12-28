---
name: check-db
description: Prüft Änderungen an INTERLIS-DB-Mappings, Schemaimport, XTF-Austausch und Rollback mit GeoPackage, PostGIS und der ili2db-Referenz.
---

Lies das [Referenzprofil](../../../docs/usage/database.md#referenzprofil) und den betroffenen Abschnitt der [Datenbanktests](../../../docs/development/testing.md). Verfolge ein konkretes Attribut oder eine Rolle aus dem Modell bis zur SQL-Spalte und beim Export zurück zum XTF-Wert.

- Für reine Abbildungsregeln genügt ein passender JUnit-Test in `interlis-db/src/test`. Für SQL, Migration und Transaktionen nutze `dbTest` mit Docker und den isolierten Testdatenbanken. Prüfe betroffene Backends und Sprachversionen. Vergleiche bei einem späten Fehler den bisherigen Datenbestand oder die bestehende Ausgabedatei.
- Bei Mapping-Änderungen prüfe die betroffenen Mischfälle in `dbInteropTest`. Vergleiche den Katalog und wechsle das Werkzeug zwischen Schreiben und Lesen. Erweitere eine bestehende Fixture, wenn der Fall zum Profil passt. Der erste Lauf lädt ili2gpkg und ili2pg in der in `interlis-db/build.gradle` festgelegten Version.
- Prüfe bei Freigaben und Wechsel der Referenzversion die vollständige Interoperabilität. Vermerke ausgelassene oder abgebrochene Fälle. Trenne Fehler beim Containerstart von fachlichen Abweichungen.

Für das Basismapping eignen sich diese Aufrufe.

```sh
./gradlew :interlis-db:dbTest --tests '*BaseMappingStorageTest.storesBaseMappingsAndRejectsDamagedAttribute'
./gradlew :interlis-db:dbInteropTest --tests '*BaseMappingInteropTest'
```
