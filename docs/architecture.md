# Architektur

Die [Compiler-Bibliotheken](https://github.com/edigonzales/interlis-compiler) werden über `interlisVersion` gewählt. Die [Transferbibliotheken](https://github.com/edigonzales/interlis-transfer) haben ihre eigene `transferVersion`.

Das CLI-Modul `guru.interlis.db` kompiliert die Modellauswahl, plant die relationale Abbildung und führt die SQL-Operationen an der JDBC-Grenze aus. Der Import verwendet die ili2db-Profile der XTF-Reader. Nicht speicherbare Werte brechen den Import innerhalb der Transaktion ab. Die fachliche Validierung bleibt beim Validator.

[Schema- und Austauschprofile](usage/database.md) · [Datenbanktests](development/testing.md)
