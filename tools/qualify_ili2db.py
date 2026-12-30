"""Run the release checks against one set of installed ili2db archives."""
import argparse
import csv
import hashlib
import os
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
BACKENDS = {"geoPackage", "postgis"}
REQUIRED = {
    "JobExchangeTest": {backend + profile for backend in BACKENDS for profile in ("Defaults", "Aligned")},
    "NetworkExchangeTest": BACKENDS,
    "CorpusExchangeTest": BACKENDS | {job + backend for backend in ("GeoPackage", "Postgis")
                                       for job in ("splitOid", "multipleModels", "versions", "projection", "catalogues")},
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


def hashes():
    result = {}
    for directory in ("distributions", "ili2db-reference"):
        for tool in TOOLS:
            path = Path(directory) / f"{tool}-5.5.2.zip"
            with (BUILD / path).open("rb") as stream:
                digest = hashlib.sha256()
                for chunk in iter(lambda: stream.read(1024 * 1024), b""):
                    digest.update(chunk)
                result[str(path)] = digest.hexdigest()
    return result


def check_reports(work):
    # Save the suite counts before the next filtered Gradle test overwrites the XML.
    with (work / "suites.csv").open("x", encoding="utf-8", newline="") as stream:
        out = csv.writer(stream)
        out.writerow(["task", "suite", "tests", "skipped"])
        for task in ("test", "dbTest", "dbInteropTest"):
            suites = set()
            for xml in sorted((BUILD / "test-results" / task).glob("TEST-*.xml")):
                root = ET.parse(xml).getroot()
                name = root.attrib["name"].split(".")[-1]
                suites.add(name)
                tests, skipped = int(root.get("tests")), int(root.get("skipped"))
                if not tests or (skipped and name != "SchemaReplayTest") or int(root.get("errors")) or int(root.get("failures")):
                    raise SystemExit(f"Unexpected result in {xml}")
                executed = {case.get("name").removesuffix("()") for case in root.findall("testcase")}
                missing = REQUIRED.get(name, set()) - executed
                if missing:
                    raise SystemExit(f"Missing tests in {name}: {sorted(missing)}")
                out.writerow([task, name, tests, skipped])
            if not suites:
                raise SystemExit(f"No results for {task}")
            if task == "dbInteropTest":
                required = set(REQUIRED) | {"SchemaExchangeDistributionInteropTest", "DuckDbDistributionInteropTest",
                                            "DuckDbMappingDistributionInteropTest", "DuckDbExchangeDistributionInteropTest"}
                if not required <= suites:
                    raise SystemExit(f"Missing jobs: {required - suites}")
    for tool in TOOLS[:2]:
        for profile in ("default", "aligned"):
            rows = read(work / "jobs" / f"{tool}-{profile}.csv")
            if (len(rows) != 46 or any(r["version"] != "5.5.2" or not r["arguments"] for r in rows)
                    or {r["creator"] for r in rows} != {"reference", "replacement"}):
                raise SystemExit(f"Incomplete job log for {tool} {profile}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("checkout", type=Path, help="ili2db Git repository containing the 5.5.2 commit")
    parser.add_argument("work", type=Path, help="new private directory outside the project")
    parser.add_argument("--workers", type=int, default=3)
    parser.add_argument("--published-sdks", action="store_true")
    args = parser.parse_args()
    work = args.work.resolve()
    if args.workers < 1 or work.is_relative_to(PROJECT):
        parser.error("use positive workers and a new directory outside the project")
    work.mkdir(mode=0o700, parents=True)
    corpus(args.checkout.resolve(), work)
    (work / "jobs").mkdir()
    gradle = ["./gradlew", "-PduckdbSpatial=true"]
    replay = [sys.executable, "tools/replay_ili2db.py", "--frozen", "--workers", str(args.workers)]
    if args.published_sdks:
        replay.append("--published-sdks")
    else:
        gradle.extend(["--include-build", "../interlis-transfer", "--include-build", "../interlis-validator"])
    env = {k: v for k, v in os.environ.items() if not k.startswith("ILI2DB_")}

    def run(command, **variables):
        subprocess.run(command, cwd=PROJECT, env=dict(env, **variables), check=True)

    run([*gradle, ":interlis-db:downloadIli2dbReferences", *[f":interlis-db:{tool}Zip" for tool in TOOLS]])
    baseline = hashes()
    (work / "archives.sha256").write_text("".join(f"{v}  {k}\n" for k, v in baseline.items()), encoding="utf-8")
    run([*gradle, "-x", ":interlis-db:downloadIli2dbReferences", ":interlis-db:test", "--rerun", ":interlis-db:check", ":interlis-db:dbTest", "--rerun",
         ":interlis-db:dbInteropTest", "--rerun"], ILI2DB_JOB_REPORT=str(work / "jobs"),
        ILI2DB_U_SOURCES=str(work / "test/data"))
    check_reports(work)
    for stage, flags in (("schema", ["--schema-matrix", "--verify-physical"]), ("transfer", ["--transfer-matrix"])):
        if hashes() != baseline:
            raise SystemExit(f"ZIP changed before {stage}")
        run([*replay, *flags, work, work / stage])
    if hashes() != baseline:
        raise SystemExit("ZIP changed during transfer replay")


if __name__ == "__main__":
    main()
