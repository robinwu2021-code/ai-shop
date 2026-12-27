"""Generate the v2 table index from production sources. No database connection required."""
from __future__ import annotations

import argparse
import csv
import re
import subprocess
from collections import defaultdict
from pathlib import Path

from mapper_routes import HANDLE_DB, handle

ROOT = Path(__file__).resolve().parents[1]
DOC = ROOT / 'docs/technical/reference/数据库表清单.md'
REVIEW = ROOT / 'docs/technical/design/旧库调用清单.md'
DEPLOY = Path('deploy/ume')
MIGRATIONS = {'n_base': 'n_base', 'n_trade': 'n_trade_full', 'n_member': 'n_member',
              'print': 'n_service', 'invoice': 'n_service', 'secret': 'n_secret'}
SCHEMAS = {'n_base': '账号、商户、门店与公共能力', 'n_trade_full': '商品、交易、履约与渠道',
           'n_industry': '餐饮、美业与预约', 'n_member': '会员、营销与储值',
           'n_service': '通知、风控、物流、打印与发票', 'n_secret': '密钥管理', 'n_mall': '商城与订阅'}
EXTERNAL = {'n_inventory_svc': '独立库存服务', 'n_pay_acquiring': '独立支付收单服务',
            'n_pay_settle': '独立支付结算服务'}
CREATE = re.compile(r'(?im)^\s*CREATE\s+TABLE\s+(?:IF NOT EXISTS\s+)?`?(\w+)`?\s*\(')
TOKEN = re.compile(r'""".*?"""|"(?:\\.|[^"\\\n])*"|/\*.*?\*/|//[^\n]*', re.S)
SQL = re.compile(r'\b(?:from|join|into|update)\s+`?([a-z][a-z0-9]*_[a-z0-9_]+)\b`?(?!\s*=)', re.I)
ENTITY = re.compile(r'@TableName\(\s*(?:value\s*=\s*)?"(\w+)"[^)]*\)[^{]*?\bclass\s+(\w+)')
MAPPER = re.compile(r'\bextends\s+(?:[\w.]+\.)?(\w+Mapper)\s*<\s*([\w.]+)')
LITERAL = re.compile(r'"([a-z][a-z0-9]*_[a-z0-9_]+)"')


def read(path):
    return (ROOT / path).read_text(encoding='utf8')


def location(path, source, offset):
    return f'{path}#L{source.count(chr(10), 0, offset) + 1}'


def java_references(source):
    # Only SQL inside Java strings. Ignore comments, CTE fragments and upsert assignments.
    for token in TOKEN.finditer(source):
        if token[0].startswith('"'):
            for match in SQL.finditer(token[0]):
                name = match[1].lower()
                if name != 'information_schema' and not name.endswith('_'):
                    yield name


def code_only(source):
    return TOKEN.sub(lambda m: m[0] if m[0][0] == '"' else re.sub('[^\n]', ' ', m[0]), source)


def source_files():
    files = subprocess.check_output(['git', 'ls-files', '-z', 'backend', 'backend-plugins'], cwd=ROOT)
    for path in files.decode().split('\0'):
        if '/src/main/' in path and (ROOT / path).is_file():
            yield Path(path)


def scan_java(paths):
    """Pair each entity with its Mapper. Also capture hand-written SQL and table constants."""
    refs, constants, routes = {}, {}, {}
    services, optional = {}, {}
    classes, mappers = {}, []
    for path in paths:
        if path.suffix != '.java' or '/db/migration/' in str(path):
            continue
        raw = read(path)
        if '_' not in raw and 'Mapper' not in raw:
            continue
        source = code_only(raw)
        for name, cls in ENTITY.findall(source):
            classes.setdefault(cls, set()).add(name)
        package = re.search(r'\bpackage\s+([\w.]+)', source)
        if not package:
            continue
        for m in MAPPER.finditer(source):
            mappers.append((m[2].split('.')[-1], HANDLE_DB[handle(package[1], {m[1]})],
                            location(path, source, m.start())))
        for match in re.finditer(r'AbsentTables\.present\([^,]+,\s*"(\w+)"', source):
            optional[match[1]] = location(path, source, match.start())
        jdbc = re.search(r'@Qualifier\(ModuleDataSources\.(?:NOTIFICATION|INVOICE)_DATA_SOURCE\)', source)
        for name in java_references(source):
            if jdbc and name.startswith(('notify_', 'ivc_')):
                services[name] = location(path, source, jdbc.start())
            refs.setdefault(name, str(path))
        for m in LITERAL.finditer(source):
            constants.setdefault(m[1], location(path, source, m.start()))
        if path.stem in ('FoodIndustryTables', 'FoodTradeTables', 'BeautyIndustryTables', 'AbsentTables'):
            routes[path.stem] = (path, source)

    # A class name shared by different packages must not silently select the last mapping.
    for cls, db, src in mappers:
        if len(classes.get(cls, ())) == 1:
            name, = classes[cls]
            refs[name] = src
            if name.startswith('cim_'):
                routes[name] = db
            if db == 'n_service':
                services[name] = src
    refs.update(services)
    routes['service'] = services
    routes['optional'] = optional
    return refs, constants, routes


