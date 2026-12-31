# AM · DuckDB mit ili2duckdb 5.5.2

Am 31. Dezember 2026 bestanden alle 33 DuckDB-Prozesstests mit den [sechs unveränderten Archiven aus AL](../parity-al/archives.sha256). AM ändert nur Tests, Qualifikation und Dokumentation. Der gemeinsame Code war damit auch Gegenstand der [vollständigen Qualifikation](../parity-al/README.md). Die Freigabeprüfung verlangt die einzelnen Testmethoden, einschliesslich der [48 Kombinationen aus N](../parity-n/README.md), der Aufträge aus V und der [104 Optionsnachweise](duckdb.csv). Für `--coalesceArray` gilt weiterhin die [bewusste Ablehnung](../parity-ae/README.md).

[DuckDbWorkflowExchangeTest](../../../interlis-db/src/dbInteropTest/java/guru/interlis/db/DuckDbWorkflowExchangeTest.java) prüft mit DuckDB JDBC 1.5.2.1 und vorinstalliertem spatial folgende Übertragungen aus AF bis AK.

| Auftrag | Beobachtung |
|---|---|
| Assoc1 mit Smart2, Typdiskriminator, Pflicht- und Typprüfungen | Der Strukturverweis trifft a2. Ein später SQL-Fehler beim Update mit geänderter Zielkennung lässt Katalog und Tabelleninhalt unverändert. Der erste Starter liest die Referenzen wieder. `--createFk` erzeugt keinen physischen Fremdschlüssel. |
| Simple23 mit Importstatistik ohne Basketspalte | Die Statistik verweist auf Dataset und Basket. Der Rückexport bildet die BID aus dem Topic und erhält die TID. Kleingeschriebenes epsg bleibt gespeichert. JDBC-Grössen 0 funktionieren. |
| Array24 als Text oder mit Enumerationstabellen | Der Ersatz lehnt die Anlage ab. Beim Import auf dem Originalschema bleiben alle Tabellen unverändert. Diese Aufträge bleiben gesperrt. |
| Simple23 mit objectid, Importstatistik, INI und ZIP | Eine offene Verbindung verhindert den Dateizugriff. Nach Freigabe und nach einem späten SQL-Fehler gelingt die Wiederholung. Beide Leser exportieren b1 aus main und prüfen das Profil. Ein widersprüchlicher Basketfilter erhält die vorherige Datei. |

Jeder Prozess öffnet die Datei neu. Die Installation wechselt am gleichen Pfad. Für den Rückwechsel die Verbindung schliessen und den ursprünglichen Starter mit derselben Datei verwenden. Die Grenzen für XYZ, Arrays und die Pflicht zu `--strokeArcs` bei der Anlage bleiben bestehen.
