"""Tests for build_loinc_asset.py with an invented mini release. Run: python3 -m unittest discover tools"""
import csv
import gzip
import tempfile
import unittest
from pathlib import Path

import build_loinc_asset as b

COLS = b.FIELDS + ["CLASSTYPE", "EXTERNAL_COPYRIGHT_NOTICE"]


def term(num, **changes):
    r = dict.fromkeys(COLS, "")
    r.update(LOINC_NUM=num, COMPONENT="Foo", SCALE_TYP="Qn", CLASSTYPE="1", STATUS="ACTIVE", LONG_COMMON_NAME=f"Foo {num}")
    r.update(changes)
    return r


def write_csv(path, cols, rows):
    path.parent.mkdir(parents=True, exist_ok=True)
    with open(path, "w", encoding="utf-8", newline="") as f:
        w = csv.DictWriter(f, cols)
        w.writeheader()
        w.writerows(rows)


class BuildTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.dir = Path(tmp.name)
        self.assets = self.dir / "assets"
        self.assets.mkdir()
        (self.assets / "loinc.csv").write_text(
            "parameter,loinc,loinc_vorschlag,ucum\nA,1-1,,mg/L\nB,,2-2,\nC,,,\n", encoding="utf-8")

    def build(self, *terms):
        write_csv(self.dir / "LoincTable/Loinc.csv", COLS, terms)
        write_csv(self.dir / "AccessoryFiles/LinguisticVariants/deDE15LinguisticVariant.csv",
                  ["LOINC_NUM", *b.DE_FIELDS],
                  [{"LOINC_NUM": "2-2", "LONG_COMMON_NAME": "Fuh", "COMPONENT": "Fuh", "SYSTEM": "Blut", "RELATEDNAMES2": "x" * 500}])
        b.main(["--loinc-dir", str(self.dir), "--assets", str(self.assets)])
        with gzip.open(self.assets / "loinc_labor.tsv.gz", "rt", encoding="utf-8", newline="") as f:
            lines = f.read().split("\n")[:-1]
        self.assertEqual(b.HEADER, lines[0].split("\t"))
        return [dict(zip(b.HEADER, line.split("\t"), strict=True)) for line in lines[1:]]

    def test_filter_and_order(self):
        rows = self.build(
            term("1-1", COMMON_TEST_RANK="5"), term("2-2", COMMON_TEST_RANK="1"), term("3-3", COMMON_TEST_RANK="0"),
            term("4-4", STATUS="DEPRECATED"), term("5-5", SCALE_TYP="Doc"), term("6-6", CLASSTYPE="2"),
            term("7-7", EXTERNAL_COPYRIGHT_NOTICE="Copyright Example"))
        self.assertEqual(["2-2", "1-1", "3-3"], [r["LOINC_NUM"] for r in rows])

    def test_contents_unchanged(self):
        long = 'a "b"; ' * 200
        rows = self.build(term("1-1"), term("2-2", RELATEDNAMES2=long))
        self.assertEqual(long, rows[1]["RELATEDNAMES2"])
        self.assertEqual("x" * 500, rows[1]["deDE15_RELATEDNAMES2"])
        self.assertEqual("", rows[0]["deDE15_COMPONENT"])

    def test_tab_stops_the_build(self):
        with self.assertRaises(ValueError):
            self.build(term("1-1"), term("2-2", COMPONENT="a\tb"))

    def test_app_list_gets_names(self):
        self.build(term("1-1"), term("2-2", LONG_COMMON_NAME="Foo, bar"))
        want = ('parameter,loinc,loinc_vorschlag,ucum,LONG_COMMON_NAME\n'
                'A,1-1,,mg/L,Foo 1-1\nB,,2-2,,"Foo, bar"\nC,,,,\n')
        path = self.assets / "loinc.csv"
        self.assertEqual(want, path.read_text(encoding="utf-8"))
        self.build(term("1-1"), term("2-2", LONG_COMMON_NAME="Foo, bar"))   # a second run changes nothing
        self.assertEqual(want, path.read_text(encoding="utf-8"))


if __name__ == "__main__":
    unittest.main()