def group(source, key):
    m = re.search(r'\b' + key + r'\s*=\s*Set\.of\((.*?)\);', source, re.S)
    if not m:
        raise ValueError(f'Cannot find routing set {key}')
    return set(LITERAL.findall(m[1]))


def create_tables(path):
    source = read(path)
    for m in CREATE.finditer(re.sub(r'(?m)^\s*--[^\n]*', lambda m: ' ' * len(m[0]), source)):
        yield m[1], location(path, source, m.start(1))


def moved(path):
    for line, row in enumerate(read(path).splitlines(), 1):
        parts = row.split('\t')
        if len(parts) >= 3 and parts[2] == 'move':
            yield parts[0], f'{path}#L{line}'


def collect():
    paths = list(source_files())
    refs, constants, routes = scan_java(paths)
    deployed = {row['database'] for row in csv.DictReader(
        read(DEPLOY / 'db-cleanup/databases.tsv').splitlines(), delimiter='\t') if row['action'] == 'keep' and row['database'].startswith('n_')}
    if deployed != set(SCHEMAS) | set(EXTERNAL):
        raise ValueError(f'请核对部署库清单 {sorted(deployed)}')
    rows = {db: {} for db in SCHEMAS}
    excluded = {}
    for path in paths:
        if path.suffix != '.sql' or '/resources/db/' not in str(path):
            continue
        key = str(path).split('/resources/db/')[1].split('/')[0]
        if key not in MIGRATIONS and key != 'commerce-integration':
            continue
        for name, src in create_tables(path):
            if key == 'commerce-integration':
                # CommerceCoreAutoConfiguration scans TradeTableMapper separately from BaseMapper.
                db = routes.get(name)
                if not db:
                    excluded[name] = ('渠道迁移中有定义，未找到对应 Mapper', src)
                    continue
            else:
                db = MIGRATIONS[key]
            rows[db][name] = ('模块迁移', src)

    # A later migration takes ownership of the two topic tables. Member V1 retains their old DDL.
    for name in ('prd_topic', 'prd_topic_goods'):
        if name in rows['n_trade_full']:
            rows['n_member'].pop(name, None)

    for config, db in [('FoodIndustryTables', 'n_industry'), ('BeautyIndustryTables', 'n_industry'),
                       ('FoodTradeTables', 'n_trade_full')]:
        path, source = routes[config]
        for name in group(source, 'NAMES'):
            rows[db][name] = ('行业路由', location(path, source, source.index('"'+name+'"')))
    path, food = routes['FoodIndustryTables']
    for key in ('DROPPED', 'MERGED', 'MOVED_TO_PRODUCT'):
        for name in group(food, key):
            excluded[name] = ('餐饮已退役、合并或转商品模块', str(path))
    for old, new in re.findall(r'"(\w+)"\s*,\s*"(\w+)"', food.split(' RENAMED =')[1].split(';')[0]):
        excluded[old] = ('改名为 ' + new, str(path))

    base = rows['n_base']
    for name, src in moved(DEPLOY / 'n-base-merge/tables.tsv'):
        if name in refs or name in constants:
            base.setdefault(name, ('合库脚本', src))
    for name, src in moved(DEPLOY / 'n-mall-split/tables.tsv'):
        base.pop(name, None)
        rows['n_mall'][name] = ('商城迁移', src)
    for path in sorted((ROOT / DEPLOY / 'n-base-four-domains').glob('*.sql')):
        if 'rollback' not in path.name:
            for name, src in create_tables(path.relative_to(ROOT)):
                if name in refs or name in constants or name == 'shedlock':
                    base.setdefault(name, ('部署脚本', src))
    base.pop('mch_brand_store_binding', None)
    base['mch_chain_store'] = ('连锁迁移', 'deploy/ume/n-base-four-domains/02-migrate.sql')
    for file, db in [('46-merchant-login-schema', 'n_base'), ('56-platform-user-address', 'n_base'),
                     ('63-service-realtime-inbox', 'n_service')]:
        for name, src in create_tables(DEPLOY / 'v2-166-release' / (file + '.sql')):
            rows[db][name] = ('部署脚本', src)

    # Service routing is determined by Mapper bindings and qualified JDBC, not design DDL.
    for name, src in routes['service'].items():
        if name == 'sys_banned_word':
            name = 'risk_banned_word'
        rows['n_service'].setdefault(name, ('服务路由', src))
    for name in ('geo_place', 'geo_poi_cache', 'lgs_carrier'):
        if name in refs and name not in base:
            excluded[name] = ('代码有引用，默认 Mapper 走主库，旧设计列在 n_service，待核对', refs[name])
    for name in ('job_cursor', 'sys_api_action_rule', 'sys_event_consumed', 'mch_entity_apply'):
        if name in refs:
            base.setdefault(name, ('主库映射', refs[name]))
    # Use the deployed rewrite settings rather than counting aliases as two tables.
    for old, new in [('sys_role_member', 'sys_grant'), ('sys_banned_word', 'risk_banned_word'),
                     ('core_document_number', 'sys_document_number')]:
        excluded[old] = ('部署配置映射至 ' + new, 'deploy/ume/food-release/site-check.sh')
    path, source = routes['AbsentTables']
    for name in re.findall(r'entry\("(\w+)"', source):
        excluded[name] = ('缺表时可按空表读取', str(path))
    assigned = set().union(*rows.values())
    for name, src in routes['optional'].items():
        if name not in assigned:
            excluded.setdefault(name, ('代码在使用前检查表是否存在', src))
    for name in excluded:
        if rows['n_service'].get(name, (None,))[0] == '服务路由':
            del rows['n_service'][name]
    assigned = set().union(*rows.values())
    for n, line in enumerate(read('backend/known-trade-tables-not-migrated.txt').splitlines(), 1):
        if not line.startswith('#') and '|' in line:
            name, reason = map(str.strip, line.split('|', 1))
            if name not in assigned:
                excluded[name] = (reason, f'backend/known-trade-tables-not-migrated.txt#L{n}')
    for db, items in rows.items():
        for name, (kind, src) in list(items.items()):
            if name in excluded:
                raise ValueError(f'{db}.{name} is both active and excluded')
            if name in refs:
                items[name] = (kind + ' + 代码', refs[name], src)
            elif name in constants:
                items[name] = (kind + ' + 常量', constants[name], src)
            else:
                items[name] = (kind, '', src)
    for name in sorted(set(refs) - assigned - set(excluded)):
        if not name.startswith('local_'):
            excluded[name] = ('代码有引用，需核对库归属或启用条件', refs[name])
    return rows, excluded


