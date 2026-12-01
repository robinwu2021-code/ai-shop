#!/usr/bin/env python3
"""静态对账：代码模块 → 数据源句柄 → 表 → .61 实际库表 → 设计归属（.81 美业实例拓扑）。

用法：python3 backend/scripts/module-db-reconcile.py <仓库根> <db61-tables.tsv> <输出目录>
  db61-tables.tsv：.61 上 information_schema.tables 的 table_schema、table_name、table_type、table_rows（制表符分隔，无表头）。
  输出 summary.tsv（按模块）与 detail.tsv（逐表）。说明见 deploy/ume/v2-166-release/代码与81库对账/README.md。
"""
import csv, os, re, sys
from collections import defaultdict

ROOT, DBTSV, OUT = sys.argv[1], sys.argv[2], sys.argv[3]

# .81 effective topology (SPRING_APPLICATION_JSON + run.sh, 2026-12-01)
HANDLE_DB = {
    'main': ['n_platform'], 'platform': ['n_platform'], 'print': ['n_platform'],
    'trade': ['n_trade_full'], 'product': ['n_trade_full'],
    'common': ['n_common'], 'invoice': ['n_service'], 'notification': ['n_service'],
    'industry': ['n_industry'], 'memberMarketing': ['n_member'],
    'pay': ['nearpay_prod'], 'payMerchant': ['nearpay_prod'],
    'inventory': ['n_inventory'], 'secret': ['n_secret'],
    'commerce': ['n_platform', 'n_common'],  # mall -> platform, foundation -> common61
}
MARKER_HANDLE = {
    'PlatformTableMapper': 'platform', 'PlatformSqlMapper': 'platform',
    'TradeTableMapper': 'trade', 'TradeSqlMapper': 'trade', 'ProductTableMapper': 'product',
    'MemberMarketingTableMapper': 'memberMarketing', 'CommonTableMapper': 'common',
    'IndustryTableMapper': 'industry', 'PayMerchantTableMapper': 'payMerchant',
}
QUALIFIER_HANDLE = [
    (r'COMMON_(JDBC_TEMPLATE|DATA_SOURCE|TX_MANAGER)|commonJdbcTemplate|commonDataSource', 'common'),
    (r'PLATFORM_(JDBC_TEMPLATE|DATA_SOURCE)|platformJdbcTemplate|platformDataSource', 'platform'),
    (r'TRADE_(JDBC_TEMPLATE|DATA_SOURCE)|tradeJdbcTemplate|tradeDataSource', 'trade'),
    (r'PRODUCT_(JDBC_TEMPLATE|DATA_SOURCE)|productDataSource', 'product'),
    (r'MEMBER_MARKETING_(DATA_SOURCE|SQL_SESSION_FACTORY)|memberMarketingDataSource', 'memberMarketing'),
    (r'INDUSTRY_(DATA_SOURCE|SQL_SESSION_FACTORY)|industryDataSource', 'industry'),
    (r'INVOICE_(DATA_SOURCE|SQL_SESSION_FACTORY)|invoiceDataSource', 'invoice'),
    (r'NOTIFICATION_(DATA_SOURCE|SQL_SESSION_FACTORY)|notificationDataSource', 'notification'),
    (r'PAY_MERCHANT_(DATA_SOURCE|SQL_SESSION_FACTORY)|payMerchantDataSource', 'payMerchant'),
    (r'"payDataSource"|paySqlSessionFactory', 'pay'),
    (r'invDataSource|invSqlSessionFactory', 'inventory'),
]

db_tables = defaultdict(set)
with open(DBTSV) as f:
    for line in f:
        p = line.rstrip('\n').split('\t')
        if len(p) >= 2:
            db_tables[p[0]].add(p[1])
all_db_tables = set().union(*db_tables.values())

design = {}
with open(os.path.join(ROOT, 'deploy/ume/v2-166-release/数据库清单-逐表对账.tsv')) as f:
    r = csv.reader(f, delimiter='\t')
    next(r)
    for row in r:
        row += [''] * (9 - len(row))
        design[row[0]] = {'cat': row[1], 'design_db': row[2], 'disp': row[7], 'to': row[8]}

