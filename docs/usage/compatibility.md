> **Historischer Stand vor CLI 2.** Die unten genannten Starter werden nicht mehr gebaut.
> Aktuelle Befehle stehen im [CLI-Vertrag](../architecture/cli.md). Für die Umstellung
> von Skripten gibt es eine [Migrationstabelle](../development/cli-migration.csv).

# Kompatible Starter für ili2gpkg, ili2pg und ili2duckdb 5.5.2

**Für die unten beschriebenen XTF-Jobs kann die entpackte Distribution ausgetauscht werden.** Die drei ZIPs enthalten interlis-db und nennen die Implementierung bei `--version`. Die Namen der Archive und der ausführbaren JARs entsprechen der Referenz. Der Versionsbestandteil 5.5.2 bezeichnet das Aufrufprofil. Der [Optionsnachweis](ili2db-process.md) und die [Auftragsprüfung mit Rückwechsel](../development/parity-u/README.md) zeigen die Grenzen.

**Vor dem Austausch** die Java-Version im ausführenden Job prüfen. Java 25 ist die bewusst gewählte Laufzeit für alle drei Starter. Ältere JVMs liegen ausserhalb des Paritätsvergleichs. Das gesamte entpackte Verzeichnis einschliesslich `libs` austauschen und die bisherige Installation für den Rückwechsel behalten.

## Bauen und starten

