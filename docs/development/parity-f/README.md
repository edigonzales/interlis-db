# Etappe F · Vergleich mit ili2db 5.5.2

[Refactoring-Plan](../refactoring-plan.md) · [Optionsnachweis](../../usage/ili2db-process.md) · [Startprofile](../../usage/compatibility.md)

## GeoPackage

Die Auswahl des [Audits](../audit-2026-12-28.md) bleibt unverändert. Der neue Versuch verwendet den Starter `ili2gpkg` von interlis-db mit Validierung. Der alte Versuch verwendete die native CLI. Die Zahlen sind daher kein isolierter Vorher-nachher-Vergleich einzelner Änderungen. Beide Programme erhalten dieselben Argumente und getrennte Arbeitskopien. „Standard“ verwendet die Defaults. „Profil“ ergänzt bei der Anlage `--noSmartMapping --sqlEnableNull --defaultSrsAuth EPSG --defaultSrsCode 2056`.

| [Schemafälle](schema.csv) | Standard | Profil |
|---|---:|---:|
| Erfolgreiche Referenzanlage | 68/81 | 71/81 |
| Beide legen an | 54/68 | 65/71 |
| Export des leeren Referenzschemas durch interlis-db | 61/68 | 65/71 |
| Export des eigenen Schemas durch interlis-db | 54/54 | 65/65 |
| Referenz exportiert das Schema von interlis-db | 54/54 | 64/65 |
| Gleiche Zuordnungen von Klassen und Attributen bei gemeinsamer Anlage | 54/54 | 65/65 |
| Gleiche physische Spalten und Schlüssel | 14/54 | 17/65 |
| Identischer DDL-Text | 0/54 | 0/65 |

| [XTF-Fälle](xtf.csv) | Standard | Profil |
|---|---:|---:|
| Kandidaten mit Referenzschema | 87/89 | 89/89 |
| Referenz importiert | 76/87 | 77/89 |
| interlis-db importiert | 66/87 | 70/89 |
| Beide importieren | 66/76 | 69/77 |
| interlis-db exportiert nach Referenzimport | 69/76 | 72/77 |
| Original exportiert nach interlis-db-Import | 66/66 | 69/70 |
| Gleiche Anzahl je Baskettyp und Objektklasse in beiden Exporten | 66/66 | 69/69 |
| Original importiert in ein Schema von interlis-db | 64 | 74 |
| interlis-db liest diesen Bestand erfolgreich zurück | 62/64 | 72/74 |
| Alle genannten Import- und Exportwege erfolgreich, Klassenzahlen gleich | 59 | 69 |
| Identischer XTF-Baum einschliesslich IDs bei zwei erfolgreichen Gegenexporten | 4/66 | 4/69 |
| Übereinstimmung nach Ersetzen numerischer Objekt-IDs und zugehöriger Referenzen durch Positionen | 39/66 | 37/69 |
| Beide Importe ins Referenzschema scheitern | 11 | 11 |
| Davon gleiche erste Fehlerkategorie | 9/11 | 9/11 |

**Leseschlüssel.** In beiden CSVs bezeichnet Ref das Original, DB den Ersatz. Leere Felder kennzeichnen nicht ausführbare Folgeschritte. ExportRef und ExportDB laufen mit dem Ersatz, Gegenexport mit dem Original. CLASSNAME vergleicht die Paare aus ILI- und SQL-Namen, ATTRNAME zusätzlich Eigentümer und Ziel. Für XTF bezeichnet NachRef den Export durch den Ersatz, NachDB den Export durch das Original. RefInDB und ExportEigen laufen auf einer dritten Kopie, diesmal vom Schema des Ersatzes. Objektklassen vergleicht die sortierten XML-Namen inklusive Namespace und Vielfachheit. Für die stärkeren Vergleiche gelten die folgenden Regeln.

* SpaltenUndSchluessel prüft Spaltenreihenfolge, Typen, Defaults, NULL-Regeln, Primär- und Fremdschlüssel und Indexspalten der Anwendungs- und ili2db-Tabellen. DDL vergleicht darüber hinaus den SQL-Text aus sqlite_master für die gesamte Datei einschliesslich GeoPackage. Schon andere Schreibweisen führen hier zu einer Abweichung.
* XTFBaum vergleicht Elementnamen mit Namensraum, Attribute, Header einschliesslich Modellversion, BID, TID, REF, Reihenfolge und Werte einschliesslich der Geometrien. Ignoriert werden der Sender und Einrückungen. Die Exporte stammen aus zwei getrennten Importen. Bei `Assoc1a.xtf` beginnt die automatisch erzeugte Objekt-ID im Originalbestand mit 4 und im Ersatzbestand mit 3. Deshalb vergleicht XTFPositionen zusätzlich Dokumentpositionen anstelle numerischer Objekt-IDs und der darauf verweisenden REFs. Das ist eine Diagnose, keine Freigabe abweichender IDs. Auch nach dieser Ersetzung bleiben 27 bzw. 32 Unterschiede, etwa in Reihenfolge oder lexikalischer Darstellung. Diese sind nicht pauschal als Datenverlust oder als gleichwertig eingestuft.
* RefFehler und DBFehler enthalten einen gekürzten Auszug der jeweiligen Diagnose. Negativvergleich klassifiziert bei zwei Fehlern die erste aussagekräftige Meldung. Bei verschiedenen Kategorien steht das Original links. Die fehlende Basketspalte oder das CRS erklären zehn der dreizehn gemeinsamen Schemafehler bei Standard und acht von zehn bei Profil übereinstimmend. Bei `MultiCrs24` und `UniqueIndex24` diagnostiziert die Referenz zuerst Mehrfach-CRS. Für XTF unterscheiden sich die Erstdiagnosen bei `SkipBasket` und `Datatypes23Surface_asLines`. Die Klassifikation bewertet weder die vollständige Fehlerliste noch deren Reihenfolge.

