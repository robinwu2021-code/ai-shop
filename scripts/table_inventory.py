"""Generate the v2 table index from production sources. No database connection required."""
from __future__ import annotations

import argparse
import csv
import json
import re
import subprocess
from collections import Counter, defaultdict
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
# Active replacements, not a claim that historic rows were copied or dropped.
RETIRED = {
    'pmt_command_dedup': 'sys_idempotent',
    'ivc_channel_application': 'ivc_channel_request',
    'ivc_channel_application_revision': 'ivc_channel_request',
    'ivc_channel_application_event': 'ivc_channel_request',
    'ivc_channel_account_revision': 'ivc_channel_account',
    'ivc_channel_route': 'ivc_regime_profile',
    'ivc_channel_route_event': 'ivc_regime_profile',
    'ivc_invoice_application_event': 'ivc_invoice_application ivc_invoice_application_revision',
    'ivc_invoice_delivery': 'notify_message notify_delivery',
}
RESERVED = {
    'chn_account': '渠道账号仍用 cim_account',
    'chn_catalog_scope': '渠道同步范围仍用 cim_catalog_scope',
    'chn_connection': '渠道连接仍用 cim_store_connection',
    'chn_order': '外部订单仍用 cim_order_link',
    'chn_resource_mapping': '资源映射仍用 cim_resource_mapping',
    'ord_payment_redemption_item': '核销明细仍用 cim_redemption_item',
    'ord_cart': '购物车使用 ord_cart_item，头表去留待定',
    'ord_item_component': '组合商品建单预留',
    'cmt_arrival_batch': '团购代收尚未启用',
    'prn_device_log': '打印设备日志接口预留',
    'sv_issuer': '储值发行方预留，保留版本约束',
    'sv_issuer_store_access': '储值发行方适用门店预留',
}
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


RETIREMENTS = DEPLOY / 'db-cleanup/retired-tables.tsv'
POSTCHECK = DEPLOY / 'db-cleanup/check-retired.sql'


def retired_objects():
    objects = {}
    for row in csv.DictReader(read(RETIREMENTS).splitlines(), delimiter='\t'):
        db, name = row['database'], row['table']
        if (db not in SCHEMAS or not re.fullmatch(r'[a-z][a-z0-9_]*', name)
                or not row['reason'].strip() or not row['batch'].isdigit()
                or (db, name) in objects):
            raise ValueError(f'请核对退役记录 {db}.{name}')
        objects[db, name] = row['reason']
    if not objects:
        raise ValueError('退役清单为空')
    return objects


def check_retired(rows, objects):
    for db, name in objects:
        if name in rows.get(db, {}):
            raise ValueError(f'{db}.{name} 已退役，请核对部署路由和迁移')


def postcheck_sql(objects):
    pairs = ',\n'.join(f"  ('{db}', '{name}')" for db, name in sorted(objects))
    return ("-- 由 scripts/table_inventory.py 生成。只读，正常返回零行。\n"
            "SELECT table_schema, table_name, table_type FROM information_schema.tables\n"
            "WHERE (table_schema, table_name) IN (\n" + pairs +
            "\n) ORDER BY table_schema, table_name;\n")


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
        # Store creation still writes its own inbox through PLATFORM_DATA_SOURCE.
        if name != 'commerce_event_inbox':
            base.pop(name, None)
        rows['n_mall'][name] = ('商城迁移', src)
    # Added in platstore after the original move list. Never rename the platform dictionary.
    rows['n_mall']['sys_dict_item'] = ('外仓迁移', 'docs/technical/reference/正式数据库清单.md')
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
    history_files = json.loads(read('docs/technical/design/schema/ddl/flyway-map.json'))['libs']
    retired_db = {}
    for db, config in history_files.items():
        if 'history' in config:
            for table, _ in create_tables(Path('docs/technical/design/schema/ddl') / config['history']):
                if table in retired_db:
                    raise ValueError(f'历史表重复登记 {table}')
                retired_db[table] = db
    if retired_db.keys() != RETIRED.keys():
        raise ValueError(f'请核对历史表的替代路径 {sorted(retired_db.keys() ^ RETIRED.keys())}')
    for name, replacement in RETIRED.items():
        if name in refs or name in constants:
            raise ValueError(f'历史表 {name} 出现生产引用，请重新核实')
        db = retired_db[name]
        _, src = rows[db].pop(name)
        excluded[name] = ('已替代，现用 ' + '、'.join(replacement.split()), src)
    for db, items in rows.items():
        for name, (kind, src) in list(items.items()):
            if name in excluded:
                raise ValueError(f'{db}.{name} is both active and excluded')
            if db == 'n_mall':
                items[name] = (kind, '', src)
            elif name in refs:
                items[name] = (kind + ' + 代码', refs[name], src)
            elif name in constants:
                items[name] = (kind + ' + 常量', constants[name], src)
            else:
                items[name] = (kind, '', src)
    for name in sorted(set(refs) - assigned - set(excluded)):
        if not name.startswith('local_'):
            excluded[name] = ('代码有引用，需核对库归属或启用条件', refs[name])
    check_retired(rows, retired_objects())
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


