# ili2duckdb 5.5.2 · Optionsinventar

Die [Qualifikation](../development/parity-n/README.md) gilt für die dort genannten Jobs. Die Tabelle erfasst alle 112 Parsernamen. A verweist auf die Zeile in [AbstractMain](https://github.com/claeis/ili2db/blob/4607cc3a1171ed8a885ed83076c197a12559b41f/src/ch/ehi/ili2db/AbstractMain.java), D auf [DuckDBMain](https://github.com/claeis/ili2db/blob/4607cc3a1171ed8a885ed83076c197a12559b41f/ili2duckdb/src/ch/ehi/ili2duckdb/DuckDBMain.java). Die Originalhilfe nennt 109 Namen, darunter fälschlich den Plural `--createTypeConstraints`. Vier gültige Schreibweisen fehlen.

* **Prozess** belegt mindestens eine Kombination im [ZIP-Vergleich](../../interlis-db/src/dbInteropTest/java/guru/interlis/db/DuckDbDistributionInteropTest.java). Bei `--createFk` wird lediglich die Einstellung gespeichert. `--strokeArcs` ist für die Schemaanlage nötig. Die Vorgabe für `--dbschema` ist `main`.
* **Parser** bedeutet, dass der Starter die Parameterform kennt. Die Wirkung ist für DuckDB offen. Insbesondere sind SQL-Arrays und zusätzliche Prüfbedingungen damit nicht freigegeben.
* **Aus** kennzeichnet ausgeschlossene Optionen. Zusätzlich zu den gemeinsamen [Ausnahmen](ili2db-process.md) bleiben JDBC-Parameterdatei, Meta-Export, Gesamtleerung, Batch-Grösse und abweichende Tabellen- oder ID-Namen im DuckDB-Starter gesperrt.
* `[=B]` erlaubt einen booleschen Wert, andere Parameter folgen als eigenes Argument. Die Spalte Hilfe betrifft das Original.

| Parameterform | Quelle | Hilfe | DuckDB |
|---|---|---|---|
| `--schemaimport[=B]` | A157 | ja | Prozess |
| `--import[=B]` | A126 | ja | Prozess |
| `--update[=B]` | A130 | ja | Prozess |
| `--replace[=B]` | A138 | ja | Prozess |
| `--delete[=B]` | A134 | ja | Prozess |
| `--export[=B]` | A142 | ja | Prozess |
| `--validate[=B]` | A122 | ja | Prozess |
| `--exportMetaConfig[=B]` | A146 | ja | Aus |
| `--export3` | A151 | nein | Aus |
| `--doSchemaImport[=B]` | A460 | ja | Prozess |
| `--ver4-noSchemaImport[=B]` | A454 | ja | Parser |
| `--deleteData[=B]` | A169 | ja | Aus |
| `--gui[=B]` | A119 | ja | Aus |
| `--help` | A507 | ja | Prozess |
| `--version` | A490 | ja | Prozess |
| `--dbfile DATEI` | D92 | ja | Prozess |
| `--dbschema SCHEMA` | D96 | ja | Prozess |
| `--dbparams DATEI` | A176 | ja | Aus |
| `--modeldir PFADLISTE` | A87 | ja | Prozess |
| `--models MODELLLISTE` | A91 | ja | Prozess |
| `--dataset NAME` | A107 | ja | Prozess |
| `--baskets BIDLISTE` | A111 | ja | Parser |
| `--topics TOPICLISTE` | A115 | ja | Parser |
| `--exportModels MODELLLISTE` | A95 | ja | Parser |
| `--exportCrsModels MODELL` | A99 | ja | Aus |
| `--translation PAARE` | A472 | ja | Aus |
| `--ver3-translation[=B]` | A469 | ja | Aus |
| `--ver4-translation[=B]` | A463 | ja | Parser |
| `--ILIGML20[=B]` | A450 | ja | Aus |
| `--attachmentsPath VERZEICHNIS` | A226 | nein | Aus |
| `--proxy HOST` | A476 | ja | Parser |
| `--proxyPort PORT` | A480 | ja | Parser |
| `--createBasketCol[=B]` | A442 | ja | Prozess |
| `--createTidCol[=B]` | A421 | ja | Prozess |
| `--importTid[=B]` | A425 | ja | Prozess |
| `--importBid[=B]` | A431 | ja | Prozess |
| `--exportTid[=B]` | A428 | ja | Prozess |
| `--createDatasetCol[=B]` | A446 | ja | Parser |
| `--createStdCols[=B]` | A351 | ja | Parser |
| `--createImportTabs[=B]` | A348 | ja | Prozess |
| `--t_id_Name NAME` | A355 | ja | Aus |
| `--idSeqMin LONG` | A359 | ja | Prozess |
| `--idSeqMax LONG` | A363 | ja | Prozess |
| `--noSmartMapping[=B]` | A277 | ja | Prozess |
| `--smart1Inheritance[=B]` | A281 | ja | Parser |
| `--smart2Inheritance[=B]` | A285 | ja | Parser |
| `--coalesceCatalogueRef[=B]` | A289 | ja | Parser |
| `--coalesceMultiSurface[=B]` | A293 | ja | Parser |
| `--coalesceMultiLine[=B]` | A297 | ja | Parser |
| `--coalesceMultiPoint[=B]` | A301 | ja | Parser |
| `--coalesceArray[=B]` | A305 | ja | Parser |
| `--coalesceJson[=B]` | A309 | ja | Parser |
| `--expandStruct[=B]` | A313 | ja | Parser |
| `--expandMultilingual[=B]` | A317 | ja | Parser |
| `--expandLocalised[=B]` | A321 | ja | Parser |
| `--disableNameOptimization[=B]` | A375 | ja | Aus |
| `--nameByTopic[=B]` | A379 | ja | Aus |
| `--nameLang SPRACHE` | A103 | ja | Aus |
| `--maxNameLength LÄNGE` | A383 | ja | Aus |
| `--sqlEnableNull[=B]` | A391 | ja | Prozess |
| `--sqlColsAsText[=B]` | A387 | ja | Parser |
| `--sqlExtRefCols[=B]` | A395 | ja | Parser |
| `--createFk[=B]` | A325 | ja | Prozess |
| `--createFkIdx[=B]` | A329 | ja | Prozess |
| `--createGeomIdx[=B]` | A371 | ja | Prozess |
| `--createTypeDiscriminator[=B]` | A367 | ja | Parser |
| `--createTypeConstraint[=B]` | A497 | nein | Parser |
| `--createUnique[=B]` | A333 | ja | Prozess |
| `--createNumChecks[=B]` | A336 | ja | Parser |
| `--createTextChecks[=B]` | A339 | ja | Parser |
| `--createDateTimeChecks[=B]` | A342 | ja | Parser |
| `--createMandatoryChecks[=B]` | A345 | ja | Parser |
| `--createMetaInfo[=B]` | A484 | ja | Parser |
| `--createNlsTab[=B]` | A487 | ja | Aus |
| `--iliMetaAttrs DATEI` | A493 | ja | Aus |
| `--createSingleEnumTab[=B]` | A253 | ja | Parser |
| `--createEnumTabs[=B]` | A257 | ja | Parser |
| `--createEnumTabsWithId[=B]` | A261 | ja | Parser |
| `--createEnumTxtCol[=B]` | A265 | ja | Parser |
| `--createEnumColAsItfCode[=B]` | A269 | ja | Parser |
| `--beautifyEnumDispName[=B]` | A273 | ja | Parser |
| `--defaultSrsAuth AUTH` | A199 | ja | Prozess |
| `--defaultSrsCode CODE` | A207 | ja | Prozess |
| `--modelSrsCode PAARE` | A211 | ja | Aus |
| `--multiSrs[=B]` | A215 | ja | Parser |
| `--domains ZUORDNUNG` | A218 | ja | Aus |
| `--altSrsModel A=B` | A222 | ja | Aus |
| `--strokeArcs[=B]` | A399 | ja | Prozess |
| `--disableRounding[=B]` | A244 | ja | Parser |
| `--disableBoundaryRecoding[=B]` | A247 | ja | Aus |
| `--skipPolygonBuilding[=B]` | A403 | ja | Aus |
| `--keepAreaRef[=B]` | A417 | ja | Aus |
| `--validConfig DATEI` | A230 | ja | Parser |
| `--disableValidation[=B]` | A238 | ja | Parser |
| `--disableAreaValidation[=B]` | A241 | ja | Parser |
| `--forceTypeValidation[=B]` | A250 | ja | Parser |
| `--skipReferenceErrors[=B]` | A411 | ja | Aus |
| `--skipGeometryErrors[=B]` | A414 | ja | Parser |
| `--skipPolygonBuildingErrors[=B]` | A407 | nein | Parser |
| `--plugins VERZEICHNIS` | A503 | ja | Aus |
| `--metaConfig DATEI` | A234 | ja | Parser |
| `--preScript DATEI` | A161 | ja | Parser |
| `--postScript DATEI` | A165 | ja | Parser |
| `--createscript DATEI` | A184 | ja | Aus |
| `--dropscript DATEI` | A180 | ja | Aus |
| `--log DATEI` | A188 | ja | Parser |
| `--logtime` | A192 | ja | Parser |
| `--xtflog DATEI` | A195 | ja | Parser |
| `--verbose` | A500 | ja | Parser |
| `--trace[=B]` | A173 | ja | Parser |
| `--exportFetchSize INT` | A434 | ja | Parser |
| `--importBatchSize INT` | A438 | ja | Aus |
