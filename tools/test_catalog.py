import csv
from pathlib import Path
import tempfile
import unittest

from compare_catalog import fact, verify
from compare_xtf import document


class CatalogTest(unittest.TestCase):
    def test_column_order_and_missing_column(self):
        with tempfile.TemporaryDirectory() as tmp:
            folder = Path(tmp)
            baseline = folder / "baseline"
            baseline.mkdir()
            for file in [baseline / "schema.csv", folder / "comparison.csv"]:
                file.write_text("Backend,Profil,ILI,DB\npg,default,test.ili,OK\n", encoding="utf-8")
            (baseline / "differences.csv").write_text("Differenz,Fälle\n", encoding="utf-8")
            def write(lines):
                with (folder / "differences.csv").open("w", newline="", encoding="utf-8") as out:
                    writer = csv.writer(out)
                    writer.writerow(["Differenz", "Fälle"])
                    for line in lines:
                        writer.writerow([line, 0])
            rows = ["columns - ['t', '1', 'a', 'text']", "columns + ['t', '2', 'a', 'text']",
                    "columns - ['t', '2', 'b', 'bigint']", "columns + ['t', '1', 'b', 'bigint']"]
            write(rows)
            verify(folder, baseline)
            write(rows[:-1])
            with self.assertRaises(SystemExit):
                verify(folder, baseline)

    def test_foreign_key_pairing(self):
        def fk(source, target):
            return fact(f"constraints + ['t', 'fk', 'f', 'FOREIGN KEY ({source}) REFERENCES u({target})']")
        self.assertEqual(fk("a, b", "x, y"), fk("b, a", "y, x"))
        self.assertNotEqual(fk("a, b", "x, y"), fk("a, b", "y, x"))

    def test_generated_names(self):
        for suffix, expression, target in [("key", "UNIQUE", ""), ("fkey", "FOREIGN KEY", " REFERENCES u(x, y)")]:
            def constraint(columns, name, ref):
                return fact(f"constraints + ['t', 't_{name}_{suffix}', 'k', '{expression} ({columns}){ref}']")
            self.assertEqual(constraint("a, b", "a_b", target),
                             constraint("b, a", "b_a", target.replace("x, y", "y, x")))

    def test_transfer_value(self):
        fixture = Path(__file__).resolve().parents[1] / "interlis-db/src/dbTestSupport/resources/Places.xtf"
        with tempfile.TemporaryDirectory() as tmp:
            changed = Path(tmp) / "other.xtf"
            changed.write_text(fixture.read_text(encoding="utf-8").replace("Bern", "Thun"), encoding="utf-8")
            sql = ({}, {}, {})
            self.assertNotEqual(document(fixture, sql), document(changed, sql))


if __name__ == "__main__":
    unittest.main()
