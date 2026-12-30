#!/usr/bin/env python3
"""Compares the contents of two APKs, leaving out the signature: tools/compare_apk.py published.apk rebuilt.apk"""
import re
import sys
import zipfile

SIGNATURE = re.compile(r"META-INF/(MANIFEST\.MF|[^/]+\.(SF|RSA|DSA|EC))$")


def contents(path):
    with zipfile.ZipFile(path) as z:
        names = [i.filename for i in z.infolist()]
        if len(names) != len(set(names)):
            sys.exit(f"{path}: an entry appears twice")
        return {n: z.read(n) for n in names if not SIGNATURE.match(n)}


def main():
    if len(sys.argv) != 3:
        sys.exit(__doc__)
    a, b = contents(sys.argv[1]), contents(sys.argv[2])
    found = [f"only in the first: {n}" for n in sorted(a.keys() - b.keys())]
    found += [f"only in the second: {n}" for n in sorted(b.keys() - a.keys())]
    found += [f"different: {n} ({len(a[n])} and {len(b[n])} bytes)" for n in sorted(a.keys() & b.keys()) if a[n] != b[n]]
    print("\n".join(found) or f"Same contents, {len(a)} entries")
    sys.exit(bool(found))


if __name__ == "__main__":
    main()
