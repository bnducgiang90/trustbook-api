"""Build the TT99-2026 chart of accounts template from the Ministry of Finance spreadsheet.

    python tools/build-tt99-template.py PATH_TO_XLSX

Writes src/main/resources/db/catalog-template-tt99.sql (idempotent data for public.dm_template_*) and
docs/tt99-template-review.md, the list of corrections a chief accountant must confirm before the template is published.
The spreadsheet has misaligned names, a code typed twice and spelling mistakes; every fix below is listed in the review.
"""
import sys
from pathlib import Path

import openpyxl

ROOT = Path(__file__).resolve().parents[1]
SQL = ROOT / 'src' / 'main' / 'resources' / 'db' / 'catalog-template-tt99.sql'
REVIEW = ROOT / 'docs' / 'tt99-template-review.md'
TEMPLATE = 'TT99-2026'

# Row fixes: (code as typed, name as typed) -> (code, name, reason). Matched on the code and the start of the name.
CODE_FIXES = {
    ('214', 'Xây dựng cơ bản dở dang'): ('241', 'Xây dựng cơ bản dở dang', 'Bảng gõ 214 lần thứ hai; các tài khoản con 2411 đến 2414 cho thấy đây là TK 241'),
    ('121', 'Đầu tư nắm giữ đến ngày đáo hạn'): ('121', 'Chứng khoán kinh doanh', 'Tên của TK 128 bị đặt lên dòng TK 121; TK 121 giữ tên Chứng khoán kinh doanh'),
    ('128', ''): ('128', 'Đầu tư nắm giữ đến ngày đáo hạn', 'Dòng TK 128 trong bảng bị trống tên'),
}
# Sub-accounts listed only in the TT200 columns of the sheet but kept by TT99 under TK 121.
KEPT_FROM_TT200 = [
    ('1211', 'Cổ phiếu'), ('1212', 'Trái phiếu'), ('1218', 'Chứng khoán và công cụ tài chính khác'),
]
SPELLING = [
    ('Qũy', 'Quỹ'), ('chi khí khấu hao', 'Chi phí khấu hao'), ('cố đinh', 'cố định'), ('hiên hành', 'hiện hành'),
    ('Chứn khoán', 'Chứng khoán'),
]
# Accounts whose ledger is kept per counterparty or per item (flags of public.tbldmtaikhoan).
PER_PARTNER = {'131', '1368', '1388', '141', '244', '331', '3368', '3388', '344'}
PER_ITEM_PREFIX = ('151', '152', '153', '154', '155', '156', '157', '158')

CURRENCIES = [
    ('USD', 'Đô la Mỹ'), ('EUR', 'Euro'), ('JPY', 'Yên Nhật'), ('CNY', 'Nhân dân tệ Trung Quốc'), ('KRW', 'Won Hàn Quốc'),
    ('GBP', 'Bảng Anh'), ('AUD', 'Đô la Úc'), ('SGD', 'Đô la Singapore'), ('HKD', 'Đô la Hồng Kông'), ('THB', 'Baht Thái Lan'),
    ('TWD', 'Đô la Đài Loan'), ('CAD', 'Đô la Canada'), ('CHF', 'Franc Thụy Sĩ'),
]
WAREHOUSES = [('156', 'KHO', 'Kho hàng hóa')]


def text(value):
    return '' if value is None else str(value).replace('\n', ' ').strip()


def tidy(name, notes, code):
    fixed = name
    for wrong, right in SPELLING:
        if wrong in fixed:
            fixed = fixed.replace(wrong, right)
    if fixed and fixed[0].islower():
        fixed = fixed[0].upper() + fixed[1:]
    if fixed != name:
        notes.append((code, f'Sửa chữ: "{name}" thành "{fixed}"'))
    return fixed


def read(path):
    sheet = openpyxl.load_workbook(path, read_only=True).worksheets[0]
    accounts, notes, removed = {}, [], []
    for row in sheet.iter_rows(min_row=5, values_only=True):
        cells = [text(c) for c in (list(row) + [None] * 6)[:6]]
        level1, level2, name, old_code, old_name = cells[1], cells[2], cells[3], cells[4], cells[5]
        code = level1 or level2
        if not code:
            if old_code:
                removed.append((old_code, old_name))
            continue
        if not code.isdigit():
            continue  # group headings such as "Nhóm tài khoản Tài sản"
        key = next((k for k in CODE_FIXES if k[0] == code and name.startswith(k[1]) and (k[1] or not name)), None)
        if key:
            code, name, reason = CODE_FIXES[key]
            notes.append((code, reason))
        if code in accounts:
            raise SystemExit(f'Duplicate account {code} after fixes')
        accounts[code] = tidy(name, notes, code)
        if old_code and old_code != code:
            notes.append((code, f'Đổi số hiệu so với TT200: {old_code} ({old_name}) thành {code}'))
        elif old_code and old_name and old_name.strip() != accounts[code]:
            notes.append((code, f'Đổi tên so với TT200: "{old_name.strip()}" thành "{accounts[code]}"'))
    for code, name in KEPT_FROM_TT200:
        if code not in accounts:
            accounts[code] = name
            notes.append((code, f'Giữ TK cấp 2 của TK 121 ({name}); bảng chỉ ghi ở cột TT200'))
    removed = [(c, n) for c, n in removed if c not in accounts]
    return accounts, notes, removed


def parent(code, codes):
    for size in range(len(code) - 1, 2, -1):
        if code[:size] in codes:
            return code[:size]
    return None


def quote(value):
    return "'" + value.replace("'", "''") + "'"


