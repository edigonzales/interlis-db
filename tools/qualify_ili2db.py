"""Run the release checks against one set of installed ili2db archives."""
import argparse
import csv
import hashlib
import os
import re
from pathlib import Path
import subprocess
import sys
import tempfile
import xml.etree.ElementTree as ET
import zipfile

PROJECT = Path(__file__).resolve().parents[1]
BUILD = PROJECT / "interlis-db/build"
DOCS = PROJECT / "docs/development"
TAG = "4607cc3a1171ed8a885ed83076c197a12559b41f"
TOOLS = ("ili2gpkg", "ili2pg", "ili2duckdb")
# These corpus jobs run separately from the standard database tests.
SEPARATE_SUITES = {"dbInteropTest": {"SchemaReplayTest", "FileGdbPostgisCorpusTest"}}
BACKENDS = {"geoPackage", "postgis"}
PROBES = set("""
    assoc catalog catobj control controlnosmart custom customexplicit enum enumnosmart expand ext itfcode
    label lang lang24 langexplicit line lineexplicit mandatory meta mixed23 mixed24 oid plain rel relnosmart
    rowkey single smarttwo strict strictnosmart surface surfaceexplicit text textnosmart translation
""".split())
REQUIRED = {
    "JobExchangeTest": {backend + profile for backend in BACKENDS for profile in ("Defaults", "Aligned")},
    "NetworkExchangeTest": BACKENDS,
    "ProbeExchangeTest": BACKENDS,
    "ScriptExchangeTest": BACKENDS | {"currentSchema", "explicitIdSpelling"},
    "TextMappingDistributionInteropTest": BACKENDS,
    "DiscriminatorExchangeTest": BACKENDS,
    "ImportProfileExchangeTest": BACKENDS,
    "ArrayTextExchangeTest": BACKENDS,
    "ProfileReplayExchangeTest": BACKENDS,
    "ArgumentExchangeTest": BACKENDS,
    "FilterExchangeTest": BACKENDS,
    "ControlExchangeTest": BACKENDS,
    "WorkflowExchangeTest": BACKENDS,
    "DuckDbDistributionInteropTest": {
        "createWriteAndExportWithBothInstallations", "linear23", "linear23Aligned", "strokedCollections24",
        "strokedCollections24Aligned", "referencesAndIdentitiesSurviveToolChange", "indexedCatalogAndSequence",
        "installedHelpAndVersion", "rejectsLossyZAndMissingStroke", "mixedMutationsAndFileLocks",
        "extendFileAndRollbackCombinedImport"},
    "DuckDbMappingDistributionInteropTest": {"qualifiedNamesAndEnumTables", "inheritedLinks"},
    "DuckDbExchangeDistributionInteropTest": {
        "addModelOnPopulatedFile", "multipleCoordinateSystems", "scriptAndReset", "rejectLossyArrayLayout"},
    "DuckDbOptionsDistributionInteropTest": {
        "namesAndScripts", "extendCustomKey", "metadata", "crs23", "crs24", "attachments", "smartReferences",
        "enumText", "displayNames", "settings", "validationAndLogs", "repository"},
    "DuckDbWorkflowExchangeTest": {
        "discriminatorAndReferences", "statisticsWithoutBasketColumn", "unsupportedArrays", "profileZipAndSelection"},
    "SizeAndArchiveExchangeTest": BACKENDS,
    "MandatoryDistributionInteropTest": BACKENDS | {"extendPostgis", "extendGeoPackage"},
    "OperationsDistributionInteropTest": BACKENDS,
    "OptionDistributionInteropTest": BACKENDS,
    "PgExtensionDistributionInteropTest": {"explicitSetupPrecedesTheJobTransaction", "failuresStopAtTheFailingExtension"},
    "CoordinateExchangeTest": BACKENDS,
    "PhysicalOrderTest": {"postgis"},
    "DerivedCrsExchangeTest": {backend + version for backend in BACKENDS for version in ("23", "24")},
    "CorpusExchangeTest": BACKENDS | {job + backend for backend in ("GeoPackage", "Postgis")
                                       for job in ("splitOid", "multipleModels", "versions", "projection", "catalogues", "geometryHeaders",
                                                   "externalRoles", "translatedReferences", "chbaseUuid", "languages",
                                                   "languages24", "languagesCustom", "chbaseCatalogue", "chbaseMandatory",
                                                   "chbaseMeta", "chbaseExternal")},
}


def read(path):
    with path.open(encoding="utf-8", newline="") as stream:
        return list(csv.DictReader(stream))


