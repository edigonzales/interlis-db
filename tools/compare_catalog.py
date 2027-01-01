"""Compare signed schema facts by fixture. Preserve the raw SQL reports for diagnostics."""
from collections import Counter
import csv
import re


def fact(line):
    relation, sign, text = re.fullmatch(r"(.+?) ([+-]) \[(.*)]", line).groups()
    # SchemaReplayTest.render writes quoted SQL strings and unquoted NULL.
    tokens = re.findall(r"'(?:[^']|'')*'|NULL", text)
    if ", ".join(tokens) != text:
        raise ValueError(line)
    fields = [None if v == "NULL" else v[1:-1].replace("''", "'") for v in tokens]
    if relation in ("columns", "primary order"):
        del fields[1]
    elif relation == "indexes" and len(fields) == 10 and fields[3] == "1":
        del fields[5]  # SQLite key position, retaining direction, collation and key membership
    elif relation == "foreign keys":
        del fields[2]  # retain key ID and the source/target column pair
    elif relation in ("constraints", "indexes"):
        sql = fields[-1] or ""
        key = re.fullmatch(r"(PRIMARY KEY|UNIQUE|CREATE UNIQUE INDEX .+ USING btree) \(([\w, ]+)\)", sql)
        foreign = re.fullmatch(r"FOREIGN KEY \(([\w, ]+)\) REFERENCES ([\w.<>]+)\(([\w, ]+)\)(.*)", sql)
        if key:
            names = key[2].split(", ")
            prefix = key[1]
            # PostgreSQL can derive the index name from the ordered column list.
            if fields[1] == "_".join([fields[0], *names, "key"]):
                if relation == "indexes":
                    prefix = prefix.replace("INDEX " + fields[1] + " ON", "INDEX <derived> ON", 1)
                fields[1] = "<derived>"
            fields[-1] = (prefix, tuple(sorted(names)))
        elif foreign:
            source, target = foreign[1].split(", "), foreign[3].split(", ")
            if len(source) != len(target):
                raise ValueError(line)
            if fields[1] == "_".join([fields[0], *source, "fkey"]):
                fields[1] = "<derived>"
            pairs = zip(source, target)
            fields[-1] = (foreign[2], tuple(sorted(pairs)), foreign[4])
    return (relation, *fields), 1 if sign == "+" else -1


def summary(folder, filename):
    with (folder / filename).open(encoding="utf-8", newline="") as stream:
        rows = list(csv.DictReader(stream))
    keys = [(r["Backend"], r["Profil"], r["ILI"]) for r in rows]
    statuses = {key: {k: v for k, v in row.items() if k not in ("Referenzvariation", "Unterschiede")}
                for key, row in zip(keys, rows)}
    if len(statuses) != len(keys):
        raise ValueError("Duplicate schema case")
    delta = Counter()
    with (folder / "differences.csv").open(encoding="utf-8", newline="") as stream:
        for row in csv.DictReader(stream):
            value, direction = fact(row["Differenz"])
            for index in row["Fälle"].split():
                delta[keys[int(index)], value] += direction
    return statuses, delta


def verify(folder, baseline):
    expected, before = summary(baseline, "schema.csv")
    actual, after = summary(folder, "comparison.csv")
    changed = {k for k in actual.keys() | expected.keys() if actual.get(k) != expected.get(k)}
    after.subtract(before)
    differences = [f"{key} {n:+}" for key, n in after.items() if n]
    if changed or differences:
        raise SystemExit(f"Schema outcomes changed: {sorted(changed)}. Catalog differences: {differences[:10]}")
