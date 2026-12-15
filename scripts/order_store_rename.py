#!/usr/bin/env python3
"""订单改名 D1a 的唯一清单与改写函数（docs/technical/TDD-订单改名D1a-表与列.md）。

ord_sub_order → ord_store_order（门店订单），ord_order → ord_pay_group（合并支付单）；
sub_order_no → store_order_no，指向主单的 order_no → pay_group_no。只改 §2 列的交易库表。

用法：
    python3 scripts/order_store_rename.py ddl <文件>...      # 就地改写建表语句（设计 DDL、测试库结构）
    python3 scripts/order_store_rename.py ddl --check <文件>  # 只核对已改过
gen-retail-ddl.py 生成 05-n_trade.sql 时也调用 rename_ddl()，所以重新生成不会丢改名。
"""
import re
import sys
from pathlib import Path

TABLES = {'ord_sub_order': 'ord_store_order', 'ord_order': 'ord_pay_group'}

_BOTH = {'sub_order_no': 'store_order_no', 'order_no': 'pay_group_no'}
_SUB = {'sub_order_no': 'store_order_no'}

# 新表名 -> {旧列: 新列}
COLUMNS = {
    'ord_pay_group': {'order_no': 'pay_group_no', 'replaces_order_no': 'replaces_pay_group_no'},
    'ord_store_order': dict(_BOTH),
    'ord_item': dict(_BOTH),
    'ord_payment': dict(_BOTH),
    'ord_price_quote_allocation': dict(_BOTH),
    'ord_terminal_payment': dict(_BOTH),
    'ord_terminal_refund': dict(_BOTH),
    'ord_fulfillment': dict(_BOTH),
    'ord_fulfillment_unit': dict(_BOTH),
    'biz_print_fact': dict(_BOTH),
    'ord_after_sale': dict(_BOTH, replacement_sub_order_no='replacement_store_order_no'),
    'ord_after_sale_item': dict(_SUB),
    'ord_refund_obligation': dict(_SUB),
    'ord_appointment_item': dict(_SUB),
    'chn_order': {'core_sub_order_no': 'core_store_order_no', 'core_order_ref': 'core_pay_group_no'},
}

# 新表名 -> {旧索引名: 新索引名}（只列名字里带旧称呼的）
INDEXES = {
    'ord_pay_group': {'uk_order_no': 'uk_pay_group_no', 'idx_order_replaces': 'idx_pay_group_replaces'},
    'ord_store_order': {'idx_order': 'idx_pay_group', 'uk_sub_order_no': 'uk_store_order_no'},
    'ord_item': {'idx_order': 'idx_pay_group', 'idx_sub_order': 'idx_store_order',
                 'uk_ord_item_sub_order_no_line_no': 'uk_ord_item_store_order_no_line_no'},
    'ord_payment': {'idx_offline_record_order': 'idx_offline_record_pay_group'},
    'ord_after_sale': {'idx_sub_order': 'idx_store_order'},
    'ord_after_sale_item': {'idx_ord_after_sale_item_sub': 'idx_ord_after_sale_item_store'},
    'ord_fulfillment': {'ix_industry_fulfillment_sub': 'ix_industry_fulfillment_store'},
    'ord_terminal_payment': {'idx_otp_sub_order': 'idx_otp_store_order'},
    'ord_terminal_refund': {'idx_otr_order': 'idx_otr_pay_group'},
}

# (表, 列) -> {旧值: 新值}：D1a 不改取值（TDD §2.3），D1b 用；读取时新旧都认，写入用新值
VALUES = {
    ('ord_payment', 'biz_type'): {'SUB_ORDER': 'STORE_ORDER', 'ORDER': 'PAY_GROUP'},
    ('ord_price_quote', 'source_type'): {'SUB_ORDER': 'STORE_ORDER'},
}

OLD_TABLE = {v: k for k, v in TABLES.items()}


def new_table(name):
    return TABLES.get(name, name)