SRC_DIRS = []
for base in ('backend', 'backend-plugins/shop-industry-beauty'):
    for dp, dn, fn in os.walk(os.path.join(ROOT, base)):
        dn[:] = [d for d in dn if d not in ('target', 'node_modules', '.git', 'test')
                 and 'food' not in d and not d.endswith('-test')]
        if dp.endswith(os.path.join('src', 'main', 'java')):
            SRC_DIRS.append(dp)

files = []
for sd in SRC_DIRS:
    for dp, dn, fn in os.walk(sd):
        files += [os.path.join(dp, x) for x in fn if x.endswith('.java')]

# entity simple/fqn name -> table
entity_table = {}
text_of = {}
for p in files:
    t = open(p, encoding='utf-8', errors='replace').read()
    text_of[p] = t
    m = re.search(r'@TableName\(\s*(?:value\s*=\s*)?"([A-Za-z0-9_]+)"', t)
    c = re.search(r'\bclass\s+([A-Z][A-Za-z0-9_]*)', t)
    if m and c:
        entity_table[c.group(1)] = m.group(1).lower()

lit_re = re.compile(r'"""(.*?)"""|"((?:[^"\\\n]|\\.)*)"', re.S)
tbl_re = re.compile(r'\b(?:FROM|JOIN|INTO|UPDATE|TABLE|EXISTS)\s+`?(?:([a-z_0-9]+)`?\.`?)?([a-z][a-z0-9_]+)`?', re.I)
known = all_db_tables | set(design) | set(entity_table.values())

def sql_tables(chunk):
    joined = ' '.join((a or b) for a, b in lit_re.findall(chunk))
    out = set()
    for schema, name in tbl_re.findall(joined):
        name = name.lower()
        if name in known:
            out.add((schema.lower() if schema else None, name))
    return out

def module_of(pkg):
    parts = pkg.split('.')
    if parts[:3] == ['ai', 'neargo', 'shop'] and len(parts) > 3:
        return '.'.join(parts[3:5]) if parts[3] in ('pay', 'merchant', 'trade', 'commerce') and len(parts) > 4 else parts[3]
    return '.'.join(parts[2:4])

def mapper_handle(pkg, markers):
    if pkg.startswith('ai.neargo.inventory'): return 'inventory'
    if pkg.startswith('ai.neargo.secret'): return 'secret'
    for mk in markers:
        if mk in MARKER_HANDLE:
            h = MARKER_HANDLE[mk]
            if pkg.startswith('ai.neargo.shop.pay.mapper') and h != 'payMerchant': break
            return h
    if pkg.startswith('ai.neargo.shop.pay.mapper'):
        if re.match(r'ai\.neargo\.shop\.pay\.mapper\.(entitlement|storedvalue)', pkg): return 'memberMarketing'
        return 'pay'
    if pkg.startswith('ai.neargo.shop.invoice.mapper'): return 'invoice'
    if pkg.startswith('ai.neargo.shop.printing'): return 'print'
    if pkg.startswith('ai.neargo.shop.message.mapper'): return 'notification'
    return 'main'