# Dynamic table names require a second source besides the literal (session profile,
# JDBC adapter or framework configuration). A table-name constant alone is insufficient.
DYNAMIC = {
    'SessionDao': ('profile.sessionTable()', 'ops_session usr_session mch_session'),
    'LoginLogDao': ('profile.loginLogTable()', 'ops_login_log usr_login_log mch_login_log'),
    'JdbcOutboxStore': ('source.prefix', 'sys_outbox sys_outbox_delivery sys_outbox_stream sys_outbox_operation'),
    'JdbcDocumentNumberRepository': ('+numbers+', 'sys_document_number'),
    'CosIdSequences': ('"sys_number_range"', 'sys_number_range'),
    'JobLockConfiguration': ('new JdbcTemplateLockProvider(', 'shedlock'),
    'BannedWordTable': ('"risk_banned_word"', 'risk_banned_word'),
}
DECLARATION = re.compile(r'\binterface\s+(\w+)\s+extends\s+(?:[\w.]+\.)?\w+Mapper\s*<\s*([\w.]+)')
VARIABLE = re.compile(r'\b(\w+Mapper)\s+(\w+)\b(?=\s*[,;)=])')
CALL = re.compile(r'\b(\w+)\s*\.\s*(\w+)\s*\(')


def usage():
    """Locate production SQL or a call through a typed mapper, not just its declaration."""
    evidence, dynamic, literals = {}, {}, set()
    secrets = {var: mapper for mapper, var in VARIABLE.findall(read(
        next(p for p in source_files() if p.name == 'SecretStoreMappers.java')))}
    entities, bindings, callers = defaultdict(set), defaultdict(set), defaultdict(list)
    custom = []
    methods = defaultdict(set)
    for path in source_files():
        if path.suffix != '.java' or '/db/migration/' in str(path):
            continue
        raw = read(path)
        if '_' not in raw and 'Mapper' not in raw and path.stem not in DYNAMIC:
            continue
        source = code_only(raw)
        literals.update(LITERAL.findall(source))
        if path.stem in DYNAMIC:
            marker, names = DYNAMIC[path.stem]
            if marker in source:
                for name in names.split():
                    dynamic[name] = ('动态表名' if name != 'shedlock' else '框架锁表',
                                     location(path, source, source.index(marker)))
        if path.stem == 'JdbcDocumentNumberRepository' and '+SEQUENCES+' in source:
            dynamic['sys_sequence'] = ('动态表名', location(path, source, source.index('+SEQUENCES+')))
        for name, cls in ENTITY.findall(source):
            entities[cls].add(name)
        for decl in DECLARATION.finditer(source):
            mapper, cls = decl.groups()
            bindings[mapper].add((path.stem, cls.split('.')[-1]))
            methods[mapper].update(re.findall(r'\b(\w+)\s*\(', source[decl.end():].split('}', 1)[0]))
        for token in TOKEN.finditer(source):
            if re.search(r'(?i)\b(?:where\s+1\s*=\s*0|limit\s+0)\b', token[0]):
                continue
            for name in java_references(token[0]):
                evidence.setdefault(name, ('SQL', location(path, source, token.start())))
        body = TOKEN.sub(lambda m: ' ' * len(m[0]), source)
        if 'Mapper' in body:
            owners = {m: owner for owner, m in re.findall(r'\b(\w+)\.(\w+Mapper)\b', body) if owner[0].isupper()}
            variables = {var: mapper for mapper, var in VARIABLE.findall(body)}
            for call in CALL.finditer(body):
                if call[1] in variables:
                    mapper = variables[call[1]]
                    if re.match(r'(?:select|insert|delete|update)\w*$', call[2]):
                        callers[(owners.get(mapper), mapper)].append(location(path, source, call.start()))
                    else:
                        custom.append((owners.get(mapper), mapper, call[2], location(path, source, call.start())))
        if 'CatalogPersistence db' in body:
            match = re.search(r'\bdb\.items\.(select\w*|insert|update\w*)\(', body)
            if match:
                callers[('CommerceMappers', 'SyncRunItemMapper')].append(location(path, source, match.start()))
        if 'SecretStoreMappers' in body:
            for call in re.finditer(r'\bdb\.(\w+)\(\)\.(?:insert|select\w*|update\w*|delete\w*)\(', body):
                callers[('SecretMappers', secrets[call[1]])].append(location(path, source, call.start()))
    for owner, mapper, method, src in custom:
        if method in methods[mapper]:
            callers[(owner, mapper)].append(src)
    for (owner, mapper), sources in callers.items():
        names = {name for container, cls in bindings[mapper] if not owner or owner == container
                 for name in entities[cls]}
        if len(names) == 1:
            evidence[next(iter(names))] = ('Mapper 调用', sources[0])
    for name, record in dynamic.items():
        if name in literals or name == 'shedlock':
            evidence.setdefault(name, record)
    return evidence


