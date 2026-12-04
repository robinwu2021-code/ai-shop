#!/usr/bin/env python3
"""从美业测试建表脚本（db/n_industry V1）生成 .61 行业库的预约表脚本与期望结构（TDD-美业预约收口行业库 §2.9）。

做法同 beauty-industry-cutover/gen.py：在 MySQL 新建一次性库执行 V1（设计 DDL 原样），逐表 SHOW CREATE TABLE。产物：
    02-create-booking-tables.sql  预约 10 张表按定稿结构建（已有的先删；run.sh 只在都为空时执行）
    03-copy-config.sql            资源、班表、技能三张配置表从交易库同实例复制一次（用户 2026-12-04 Q2）；
                                  列按定稿逐列写明，源库名用占位符 __SOURCE__，由 run.sh 替换
    expected-structure.tsv        列（名、类型、可空、默认）与唯一键；run.sh 执行后据此核对
    tables.txt                    10 张表

用法：python3 deploy/ume/beauty-booking-industry/gen.py [--check]
连接：MYSQL（默认 mysql，可写成 "docker exec -i shop-test-mysql mysql"）、MYSQL_ARGS（默认 -uroot -h127.0.0.1）。
"""
import os
import re
import shlex
import subprocess
import sys
import uuid
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]
V1 = ROOT / 'backend-plugins/shop-industry-beauty/beauty-core/src/test/resources/db/n_industry/V1__industry_design.sql'
MYSQL = shlex.split(os.environ.get('MYSQL', 'mysql'))
ARGS = shlex.split(os.environ.get('MYSQL_ARGS', '-uroot -h127.0.0.1'))
# 与 TDD §2.1、scripts/gen-retail-ddl.py 的 BOOKING_TO_INDUSTRY 同序
TABLES = ['rsv_resource', 'rsv_schedule_rule', 'rsv_personnel_skill', 'rsv_resource_bucket', 'rsv_booking',
          'rsv_booking_unit', 'rsv_booking_segment', 'bty_appointment', 'bty_appointment_item', 'bty_appointment_revision']
# 只搬配置（Q2）；源表同名。资源上的「当前未结束占用」指向不搬的占用，复制时置空
CONFIG = ['rsv_resource', 'rsv_schedule_rule', 'rsv_personnel_skill']
CONFIG_OVERRIDE = {('rsv_resource', 'open_occupation_no'): 'NULL'}


def mysql(*extra, stdin=None):
    return subprocess.run([*MYSQL, *ARGS, '--batch', '--raw', '--skip-column-names', *extra],
                          input=stdin, capture_output=True, text=True, check=True).stdout


def build():
    db = 'booking_cutover_gen_' + uuid.uuid4().hex[:8]
    mysql('-e', 'CREATE DATABASE `%s` DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci' % db)
    try:
        mysql(db, stdin=V1.read_text(encoding='utf-8'))
        creates, columns = {}, {}
        for t in TABLES:
            out = mysql(db, '-e', 'SHOW CREATE TABLE `%s`' % t)
            creates[t] = re.sub(r' AUTO_INCREMENT=\d+', '', out.split('\t', 1)[1].rstrip('\n').replace('\\n', '\n'))
        names = "','".join(TABLES)
        cols = mysql('-e', "SELECT table_name, column_name, column_type, is_nullable, IFNULL(column_default,'<null>'), "
                           "IF(extra LIKE '%%STORED GENERATED%%' OR extra LIKE '%%VIRTUAL GENERATED%%','G','') FROM information_schema.columns "
                           "WHERE table_schema='%s' AND table_name IN ('%s') ORDER BY table_name, ordinal_position" % (db, names))
        keys = mysql('-e', "SELECT table_name, index_name, GROUP_CONCAT(column_name ORDER BY seq_in_index) "
                           "FROM information_schema.statistics WHERE table_schema='%s' AND table_name IN ('%s') "
                           "AND non_unique=0 GROUP BY table_name, index_name ORDER BY table_name, index_name" % (db, names))
        expected = []
        for line in cols.splitlines():
            t, c, *rest = line.split('\t')
            expected.append('column\t' + '\t'.join([t, c, *rest[:3]]))
            if rest[3] != 'G' and c != 'id':
                columns.setdefault(t, []).append(c)
        expected += ['unique\t' + line for line in keys.splitlines()]
        return creates, columns, expected
    finally:
        mysql('-e', 'DROP DATABASE `%s`' % db)


def render_tables(creates):
    out = ['-- .61 行业库 n_industry 的预约表（TDD-美业预约收口行业库 §2.9，ADR-068 修订三）。由 gen.py 从美业测试的',
           '-- db/n_industry V1 生成，不要手改。只在这些表都为空时执行（run.sh 先核对行数并备份）：已有的先删，按定稿结构建 %d 张。'
           % len(TABLES), '']
    for t in TABLES:
        out += ['DROP TABLE IF EXISTS `%s`;' % t, creates[t] + ';', '']
    return '\n'.join(out)


def render_copy(columns):
    out = ['-- 资源、班表、技能三张配置表从交易库同实例复制一次（TDD-美业预约收口行业库 §2.9，用户 2026-12-04 Q2）。由 gen.py 生成，不要手改。',
           '-- __SOURCE__ 由 run.sh 换成源库名（81 是 n_trade_full）；目标是当前库。id 不带，由目标自增；占用与预约不搬，',
           '-- 所以资源上指向占用的 open_occupation_no 置空。run.sh 先核对源表有这些列、目标三张表为空，再在一个事务里执行。',
           'START TRANSACTION;']
    for t in CONFIG:
        cols = columns[t]
        sel = [CONFIG_OVERRIDE.get((t, c), '`%s`' % c) for c in cols]
        out.append('INSERT INTO `%s` (%s)\n  SELECT %s FROM `__SOURCE__`.`%s`;' % (
            t, ', '.join('`%s`' % c for c in cols), ', '.join(sel), t))
    out.append('COMMIT;')
    return '\n'.join(out) + '\n'


def main():
    creates, columns, expected = build()
    targets = {HERE / '02-create-booking-tables.sql': render_tables(creates),
               HERE / '03-copy-config.sql': render_copy(columns),
               HERE / 'expected-structure.tsv': '\n'.join(expected) + '\n',
               HERE / 'tables.txt': '\n'.join(TABLES) + '\n',
               HERE / 'config-columns.tsv': ''.join('%s\t%s\n' % (t, c) for t in CONFIG for c in columns[t])}
    if '--check' in sys.argv:
        stale = [p.name for p, s in targets.items() if not p.exists() or p.read_text(encoding='utf-8') != s]
        if stale:
            raise SystemExit('stale: ' + ', '.join(stale))
        print('ok: %d tables' % len(TABLES))
        return
    for p, s in targets.items():
        p.write_text(s, encoding='utf-8')
    print('%d tables, %d expected rows' % (len(TABLES), len(expected)))


if __name__ == '__main__':
    main()