def labels():
    # Reuse Chinese names only. Superseded design database names never determine routing.
    result = {row['table']: row['name_cn'] for row in csv.DictReader(
        read('docs/technical/design/schema/db-module-tables.csv').splitlines())}
    result.update(dict(csv.reader(read('scripts/lib/table-labels.tsv').splitlines(), delimiter='\t')))
    return result


def link(src):
    if not src:
        return '—'
    file, _, line = src.partition('#')
    return f'[{Path(file).name}{" " + line if line else ""}](../../../{src})'


def inventory_doc(rows):
    titles = labels()
    lines = ['# v2 数据库表清单', '',
             '按部署库名汇总生产代码、模块迁移和分库脚本。同一库内按表名去重。'
             '本清单不连接线上数据库，无法证明迁移已执行或业务仍有流量。', '',
             '| 数据库 | 范围 | 表数 | 有代码引用或常量 | 仅脚本定义 |',
             '|---|---|---:|---:|---:|']
    total = referenced = 0
    for db, tables in rows.items():
        count = sum(bool(src) for _, src, _ in tables.values())
        total += len(tables)
        referenced += count
        lines.append(f'| [{db}](#{db}) | {SCHEMAS[db]} | {len(tables)} | {count} | {len(tables)-count} |')
    lines += [f'| 合计 | 本仓覆盖 | {total} | {referenced} | {total-referenced} |', '',
              '## 查阅范围', '',
              '- [部署库清单](../../../deploy/ume/db-cleanup/databases.tsv)中另有'
              + '、'.join(f'`{k}`（{v}）' for k, v in EXTERNAL.items())
              + '。这些服务的完整迁移在独立仓库，未计入本仓表数。',
              '- 主库、platform、common 按 `n_base` 归集。交易与商品使用 `n_trade_full`。'
              '专题已[从会员库迁出](../../../backend/scripts/migrate-topic-slot-to-n-trade.sql)，只在交易库计数。'
              '渠道插件按 Mapper 标记区分主库和交易库。商城按[搬表清单](../../../deploy/ume/n-mall-split/tables.tsv)列出。',
              '- 行业表以插件路由为准。服务库依据模块迁移、部署脚本、Mapper 和 JDBC 数据源归集。'
              '运单与轨迹按物流模块归集，履约模块仍保留同名 Mapper。'
              '“代码”含 Mapper 映射和 SQL，“常量”含路由集合、会话配置等字面量。'
              '仅脚本定义的表不能据此认定闲置。旧主库 db/migration、测试库和备份表不作为建表依据。',
              '- [兼容表、已退役表与待核对引用](../design/旧库调用清单.md)单列。'
              '代码用动态拼接或外部配置选择的表可能无法静态识别。',
              '- 运行 `python3 scripts/table_inventory.py` 同步两份文档，追加 `--check` 只校验。']
    for db, tables in rows.items():
        lines += ['', '## ' + db, '', '| 表名 | 中文用途 | 依据 | 代码 | 迁移或路由 |', '|---|---|---|---|---|']
        for name, (kind, ref, src) in sorted(tables.items()):
            lines.append(f'| `{name}` | {titles.get(name, "待补充")} | {kind} | {link(ref)} | '
                         f'{link(src) if src != ref else "同左"} |')
    return '\n'.join(lines) + '\n'


