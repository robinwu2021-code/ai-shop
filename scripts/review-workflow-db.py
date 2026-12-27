#!/usr/bin/env python3
"""三业态库表审查。只重放到临时 MySQL 9（禁 TCP），不接受外部库连接。"""
import argparse
import collections
import importlib.util
import json
import re
import subprocess
import sys
import tempfile
from pathlib import Path

spec = importlib.util.spec_from_file_location('ddl', Path(__file__).with_name('check-ddl-vs-flyway.py'))
ddl = importlib.util.module_from_spec(spec)
spec.loader.exec_module(ddl)
ROOT = ddl.ROOT
OUT = ROOT / 'docs/technical/design/数据库设计/数据库v2'
TRADE = 'n_trade_full'
IND = 'n_industry'
MEMBER = 'n_member'
FOOD = ROOT / 'deploy/ume/food-tables'


def issues(name, typ, coll, nullable, unique):
    flags = []
    if name.endswith('_no') and typ.startswith(('varchar', 'char')):
        width = 32 if name in ('entity_no', 'store_no', 'tenant_no') else 64
        if typ != f'varchar({width})':
            flags.append('编号长度')
        if coll != 'utf8mb4_bin':
            flags.append('编号排序')
    if (name.endswith(('_at', '_ms')) or typ.startswith(('timestamp', 'datetime'))) and typ != 'datetime(3)':
        flags.append('时间类型')
    if name.endswith('_minor'):
        flags.append('金额后缀')
    if (name == 'amount' or name.endswith('_amount')) and typ != 'bigint':
        flags.append('金额类型')
    if name.split('_')[-1] in ('status', 'state') and typ != 'varchar(24)':
        flags.append('状态宽度')
    if name.split('_')[-1] in ('qty', 'quantity') and typ not in ('int', 'decimal(18,6)'):
        flags.append('数量类型')
    standard = {'id': 'bigint unsigned', 'version': 'bigint', 'deleted': 'tinyint', 'created_by': 'varchar(64)', 'updated_by': 'varchar(64)'}
    if name in standard and typ != standard[name]:
        flags.append('公共列类型')
    if unique and nullable == 'YES':
        flags.append('唯一键可空')
    return flags


def build(server):
    libs = json.loads(ddl.MAP_FILE.read_text())['libs']
    sources = {}
    for lib, cfg in libs.items():
        if not cfg['ddl']:
            continue
        db = TRADE if lib == 'n_trade' else lib
        server.run(f'CREATE DATABASE `{db}` CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci')
        sql = ddl.design_sql(ddl.DDL_DIR / cfg['ddl'])
        if db in (TRADE, MEMBER, IND):
            # 私有餐饮 Flyway 兼有交易、已退役和单库功能，分库按实际交付的安装脚本重放。
            if db == IND:
                sql = re.sub(r'CREATE TABLE `(?:bty_|rsv_|ind_guest_registration)[^\n]+.*?\n\) ENGINE=[^\n]+',
                             '', sql, flags=re.S)
                server.run(sql, db)
                for n in ('01', '02', '07', '08', '09', '10', '11', '13', '15', '17', '20', '21'):
                    script, = [p for p in FOOD.glob(n + '-n_industry-*.sql') if not p.stem.endswith('-rollback')]
                    server.run(script.read_text(), db)
            seq = cfg['sequences'][-1]
            for version, path in ddl.migrations(ROOT / seq):
                server.run(path.read_text(), db)
            sources[db] = ('餐饮分库+共用设计+美业' if db == IND else '') + '迁移至V' + '.'.join(map(str, version))
        else:
            server.run(sql, db)
            sources[db] = '设计DDL'
    # 正式库名用于仓库的 Mapper 检查器。仅占位，不能代表外部库存服务表结构。
    server.run('CREATE DATABASE n_inventory_svc')
    return sources


def scan(server, tmp):
    sql = """SELECT table_schema,table_name,column_name,column_type,is_nullable,
        IFNULL(column_default,'<NULL>'),extra,IFNULL(collation_name,'')
        FROM information_schema.columns WHERE LEFT(table_schema,2)='n_'
        ORDER BY table_schema,table_name,ordinal_position"""
    raw = server.run(sql)[1]
    (tmp / 'columns.tsv').write_text(raw)
    subprocess.run([sys.executable, str(ROOT / 'scripts/check-mapper-schema.py'),
                    '--columns', str(tmp / 'columns.tsv'), '--out', str(tmp),
                    '--mysql', f'{server.mysql} --no-defaults -uroot --socket={server.socket}'], check=True)
    keys = server.run("""SELECT table_schema,table_name,column_name,GROUP_CONCAT(index_name ORDER BY index_name)
        FROM information_schema.statistics WHERE non_unique=0 AND LEFT(table_schema,2)='n_'
        GROUP BY table_schema,table_name,column_name""")[1]
    indexes = {tuple(row[:3]): row[3] for row in (line.split('\t') for line in keys.splitlines())}
    return [line.split('\t') for line in raw.splitlines()], indexes


