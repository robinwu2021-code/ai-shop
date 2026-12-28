"""Print the trade design-table overlay appended to shop-app's schema-test-extra.sql.

The shop-app test schema is still generated from the legacy migration chain (C4 replaces that). The trade
design path needs ord_payment and the design columns, so they are derived here from the design DDL
(docs/technical/design/schema/ddl/05-n_trade.sql) rather than written by hand. Old columns stay; added
columns are nullable unless the design gives a default.

    python3 backend/scripts/gen-trade-design-test-overlay.py   # then replace the section in schema-test-extra.sql
    python3 backend/scripts/gen-mysql-test-schema.py            # regenerate schema-mysql-test.sql
    python3 backend/scripts/gen-trade-design-test-overlay.py --check   # exit 1 when the section is stale
"""
import re
import sys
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
        # same rule as gen-test-schema.py: H2 reads a JSON column back as a quoted string
        rest = re.sub(r'^json\b', 'TEXT', rest, flags=re.I)
        rest = rest.replace(' AUTO_INCREMENT', ' AUTO_INCREMENT')
        out.append((name, rest.strip()))
    keys = re.findall(r'UNIQUE KEY `([a-z_0-9]+)` \(([^)]*)\)', m.group(1))
    return out, keys


def test_cols(table):
    m = re.search(r'CREATE TABLE IF NOT EXISTS %s\s*\((.*?)\n\);' % table, test, re.S)
    if not m:
        return None
    return {mm.group(1) for mm in re.finditer(r'^\s*([a-z_0-9]+)\s+[A-Za-z]', m.group(1), re.M)}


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
    # H2 constraint names are schema-wide; the legacy ord_offline_record already owns uk_offline_record_no.
    name = k if k.startswith('uk_ord_payment') else 'uk_ord_payment_' + k[len('uk_'):]
    body.append('    CONSTRAINT %s UNIQUE (%s)' % (name, c.replace('`', '').replace(' ', '')))
lines.append('CREATE TABLE IF NOT EXISTS ord_payment\n(\n' + ',\n'.join(body) + '\n);')
# design-only tables the legacy chain never had: copied whole (H2 takes a generated column without STORED)
for table in ['ord_terminal_payment', 'ord_terminal_refund', 'ord_fulfillment', 'ord_fulfillment_unit',
              'ord_pricing_definition']:
    cols, keys = design_cols(table)
    body = ['    %s %s' % (n, re.sub(r'\s+STORED$', '', t).replace('`', '')) for n, t in cols]
    body.append('    PRIMARY KEY (id)')
    for k, c in keys:
        # H2 constraint names are schema-wide: a legacy table may already own the design name
        name = 'uk_%s_%s' % (table, k[len('uk_'):]) if re.search(r'\b%s\b' % k, test) else k
        body.append('    CONSTRAINT %s UNIQUE (%s)' % (name, c.replace('`', '').replace(' ', '')))
    lines.append('CREATE TABLE IF NOT EXISTS %s\n(\n' % table + ',\n'.join(body) + '\n);')
for table in ['ord_pay_group', 'ord_store_order', 'ord_item', 'ord_price_quote', 'ord_price_quote_allocation',
              'ord_after_sale', 'ord_after_sale_item', 'ord_refund_obligation']:
    have = test_cols(table)
    cols, _ = design_cols(table)
    for n, t in cols:
        if n not in have:
            if (table, n) == ('ord_refund_obligation', 'attempt_count'):
                lines.append('-- 正式库是 int；H2 按它推断同一算式里毫秒参数的类型，int 会溢出')
                t = t.replace('int ', 'bigint ', 1)
            lines.append('ALTER TABLE %s ADD COLUMN IF NOT EXISTS %s %s;' % (table, n, nullable(t)))
# V28 快照类目镜像。商品的其他设计列由商品测试结构负责。
category = dict(design_cols('prd_goods')[0])['category_name']
lines.append('ALTER TABLE prd_goods ADD COLUMN IF NOT EXISTS category_name %s;' % nullable(category))
# the legacy chain has these NOT NULL / narrower; a single-store sale has no pay group and statuses are 24 wide
for table in ['ord_store_order', 'ord_item', 'ord_after_sale']:
    lines.append('ALTER TABLE %s MODIFY COLUMN pay_group_no varchar(64) NULL;' % table)
# an industry return is filed by staff; the buyer is not on it
lines.append('ALTER TABLE ord_after_sale MODIFY COLUMN user_no varchar(32) NULL;')
for table in ['ord_pay_group', 'ord_store_order']:
    lines.append("ALTER TABLE %s MODIFY COLUMN status varchar(24) NOT NULL DEFAULT 'WAIT_PAY';" % table)
# the legacy chain made these NOT NULL; the design leaves them out of the quote row
lines.append('ALTER TABLE ord_price_quote MODIFY COLUMN request_hash CHAR(64) NULL;')
lines.append('ALTER TABLE ord_price_quote MODIFY COLUMN facts_hash CHAR(64) NULL;')
if '--check' not in sys.argv:
    print('\n'.join(lines))
    sys.exit(0)

# --check: the section in schema-test-extra.sql must equal what the design DDL gives today.
extra = (ROOT / 'backend/shop-app/src/test/resources/schema-test-extra.sql').read_text(encoding='utf-8').split('\n')
start = next((i for i, l in enumerate(extra) if l == lines[1]), None)
end = next((i for i, l in enumerate(extra) if l == lines[-1]), None)
want = [l for l in '\n'.join(lines).split('\n') if l and not l.startswith('--')]
have = [] if start is None or end is None else [l for l in extra[start:end + 1] if l and not l.startswith('--')]
if have != want:
    print('schema-test-extra.sql 的交易设计表段落与 05-n_trade.sql 不一致，按脚本头部说明重新生成：')
    for l in [l for l in want if l not in have]:
        print('  缺 ' + l)
    for l in [l for l in have if l not in want]:
        print('  多 ' + l)
    sys.exit(1)
print('✓ 交易设计表段落与 05-n_trade.sql 一致（%d 条）' % len(want))
