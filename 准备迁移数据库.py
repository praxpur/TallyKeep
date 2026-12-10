"""Create a local migration database from the recovered Xiaobu backup."""
import json, sqlite3
from decimal import Decimal
from pathlib import Path

root = Path(__file__).resolve().parent.parent
source = root / '小布账单-原始解析.json'
target = root / 'Pixel记账' / '小布账单-迁移数据库.sqlite3'
data = json.loads(source.read_text(encoding='utf-8'), parse_float=Decimal)
if target.exists():
    raise SystemExit('目标文件已存在，停止以免覆盖。')
conn = sqlite3.connect(target)
try:
    with conn:
        conn.executescript('''
        CREATE TABLE bills (source_id TEXT PRIMARY KEY, transaction_time_ms INTEGER NOT NULL,
          transaction_type TEXT NOT NULL, amount_yuan TEXT NOT NULL, category TEXT NOT NULL,
          merchant TEXT, product TEXT, payment_source TEXT, payment_method TEXT,
          transaction_status TEXT, possible_duplicate INTEGER NOT NULL, remarks TEXT,
          detail TEXT, original_json TEXT NOT NULL);
        CREATE TABLE categories (source_id TEXT PRIMARY KEY, name TEXT, original_json TEXT NOT NULL);
        CREATE INDEX bills_transaction_time ON bills(transaction_time_ms);
        ''')
        encode = lambda v: json.dumps(v, ensure_ascii=False, default=str, separators=(',', ':'))
        for b in data['bills']:
            conn.execute('INSERT INTO bills VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?)', (
                str(b['billId']), int(b['transactionTime']), b['transactionType'],
                str(b['amount']), b['category'], b.get('merchant_name'), b.get('product_name'),
                b.get('paymentSource'), b.get('paymentMethod'), b.get('transactionStatus'),
                int(bool(b.get('isDuplicate'))), b.get('remarks'), b.get('detail'), encode(b)))
        for c in data['bills_category'] + data['bills_system_category']:
            conn.execute('INSERT INTO categories VALUES (?,?,?)', (c['categoryId'], c.get('content'), encode(c)))
    result = conn.execute('PRAGMA integrity_check').fetchone()[0]
    counts = conn.execute('SELECT count(*), count(DISTINCT source_id), sum(possible_duplicate) FROM bills').fetchone()
    assert result == 'ok' and counts == (len(data['bills']), len(data['bills']), 85), (result, counts)
    print('数据库完整性:', result, '账单数/唯一 ID/疑似重复:', counts)
finally:
    conn.close()
