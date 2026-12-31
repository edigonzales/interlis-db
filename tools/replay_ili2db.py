"""Replay the two immutable audit manifests with isolated 5.5.2 installations (JDK 25)."""
import argparse
import csv
import os
import re
import shutil
import sqlite3
import subprocess
import xml.etree.ElementTree as ET
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

audit = Path(__file__).resolve().parents[1] / "docs/development/audit-2026-12-28"
parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("sources", type=Path, help="ili2db checkout at 4607cc3 with test/data")
parser.add_argument("--verify-physical", action="store_true",
                    help="include the stage I option cases and check both exports and exact catalog differences")
parser.add_argument("--cross-export", action="store_true", help="export each schema with both installations")
parser.add_argument("--transfer-matrix", action="store_true", help="verify both creators, writers and readers on the XTF corpus")
parser.add_argument("--schema-matrix", action="store_true", help="measure both installed ZIP pairs via Gradle and Testcontainers")
parser.add_argument("reference", nargs="?", type=Path, help="unpacked reference jar")
parser.add_argument("candidate", nargs="?", type=Path, help="installed interlis-db script")
parser.add_argument("work", type=Path, help="new, private directory for this run")
parser.add_argument("--workers", type=int, default=3)
parser.add_argument("--published-sdks", action="store_true", help="resolve SDK artifacts instead of sibling builds")
parser.add_argument("--frozen", action="store_true", help="reuse the prefetched archives and dependencies offline")
args = parser.parse_args()
work = args.work.resolve()
root = args.sources.resolve()
if args.verify_physical:
    args.cross_export = True
if args.cross_export and not args.schema_matrix:
    parser.error("--cross-export requires --schema-matrix")
if args.schema_matrix and args.transfer_matrix:
    parser.error("select either --schema-matrix or --transfer-matrix")
matrix = args.schema_matrix or args.transfer_matrix
if args.workers < 1 or (matrix and (args.reference or args.candidate)) or (
        not matrix and not (args.reference and args.candidate)):
    parser.error("use SOURCES REFERENCE CANDIDATE WORK or (--schema-matrix | --transfer-matrix) SOURCES WORK with positive workers")
work.mkdir(parents=True)
profiles = {"Standard": [], "Profil": ["--noSmartMapping", "--sqlEnableNull",
                                      "--defaultSrsAuth", "EPSG", "--defaultSrsCode", "2056"]}


def inputs(name):
    with (audit / (name + ".csv")).open(encoding="utf-8", newline="") as stream:
        return list(csv.DictReader(stream))


def run(folder, name, jar, operation, db, model, path, *flags):
    folder.mkdir(exist_ok=True, parents=True)
    command = ["java", "-XX:TieredStopAtLevel=1", "-Xmx384m", "--enable-native-access=ALL-UNNAMED",
               "-Duser.home=" + str(folder), "-jar", str(jar), "--" + operation, "--dbfile", db,
               "--modeldir", str(path.parent) if operation == "schemaimport" else "%ILI_FROM_DB",
               "--models", model, *flags, str(path)]
    if jar == new:
        command = [str(new), operation, "--backend", "gpkg", "--db-file", db,
                   "--repository", str(path.parent) if operation == "schemaimport" else "%ILI_FROM_DB"]
        for part in model.split(";"):
            command.extend(["--model", part])
        if flags:
            if list(flags) != profiles["Profil"]:
                raise ValueError("Unknown schema fixture")
            command.extend(["--mapping", "none", "--sql-nullability", "nullable",
                            "--default-srs-auth", "EPSG", "--default-epsg", "2056"])
        if operation == "export":
            command.append("--output")
        command.append(str(path))
    process = subprocess.run(command, cwd=folder, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                             timeout=90, text=True)
    (folder / (name + ".log")).write_text(process.stdout)
    if process.returncode == 0:
        return "OK"
    if process.returncode != 1 or "Exception in thread" in process.stdout:
        raise RuntimeError(str(folder / (name + ".log")))
    return "Fehler"


def catalog(path):
    with sqlite3.connect(path) as connection:
        return [set(connection.execute("SELECT " + fields + " FROM t_ili2db_" + table))
                for table, fields in [("classname", "iliname,sqlname"), ("attrname", "iliname,sqlname,colowner,target")]]


def compare(left, right):
    return "gleich" if left == right else "abweichend"