def corpus(checkout, work):
    # Ignore local edits and files outside the reference tag.
    with tempfile.TemporaryFile() as archive:
        subprocess.run(["git", "-C", checkout, "archive", "--format=zip", TAG, "test/data"],
                       stdout=archive, check=True)
        with zipfile.ZipFile(archive) as data:
            data.extractall(work)
    missing = set()
    for series, suffix in (("schema", "ili"), ("xtf", "xtf")):
        known = {row[suffix.upper()] for row in read(DOCS / "audit-2026-12-28" / (series + ".csv"))}
        files = {p.relative_to(work).as_posix() for p in (work / "test/data").rglob("*." + suffix)}
        if not known <= files:
            raise SystemExit(f"Missing inputs: {known - files}")
        missing.update(files - known)
    classified = [row["Pfad"] for row in read(DOCS / "parity-u/corpus.csv")]
    if sorted(missing) != sorted(classified):
        raise SystemExit("Corpus classification incomplete or duplicated")


def prepare_probes(work):
    folder = work / "probes"
    folder.mkdir()
    rows = read(DOCS / "parity-after-v/probes.csv")
    keys = {(row["Starter"], row["Fall"]) for row in rows}
    if len(rows) != 72 or keys != {(tool, job) for tool in TOOLS[:2] for job in PROBES}:
        raise SystemExit("Missing or duplicate post-V probes")
    if sum("1" not in row.values() for row in rows) != 10 or sum(row["ImportRef"] == "1" for row in rows) != 5:
        raise SystemExit("Control or reference failure count changed")
    fields = "Starter Fall ILI Modelle Eingabe Zusatzoptionen ImportMitModels ImportRef".split()
    with (folder / "cases.tsv").open("x", encoding="utf-8", newline="") as stream:
        for row in rows:
            stream.write("\t".join(row[field] for field in fields) + "\n")
    return rows


def check_exports(folder, tool, job):
    from compare_xtf import document, X23
    imports = []
    for writer in ("ref", "db"):
        exports = [folder / f"{writer}-{reader}.xtf" for reader in ("ref", "db")]
        # Both readers see the exact same SQL snapshot. TIDs are never renumbered.
        outputs = [document(path, ({}, {}, {})) for path in exports]
        data = ET.parse(exports[0]).getroot()[1]
        # MetaInfo23a consists of one intentionally empty basket.
        present = (len(data) == 1 and data[0].tag == X23 + "MetaInfo23.TestA" and data[0].get("BID") == "b1"
                   and not len(data[0])) if job == "meta" else any(len(basket) for basket in data)
        if outputs[0] != outputs[1] or not present:
            raise SystemExit(f"Empty or different export: {tool} {job} {writer}")
        if job == "label" and tool == "ili2gpkg" and writer == "db":
            # ili2gpkg alone drops attr1b for both rows. Verify the replacement values,
            # then remove only those fields from a copy for the cross-writer comparison.
            expected = {"1": "Test2", "2": "Test2.Test2a"}
            root = ET.parse(exports[0])
            for obj in root.getroot()[1][0]:
                field = obj.find(X23 + "attr1b")
                if field is None or field.text != expected.pop(obj.get("TID")):
                    raise SystemExit("Missing or changed enum text")
                obj.remove(field)
            if expected:
                raise SystemExit("Missing label rows")
            comparison = folder / "without-attr1b.xtf"
            root.write(comparison, encoding="utf-8")
            outputs[0] = document(comparison, ({}, {}, {}))
        imports.append(outputs[0])
    if imports[0] != imports[1]:
        raise SystemExit(f"Different import results: {tool} {job}")


