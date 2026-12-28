#!/usr/bin/env python3
"""三业态库表审查。只重放到临时 MySQL 9（禁 TCP），不接受外部库连接。"""
import argparse
import collections
import csv
import importlib.util
import json
import re
import subprocess
import sys
import tempfile
from pathlib import Path

import workflow_joins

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
    if typ.startswith(('timestamp', 'datetime')) and not name.endswith('_at'):
        flags.append('时间后缀')
    if name == 'currency' and typ != 'char(3)':
        flags.append('币种类型')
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


def without_beauty_triggers(sql):
    """美业表由模块 Flyway 重建，依附它们的触发器和复查过程也随迁移安装。"""
    sql = re.sub(r'^CREATE PROCEDURE bty_\w+\(.*?^END\$\$$', '', sql, flags=re.M | re.S)
    return re.sub(r'^CREATE TRIGGER bty_\w+ [^\n]+ ON (?:bty_|rsv_)\w+ FOR EACH ROW\nBEGIN\n.*?^END\$\$$',
                  '', sql, flags=re.M | re.S)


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
                # 私有库稿也包含分库安装表。四张表下方按部署脚本建，退菜动作归交易库。
                owned = ('fnb_operation_receipt', 'fnb_order_exception', 'fnb_order_line_portion',
                         'fnb_line_gift', 'fnb_return_action', 'fnb_kds_subscription',
                         'fnb_kds_voice_command', 'fnb_queue_ticket')
                sql = re.sub(r'^CREATE TABLE `(?:' + '|'.join(owned) + r')` .*?^\) ENGINE=[^\n]+',
                             '', sql, flags=re.M | re.S)
                server.run(without_beauty_triggers(sql), db)
                # 厨显订阅按设备唯一，排队展示号的唯一键由分库 11 号脚本补齐。
                for table in ('fnb_kds_subscription', 'fnb_kds_voice_command', 'fnb_queue_ticket'):
                    server.run(ddl.table_sql('deploy/ume/food-industry-cutover/final-tables.sql', table), db)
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


def mapper_review(tmp):
    """只溯源，不把旧单库或可选插件的建表稿并入交易库。"""
    origins = collections.defaultdict(set)
    create = re.compile(r'(?im)^\s*CREATE\s+TABLE\s+(?:IF\s+NOT\s+EXISTS\s+)?`?(\w+)')
    for folder in ('backend/shop-app/src/main/resources/db/migration',
                   'backend-plugins/shop-industry-food/food-core/src/main/resources/db/industry/food',
                   'backend-plugins/shop-commerce-integration/commerce-core/src/main/resources/db/commerce-integration'):
        for path in (ROOT / folder).glob('V*.sql'):
            for table in create.findall(path.read_text()):
                origins[table].add(str(path.relative_to(ROOT)))
    yield ('问题', '文件', '位置', '句柄', '库', '表', '列', '历史建表来源', '复核建议')
    for line in (tmp / 'problems.tsv').read_text().splitlines()[1:]:
        cells = line.split('\t', 7)
        db, table, column, detail = cells[4:]
        if db not in (TRADE, IND, MEMBER) and not (
                '/shop-commerce-integration/' in cells[1] or cells[1].endswith('/BrandPromotionCostServiceImpl.java')):
            continue
        if not table and ' ｜ ' in detail:
            # SQL 缺列时报错只带列名，单表 SQL 取出首个表名帮助定位。
            match = re.search(r'(?i)\b(?:FROM|INTO|UPDATE)\s+`?(\w+)', detail.split(' ｜ ', 1)[1])
            if match:
                table = cells[5] = match.group(1)
        if table.startswith('cim_'):
            action = '核对独立渠道插件迁移与实际数据源'
        elif table == 'fnb_menu_channel_binding':
            action = 'F1 渠道餐牌绑定启用前核对安装，不能复用 F2 原单表'
        elif table.startswith(('ord_points_refund_', 'ord_refund_coupon_')):
            action = 'S6 核对积分和退券协议，不能合入现金退款'
        elif table == 'fnb_reservation_preorder' and column in ('cutoff_at', 'selection_snapshot'):
            action = 'F1 显式写入已给值，部分实体不用于通用插入'
        elif table == 'pmt_quota' and column == 'quota_no':
            action = 'S2 ensure 已生成编号，部分实体不用于通用插入'
        elif table.startswith('pmt_brand_cost_'):
            action = 'S2 按品牌成本版本和幂等协议逐句对齐'
        elif table.startswith(('ord_channel_', 'retail_channel_')):
            action = 'R1 核对旧渠道接单与新渠道的来源归属'
        elif table.startswith('ful_'):
            action = 'S5 核对旧批次与团购提货履约路径'
        elif table.startswith(('ord_ent_', 'ord_manual_', 'ord_pricing_')):
            action = 'S2 核对旧权益、手动调价与定价写入方'
        else:
            action = '待核对模块归属与写入方'
        yield (*[v or '—' for v in cells[:7]], ' '.join(sorted(origins[table])) or '—', action)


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
    pending = list(mapper_review(tmp))
    output(OUT / '08-Mapper待核.tsv', pending, check)
    wide = list(workflow_joins.review(tmp / 'statements.tsv'))
    output(OUT / '11-联查超限.tsv', wide, check)
    print(f'{len(wide)-1} 项联查超限或需复核')
    print(f'{len(pending)-1} 项映射待核')
    print(f'{len(sources)} 库，{len(counts)} 表，{len(cols)} 列，{len(fields)-1} 列待核，主链 {len(tags)} 表')