def physical(file):
    """Compare SQLite catalog facts including column order, keys, defaults, nullability and indices."""
    with sqlite3.connect(file.as_uri() + "?mode=ro", uri=True) as db:
        tables = [row[0] for row in db.execute("SELECT name FROM sqlite_master WHERE type='table' "
                  "AND lower(name) NOT GLOB 'sqlite_*' AND lower(name) NOT GLOB 'gpkg_*'")]
        facts = {}
        for table in tables:
            columns = list(db.execute("SELECT lower(name), lower(type), \"notnull\", dflt_value, pk, hidden "
                                      "FROM pragma_table_xinfo(?) ORDER BY cid", (table,)))
            foreign = sorted(db.execute("SELECT * FROM pragma_foreign_key_list(?)", (table,)))
            indices = sorted((unique, partial, tuple(db.execute("SELECT lower(name) FROM pragma_index_info(?) "
                              "ORDER BY seqno", (index,)))) for index, unique, partial in
                             db.execute('SELECT name, "unique", partial FROM pragma_index_list(?)', (table,)))
            facts[table.lower()] = columns, foreign, indices
        # DDL text is intentionally stricter than physical facts, including CHECK clauses and spelling.
        ddl = sorted(db.execute("SELECT type, name, sql FROM sqlite_master WHERE sql IS NOT NULL"))
        return facts, ddl


def tree(path):
    """Expanded names, attributes, order and leaf text. Exclude only sender and XML indentation."""
    return content(ET.parse(path).getroot())


def content(node):
    attributes = sorted((key, value) for key, value in node.attrib.items()
                        if not (node.tag == "{http://www.interlis.ch/INTERLIS2.3}HEADERSECTION" and key == "SENDER"))
    text = node.text or ""
    if len(node) and not text.strip():
        text = ""
    children = [(content(child), child.tail if (child.tail or "").strip() else "")
                for child in node if child.tag != "{http://www.interlis.ch/xtf/2.4/INTERLIS}sender"]
    return node.tag, attributes, text, children


def rejection(message):
    """Classify the first failure without treating two nonzero exits as agreement."""
    for label, pattern in [
        ("Basketspalte", r"requires column T_basket|requires --create-basket-col"),
        ("CRS", r"no CRS for attribute|No EPSG CRS"),
        ("Mehrfach-CRS", r"requires the '--multiSrs'"),
        ("VIEW", r"feature=VIEW"),
        ("Referenz", r"unknown referenced object|Cannot encode reference|Cannot resolve required reference"),
        ("Aufzählung", r"not a member of the enumeration|Invalid XTF enumeration"),
        ("UUID", r"not a valid UUID|Invalid UUID"),
        ("Überlagerung", r"Overlay coord"),
        ("Ring", r"surface ring must be closed"),
        ("Topic", r"Unknown topic"),
        ("Modell", r"Expected one declaration"),
    ]:
        if re.search(pattern, message, re.I):
            return label
    return "offen"


def diagnosis(folder, result):
    categories = {}
    for key in ("Ref", "DB"):
        if result[key] != "Fehler":
            continue
        lines = (folder / (key + ".log")).read_text().splitlines()
        errors = [line for line in lines if line.startswith("Error:") and "Warning: " not in line]
        errors = [line for line in errors if line != "Error: failed to transfer data from file to db"]
        fallback = [line for line in lines if not line.startswith(("Info:", "...", "Error: Warning:"))]
        message = errors[0] if errors else fallback[-1] if fallback else "exit 1"
        message = message.replace(str(root), "<src>").replace(str(work), "<work>")
        message = re.sub(r"/[^ ]*/test/data/", "test/data/", message)
        categories[key] = rejection(message)
        result[key + "Fehler"] = message[:180]
    if result["DB"] == result["Ref"] == "Fehler":
        left, right = categories["Ref"], categories["DB"]
        result["Negativvergleich"] = left if left == right else left + " / " + right


def identifier_order(path):
    """Keep identity and reference topology, replacing only numeric technical object IDs by document position."""
    root = ET.parse(path).getroot()
    section = list(root)[-1]
    ids = {}
    for basket in section:
        for obj in basket:
            for key, value in obj.attrib.items():
                if key in ("TID", "{http://www.interlis.ch/xtf/2.4/INTERLIS}tid") and value.isdecimal():
                    if value in ids:
                        return None
                    ids[value] = len(ids)
    for element in section.iter():
        for key, value in element.attrib.items():
            if key in ("TID", "REF", "{http://www.interlis.ch/xtf/2.4/INTERLIS}tid",
                       "{http://www.interlis.ch/xtf/2.4/INTERLIS}ref") and value in ids:
                element.set(key, ("position", ids[value]))
    return content(root)


