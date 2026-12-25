#!/usr/bin/env python3
"""Builds the bundled LOINC table from an unpacked LOINC release (free account at https://loinc.org/downloads/).

Usage:  python3 tools/build_loinc_asset.py --loinc-dir /path/to/Loinc_2.83

Writes app/src/main/assets/loinc_labor.tsv.gz and updates the LONG_COMMON_NAME column of app/src/main/assets/loinc.csv.

How this follows the LOINC license 5.8 (LICENSES/LOINC-License-5.8.txt):
- Condition 2: field names and field contents are copied unchanged. Nothing is trimmed, shortened or replaced; the
  build stops if a value does not fit into the tab-separated format. Columns from the German linguistic variant
  have the same names in the original, so they get the prefix deDE15_.
- Condition 3: records are only left out, never added. Kept are laboratory terms (CLASSTYPE 1) with STATUS ACTIVE and
  a SCALE_TYP of Qn, Ord, OrdQn, SemiQn or Nom.
- Condition 10.2: records with an EXTERNAL_COPYRIGHT_NOTICE (third-party content) are left out.
- Condition 10.3: every code comes with its LONG_COMMON_NAME, also in loinc.csv.

The output is reproducible: same release, same bytes (with the same zlib).
"""
import argparse
import csv
import gzip
import io
from pathlib import Path

ASSETS = Path(__file__).resolve().parents[1] / "app/src/main/assets"
FIELDS = ["LOINC_NUM", "COMPONENT", "PROPERTY", "SYSTEM", "SCALE_TYP", "CLASS", "STATUS", "LONG_COMMON_NAME",
          "SHORTNAME", "EXAMPLE_UCUM_UNITS", "COMMON_TEST_RANK", "RELATEDNAMES2"]
DE_PREFIX = "deDE15_"
DE_FIELDS = ["LONG_COMMON_NAME", "COMPONENT", "SYSTEM", "RELATEDNAMES2"]
HEADER = FIELDS + [DE_PREFIX + f for f in DE_FIELDS]
SCALES = {"Qn", "Ord", "OrdQn", "SemiQn", "Nom"}

csv.field_size_limit(10**9)


def read_table(path):
    with open(path, encoding="utf-8-sig", newline="") as f:
        return {r["LOINC_NUM"]: r for r in csv.DictReader(f)}


def rank(record):
    """Position in the common test ranking; unranked terms (empty or 0) go last."""
    value = record["COMMON_TEST_RANK"]
    return int(value) if value and int(value) > 0 else float("inf")


def select(table):
    kept = [r for r in table.values()
            if r["CLASSTYPE"] == "1" and r["STATUS"] == "ACTIVE" and r["SCALE_TYP"] in SCALES
            and not r["EXTERNAL_COPYRIGHT_NOTICE"].strip()]
    return sorted(kept, key=lambda r: (rank(r), r["LOINC_NUM"]))


def build_rows(table, german):
    rows = []
    for r in select(table):
        de = german.get(r["LOINC_NUM"], {})
        row = [r[f] for f in FIELDS] + [de.get(f, "") for f in DE_FIELDS]
        if any(c in value for value in row for c in "\t\r\n"):
            raise ValueError(f"{r['LOINC_NUM']}: tab or line break in a field, the format cannot hold it unchanged")
        rows.append(row)
    return rows


def write_asset(rows, out):
    text = "".join("\t".join(r) + "\n" for r in [HEADER, *rows])
    with open(out, "wb") as raw, gzip.GzipFile(fileobj=raw, mode="wb", compresslevel=9, mtime=0, filename="") as gz:
        gz.write(text.encode("utf-8"))


def add_names(app_list, table):
    """Fills LONG_COMMON_NAME for the code of each row of loinc.csv (the confirmed one, otherwise the suggested one)."""
    reader = csv.DictReader(io.StringIO(app_list))
    fields = [f for f in reader.fieldnames if f != "LONG_COMMON_NAME"] + ["LONG_COMMON_NAME"]
    out = io.StringIO()
    writer = csv.DictWriter(out, fields, lineterminator="\n")
    writer.writeheader()
    for r in reader:
        code = r["loinc"] or r["loinc_vorschlag"]
        if code and code not in table:
            raise ValueError(f"loinc.csv: unknown code {code} ({r['parameter']})")
        if code and table[code]["EXTERNAL_COPYRIGHT_NOTICE"].strip():
            raise ValueError(f"loinc.csv: third-party content in {code} ({r['parameter']})")
        if code and table[code]["STATUS"] != "ACTIVE":
            print(f"note: {code} ({r['parameter']}) has STATUS {table[code]['STATUS']}")
        r["LONG_COMMON_NAME"] = table[code]["LONG_COMMON_NAME"] if code else ""
        writer.writerow(r)
    return out.getvalue()


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("--loinc-dir", required=True, type=Path)
    ap.add_argument("--assets", default=ASSETS, type=Path)
    a = ap.parse_args(argv)
    table = read_table(a.loinc_dir / "LoincTable/Loinc.csv")
    german = read_table(a.loinc_dir / "AccessoryFiles/LinguisticVariants/deDE15LinguisticVariant.csv")
    rows = build_rows(table, german)
    app_list = a.assets / "loinc.csv"
    named = add_names(app_list.read_text(encoding="utf-8"), table)
    out = a.assets / "loinc_labor.tsv.gz"
    write_asset(rows, out)
    app_list.write_text(named, encoding="utf-8")
    print(f"{len(rows)} terms, {out.stat().st_size / 1e6:.2f} MB -> {out}")


if __name__ == "__main__":
    main()
