# AE · Prozessvergleich mit ili2duckdb 5.5.2

Der [Nachweis pro Option](duckdb.csv) führt die Tests der beiden Starter auf. Grundlage sind die 104 Namen der [Optionsliste](../../usage/ili2duckdb-5.5.2.md) nach den acht gemeinsamen Ausschlüssen. Für 103 Namen verlangt die Prüfung je einen erfolgreichen Prozess mit dem jeweiligen Argument. Für `--coalesceArray` verlangt sie den erfolgreichen Aufruf des Originals zur Anlage und die Ablehnung durch interlis-db. Im anschliessenden Versuch kann das Original die gespeicherten Werte nicht mehr als Array exportieren.

Die Liste belegt konkrete Aufrufe. Sie sagt weder etwas über jede Kombination von Schaltern noch über sämtliche möglichen Werte eines Parameters aus. Die Tests unterscheiden die Speicherung einer Einstellung von ihrem Effekt auf Daten und Schema.

## Neue Wechseltests

[DuckDbOptionsDistributionInteropTest](../../../interlis-db/src/dbInteropTest/java/guru/interlis/db/DuckDbOptionsDistributionInteropTest.java) wechselt die Installation bei gleichbleibendem Dateinamen. Vor jedem Wechsel werden die JDBC-Verbindungen geschlossen.

| Bereich | Geprüfte Wirkung |
|---|---|
| Namen und Metadaten | `--nameByTopic` und `--t_id_Name` bleiben bei der Schemaergänzung und beim Wiederverwenden der exportierten MetaConfig wirksam. Übersetzte Modellnamen und NLS-Einträge aus Inline-Angaben und einer externen Datei werden geprüft. |
| Abbildung | Smart1 und Smart2 mit Pflichtprüfungen, geerbten Klassen und Vorwärtsreferenzen. Textwerte und Aufzählungen werden nach dem Wechsel in SQL und im XTF gelesen. Für eine Gruppe weiterer Abbildungsschalter prüft der Test die gespeicherten Einstellungen an Simple23. |
| CRS | Getrennte Auswahl der LV03- und LV95-Koordinaten über Modellpaare in 2.3 und Domänen in 2.4. Die jeweils andere Koordinate darf im Export nicht erscheinen. |
| SQL und JDBC | Die erzeugten Skripte werden mit separaten Verbindungen für Drop und Create ausgeführt. Der Test prüft den Katalog und den Import in das wiederhergestellte Schema, auch mit Enum-Tabellen. Ein Post-Skript liest den Wert der einzigen freigegebenen JDBC-Eigenschaft `threads` aus der aktuellen Verbindung. |
| Anhänge und Repository | Der Name des Anhangverzeichnisses stimmt mit dem Basket-Schlüssel überein. Die Bytes der Datei bleiben erhalten. Ein lokaler Proxy muss Index und Modelldatei liefern. |
| Validierung | Erzwungene Typprüfung überstimmt das Profil. Nach dem Fehler sind Fach- und Baskettabelle leer. Mit dem freigegebenen Profil bleiben der geprüfte Wert und der Abschluss im XTF-Protokoll erhalten. |

Die [48 Kombinationen aus N](../parity-n/README.md) und die [Erweiterungen aus V](../parity-v/README.md) bleiben Teil der Prüfung, einschliesslich Dateisperren und Rollback. Für die Schemaanlage ist `--strokeArcs` erforderlich. XYZ und die verlustbehaftete Array-Abbildung bleiben gesperrt. `--createFk` erzeugt wie beim Original keine physischen Fremdschlüssel. Für die [Distributionsprüfung](../parity-ad/README.md) gilt weiterhin die Abhängigkeit von den SDK-Snapshots.
