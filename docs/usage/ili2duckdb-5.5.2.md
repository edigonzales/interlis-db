# ili2duckdb 5.5.2 · Optionsinventar

Die [Qualifikation](../development/parity-ae/README.md) gilt für die dort genannten Jobs. Für 104 der 112 Optionen gibt es Prozessbelege, acht sind ausgeschlossen. Die Tabelle erfasst alle 112 Parsernamen. A verweist auf die Zeile in [AbstractMain](https://github.com/claeis/ili2db/blob/4607cc3a1171ed8a885ed83076c197a12559b41f/src/ch/ehi/ili2db/AbstractMain.java), D auf [DuckDBMain](https://github.com/claeis/ili2db/blob/4607cc3a1171ed8a885ed83076c197a12559b41f/ili2duckdb/src/ch/ehi/ili2duckdb/DuckDBMain.java). Die Originalhilfe nennt 109 Namen, darunter fälschlich den Plural `--createTypeConstraints`. Vier gültige Schreibweisen fehlen.

* **Prozess** belegt mindestens einen Aufruf beider Starter in den [Optionsproben](../development/parity-ae/duckdb.csv) oder den ZIP-Vergleichen für [XY](../../interlis-db/src/dbInteropTest/java/guru/interlis/db/DuckDbDistributionInteropTest.java), [Bestände und Betrieb](../../interlis-db/src/dbInteropTest/java/guru/interlis/db/DuckDbExchangeDistributionInteropTest.java) oder [Abbildungsvarianten](../../interlis-db/src/dbInteropTest/java/guru/interlis/db/DuckDbMappingDistributionInteropTest.java). Bei `--createFk` wird lediglich die Einstellung gespeichert. `--strokeArcs` ist für die Schemaanlage nötig. Die Vorgabe für `--dbschema` ist `main`.
* Die [zusätzlichen Wechseltests](../../interlis-db/src/dbInteropTest/java/guru/interlis/db/DuckDbOptionsDistributionInteropTest.java) belegen Namen, Einstellungen, Textspalten, CRS, Validierungsprofile und Betrieb. Eine geprüfte Einstellung allein garantiert keine SQL-Prüfbedingung. Bei `--coalesceArray` ist der Prozessbeleg der [negative Wechseltest](../development/parity-v/README.md#grenzen).
* **Aus** bezeichnet die gemeinsamen [Ausnahmen](ili2db-process.md) einschliesslich der alten Abbildungsregeln.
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
| `--exportMetaConfig[=B]` | A146 | ja | Prozess |
| `--export3` | A151 | nein | Aus |
| `--doSchemaImport[=B]` | A460 | ja | Prozess |
| `--ver4-noSchemaImport[=B]` | A454 | ja | Prozess |
| `--deleteData[=B]` | A169 | ja | Prozess |
| `--gui[=B]` | A119 | ja | Aus |
| `--help` | A507 | ja | Prozess |
| `--version` | A490 | ja | Prozess |
| `--dbfile DATEI` | D92 | ja | Prozess |
| `--dbschema SCHEMA` | D96 | ja | Prozess |
| `--dbparams DATEI` | A176 | ja | Prozess |
| `--modeldir PFADLISTE` | A87 | ja | Prozess |
| `--models MODELLLISTE` | A91 | ja | Prozess |
| `--dataset NAME` | A107 | ja | Prozess |
| `--baskets BIDLISTE` | A111 | ja | Prozess |
| `--topics TOPICLISTE` | A115 | ja | Prozess |
| `--exportModels MODELLLISTE` | A95 | ja | Prozess |
| `--exportCrsModels MODELL` | A99 | ja | Prozess |
| `--translation PAARE` | A472 | ja | Aus |
| `--ver3-translation[=B]` | A469 | ja | Aus |
| `--ver4-translation[=B]` | A463 | ja | Prozess |
| `--ILIGML20[=B]` | A450 | ja | Aus |
| `--attachmentsPath VERZEICHNIS` | A226 | nein | Prozess |
| `--proxy HOST` | A476 | ja | Prozess |
| `--proxyPort PORT` | A480 | ja | Prozess |
| `--createBasketCol[=B]` | A442 | ja | Prozess |
| `--createTidCol[=B]` | A421 | ja | Prozess |
| `--importTid[=B]` | A425 | ja | Prozess |
| `--importBid[=B]` | A431 | ja | Prozess |
| `--exportTid[=B]` | A428 | ja | Prozess |
| `--createDatasetCol[=B]` | A446 | ja | Prozess |
| `--createStdCols[=B]` | A351 | ja | Prozess |
| `--createImportTabs[=B]` | A348 | ja | Prozess |
| `--t_id_Name NAME` | A355 | ja | Prozess |
| `--idSeqMin LONG` | A359 | ja | Prozess |
| `--idSeqMax LONG` | A363 | ja | Prozess |
| `--noSmartMapping[=B]` | A277 | ja | Prozess |
| `--smart1Inheritance[=B]` | A281 | ja | Prozess |
| `--smart2Inheritance[=B]` | A285 | ja | Prozess |
| `--coalesceCatalogueRef[=B]` | A289 | ja | Prozess |
| `--coalesceMultiSurface[=B]` | A293 | ja | Prozess |
| `--coalesceMultiLine[=B]` | A297 | ja | Prozess |
| `--coalesceMultiPoint[=B]` | A301 | ja | Prozess |
| `--coalesceArray[=B]` | A305 | ja | Prozess |
| `--coalesceJson[=B]` | A309 | ja | Prozess |
| `--expandStruct[=B]` | A313 | ja | Prozess |
| `--expandMultilingual[=B]` | A317 | ja | Prozess |
| `--expandLocalised[=B]` | A321 | ja | Prozess |
| `--disableNameOptimization[=B]` | A375 | ja | Prozess |
| `--nameByTopic[=B]` | A379 | ja | Prozess |
| `--nameLang SPRACHE` | A103 | ja | Prozess |
| `--maxNameLength LÄNGE` | A383 | ja | Prozess |
| `--sqlEnableNull[=B]` | A391 | ja | Prozess |
| `--sqlColsAsText[=B]` | A387 | ja | Prozess |
| `--sqlExtRefCols[=B]` | A395 | ja | Prozess |
| `--createFk[=B]` | A325 | ja | Prozess |
| `--createFkIdx[=B]` | A329 | ja | Prozess |
| `--createGeomIdx[=B]` | A371 | ja | Prozess |
| `--createTypeDiscriminator[=B]` | A367 | ja | Prozess |
| `--createTypeConstraint[=B]` | A497 | nein | Prozess |
| `--createUnique[=B]` | A333 | ja | Prozess |
| `--createNumChecks[=B]` | A336 | ja | Prozess |
| `--createTextChecks[=B]` | A339 | ja | Prozess |
| `--createDateTimeChecks[=B]` | A342 | ja | Prozess |
| `--createMandatoryChecks[=B]` | A345 | ja | Prozess |
| `--createMetaInfo[=B]` | A484 | ja | Prozess |
| `--createNlsTab[=B]` | A487 | ja | Prozess |
| `--iliMetaAttrs DATEI` | A493 | ja | Prozess |
| `--createSingleEnumTab[=B]` | A253 | ja | Prozess |
| `--createEnumTabs[=B]` | A257 | ja | Prozess |
| `--createEnumTabsWithId[=B]` | A261 | ja | Prozess |
| `--createEnumTxtCol[=B]` | A265 | ja | Prozess |
| `--createEnumColAsItfCode[=B]` | A269 | ja | Prozess |
| `--beautifyEnumDispName[=B]` | A273 | ja | Prozess |
| `--defaultSrsAuth AUTH` | A199 | ja | Prozess |
| `--defaultSrsCode CODE` | A207 | ja | Prozess |
| `--modelSrsCode PAARE` | A211 | ja | Prozess |
| `--multiSrs[=B]` | A215 | ja | Prozess |
| `--domains ZUORDNUNG` | A218 | ja | Prozess |
| `--altSrsModel A=B` | A222 | ja | Prozess |
| `--strokeArcs[=B]` | A399 | ja | Prozess |
| `--disableRounding[=B]` | A244 | ja | Prozess |
| `--disableBoundaryRecoding[=B]` | A247 | ja | Prozess |
| `--skipPolygonBuilding[=B]` | A403 | ja | Aus |
| `--keepAreaRef[=B]` | A417 | ja | Aus |
| `--validConfig DATEI` | A230 | ja | Prozess |
| `--disableValidation[=B]` | A238 | ja | Prozess |
| `--disableAreaValidation[=B]` | A241 | ja | Prozess |
| `--forceTypeValidation[=B]` | A250 | ja | Prozess |
| `--skipReferenceErrors[=B]` | A411 | ja | Prozess |
| `--skipGeometryErrors[=B]` | A414 | ja | Prozess |
| `--skipPolygonBuildingErrors[=B]` | A407 | nein | Prozess |
| `--plugins VERZEICHNIS` | A503 | ja | Aus |
| `--metaConfig DATEI` | A234 | ja | Prozess |
| `--preScript DATEI` | A161 | ja | Prozess |
| `--postScript DATEI` | A165 | ja | Prozess |
| `--createscript DATEI` | A184 | ja | Prozess |
| `--dropscript DATEI` | A180 | ja | Prozess |
| `--log DATEI` | A188 | ja | Prozess |
| `--logtime` | A192 | ja | Prozess |
| `--xtflog DATEI` | A195 | ja | Prozess |
| `--verbose` | A500 | ja | Prozess |
| `--trace[=B]` | A173 | ja | Prozess |
| `--exportFetchSize INT` | A434 | ja | Prozess |
| `--importBatchSize INT` | A438 | ja | Prozess |
