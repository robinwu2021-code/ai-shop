#!/usr/bin/env python3
"""把设计 DDL（12-n_service.sql）里已迁到新持久层的 prn_* 表，转成 H2（MODE=MySQL）能反复执行的建表块，
替换三份测试库脚本里的同名表（Pocket《05-打印模块需求与设计》M2，按聚合逐张切换）。

    python3 backend/scripts/sync-print-test-schema.py          # 替换
    python3 backend/scripts/sync-print-test-schema.py --check  # 只核对

转换：bigint unsigned → BIGINT；json → TEXT；去掉 COMMENT、COLLATE、ON UPDATE、反引号；
主键并到 id 列；UNIQUE KEY → CONSTRAINT UNIQUE；普通索引不建（测试库不需要）。
测试库里没有这张表时追加到文件末尾（mysql 测试脚本用 $$ 作语句结束符）；RETIRED 里的旧表从测试库删掉。
"""
import os
import re
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
DDL_DIR = os.path.join(ROOT, 'docs/technical/design/schema/ddl')
# 表所在的设计 DDL：默认服务库；任务游标在任务库（Pocket《05》第十五节 R6）；业务打印事实在交易库（M2）
DDL_OF = {'job_cursor': ('14-n_job.sql', 'n_job'), 'biz_print_fact': ('05-n_trade.sql', 'n_trade')}
TARGETS = [
    ('backend/shop-app/src/test/resources/schema-test.sql', ';'),
    ('backend/shop-app/src/test/resources/schema-mysql-test.sql', '$$'),
    ('backend/print/print-channel/src/test/resources/print-acceptance-schema.sql', ';'),
]
# 已迁到新持久层的表（prn_* 在 ai.neargo.shop.print.core.persistence，共用的 file_export 在 shop-store-mybatis）；每迁一个聚合加进来
MIGRATED = ['prn_agent', 'prn_template_catalog', 'prn_route_catalog', 'prn_scene_policy', 'prn_request', 'file_export',
            'job_cursor', 'prn_printer', 'prn_batch', 'prn_job', 'prn_attempt', 'biz_print_fact']
# 设计里已并掉的旧表：测试库里删掉（不留过渡表）
RETIRED = ['prn_template_version', 'prn_route_version', 'prn_policy_version', 'prn_simulation_run', 'prn_export_task',
           'prn_operation', 'prn_action_log', 'prn_store_stream', 'prn_incident', 'prn_reconcile_cursor',
           # D4：旧三表随旧入口删（E1）；运行态并进打印机表、回执并进投递记录、凭据改存密钥库（E2、E4、E6）
           'prn_device', 'prn_template', 'prn_route', 'prn_printer_runtime', 'prn_receipt', 'prn_credential_version',
           # M2：同构并进 biz_print_fact，以 source_type 区分
           'ord_print_fact']


def design_block(table):
    ddl, db = DDL_OF.get(table, ('12-n_service.sql', 'n_service'))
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


def main():
    check = '--check' in sys.argv
    stale = []
    for rel, term in TARGETS:
        p = os.path.join(ROOT, rel)
        s = open(p, encoding='utf-8', newline='').read()
        new = s
        for t in RETIRED:
            pat = re.compile(r'\n*CREATE TABLE IF NOT EXISTS %s\s*\(.*?\n\)\s*%s\n?' % (t, re.escape(term)), re.S)
            new = pat.sub('\n\n', new, count=1)
            new = re.sub(r'\n*CREATE (UNIQUE )?INDEX[^\n]* ON %s\b[^\n]*\n' % t, '\n', new)
        for t in MIGRATED:
            block = design_block(t) + term
            pat = re.compile(r'CREATE TABLE IF NOT EXISTS %s\s*\(.*?\n\)\s*%s' % (t, re.escape(term)), re.S)
            if pat.search(new):
                new = pat.sub(lambda _: block, new, count=1)
            else:
                new = new.rstrip('\n') + '\n\n' + block + '\n'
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
