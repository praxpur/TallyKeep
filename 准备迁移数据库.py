"""Create a review database from an already resolved Xiaobu bill export."""

import argparse
import json
import os
import sqlite3
from contextlib import closing
from decimal import Decimal
from pathlib import Path
from tempfile import TemporaryDirectory


def encode_record(record):
    return json.dumps(record, ensure_ascii=False, default=str, separators=(',', ':'))


def write_database(path, bills, categories):
    with closing(sqlite3.connect(path)) as conn, conn:
        conn.executescript('''
        CREATE TABLE bills (source_id TEXT PRIMARY KEY, transaction_time_ms INTEGER NOT NULL,
          transaction_type TEXT NOT NULL, amount_yuan TEXT NOT NULL, category TEXT NOT NULL,
          merchant TEXT, product TEXT, payment_source TEXT, payment_method TEXT,
          transaction_status TEXT, possible_duplicate INTEGER NOT NULL, remarks TEXT,
          detail TEXT, original_json TEXT NOT NULL);
        CREATE TABLE categories (source_id TEXT PRIMARY KEY, name TEXT, original_json TEXT NOT NULL);
        CREATE INDEX bills_transaction_time ON bills(transaction_time_ms);
        ''')
        for bill in bills:
            conn.execute('INSERT INTO bills VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?)', (
                str(bill['billId']), int(bill['transactionTime']), bill['transactionType'],
                str(bill['amount']), bill['category'], bill.get('merchant_name'),
                bill.get('product_name'), bill.get('paymentSource'), bill.get('paymentMethod'),
                bill.get('transactionStatus'), int(bool(bill.get('isDuplicate'))),
                bill.get('remarks'), bill.get('detail'), encode_record(bill),
            ))
        for category in categories:
            conn.execute('INSERT INTO categories VALUES (?,?,?)', (
                category['categoryId'], category.get('content'), encode_record(category),
            ))

        integrity = conn.execute('PRAGMA integrity_check').fetchone()[0]
        bill_count, unique_ids, duplicates = conn.execute('''
            SELECT count(*), count(DISTINCT source_id), coalesce(sum(possible_duplicate), 0)
            FROM bills
        ''').fetchone()
        expected_duplicates = sum(bool(bill.get('isDuplicate')) for bill in bills)
        if integrity != 'ok' or (bill_count, unique_ids, duplicates) != (
            len(bills), len(bills), expected_duplicates,
        ):
            raise sqlite3.DatabaseError('生成的数据库未通过完整性或账单数量检查。')
        return bill_count, unique_ids, duplicates


def main():
    local_archive = Path(__file__).resolve().parent.parent / '个人数据'
    parser = argparse.ArgumentParser(description='将已解析的小布账单整理为 SQLite 核对库。')
    parser.add_argument('source', nargs='?', type=Path, help='账单 JSON 路径',
                        default=local_archive / '小布导出' / '小布账单-原始解析.json')
    parser.add_argument('target', nargs='?', type=Path, help='新 SQLite 文件路径',
                        default=local_archive / '拾账迁移' / '小布账单-迁移数据库.sqlite3')
    args = parser.parse_args()

    try:
        if args.target.exists():
            raise FileExistsError('目标文件已存在。请选择新的输出路径。')
        data = json.loads(args.source.read_text(encoding='utf-8-sig'), parse_float=Decimal)
        bills = data['bills']
        categories = data['bills_category'] + data['bills_system_category']
        if not isinstance(bills, list) or not isinstance(categories, list):
            raise ValueError('账单与分类字段应为数组。')

        with TemporaryDirectory(prefix='xiaobu-review-', dir=args.target.parent) as directory:
            pending = Path(directory) / 'review.sqlite3'
            counts = write_database(pending, bills, categories)
            # Windows rename and POSIX link both fail if another run has created the target.
            if os.name == 'nt':
                pending.rename(args.target)
            else:
                os.link(pending, args.target)
    except (OSError, ValueError, KeyError, TypeError, sqlite3.Error) as error:
        parser.exit(1, f'无法生成核对库：{error}\n')

    print('数据库完整性：通过。账单数、唯一 ID 数、疑似重复数：', counts)


if __name__ == '__main__':
    main()
