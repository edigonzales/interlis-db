"""Join the sanitized installation trace to Gradle's case results without copying logs or credentials."""
import csv
import re
import sys
import xml.etree.ElementTree as ET
from collections import defaultdict
from pathlib import Path


# Derive the comparison from observed calls. Never copy SQL, log output or user paths.
def checks(key):
    # The linked test is authoritative for exact SQL predicates, values and negative cases.
    for pattern, subject in [
        ("retiredFlags", "Ablehnung vor der Anlage einer Datei"),
        ("boundAndStrict", "XTF-Modellversion, Reihenfolge und unveränderte Eingabedatei"),
        ("ArgumentExchange|FileGdbParity", "wirksame Optionen, Objekt- und Basket-IDs"),
        ("Filter|Selection", "gefilterte Objektmenge und Schutz bestehender Ausgaben"),
        ("Mutation|Workflow|JobExchange", "Datenbestand nach Schreibvorgängen und Rollback"),
        ("Crs|Srs|Srid", "Koordinatenreferenz und Geometriezuordnung"),
        ("Geometry|Boundary|Spatial|Coordinate|Structure(Line|Surface|Point)", "Geometrieabbildung"),
        ("Collection|Array", "Sammlungswerte und ihre Zuordnung"),
        ("Reference|Role|Association", "Referenzziele und Objektzuordnung"),
        ("Schema|Layout|Mapping|Profile|Inheritance", "Schemaabbildung und gespeicherte Einstellungen"),
        ("Translation|Enumeration|Text", "übertragene Werte und ihre Darstellung"),
        ("Validation|validate", "Validierung und Befunde"),
        ("Network|Repository", "Auflösung von Modell- und Datenquellen"),
        ("Script|Extension", "SQL-Ausführung und Datenbankzustand"),
        ("Options|Cli|Control", "akzeptierte und abgelehnte Optionen"),
    ]:
        if re.search(pattern, key, re.IGNORECASE):
            return "Prozessstatus, " + subject
    return "Prozessstatus und fachliches Ergebnis gemäss " + key


def deviations(steps):
    flags = " ".join(step["options"] for step in steps).split()
    notes = []
    for flag, reason in {
        "--ver4-translation": "Die gemeinsame Abbildung ist Standard.",
        "--disableBoundaryRecoding": "Stützpunkte bleiben standardmässig erhalten.",
        "--skipReferenceErrors": "Fehlende SQL-Ziele bleiben unzulässig.",
        "--disableValidation": "Deaktivierte Prüfungen benötigen keine weiteren Prüfoptionen.",
        "--noSmartMapping": "Explizite Abbildung ersetzt die positionsabhängige Rücksetzung.",
        "--metaConfig": "Auftragsprofil und Validator-Konfiguration haben getrennte Optionen.",
        "--dbpwd": "Das Produkt liest das Passwort aus der Umgebung.",
    }.items():
        if flag in flags:
            notes.append(reason)
    return " ".join(notes) or "CLI 3 verwendet den Anbieter des installierten Pakets."


def generate(build):
    reports = build / "reports"
    calls = defaultdict(list)
    with (reports / "interop-calls.tsv").open(encoding="utf-8") as trace:
        for row in csv.DictReader(trace, delimiter="\t"):
            calls[row["fixture"]].append(row)

    exercised = {row["backend"] for rows in calls.values() for row in rows}
    with (reports / "cli-comparison.tsv").open("w", encoding="utf-8", newline="") as report:
        writer = csv.writer(report, delimiter="\t", lineterminator="\n")
        writer.writerow(["Test", "Backend", "Ausgangslage", "Version", "Aufruf", "Testergebnis",
                         "Prüfungen", "Abweichung im Aufruf", "Quellnachweis"])
        for path in sorted((build / "test-results/dbInteropTest").glob("TEST-*.xml")):
            suite = ET.parse(path).getroot()
            for case in suite.findall("testcase"):
                method = case.attrib["name"].split("(")[0]
                key = case.attrib["classname"] + "." + case.attrib["name"]
                if key not in calls and "[" not in case.attrib["name"]:
                    key = case.attrib["classname"] + "." + method
                state = "bestanden"
                if case.find("skipped") is not None:
                    state = "ungeprüft"
                elif case.find("failure") is not None or case.find("error") is not None:
                    state = "fehlgeschlagen"
                if key.startswith("guru.interlis.db.FileGdbParityTest.") and "(" not in case.attrib["name"]:
                    method = "mapping" if re.fullmatch(r"m[0-9]+", method) else "cli"
                source = "interlis-db/src/dbInteropTest/java/" + case.attrib["classname"].replace(".", "/") + ".java#" + method
                steps = calls.pop(key, [])
                assertions = checks(key)
                reason = deviations(steps)
                previous = "Isolierte Testvorgabe " + key
                for index, call in enumerate(steps, 1):
                    writer.writerow([key, call["backend"], previous + " [" + call["workspace"] + "]",
                                     call["version"], call["command"] + " " + call["options"], state, assertions, reason, source])
                    previous = f"Nach Schritt {index} ({call['command']} {call['options']})"
                if not steps:
                    writer.writerow([key, "", "JUnit", "", "", state, "", "", source])
        for key, unmatched in calls.items():
            for call in unmatched:
                writer.writerow([key, call["backend"], call["workspace"], call["version"],
                                 call["command"] + " " + call["options"], "ohne Zuordnung", "", "", key])
        for backend in ("duckdb", "filegdb"):
            if backend not in exercised:
                writer.writerow(["optionale Laufzeit", backend, "", "", "", "ungeprüft", "", "Keine installierte Gegenprobe", ""])
    return len(calls)


if __name__ == "__main__":
    default = Path(__file__).resolve().parents[1] / "interlis-db/build"
    missing = generate(Path(sys.argv[1]) if len(sys.argv) > 1 else default)
    if missing:
        raise SystemExit(f"{missing} installation fixtures without matching JUnit cases")