def check_probes(work, probes, executed):
    result = []
    for row in probes:
        tool, job = row["Starter"], row["Fall"]
        folder = work / "probes" / (tool + "-" + job)
        if not (folder / "complete").is_file():
            raise SystemExit(f"Missing probe {tool} {job}")
        if row["ImportRef"] == "1":
            status = "Referenzfehler"
        else:
            status = "austauschbar"
            if job not in {"rowkey", "mandatory", "mixed23", "mixed24"}:
                check_exports(folder, tool, job)
            if job == "label":
                status = "bewusst abweichend"  # ili2gpkg loses attr1b, checked by TextMappingDistributionInteropTest
        result.append((tool, job, status))
    def verified(tool, job, suite, methods):
        if not methods <= executed.get(suite, set()):
            raise SystemExit(f"Missing process checks for {tool} {job}")
        result.append((tool, job, "austauschbar"))

    setup = "PgExtensionDistributionInteropTest"
    verified("ili2pg", "setupPgExt", setup, REQUIRED[setup])
    for tool, backend in zip(TOOLS, ("geoPackage", "postgis")):
        verified(tool, "repository", "OptionDistributionInteropTest", {backend})
        for job in ("metaConfig", "validationLogs", "defaults"):
            verified(tool, job, "ScriptExchangeTest", {backend} if backend == "geoPackage" else {backend, "currentSchema"})
        for job in ("scripts", "attachments"):
            verified(tool, job, "OperationsDistributionInteropTest", {backend})
        verified(tool, "volume", "JobExchangeTest", {backend + "Defaults", backend + "Aligned"})
    if len(result) != 87 or len({row[:2] for row in result}) != 87:
        raise SystemExit("Incomplete or duplicated AD profiles")
    with (work / "profiles.csv").open("x", encoding="utf-8", newline="") as stream:
        csv.writer(stream, lineterminator="\n").writerows([("Starter", "Auftrag", "Status"), *result])


def hashes():
    result = {}
    directory = Path(os.environ["INTERLIS_DB_ARCHIVES"])
    version = next(line.split("=", 1)[1] for line in (PROJECT / "gradle.properties").read_text().splitlines()
                   if line.startswith("version="))
    products = [directory / f"interlis-db-{vendor}-{version}-bin.zip"
                for vendor in ("gpkg", "postgis", "duckdb", "filegdb")]
    for path in [*products, *(BUILD / "ili2db-reference" / f"{tool}-5.5.2.zip" for tool in TOOLS)]:
        with path.open("rb") as stream:
            digest = hashlib.sha256()
            for chunk in iter(lambda: stream.read(1024 * 1024), b""):
                digest.update(chunk)
            result[path.name] = digest.hexdigest()
    return result


def check_duckdb(work):
    inventory = (PROJECT / "docs/usage/ili2duckdb-5.5.2.md").read_text(encoding="utf-8")
    required = {re.match(r"\| `(--[\w-]+)", line)[1] for line in inventory.splitlines()
                if line.startswith("| `--") and not line.endswith("| Aus |")}
    if len(required) != 104:
        raise SystemExit("Unexpected DuckDB option inventory")
    coverage = {}
    for path in (work / "jobs").glob("duckdb-*.tsv"):
        for line in path.read_text(encoding="utf-8").splitlines():
            tool, option, status, suite = line.split("\t")
            coverage.setdefault((tool, option), set()).add((status, suite))
    with (work / "duckdb.csv").open("x", encoding="utf-8", newline="") as stream:
        out = csv.writer(stream, lineterminator="\n")
        out.writerow(["Option", "Original", "Ersatz"])
        for option in sorted(required):
            results = []
            for tool in ("reference", "replacement"):
                runs = coverage.get((tool, option), set())
                expected = "1" if tool == "replacement" and option == "--coalesceArray" else "0"
                suites = sorted(suite for code, suite in runs if code == expected)
                if not suites:
                    raise SystemExit(f"Missing DuckDB exit {expected} for {tool} {option}")
                results.append(" ".join(suites))
            out.writerow([option, *results])


def check_reports(work):
    interop = {}
    # Save the suite counts before the next filtered Gradle test overwrites the XML.
    with (work / "suites.csv").open("x", encoding="utf-8", newline="") as stream:
        out = csv.writer(stream)
        out.writerow(["task", "suite", "tests", "skipped"])
        task = "dbInteropTest"
        suites = set()
        for xml in sorted((BUILD / "test-results" / task).glob("TEST-*.xml")):
            root = ET.parse(xml).getroot()
            name = root.attrib["name"].split(".")[-1]
            suites.add(name)
            tests, skipped = int(root.get("tests")), int(root.get("skipped"))
            separate = name in SEPARATE_SUITES.get(task, ()) and skipped == tests
            if not tests or (skipped and not separate) or int(root.get("errors")) or int(root.get("failures")):
                raise SystemExit(f"Unexpected result in {xml}")
            executed = {case.get("name").removesuffix("()") for case in root.findall("testcase")}
            interop[name] = executed
            missing = REQUIRED.get(name, set()) - executed
            if missing:
                raise SystemExit(f"Missing tests in {name}: {sorted(missing)}")
            out.writerow([task, name, tests, skipped])
        if not suites:
            raise SystemExit(f"No results for {task}")
        required = set(REQUIRED) | {"SchemaExchangeDistributionInteropTest", "FileGdbParityTest"}
        if not required <= suites:
            raise SystemExit(f"Missing jobs: {required - suites}")
    product_version = next(line.split("=", 1)[1] for line in (PROJECT / "gradle.properties").read_text().splitlines()
                           if line.startswith("version="))
    for tool in TOOLS[:2]:
        for profile in ("default", "aligned"):
            rows = read(work / "jobs" / f"{tool}-{profile}.csv")
            bulk = [r for r in rows if r["job"] == "bulk"]
            if (len(bulk) != 6 or any(int(r["max_rss_bytes"]) <= 0 or r["exit"] != "0" for r in bulk)
                    or len(rows) != 46 or any(
                        r["version"] != ("5.5.2" if r["launcher"] == "reference" else product_version)
                        or not r["arguments"] for r in rows)
                    or {r["creator"] for r in rows} != {"reference", "replacement"}):
                raise SystemExit(f"Incomplete job log for {tool} {profile}")
    return interop


