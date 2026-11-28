#!/usr/bin/env python3
"""从门店交易库设计 DDL（05-n_trade.sql）生成 .61 n_trade_v2 的美业预约变更脚本与期望结构（TDD-美业域迁移新库 §2.6 第 4–6 项，4-11）。

做法同美业行业库（deploy/ume/beauty-industry-cutover/gen.py）：在本机 MySQL 新建一次性库执行设计 DDL，再取建表语句。
    01-alter-revision.sql     ord_appointment_revision：补 .61 现有结构（baseline-revision-columns.txt）里没有的列、唯一键与索引
    02-create-command.sql     ord_appointment_command：整表新建（.61 还没有）
    expected-structure.tsv    美业用到的 6 张交易表的列（名、类型、可空、默认）与唯一键；run.sh 执行后据此核对

用法：python3 deploy/ume/beauty-trade-cutover/gen.py [--check]
连接：MYSQL（默认 ~/.local/opt/mysql/bin/mysql）、MYSQL_ARGS（默认 -uroot -h127.0.0.1）。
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
DDL = ROOT / 'docs/technical/design/schema/ddl/05-n_trade.sql'
MYSQL = os.environ.get('MYSQL', str(Path.home() / '.local/opt/mysql/bin/mysql'))
ARGS = shlex.split(os.environ.get('MYSQL_ARGS', '-uroot -h127.0.0.1'))
# 美业用到的交易表（预约、项目行、修订、资源命令；服务定义两张归商品域，已在 .61，一并核对）
TABLES = ['ord_appointment', 'ord_appointment_item', 'ord_appointment_revision', 'ord_appointment_command',
          'prd_service_definition', 'prd_fulfillment_requirement']
REVISION = 'ord_appointment_revision'
COMMAND = 'ord_appointment_command'
# .61 现有修订表的唯一键（2026-11-28 只读核对）
BASELINE_KEYS = {'PRIMARY', 'uk_bty_appointment_arrangement_1'}


def mysql(*extra, stdin=None):
    return subprocess.run([MYSQL, *ARGS, '--batch', '--raw', '--skip-column-names', *extra],
                          input=stdin, capture_output=True, text=True, check=True).stdout


def create_of(db, table):
    out = mysql(db, '-e', 'SHOW CREATE TABLE `%s`' % table)
    return re.sub(r' AUTO_INCREMENT=\d+', '', out.split('\t', 1)[1].rstrip('\n').replace('\\n', '\n'))


def build():
    db = 'beauty_trade_gen_' + uuid.uuid4().hex[:8]
    mysql('-e', 'CREATE DATABASE `%s` DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci' % db)
    try:
        sql = '\n'.join(l for l in DDL.read_text(encoding='utf-8').splitlines()
                        if not l.startswith('CREATE DATABASE IF NOT EXISTS') and not l.startswith('USE `'))
        mysql(db, stdin=sql)
        revision, command = create_of(db, REVISION), create_of(db, COMMAND)
        names = "','".join(TABLES)
        cols = mysql('-e', "SELECT 'column', table_name, column_name, column_type, is_nullable, "
                           "IFNULL(column_default,'<null>') FROM information_schema.columns "
                           "WHERE table_schema='%s' AND table_name IN ('%s')" % (db, names))
        keys = mysql('-e', "SELECT 'unique', table_name, index_name, GROUP_CONCAT(column_name ORDER BY seq_in_index) "
                           "FROM information_schema.statistics WHERE table_schema='%s' AND table_name IN ('%s') "
                           "AND non_unique=0 GROUP BY table_name, index_name" % (db, names))
        return revision, command, sorted((cols + keys).splitlines())
    finally:
        mysql('-e', 'DROP DATABASE `%s`' % db)


def render_alter(revision):
    baseline = set((HERE / 'baseline-revision-columns.txt').read_text(encoding='utf-8').split())
    lines = [l.strip().rstrip(',') for l in revision.split('\n')]
    columns = [(re.match(r'`(\w+)`', l).group(1), l) for l in lines if l.startswith('`')]
    parts, previous = [], None
    for name, line in columns:
        if name not in baseline:
            parts.append('ADD COLUMN %s AFTER `%s`' % (line, previous))
        previous = name
    for line in lines:
        m = re.match(r'(UNIQUE KEY|KEY) `(\w+)`', line)
        if m and m.group(2) not in BASELINE_KEYS:
            parts.append('ADD ' + line)
    return ('-- .61 n_trade_v2 预约修订补列（TDD-美业域迁移新库 §2.6 第 4–6 项，4-11）。由 gen.py 生成，不要手改。\n'
            '-- run.sh 只在变更号列还没有时执行；现有数据保留（新列都可空，在途闸门是生成列）。\n'
            'ALTER TABLE `%s`\n  ' % REVISION + ',\n  '.join(parts) + ';\n')


def render_create(command):
    return ('-- .61 n_trade_v2 预约的资源命令（TDD-美业域迁移新库 §2.6 第 4–6 项方向 A，4-11）。由 gen.py 生成，不要手改。\n'
            '-- run.sh 只在表不存在时执行。\n' + command + ';\n')


def main():
    revision, command, expected = build()
    targets = {HERE / '01-alter-revision.sql': render_alter(revision),
               HERE / '02-create-command.sql': render_create(command),
               HERE / 'expected-structure.tsv': '\n'.join(expected) + '\n'}
    if '--check' in sys.argv:
        stale = [p.name for p, s in targets.items() if not p.exists() or p.read_text(encoding='utf-8') != s]
        if stale:
            raise SystemExit('stale: ' + ', '.join(stale))
        print('ok: %d expected rows' % len(expected))
        return
    for p, s in targets.items():
        p.write_text(s, encoding='utf-8')
    print('%d expected rows' % len(expected))


if __name__ == '__main__':
    main()
