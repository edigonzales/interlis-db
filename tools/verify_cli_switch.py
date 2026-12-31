"""Verify the CLI switch on a temporary copy, using two independently built distributions."""

import argparse
import json
from pathlib import Path
from shutil import copy2
import sqlite3
import subprocess
import tempfile
from zipfile import ZipFile


def verify(script, previous, work):
    fixtures = Path(__file__).resolve().parents[1] / "interlis-db/src/dbInteropTest/resources/ili2db-5.5.2"
    for name in ("Simple23.ili", "Simple23a.xtf"):
        copy2(fixtures / name, work)
    with ZipFile(previous) as archive:
        archive.extractall(work / "previous")

    def product(code, *args):
        process = subprocess.run([script, *args, "--json"], cwd=work, capture_output=True, timeout=90)
        result = json.loads(process.stdout)
        if result["exitCode"] != code or process.returncode != code:
            raise RuntimeError(result)
        return result

    def old(action, *args):
        subprocess.run(["java", "-jar", "previous/ili2gpkg-5.5.2.jar", action, "--dbfile", "copy.gpkg",
                        "--models", "Simple23", "--modeldir", "%ILI_FROM_DB", *args],
                       cwd=work, timeout=90, check=True, capture_output=True)

    if product(0, "version")["cliVersion"] != 2:
        raise RuntimeError("Expected CLI 2")
    target = ["--backend", "gpkg", "--db-file", "new.gpkg", "--offline"]
    product(0, "schemaimport", *target, "--create-basket-col", "--create-tid-col", "Simple23.ili")
    info = product(0, "import", *target, "--import-tid", "--import-bid", "--dataset", "demo", "Simple23a.xtf")
    if info["commit"] != "committed":
        raise RuntimeError(info)
    copy2(work / "new.gpkg", work / "copy.gpkg")
    before = (work / "copy.gpkg").read_bytes()
    product(2, "--delete", "--dbfile", "copy.gpkg", "--dataset", "demo")
    if before != (work / "copy.gpkg").read_bytes():
        raise RuntimeError("Old syntax changed the database")
    old("--validate")
    old("--export", "--exportTid", "again.xtf")
    if 'TID="o1"' not in (work / "again.xtf").read_text(encoding="utf-8"):
        raise RuntimeError("Previous installation lost the transfer ID")
    with sqlite3.connect(work / "copy.gpkg") as connection:
        initial = connection.execute("SELECT t_id,t_basket,t_ili_tid,attr1 FROM classa1").fetchall()
    old("--delete", "--dataset", "demo")
    product(0, "validate", *target, "--model", "Simple23")
    with sqlite3.connect(work / "new.gpkg") as original, sqlite3.connect(work / "copy.gpkg") as copy:
        rows = original.execute("SELECT t_id,t_basket,t_ili_tid,attr1 FROM classa1").fetchall()
        if not initial or rows != initial or copy.execute("SELECT count(*) FROM classa1").fetchone()[0]:
            raise RuntimeError("Switch did not preserve the independent original")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("script", type=Path, help="installed interlis-db launcher")
    parser.add_argument("previous", type=Path, help="previous interlis-db ili2gpkg-5.5.2.zip")
    options = parser.parse_args()
    with tempfile.TemporaryDirectory() as folder:
        verify(options.script.resolve(strict=True), options.previous.resolve(strict=True), Path(folder))