def _block_re(name):
    return re.compile(r'(CREATE TABLE (?:IF NOT EXISTS )?`?)%s(`?\s*\()(.*?)(\n\)[^;]*;)' % re.escape(name), re.S)


def _rename_identifiers(text, mapping):
    for old, new in mapping.items():
        text = re.sub(r'(?<![\w])`%s`' % re.escape(old), '`%s`' % new, text)
        text = re.sub(r'(?<![\w`.])%s(?![\w`])' % re.escape(old), new, text)
    return text


def rename_ddl(sql):
    """改写一段建表 SQL：表名、§2 表里的列名与索引名、生成列表达式。其他表原样。"""
    for old, new in TABLES.items():
        sql = _block_re(old).sub(lambda m: m.group(1) + new + m.group(2) + m.group(3) + m.group(4), sql)
    for table, cols in COLUMNS.items():
        rx = _block_re(table)
        m = rx.search(sql)
        if not m:
            continue
        body = m.group(3)
        lines = body.split('\n')
        out = []
        for line in lines:
            # 列定义行：只改行首的列名与生成列表达式，注释里的文字不动
            head, sep, comment = line.partition(" COMMENT '")
            head = _rename_identifiers(head, cols)
            idx = INDEXES.get(table, {})
            head = _rename_identifiers(head, idx)
            out.append(head + sep + comment)
        sql = sql[:m.start(3)] + '\n'.join(out) + sql[m.end(3):]
    return sql


# ---------------------------------------------------------------------------
# 代码里的 SQL（Java 字符串 / 文本块 / .sql / .xml）
# ---------------------------------------------------------------------------
OLD_TABLES = set(TABLES) | {t for t in COLUMNS if t not in OLD_TABLE}
COL_MAP = {}
for _t, _m in COLUMNS.items():
    COL_MAP.update(_m)
_TABLE_RX = re.compile(r'(?<![\w.])(ord_sub_order|ord_order)(?!\w)')
_COL_RX = re.compile(r'(?<![\w])(' + '|'.join(sorted(COL_MAP, key=len, reverse=True)) + r')(?!\w)')
_LIT = re.compile(r'"""(?:.|\n)*?"""|"(?:\\.|[^"\\\n])*"')
_REF = re.compile(r'\b(?:FROM|JOIN|UPDATE|INTO|TABLE)\s+`?(\w+)`?(?:\s+(?:AS\s+)?(\w+))?', re.I)
_KW = {'where', 'set', 'on', 'join', 'left', 'right', 'inner', 'outer', 'group', 'order', 'limit', 'values', 'select',
       'using', 'for', 'union', 'as', 'having', 'force', 'use', 'straight_join', 'cross', 'natural', 'lock', 'with'}


def _units(text, kind):
    """把文件切成 SQL 单元：[(start, end)]。Java：用 + 或 , 连起来的一串字面量算一个单元。"""
    if kind == 'sql':
        out, pos = [], 0
        for m in re.finditer(r';', text):
            out.append([(pos, m.end())])
            pos = m.end()
        out.append([(pos, len(text))])
        return out
    lits = list(_LIT.finditer(text))
    groups, cur = [], []
    for m in lits:
        if cur and re.fullmatch(r'\s*[+,]\s*(//[^\n]*\n\s*)*', text[cur[-1][1]:m.start()]) is None:
            groups.append(cur)
            cur = []
        cur.append((m.start(), m.end()))
    if cur:
        groups.append(cur)
    return groups