def output(path, rows, check):
    data = ''.join('\t'.join(str(cell) for cell in row) + '\n' for row in rows)
    if check:
        if path.read_text() != data:
            raise SystemExit(f'清单需要重出 {path}')
    else:
        path.write_text(data)


def report(sources, cols, indexes, tmp, check):
    tags = collections.defaultdict(list)
    for line in (OUT / '04-三业态工作流.md').read_text().splitlines():
        if re.match(r'^\| [RFBS][0-9]+ ', line):
            _, step, _, db, tables, *_ = (s.strip() for s in line.split('|'))
            for t in tables.split():
                tags[db, t].append(step)
    mappers = collections.defaultdict(list)
    for line in (tmp / 'bindings.tsv').read_text().splitlines():
        db, table, handle, name, entity, file = line.split('\t')
        mappers[db, table].append(f'{Path(file).stem}.{name}' if Path(file).stem != name else name)
    required = {
        IND: {'fnb_cart_delivery', 'fnb_channel_import_guard', 'fnb_channel_order_source',
              'fnb_channel_party', 'bty_appointment', 'bty_work_order'},
        TRADE: {'prd_topic', 'prd_topic_goods'},
    }
    for db, tables in required.items():
        for table in tables:
            if {owner for owner, t in mappers if t == table} != {db}:
                raise ValueError(f'实体路由异常 {db}.{table}')
    if any(table == 'ord_refund_execution' for _, table in mappers):
        raise ValueError('已下线的退款执行表仍有实体绑定')
    counts, findings = collections.Counter(), collections.Counter()
    fields = [('库', '表', '列', '现状', '排序', '涉及唯一键', '复核项')]
    present = collections.defaultdict(set)
    for db, table, name, typ, nullable, _, _, coll in cols:
        present[db, table].add(name)
        counts[db, table] += 1
        unique = indexes.get((db, table, name), '')
        reasons = issues(name, typ, coll, nullable, unique)
        if reasons:
            fields.append((db, table, name, typ, coll or '—', unique or '—', '、'.join(reasons)))
            findings[db, table] += 1
    if not tags or tags.keys() - counts.keys():
        raise ValueError(f'流程引用未建表 {tags.keys() - counts.keys()}')
    rows = [('库', '表', '依据', '节点', '列数', '待核列数', '同库实体Mapper', '处置', '缺少公共列（追加流水核豁免）')]
    for key, n in sorted(counts.items()):
        db, t = key
        action = '主链保留' if key in tags else '未挂主链，单独认领'
        missing = {'id', 'created_at', 'created_by', 'updated_at', 'updated_by'} - present[key]
        rows.append((db, t, sources[db], ' '.join(tags.get(key, [])) or '—', n, findings[key],
                     ' '.join(sorted(set(mappers[key]))) or '—', action, ' '.join(sorted(missing)) or '—'))
    output(OUT / '05-工作流表清单.tsv', rows, check)
    output(OUT / '06-字段审查.tsv', fields, check)
    pending = [('问题', '文件', '位置', '句柄', '库', '表', '列')]
    for line in (tmp / 'problems.tsv').read_text().splitlines()[1:]:
        cells = line.split('\t', 7)
        if cells[4] in (TRADE, IND, MEMBER):
            pending.append(tuple(value or '—' for value in cells[:7]))
    output(OUT / '08-Mapper待核.tsv', pending, check)
    print(f'{len(pending)-1} 项映射待核')
    print(f'{len(sources)} 库，{len(counts)} 表，{len(cols)} 列，{len(fields)-1} 列待核，主链 {len(tags)} 表')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--mysql-bin')
    parser.add_argument('--check', action='store_true')
    parser.add_argument('--details', type=Path, help='另存含项目外表和动态语句误报的原始诊断')
    args = parser.parse_args()
    version = subprocess.check_output([ddl.find_bin('mysqld', args.mysql_bin), '--no-defaults', '--version'], text=True)
    if not re.search(r'Ver\s+9\.', version):
        parser.error('请用 --mysql-bin 指定 MySQL 9 的 bin 目录')
    server = ddl.Server(args.mysql_bin, None)
    try:
        if not server.run('SELECT VERSION()')[1].startswith('9.'):
            raise SystemExit('需要 MySQL 9')
        sources = build(server)
        with tempfile.TemporaryDirectory() as scratch:
            tmp = args.details or Path(scratch)
            tmp.mkdir(exist_ok=True, parents=True)
            cols, indexes = scan(server, tmp)
            report(sources, cols, indexes, tmp, args.check)
    finally:
        server.close()


if __name__ == '__main__':
    main()
