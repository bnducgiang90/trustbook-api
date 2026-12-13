"""JDK 17 and Python 3, run from the backend root. Static reachability is an upper bound."""
from collections import defaultdict
from pathlib import Path
import re
import subprocess

methods = {}
routes = {}
for line in subprocess.check_output(['java', 'tools/RouteTrace.java'], encoding='utf8').splitlines():
    key, package, route, tx, calls, procedures, roles = line.split('\t')
    group = methods.setdefault(key, [package, set(), set(), set(), set()])
    for i, value in enumerate((calls, procedures, roles), 1):
        group[i].update(filter(None, value.split(',')))
    if tx == 'true':
        group[4].add(key)
    if route:
        assert route not in routes, route
        routes[route] = key

def walk(key):
    seen, stack = set(), [key]
    while stack:
        item = stack.pop()
        if item in seen or item not in methods:
            continue
        seen.add(item)
        stack.extend(methods[item][1])
    return seen

def compact(names):
    groups = defaultdict(list)
    for item in sorted(names):
        group, name = item.rsplit('.', 1)
        groups[group].append(name)
    return '<br>'.join(group+'.'+', '.join(values) for group, values in groups.items()) or '—'

docs = Path('docs')
rows = []
all_procs = set()
for line in (docs/'be-routes.md').read_text(encoding='utf8').splitlines():
    if not re.match(r'^\| C\d{3} ', line):
        continue
    code, verb, url, handler, caller = [s.strip() for s in line.strip('|').split('|')]
    route = verb+' '+(handler.split()[0].split('.')[1] if verb == 'SCHEDULED' else url)
    key = routes[route]
    seen = walk(key)
    services = {m for m in seen if methods[m][0].startswith('service.')}
    repositories = {m for m in seen if methods[m][0].startswith('repository.')}
    procs, roles, tx = (set().union(*(methods[m][i] for m in seen)) for i in (2, 3, 4))
    all_procs.update(procs)
    if not procs:
        print('No direct procedure:', code, key)
    rows.append([code, route, key, compact(services), compact(repositories), compact(procs),
                 ', '.join(sorted(roles)) or '—', compact(tx)])
assert len(routes) == len(rows) == 202, (len(routes), len(rows))
schema = {}
for file in Path('src/main/resources/db').glob('*.sql'):
    sql = file.read_text(encoding='utf8')
    for match in re.finditer(r'create\s+(?:or replace\s+)?procedure\s+([\w.]+)\s*\(.*?\bas\s+(\$\w*\$)(.*?)\2', sql, re.I|re.S):
        name, _, body = match.groups()
        relations = set(re.findall(r'\b(?:from|join|update|insert\s+into|delete\s+from)\s+((?:public|portal_v2|purchase|commerce)\.\w+)', body, re.I))
        schema[name.lower()] = (file.name, relations)

with (docs/'be-call-paths.md').open('w',encoding='utf8') as out:
    print("""# Đường gọi BE sau chuyển đổi

12/12/2026 · Codex · Đang đối chiếu, chưa nghiệm thu. Chạy lại bằng python tools/route_trace.py với JDK 17. Mã C nối với [tuyến gốc và FE](be-routes.md). Xem [kết quả thử](be-compatibility.md).

Phân tích cây cú pháp theo trường phụ thuộc và lời gọi trong cùng lớp. Bảng gộp các nhánh có thể chạy, kể cả overload, callback và các phương thức riêng. Cột transaction ghi phương thức có annotation trực tiếp hoặc ở cấp lớp, chưa xác nhận proxy hay thứ tự commit. Cột staff chỉ liệt kê vai trò khai báo qua ops.require, ANY gồm admin, ops, sales, legal, finance. Dấu — không có nghĩa là truy cập công khai. Cần đối chiếu interceptor, phiên, scope đơn vị, năm, mã HTTP và nhánh động riêng.

| Mã | HTTP hoặc job | Handler | Service | Repository | Procedure | Staff | Transaction |
|---|---|---|---|---|---|---|---|""",file=out)
    for row in rows:
        print('| '+' | '.join(row)+' |',file=out)
    print("""
## Thủ tục và quan hệ được nhắc trực tiếp

Chỉ liệt kê quan hệ có schema trong câu lệnh tĩnh. Function lồng, SQL động, trigger, thủ tục cũ ngoài repo và tác động gián tiếp cần xem thêm trong DB thử. Dùng tên đầy đủ ghép schema với từng tên sau dấu chấm ở bảng trên.

| Procedure | Migration | Quan hệ |
|---|---|---|""",file=out)
    for proc in sorted(all_procs):
        file, relations = schema.get(proc, ('DDL ngoài danh sách', set()))
        print('| '+proc+' | '+file+' | '+compact(relations)+' |',file=out)
print(len(rows), 'routes and jobs,', len(all_procs), 'procedures,', len(all_procs - schema.keys()), 'outside DDL index')