def rewrite_code(text, kind, other_tables, path=''):
    """返回 (新文本, 待人工核对的 [(行号, 摘要)])。"""
    flagged = []
    spans = []  # (start, end, new)
    for unit in _units(text, kind):
        joined = ' '.join(text[a:b] for a, b in unit)
        mine = {m.group(1).lower(): m.group(2) for m in _REF.finditer(joined)}
        names = set(re.findall(r'(?<![\w.])([a-z][a-z0-9_]+)(?!\w)', joined))
        renamed = {t for t in names if t in OLD_TABLES}
        others = {t for t in names if t in other_tables}
        has_col = _COL_RX.search(joined) is not None
        for a, b in unit:
            seg = text[a:b]
            new = _TABLE_RX.sub(lambda m: TABLES[m.group(1)], seg)
            if has_col and renamed and not others:
                new = _COL_RX.sub(lambda m: COL_MAP[m.group(1)], new)
            elif has_col and renamed and others:
                aliases = {t for t in renamed} | {al for t, al in mine.items() if t in renamed and al and al.lower() not in _KW}
                aliases |= {TABLES.get(t, t) for t in renamed}
                rx = re.compile(r'(?<![\w])(' + '|'.join(sorted(map(re.escape, aliases), key=len, reverse=True))
                                + r')\.(' + '|'.join(COL_MAP) + r')(?!\w)')
                new = rx.sub(lambda m: m.group(1) + '.' + COL_MAP[m.group(2)], new)
                bare = re.findall(r'(?<![\w.])(' + '|'.join(COL_MAP) + r')(?!\w)', new)
                if bare:
                    flagged.append((text.count('\n', 0, a) + 1, ' '.join(seg.split())[:140]))
            if new != seg:
                spans.append((a, b, new))
    for a, b, new in reversed(spans):
        text = text[:a] + new + text[b:]
    return text, flagged


# ---------------------------------------------------------------------------
# 交易库发布脚本（deploy/ume/v2-166-release/39-*.sql 与回退）
# ---------------------------------------------------------------------------
# 生成列依赖被改名的列时，MySQL 不让直接改名：先删唯一键和生成列，改名后按新表达式加回。
GENERATED = {
    'ord_terminal_payment': {
        'column': 'active_key',
        'type': "varchar(32) COLLATE utf8mb4_bin",
        'expr': "CASE WHEN `status` IN ('CREATING','PENDING','UNKNOWN','CLOSING','EXCEPTION') THEN `{col}` END",
        'source': 'sub_order_no',
        'comment': '未决或待人工时 = 子单号，终态为空；配合唯一键保证一张子单同时只有一笔占用',  # 与设计 DDL 一致，注释文字 D1b 再改
        'unique': ('uk_otp_active', '`tenant_no`, `active_key`'),
    },
}

_EXISTS_T = "(SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name = '{t}')"
_EXISTS_C = ("(SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() "
             "AND table_name = '{t}' AND column_name = '{c}')")
# statistics 每个索引列一行，所以数 DISTINCT index_name，否则多列索引永远不等于 1
_EXISTS_I = ("(SELECT COUNT(DISTINCT index_name) FROM information_schema.statistics WHERE table_schema = DATABASE() "
             "AND table_name = '{t}' AND index_name = '{i}')")


def _q(sql):
    return sql.replace("'", "''")


def _guarded(cond, ddl, skip):
    return ("SET @ddl = IF(%s,\n  '%s',\n  'SELECT ''%s'' AS skipped');\n"
            "PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;\n" % (cond, _q(ddl), _q(skip)))


