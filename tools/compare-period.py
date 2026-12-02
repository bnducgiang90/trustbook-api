"""Compare four normalized period exports with independently approved figures."""
import argparse
import csv
from decimal import Decimal, InvalidOperation
from pathlib import Path


REPORTS = {
    'trial': (('account',), ('opening', 'debit', 'credit', 'closing')),
    'debts': (('account', 'object'), ('debit', 'credit', 'difference')),
    'inventory': (('code', 'warehouse'), ('opening_qty', 'incoming', 'outgoing', 'closing_qty')),
    'vat': (('kind',), ('invoices', 'net', 'tax', 'gross')),
}


def read(path, keys, amounts):
    records = {}
    with path.open(encoding='utf-8-sig', newline='') as source:
        reader = csv.DictReader(source)
        if not set(keys + amounts).issubset(reader.fieldnames or []):
            raise ValueError(f'{path.name} thiếu cột bắt buộc')
        for row in reader:
            key = tuple(row[k] for k in keys)
            if key in records:
                raise ValueError(f'{path.name} trùng khóa tại dòng {reader.line_num}')
            records[key] = {name: row[name] for name in amounts}
    return records


def compare(actual_dir, approved_dir):
    if actual_dir.resolve() == approved_dir.resolve():
        raise ValueError('Chọn hai thư mục độc lập')
    for report, (keys, amounts) in REPORTS.items():
        filename = report + '.csv'
        actual = read(actual_dir / filename, keys, amounts)
        approved = read(approved_dir / filename, keys, amounts)
        for key in sorted(actual.keys() | approved.keys()):
            if key not in actual or key not in approved:
                yield [report, ' / '.join(key), '', '', '', 'Thiếu dòng v2' if key not in actual else 'Thiếu dòng chuẩn']
                continue
            for name in amounts:
                left, right = actual[key][name], approved[key][name]
                if not left or not right:
                    reason = 'Thiếu số liệu'
                else:
                    try:
                        a, b = Decimal(left), Decimal(right)
                        if not a.is_finite() or not b.is_finite():
                            raise InvalidOperation
                    except InvalidOperation:
                        reason = 'Sai định dạng số'
                    else:
                        if a == b:
                            continue
                        reason = 'Chênh lệch'
                yield [report, ' / '.join(key), name, left, right, reason]


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('actual', type=Path)
    parser.add_argument('approved', type=Path)
    parser.add_argument('differences', type=Path)
    args = parser.parse_args()
    if args.differences.exists():
        parser.error('Chọn tệp kết quả mới để giữ lại lần đối chiếu trước.')
    try:
        issues = list(compare(args.actual, args.approved))
    except (OSError, ValueError) as error:
        parser.exit(2, str(error) + '\n')
    with args.differences.open('x', newline='', encoding='utf-8-sig') as out:
        writer = csv.writer(out)
        writer.writerow(['Bảng','Khóa','Chỉ tiêu','V2','Sổ đã duyệt','Kết quả'])
        writer.writerows(issues)
    print(f'{len(issues)} mục cần kiểm tra')
    raise SystemExit(1 if issues else 0)