def main():
    if len(sys.argv) != 2:
        sys.exit(__doc__)
    accounts, notes, removed = read(sys.argv[1])
    codes = set(accounts)
    parents = {c: parent(c, codes) for c in codes}
    has_children = {p for p in parents.values() if p}
    ordered = sorted(codes)
    rows = []
    for i, code in enumerate(ordered, 1):
        per_partner = 1 if code in PER_PARTNER else 0
        per_item = 1 if code.startswith(PER_ITEM_PREFIX) else 0
        rows.append(f"  ({quote(TEMPLATE)},{quote(code)},{quote(accounts[code])},{quote(parents[code]) if parents[code] else 'null'},"
                    f"{1 if code in has_children else 0},{per_partner},{per_item},{i})")
    sql = [
        '-- Generated by tools/build-tt99-template.py from the TT99/2025/TT-BTC spreadsheet. Do not edit by hand.',
        '-- Corrections are listed in docs/tt99-template-review.md for the chief accountant.',
        'BEGIN;',
        "INSERT INTO public.dm_template(code,name,regime,version,state,published_at)",
        f"VALUES ({quote(TEMPLATE)},'Hệ thống tài khoản doanh nghiệp theo Thông tư 99/2025/TT-BTC','TT99',1,'published',now())",
        'ON CONFLICT (code) DO UPDATE SET name=excluded.name;',
        f'DELETE FROM public.dm_template_account WHERE template={quote(TEMPLATE)} AND sohieutk NOT IN ({",".join(quote(c) for c in ordered)});',
        'INSERT INTO public.dm_template_account(template,sohieutk,ten_tk,sohieutk_cha,cap_chitet,chitiet_doituong,tk_vattu_hanghoa,ordinal) VALUES',
        ',\n'.join(rows),
        'ON CONFLICT (template,sohieutk) DO UPDATE SET ten_tk=excluded.ten_tk,sohieutk_cha=excluded.sohieutk_cha,cap_chitet=excluded.cap_chitet,',
        '  chitiet_doituong=excluded.chitiet_doituong,tk_vattu_hanghoa=excluded.tk_vattu_hanghoa,ordinal=excluded.ordinal;',
        'INSERT INTO public.dm_template_currency(template,ma_ngoaite,ten_ngoaite) VALUES',
        ',\n'.join(f'  ({quote(TEMPLATE)},{quote(c)},{quote(n)})' for c, n in CURRENCIES),
        'ON CONFLICT (template,ma_ngoaite) DO UPDATE SET ten_ngoaite=excluded.ten_ngoaite;',
        'INSERT INTO public.dm_template_warehouse(template,sohieutk,ma_kho,ten_kho) VALUES',
        ',\n'.join(f'  ({quote(TEMPLATE)},{quote(a)},{quote(k)},{quote(n)})' for a, k, n in WAREHOUSES),
        'ON CONFLICT (template,sohieutk,ma_kho) DO UPDATE SET ten_kho=excluded.ten_kho;',
        'COMMIT;',
        '',
    ]
    SQL.write_text('\n'.join(sql), encoding='utf-8', newline='\n')

    review = [
        '# Rà soát bộ danh mục mẫu TT99-2026',
        '',
        'Dành cho kế toán trưởng. Bộ mẫu được chép vào mỗi đơn vị doanh nghiệp khi mở sổ. Nguồn là tệp Excel hệ thống tài khoản',
        'kèm Thông tư 99/2025/TT-BTC. Tệp có một số chỗ lệch, script đã sửa như dưới đây. Xin xác nhận từng dòng, hoặc ghi cách sửa khác.',
        '',
        f'Tổng số tài khoản: {len(ordered)} (cấp 1: {sum(1 for c in ordered if len(c) == 3)}).',
        '',
        '## 1. Các chỗ đã sửa so với tệp gốc',
        '',
        '| TK | Nội dung sửa | Xác nhận |',
        '|---|---|---|',
        *[f'| {c} | {n} | |' for c, n in notes],
        '',
        '## 2. Tài khoản TT200 không có trong TT99 (không đưa vào mẫu)',
        '',
        '| TK TT200 | Tên | Xác nhận bỏ |',
        '|---|---|---|',
        *[f'| {c} | {n} | |' for c, n in removed],
        '',
        '## 3. Cần quyết định thêm',
        '',
        '- TT99 không chia cấp 2 cho TK 111, 112, 113. Có thêm 1111 Tiền Việt Nam, 1112 Ngoại tệ, 1121, 1122 vào mẫu để theo dõi ngoại tệ không?',
        '- TK theo dõi chi tiết theo đối tượng (công nợ): ' + ', '.join(sorted(PER_PARTNER)) + '. Có cần thêm TK nào?',
        '- TK theo dõi theo vật tư, hàng hóa: các TK đầu 151 đến 158.',
        '- Ngoại tệ mẫu: ' + ', '.join(c for c, _ in CURRENCIES) + '.',
        '- Kho mẫu: một kho "Kho hàng hóa" (mã KHO) gắn TK 156.',
        '',
        '## 4. Danh sách tài khoản trong mẫu',
        '',
        '| TK | Tên | TK cha |',
        '|---|---|---|',
        *[f'| {c} | {accounts[c]} | {parents[c] or ""} |' for c in ordered],
        '',
    ]
    REVIEW.write_text('\n'.join(review), encoding='utf-8', newline='\n')
    print(f'{len(ordered)} accounts, {len(notes)} corrections, {len(removed)} TT200 accounts left out')


if __name__ == '__main__':
    main()
