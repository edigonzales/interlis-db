# Optionsvergleich für ili2filegdb

Die 120 Parameterformen stammen aus dem [gemeinsamen Inventar](../usage/ili2db-process.md).
Die Links führen zur dort dokumentierten Erwartung für GeoPackage und PostgreSQL.
Die [Anleitung und Messwerte](filegdb.md) beschreiben Fixtures und Grenzen.

* **Fall** bezeichnet einen ausgeführten Aufruf mit beobachtetem Ergebnis.
  Ein Test einer einzelnen Option deckt nicht jede Kombination ab.
* **Fremd** kennzeichnet anbieterspezifische Optionen anderer Datenbanken.
* **Aus** kennzeichnet die acht Formen ausserhalb des gemeinsamen Starterprofils.

Für alle 104 anwendbaren Optionen gibt es einen Fall. Acht weitere Optionen betreffen
PostgreSQL oder die Ablage mehrerer Geometrien in einer GeoPackage-Tabelle.
Der Test `sharedOptions` vergleicht die drei Hilfetexte und prüft Abweisungen
vor Anlage des Zielverzeichnisses.

Die zusätzliche FileGDB-Option `--disableGeometryFields` ist ausserhalb
der 120 Referenznamen. Der Test `xyz` prüft die Abschaltung, den Eintrag
in der exportierten MetaConfig und die Ablehnung eines Widerspruchs.
Die zugehörigen Tests stehen in [FileGdbOptionsTest](../../interlis-db/src/dbInteropTest/java/guru/interlis/db/FileGdbOptionsTest.java),
[FileGdbMappingTest](../../interlis-db/src/dbInteropTest/java/guru/interlis/db/FileGdbMappingTest.java) und
[FileGdbStorageTest](../../interlis-db/src/dbTest/java/guru/interlis/db/FileGdbStorageTest.java).
Die Beispiele mit DbMutation24 und BaseMapping24 verwenden den entpackten Starter.

