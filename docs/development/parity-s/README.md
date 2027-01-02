# Etappe S · XTF-Austausch mit ili2db 5.5.2

Die [neue Messreihe](transfer.csv) folgt dem [Versuchsaufbau von J](../parity-j/README.md). Sie hält die beiden zusätzlichen Profile ohne Validierung separat. Je Kombination von Anbieter, Profil und Lieferung erzeugen beide Werkzeuge je zwei Datenbanken. Jeder Importeur schreibt in eine davon, beide Leser exportieren den Bestand. Die Vergleichsregeln sind unverändert.

| Ergebnis für die 306 Varianten mit erfolgreichem Referenzimport und aktiver Prüfung | Anzahl | Entscheidung |
|---|---:|---|
| Gleiche Werte in beiden Richtungen | 297 | Gleichwertig im gemessenen Profil |
| BagOfPrimTypes24 und ListOfPrimTypes24 mit zwei Punkten in Attr8 | 8 | Ausgeschlossen |
| MultipleGeomAttrsExtendedClass_a im angeglichenen GeoPackage-Profil | 1 | Rückwechsel ausgeschlossen |

## Die 13 Fälle aus J

* **Vier Ringkontakte.** MultiSurfaceArea24 verwendet einen Punkt des Innenrings auf einer geraden Aussenkante. In der Prüfansicht wird die Kante an diesem Punkt geteilt. Der Test vergleicht alle Koordinaten einschliesslich Z und Reihenfolge nach dem Schreiben und Lesen. Auch mit `--disableBoundaryRecoding` bleiben die Werte unverändert. Eine Verschiebung von 70000.666 auf 70000.777 erzeugt eine echte Kreuzung. Beide Werkzeuge melden einen Fehler, akzeptieren die Lieferung mit `--skipGeometryErrors` und weisen sie mit zusätzlichem `--forceTypeValidation` ab. Die normale Prüfung bleibt aktiv.
* **Acht Punktlisten.** Die Ablage von Attr8 im gemeinsamen Profil hat Platz für einen Punkt. Auf dem Originalbestand liefern beide Leser genau einen zurück. Der zweite kann daraus nicht rekonstruiert werden. interlis-db weist das Schreiben beider Punkte zurück und rollt den Auftrag zurück. Eine andere physische Ablage würde den Rückweg mit dem Original nicht lösen. Die zwei XML-Fragmente in Attr5 stimmen nach dem Parsen überein. Diese Aussage gilt nur für Attr5.
* **Ein Rückwechsel.** interlis-db erhält die geerbte Linie und Fläche von ClassAp. Der Originalexport lässt beide auf demselben Bestand aus. Ein späterer Import dieses Exports würde die Werte verlieren. Der Vergleich prüft beide Geometrien direkt gegen die Eingabe.

Ausserhalb der 306 Fälle scheitert ExpandStruct24a im angeglichenen Profil beim Original wegen `farben0_t_type`. Es bleibt von der Austauschzusage ausgeschlossen.