Gezielte [Prozesstests](../../../interlis-db/src/dbInteropTest/java/guru/interlis/db/DistributionInteropTest.java), [Mischtests auf beiden Backends](../../../interlis-db/src/dbInteropTest/java/guru/interlis/db/MappingParityInteropTest.java) und [SQL-Tests](../../../interlis-db/src/dbTest/java/guru/interlis/db/CompatibilityStorageTest.java) prüfen ausgewählte Inhalte und Rollback.

## Befunde

* Beide Profile bestehen bei `SimpleStruct23a` mit zwei BAG-Hüllen sowie `Array23a` mit abweichender Modellversion. Die strikte native Eingabe weist dieselben Originalbytes ab.
* Erfolgreiche Mischfälle sind unter anderem `AssocUpdate1a` und `Inheritance2a` für externe Rollen, `Enum23b`, `Inheritance1a`, `RefAttr1a` und `MultipleGeomAttrsExtendedClass_a` für verfeinerte Attribute, `MetaAttributes`, `RefAttr23a` und `Oid1a`. Der Pfad ist relevant. `MetaInfo/View23.ili` reserviert nur eine virtuelle Sicht im Katalog. `View/View23.ili` benötigt eine übertragbare VIEW und bleibt offen.
* **Bewusste Abweichung** bei `BagOfPrimTypes24` und `ListOfPrimTypes24`. Die Referenz speichert von zwei Punkten in Attr8 nur den ersten. Der Ersatz liest diese Spalte, weist einen zweiten Punkt beim Schreiben zurück und rollt zurück. Mehrwertige Flächen und Linien bleiben gesperrt.
* **Offene Importfälle beider Profile** sind `Assoc4a` mit vererbter eingebetteter Beziehung, `StructAttr1a` und `Oid6a` mit Klassen über Strukturen, `Datatypes23Attr` mit INVALID_OID sowie `MultiSurfaceArea24` mit GEOMETRY_SELF_INTERSECTION. Die Validatorbefunde bleiben sichtbar.
* Bei Standard kommen zwei OR-Rollen (`Assoc1toN_OR`, `AssocNto1_OR`) und die erforderliche Vorwärtsreferenz in `UpdateWithRef` hinzu. Bei Profil scheitert `GeomIndex23` am SURFACE-Inhalt. `ExpandStruct24a` ist der umgekehrte Fall. Das Original scheitert beim Import und beim Gegenexport an `farben0_t_type`. Ein zusätzlicher erfolgreicher Import des Ersatzes zählt deshalb nicht als Parität.
* Weitere Lücken bei der Schemaanlage betreffen reine Basismodelle ohne Klassen sowie im Standardprofil die Pflichtabbildung für `AssocNtoN_OR`, `ExpandStruct24`, `Assoc23`, `MultiLine2`, `MultiPoint2`, `MultiSurface2` und `ReferenceExternal24`. Die 81 bzw. 89 Eingaben enthalten negative Fälle. Ein beidseitiger Fehler gilt nicht automatisch als Übereinstimmung.

## Wiederholung

JDK 25, Python 3 und beide entpackten Distributionen verwenden. Das Verzeichnis für die Ergebnisse muss neu sein. Das [Programm](../../../tools/replay_ili2db.py) legt die Protokolle, Datenbanken und Exporte unter Profil und unverändertem Quellpfad ab. Die Messdaten im Repository enthalten nur die CSVs.

```sh
work=$(mktemp -d)
git -C ../ili2db archive 4607cc3a1171ed8a885ed83076c197a12559b41f test/data | tar -xf - -C "$work"
./gradlew --include-build ../interlis-transfer --include-build ../interlis-validator \
  :interlis-db:ili2gpkgZip :interlis-db:downloadIli2dbReferences
unzip -q interlis-db/build/ili2db-reference/ili2gpkg-5.5.2.zip -d "$work/ref"
unzip -q interlis-db/build/distributions/ili2gpkg-5.5.2.zip -d "$work/db"
python3 tools/replay_ili2db.py "$work" "$work/ref/ili2gpkg-5.5.2.jar" \
  "$work/db/ili2gpkg-5.5.2.jar" "$work/results"
```

Der Korpus misst GeoPackage. Für PostgreSQL/PostGIS gelten die benannten Prozess- und Speichertests. Für DuckDB gilt das [enge Adapterprofil](../../architecture/database-backends.md#duckdb-als-eingeschränktes-drittes-profil). Keine der drei Aussagen deckt alle Aufrufe von ili2db ab.