def compare_exports(folder, result):
    if result.get("NachRef") != "OK" or result.get("NachDB") != "OK":
        return
    files = folder / "Ref.xtf", folder / "DB.xtf"
    result["Objektklassen"] = compare(*map(objects, files))
    result["XTFBaum"] = compare(*map(tree, files))
    left, right = map(identifier_order, files)
    result["XTFPositionen"] = "offen" if left is None or right is None else compare(left, right)


def schema(job):
    profile, row = job
    model = row["Modell"]
    source = root / row["ILI"]
    folder = work / profile / row["ILI"]
    result = dict(Profil=profile, ILI=row["ILI"], Modell=model)
    for tool, jar in (("Ref", ref), ("DB", new)):
        file = tool + ".gpkg"
        result[tool] = run(folder, tool, jar, "schemaimport", file, model, source, *profiles[profile])
        if result[tool] == "OK":
            result["Export" + tool] = run(folder, "export" + tool, new, "export", file, model, folder / (tool + ".xtf"))
            if tool == "DB":
                result["Gegenexport"] = run(folder, "reverse", ref, "export", file, model, folder / "reverse.xtf")
    if result["Ref"] == result["DB"] == "OK":
        for name, a, b in zip(("CLASSNAME", "ATTRNAME"), catalog(folder / "Ref.gpkg"), catalog(folder / "DB.gpkg")):
            result[name] = compare(a, b)
        for name, a, b in zip(("SpaltenUndSchluessel", "DDL"), physical(folder / "Ref.gpkg"), physical(folder / "DB.gpkg")):
            result[name] = compare(a, b)
    diagnosis(folder, result)
    return result


def objects(path):
    section = list(ET.parse(path).getroot())[-1]
    return sorted((basket.tag, obj.tag) for basket in section for obj in basket)


def transfer(job):
    profile, row = job
    base = schemas[profile, row["ILI"]]
    folder = work / profile / row["XTF"]
    folder.mkdir(parents=True)
    result = dict(Profil=profile, XTF=row["XTF"], ILI=row["ILI"])
    if base["Ref"] != "OK":
        result["Ref"] = result["DB"] = "kein Schema"
        return result
    for tool, jar, opposite in (("Ref", ref, new), ("DB", new, ref)):
        file = tool + ".gpkg"
        shutil.copyfile(work / profile / row["ILI"] / "Ref.gpkg", folder / file)
        result[tool] = run(folder, tool, jar, "import", file, base["Modell"], root / row["XTF"])
        if result[tool] == "OK":
            result["Nach" + tool] = run(folder, "export" + tool, opposite, "export", file,
                                           base["Modell"], folder / (tool + ".xtf"))
    compare_exports(folder, result)
    diagnosis(folder, result)
    if base["DB"] == "OK":
        file = "own.gpkg"
        shutil.copyfile(work / profile / row["ILI"] / "DB.gpkg", folder / file)
        result["RefInDB"] = run(folder, "own", ref, "import", file, base["Modell"], root / row["XTF"])
        if result["RefInDB"] == "OK":
            result["ExportEigen"] = run(folder, "readOwn", new, "export", file,
                                         base["Modell"], folder / "own.xtf")
    return result


def replay(name, function, columns):
    rows = inputs(name)
    with (work / (name + ".csv")).open("w", newline="", encoding="utf-8") as stream:
        writer = csv.DictWriter(stream, columns.split(), lineterminator="\n")
        writer.writeheader()
        jobs = [(profile, row) for row in rows for profile in profiles]
        for row in pool.map(function, jobs):
            writer.writerow(row)
            stream.flush()
            yield row


physical = audit.parent / "parity-i"


def option_cases():
    if args.verify_physical:
        with (physical / "options.csv").open(encoding="utf-8") as stream:
            yield from csv.DictReader(stream)


def verify_catalogs(rows):
    # Share identical differences across cases without hiding names, positions or SQL.
    cases = {}
    for index, row in enumerate(rows):
        if row["Ref"] == row["DB"] == "OK":
            for line in (work / f"case{index}/differences.txt").read_text(encoding="utf-8").splitlines():
                cases.setdefault(line, []).append(str(index))
    with (work / "differences.csv").open("w", encoding="utf-8", newline="") as stream:
        writer = csv.writer(stream, lineterminator="\n")
        writer.writerow(["Differenz", "Fälle"])
        for line, indexes in sorted(cases.items()):
            writer.writerow([line, " ".join(indexes)])
    for actual, baseline in [("comparison.csv", "schema.csv"), ("differences.csv", "differences.csv")]:
        if (work / actual).read_bytes() != (physical / baseline).read_bytes():
            raise SystemExit(f"Physical comparison changed: compare {work / actual} with {physical / baseline}")


