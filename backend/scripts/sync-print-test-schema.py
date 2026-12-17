#!/usr/bin/env python3
"""把设计 DDL（12-n_service.sql）里已迁到新持久层的 prn_* 表，转成 H2（MODE=MySQL）能反复执行的建表块，
替换测试库脚本里的同名表（Pocket《05-打印模块需求与设计》M2，按聚合逐张切换）。

    python3 backend/scripts/sync-print-test-schema.py          # 替换
    python3 backend/scripts/sync-print-test-schema.py --check  # 只核对

转换：bigint unsigned → BIGINT；json → TEXT；去掉 COMMENT、COLLATE、ON UPDATE、反引号；
主键并到 id 列；UNIQUE KEY → CONSTRAINT UNIQUE；普通索引不建（测试库不需要）。
测试库里没有这张表时追加到文件末尾；retired 里的旧表从测试库删掉。表清单在 print-test-schema.json。

gen-test-schema.py 生成 schema-test.sql 时已自动套用本脚本的 apply()，不用再手工跑第二步；
schema-mysql-test.sql 由 gen-mysql-test-schema.py 从 H2 版转换，这里不再直接改它。
"""
import json
import os
import re
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
CONFIG = json.load(open(os.path.join(HERE, 'print-test-schema.json'), encoding='utf-8'))
DDL_DIR = os.path.join(ROOT, CONFIG['ddlDir'])
TARGETS = [
    ('backend/shop-app/src/test/resources/schema-test.sql', ';'),
    ('backend/print/print-channel/src/test/resources/print-acceptance-schema.sql', ';'),
]
# 已迁到新持久层、以设计 DDL 为准的表；以及设计里已并掉、测试库里要删的旧表
MIGRATED = CONFIG['design']
RETIRED = CONFIG['retired']


def design_block(table):
    ddl, db = MIGRATED[table]['ddl'], MIGRATED[table]['db']
    s = open(os.path.join(DDL_DIR, ddl), encoding='utf-8').read()
    m = re.search(r'CREATE TABLE `%s` \((.*?)\n\) ENGINE' % table, s, re.S)
    if not m:
        raise SystemExit('设计 DDL 里没有 %s' % table)
    cols, cons = [], []
    for raw in m.group(1).strip('\n').split('\n'):
        line = raw.strip().rstrip(',')
        line = re.sub(r" COMMENT '(?:[^']|'')*'", '', line)
        line = line.replace('`', '')
        if line.startswith('PRIMARY KEY') or line.startswith('KEY '):
            continue
        u = re.match(r'UNIQUE KEY (\w+) \((.*)\)', line)
        if u:
            cons.append('CONSTRAINT %s UNIQUE (%s)' % (u.group(1), u.group(2)))
            continue
        name, rest = line.split(' ', 1)
        if name == 'id':
            cols.append('id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY')
            continue
        rest = re.sub(r'\s*ON UPDATE CURRENT_TIMESTAMP(\(\d\))?', '', rest)
        rest = re.sub(r'\s+(CHARACTER SET|COLLATE)\s+\w+', '', rest)
        rest = re.sub(r'^bigint unsigned', 'BIGINT', rest)
        rest = re.sub(r'^json\b', 'TEXT', rest)
        typ, _, tail = rest.partition(' ')
        cols.append(('%s %s %s' % (name, typ.upper(), tail)).strip())
    body = ',\n'.join('    ' + c for c in cols + cons)
    return ('CREATE TABLE IF NOT EXISTS %s\n(\n'
            '    -- 设计：%s.%s（%s），由 backend/scripts/sync-print-test-schema.py 生成\n'
            '%s\n)' % (table, db, table, ddl, body))


def apply(sql, term=';'):
    """删掉退役旧表，把以设计为准的表换成设计结构（没有就追加到末尾）；重复执行结果不变。"""
    for t in RETIRED:
        pat = re.compile(r'\n*CREATE TABLE IF NOT EXISTS %s\s*\(.*?\n\)\s*%s\n?' % (t, re.escape(term)), re.S)
        sql = pat.sub('\n\n', sql, count=1)
        sql = re.sub(r'\n*CREATE (UNIQUE )?INDEX[^\n]* ON %s\b[^\n]*\n' % t, '\n', sql)
    for t in MIGRATED:
        block = design_block(t) + term
        pat = re.compile(r'CREATE TABLE IF NOT EXISTS %s\s*\(.*?\n\)\s*%s' % (t, re.escape(term)), re.S)
        if pat.search(sql):
            sql = pat.sub(lambda _: block, sql, count=1)
        else:
            sql = sql.rstrip('\n') + '\n\n' + block + '\n'
    return sql


def main():
    check = '--check' in sys.argv
    stale = []
    for rel, term in TARGETS:
        p = os.path.join(ROOT, rel)
        s = open(p, encoding='utf-8', newline='').read()
        new = apply(s, term)
        if new != s:
            stale.append(rel)
            if not check:
                open(p, 'w', encoding='utf-8', newline='').write(new)
    if check:
        if stale:
            raise SystemExit('✗ 测试库打印表与设计不一致：%s' % ', '.join(stale))
        print('✓ 测试库打印表与设计一致（%d 张，已删旧表 %d 张）' % (len(MIGRATED), len(RETIRED)))
    else:
        print('已同步 %d 张表；改动 %d 个文件' % (len(MIGRATED), len(stale)))


if __name__ == '__main__':
    main()
