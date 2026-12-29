# Etappe J · Import und Export mit Werkzeugwechsel

[Messwerte je Lieferung](transfer.csv) für die [89 XTF-Kandidaten](../audit-2026-12-28/xtf.csv) aus ili2db 5.5.2. Jeder Versuch startet mit einem leeren, isolierten Schema. GeoPackage und PostGIS ergeben dieselben Importzahlen.

| Profil je Datenbank | Original importiert | interlis-db importiert | Beide importieren | Beide scheitern |
|---|---:|---:|---:|---:|
| Standard | 76 | 73 | 73 | 13 |
| Angeglichen | 77 | 75 | 74 | 11 |

Das angeglichene Profil (`Profil`) verwendet `--noSmartMapping --sqlEnableNull --defaultSrsAuth EPSG --defaultSrsCode 2056` bei der Anlage. Die vier zusätzlichen Zeilen je Datenbank mit `-off` verwenden `--disableValidation` bei beiden Importeuren und Lesern. Sie zählen separat. Beide Programme importieren und exportieren dort alle vier Lieferungen.

## Vergleich

Für jede der 364 Zeilen werden vier Datenbanken angelegt. Beide Programme erzeugen das Schema jeweils einmal pro Importeur. Auf jedem erfolgreich befüllten Bestand exportieren beide Programme über `%ILI_FROM_DB`. Ein fehlgeschlagener Import muss die erfassten SQL-Identitäten einschliesslich der Metadaten unverändert lassen. Die Messung vergleicht danach beide unabhängigen Importe über jeden verfügbaren Leser und wiederholt den Vergleich zwischen den Schemaerzeugern. Der Erzeuger ändert in keinem Fall das Ergebnis.

* `Ref` steht für das Original, `DB` für interlis-db. In `RefAusDB` liest das Original den Import von interlis-db. `FehlerRef` und `FehlerDB` nennen den Grund der fehlgeschlagenen Anlage, des Imports oder eines Exports beim jeweiligen Importeur. Leere Felder bedeuten, dass der Schritt oder Vergleich mangels Ergebnis entfällt.
* `VergleichRef` und `VergleichDB` vergleichen die beiden XTF-Ausgaben desselben Bestands. Alle IDs bleiben fest. `ImporteViaRef` und `ImporteViaDB` vergleichen die Importe mit demselben Leser. Die SQL-Zeilenzahlen pro Tabelle und die gespeicherten Transferkennungen müssen übereinstimmen. Nur neu vergebene technische Schlüssel dürfen bijektiv umnummeriert werden. Die Zuordnung gilt auch für verschachtelte Referenzen.
* Der [Vergleich](../../../tools/compare_xtf.py) verwendet XML-Namensräume, lässt den Sender und Einrückung ausser Betracht und vergleicht Koordinaten dezimal. Er berücksichtigt beide Anordnungen der Komponenten eines Kreisbogens und die beiden Hüllenformen von Farben in Json24 und ExpandStruct24. Ein zusätzlicher Ziel-BID entfällt nur beim nachgewiesenen Zielbasket. Selbständige Objekte eines Baskets dürfen wegen aufgeschobener Inserts in anderer Reihenfolge erscheinen. LIST, Rollenpositionen, Geometriefolgen und Strukturinhalte bleiben geordnet.
* Bei unabhängigen Importen identifizieren Basket, Typ, SQL-Tabellen, einfache Werte und bei Gleichstand die laufende Nummer das Objekt. Diese Zuordnung ist für den vorliegenden Korpus geprüft. Sie ist kein allgemeiner Isomorphietest für beliebige Objektgraphen. Die [Gegenproben](../../../tools/test_compare_xtf.py) verändern Referenzen, gespeicherte IDs, Basketbezüge und Reihenfolge.

## Befunde und Entscheidungen

