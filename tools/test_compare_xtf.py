"""Negative controls for the comparison between independent imports."""
from pathlib import Path
import tempfile
import unittest
import xml.etree.ElementTree as ET

from compare_xtf import X23, compare

SOURCE = Path(__file__).resolve().parents[1] / "interlis-db/src/dbInteropTest/resources/ili2db-5.5.2/Assoc1b.xtf"


class TransferComparison(unittest.TestCase):
    def setUp(self):
        work = tempfile.TemporaryDirectory()
        self.addCleanup(work.cleanup)
        self.left, self.right = (Path(work.name) / name for name in ("a", "b"))
        self.left.mkdir()
        self.right.mkdir()

    def write(self, folder, start, stored=False):
        root = ET.parse(SOURCE)
        ids = {obj.get("TID"): str(start + i) for i, obj in enumerate(root.findall(".//*[@TID]"))}
        rows = []
        for node in root.iter():
            if "TID" in node.attrib:
                number = ids[node.get("TID")]
                rows.append(f"{node.tag}\t{number}\t{number if stored else ''}\n")
                node.set("TID", number)
            if "REF" in node.attrib:
                node.set("REF", ids[node.get("REF")])
        (folder / "rows.tsv").write_text("".join(rows), encoding="utf-8")
        root.write(folder / "reader.xtf")
        return root

    def test_reference_requires_the_same_bijection_as_its_target(self):
        self.write(self.left, 10)
        root = self.write(self.right, 20)
        self.assertEqual("gleich", compare(self.left, "reader", self.right, "reader"))
        nested, other = (root.find(".//" + X23 + name) for name in ("refa2", "b3"))
        nested.attrib["REF"], other.attrib["REF"] = other.attrib["REF"], nested.attrib["REF"]
        root.write(self.right / "reader.xtf")
        self.assertEqual("XTF", compare(self.left, "reader", self.right, "reader"))

    def test_stored_numeric_ids_are_fixed(self):
        self.write(self.left, 10, True)
        self.write(self.right, 20, True)
        self.assertEqual("SQL", compare(self.left, "reader", self.right, "reader"))

    def test_stored_number_colliding_with_another_sql_key_stays_fixed(self):
        for folder, start in ((self.left, 10), (self.right, 20)):
            root = self.write(folder, start)
            # TID 11 belongs to the first object. On the left another row has SQL key 11.
            for node in root.iter():
                for attr in ("TID", "REF"):
                    if node.get(attr) == str(start + 1):
                        node.set(attr, str(start + 100))
                    elif node.get(attr) == str(start):
                        node.set(attr, "11")
            root.write(folder / "reader.xtf")
            rows = folder / "rows.tsv"
            lines = rows.read_text().splitlines()
            lines[0] += "11"
            lines[1] = lines[1].replace(f"\t{start + 1}\t", f"\t{start + 100}\t")
            if folder == self.left:
                lines.append("extra\t11\t")
            else:
                lines.append("extra\t99\t")
            rows.write_text("\n".join(lines))
        self.assertEqual("gleich", compare(self.left, "reader", self.right, "reader"))
        root = ET.parse(self.right / "reader.xtf")
        root.find(".//*[@TID='11']").set("TID", "99")
        root.write(self.right / "reader.xtf")
        self.assertEqual("XTF", compare(self.left, "reader", self.right, "reader"))

    def test_one_database_never_renumbers(self):
        self.write(self.left, 10)
        self.write(self.right, 20).write(self.left / "other.xtf")
        self.assertEqual("XTF", compare(self.left, "reader", self.left, "other"))

    def test_wrong_basket_and_reordered_children(self):
        self.write(self.left, 10)
        root = self.write(self.right, 10)
        role = root.find(".//" + X23 + "a2")
        role.set("BID", "wrong")
        root.write(self.right / "reader.xtf")
        self.assertEqual("XTF", compare(self.left, "reader", self.right, "reader"))
        del role.attrib["BID"]
        obj = root.find(".//" + X23 + "Assoc1.Test.ClassB2")
        obj[:] = reversed(list(obj))
        root.write(self.right / "reader.xtf")
        self.assertEqual("XTF", compare(self.left, "reader", self.right, "reader"))