rows = []
iface_re = re.compile(r'\binterface\s+([A-Z][A-Za-z0-9_]*)\s*(?:<[^>{]*>)?\s*extends\s+([^{]+)\{')
for p, t in text_of.items():
    pm = re.search(r'^package\s+([a-z0-9_.]+);', t, re.M)
    if not pm: continue
    pkg = pm.group(1)
    mod = module_of(pkg)
    rel = os.path.relpath(p, ROOT)
    found = set()
    decls = list(iface_re.finditer(t))
    is_mapper_file = any(re.search(r'Mapper\b|BaseMapper', d.group(2)) for d in decls) or '@Mapper' in t
    if is_mapper_file and decls:
        for i, d in enumerate(decls):
            ext = d.group(2)
            markers = re.findall(r'\b((?:[A-Z][A-Za-z]*)?(?:TableMapper|SqlMapper)|BaseMapper)\b', ext)
            if not markers and '@Mapper' not in t: continue
            h = mapper_handle(pkg, markers)
            body = t[d.end(): decls[i + 1].start() if i + 1 < len(decls) else len(t)]
            gen = re.search(r'<\s*(?:[a-z0-9_.]+\.)?([A-Z][A-Za-z0-9_]*)\s*>', ext)
            if gen and gen.group(1) in entity_table:
                found.add((h, None, entity_table[gen.group(1)], 'entity:' + d.group(1)))
            for schema, name in sql_tables(body):
                found.add((h, schema, name, 'sql:' + d.group(1)))
    else:
        tabs = sql_tables(t)
        if not tabs: continue
        if pkg.startswith('ai.neargo.commerce'):
            hs = ['commerce']
        else:
            hs = [h for rx, h in QUALIFIER_HANDLE if re.search(rx, t)]
            if not hs: hs = ['main']
        h = hs[0] if len(hs) == 1 else '+'.join(sorted(set(hs)))
        for schema, name in tabs:
            found.add((h, schema, name, 'jdbc'))
    for h, schema, name, how in found:
        rows.append((mod, rel, how, h, schema, name))

def dbs_for(h, schema):
    if schema and schema.startswith('n_'): return [schema]
    out = []
    for part in h.split('+'):
        out += HANDLE_DB.get(part, ['?'])
    return out

detail = []
for mod, rel, how, h, schema, name in rows:
    bound = dbs_for(h, schema)
    ok = any(name in db_tables.get(db, ()) for db in bound)
    elsewhere = sorted(db for db, ts in db_tables.items() if name in ts and db not in bound)
    d = design.get(name, {})
    if ok: verdict = 'OK'
    elif elsewhere and any(x.startswith('n_') for x in elsewhere):
        verdict = '挂错句柄'
    elif '非设计' in d.get('cat', ''): verdict = '旧表·按设计改模型'
    elif d.get('cat', '').startswith('设计表'): verdict = '设计表·新库未建'
    elif not d: verdict = '未登记'
    else: verdict = '缺表'
    detail.append([mod, h, '/'.join(bound), name, verdict, ','.join(elsewhere), d.get('design_db', ''),
                   d.get('cat', ''), (d.get('disp', '') + ' ' + d.get('to', '')).strip(), how, rel])

detail.sort(key=lambda r: (r[4] == 'OK', r[0], r[3]))
os.makedirs(OUT, exist_ok=True)
with open(os.path.join(OUT, 'detail.tsv'), 'w') as f:
    f.write('\t'.join(['模块', '句柄', '.81所连库', '表', '结论', '.61其他库里有', '设计库', '归类', '设计去向', '来源', '文件']) + '\n')
    seen = set()
    for r in detail:
        key = (r[0], r[1], r[3], r[4], r[9].split(':')[0], r[10])
        if key in seen: continue
        seen.add(key)
        f.write('\t'.join(r) + '\n')

# per module summary on unique (module, table) with worst verdict
order = ['挂错句柄', '设计表·新库未建', '旧表·按设计改模型', '缺表', '未登记', 'OK']
best = {}
for r in detail:
    k = (r[0], r[3])
    if k not in best or order.index(r[4]) < order.index(best[k][4]):
        best[k] = r
summary = defaultdict(lambda: defaultdict(set))
handles = defaultdict(set)
for (mod, tbl), r in best.items():
    summary[mod][r[4]].add(tbl)
    handles[mod].add(r[1])
with open(os.path.join(OUT, 'summary.tsv'), 'w') as f:
    f.write('\t'.join(['模块', '句柄', '表总数'] + order) + '\n')
    for mod in sorted(summary, key=lambda m: -sum(len(v) for k, v in summary[m].items() if k != 'OK')):
        s = summary[mod]
        f.write('\t'.join([mod, ','.join(sorted(handles[mod])), str(sum(len(v) for v in s.values()))]
                          + [str(len(s.get(k, ()))) for k in order]) + '\n')
print('files', len(files), 'rows', len(detail), 'modules', len(summary))
