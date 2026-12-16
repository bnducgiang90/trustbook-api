"""Calls the voucher entry APIs of a running backend with the two synthetic users.

Use only against a backend started on the isolated test database, after seed-test-data.sql
was loaded with a login hash. Reads TB_SEED_PASSWORD; TB_API defaults to http://localhost:8081.
Every run creates new vouchers. Exits 1 when any step fails.
"""
import io
import json
import os
import sys
import time
import urllib.error
import urllib.request
import uuid
import zipfile

BASE = os.environ.get('TB_API', 'http://localhost:8081')
MST = '9800000001'
WORKSPACE = '98000000-0000-4000-8000-0000000000aa'
failures = []


def request(method, path, token=None, body=None):
    data = None if body is None else json.dumps(body).encode()
    headers = {'Content-Type': 'application/json'}
    if token:
        headers['Authorization'] = 'Bearer ' + token
    try:
        with urllib.request.urlopen(urllib.request.Request(BASE + path, data, headers, method=method), timeout=60) as reply:
            raw, status, kind = reply.read(), reply.status, reply.headers.get('Content-Type', '')
    except urllib.error.HTTPError as error:
        raw, status, kind = error.read(), error.code, error.headers.get('Content-Type', '')
    if 'json' in kind:
        return status, json.loads(raw or b'null')
    return status, raw


def step(name, method, path, token, body=None, check=None):
    status, reply = request(method, path, token, body)
    failed = status != 200 or (isinstance(reply, dict) and str(reply.get('errorCode', reply.get('error_code', '000'))) != '000')
    if not failed and check is not None:
        failed = not check(reply)
    detail = ''
    if failed:
        failures.append(name)
        detail = ' | ' + (json.dumps(reply, ensure_ascii=False) if isinstance(reply, (dict, list)) else repr(reply[:200]))[:400]
    print(f"{'FAIL' if failed else 'ok  '} {status} {name}{detail}")
    return reply


def login(user):
    status, reply = request('POST', '/api/auth/login', body={'username': user, 'password': os.environ['TB_SEED_PASSWORD']})
    if status != 200:
        sys.exit(f'Đăng nhập {user} thất bại: {status}')
    print('ok   200 đăng nhập ' + user)
    return reply['accessToken']


def payload(debit, credit, amount, **extra):
    body = {'currency': 'VND', 'header': {'tenDonVi': 'Khách hàng thử Một', 'maSoThue': '9800000101'},
            'entries': [{'debit': debit, 'credit': credit, 'amount': amount}]}
    body.update(extra)
    return body


def flow(name, kind, content, author, approver, draft):
    """Saves a draft, sends it, approves it and posts it. Returns the posted voucher."""
    voucher = str(uuid.uuid4())
    day = '2026-02-10'
    if draft:
        step(f'{name}: lưu nháp', 'PUT', f'/api/portal/work/vouchers/{voucher}', author,
             {'title': name, 'date': day, 'version': 0, 'details': dict(content, kindKey=kind)})
    sent = step(f'{name}: gửi duyệt', 'POST', '/api/portal/voucher-reviews', author,
                {'id': voucher, 'day': day, 'kind': kind, 'title': name, 'payload': content})
    approved = step(f'{name}: duyệt', 'POST', f'/api/portal/voucher-reviews/{voucher}', approver,
                    {'action': 'approve', 'version': sent.get('version', 0), 'reason': 'Thử'})
    posted = step(f'{name}: ghi sổ', 'POST', f'/api/portal/voucher-reviews/{voucher}', approver,
                  {'action': 'post', 'version': approved.get('version', 0), 'reason': 'Thử'},
                  lambda r: r.get('state') == 'posted')
    return voucher, posted


author = login('ketoan@seed.test')
manager = login('quanly@seed.test')

settings = step('đọc thiết lập chứng từ', 'GET', '/api/portal/settings/vouchers', manager)
saved = step('lưu thiết lập chứng từ (bật chờ hóa đơn)', 'PUT', '/api/portal/settings/vouchers', manager,
             {'numbering': 'on_approve', 'overstock': 'warn', 'pending_invoice': True, 'version': settings.get('version', 0)})