Die [drei bewussten Kompatibilitätsausnahmen](../../usage/database.md#bewusste-kompatibilitätsausnahmen-zu-ili2db-552)
gelten für die acht Sammlungsfälle, den Geometrieexport und die beiden
ExpandStruct-Varianten. Der Befund `XML-Text` betrifft dieselben acht
Sammlungsfälle und erhöht die Anzahl der Varianten nicht.

## Gegenprobe zu Attr5

Die [Referenzdaten von ili2db 5.5.2](https://github.com/claeis/ili2db/tree/4607cc3a1171ed8a885ed83076c197a12559b41f/test/data/ListOfBagOfPrimTypes24)
enthalten in `Attr5` die Elemente `MIDEPS` und `WOROLF`. In beiden XTF-Dateien
für diese Gegenprobe nur das zweite `Attr8` entfernen. So können beide
Importer die Lieferung speichern. Bei `ListOfPrimTypes24` ist `Attr5` eine
LIST, `Attr8` bleibt wie bei `BagOfPrimTypes24` ein BAG.

Historische Gegenprobe vor der Reader-Korrektur mit ili2gpkg 5.5.2 und dem [publizierten GeoPackage-ZIP von interlis-db](https://github.com/edigonzales/interlis-db/actions/runs/53212559421)
auf JDK 25. Pro Modell zwei frische Standardschemata mit ili2gpkg anlegen,
je eines mit jedem Werkzeug befüllen und beide Bestände mit beiden Werkzeugen
exportieren. In allen acht Exporten bestimmte der Exporteur die Darstellung.
interlis-db schrieb Kindelemente, ili2gpkg maskierten Text.

Für den Rückweg beide Exporte des mit ili2gpkg befüllten Bestands jeweils
mit beiden Importern in neue GeoPackages einlesen und die beiden Werte in
`classa1_attr5` prüfen. Alle acht Importe meldeten Erfolg.

| XTF aus | Wiederimport mit ili2gpkg | Wiederimport mit interlis-db |
|---|---|---|
| interlis-db | Beide XML-Elemente | Beide XML-Elemente |
| ili2gpkg | Beide XML-Elemente | Beide Werte als maskierter Text, auch beim erneuten Export |

Der [Matrixvergleich](../../../tools/compare_xtf.py) parst den maskierten
Inhalt für diese beiden Beispiele ein zweites Mal. Das belegt, dass die
Fragmente rekonstruierbar sind. Es belegt weder dieselbe XML-Struktur im
Transfer noch einen verlustfreien Wiederimport.

### Wiederimport mit korrigiertem XTF-2.4-Reader

Die Gegenprobe mit je einem Punkt in `Attr8` wurde für beide Modelle mit
ili2gpkg und ili2pg 5.5.2 wiederholt. Nach dem Import des maskierten
Referenzexports enthält `classa1_attr5` auf beiden Systemen zwei XML-Fragmente.
Der Export mit interlis-db liefert `MIDEPS` und `WOROLF` als Elemente ohne
Namensraum und bewahrt bei der LIST ihre Reihenfolge.

[ScalarCollectionInteropTest](../../../interlis-db/src/dbInteropTest/java/guru/interlis/db/ScalarCollectionInteropTest.java)
prüft zusätzlich LIST und BAG mit einem qualifizierten Element, Attribut
und einem kaufmännischen Und im Text. Die Tests prüfen vor dem Wiederimport
die maskierte Referenzausgabe und danach die tatsächlichen Kindelemente
im interlis-db-Export. Die Ausnahme für zwei Punkte in `Attr8` bleibt bestehen.

## Nachweis

Die [Wiederholung aus J](../parity-j/README.md#wiederholen) verwendet jetzt diese Tabelle als Sollwert. Die historische Tabelle bleibt erhalten. Der Vergleich fordert sämtliche 1 456 Versuche und prüft die Ergebnisse für beide Schemaerzeuger. `BoundaryDistributionInteropTest` ergänzt echte Kreuzungen und fehlende, doppelte sowie später gelieferte Ziele. `DirectGeometryCollectionStorageTest` prüft den Rollback von Import und Replace.

## Review und Abgrenzung

OpenCode 2.6.7 mit DeepSeek Flash prüfte den DB-Code und die Erweiterung des Transfer-SDK. Der gleiche Prüfalgorithmus gilt für `--validate` und für die laufende Prüfung beim Lesen und Schreiben. Der Austauschtest prüft in beiden Datenbanken den leeren Zustand nach jedem abgewiesenen Import. Standardwerte aus einer exportierten Konfiguration dürfen weder DuckDB-Aufträge noch Löschaufträge blockieren.

Die Korrektur prüft innerhalb eines Geometriewerts alle Ringe und Teilflächen in beiden Richtungen. Nur exakt auf einem geraden Segment liegende Punkte werden in die Prüfansicht eingefügt. Auch die Höhe muss passen. Kontakte zwischen eigenständigen Objekten und die Prüfung von Bögen verbleiben bei der Geometrie-Engine des Validators. Ein Zusammenführen unabhängiger Objekte oder das Ersetzen eines Bogens durch Geraden wäre vom geprüften Fall nicht gedeckt.

Bei GenericValueRanges24 führte die aktive Gegenprüfung zu einer weiteren Korrektur. Eine bereits fest gewählte Domäne darf im ili2db-Profil von XTF 2.4 implizit bleiben. Die Standardkonstruktoren des Transfer-SDK ändern sich nicht. Beim Export über die kompatiblen Starter enthält `ili:domains` nur die aufgeschobenen Entscheidungen.

Der Lauf für S verwendet die Transfer-Erweiterung `0a2cbdc` für feste XTF-2.4-Domänen in der CRS-Gegenprobe. Von den 153 Referenzvarianten je Anbieter sind 149 auf PostGIS und 148 auf GeoPackage gleichwertig.