def review_doc(excluded):
    lines = ['# v2 旧库调用清单与待核对表', '', '状态：按代码生成，待核对项不作为删表依据。', '',
             '这里列出未计入[分库清单](../reference/数据库表清单.md)的引用。'
             '已退役、配置别名、功能开关和无法确认库归属的情况分别列出。'
             '此表不能用作删表或删除兼容代码的依据。', '',
             '运行 `python3 scripts/table_inventory.py` 更新，追加 `--check` 校验。']
    groups = defaultdict(list)
    for name, (reason, src) in sorted(excluded.items()):
        if reason.startswith('代码有引用'):
            title = '代码有引用，库归属或启用条件待核对'
        elif reason.startswith(('餐饮已', '改名', '部署配置')):
            title = '改名、合并、配置别名与退役表'
        else:
            title = '可选表与迁移例外'
        groups[title].append(f'| `{name}` | {reason} | {link(src)} |')
    for title, entries in groups.items():
        lines += ['', f'## {title}（{len(entries)}）', '', '| 表名 | 说明 | 依据 |', '|---|---|---|', *entries]
    return '\n'.join(lines) + '\n'


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--check', action='store_true')
    parser.add_argument('--only', choices=['inventory', 'review'])
    args = parser.parse_args()
    rows, excluded = collect()
    files = {'inventory': (DOC, inventory_doc(rows)), 'review': (REVIEW, review_doc(excluded))}
    stale = []
    for key, (target, content) in files.items():
        if args.only and args.only != key:
            continue
        if args.check:
            if not target.exists() or read(target) != content:
                stale.append(str(target.relative_to(ROOT)))
        else:
            target.write_text(content, encoding='utf8')
    if stale:
        raise SystemExit('请运行 python3 scripts/table_inventory.py 更新 ' + ', '.join(stale))


if __name__ == '__main__':
    main()