def history(rows, excluded):
    """Retain the migration namespace separately from actual runtime ownership."""
    ddl = Path('docs/technical/design/schema/ddl')
    libs = json.loads(read(ddl / 'flyway-map.json'))['libs']
    current = set().union(*rows.values())
    extra = {t: ('待核对', why, src) for t, (why, src) in excluded.items()}
    for db, cfg in libs.items():
        if cfg.get('external'):
            continue
        for field in ('ddl', 'supplement', 'history'):
            if not cfg.get(field):
                continue
            for name, src in create_tables(ddl / cfg[field]):
                if name in current:
                    continue
                _, why, evidence = extra.get(name, ('', '仅在回放设计中找到，未确认当前路由', src))
                extra[name] = ('n_base' if db == 'n_common' else db, why, evidence)
    if 'mch_store_device' in extra:
        extra['mch_store_device'] = ('n_base', '改名为 ind_store_device，归行业库', 'scripts/gen-retail-ddl.py')
    return extra


def purposes():
    titles = labels()
    directory = ROOT / 'docs/technical/design/schema/ddl'
    for path in sorted(directory.glob('*.sql')) + sorted((directory / 'modules').glob('*.sql')):
        if '待迁出' in path.name:
            continue
        for block in re.split(r'(?im)^CREATE TABLE ', read(path))[1:]:
            table = re.match(r'(?:IF NOT EXISTS )?`?(\w+)', block)
            comment = re.search(r"(?m)^\) ENGINE=.*?COMMENT='([^'\n]+)'", block)
            if table and comment:
                text = re.split('[。；]', comment[1])[0]
                if 6 <= len(text) <= 50 and '|' not in text and not re.search('旧库|弃用|草案|待定|已删', text):
                    titles[table[1]] = text
    return titles


STATES = ('有调用', '配置使用', '仅映射', '未见调用', '外仓待核')


def status(db, name, ref, calls):
    if db == 'n_mall':
        return '外仓待核', 'platstore 维护', ''
    if name in calls:
        kind, src = calls[name]
        return ('有调用' if kind in ('SQL', 'Mapper 调用') else '配置使用', kind, src)
    if name in RESERVED:
        return ('仅映射' if ref else '未见调用', RESERVED[name], ref)
    if ref:
        return '仅映射', '映射或常量', ref
    return '未见调用', '仅建表定义', ''