flow('Phiếu chi', 'phieuchitienmat', payload('642', '111', 100000), author, manager, True)

sale = payload('131', '511', 200000, invoiceOut=[{'nguoiMuaBan': 'Khách lẻ', 'tienHang': 200000, 'thueSuat': 10,
                                                  'tienThue': 20000, 'tongTien': 220000, 'hangHoaChiuThue': '32'}])
sale['entries'][0]['chiTietNo'] = '9800000101'
voucher, posted = flow('Bán hàng', 'banhangthutiensau', sale, author, manager, True)
step('điền hóa đơn sau khi ghi sổ', 'POST', f'/api/portal/voucher-reviews/{voucher}/invoice', author,
     {'version': posted.get('version', 0), 'line': 1, 'mauHoaDon': '1', 'kyHieu': 'C26', 'soHoaDon': str(int(time.time()) % 10_000_000),
      'ngayHoaDon': '2026-02-10', 'maTraCuu': '', 'reason': ''})

step('trả thiết lập về mặc định', 'PUT', '/api/portal/settings/vouchers', manager,
     {'numbering': 'on_approve', 'overstock': 'warn', 'pending_invoice': False, 'version': saved.get('version', 0)})

code = 'NV' + uuid.uuid4().hex[:6].upper()
employee = {'table_code': 'tbldmcanbo_141', 'ma': code, 'ten': 'Nhân viên thử', 'bo_phan': 'Kế toán', 'chuc_vu': 'Nhân viên',
            'trang_thai': 1, 'is_new': True}
step('thêm nhân viên', 'POST', '/api/dm/upsert', manager, employee)
step('sửa nhân viên', 'POST', '/api/dm/upsert', manager, dict(employee, ten='Nhân viên thử đã sửa', is_new=False))
step('tìm nhân viên', 'POST', '/api/dm/search', manager, {'table_code': 'tbldmcanbo_141', 'search': code, 'page': 1, 'pageSize': 10},
     lambda r: code in json.dumps(r))

partner = {'table_code': 'tbldmkhachhang', 'id': 'seed-khach-1', 'mst_kh_ncc': '9800000101', 'ten_congty': 'Khách hàng thử Một',
           'dia_chi': 'Địa chỉ thử', 'khach_hang': True, 'nha_cungcap': False, 'trang_thai': 1,
           'tai_khoan': '', 'ngan_hang': ''}
account = [{'code': '0001112223', 'name': 'Ngân hàng thử', 'active': True}]
step('thêm tài khoản ngân hàng', 'POST', '/api/dm/upsert', manager, dict(partner, bank_accounts=account))
step('ngừng dùng tài khoản ngân hàng', 'POST', '/api/dm/upsert', manager,
     dict(partner, bank_accounts=[dict(account[0], active=False)]))

step('danh sách chứng từ', 'GET', '/api/portal/voucher_list?from=2026-01-01&to=2026-12-31', author,
     check=lambda r: r.get('total', 0) >= 2)
step('số lượng menu', 'GET', '/api/portal/voucher_counts?from=2026-01-01&to=2026-12-31', author)
step('danh sách chứng từ cũ', 'GET', '/api/portal/documents?from=2026-01-01&to=2026-12-31', author)
step('hàng đợi duyệt', 'GET', '/api/portal/voucher-reviews', manager)


def archive(expected):
    def check(reply):
        names = zipfile.ZipFile(io.BytesIO(reply)).namelist()
        return len(names) >= expected
    return check


step('xuất toàn bộ sổ (28 tệp)', 'GET', f'/api/commerce/workspaces/{WORKSPACE}/units/{MST}/export', manager, check=archive(28))
step('xuất danh mục khách hàng', 'GET', '/api/dm/customers/export', manager)
step('xuất số dư đầu kỳ', 'GET', '/api/portal/opening/accounts/export', manager)

print(f'{len(failures)} bước lỗi' + (': ' + ', '.join(failures) if failures else ''))
sys.exit(1 if failures else 0)