| Referenzaufruf | Stand | FileGDB-Fall oder Grenze |
| --- | --- | --- |
| [`--schemaimport[=B]`](../usage/ili2db-process.md#L13) | Fall | BaseMapping24, gespeicherter Wert und XTF-Rückexport |
| [`--import[=B]`](../usage/ili2db-process.md#L14) | Fall | BaseMapping24, gespeicherter Wert und XTF-Rückexport |
| [`--update[=B]`](../usage/ili2db-process.md#L15) | Fall | updateReplaceDelete, protectedExternalReferences |
| [`--replace[=B]`](../usage/ili2db-process.md#L16) | Fall | updateReplaceDelete, protectedExternalReferences |
| [`--delete[=B]`](../usage/ili2db-process.md#L17) | Fall | updateReplaceDelete, protectedExternalReferences |
| [`--export[=B]`](../usage/ili2db-process.md#L18) | Fall | BaseMapping24, gespeicherter Wert und XTF-Rückexport |
| [`--validate[=B]`](../usage/ili2db-process.md#L19) | Fall | updateReplaceDelete, protectedExternalReferences |
| [`--exportMetaConfig[=B]`](../usage/ili2db-process.md#L20) | Fall | Export und Wiederverwendung für BaseMapping24, xyz für die Messfeldoption |
| [`--export3`](../usage/ili2db-process.md#L21) | Aus | Kein entsprechend ausgewiesener FileGDB-Aufruf |
| [`--doSchemaImport[=B]`](../usage/ili2db-process.md#L22) | Fall | roundTrip, fehlerhafte und gültige Neuanlage |
| [`--ver4-noSchemaImport[=B]`](../usage/ili2db-process.md#L23) | Fall | lockAndSettings prüft die Reihenfolge mit doSchemaImport |
| [`--deleteData[=B]`](../usage/ili2db-process.md#L24) | Fall | optionsAttachmentAndDelete, ein neuer Basket mit North ersetzt East und West |
| [`--gui[=B]`](../usage/ili2db-process.md#L25) | Aus | Kein entsprechend ausgewiesener FileGDB-Aufruf |
| [`--help`](../usage/ili2db-process.md#L26) | Fall | Versionsausgabe und Optionsliste des entpackten Starters |
| [`--version`](../usage/ili2db-process.md#L27) | Fall | Versionsausgabe und Optionsliste des entpackten Starters |
| [`--dbfile DATEI`](../usage/ili2db-process.md#L28) | Fall | BaseMapping24, gespeicherter Wert und XTF-Rückexport |
| [`--gpkgMultiGeomPerTable[=B]`](../usage/ili2db-process.md#L29) | Fremd | Lokales Verzeichnis und eine Geometrie je Feature-Class |
| [`--dbhost HOST`](../usage/ili2db-process.md#L30) | Fremd | Lokales Verzeichnis und eine Geometrie je Feature-Class |
| [`--dbport PORT`](../usage/ili2db-process.md#L31) | Fremd | Lokales Verzeichnis und eine Geometrie je Feature-Class |
| [`--dbdatabase DB`](../usage/ili2db-process.md#L32) | Fremd | Lokales Verzeichnis und eine Geometrie je Feature-Class |
| [`--dbusr BENUTZER`](../usage/ili2db-process.md#L33) | Fremd | Lokales Verzeichnis und eine Geometrie je Feature-Class |
| [`--dbpwd PASSWORT`](../usage/ili2db-process.md#L34) | Fremd | Lokales Verzeichnis und eine Geometrie je Feature-Class |
| [`--dbschema SCHEMA`](../usage/ili2db-process.md#L35) | Fremd | Lokales Verzeichnis und eine Geometrie je Feature-Class |
| [`--oneGeomPerTable[=B]`](../usage/ili2db-process.md#L36) | Fall | crsDefault, getrennte Geometriespalten in eigenen Tabellen |
| [`--setupPgExt[=B]`](../usage/ili2db-process.md#L37) | Fremd | Lokales Verzeichnis und eine Geometrie je Feature-Class |
| [`--dbparams DATEI`](../usage/ili2db-process.md#L38) | Fall | lockAndSettings prüft busy_timeout, ungültige Werte und blockierten Schreiber |
| [`--modeldir PFADLISTE`](../usage/ili2db-process.md#L39) | Fall | BaseMapping24, gespeicherter Wert und XTF-Rückexport |
| [`--models MODELLLISTE`](../usage/ili2db-process.md#L40) | Fall | BaseMapping24, gespeicherter Wert und XTF-Rückexport |
| [`--dataset NAME`](../usage/ili2db-process.md#L41) | Fall | BaseMapping24, gespeicherter Wert und XTF-Rückexport |
| [`--baskets BIDLISTE`](../usage/ili2db-process.md#L42) | Fall | BaseMapping24 mit legacy-basket-1 und explizit deaktivierter Validierung |
| [`--topics TOPICLISTE`](../usage/ili2db-process.md#L43) | Fall | selection, nur Basket b1 aus zwei Modellen |
| [`--exportModels MODELLLISTE`](../usage/ili2db-process.md#L44) | Fall | selection, Filter auf Enum23b und geschützte Ausgabe bei widersprüchlicher Wahl |
| [`--exportCrsModels MODELL`](../usage/ili2db-process.md#L45) | Fall | crs23, Modell LV03 und abgewiesener Widerspruch |
| [`--translation PAARE`](../usage/ili2db-process.md#L46) | Aus | Kein entsprechend ausgewiesener FileGDB-Aufruf |
| [`--ver3-translation[=B]`](../usage/ili2db-process.md#L47) | Aus | Kein entsprechend ausgewiesener FileGDB-Aufruf |
| [`--ver4-translation[=B]`](../usage/ili2db-process.md#L48) | Fall | language, Warnung und Rückexport |
| [`--ILIGML20[=B]`](../usage/ili2db-process.md#L49) | Aus | Kein entsprechend ausgewiesener FileGDB-Aufruf |
| [`--attachmentsPath VERZEICHNIS`](../usage/ili2db-process.md#L50) | Fall | optionsAttachmentAndDelete, ZIP mit Bern in info/file.txt, Ablage unter dem Schlüssel des Baskets |
| [`--proxy HOST`](../usage/ili2db-process.md#L51) | Fall | repository, Modell über lokalen Testproxy laden |
| [`--proxyPort PORT`](../usage/ili2db-process.md#L52) | Fall | repository, dynamischer Port des Testproxys |
| [`--createBasketCol[=B]`](../usage/ili2db-process.md#L53) | Fall | BaseMapping24, gespeicherter Wert und XTF-Rückexport |
| [`--createTidCol[=B]`](../usage/ili2db-process.md#L54) | Fall | BaseMapping24, gespeicherter Wert und XTF-Rückexport |
| [`--importTid[=B]`](../usage/ili2db-process.md#L55) | Fall | BaseMapping24, gespeicherter Wert und XTF-Rückexport |
| [`--importBid[=B]`](../usage/ili2db-process.md#L56) | Fall | BaseMapping24, gespeicherter Wert und XTF-Rückexport |
| [`--exportTid[=B]`](../usage/ili2db-process.md#L57) | Fall | BaseMapping24, gespeicherter Wert und XTF-Rückexport |
| [`--createDatasetCol[=B]`](../usage/ili2db-process.md#L58) | Fall | DbMutation24, data_mutationitem, T_datasetname und T_ILI2DB_META_ATTRS in GDAL |
| [`--createStdCols[=B]`](../usage/ili2db-process.md#L59) | Fall | roundTrip, Erstellungs- und Änderungszeit sowie lokale Benutzerkennung |
| [`--createImportTabs[=B]`](../usage/ili2db-process.md#L60) | Fall | sequenceAndStatistics, Objektzahl über Import und Basket verknüpft |
| [`--t_id_Name NAME`](../usage/ili2db-process.md#L61) | Fall | replayScriptsWithCustomId mit FID_1 und objectid |
| [`--idSeqMin LONG`](../usage/ili2db-process.md#L62) | Fall | sequenceAndStatistics, erste Dataset-ID 101 |
| [`--idSeqMax LONG`](../usage/ili2db-process.md#L63) | Fall | sequenceAndStatistics, Erschöpfung bei 105 und Rollback |
| [`--noSmartMapping[=B]`](../usage/ili2db-process.md#L64) | Fall | BaseMapping24, gespeicherter Wert und XTF-Rückexport |
| [`--smart1Inheritance[=B]`](../usage/ili2db-process.md#L65) | Fall | SmartMeter24, GDAL liest meter und smartunit in derselben Tabelle |
| [`--smart2Inheritance[=B]`](../usage/ili2db-process.md#L66) | Fall | SmartMeter24, GDAL zeigt die getrennten Tabellen meter und smartunit |
| [`--coalesceCatalogueRef[=B]`](../usage/ili2db-process.md#L67) | Fall | catalogue, getrennter Katalog und Survey in 2.3 und 2.4 |
| [`--coalesceMultiSurface[=B]`](../usage/ili2db-process.md#L68) | Fall | chbaseGeometry, zwei Flächen, Kreisbogen und Innenring |
| [`--coalesceMultiLine[=B]`](../usage/ili2db-process.md#L69) | Fall | chbaseGeometry, Kreisbogen, Teilstücke und gerichtete Linie |
| [`--coalesceMultiPoint[=B]`](../usage/ili2db-process.md#L70) | Fall | chbaseGeometry, drei Punkte einschliesslich Duplikat |
| [`--coalesceArray[=B]`](../usage/ili2db-process.md#L71) | Fall | arrays, Aufzählungswerte und Referenzreihenfolge |
| [`--coalesceJson[=B]`](../usage/ili2db-process.md#L72) | Fall | nestedJson und jsonValues, verschachtelte Strukturen, Skalare und Referenzen |
| [`--expandStruct[=B]`](../usage/ili2db-process.md#L73) | Fall | expand, ausgelesene Werte expandierter Strukturen |
| [`--expandMultilingual[=B]`](../usage/ili2db-process.md#L74) | Fall | chbaseText, mehrsprachige Texte und Zeilenumbrüche im Rückexport |
| [`--expandLocalised[=B]`](../usage/ili2db-process.md#L75) | Fall | chbaseText, lokalisierter Wert Ponte und leere Objekte |
| [`--disableNameOptimization[=B]`](../usage/ili2db-process.md#L76) | Fall | ChbaseGeometry24, qualifizierter Name ch24data_piperoute zusammen mit maxNameLength |
| [`--nameByTopic[=B]`](../usage/ili2db-process.md#L77) | Fall | DbMutation24, data_mutationitem, T_datasetname und T_ILI2DB_META_ATTRS in GDAL |
| [`--nameLang SPRACHE`](../usage/ili2db-process.md#L78) | Fall | language, übersetzte Namen und Referenzen |
| [`--maxNameLength LÄNGE`](../usage/ili2db-process.md#L79) | Fall | ChbaseGeometry24, auf 20 Stellen gekürzt, u. a. chbsps24_linstrcture |
| [`--sqlEnableNull[=B]`](../usage/ili2db-process.md#L80) | Fall | BaseMapping24, gespeicherter Wert und XTF-Rückexport |
| [`--sqlColsAsText[=B]`](../usage/ili2db-process.md#L81) | Fall | SmartMeter24, GDAL liest astate als String mit idle und active |
| [`--sqlExtRefCols[=B]`](../usage/ili2db-process.md#L82) | Fall | externalText, externe Text-ID mit führenden Nullen |
| [`--createFk[=B]`](../usage/ili2db-process.md#L83) | Fall | roleChecks, ungültiges Ziel und erfolgreicher Join |
| [`--createFkIdx[=B]`](../usage/ili2db-process.md#L84) | Fall | BaseMapping24 mit ATX und SPX, JDBC-Treffer und GDAL-Gegenprobe |
| [`--createGeomIdx[=B]`](../usage/ili2db-process.md#L85) | Fall | BaseMapping24 mit ATX und SPX, JDBC-Treffer und GDAL-Gegenprobe |
| [`--createTypeDiscriminator[=B]`](../usage/ili2db-process.md#L86) | Fall | SmartMeter24, GDAL zeigt T_Type für meter, smartunit und terminal |
| [`--createTypeConstraint[=B]`](../usage/ili2db-process.md#L87) | Fall | SmartMeter24, Replace mit ungültigem meter.T_Type abgewiesen, GDAL liest weiterhin meter |
| [`--createUnique[=B]`](../usage/ili2db-process.md#L88) | Fall | optionsAttachmentAndDelete, doppelter Wert East im Nachskript erzwingt Rollback |
| [`--createNumChecks[=B]`](../usage/ili2db-process.md#L89) | Fall | scalars mit ungültigen Nachskripten und Rollback |
| [`--createTextChecks[=B]`](../usage/ili2db-process.md#L90) | Fall | scalars mit ungültigen Nachskripten und Rollback |
| [`--createDateTimeChecks[=B]`](../usage/ili2db-process.md#L91) | Fall | scalars mit ungültigen Nachskripten und Rollback |
| [`--createMandatoryChecks[=B]`](../usage/ili2db-process.md#L92) | Fall | roleChecks, leere Pflichtrolle und Rollback |
| [`--createMetaInfo[=B]`](../usage/ili2db-process.md#L93) | Fall | DbMutation24, data_mutationitem, T_datasetname und T_ILI2DB_META_ATTRS in GDAL |
| [`--createNlsTab[=B]`](../usage/ili2db-process.md#L94) | Fall | metadata, Beschriftungen und Modellerweiterung |
| [`--iliMetaAttrs DATEI`](../usage/ili2db-process.md#L95) | Fall | metadata, externe Beschriftung Name des Hauses |
| [`--createSingleEnumTab[=B]`](../usage/ili2db-process.md#L96) | Fall | enumLookups, XTF-Rundlauf mit gemeinsamer Enum-Tabelle |
| [`--createEnumTabs[=B]`](../usage/ili2db-process.md#L97) | Fall | enumLookups, separate Tabellen und ITF-Codes, active und idle im XTF |
| [`--createEnumTabsWithId[=B]`](../usage/ili2db-process.md#L98) | Fall | enumLookups und SmartMeter24, GDAL liest astate 1 und 2 als Integer64 |
| [`--createEnumTxtCol[=B]`](../usage/ili2db-process.md#L99) | Fall | SmartMeter24, GDAL liest astate_txt mit idle, active und NULL |
| [`--createEnumColAsItfCode[=B]`](../usage/ili2db-process.md#L100) | Fall | numericCodesAndLabels, Fachwert 1 und Rückexport dark_red |
| [`--beautifyEnumDispName[=B]`](../usage/ili2db-process.md#L101) | Fall | numericCodesAndLabels, Anzeige dark red |
| [`--defaultSrsAuth AUTH`](../usage/ili2db-process.md#L102) | Fall | crsDefault und Fall m2 im Mapping-Profil |
| [`--defaultSrsCode CODE`](../usage/ili2db-process.md#L103) | Fall | BaseMapping24, gespeicherter Wert und XTF-Rückexport |
| [`--modelSrsCode PAARE`](../usage/ili2db-process.md#L104) | Fall | crsDefault, Koordinaten und Attribut attrwgs84_4326 |
| [`--multiSrs[=B]`](../usage/ili2db-process.md#L105) | Fall | crs23 und crs24, Modellwechsel und Domain-Zuordnung |
| [`--domains ZUORDNUNG`](../usage/ili2db-process.md#L106) | Fall | crs24, gespeicherter Basket und Rückexport |
| [`--altSrsModel A=B`](../usage/ili2db-process.md#L107) | Fall | crs23, Zuordnung LV95 und LV03 |
| [`--strokeArcs[=B]`](../usage/ili2db-process.md#L108) | Fall | ChbaseGeometry24, 176 Koordinaten ohne Bögen, ohne Option 22 Koordinaten und zwei Bögen |
| [`--disableRounding[=B]`](../usage/ili2db-process.md#L109) | Fall | rounding, Vergleich beider Einstellungen um die Rundungsschwelle |
| [`--disableBoundaryRecoding[=B]`](../usage/ili2db-process.md#L110) | Fall | boundaries, Vergleich aller Randkoordinaten und ungültige Geometrie |
| [`--skipPolygonBuilding[=B]`](../usage/ili2db-process.md#L111) | Aus | Kein entsprechend ausgewiesener FileGDB-Aufruf |
| [`--keepAreaRef[=B]`](../usage/ili2db-process.md#L112) | Aus | Kein entsprechend ausgewiesener FileGDB-Aufruf |
| [`--validConfig DATEI`](../usage/ili2db-process.md#L113) | Fall | optionsValidation, type=off erlaubt den Wert 11 ausserhalb von 0 bis 10 |
| [`--disableValidation[=B]`](../usage/ili2db-process.md#L114) | Fall | ordered mit Lücken, abgelehnte und explizit ungeprüfte Lieferung |
| [`--disableAreaValidation[=B]`](../usage/ili2db-process.md#L115) | Fall | areaValidation, fehlerhafte AREA und zwei gespeicherte Flächen |
| [`--forceTypeValidation[=B]`](../usage/ili2db-process.md#L116) | Fall | optionsValidation, 11 wird trotz type=off abgewiesen, leere Fach- und Baskettabelle |
| [`--skipReferenceErrors[=B]`](../usage/ili2db-process.md#L117) | Fall | references, Warnung und weiterhin erzwungene SQL-Referenzen |
| [`--skipGeometryErrors[=B]`](../usage/ili2db-process.md#L118) | Fall | boundaries, Kreuzung mit und ohne forceTypeValidation und nachträgliche Validierung |
| [`--skipPolygonBuildingErrors[=B]`](../usage/ili2db-process.md#L119) | Fall | boundaries, Alias für skipGeometryErrors mit ungültiger Fläche |
| [`--plugins VERZEICHNIS`](../usage/ili2db-process.md#L120) | Aus | Kein entsprechend ausgewiesener FileGDB-Aufruf |
| [`--metaConfig DATEI`](../usage/ili2db-process.md#L121) | Fall | Export und Wiederverwendung für BaseMapping24, xyz für die Messfeldoption |
| [`--preScript DATEI`](../usage/ili2db-process.md#L122) | Fall | scriptsAndInvalidMetadata, Rollback des ganzen Auftrags |
| [`--postScript DATEI`](../usage/ili2db-process.md#L123) | Fall | scriptsAndInvalidMetadata, Rollback des ganzen Auftrags |
| [`--createscript DATEI`](../usage/ili2db-process.md#L124) | Fall | replayScriptsWithCustomId mit FID_1 und objectid |
| [`--dropscript DATEI`](../usage/ili2db-process.md#L125) | Fall | replayScriptsWithCustomId mit FID_1 und objectid |
| [`--log DATEI`](../usage/ili2db-process.md#L126) | Fall | DbMutation24, Textprotokoll mit Zeitstempel, Auftragsdetails und separater XTF-Logdatei |
| [`--logtime`](../usage/ili2db-process.md#L127) | Fall | DbMutation24, Textprotokoll mit Zeitstempel, Auftragsdetails und separater XTF-Logdatei |
| [`--xtflog DATEI`](../usage/ili2db-process.md#L128) | Fall | DbMutation24, Textprotokoll mit Zeitstempel, Auftragsdetails und separater XTF-Logdatei |
| [`--verbose`](../usage/ili2db-process.md#L129) | Fall | DbMutation24, Textprotokoll mit Zeitstempel, Auftragsdetails und separater XTF-Logdatei |
| [`--trace[=B]`](../usage/ili2db-process.md#L130) | Fall | DbMutation24, Textprotokoll mit Zeitstempel, Auftragsdetails und separater XTF-Logdatei |
| [`--exportFetchSize INT`](../usage/ili2db-process.md#L131) | Fall | sizes, JDBC-Fetch-Grösse 11 |
| [`--importBatchSize INT`](../usage/ili2db-process.md#L132) | Fall | sizes, sichtbare Zeilen nach Batches von 8, 8 und 3 |