def inventory_doc(rows, calls, titles):
    lines = ['# v2 数据库表清单', '',
             '查现场表、视图和未匹配项见[部署表清单](../design/数据库设计/部署表清单.md)。', '',
             '按部署库归集，同库同名表只计一次。使用状态依据本仓生产代码，不代表线上读写频率。', '',
             '| 数据库 | 业务范围 | 表数 | ' + ' | '.join(STATES) + ' |',
             '|---|---|---:|---:|---:|---:|---:|---:|']
    total = Counter()
    for db, tables in rows.items():
        counts = Counter(status(db, t, ref, calls)[0] for t, (_, ref, _) in tables.items())
        total.update(counts)
        lines.append(f'| [{db}](#{db}) | {SCHEMAS[db]} | {len(tables)} | '
                     + ' | '.join(str(counts[s]) for s in STATES) + ' |')
    lines += [f'| 合计 | 本仓覆盖 | {sum(total.values())} | ' + ' | '.join(str(total[s]) for s in STATES) + ' |',
              '', '## 如何判断是否还在使用', '',
              '- **有调用**表示找到生产 Java 中的 SQL 或 Mapper 方法调用。**配置使用**表示通过会话配置、动态表名、拦截器或锁服务访问。功能开关和部署配置会影响实际执行。',
              '- **仅映射**表示只定位到 Mapper 或表名声明。**未见调用**表示预留结构或只有迁移依据。**外仓待核**表示商城服务由独立仓库维护。后三类均不能据此判定可删。',
              '- [历史表与待核对项](../design/旧库调用清单.md)另列已替代、旧名、退役、可选和归属不明的表，不计入上表。'
              '已合并的公共表按 n_base 统计，商品专题[从会员库迁出](../../../backend/scripts/migrate-topic-slot-to-n-trade.sql)后只计入 n_trade_full。'
              '渠道插件按 Mapper 分库，行业表按插件路由归集，物流运单和轨迹按物流模块归集。',
              '- [部署清单](../../../deploy/ume/db-cleanup/databases.tsv)还列出'
              + '、'.join(f'`{k}`（{v}）' for k, v in EXTERNAL.items()) + '，本仓无完整表定义。'
              '商城依据[搬表清单](../../../deploy/ume/n-mall-split/tables.tsv)列出。'
              '开店防重通过平台数据源访问 n_base.commerce_event_inbox。商城行业字典来自 platstore 的 V2 迁移，与平台字典分开。',
              '- [部署退役记录](../../../deploy/ume/db-cleanup/retired-tables.tsv)按库名、表名核对，不含其他库的同名对象。',
              '- [21 张未调用表复核](../design/TDD-v2未调用表复核.md)说明保留理由与替代实现。已替代仅指当前业务路径，不说明旧库已删表或已搬数据。',
              '- 使用 `python3 scripts/table_inventory.py` 更新代码与部署清单，追加 `--check` 校验。']
    for db, tables in rows.items():
        lines += ['', '## ' + db, '', '| 表名 | 用途 | 使用状态 | 判断依据 | 代码位置 | 迁移或路由 |',
                  '|---|---|---|---|---|---|']
        for name, (_, ref, src) in sorted(tables.items()):
            state, kind, proof = status(db, name, ref, calls)
            title = table_title(db, name, titles)
            lines.append(f'| `{name}` | {title} | {state} | {kind} | {link(proof)} | {link(src)} |')
    return '\n'.join(lines) + '\n'


def review_status(name, reason, calls):
    if reason.startswith('已替代'):
        return '已替代'
    if reason.startswith(('改名', '部署配置')):
        return '旧名或别名'
    if reason.startswith('餐饮已'):
        return '已退役或迁出'
    if name in calls:
        return '有引用待核' if reason.startswith('代码有引用') else '可选或兼容'
    if reason.startswith('仅在回放'):
        return '未见调用'
    return '待核对'