Mit JDK 25 und den deklarierten SDK-Snapshots lassen sich die drei ZIPs [bauen und gezielt prüfen](../development/parity-after-ae/README.md#umgebung-und-wiederholung). Die vollständige Freigabe mit diesen Artefakten steht noch aus. Zum Ausführen genügt Java 25. Die Bibliotheken bleiben im Unterverzeichnis `libs` neben dem Starter.

```sh
./gradlew \
  :interlis-db:ili2gpkgZip :interlis-db:ili2pgZip :interlis-db:ili2duckdbZip
work=$(mktemp -d)
unzip -q interlis-db/build/distributions/ili2gpkg-5.5.2.zip -d "$work"
cp interlis-db/src/dbInteropTest/resources/ili2db-5.5.2/Assoc1* "$work/"
cd "$work"
java -jar ili2gpkg-5.5.2.jar --schemaimport --dbfile demo.gpkg Assoc1.ili
java -jar ili2gpkg-5.5.2.jar --import --dbfile demo.gpkg Assoc1b.xtf
java -jar ili2gpkg-5.5.2.jar --export --dbfile demo.gpkg --models Assoc1 result.xtf
```

Die Vorwärtsreferenzen der beiden Links führen in der Ausgabe zu zwei verschiedenen Objekten der A-Hierarchie und zum selben B-Objekt. Für PostgreSQL das ZIP `ili2pg-5.5.2.zip` verwenden, den Starter `ili2pg-5.5.2.jar` aufrufen und `--dbfile demo.gpkg` durch die Verbindung ersetzen. Zum Beispiel mit `--dbhost localhost --dbport 5432 --dbdatabase gis --dbschema demo --dbusr editor --dbpwd "$PGPASSWORD"`. Passwörter in Prozessargumenten können lokal sichtbar sein. Ohne `--setupPgExt` muss PostGIS eingerichtet sein. Für die reguläre Schemaanlage ein neues Zielschema verwenden. Bei `--import --doSchemaImport` darf der PostgreSQL-Namensraum schon bestehen.

Ohne `--dbschema` verwendet ili2pg das aktuelle Schema der PostgreSQL-Verbindung. Das ist häufig `public`. Ein leeres Schema darf die von PostgreSQL-Erweiterungen verwalteten Tabellen und Sichten enthalten. Bei fremden Tabellen ohne SETTINGS verweigert der Ersatz weiterhin die Anlage. Bei wiederholten Schaltern zählt die Reihenfolge. `--exportTid=false` hebt eine frühere Aktivierung auf. Bei `--createTidCol`, `--createBasketCol` und Mapping-Schaltern wie `--coalesceJson` lässt ein späteres `=false` die vorherige Aktivierung stehen. Doppelte Wertparameter wie `--dataset` sind weiterhin unzulässig.

## PostgreSQL-Erweiterungen

Nur `ili2pg` kennt `--setupPgExt`. Der Schalter oder `--setupPgExt=true` aktiviert in der Zieldatenbank zuerst `postgis` und danach `uuid-ossp` mit `CREATE EXTENSION IF NOT EXISTS`. Die Erweiterungen müssen auf dem Server verfügbar sein und das angemeldete Konto benötigt die passenden Rechte. Der Starter installiert keine Systempakete. Ohne Schalter und bei `--setupPgExt=false` findet keine Einrichtung statt. Die Option muss direkt beim Aufruf stehen.

**Die Einrichtung bleibt auch bei einem späteren Fehler erhalten.** Jede Anweisung wird einzeln vor der Auftragstransaktion bestätigt. Scheitert die zweite Erweiterung, bleibt PostGIS aktiv. Scheitert das Nachskript, bleiben beide Erweiterungen aktiv, während die Fachänderungen zurückgerollt werden. Auch `--export` und `--validate` können mit dem Schalter die Datenbank verändern. Ohne Einrichtungsbedarf den Schalter weglassen.

## Bestehende Schemata ergänzen

Auf GeoPackage und PostGIS lässt sich `--schemaimport` mit derselben Quelle wiederholen. Für ein zusätzliches Modell genügen `--schemaimport` mit der neuen ILI-Datei oder `--import --doSchemaImport` mit auflösbaren Modellquellen. Der Starter prüft vorhandene Quellen und explizite Einstellungen. Weggelassene Optionen übernimmt er aus dem Bestand. Der [Mischtest](../../interlis-db/src/dbInteropTest/java/guru/interlis/db/SchemaExchangeDistributionInteropTest.java) wechselt zwischen den Distributionen und prüft Fachwerte, bestehende IDs sowie den Katalog nach einem späten Importfehler.

Ergänzungen sind additiv. Bestehende Tabellen werden nicht umgebaut. Geänderte Modellquellen und widersprüchliche Einstellungen führen zum Abbruch. Der kompatible Starter übernimmt bei unabhängigen Ergänzungen auch einen abweichenden Primärschlüssel wie `RowKey` und aktive Pflichtprüfungen aus SETTINGS. Die [Grenzen bei bestehenden Zuordnungen](database.md#bestehendes-schema-ergänzen) und die Einschränkungen des nativen `--add-models` bleiben bestehen.

`--createMandatoryChecks` unterstützt die geprüften lokalen Referenzen bei Smart1, Smart2 und newClass. Bei einer auf mehrere konkrete Zieltabellen verteilten Smart2-Rolle prüft PostGIS die Gruppe mit `OR`. Eine einzelne Spalte darf leer bleiben. Der Import reserviert die ID anonymer Links und schreibt sie bei dieser Prüfung nach den Zielobjekten im selben Basket. GeoPackage speichert die Prüfmetadaten ohne zusätzlichen SQL-Check.

## Stabile Identitäten und Prüfung

Diese Befehle laufen im selben Arbeitsverzeichnis mit einem weiteren, neuen Ziel.

```sh
java -jar ili2gpkg-5.5.2.jar --dbfile ids.gpkg --schemaimport --modeldir . --models Assoc1 \
  --createBasketCol --createTidCol --createImportTabs Assoc1.ili
java -jar ili2gpkg-5.5.2.jar --dbfile ids.gpkg --import --dataset test --importTid --importBid Assoc1b.xtf
java -jar ili2gpkg-5.5.2.jar --dbfile ids.gpkg --update --dataset test --importTid --importBid Assoc1a.xtf
java -jar ili2gpkg-5.5.2.jar --dbfile ids.gpkg --validate --dataset test
java -jar ili2gpkg-5.5.2.jar --dbfile ids.gpkg --export --dataset test --exportTid result.xtf
```

| Bereich | Verhalten des Profils |
|---|---|
| Anlage | Smart1, globale Referenztransformationen, Pflichtspalten im unterstützten Mapping. `--sqlEnableNull` schaltet die Pflichtabbildung aus. CRS aus dem Modell oder `--defaultSrsCode`. `--import --doSchemaImport` legt ein neues Schema mit Daten in derselben Transaktion an. |
| Quellen | Letztes Modell der ILI-Datei, XTF-Header oder explizit `--models 'A;B'`. Bei der Anlage ILI-Dateien und Abhängigkeiten über die unten beschriebenen Suchpfade. Bei Bestand ist das gespeicherte Modell verbindlich (`%ILI_FROM_DB`). |
| Auswahl | Eine Dateiliste als einzelnes Argument `'a.xtf;b.xtf'`. Export und Prüfung über Modelle, `--dataset`, `--baskets 'a;b'` oder `--topics 'M.T;M.U'`. Bei fehlenden Modellnamen liefern die ausgewählten Topics die Modellwurzeln. |
| IDs | Ohne Importoption bleiben gewöhnliche TID und BID in den optionalen Spalten leer. Ohne `--exportTid` werden SQL-IDs ausgegeben. Mit `--exportTid` müssen die IDs gespeichert sein. Konkrete OIDs bleiben verbindlich. Für wiederholte Updates mit gewöhnlichen IDs bei jedem Import und Update `--importTid --importBid` verwenden. |
| Validierung | Standardmässig prüft der Dataset-Validator mit JTS alle Lieferdateien gemeinsam. `--disableValidation` lässt XML-, Sequenz- und Speicherprüfungen aktiv. `--disableRounding` steuert unabhängig davon die Rundung beim Import. `--validate` prüft die DB-Ereignisse ohne Ausgabe und ohne Schreibzugriff. |
| Prozess | `--help`, `--version`, Abschluss und Fehler auf stderr. `--log` schreibt die Abschlussmeldung oder den Ausführungsfehler. Erfolgsstatus 0, Fehler 1, Abbruch 130. Einige Schalter setzen nur bei `=true` einen Wert. Bei Smart-Vorgaben hebt `=false` keine frühere Transformation auf. |

Die kompatiblen Starter lesen XTF 2.3 gegen das gebundene Modell und melden eine abweichende oder fehlende Version als Warnung. Direkt benachbarte BAG-Hüllen derselben Eigenschaft werden zusammengeführt. Der [Vertrag der Modellbindung](../architecture/operations.md#modellversionen-in-xtf-23) erklärt die Unterschiede zur nativen Eingabe.

## Optionen und Transaktionen

* `--createImportTabs` protokolliert Läufe, Baskets und Objektzahlen auch ohne `--createBasketCol`. Ohne Basketspalte fehlt weiterhin die Zuordnung einzelner Fachzeilen zu Baskets. Die native Schema-CLI verlangt für `--create-import-tabs` weiterhin `--create-basket-col`.
* Bei der Neuanlage in GeoPackage und PostGIS stellt `--nameByTopic` dem Tabellennamen den Topic-Namen voran. `--t_id_Name RowKey` wählt die technische Primärschlüsselspalte für Fach- und Systemtabellen. Erlaubt sind einfache ASCII-Bezeichner mit höchstens 60 Zeichen, beginnend mit einem Buchstaben oder Unterstrich, ohne SQL-Schlüsselwörter. Die explizite ID `objectid` ist zulässig. Der automatische Name für ein Fachattribut `ObjectId` bleibt `aobjectid`. Namen reservierter technischer Spalten wie `T_Basket` oder `T_Ili_Tid` werden unabhängig von der Schreibweise abgewiesen. Der Transfer übernimmt den Namen aus SETTINGS. Die native Erweiterung mit `--add-models` verlangt weiterhin den Standardnamen.
* Der [physische Vergleich](../development/parity-i/README.md) weist verbleibende Reihenfolge- und Katalogunterschiede je Aufruf aus.
* Die Anlage berücksichtigt die Reihenfolge der Abbildungsschalter. `--noSmartMapping` entfernt die Smart-Vorgaben. Danach können einzelne Transformationen und `--smart1Inheritance` oder `--smart2Inheritance` gesetzt werden. Ausschliesslich EPSG ist als `--defaultSrsAuth` möglich. Die [Namen der Schemaoptionen](../../interlis-db/src/main/java/guru/interlis/db/Ili2dbSchemaOptions.java) verweisen auf dieselbe Planung wie die native CLI. Die unterstützten Kombinationen hängen von Modell und Speicherprofil ab.
* `--preScript` vor Import ohne Schemaanlage, Update, Replace und Delete sowie `--postScript` nach diesen Operationen und nach der Anlage laufen innerhalb derselben Transaktion. Nur vertrauenswürdige lokale UTF-8-Dateien verwenden. INSERT INTO, UPDATE und DELETE FROM dürfen mehrere Zeilen umfassen. Jede Anweisung endet am Zeilenende mit einem Semikolon. Weitere Semikolons, Blockkommentare und `--` innerhalb einer Anweisung sind gesperrt. Zwischen Anweisungen sind Leerzeilen und ganze Kommentarzeilen mit `--` zulässig. Explizite Transaktionssteuerung ist gesperrt. Ein Skriptfehler bricht den Auftrag ab.
* `--exportModels` grenzt die Ausgabe im unterstützten Projektionsprofil ein.
* Beim Export hat `--dataset` Vorrang vor `--baskets` und dieses vor `--topics`. Alle tatsächlich ausgewählten Baskets müssen auch zu den übrigen Filtern passen. Sonst bricht der Auftrag ab und erhält die bisherige Ausgabedatei. ili2db 5.5.2 kann in diesem Fall mehr Daten liefern. Bei `--validate` bleibt eine Mehrfachauswahl gesperrt.
* `--defaultSrsAuth epsg` bleibt bei Modellen ohne Geometriespalten in SETTINGS und beim INI-Export erhalten. Für Geometrie ist `EPSG` erforderlich.
* Null bei `--exportFetchSize` und `--importBatchSize` entspricht der fehlenden Option. Negative Werte bleiben unabhängig vom Treiber gesperrt.
* `--exportFetchSize N` übergibt eine positive JDBC-Hinweisgrösse. Der Treiber bestimmt das tatsächliche Leseverhalten. `--importBatchSize N` bündelt bei GeoPackage und PostGIS aufeinanderfolgende INSERTs in flache Klassen ohne abhängige Schreibvorgänge. Vor einem Statementwechsel und am Basketende werden offene Batches ausgeführt. Bei 1 bleibt es beim Einzelaufruf.
* `--verbose` ergänzt den Aufruf und die ausgewählten Modellnamen. `--logtime` setzt UTC-Zeitstempel im Logfile. Die Logs enthalten keine vollständigen Verbindungsargumente.

## Textspalten und Aufzählungen

Mit `--sqlColsAsText` speichern GeoPackage und PostGIS skalare Aufzählungen als XTF-Code. Das gilt auch mit den Smart-Vorgaben, `--createEnumTabsWithId` oder `--createEnumColAsItfCode`. Lookup-Tabellen behalten ihre eigene Kodierung. Eine tatsächlich mit EXPAND abgebildete Struktur in diesem Profil wird abgewiesen. Der blosse Standardwert von `--expandStruct` verhindert die Anlage nicht.

**Einschränkung beim Originalimport mit `--createEnumTxtCol`.** Bei Enum23b in Verbindung mit Textspalten lässt ili2gpkg 5.5.2 den Fachwert von `attr1b` trotz Erfolgsmeldung weg. ili2pg meldet einen fehlenden Parameter. interlis-db schreibt alle Fachwerte. Beide Werkzeuge können diesen Bestand lesen. Ein verlorener Wert lässt sich aus einem unvollständigen Originalbestand nicht zuverlässig rekonstruieren.

## Repositorys und Profile für GeoPackage und PostGIS

* Identische Wiederholungen von `--models` und `--dataset` werden akzeptiert. Widersprüchliche Werte und wiederholte Verbindungs- oder Ausgabeparameter sind Fehler. Bei mehrfacher Angabe von `--modeldir` gilt wie bei 5.5.2 die letzte vollständige Suchliste.
* Gemeinsame Argumentlisten dürfen inaktive Schalter enthalten. Die reine Schemaanlage ignoriert `--importTid`, `--importBid`, `--dataset` und `--disableValidation`. Beim Import in ein vorhandenes Schema bleiben `--createTidCol`, `--createBasketCol` und `--exportTid` wirkungslos, beim Export `--createTidCol`, `--createBasketCol`, `--importTid` und `--importBid`. Der kombinierte Import ignoriert `--exportTid` und legt die angeforderten ID-Spalten an. Bei deaktivierter Validierung ist `--disableAreaValidation` inaktiv. `--logtime` allein legt keine Datei an.
* `--modeldir` nimmt eine mit Semikolon getrennte Liste entgegen. Ohne Angabe sucht der Starter lokal beim letzten lokalen Eingabepfad und im Arbeitsverzeichnis. `%XTF_DIR` und `%JAR_DIR` können auch Unterverzeichnisse enthalten. `%ILI_FROM_DB` steht für das gespeicherte Modell eines bestehenden Schemas. Anders als beim Original gibt es keinen impliziten Zugriff auf ein öffentliches Repository.
* Ein vorhandener Index `ilimodels.xml` steuert die Auswahl. Ohne Index sucht der Starter lokal zuerst `Name.ili`, dann eine eindeutige Modelldeklaration. Für explizite HTTP(S)-Repositorys nutzt er den Repository-Client des Compilers. `--proxy HOST --proxyPort PORT` gilt pro Aufruf. Der Standardport ist 80.
* `ilidata:ID` ist für XTF-Eingaben, `--metaConfig` und `--validConfig` möglich. Der DatasetIdx16-Leser des Transfer-SDK löst lokale oder über HTTPS geladene `ilidata.xml` auf. INI benötigt genau eine Datei, XTF kann mehrere Dateien umfassen. Bei fehlender, unpassender oder mehrdeutiger Zuordnung scheitert der Auftrag. Netzwerkdateien werden nur für die Laufzeit des Auftrags bereitgestellt.
* `--metaConfig job.ini` liest UTF-8. Unter `[ch.ehi.ili2db]` stehen Optionsnamen ohne Bindestriche. `[CONFIGURATION]` unterstützt `baseConfig`, `ch.interlis.referenceData` und `org.interlis2.validator.config`. Die Kommandozeile gewinnt vor der direkten Datei und den anschliessend der Reihe nach gelesenen Basisdateien. Relative lokale Pfade beziehen sich auf das Arbeitsverzeichnis. Verbindungen, Löschschalter, Skripte und Plugins sind in diesem Profil gesperrt. Nur vertrauenswürdige Konfigurationen verwenden.
* `--exportMetaConfig --metaConfig ziel.ini` schreibt ein Schema-Profil aus SETTINGS über eine temporäre Datei. Optional ergänzt `--models` die Modellliste. Ein ausdrücklich angegebenes `--validConfig` wird als lokaler Name oder ilidata-Kennung unter `org.interlis2.validator.config` eingetragen. Der Meta-Export lädt diese Quelle nicht. Der Export enthält keine Zugangsdaten. Wie das Original schreibt er `disableValidation=true`. Vor Verwendung für einen Datenimport die Prüfeinstellung ausdrücklich wählen. Das INI-Profil ist keine vollständige Sicherung der Abbildung.
* `--dbparams jdbc.properties` liest UTF-8 im Java-Properties-Format. Bei GeoPackage ist `busy_timeout` zulässig. Bei PostgreSQL sind es `user`, `password`, `ApplicationName`, `connectTimeout`, `loginTimeout`, `socketTimeout`, `prepareThreshold`, `defaultRowFetchSize`, `tcpKeepAlive`, `reWriteBatchedInserts`, `ssl`, `sslmode`, `sslrootcert`, `sslcert` und `sslkey`. `--dbusr` und `--dbpwd` gehen vor. `--idSeqMin` und `--idSeqMax` setzen positive, aufsteigende Grenzen bei der Neuanlage einer PostgreSQL-Sequenz. GeoPackage prüft die Schreibweise als vorzeichenbehaftete 64-Bit-Ganzzahl. Die Grenzen haben dort wie bei 5.5.2 keine Wirkung.

### Smart-Mapping mit einem exportierten Profil wiederherstellen

Bei der Wiederanlage mit interlis-db soll die in SETTINGS gespeicherte Abbildung erhalten bleiben.
Beispielsweise erzeugt `--noSmartMapping --coalesceJson --expandStruct` für die Unterklasse
`Assoc1.Test.ClassA1b` eine eigene Tabelle `classa1b`. Damit die Wiederanlage diese Tabelle
ebenfalls anlegt, schreibt `--exportMetaConfig` unter anderem folgende Zeilen in dieser Reihenfolge.

```ini
[ch.ehi.ili2db]
noSmartMapping=true
coalesceJson=true
expandStruct=true
```

`noSmartMapping=true` setzt die Vorgaben zurück. Das ist auch bei Smart1 und Smart2 nötig,
wenn nur einzelne Transformationen aktiv sind. Beim Bearbeiten der INI diesen Eintrag vor
den einzelnen Abbildungsschaltern belassen. Ein Wert von `false` allein schaltet eine
bereits aktive Smart-Vorgabe nicht aus.

**Bewusste Abweichung von ili2db 5.5.2.** interlis-db schreibt `expandStruct` und
`coalesceJson` getrennt und erhält die Kombination mit `noSmartMapping`. Der Export
von 5.5.2 kann diese Information verlieren. Bestehende Profile bleiben lesbar. Fehlende
Angaben lassen sich aus einer alten INI allein nicht sicher rekonstruieren.
Für die Wiederanlage mit dem Original den ursprünglichen Schemaimport-Aufruf aufbewahren.
Im Beispiel verwendet ili2gpkg 5.5.2 selbst mit der ergänzten INI wieder Smart1.

## Prüfung und Protokolle

`--metaConfig` und `--exportMetaConfig` gehören zur ili2db-Schnittstelle.
Die native CLI verwendet allein [`--config`](database.md#gemeinsame-validator-konfiguration).
Dieselbe Validator-Datei lässt sich hier mit `--validConfig` oder im Auftragsprofil mit
`[CONFIGURATION]` und `org.interlis2.validator.config=file:checks.ini` angeben.
Auch `[ch.ehi.ilivalidator]` mit `config=file:checks.ini` ist möglich.
Beide Einstiege unterstützen UTF-8 mit und ohne BOM. Bei `--validConfig` entscheidet
der erste Schlüssel, ob eine separate ili2db-Regeldatei vorliegt. Alle übrigen
Validator-Profile löst der Validator auf. Mischformen sind ungültig.
Bei der Schemaanlage oder abgeschalteter Validierung bleiben die lokalen Dateien
eines geerbten Validator-Profils einschliesslich Basisdateien und weiterer
Verweise vor Überschreiben geschützt. Ihre Prüfeinstellungen werden nicht angewendet.

Die Kommandozeile hat Vorrang. Ein `file:`-Verweis ist relativ zum Ort der
INI. Innerhalb einer Validator-INI gilt das auch für einfache Dateinamen.
Im ili2db-Auftragsprofil beziehen sich einfache Pfade auf das Arbeitsverzeichnis.
Indirekte Verweise in Auftragsprofilen dürfen keinen Download starten.

Exportierte Profile enthalten auch Einstellungen, die nur bei der Schemaanlage
wirken. Auf bestehenden Datenbanken gelten die gespeicherten Zuordnungen.
Bei Import und Export bleibt ein geerbtes `disableValidation=true` wirksam
und löst eine Warnung aus. `--disableValidation=false` aktiviert die Prüfung.
`--validate` prüft immer und meldet ein ignoriertes `disableValidation=true`
aus der INI. Ein explizites `--validate --disableValidation` ist widersprüchlich
und wird abgewiesen. Bei `--replace` und `--delete` muss der Name des Datensatzes
auf der Kommandozeile stehen.

Für separate ili2db-Regeldateien unterstützt `--validConfig` weiterhin `multiplicity` und `type` für qualifizierte Attribute sowie `multiplicity` unter `[PARAMETER]`. Werte sind `on`, `warning` und `off`. `type` gilt für Textlänge und Zeichensatz, Namen, URI, Wertebereich, Enum, zeitliche und formatierte Werte. Speicherregeln, Identitäten und Referenzen bleiben verbindlich. Alle Meldungen werden ausgewertet, einschliesslich derjenigen ausserhalb der begrenzten Liste der Beispiele.

```ini
[Places.Data.Item.Amount]
type=warning
```

`--forceTypeValidation` lässt nur die Lockerung von Multiplizitäten zu. `--disableAreaValidation` nimmt AREA-Überlappungen aus der Fehlerwertung. `--skipGeometryErrors` und der alte Alias `--skipPolygonBuildingErrors` betreffen degenerierte Segmente, ungültige Bögen, offene Ringe, Selbstüberschneidungen, aussenliegende Löcher und getrennte Innenräume. Die drei zugehörigen globalen INI-Parameter werden wie in 5.5.2 durch die Aufrufvorgaben ersetzt. Der Starter weist darauf hin. `--disableValidation` lässt sich nicht mit einem zusätzlichen Prüfprofil kombinieren.

`--xtflog DATEI` schreibt ein IliVErrors-Protokoll in XTF 2.3 mit Meldungstyp und Abschlusssignal. `--trace` nennt Auftrag und Modellherkunft. SQL und Verbindungsparameter werden nicht ausgegeben. Die Logs beginnen nach erfolgreicher Auflösung des Auftrags. Fehler in der Argument- oder Profilauflösung erscheinen auf stderr. Textlog und XTF-Log benötigen getrennte Ziele, auch gegenüber Datenbank, Eingaben und Export.

Die [Vergleiche der Betriebsoptionen](../development/parity-l/README.md) und der [Optionsnachweis](ili2db-process.md) zeigen die unterstützten Kombinationen und Ausnahmen.

## Bestehende Daten in GeoPackage und PostGIS ändern

**Achtung, `--import --deleteData` leert die Fachdaten des gesamten Schemas einschliesslich aller Baskets und Datensätze.** `--dataset` benennt den neuen Datensatz. Topic- und Basketfilter beschränken nur die eingehende Lieferung. Für den Austausch eines einzelnen Datensatzes `--replace` verwenden.

| Aufruf | Wirkung |
|---|---|
| `--import --doSchemaImport` | Legt das Schema an, verwendet die gespeicherte Abbildung oder ergänzt neue Modelle in derselben Transaktion wie der Import. Bei einer bestehenden GeoPackage-Datei ist ein verwaltetes Schema erforderlich. |
| `--update --dataset NAME` | Ändert die ausgewählten Baskets und erhält passende Objekt- und Basket-IDs. Ohne `--importBid` ist eine stabile Basket-OID erforderlich. Ohne `--importTid` behalten erkannte Objekte ihre gewöhnliche TID, neue erhalten keine gespeicherte TID. |
| `--replace --dataset NAME` | Ersetzt den ganzen Inhalt des Datensatzes. `--topics` und `--baskets` filtern die neue Lieferung. Ohne `--models` gilt der XTF-Header. |
| `--delete --dataset NAME` | Löscht genau diesen Datensatz. Ohne `--models` ergeben sich die Modelle aus seinen Baskets. Topic- und Basketfilter sind gesperrt. |
| `--import --deleteData` | Verlangt vollständige Modellabdeckung und bei explizitem Datensatznamen einen noch freien Namen. Importhistorie, Metadaten und Schlüsselvergabe bleiben erhalten. Nur direkt auf der Kommandozeile verfügbar. |
| `--schemaimport --deleteData` | Legt ein fehlendes Schema an oder prüft den gebundenen Bestand. Bestehende Daten bleiben erhalten. |

Bei Replace und beim Leeren vor dem Import muss mindestens ein ausgewählter Basket eintreffen. Bei einem Fehler oder Abbruch vor dem Commit wird der Auftrag einschliesslich der Skriptänderungen zurückgerollt. Die [Vergleiche mit ili2db 5.5.2](../development/parity-k/README.md) zeigen auch die bewusst strengeren Abbruchbedingungen.

## DuckDB

Die [Freigabe für DuckDB](../development/parity-v/README.md) umfasst die geprüften XY-Aufträge für Punkte, Linien, Flächen und ihre Mehrfachgeometrien sowie die beschriebenen Fälle für Namen, Enumerationstabellen und Verknüpfungen. Die [Optionsliste](ili2duckdb-5.5.2.md) verzeichnet Prozessnachweise für alle 104 berücksichtigten Namen und acht Ausschlüsse. Die [Wechseltests](../development/parity-ae/README.md) prüfen jeweils konkrete Kombinationen. Sie unterscheiden zwischen gespeicherten Einstellungen und tatsächlich erzeugten SQL-Bedingungen.

Bei der Anlage stehen auch `--nameByTopic`, `--t_id_Name`, `--nameLang`, `--createNlsTab` und `--iliMetaAttrs` zur Verfügung. Die [CRS-Auswahl](#referenzsysteme) ist mit `--altSrsModel` und `--exportCrsModels` für 2.3 sowie `--domains` für 2.4 geprüft. `--exportMetaConfig` schreibt auch einen abweichenden Namen der ID-Spalte. `--dbparams` akzeptiert bei DuckDB ausschliesslich die positive Ganzzahl `threads`. Beim ZIP-Import ist `--attachmentsPath` möglich.

`--createscript` und `--dropscript` schreiben transaktionale SQL-Dateien für DuckDB. Vor der Ausführung die Erweiterung spatial laden. Nach dem Löschen die Verbindung schliessen und für die erneute Anlage eine neue öffnen, damit DuckDB die Abhängigkeiten der Sequenz freigibt.

Für die Schemaanlage ist `--strokeArcs` erforderlich. Bögen werden linearisiert. `--createGeomIdx` legt R-Tree-Indizes an. `--createFkIdx` erzeugt zusätzliche Indizes. **Auch mit `--createFk` entstehen wie beim Original keine physischen Fremdschlüssel.** Für XYZ kann die Referenz beim Import die Höhe verlieren. Der Ersatz lehnt diese Geometrien ab.

Ohne `--dbschema` gilt `main`. In einer bestehenden Datei kann ein weiteres Schema angelegt werden. Bei einem vorhandenen ili2db-Layout bindet der Starter den gespeicherten Bestand. Wiederholtes `--schemaimport` bindet unveränderte Modelle und kann unabhängige Modelle ergänzen. Das gilt auch für `--import --doSchemaImport`. Geänderte Modelltexte und widersprüchliche explizite Optionen führen zum Abbruch. Die Sequenzgrenzen `--idSeqMin` und `--idSeqMax` gelten nur für eine Neuanlage. Bei einer konkurrierenden Schreibsitzung den Auftrag nach Freigabe der Datei erneut starten.

`--deleteData` beim Import entfernt die bisherigen Daten der vollständigen Modellauswahl. `--importBatchSize` ist auf flache Klassen beschränkt. Bei `--metaConfig` werden die wirksamen Schemaeinstellungen ohne den lokalen Dateinamen gespeichert. Das Original kann im Test seine eigene Array23-Lieferung nicht exportieren. SQL-Arrays bleiben daher ausgeschlossen.

Das ZIP `ili2duckdb-5.5.2.zip` enthält den Starter mit demselben Namen und der Endung `.jar`. Das [XY-Profil](../architecture/database-backends.md#duckdb-als-eingeschränktes-drittes-profil) benötigt die vorinstallierte DuckDB-Erweiterung spatial für Version 1.5.2. Beispiel für eine neue Datei mit den [Testdaten](../../interlis-db/src/dbTestSupport/resources/Places.ili) und [XTF](../../interlis-db/src/dbTestSupport/resources/Places.xtf) im Arbeitsverzeichnis.

```sh
java -jar ili2duckdb-5.5.2.jar --schemaimport --dbfile places.duckdb --dbschema survey \
  --modeldir . --models Places --noSmartMapping --strokeArcs --sqlEnableNull --defaultSrsCode 2056 Places.ili
java -jar ili2duckdb-5.5.2.jar --import --dbfile places.duckdb --dbschema survey --models Places Places.xtf
java -jar ili2duckdb-5.5.2.jar --export --dbfile places.duckdb --dbschema survey --models Places out.xtf
```

## Grenzen und offene Differenzen

Die [Gegenproben nach AE](../development/parity-after-ae/README.md) zeigen zusätzliche Grenzen. Für Assoc1 mit `--createTypeDiscriminator --createMandatoryChecks` ist der Wechsel inzwischen bei Smart1 und Smart2 geprüft. Eine zusätzliche ATTRNAME-Zeile für eine Pflichtprüfung darf keine weitere physische Referenzspalte bezeichnen.

**Array24 mit `--sqlColsAsText`.** Bei direkten Listen skalarer Werte speichert ili2gpkg 5.5.2 nur den ersten Wert. interlis-db lehnt mehrwertige Eingaben deshalb ab. Es liest tatsächlich gespeicherte Einzelwerte ohne Ergänzungen. Alte JSON-Arrays in solchen Spalten sind mehrdeutig und führen zum Abbruch. Auf PostGIS verweigert interlis-db das Schreiben nichtleerer direkter Skalarlisten in diesem Profil. Leere Listen und Referenzlisten bleiben verwendbar. Für mehrwertige Listen das Schema ohne `--sqlColsAsText` erzeugen.

**Exportierte INI vor der Wiederverwendung prüfen.** Mit `disableValidation=true` in der INI hat ili2gpkg 5.5.2 selbst bei `--validate` einen zu langen Text akzeptiert. interlis-db führt bei `--validate` die Prüfung auch mit diesem Profil aus. Für einen geprüften Export `--disableValidation=false` setzen. Die [Negativprobe](../development/parity-after-ae/README.md#bestehende-skripte) beschreibt die getesteten Aufrufe.

- Der [Werkzeugwechsel mit 89 XTF-Lieferungen](../development/parity-s/README.md) zeigt die Grenzen für GeoPackage und PostGIS. Ein zweiter Punkt in einer einzelnen BAG-Geometriespalte führt zum Rollback. MultiSurfaceArea24 ist bei aktiver Prüfung in beiden Richtungen lesbar. Bei ExpandStruct24a im angeglichenen Profil kann das Original die Daten nicht zurücklesen. Der Bericht nennt auch Unterschiede bei XML-Fragmenten und geerbten Geometrien.
- Der Prozessvergleich umfasst zwei feste Profile. Weitere Modelle, Einstellungen und Kombinationen brauchen eigene Nachweise. Unbekannte Optionen, nicht freigegebene Wiederholungen und nicht unterstützte Kombinationen werden vor der Mutation abgewiesen. Die native CLI behält ihre eigenen Defaults und ihre bisherigen Unterbefehle.
- Keine GUI bei leerem Aufruf. Bei einem fehlgeschlagenen kombinierten Import veröffentlicht interlis-db kein GeoPackage. Die Referenz kann einen leeren Container hinterlassen. Bei einem fehlgeschlagenen Export mit `--exportTid` hat 5.5.2 in beiden Datenbanken eine bestehende XTF-Datei überschrieben. interlis-db ersetzt das Ziel bewusst erst nach vollständigem Erfolg. [DistributionInteropTest](../../interlis-db/src/dbInteropTest/java/guru/interlis/db/DistributionInteropTest.java) sichert beide Beobachtungen mit vorbelegten Dateien.
- Logtexte und Diagnoselisten sind kürzer als beim Original. Die Prüfung verwendet Speicher im JVM-Prozess. Offene Prüfungen führen zum Fehler. Beim Transfer mit den kompatiblen Startern bleibt ein fehlender Modellkontext für uneingeschränkte CLASS- und ATTRIBUTE-Werte als Warnung sichtbar. `--validate` bleibt strikt. Für Updates wird die Lieferung geprüft. Die SQL-Prüfungen des Endbestands ersetzen keine vollständige fachliche Prüfung zurückbehaltener Baskets.
- Remote-Zugriff nur über explizite Repositorys. ITF und GML sind ausgeschlossen.

### Geprüfte Sonderfälle der Abbildung

Die [Gegenproben](../development/testing.md#etappe-p) enthalten verfeinerte Rollen in vererbten n:m-Assoziationen, Textspalten mit Enum-Tabellen sowie übersetzte Modelle mit reservierten Strukturnamen. Bei `--createUnique --multiSrs` gilt die Eindeutigkeit je CRS. PostGIS verwendet dafür den Binärwert der Geometrie. Mehrere unabhängig wählbare CRS-Domänen im selben Schlüssel sind nicht unterstützt.

### SQL-Namen und Übersetzungen

Bei GeoPackage und PostGIS verwendet `--disableNameOptimization` Modell und gegebenenfalls Thema als Präfix. `--maxNameLength 20` kürzt Namen nach der Referenzregel. Das geprüfte Profil akzeptiert 16 bis 60 Zeichen. Die Begrenzung betrifft die erzeugten Namen, technische Bezeichner und angehängte Kollisionsnummern können länger sein. Bei einer Ergänzung erbt der Starter die gespeicherten Einstellungen. Widersprechende explizite Angaben führen zum Abbruch.

`--nameLang 'de;it'` bevorzugt deutsche Namen und sucht fehlende Übersetzungen auf Italienisch. Die Pfade in CLASSNAME und ATTRNAME bleiben auf das Originalmodell bezogen. Beim Import und Export gelten die gespeicherten SQL-Namen. `--createNlsTab` schreibt die Beschriftungen einschliesslich der verschachtelten Enum-Elemente in T_ILI2DB_NLS. Eine weitere Übersetzung in derselben ILI-Datei kann Beschriftungen beitragen, ohne das Speichermodell zu erweitern.

`--iliMetaAttrs datei.toml` unterstützt lokale UTF-8-Dateien mit Modellpfaden als Abschnitten und einzelnen Textwerten. Zum Beispiel kann der Abschnitt `["Simple23.TestA.ClassA1"]` die Zeile `ili2db.dispName="Haus"` enthalten. Eine Deklaration im Modell hat Vorrang. Das Profil unterstützt keine externen Änderungen von `CRS`, `ili2db.mapping` oder `ili2db.oid`. Beim erneuten Aufruf bleiben bestehende Einträge erhalten. Die externe Datei wird nicht im Modelltext gespeichert.

Eine Reservierung in CLASSNAME ersetzt keine physische Tabelle. Benötigt ein Zusatzmodell die nachträgliche Materialisierung eines reservierten Strukturtyps oder neue Eigentümerspalten in einer bestehenden Tabelle, bricht der Starter vor der Änderung ab. Im GeoPackage-Vergleich mit `UseStruct23` meldete das Original Erfolg und hinterlegte `item_info` in ATTRNAME, obwohl die Spalte in `struct` fehlte. Der Ersatz vermeidet diesen inkonsistenten Zustand.

### Referenzsysteme

Die Auflösung verwendet zuerst das explizite Referenzsystem der Domäne, dann den Eintrag ihres Modells in `--modelSrsCode 'A=2056;B=21781'`, zuletzt `--defaultSrsCode`. Beim Lesen gelten die gespeicherten Einstellungen. Für alternative Spalten unterstützt `--multiSrs` ein Paar strukturgleicher 2.3-Modelle mit flachen oder innerhalb desselben Topics abgeleiteten Klassen über `--altSrsModel A=B` bei Anlage mit `--models A`. Beim Export wählen `--exportCrsModels B` bzw. in 2.4 `--domains 'M.Coord=M.Coord_LV95'` vorhandene Werte aus. Mehrere Domänenbindungen werden durch Leerzeichen getrennt.

Diese Optionen transformieren keine Koordinaten. Die Auswahl muss zu den belegten Spalten der exportierten Baskets passen. Wo 5.5.2 beim Wechsel eine Geometrie auslassen kann, bricht interlis-db den Export ab. Mit `--baskets` lässt sich die Auswahl eingrenzen. Siehe [Gegenproben](../development/testing.md#etappe-r).

### Ringkontakte und Referenzen

Bei XTF bleiben die Stützpunkte mit und ohne `--disableBoundaryRecoding` erhalten. Für die Prüfung berücksichtigt der kompatible Starter exakte Kontakte eines Innenringpunkts mit einer geraden Aussenkante. Bögen werden dabei nicht verändert. `--skipReferenceErrors` ist mit Warnung zulässig. Später gelieferte Ziele werden aufgelöst. Fehlende und mehrdeutige SQL-Ziele führen auch bei diesem Schalter zum Abbruch. Die [ausgeschlossenen Rückwege](../development/parity-s/README.md) betreffen unter anderem mehrere Punkte in Attr8 und die geerbten Geometrien von ClassAp.

### SQL-Skripte, Anhänge und Folgeimporte

`--schemaimport --createscript create.sql --dropscript drop.sql` legt das Schema an und erzeugt die gewählten UTF-8-Dateien. Beide Optionen funktionieren auch einzeln und mit `--import --doSchemaImport`. Nur bei Neuanlage auf einer leeren Datenbank verwenden. Der Erstellungsauftrag verwendet die DDL der Anlage und die frisch geschriebenen Metadaten vor einem allfälligen Post-Skript. Das SQL enthält den Modelltext und setzt bei PostgreSQL dieselben Erweiterungen und denselben Schemanamen voraus. Mit einem SQL-Client ausführen, der bei Fehlern abbricht. Der Rückbau entfernt die Tabellen des Auftrags, die Sequenz bzw. die GeoPackage-Registrierungen und räumlichen Indizes. Das PostgreSQL-Schema und die gemeinsamen GeoPackage-Kataloge bleiben erhalten. Fremde Abhängigkeiten vor dem Rückbau prüfen.

`--import lieferung.zip` genügt für genau eine XTF ohne Beilagen. Bei weiteren Dateien muss ein Ziel angegeben sein. `--import --attachmentsPath archiv lieferung.zip` übernimmt eine lokale ZIP-Datei mit genau einem XTF und optionalen Beilagen. Die Ablage verwendet `archiv/<XTF-Dateiname>-<erste Basket-ID>/` und erhält die relativen Pfade. Der zugehörige Schlüssel steht in `T_ILI2DB_BASKET.attachmentKey`. Bei mehreren Baskets derselben Datei bleibt er gleich. Maximal 10 000 Einträge und 2 GiB entpackte Daten sind möglich. Die Auswahl einzelner Baskets oder Topics innerhalb einer ZIP-Datei ist ausgeschlossen. Eine gewöhnliche XTF-Datei erzeugt keine Beilagen.

**Bewusste Grenzen.** SQL-Dateien und Ablageverzeichnisse für einen Schlüssel müssen neu sein. Bei einem Fehler vor dem Commit entfernt der Starter die selbst erzeugten Ausgaben und rollt die Datenbankänderung zurück. Dateisystem und Datenbank haben keine gemeinsame Transaktion. Nach einem Prozessabsturz vor der Erfolgsmeldung müssen die Dateien und der Datenbankstand geprüft werden. Der Starter überschreibt fremde Dateien auch beim Wiederholen des Auftrags nicht.

In der MetaConfig kann `ch.interlis.referenceData` mehrere, mit Semikolon getrennte XTF-Quellen bezeichnen. Sie laufen vor der eigentlichen Lieferung in derselben Transaktion. Bei `ilidata:` gewinnt das erste Repository, das die gesuchte ID enthält. Eine Mehrdeutigkeit innerhalb dieses Katalogs ist ein Fehler. Für XTF 2.3 liest interlis-db bei aktivierter Validierung die modellgebundenen UUID-OIDs vorab und ordnet externe Referenzen dem Zielbasket zu. Ein ausdrücklich angegebener falscher BID wird nicht ersetzt.

Beim Import mit einer über `--exportMetaConfig` gewonnenen Datei **`--disableValidation=false`** angeben, wenn die fachliche Prüfung aktiv bleiben soll. Sonst wirkt das exportierte `disableValidation=true` auch bei fehlerhaften Daten. Der Starter gibt in diesem Fall eine Warnung aus. Beim Import in einen bestehenden Bestand gelten die gespeicherten Schemaeinstellungen. [Gegenproben](../development/testing.md#etappe-t) prüfen die Wiederverwendung und die Kombination mit `--validConfig`.

## Modellwahl und XTF-Header

Bei `--import --doSchemaImport` bestimmt der XTF-Namensraum die INTERLIS-Sprachversion für die Auswahl im Modellindex, auch für importierte Modelle. Die Modellversion im Header ist davon unabhängig. Der kompatible Starter liest auch die historischen 2.4-Dateien mit `SENDER` und `VERSION="2.3"` am Header. Die native CLI behält das strikte Headerformat.

Bei einem vorhandenen Bestand liefern die gespeicherten Modellquellen die Abhängigkeiten. Zusätzliche Deklarationen aus derselben Datei benötigen keine eigenen Fachtabellen. Baskets und Objekte müssen zum gebundenen Modell passen. Eine einzelne leere SurfaceStructure in einer zusammengefassten MultiSurface ergibt wie beim Original SQL `NULL`.

### Externe Referenzen in Teillieferungen

Bei getrennten Lieferungen und beim Export einzelner Datensätze stellt interlis-db dem Dataset-Validator benötigte externe Zielobjekte aus der laufenden Transaktion als Referenzdaten bereit. Für die Auflösung müssen die Zielkennungen gespeichert sein. Eine in XTF 2.3 fehlende Ziel-BID kann aus der Lieferung oder dem gespeicherten Ziel stammen. Eine mitgelieferte BID bleibt verbindlich. Das gilt auch für einfache topicübergreifende 1:1-Beziehungen mit lokaler Besitzerrolle. Bei gemischten Übersetzungen von XTF 2.3 bestimmt der Basket die Ausgabesprache. Die SQL-Zuordnung verwendet die Originaldeklaration.

### CHBase und externe Textverweise

Bei einer mehrsprachigen Pflichtangabe bleibt die einzelne Sprachspalte nullable. Die Grundspalte enthält den Text ohne Sprachangabe. Die übrigen Spalten verwenden die Suffixe `_de`, `_fr`, `_rm`, `_it` und `_en`. Bei einer lokalisierten Pflichtangabe ist der Text Pflicht und die Sprache optional. Die V2-Abbildung umfasst auch URI. Bei einem BAG in XTF 2.4 schreibt das Transfer-SDK ein Feldelement pro Eintrag. ili2db 5.5.2 gruppiert die Einträge beim Schreiben und liest beide Schreibweisen. Für eigene explizit markierte Strukturen mit `Language: TEXT*2` bleibt der Sprachwert Text. Bei expliziter Modellauswahl können reine Headerdeklarationen in XTF 2.3 ausserhalb der ausgewählten Modelle liegen. Alle Basket- und Objekttypen müssen weiterhin gebunden sein.

Der DB-Adapter wählt das Compilerprofil `ili2db-5/v1`. In einem abstrakten Topic darf eine abstrakte Struktur mit genau einer externen Referenz auf eine abstrakte Klasse desselben Topics als Katalogvorlage dienen. Beim konkreten Einsatz prüft der Compiler das wirksame Referenzziel. Das Standardprofil des Compilers bleibt unverändert.

Für `--sqlExtRefCols` darf ein externes Ziel ausserhalb der Datenbank liegen. Die Validierung meldet in diesem Fall die offene Prüfung der Textreferenz. Ob ein solches Ziel existiert und wie viele Verknüpfungen es insgesamt besitzt, lässt sich aus dieser Lieferung allein nicht feststellen. Diese Ausnahme gilt nicht für als SQL-Schlüssel gespeicherte Referenzen. Bei einem INTERLIS-2.3-Modell mit Latin-1-Kopfkommentar und reinem ASCII-Modellteil liest interlis-db auch die alte Kommentarkodierung. Sonstige ungültige UTF-8-Modellquellen werden mit Dateinamen gemeldet.