def check_dispositions(tmp):
    """每个仍需保留的入口必须有正向证据，漏扫、动态降级和移错句柄均不算通过。"""
    def rows(path):
        return (line.split('\t') for line in path.read_text().splitlines())

    results = {}
    for folder in (tmp, tmp / 'legacy'):
        statements = {(file, name, db) for file, name, _, db in rows(folder / 'prepared.tsv')}
        bindings = {(db, table, name) for db, table, _, name, _, _ in rows(folder / 'bindings.tsv')}
        results[folder] = statements, bindings
    with (OUT / '09-Mapper逐项处置.tsv').open() as stream:
        for row in csv.DictReader(stream, delimiter='\t'):
            file, pos = row['文件'], row['位置']
            if row['处置'] == '已删语句':
                if pos.split('.')[-1] + '(' in (ROOT / file).read_text():
                    raise ValueError(f'已删语句重新出现 {pos}')
                continue
            db, table = row['目标或依赖'].split('.')
            if db == 'dataSource':
                db = 'n_base'
            statements, bindings = results[tmp / 'legacy' if row['处置'] == '保留·V2缺表' else tmp]
            if row['处置'] == '已合并':
                pos = 'ArrivalBatchMapper'
            if pos.startswith('行'):
                pos = '行' + row['调用或替代证据'].split(':')[-1]
            if row['原问题'].startswith('语句'):
                passed = (file, pos, db) in statements
            else:
                passed = (db, table, pos) in bindings
            if not passed:
                raise ValueError(f"09 第 {row['序号']} 项缺复验证据 {db}.{table} {pos}")


def compatibility(server, tmp):
    """正式扫描结束后才装入缺失表。旧单库的测试形态只能证明 SQL 可解析。"""
    legacy = (ROOT / 'backend/shop-app/src/test/resources/schema-mysql-test.sql').read_text()
    missing = {r[5] for r in list(mapper_review(tmp))[1:] if r[0] == '表不在所连库' or r[0] == '语句缺表'}
    for table in sorted(missing):
        if table == 'fnb_menu_channel_binding':
            food = ROOT / 'backend-plugins/shop-industry-food/food-core/src/main/resources/db/industry/food'
            sql = next(food.glob('V7__*.sql')).read_text().split('CREATE TABLE `fnb_menu_channel_binding`')[1]
            sql = 'CREATE TABLE `fnb_menu_channel_binding`' + sql.split(';')[0]
        else:
            sql, = [part for part in legacy.split('$$') if re.match(
                rf'\s*CREATE TABLE IF NOT EXISTS {re.escape(table)}\s*\(', part, re.I)]
        server.run(sql, TRADE)
    target = tmp / 'legacy'
    target.mkdir(exist_ok=True)
    scan(server, target)
    remaining = list(mapper_review(target))[1:]
    print(f'旧协议夹具补入 {len(missing)} 表，仍有 {len(remaining)} 项差异')
    if remaining:
        raise SystemExit(f'兼容映射仍未对齐 {remaining[:5]}')
    check_dispositions(tmp)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--mysql-bin')
    parser.add_argument('--compat', action='store_true', help='在生成清单后单独验证旧协议夹具')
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
        # 主库可选模块在各自安装条件下验 SQL。不要把它们当作基础设计 DDL 的表。
        primary = set(server.run('SHOW TABLES', 'n_base')[1].splitlines())
        for _, path in ddl.migrations(ROOT / 'backend-plugins/shop-commerce-integration/commerce-core/src/main/resources/db/commerce-integration'):
            server.run(path.read_text(), 'n_base')
        cost = ROOT / 'backend/shop-app/src/main/resources/db/migration/V652__brand_promotion.sql'
        server.run(cost.read_text(), 'n_base')
        with tempfile.TemporaryDirectory() as scratch:
            tmp = args.details or Path(scratch)
            tmp.mkdir(exist_ok=True, parents=True)
            cols, indexes = scan(server, tmp)
            design = [c for c in cols if c[0] != 'n_base' or c[1] in primary]
            report(sources, design, indexes, tmp, args.check)
            if args.compat:
                compatibility(server, tmp)
    finally:
        server.close()


if __name__ == '__main__':
    main()
