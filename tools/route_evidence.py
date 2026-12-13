"""Summarize sanitized Node traces. Call from the BE root with the B2 and B3 TSV paths."""
from collections import defaultdict
from pathlib import Path
import re
import sys

routes = {}
for row in Path("docs/be-routes.md").read_text(encoding="utf8").splitlines():
    if re.match(r"^\| C\d{3} ", row):
        code, verb, url, *_ = [cell.strip() for cell in row.strip("|").split("|")]
        if verb != "SCHEDULED":
            routes[verb+" "+url] = code
assert len(routes) == 198
if len(sys.argv) != 3:
    raise SystemExit("Expected B2 and B3 TSV files")
seen = defaultdict(lambda: defaultdict(set))
for phase, filename in zip(("B2", "B3"), sys.argv[1:]):
    for line in Path(filename).read_text(encoding="utf8").splitlines():
        test, route, status = line.split("\t")
        if route not in routes or not re.fullmatch(r"[a-z-]+\.mjs", test) or not re.fullmatch("[1-5][0-9]{2}",status):
            raise ValueError("Unrecognized route or test in local trace")
        seen[route][phase].add(test+" "+status)

def summary(route, phase):
    return "<br>".join(sorted(seen.get(route, {}).get(phase, ()))) or "—"

with Path("docs/be-http-evidence.md").open("w",encoding="utf8") as out:
    print("# BE-04b · Phản hồi HTTP trên v38r", file=out)
    print("\n12/12/2026 · Codex · Đang kiểm thử. Đã quan sát",len(seen),"trong 198 tuyến bằng fetch của Node. Mỗi ô ghi tên test và HTTP status. B3 chỉ chạy tập quay lui. Dấu — là chưa có dấu vết trong tập này. Trình duyệt, JUnit và job được kiểm riêng. Tên tuyến lấy từ bản gốc. Tiếp tục đối chiếu quyền và nội dung phản hồi theo [đường gọi](be-call-paths.md).",file=out)
    print("\n| Mã | Tuyến | B2 | B3 |\n|---|---|---|---|",file=out)
    for route, code in routes.items():
        print("|",code,"|",route,"|",summary(route,"B2"),"|",summary(route,"B3"),"|",file=out)
print(len(seen),"observed routes")
