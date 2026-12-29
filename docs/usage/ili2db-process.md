# Optionsnachweis für die Starter 5.5.2

Die 120 Namen und ihre Parameter stammen aus dem [Parserinventar](ili2db-5.5.2.md).
Die Spalten gelten ausschliesslich für die [Kompatibilitätsprofile](compatibility.md).
Ein Eintrag belegt mindestens einen Fall im angegebenen Profil. Der [Korpus](../development/parity-f/README.md) zeigt auch Gegenbeispiele.

* **Parser** bezeichnet die exakte Schreibweise im [Starter](../../interlis-db/src/main/java/guru/interlis/db/Ili2dbCli.java) und in der [Zuordnung](../../interlis-db/src/main/java/guru/interlis/db/Ili2dbSchemaOptions.java). Bei „fehlt“ endet der Aufruf mit Fehler.
* **Wirkung** bezeichnet die Auflösung in einen Auftrag. „Code“ kennzeichnet eine implementierte Zuordnung ohne gesonderten Test der Option. „Test“ bezeichnet eine gezielte Assertion oder eine im Ablauf geprüfte Wirkung.
* **SQL/XTF** bezeichnet einen geprüften Endzustand bei Verwendung der Option. Ein Leseergebnis belegt keine identischen DDL-Details, Batchgrössen oder Laufzeiten. Ein Strich steht für reine Prozessausgabe.
* **Prozess** verlinkt einen Aufruf beider Installationen. „Offen“ bedeutet fehlenden Vergleich für die Schreibweise im Starter. Der native Befehl kann die Funktion bereits haben. Wiederholungen, alle booleschen Varianten und Kombinationen sind nicht durchgehend belegt.

