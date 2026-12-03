"""Print the trade design-table overlay appended to shop-app's schema-test-extra.sql.

The shop-app test schema is still generated from the legacy migration chain (C4 replaces that). The trade
design path needs ord_payment and the design columns, so they are derived here from the design DDL
(docs/technical/design/schema/ddl/05-n_trade.sql) rather than written by hand. Old columns stay; added
columns are nullable unless the design gives a default.

    python3 backend/scripts/gen-trade-design-test-overlay.py   # then replace the section in schema-test-extra.sql
    python3 backend/scripts/gen-mysql-test-schema.py            # regenerate schema-mysql-test.sql
"""
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
design = (ROOT / 'docs/technical/design/schema/ddl/05-n_trade.sql').read_text(encoding='utf-8')
test = (ROOT / 'backend/shop-app/src/test/resources/schema-test.sql').read_text(encoding='utf-8')


def design_cols(table):
    m = re.search(r'CREATE TABLE `%s` \((.*?)\n\) ENGINE' % table, design, re.S)
    out = []
    for line in m.group(1).split('\n'):
        line = line.strip().rstrip(',')
        mm = re.match(r'`([a-z_0-9]+)`\s+(.*)$', line)
        if not mm:
            continue
        name, rest = mm.groups()
        rest = re.sub(r"\s+COMMENT\s+'.*$", '', rest)
        rest = re.sub(r'\s+COLLATE\s+\S+', '', rest)
        rest = re.sub(r'\s+ON UPDATE CURRENT_TIMESTAMP\(3\)', '', rest)
        rest = re.sub(r'\bunsigned\b\s*', '', rest)
        rest = rest.replace(' AUTO_INCREMENT', ' AUTO_INCREMENT')
        out.append((name, rest.strip()))
    keys = re.findall(r'UNIQUE KEY `([a-z_0-9]+)` \(([^)]*)\)', m.group(1))
    return out, keys


def test_cols(table):
    m = re.search(r'CREATE TABLE IF NOT EXISTS %s\s*\((.*?)\n\);' % table, test, re.S)
    if not m:
        return None
    return {mm.group(1) for mm in re.finditer(r'^\s*([a-z_0-9]+)\s+[A-Z]', m.group(1), re.M)}


def nullable(typ):
    # added columns stay nullable unless the design gives a default: old-path rows never set them
    if 'NOT NULL' in typ.upper() and 'DEFAULT' not in typ.upper():
        typ = re.sub(r'\s*NOT NULL', '', typ, flags=re.I)
    return typ


lines = ['',
         '-- 交易设计表（n_trade_full）：旧库设置已从代码里清掉（TDD-交易域旧库配置清理 C2），门店单、活动事实、',
         '-- 线下收款、退款只走设计表。测试库仍由旧主库迁移链生成（还有 Mapper 在用旧表，C4 前不能整体换），',
         '-- 这里按 docs/technical/design/schema/ddl/05-n_trade.sql 补上设计表与设计列；旧列保留，补的列可空。']
pay_cols, pay_keys = design_cols('ord_payment')
body = ['    %s %s' % (n, t) for n, t in pay_cols]
body.append('    PRIMARY KEY (id)')
for k, c in pay_keys:
    body.append('    CONSTRAINT %s UNIQUE (%s)' % (k, c.replace('`', '').replace(' ', '')))
lines.append('CREATE TABLE IF NOT EXISTS ord_payment\n(\n' + ',\n'.join(body) + '\n);')
for table in ['ord_order', 'ord_sub_order', 'ord_item', 'ord_price_quote', 'ord_price_quote_allocation',
              'ord_after_sale', 'ord_after_sale_item', 'ord_refund_obligation']:
    have = test_cols(table)
    cols, _ = design_cols(table)
    for n, t in cols:
        if n not in have:
            lines.append('ALTER TABLE %s ADD COLUMN %s %s;' % (table, n, nullable(t)))
# the legacy chain made these NOT NULL; the design leaves them out of the quote row
lines.append('ALTER TABLE ord_price_quote MODIFY COLUMN request_hash CHAR(64) NULL;')
lines.append('ALTER TABLE ord_price_quote MODIFY COLUMN facts_hash CHAR(64) NULL;')
print('\n'.join(lines))