def replacement_proof(name):
    # Link to the business action, not just any reader of the replacement table.
    folder = Path('backend/invoice/invoice-domain/src/main/java/ai/neargo/shop/invoice/service/impl')
    if name == 'pmt_command_dedup':
        folder = Path('backend/shop-core/src/main/java/ai/neargo/shop/promotion/service')
        service, marker = 'ActivityCommandDeduplicator', 'idempotency.execute('
    elif name.startswith('ivc_channel_application'):
        service, marker = 'InvoiceChannelRequestServiceImpl', 'INSERT INTO ivc_channel_request'
    elif name.startswith('ivc_channel_route'):
        service, marker = 'InvoiceChannelServiceImpl', '.set("active_account_no"'
    elif name == 'ivc_channel_account_revision':
        service, marker = 'InvoiceChannelServiceImpl', 'SET current_revision=current_revision+1'
    elif name == 'ivc_invoice_application_event':
        service, marker = 'InvoiceApplicationServiceImpl', 'app.setRejectReason(REJECTED'
    elif name == 'ivc_invoice_delivery':
        service, marker = 'InvoiceDeliveryServiceImpl', 'deliveries.list('
    else:
        raise ValueError(name)
    path = folder / (service + '.java')
    source = code_only(read(path))
    return location(path, source, source.index(marker))


def review_doc(extra, calls, titles):
    lines = ['# v2 旧库调用清单与待核对表', '', '状态：按代码生成，待核对项不作为删表依据。', '',
             '本页收录未纳入[分库主清单](../reference/数据库表清单.md)的记录。按迁移来源分组，'
             '不表示表仍部署在该库。n_job、n_report 在部署清理清单中已停用，仍有模块代码。'
             '未定位来源的记录单独列出。', '',
             '运行 `python3 scripts/table_inventory.py` 更新，追加 `--check` 校验。']
    groups = defaultdict(list)
    retired = retired_objects()
    for name, (db, reason, src) in sorted(extra.items()):
        state = review_status(name, reason, calls)
        if (db, name) in retired and name not in RETIRED:
            state, reason = '已退役', retired[db, name]
        proof = calls.get(name, ('', ''))[1]
        if name in RETIRED:
            proof = replacement_proof(name)
        groups[db].append(f'| `{name}` | {titles[name]} | {state} | {reason} | {link(src)} | {link(proof)} |')
    for title, entries in sorted(groups.items()):
        lines += ['', f'## {title}（{len(entries)}）', '', '| 表名 | 用途 | 使用状态 | 说明 | 依据 | 引用或替代路径 |',
                  '|---|---|---|---|---|---|', *entries]
    return '\n'.join(lines) + '\n'


DESIGN = ROOT / 'docs/technical/design/数据库设计'
STRUCTURE = DESIGN / '部署结构.tsv'


def format_structure(source):
    """Convert the seven-column metadata export, preserving ordinal position."""
    fields = defaultdict(list)
    for db, name, kind, column, sql_type, nullable, key in csv.reader(source, delimiter='\t'):
        if db not in SCHEMAS or kind not in ('BASE TABLE', 'VIEW') or nullable not in ('YES', 'NO'):
            raise ValueError(f'部署结构格式错误 {db}.{name}')
        fields[db, name, kind].append(column + ' ' + sql_type
                                    + ('?' if nullable == 'YES' else '') + (' PK' if key == 'PRI' else ''))
    return ('数据库\t对象\t类型\t字段（按序，? 可空，PK 主键列）\n'
            + ''.join(f'{db}\t{name}\t{kind}\t{", ".join(cols)}\n'
                      for (db, name, kind), cols in sorted(fields.items())))