| Option | Parser | Wirkung | SQL/XTF | Prozess |
|---|---|---|---|---|
| `--schemaimport` | ja | Test | belegt | [Austausch][proc] |
| `--import` | ja | Test | belegt | [Austausch][proc] |
| `--update` | ja | Test | [Test][mutation] | [Austausch][mutation] |
| `--replace` | ja | Test | [Test][mutation] | [Austausch][mutation] |
| `--delete` | ja | Test | [Test][mutation] | [Austausch][mutation] |
| `--export` | ja | Test | belegt | [Austausch][proc] |
| `--validate` | ja | Test | belegt | [Austausch][proc] |
| `--exportMetaConfig` | fehlt | offen | offen | offen |
| `--export3` | fehlt | offen | offen | offen |
| `--doSchemaImport` | ja | Test | [Test][mutation] | [Austausch][mutation] |
| `--ver4-noSchemaImport` | fehlt | offen | offen | offen |
| `--deleteData` | ja | Test | [Test][mutation] | [Austausch][mutation] |
| `--gui` | fehlt | offen | offen | offen |
| `--help` | ja | Test | – | [Austausch][proc] |
| `--version` | ja | Test | – | [Austausch][proc] |
| `--dbfile` | ja | Test | belegt | [Austausch][proc] |
| `--gpkgMultiGeomPerTable` | ja | [Test][unit] | offen | offen |
| `--dbhost` | ja | Test | belegt | [Austausch][proc] |
| `--dbport` | ja | Test | belegt | [Austausch][proc] |
| `--dbdatabase` | ja | Test | belegt | [Austausch][proc] |
| `--dbusr` | ja | Test | belegt | [Austausch][proc] |
| `--dbpwd` | ja | Test | belegt | [Austausch][proc] |
| `--dbschema` | ja | Test | belegt | [Austausch][proc] |
| `--oneGeomPerTable` | ja | Code | offen | offen |
| `--setupPgExt` | fehlt | offen | offen | offen |
| `--dbparams` | fehlt | offen | offen | offen |
| `--modeldir` | ja | Test | belegt | [Austausch][proc] |
| `--models` | ja | Test | belegt | [Austausch][proc] |
| `--dataset` | ja | Test | belegt | [Austausch][proc] |
| `--baskets` | ja | Test | belegt | [Austausch][proc] |
| `--topics` | ja | Test | [Test][mutation] | [Austausch][mutation] |
| `--exportModels` | ja | Code | offen | offen |
| `--exportCrsModels` | fehlt | offen | offen | offen |
| `--translation` | fehlt | offen | offen | offen |
| `--ver3-translation` | fehlt | offen | offen | offen |
| `--ver4-translation` | fehlt | offen | offen | offen |
| `--ILIGML20` | fehlt | offen | offen | offen |
| `--attachmentsPath` | fehlt | offen | offen | offen |
| `--proxy` | fehlt | offen | offen | offen |
| `--proxyPort` | fehlt | offen | offen | offen |
| `--createBasketCol` | ja | Test | belegt | [Austausch][proc] |
| `--createTidCol` | ja | Test | belegt | [Austausch][proc] |
| `--importTid` | ja | Test | belegt | [Austausch][proc] |
| `--importBid` | ja | Test | belegt | [Austausch][proc] |
| `--exportTid` | ja | Test | belegt | [Austausch][proc] |
| `--createDatasetCol` | ja | [Test][unit] | offen | offen |
| `--createStdCols` | ja | Code | offen | offen |
| `--createImportTabs` | ja | Test | belegt | [Austausch][proc] |
| `--t_id_Name` | ja | Test | belegt | [Schema][physical] |
| `--idSeqMin` | fehlt | offen | offen | offen |
| `--idSeqMax` | fehlt | offen | offen | offen |
| `--noSmartMapping` | ja | Test | belegt | [Korpus][corpus] |
| `--smart1Inheritance` | ja | Test | belegt | [Schema][physical] |
| `--smart2Inheritance` | ja | Test | belegt | [Schema][physical] |
| `--coalesceCatalogueRef` | ja | Code | offen | offen |
| `--coalesceMultiSurface` | ja | [Test][unit] | offen | offen |
| `--coalesceMultiLine` | ja | Code | offen | offen |
| `--coalesceMultiPoint` | ja | Test | belegt | [Schema][physical] |
| `--coalesceArray` | ja | Test | belegt | [Schema][physical] |
| `--coalesceJson` | ja | Code | offen | offen |
| `--expandStruct` | ja | Code | offen | offen |
| `--expandMultilingual` | ja | Code | offen | offen |
| `--expandLocalised` | ja | Code | offen | offen |
| `--disableNameOptimization` | fehlt | offen | offen | offen |
| `--nameByTopic` | ja | Test | belegt | [Schema][physical] |
| `--nameLang` | fehlt | offen | offen | offen |
| `--maxNameLength` | fehlt | offen | offen | offen |
| `--sqlEnableNull` | ja | Test | belegt | [Korpus][corpus] |
| `--sqlColsAsText` | ja | Code | offen | offen |
| `--sqlExtRefCols` | ja | Code | offen | offen |
| `--createFk` | ja | Test | belegt | [Schema][physical] |
| `--createFkIdx` | ja | Test | belegt | [Schema][physical] |
| `--createGeomIdx` | ja | Code | offen | offen |
| `--createTypeDiscriminator` | ja | Test | belegt | [Schema][physical] |
| `--createTypeConstraint` | ja | Test | belegt | [Schema][physical] |
| `--createUnique` | ja | Code | offen | offen |
| `--createNumChecks` | ja | Code | offen | offen |
| `--createTextChecks` | ja | Code | offen | offen |
| `--createDateTimeChecks` | ja | Code | offen | offen |
| `--createMandatoryChecks` | ja | Code | offen | offen |
| `--createMetaInfo` | ja | [Test][unit] | offen | offen |
| `--createNlsTab` | fehlt | offen | offen | offen |
| `--iliMetaAttrs` | fehlt | offen | offen | offen |
| `--createSingleEnumTab` | ja | Code | offen | offen |
| `--createEnumTabs` | ja | Test | belegt | [Schema][physical] |
| `--createEnumTabsWithId` | ja | Test | belegt | [Schema][physical] |
| `--createEnumTxtCol` | ja | Test | belegt | [Schema][physical] |
| `--createEnumColAsItfCode` | ja | Code | offen | offen |
| `--beautifyEnumDispName` | ja | Code | offen | offen |
| `--defaultSrsAuth` | ja | Test | belegt | [Korpus][corpus] |
| `--defaultSrsCode` | ja | Test | belegt | [Korpus][corpus] |
| `--modelSrsCode` | fehlt | offen | offen | offen |
| `--multiSrs` | ja | Test | belegt | [Schema][physical] |
| `--domains` | fehlt | offen | offen | offen |
| `--altSrsModel` | fehlt | offen | offen | offen |
| `--strokeArcs` | ja | Test | belegt | [DuckDB][duck] |
| `--disableRounding` | ja | Test | belegt | [Austausch][proc] |
| `--disableBoundaryRecoding` | fehlt | offen | offen | offen |
| `--skipPolygonBuilding` | fehlt | offen | offen | offen |
| `--keepAreaRef` | fehlt | offen | offen | offen |
| `--validConfig` | fehlt | offen | offen | offen |
| `--disableValidation` | ja | Test | belegt | [Transfer][transfer] |
| `--disableAreaValidation` | fehlt | offen | offen | offen |
| `--forceTypeValidation` | fehlt | offen | offen | offen |
| `--skipReferenceErrors` | fehlt | offen | offen | offen |
| `--skipGeometryErrors` | fehlt | offen | offen | offen |
| `--skipPolygonBuildingErrors` | fehlt | offen | offen | offen |
| `--plugins` | fehlt | offen | offen | offen |
| `--metaConfig` | ja | Test | [Test][sql] | [Austausch][proc] |
| `--preScript` | ja | Test | [Test][sql] | [Austausch][proc] |
| `--postScript` | ja | Test | [Test][sql] | [Austausch][proc] |
| `--createscript` | fehlt | offen | offen | offen |
| `--dropscript` | fehlt | offen | offen | offen |
| `--log` | ja | Test | – | [Austausch][proc] |
| `--logtime` | ja | Test | – | [Austausch][proc] |
| `--xtflog` | fehlt | offen | offen | offen |
| `--verbose` | ja | Test | – | [Austausch][proc] |
| `--trace` | fehlt | offen | offen | offen |
| `--exportFetchSize` | ja | Test | [Test][sql] | [Austausch][proc] |
| `--importBatchSize` | ja | Test | [Test][sql] | [Austausch][proc] |

[unit]: ../../interlis-db/src/test/java/guru/interlis/db/DatabaseCommandTest.java
[proc]: ../../interlis-db/src/dbInteropTest/java/guru/interlis/db/DistributionInteropTest.java
[sql]: ../../interlis-db/src/dbTest/java/guru/interlis/db/CompatibilityStorageTest.java
[duck]: ../../interlis-db/src/dbInteropTest/java/guru/interlis/db/DuckDbDistributionInteropTest.java
[corpus]: ../development/parity-f/README.md

[physical]: ../development/parity-i/README.md
[transfer]: ../development/parity-j/README.md
[mutation]: ../development/parity-k/README.md