def check_transfers(work):
    def variants(path):
        rows = read(path)
        keys = {(r["Backend"], r["Profil"], r["XTF"]): r for r in rows}
        if len(rows) != 364 or len(keys) != len(rows):
            raise SystemExit(f"Incomplete or duplicate transfer variants in {path}")
        valid = {key for key, row in keys.items() if not key[1].endswith("-off") and
                 all(row[field] == "gleich" for field in ("VergleichRef", "VergleichDB", "ImporteViaRef", "ImporteViaDB"))}
        return keys.keys(), valid

    baseline, required = variants(DOCS / "parity-s/transfer.csv")
    actual, equal = variants(work / "transfer/transfer.csv")
    if len(required) != 297 or actual != baseline or required != equal:
        raise SystemExit(f"Changed transfer matrix or changed validated variants: {sorted(required ^ equal)}")
    return len(equal)


# The columns describe the process assertions exercised by the named suite.
# A rejected job and a successful job must never be counted as the same outcome.
def check_cases(work, executed):
    groups = {
        "DiscriminatorExchangeTest": "m10 m15 m16 m17 m18 m19 m20 m21 m22 m23 m24",
        "ImportProfileExchangeTest": "m1 m12 m13 m14",
        "ArrayTextExchangeTest": "m6 m7",
        "ProfileReplayExchangeTest": "read1 validate validateFalse write4",
        "ArgumentExchangeTest": "read2 read4 read5 read8 read9 read10 schema0 schema1 schema2 schema3 schema4 write0 write1 write3 write6",
        "SizeAndArchiveExchangeTest": "m2 read3 read6 read7 schema5 write2 write5",
        "ControlExchangeTest": "m3 m4 m5 m8 m9 m11 read0 read11 readBare schema6",
    }
    evidence = {}
    for suite, names in groups.items():
        for job in names.split():
            if job in evidence:
                raise SystemExit(f"Duplicate evidence for {job}")
            evidence[job] = suite
    inputs = DOCS / "parity-after-ae"
    rows = read(inputs / "mapping.csv") + read(inputs / "cli.csv")
    expected = {(tool, key) for tool in TOOLS[:2] for key in evidence}
    if len(rows) != 106 or len(expected) != 106 or {(r["Starter"], r["Fall"]) for r in rows} != expected:
        raise SystemExit("Missing or duplicate post-AE cases")
    if sum(r["Befund"] == "Kontrolle" for r in rows) != 26:
        raise SystemExit("Unexpected number of control cases")
    with (work / "after-ae.csv").open("x", encoding="utf-8", newline="") as stream:
        out = csv.writer(stream, lineterminator="\n")
        out.writerow(["Starter", "Fall", "Anlage", "Schreiben", "Lesen", "Rückwechsel", "Ergebnis", "Grund", "Prozesstest"])
        for row in rows:
            tool, job = row["Starter"], row["Fall"]
            method = "geoPackage" if tool == "ili2gpkg" else "postgis"
            suite = evidence[job]
            if method not in executed.get(suite, set()):
                raise SystemExit(f"No process evidence for {tool} {job}")
            create = write = read_job = back = "OK"
            outcome, reason = "geprüft", ""
            if job in {"read11", "readBare"}:
                read_job, back, outcome = "beide abgelehnt", "entfällt", "Negativkontrolle"
                reason = "kein gültiger Modellauftrag, keine Ausgabedatei"
            elif job == "m2":
                create, write, read_job, back = "beide abgelehnt", "entfällt", "entfällt", "entfällt"
                outcome, reason = "Negativkontrolle", "epsg mit Geometrie scheitert bereits bei Anlage, EPSG separat geprüft"
            elif job in {"m3", "m5", "m8", "m9"}:
                if job != "m9":
                    create = "nur Original"
                write, read_job, back = "beide abgelehnt", "entfällt", "entfällt"
                outcome, reason = "gesperrt", "kein befüllter Bestand nach Importfehler"
            elif job == "m7":
                write = "beide abgelehnt" if tool == "ili2pg" else "Ersatz abgelehnt"
                read_job, back = "entfällt", "entfällt"
                outcome = "gesperrt"
                reason = "Mehrfachwerte als Text, " + ("Wertverlust im Original" if tool == "ili2gpkg" else "Importfehler im Original")
            elif job == "read7":
                read_job, back = "nur Original", "entfällt"
                outcome, reason = "bewusst abweichend", "Dataset würde Basketfilter übergehen, bisherige Datei bleibt erhalten"
            elif job.startswith("read") or job.startswith("validate"):
                back = "entfällt"
                reason = "reiner Leseauftrag ohne Datenbankänderung"
            elif job == "write4":
                reason = "INI aus Gegeninstallation, Prüfung und Export auf demselben Bestand"
                back = "INI-Wechsel"
            out.writerow([tool, job, create, write, read_job, back, outcome, reason, suite + "." + method])


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("checkout", type=Path, help="ili2db Git repository containing the 5.5.2 commit")
    parser.add_argument("work", type=Path, help="new private directory outside the project")
    parser.add_argument("--workers", type=int, default=3)
    parser.add_argument("--published-sdks", action="store_true")
    args = parser.parse_args()
    if not os.environ.get("INTERLIS_DB_ARCHIVES") or not Path(os.environ["INTERLIS_DB_ARCHIVES"]).is_absolute():
        parser.error("INTERLIS_DB_ARCHIVES must point to the verified Maven downloads (absolute path)")
    work = args.work.resolve()
    if args.workers < 1 or work.is_relative_to(PROJECT):
        parser.error("use positive workers and a new directory outside the project")
    work.mkdir(mode=0o700, parents=True)
    corpus(args.checkout.resolve(), work)
    (work / "jobs").mkdir()
    probes = prepare_probes(work)
    gradle = ["./gradlew", "-PduckdbSpatial=true"]
    replay = [sys.executable, "tools/replay_ili2db.py", "--frozen", "--workers", str(args.workers)]
    if args.published_sdks:
        replay.append("--published-sdks")
    else:
        gradle.extend(["--include-build", "../interlis-compiler", "--include-build", "../interlis-transfer", "--include-build", "../interlis-validator"])
    env = {k: v for k, v in os.environ.items() if not k.startswith("ILI2DB_")}

    def run(command, **variables):
        subprocess.run(command, cwd=PROJECT, env=dict(env, **variables), check=True)

    run([*gradle, ":interlis-db:downloadIli2dbReferences", ":interlis-db:testInstall"])
    baseline = hashes()
    (work / "archives.sha256").write_text("".join(f"{v}  {k}\n" for k, v in baseline.items()), encoding="utf-8")
    run([*gradle, f"-PinteropWorkers={args.workers}", "-x", ":interlis-db:downloadIli2dbReferences",
         ":interlis-db:dbInteropTest", "--rerun"], ILI2DB_JOB_REPORT=str(work / "jobs"),
        ILI2DB_U_SOURCES=str(work / "test/data"), ILI2DB_PROBES=str(work / "probes"))
    run([sys.executable, "tools/cli_report.py"])
    executed = check_reports(work)
    check_duckdb(work)
    check_cases(work, executed)
    for stage, flags in (("schema", ["--schema-matrix", "--verify-physical"]), ("transfer", ["--transfer-matrix"])):
        if hashes() != baseline:
            raise SystemExit(f"ZIP changed before {stage}")
        run([*replay, *flags, work, work / stage])
    if hashes() != baseline:
        raise SystemExit("ZIP changed during transfer replay")
    schemas = read(work / "schema/comparison.csv")
    if len(schemas) != 348 or len({(r["Backend"], r["Profil"], r["ILI"]) for r in schemas}) != 348:
        raise SystemExit("Incomplete or duplicated schema matrix")
    equal = check_transfers(work)
    check_probes(work, probes, executed)
    (work / "qualified").write_text(f"{equal} transfers\n", encoding="utf-8")


if __name__ == "__main__":
    main()