def verify_cross_exports():
    def key(row):
        return row["Backend"], row["Profil"], row["ILI"]

    with (audit.parent / "parity-g/schema.csv").open(encoding="utf-8") as stream:
        expected = {key(row): row["Ref"] for row in csv.DictReader(stream)}
    for case in option_cases():
        for tool in ("ili2pg", "ili2gpkg"):
            expected[tool, case["Profil"], case["ILI"]] = "OK"
    with (work / "comparison.csv").open(encoding="utf-8") as stream:
        rows = list(csv.DictReader(stream))
    if len(rows) != len(expected) or {key(row) for row in rows} != expected.keys():
        raise SystemExit("Incomplete or duplicate schema matrix")
    for row in rows:
        case = key(row)
        if row["Ref"] != expected[case] or row["Ref2"] != row["Ref"]:
            raise SystemExit(f"Reference schema result changed: {case}")
        if row["Ref"] == "OK":
            checks = ["DB", "DBAusRef", "DBAusDB"]
            if row["RefAusRef"] == "OK":
                checks.append("RefAusDB")
            else:
                print(f"Reference cannot export its own schema: {case}")
            for check in checks:
                if row[check] != "OK":
                    raise SystemExit(f"{check} failed: {case}")
    if args.verify_physical:
        verify_catalogs(rows)


def transfer_jobs(jobs, models):
    expected = set()
    for row in inputs("xtf"):
        source = (root / row["ILI"]).resolve(strict=True)
        data = (root / row["XTF"]).resolve(strict=True)
        variants = dict(profiles)
        if data.name in ("Datatypes23Attr.xtf", "MultiSurfaceArea24.xtf"):
            variants.update({profile + "-off": flags for profile, flags in profiles.items()})
        for profile, flags in variants.items():
            for backend in ("ili2pg", "ili2gpkg"):
                expected.add((backend, profile, row["XTF"]))
            for creator in ("reference", "replacement"):
                for writer in ("reference", "replacement"):
                    jobs.write("\t".join([profile, row["XTF"], models[row["ILI"]], str(source), str(data),
                                          creator, writer, *flags]) + "\n")
    return expected


if matrix:
    project = audit.parents[2]
    models = {row["ILI"]: row["Modell"] for row in inputs("schema")}
    with (work / "jobs.tsv").open("w", encoding="utf-8") as jobs:
        if args.transfer_matrix:
            expected = transfer_jobs(jobs, models)
        else:
            for ili, model in models.items():
                source = (root / ili).resolve(strict=True)
                for profile, flags in profiles.items():
                    jobs.write("\t".join([profile, ili, model, str(source), *flags]) + "\n")
            for case in option_cases():
                ili = case["ILI"]
                source = (root / ili).resolve(strict=True)
                jobs.write("\t".join([case["Profil"], ili, models[ili], str(source), *case["Optionen"].split()]) + "\n")
    gradle = [str(project / "gradlew")]
    if not args.published_sdks:
        gradle.extend(["--include-build", "../interlis-compiler", "--include-build", "../interlis-transfer", "--include-build", "../interlis-validator"])
    if args.frozen:
        gradle.extend(["--offline", "-PduckdbSpatial=true", "-x", ":interlis-db:downloadIli2dbReferences"])
    subprocess.run([*gradle, ":interlis-db:dbInteropTest",
                    "--tests", "*SchemaReplayTest", "--rerun"], cwd=project, check=True,
                   env=dict(os.environ, ILI2DB_SCHEMA_REPLAY=str(work), ILI2DB_WORKERS=str(args.workers),
                            ILI2DB_CROSS_EXPORT=str(args.cross_export), ILI2DB_TRANSFER=str(args.transfer_matrix)))
    if args.transfer_matrix:
        import compare_xtf
        compare_xtf.verify(work, root, expected)
    if args.cross_export:
        verify_cross_exports()
    raise SystemExit

ref, new = args.reference.resolve(strict=True), args.candidate.resolve(strict=True)
with ThreadPoolExecutor(args.workers) as pool:
    schemas = {(row["Profil"], row["ILI"]): row for row in replay(
        "schema", schema, "Profil ILI Modell Ref DB ExportRef ExportDB Gegenexport CLASSNAME ATTRNAME SpaltenUndSchluessel DDL RefFehler DBFehler Negativvergleich")}
    list(replay("xtf", transfer, "Profil XTF ILI Ref DB NachRef NachDB Objektklassen RefInDB ExportEigen XTFBaum XTFPositionen RefFehler DBFehler Negativvergleich"))