def deployed_doc(rows, calls, titles, structure):
    deployed, extra = {}, {}
    for db, name, kind, fields in csv.reader(structure.splitlines()[1:], delimiter='\t'):
        if db not in SCHEMAS or (db, name) in deployed or kind not in ('BASE TABLE', 'VIEW') or not fields:
            raise ValueError(f'部署结构重复或无效 {db}.{name}')
        deployed[db, name] = '视图' if kind == 'VIEW' else '表'
    for db, name, title, state, action, proof in csv.reader(
            read(DESIGN / '清单外表.tsv').splitlines()[1:], delimiter='\t'):
        if (db, name) in extra or not all((title, state, action, proof)):
            raise ValueError(f'清单外表重复或缺少依据 {db}.{name}')
        extra[db, name] = title, state, action
    if {db for db, _ in deployed} != set(SCHEMAS):
        raise ValueError('部署快照应包含全部七库')
    expected = {(db, name) for db, tables in rows.items() for name in tables}
    retired = retired_objects().keys() & deployed.keys()
    if retired:
        raise ValueError(f'退役表重新出现 {sorted(retired)}')
    delta = (deployed.keys() - expected) ^ extra.keys()
    if delta:
        raise ValueError(f'请复核清单外表 {sorted(delta)}')

    lines = ['# 七库部署表与代码差异', '', '状态：已按七库部署结构和当前代码清单核对。', '',
             '由 scripts/table_inventory.py 生成。参见[数据库设计](README.md)、[代码依据](../../reference/数据库表清单.md)、'
             '[字段结构](部署结构.tsv)和[清单外表核查依据](清单外表.tsv)。', '',
             '按库名和对象名匹配。未匹配可能来自路由、配置或发布差异，不自动补建或删除。', '',
             '| 数据库 | 实体表 | 视图 | 代码清单 | 已匹配 | 仅现场 | 仅代码清单 |', '|---|---:|---:|---:|---:|---:|---:|']
    totals = Counter()
    for db in SCHEMAS:
        live = {name for d, name in deployed if d == db}
        views = sum(deployed[db, name] == '视图' for name in live)
        code = set(rows[db])
        counts = [len(live) - views, views, len(code), len(code & live), len(live - code), len(code - live)]
        totals.update(dict(enumerate(counts)))
        lines.append(f'| [{db}](#{db}) | ' + ' | '.join(map(str, counts)) + ' |')
    lines.append('| 合计 | ' + ' | '.join(str(totals[i]) for i in range(6)) + ' |')
    for db, tables in rows.items():
        lines += ['', '## ' + db, '', '| 对象 | 类型 | 用途 | 使用情况 | 对照结果 |', '|---|---|---|---|---|']
        for name in sorted(n for d, n in deployed if d == db):
            if name in tables:
                state = status(db, name, tables[name][1], calls)[0]
                title, note = table_title(db, name, titles), '已匹配'
            else:
                title, state, action = extra[db, name]
                note = '仅现场 · ' + action
            lines.append(f'| `{name}` | {deployed[db, name]} | {title} | {state} | {note} |')
        missing = sorted(name for name in tables if (db, name) not in deployed)
        if missing:
            lines += ['', f'**预期库未匹配（{len(missing)}）**', '',
                      '| 对象 | 用途 | 代码状态 |', '|---|---|---|']
            for name in missing:
                state = status(db, name, tables[name][1], calls)[0]
                lines.append(f'| `{name}` | {table_title(db, name, titles)} | {state} |')
    return '\n'.join(lines) + '\n'


def table_title(db, name, titles):
    if db == 'n_mall' and name == 'sys_dict_item':
        return '商城行业目录及版本'
    if db == 'n_base' and name == 'commerce_event_inbox':
        return '开店命令防重与重试结果查询'
    return titles[name]


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--check', action='store_true')
    parser.add_argument('--only', choices=['inventory', 'review'])
    parser.add_argument('--structure', type=Path, help='read-structure.sql 的无表头 TSV 输出')
    args = parser.parse_args()
    if args.structure and args.only:
        parser.error('--structure 不能与 --only 同用')
    rows, excluded = collect()
    calls, titles = usage(), purposes()
    files = {'inventory': (DOC, inventory_doc(rows, calls, titles)),
             'review': (REVIEW, review_doc(history(rows, excluded), calls, titles))}
    if not args.only:
        if args.structure:
            with args.structure.open(encoding='utf8') as source:
                structure = format_structure(source)
            files['structure'] = (STRUCTURE, structure)
        else:
            structure = read(STRUCTURE)
        files['deployed'] = (DESIGN / '部署表清单.md', deployed_doc(rows, calls, titles, structure))
        files['postcheck'] = (ROOT / POSTCHECK, postcheck_sql(retired_objects()))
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
