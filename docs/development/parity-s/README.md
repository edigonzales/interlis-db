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

## Nachweis

Die [Wiederholung aus J](../parity-j/README.md#wiederholen) verwendet jetzt diese Tabelle als Sollwert. Die historische Tabelle bleibt erhalten. Der Vergleich fordert sämtliche 1 456 Versuche und prüft die Ergebnisse für beide Schemaerzeuger. `BoundaryDistributionInteropTest` ergänzt echte Kreuzungen und fehlende, doppelte sowie später gelieferte Ziele. `DirectGeometryCollectionStorageTest` prüft den Rollback von Import und Replace.

## Review und Abgrenzung

OpenCode 2.6.7 mit DeepSeek Flash prüfte den DB-Code und die Erweiterung des Transfer-SDK. Der gleiche Prüfalgorithmus gilt für `--validate` und für die laufende Prüfung beim Lesen und Schreiben. Der Austauschtest prüft in beiden Datenbanken den leeren Zustand nach jedem abgewiesenen Import. Standardwerte aus einer exportierten Konfiguration dürfen weder DuckDB-Aufträge noch Löschaufträge blockieren.

Die Korrektur prüft innerhalb eines Geometriewerts alle Ringe und Teilflächen in beiden Richtungen. Nur exakt auf einem geraden Segment liegende Punkte werden in die Prüfansicht eingefügt. Auch die Höhe muss passen. Kontakte zwischen eigenständigen Objekten und die Prüfung von Bögen verbleiben bei der Geometrie-Engine des Validators. Ein Zusammenführen unabhängiger Objekte oder das Ersetzen eines Bogens durch Geraden wäre vom geprüften Fall nicht gedeckt.

Bei GenericValueRanges24 führte die aktive Gegenprüfung zu einer weiteren Korrektur. Eine bereits fest gewählte Domäne darf im ili2db-Profil von XTF 2.4 implizit bleiben. Die Standardkonstruktoren des Transfer-SDK ändern sich nicht. Beim Export über die kompatiblen Starter enthält `ili:domains` nur die aufgeschobenen Entscheidungen.

Der Lauf für S verwendet die Transfer-Erweiterung `0a2cbdc` für feste XTF-2.4-Domänen in der CRS-Gegenprobe. Von den 153 Referenzvarianten je Anbieter sind 149 auf PostGIS und 148 auf GeoPackage gleichwertig.
