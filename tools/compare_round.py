"""Compare sanitized compatibility logs produced by compatibility-round.ps1."""
from collections import defaultdict
from pathlib import Path
import argparse
import re

parser = argparse.ArgumentParser()
parser.add_argument("directory", type=Path)
parser.add_argument("--snapshot", default="v38r", choices=["v38", "v38r"])
args = parser.parse_args()

def read(phase):
    data = (args.directory / f"{args.snapshot}-{phase}.txt").read_bytes()
    content = data.decode("utf16" if data.startswith((b"\xff\xfe", b"\xfe\xff")) else "utf-8-sig")
    hashes = defaultdict(list)
    for line in content.splitlines():
        match = re.fullmatch(r"(.+) ([0-9a-f]{64})", line)
        if match:
            hashes[match[1]].append(match[2])
    database = "b2" if phase == "B3" else phase.lower()
    expected = 7 if phase == "B3" else 4
    if f"tb_{args.snapshot}_{database}|{expected}|{expected}" not in content.splitlines():
        raise SystemExit(f"{phase}: missing independent reconciliation")
    for marker in ("PASS Chrome purchase", "PASS Chrome trial", "Accounts: 5 verified object rows: 1"):
        if marker not in content:
            raise SystemExit(f"{phase}: missing {marker}")
    return hashes

a, b1, b2, b3 = (read(p) for p in ("A","B1","B2","B3"))
for suite in ("Contract 11", "Portal actions 23", "Workspace 64", "Onboarding 16", "Catalog canonical"):
    if len(a[suite]) != 1 or not a[suite] == b1[suite] == b2[suite]:
        raise SystemExit(f"{suite}: A/B1/B2 missing or different")
    print("A/B1/B2",suite,a[suite][0])
for suite in ("Periods 15","Portal 70"):
    if len(b2[suite]) != 2 or b2[suite][-1:] != b3[suite]:
        raise SystemExit(f"{suite}: B2/B3 missing or different")
    print("B2/B3",suite,b3[suite][0])
for suite in sorted(set(a) | set(b1) | set(b2)):
    if not a[suite] == b1[suite] == b2[suite]:
        print("Review across independent fixtures:", suite)