* `UpdateWithRef.xtf` ist ein Import. Die externe Pflichtrolle darf auf ein späteres Objekt zeigen. SQL-Joins und beide Exporte prüfen die Zuordnung von MENSIDAN zu FIRAFORE und CRECONGT zu MACHARDU. Separate Tests für INTERLIS 2.3 und 2.4 prüfen zwei Quellen mit gemeinsamem Ziel, fehlende und mehrdeutige Ziele und den Rollback. Bei 2.3 wird auch ein falscher Ziel-BID abgewiesen.
* `Assoc4a` behält den konkreten Linktyp und dessen Attribut, `StructAttr1a` trennt Objekte von verschachtelten Strukturen derselben Tabellenhierarchie. Die Messung umfasst auch Arrays, OIDs, zusätzliche Geometriespalten und gerundete Bogenstützpunkte. Beim GeoPackage-Import interpretiert der kompatible Starter zonenlose Zeitstempel wie ili2gpkg in der JVM-Zeitzone und speichert UTC. Für reproduzierbare Ergebnisse müssen die Prozesse dieselbe Zeitzone verwenden.
* `Datatypes23Attr` gelingt mit und ohne Validierung. Die kompatiblen Starter melden eine Warnung, wenn uneingeschränkte CLASS- oder ATTRIBUTE-Pfade auf Modelle ausserhalb des geladenen Schemas zeigen und der Wertebereich deshalb ungeprüft bleibt. Die Syntaxprüfung bleibt aktiv. Explizites `--validate` und die native CLI bleiben strikt. Die gebundene XTF-2.3-Eingabe behandelt leere Geometrie- und Einzelstrukturhüllen wie fehlende Werte und vereinheitlicht UUID-Schreibweisen ohne OIDSPACE-Präfix.
* `MultiSurfaceArea24` erzeugt bei interlis-db vier Topologieverletzungen (`GEOMETRY_SELF_INTERSECTION`) an berührenden Ringen. Das Original akzeptiert die Lieferung. Der strengere Abbruch bleibt für Import und Export eines Originalbestands aktiv. Bei ausdrücklich abgeschalteter Validierung stimmen Werte und Geometrien in beiden Richtungen überein. Der Starter schaltet die Prüfung nie selbst ab.
* `BagOfPrimTypes24` und `ListOfPrimTypes24` enthalten zwei Punkte im BAG Attr8. Das Original liefert nur einen zurück. interlis-db weist den zweiten mit vollständigem Rollback ab. [DirectGeometryCollectionStorageTest](../../../interlis-db/src/dbTest/java/guru/interlis/db/DirectGeometryCollectionStorageTest.java) prüft Fach- und Protokolltabellen beim Import sowie den bisherigen Bestand nach einem abgewiesenen Replace. Auf dem Referenzbestand exportieren beide den verbliebenen Punkt. Bei Attr5 maskiert das Original zwei XML-Fragmente als Text. interlis-db erhält die XML-Struktur. `XML-Text` verlangt nach dem Parsen beider Fragmente vollständige Übereinstimmung.
* `MultipleGeomAttrsExtendedClass_a` im angeglichenen GeoPackage-Profil erhält bei interlis-db auch die geerbte Linie und Fläche von ClassAp. Beim Originalexport fehlen beide. `Geometrien` prüft die zusätzlichen Werte direkt gegen die Eingabe und verlangt ansonsten gleiche Exporte.
* Bei `ExpandStruct24a` im angeglichenen Profil fragt das Original beim Import und auch beim Lesen des von interlis-db befüllten Schemas die fehlende Spalte `farben0_t_type` ab. Das gilt für beide Schemaerzeuger, wie beim [leeren Schema](../parity-i/README.md). interlis-db kann diesen Fall schreiben und lesen. Der Rückweg zum Original bleibt eingeschränkt.
* Die elf gemeinsamen Negativfälle betreffen unbekannte Referenzen, ungültige Enum- und UUID-Werte, ein unbekanntes Topic und eine fehlerhafte Fläche. Bei `Datatypes23Surface_asLines` meldet das Original eine Überlagerung, interlis-db einen offenen Ring. Im Standardprofil scheitert schon die Anlage für `CrsCoord23a` und `GeomIndex23` ohne CRS. Die Fehlerklassen sind durch Logprüfungen belegt.

## Wiederholen

JDK 25, Docker und die lokalen SDK-Checkouts gemäss [Testanleitung](../testing.md) verwenden. Der Lauf benötigt Platz für 1 456 isolierte Versuche. Die Zahl paralleler Prozesse lässt sich mit `--workers` begrenzen.

```sh
work=$(mktemp -d)
git -C ../ili2db archive 4607cc3a1171ed8a885ed83076c197a12559b41f test/data | tar -xf - -C "$work"
python3 -m unittest discover -s tools
python3 tools/replay_ili2db.py --transfer-matrix "$work" "$work/results" --workers 8
```

Die Messwerte dieser Etappe kombinieren Läufe pro Schemaerzeuger und Wiederholungen der betroffenen Fälle nach Korrekturen. Die Wiederholung prüft alle Kombinationen in einem Aufruf und vergleicht die resultierende CSV mit der hinterlegten Tabelle.

## Abschlussreview

OpenCode 2.6.7 mit DeepSeek Flash über die DeepSeek-API prüfte die Änderungen in allen drei Projekten. Leser und Schreiber verwenden nun dieselbe Entscheidung für die Kurzform eingebetteter Links. Der Vergleich führt gespeicherte Transfer-IDs separat von neu generierten Schlüsseln. Eine Gegenprobe lässt eine numerische Transfer-ID mit dem SQL-Schlüssel einer anderen Zeile zusammenfallen.

Der Verdacht auf fehlende Eigentümerprüfungen liess sich am Originalbestand von StructAttr1a im Standardprofil nicht bestätigen. In zwei GeoPackage-Kopien wurde `structa_attr1` bei Anna auf NULL beziehungsweise 99999 gesetzt. Beide Exporte scheiterten wie gefordert. `checkStructureOwners` prüft die Eigentümer unabhängig vom Lesen der Hierarchie. Die Reihenfolge der Baskets bleibt Teil des Vergleichs. Bei ununterscheidbaren Objekten bleibt die Zuordnung konservativ. Ein nicht auflösbarer Unterschied führt zum Abbruch der Messung.