def deploy_sql(reverse=False):
    """按清单生成可重复执行的改名脚本；reverse=True 生成回退脚本。"""
    out = []
    tables = [(o, n) for o, n in TABLES.items()]
    if reverse:
        tables = [(n, o) for o, n in tables]
    # 1. 表名
    for old, new in tables:
        out.append('-- 表 %s → %s' % (old, new))
        out.append(_guarded('%s = 1 AND %s = 0' % (_EXISTS_T.format(t=old), _EXISTS_T.format(t=new)),
                            'RENAME TABLE `%s` TO `%s`' % (old, new), '%s 已改名，跳过' % old))
    # 2. 每张表的生成列、列名、索引名（一条 ALTER 只做一件事，好重跑）
    for table, cols in COLUMNS.items():
        t = table if not reverse else OLD_TABLE.get(table, table)
        out.append('-- %s' % t)
        g = GENERATED.get(table)
        if g:
            uk, ukcols = g['unique']
            pending = _EXISTS_C.format(t=t, c=cols[g['source']] if reverse else g['source']) + ' = 1'
            out.append(_guarded(_EXISTS_I.format(t=t, i=uk) + ' = 1 AND ' + pending,
                                'ALTER TABLE `%s` DROP INDEX `%s`' % (t, uk), '%s 已删或无需改，跳过' % uk))
            # 唯一键还在时删生成列，MySQL 会把唯一键悄悄缩成剩下的列，所以必须先确认唯一键已删
            out.append(_guarded(_EXISTS_C.format(t=t, c=g['column']) + ' = 1 AND ' + pending
                                + ' AND ' + _EXISTS_I.format(t=t, i=uk) + ' = 0',
                                'ALTER TABLE `%s` DROP COLUMN `%s`' % (t, g['column']), '%s 已删，跳过' % g['column']))
        for oc, nc in cols.items():
            a, b = (nc, oc) if reverse else (oc, nc)
            out.append(_guarded('%s = 1 AND %s = 0' % (_EXISTS_C.format(t=t, c=a), _EXISTS_C.format(t=t, c=b)),
                                'ALTER TABLE `%s` RENAME COLUMN `%s` TO `%s`, ALGORITHM=INSTANT' % (t, a, b),
                                '%s.%s 已改名或不存在，跳过' % (t, a)))
        for oi, ni in INDEXES.get(table, {}).items():
            a, b = (ni, oi) if reverse else (oi, ni)
            out.append(_guarded('%s = 1 AND %s = 0' % (_EXISTS_I.format(t=t, i=a), _EXISTS_I.format(t=t, i=b)),
                                'ALTER TABLE `%s` RENAME INDEX `%s` TO `%s`, ALGORITHM=INPLACE, LOCK=NONE' % (t, a, b),
                                '%s.%s 已改名或不存在，跳过' % (t, a)))
        if g:
            src = g['source'] if reverse else cols[g['source']]
            expr = g['expr'].format(col=src)
            uk, ukcols = g['unique']
            out.append(_guarded(_EXISTS_C.format(t=t, c=g['column']) + ' = 0',
                                "ALTER TABLE `%s` ADD COLUMN `%s` %s GENERATED ALWAYS AS (%s) STORED COMMENT '%s' AFTER `status`"
                                % (t, g['column'], g['type'], expr, _q(g['comment'])),
                                '%s 已在，跳过' % g['column']))
            out.append(_guarded(_EXISTS_I.format(t=t, i=uk) + ' = 0',
                                'ALTER TABLE `%s` ADD UNIQUE KEY `%s` (%s)' % (t, uk, ukcols), '%s 已在，跳过' % uk))
    return '\n'.join(out)


def _main(argv):
    if argv and argv[0] == 'deploy':
        print(deploy_sql(reverse='--rollback' in argv))
        return
    if len(argv) >= 2 and argv[0] == 'code':
        return _main_code(argv[1:])
    if len(argv) < 2 or argv[0] != 'ddl':
        raise SystemExit(__doc__)
    check = '--check' in argv
    files = [Path(a) for a in argv[1:] if a != '--check']
    stale = []
    for f in files:
        before = f.read_text(encoding='utf-8')
        after = rename_ddl(before)
        if before != after:
            if check:
                stale.append(str(f))
            else:
                f.write_text(after, encoding='utf-8')
                print('renamed: %s' % f)
    if stale:
        raise SystemExit('not renamed yet: ' + ', '.join(stale))


def _main_code(argv):
    import json
    other = set(json.loads(Path(argv[0]).read_text(encoding='utf-8')))
    report = []
    for f in argv[1:]:
        p = Path(f)
        kind = 'sql' if p.suffix in ('.sql',) else 'java'
        before = p.read_text(encoding='utf-8')
        after, flagged = rewrite_code(before, kind, other, f)
        if after != before:
            p.write_text(after, encoding='utf-8')
        for line, snippet in flagged:
            report.append('%s:%d  %s' % (f, line, snippet))
    print('\n'.join(report))
    print('flagged %d' % len(report), file=sys.stderr)


if __name__ == '__main__':
    _main(sys.argv[1:])
