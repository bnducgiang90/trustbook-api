"""Run from the BE root against the frozen Git sources."""
import re
import subprocess
from pathlib import Path

base = '63ff61a95f2189a2bce24e2bad76c8ae7ff41b23'
fe = Path('../klkt-accouting-web-v2/src')
assert subprocess.check_output(['git','-C',str(fe),'rev-parse','HEAD'],text=True).strip() == 'a63d80b9a3d34d8b14fe0319de3e14b9eb326700'
sources = {p.relative_to(fe).as_posix(): p.read_text(encoding='utf-8') for p in fe.rglob('*')
           if p.suffix in ('.vue', '.js', '.ts')}
routes = []
for file in subprocess.check_output(['git','ls-tree','-r','--name-only',base,'src/main/java'], text=True).splitlines():
    if not file.endswith('.java'):
        continue
    code = subprocess.check_output(['git','show',base+':'+file]).decode()
    prefix = re.search(r'(?m)^\s*@RequestMapping\("([^"]+)"',code)
    for m in re.finditer(r'(?m)^[ \t]*(?:@Transactional[ \t]+)?@(Get|Post|Put|Patch|Delete|Scheduled)(?:Mapping)?\b(?:\(([^\n]*)\))?',code):
        kind, args = m[1], m[2] or ''
        path = re.search(r'"([^"]*)"', args)
        url = (prefix[1] if prefix else '') + (path[1] if path else '')
        condition = re.search(r'params\s*=\s*"([^"]+)"',args)
        if condition:
            url += '?' + condition[1]
        method = re.search(r'(?m)^\s*[\w.<>?, \[\]]+\s+(\w+)\s*\(',code[m.end():])
        assert method, (file, m[0])
        handler = Path(file).stem + '.' + method[1]
        if kind == 'Scheduled':
            url, callers = 'Spring', ['scheduler']
        else:
            key = url.removeprefix('/api').split('{')[0].rstrip('/')
            callers = [name for name,src in sources.items() if key and key in src]
        line = code[:m.start()].count('\n')+1
        routes.append((kind.upper(),url,handler,line,callers))
with open('docs/be-routes.md','w',encoding='utf8') as out:
    print('# BE-00 · Kiểm kê tĩnh tại 63ff61a\n',file=out)
    print('12/12/2026 · Codex · Đang đối chiếu. Tạo bằng tools/routes.py. Số dòng theo bản gốc. FE a63d80b chỉ khớp tiền tố URL, có thể thừa hoặc thiếu bên gọi động. Dấu ? cần truy vết. Xem [kết quả chạy](be-compatibility.md).\n',file=out)
    print('| Mã | Method | Đường dẫn | Handler và dòng | FE có tiền tố tương ứng |\n|---|---|---|---|---|',file=out)
    for i,(method,url,handler,line,callers) in enumerate(sorted(routes,key=lambda x: (x[:2] == ('POST','/api/commerce/cash/{mst}/dues'),not x[1].startswith('/api/purchases'),x[1],x[0])),1):
        print(f'| C{i:03} | {method} | {url} | {handler} L{line} | {", ".join(callers) or "?"} |',file=out)

manifest = sorted(method+' '+url for method,url,*_ in routes if method != 'SCHEDULED')
assert len(manifest) == 198 and len(routes) == 202
Path('src/test/resources/http-63ff61a.txt').write_text('\n'.join(manifest)+'\n',encoding='utf8')
