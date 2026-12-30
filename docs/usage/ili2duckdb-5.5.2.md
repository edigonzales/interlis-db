# ili2duckdb 5.5.2 · Optionsinventar

Die [Qualifikation](../development/parity-v/README.md) gilt für die dort genannten Jobs. Von 112 Optionen haben 52 einen Prozessnachweis, 39 nur einen Parsernachweis und 21 sind ausgeschlossen. Die Tabelle erfasst alle 112 Parsernamen. A verweist auf die Zeile in [AbstractMain](https://github.com/claeis/ili2db/blob/4607cc3a1171ed8a885ed83076c197a12559b41f/src/ch/ehi/ili2db/AbstractMain.java), D auf [DuckDBMain](https://github.com/claeis/ili2db/blob/4607cc3a1171ed8a885ed83076c197a12559b41f/ili2duckdb/src/ch/ehi/ili2duckdb/DuckDBMain.java). Die Originalhilfe nennt 109 Namen, darunter fälschlich den Plural `--createTypeConstraints`. Vier gültige Schreibweisen fehlen.

* **Prozess** belegt mindestens eine Kombination in den ZIP-Vergleichen für [XY](../../interlis-db/src/dbInteropTest/java/guru/interlis/db/DuckDbDistributionInteropTest.java), [Bestände und Betrieb](../../interlis-db/src/dbInteropTest/java/guru/interlis/db/DuckDbExchangeDistributionInteropTest.java) oder [Abbildungsvarianten](../../interlis-db/src/dbInteropTest/java/guru/interlis/db/DuckDbMappingDistributionInteropTest.java). Bei `--createFk` wird lediglich die Einstellung gespeichert. `--strokeArcs` ist für die Schemaanlage nötig. Die Vorgabe für `--dbschema` ist `main`.
* **Parser** bedeutet, dass der Starter die Parameterform kennt. Die Wirkung ist für DuckDB offen. Insbesondere sind SQL-Arrays und zusätzliche Prüfbedingungen damit nicht freigegeben.
* **Aus** kennzeichnet ausgeschlossene Optionen. Zusätzlich zu den gemeinsamen [Ausnahmen](ili2db-process.md) bleiben JDBC-Parameterdatei, Meta-Export, SQL-Skripterzeugung, ZIP-Anhänge und abweichende ID-Namen im DuckDB-Starter gesperrt.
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
| `--ver4-noSchemaImport[=B]` | A454 | ja | Prozess |
| `--deleteData[=B]` | A169 | ja | Prozess |
| `--gui[=B]` | A119 | ja | Aus |
| `--help` | A507 | ja | Prozess |
| `--version` | A490 | ja | Prozess |
| `--dbfile DATEI` | D92 | ja | Prozess |
| `--dbschema SCHEMA` | D96 | ja | Prozess |
| `--dbparams DATEI` | A176 | ja | Aus |
| `--modeldir PFADLISTE` | A87 | ja | Prozess |
| `--models MODELLLISTE` | A91 | ja | Prozess |
| `--dataset NAME` | A107 | ja | Prozess |
| `--baskets BIDLISTE` | A111 | ja | Prozess |
| `--topics TOPICLISTE` | A115 | ja | Prozess |
| `--exportModels MODELLLISTE` | A95 | ja | Prozess |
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
| `--disableNameOptimization[=B]` | A375 | ja | Prozess |
| `--nameByTopic[=B]` | A379 | ja | Aus |
| `--nameLang SPRACHE` | A103 | ja | Aus |
| `--maxNameLength LÄNGE` | A383 | ja | Prozess |
| `--sqlEnableNull[=B]` | A391 | ja | Prozess |
| `--sqlColsAsText[=B]` | A387 | ja | Prozess |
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
| `--createEnumTabs[=B]` | A257 | ja | Prozess |
| `--createEnumTabsWithId[=B]` | A261 | ja | Parser |
| `--createEnumTxtCol[=B]` | A265 | ja | Parser |
| `--createEnumColAsItfCode[=B]` | A269 | ja | Parser |
| `--beautifyEnumDispName[=B]` | A273 | ja | Parser |
| `--defaultSrsAuth AUTH` | A199 | ja | Prozess |
| `--defaultSrsCode CODE` | A207 | ja | Prozess |
| `--modelSrsCode PAARE` | A211 | ja | Prozess |
| `--multiSrs[=B]` | A215 | ja | Prozess |
| `--domains ZUORDNUNG` | A218 | ja | Aus |
| `--altSrsModel A=B` | A222 | ja | Aus |
| `--strokeArcs[=B]` | A399 | ja | Prozess |
| `--disableRounding[=B]` | A244 | ja | Parser |
| `--disableBoundaryRecoding[=B]` | A247 | ja | Prozess |
| `--skipPolygonBuilding[=B]` | A403 | ja | Aus |
| `--keepAreaRef[=B]` | A417 | ja | Aus |
| `--validConfig DATEI` | A230 | ja | Parser |
| `--disableValidation[=B]` | A238 | ja | Parser |
| `--disableAreaValidation[=B]` | A241 | ja | Parser |
| `--forceTypeValidation[=B]` | A250 | ja | Parser |
| `--skipReferenceErrors[=B]` | A411 | ja | Prozess |
| `--skipGeometryErrors[=B]` | A414 | ja | Parser |
| `--skipPolygonBuildingErrors[=B]` | A407 | nein | Parser |
| `--plugins VERZEICHNIS` | A503 | ja | Aus |
| `--metaConfig DATEI` | A234 | ja | Prozess |
| `--preScript DATEI` | A161 | ja | Prozess |
| `--postScript DATEI` | A165 | ja | Prozess |
| `--createscript DATEI` | A184 | ja | Aus |
| `--dropscript DATEI` | A180 | ja | Aus |
| `--log DATEI` | A188 | ja | Prozess |
| `--logtime` | A192 | ja | Prozess |
| `--xtflog DATEI` | A195 | ja | Parser |
| `--verbose` | A500 | ja | Parser |
| `--trace[=B]` | A173 | ja | Parser |
| `--exportFetchSize INT` | A434 | ja | Prozess |
| `--importBatchSize INT` | A438 | ja | Prozess |
