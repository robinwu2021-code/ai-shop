#!/usr/bin/env python3
"""n_base 四个域的现状宽表：端点 → 读写哪些表 → 权限码 → 哪些页面在调。

方案：docs/technical/design/数据库设计/n_base/00-执行方案.md S2「现状侧」。只读源码，不连库。

用法：
    python3 scripts/gen-n-base-current-state.py           # 生成
    python3 scripts/gen-n-base-current-state.py --check   # 只核对产物是否最新

来源：
    docs/technical/交易开发清单/60-API到数据库/endpoints.tsv   端点 → Mapper 方法 → 表（gen-api-db-map.py 生成）
    backend/**/*Controller.java                                  @PreAuthorize（方法上，没有就取类上）
    b-app/src/api/endpoints.ts + b-app/src/**                    B 端：端点 key、中文说明、调用它的页面
    ops-web/lib/api/https/*.ts + ops-web/app|components/**       运营端：客户端函数、调用它的页面
    ops-web/lib/nav.ts                                           运营端：路由 → 菜单名

取哪些端点：写了四个域任一张表的；或者只读、但触达的表全在 n_base（纯查询这几个域）。
订单、商品等只是顺带读一下门店名的端点不算。
写 / 读按 Mapper 方法名判（insert/update/delete/save/remove/upsert/merge 开头算写）；手写 SQL 列一律按读，
在「说明」列标出，需要人工看。

产物：docs/technical/design/数据库设计/n_base/02-现状-端点宽表.tsv
"""
import csv
import re
import sys
from collections import defaultdict
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
ENDPOINTS = ROOT / 'docs/technical/交易开发清单/60-API到数据库/endpoints.tsv'
TABLES = ROOT / 'deploy/ume/n-base-merge/tables.tsv'
MAPPER_TABLES = ROOT / 'docs/technical/交易开发清单/60-API到数据库/tables.tsv'
OUT = ROOT / 'docs/technical/design/数据库设计/n_base/02-现状-端点宽表.tsv'
PERM_CLASSES = [ROOT / 'backend/shop-base-auth/src/main/java/ai/neargo/shop/auth/Perms.java',
                ROOT / 'backend/shop-base-auth/src/main/java/ai/neargo/shop/auth/BizPerms.java']

DOMAINS = {
    'D1 商户组织': 'mch_group mch_entity mch_qualification mch_category_license mch_brand '
                  'mch_brand_store_binding mch_operating_entity',
    'D2 门店': 'mch_store mch_store_setting mch_store_code mch_store_fulfillment mch_store_service_area '
              'mch_hq_release mch_hq_release_store mch_settlement_designation mch_service_area mch_service_area_cell',
    'D5 B端角色与授权': 'mch_role mch_role_point mch_grant mch_store_role mch_management_grant',
    'D9 运营端账号与权限': 'ops_staff ops_session ops_login_log sys_role sys_role_point sys_grant sys_role_member '
                       'sys_function sys_function_point sys_api_resource sys_api_resource_point sys_ops_staff',
}
TABLE_DOMAIN = {t: d for d, ts in DOMAINS.items() for t in ts.split()}
WRITE = re.compile(r'\.(insert|update|delete|save|remove|upsert|merge)', re.I)
SIDES = {'B端', '运营端'}
# 端点→表映射追不到 JdbcTemplate 与端口（品牌、集团、授权大多是这样写的），这几个控制器的端点表没解析出来时也收，标「表未解析」。
UNRESOLVED_CONTROLLERS = re.compile(
    r'^(Biz|Ops)\w*(Brand|Management|OperatingEntity|EntityController|Staff|Role|Grant|Perm|Store|Merchant|'
    r'Qualification|Category|Hq|Chain|Function|ApiResource|Iam|Platform)\w*Controller#')
# 只追到这些公共表、没追到业务表，也算「表未解析」（品牌的写入走 JdbcTemplate，映射里只剩审计）。
INFRA = {'sys_audit_log', 'sys_outbox', 'sys_idempotent', 'sys_event_consumed', 'sys_sequence', 'sys_document_number'}
UNRESOLVED_EXCLUDE = re.compile(r'stored-value|marketing|/plan|subscription|payment|channel-request|pos-pin|'
                                r'profile|recognition|files|mall|goods|order|invoice|print|StoredValue|Plan|points|/pay/|Points|'
                                r'PlatformConfig|StoreIndustry|feature-flags|rule-texts|appearance')


def norm(path):
    """路径比较用：参数段一律换成 *，去掉查询串与末尾斜杠。"""
    path = path.split('?')[0].rstrip('/')
    return re.sub(r'\$\{[^}]*\}|\{[^}]*\}|:[A-Za-z_]+', '*', path)


def n_base_tables():
    tables = set()
    for line in TABLES.read_text(encoding='utf-8').splitlines():
        f = line.split('\t')
        if len(f) >= 3 and f[2] == 'move':
            tables.add(f[0])
    return tables | set(TABLE_DOMAIN)


def mapper_tables():
    """Mapper 类名 → 它的主表。主表 = Mapper 名去掉 Mapper 后转下划线、且在它触达的表里；否则取它触达的全部表。"""
    touched = defaultdict(set)
    with MAPPER_TABLES.open(encoding='utf-8') as f:
        for r in csv.DictReader(f, delimiter='\t'):
            for m in re.split(r'[,\s]+', r['Mapper']):
                if m:
                    touched[m].add(r['表'])
    out = {}
    for m, ts in touched.items():
        snake = re.sub(r'(?<!^)(?=[A-Z])', '_', m[:-len('Mapper')] if m.endswith('Mapper') else m).lower()
        own = {t for t in ts if t == snake or t.endswith('_' + snake)}
        out[m] = own or ts
    return out


def perm_constants():
    consts = {}
    for f in PERM_CLASSES:
        if f.exists():
            src = f.read_text(encoding='utf-8')
            for name, value in re.findall(r'static final String (\w+)\s*=\s*"([^"]+)"', src):
                consts[f.stem + '.' + name] = value
                consts.setdefault(name, value)
    return consts


def controller_perms():
    """Controller#方法 → @PreAuthorize 表达式。"""
    perms = {}
    for path in (ROOT / 'backend').rglob('*Controller.java'):
        if '/target/' in str(path) or '/test/' in str(path):
            continue
        src = path.read_text(encoding='utf-8', errors='ignore')
        cls = path.stem
        class_at = src.find('class ' + cls)
        head = src[:class_at] if class_at > 0 else ''
        class_perm = PRE.findall(head)
        for m in re.finditer(r'((?:\s*@[A-Za-z]+(?:\((?:[^()]|\((?:[^()]|\([^()]*\))*\))*\))?)+)\s*public\s+[\w<>\[\], ?.]+\s+(\w+)\s*\(', src):
            ann, name = m.group(1), m.group(2)
            p = PRE.findall(ann)
            value = p[-1] if p else (class_perm[-1] + '（类）' if class_perm else '')
            perms.setdefault(f'{cls}#{name}', value)
    return perms


PRE = re.compile(r'@PreAuthorize\(((?:[^()]|\((?:[^()]|\([^()]*\))*\))*)\)')


def short_perm(expr, consts):
    """@perm.can('" + Perms.X + "') → iam:staff:update；没有码的表达式（如 @perm.merchantAccount()）原样留下。"""
    codes = [consts.get(c, c) for c in re.findall(r'\b(?:Biz)?Perms\.([A-Z_0-9]+)', expr)]
    codes += re.findall(r"'((?:biz|pay|iam|ops|sys|commerce|[a-z]+)(?::[\w\-]+)+)'", expr)
    if codes:
        return ' '.join(dict.fromkeys(codes)) + ('（类）' if expr.endswith('（类）') else '')
    return re.sub(r'\s+', ' ', expr.replace('"', ''))


def b_pages():
    """B 端：(方法, 规范化路径) → [(key, 说明, 页面…)]。"""
    src = (ROOT / 'b-app/src/api/endpoints.ts').read_text(encoding='utf-8')
    defs = re.findall(r'(\w+)\s*:\s*\{\s*method:\s*"(\w+)",\s*path:\s*"([^"]+)"[^}]*?summary:\s*"([^"]*)"', src)
    files = [p for p in (ROOT / 'b-app/src').rglob('*') if p.suffix in ('.vue', '.ts') and 'api' not in p.parts]
    texts = {p: p.read_text(encoding='utf-8', errors='ignore') for p in files}
    out = defaultdict(list)
    for key, method, path, summary in defs:
        users = sorted({str(p.relative_to(ROOT / 'b-app/src')).rsplit('.', 1)[0]
                        for p, t in texts.items() if re.search(r'\b' + key + r'\s*\(', t)})
        out[(method, norm(path))].append((key, summary, users))
    return out


def ops_routes():
    """运营端：路由 → 菜单名（nav.ts 的叶子）。"""
    src = (ROOT / 'ops-web/lib/nav.ts').read_text(encoding='utf-8')
    routes = {}
    for href, label in re.findall(r'href:\s*"([^"?#]+)[^"]*",\s*label:\s*"([^"]+)"', src):
        routes.setdefault(href.rstrip('/'), label)
    return routes


def ops_pages():
    """运营端：(方法, 规范化路径) → [(函数名, 页面路由或组件…)]。"""
    funcs = defaultdict(list)
    for f in (ROOT / 'ops-web/lib/api/https').glob('*.ts'):
        if f.name.endswith('.test.ts'):
            continue
        src = f.read_text(encoding='utf-8')
        current = None
        for line in src.splitlines():
            k = re.match(r'\s{2,4}(\w+)\s*:\s*(?:async\s*)?(?:\(|\w+\s*=>)', line)
            if k:
                current = k.group(1)
            for verb, path in re.findall(r'client\.(get|post|put|delete|patch)(?:<[^>]*>)?\(\s*[`"]([^`"]+)[`"]', line):
                if current:
                    funcs[(verb.upper(), norm(path))].append(current)
    ui = [p for d in ('app', 'components') for p in (ROOT / 'ops-web' / d).rglob('*.tsx')
          if not p.name.endswith('.test.tsx')]
    texts = {p: p.read_text(encoding='utf-8', errors='ignore') for p in ui}
    routes = ops_routes()
    out = {}
    for key, names in funcs.items():
        users = set()
        for p, t in texts.items():
            if any(re.search(r'\.' + n + r'\s*\(', t) for n in names):
                rel = p.relative_to(ROOT / 'ops-web')
                if rel.parts[0] == 'app':
                    route = '/' + '/'.join(x for x in rel.parts[1:-1] if not x.startswith('('))
                    users.add(f'{routes.get(route, "")}{route}' if routes.get(route) else route)
                else:
                    users.add('组件:' + rel.stem)
        out[key] = (names, sorted(users))
    return out


def build():
    nb = n_base_tables()
    perms = controller_perms()
    consts = perm_constants()
    owner = mapper_tables()
    bmap, omap = b_pages(), ops_pages()
    rows = []
    with ENDPOINTS.open(encoding='utf-8') as f:
        for r in csv.DictReader(f, delimiter='\t'):
            if r['端'] not in SIDES:
                continue
            touched = set(r['触达表'].replace(',', ' ').split())
            mapper_calls = ' '.join(r[k] for k in ('新 Mapper', '旧 Mapper（门店交易库）', '旧 Mapper（别库）'))
            written, read = set(), set()
            calls = [c for c in re.split(r'[,\s]+', mapper_calls) if '.' in c]
            for c in calls:
                if WRITE.search(c):
                    written |= owner.get(c.split('.')[0], set()) & touched
            written &= set(TABLE_DOMAIN)
            read = touched - written
            domain_w = {TABLE_DOMAIN[t] for t in written}
            domain_r = {TABLE_DOMAIN[t] for t in read if t in TABLE_DOMAIN}
            unresolved = (not (touched - INFRA) and UNRESOLVED_CONTROLLERS.match(r['Controller#方法'])
                          and not UNRESOLVED_EXCLUDE.search(r['路径'] + r['Controller#方法']))
            if not unresolved and not domain_w and not (domain_r and touched <= nb):
                continue
            key = (r['方法'], norm(r['路径']))
            notes = ['表未解析（JdbcTemplate 或端口），域按控制器判断'] if unresolved else []
            if r['手写 SQL']:
                notes.append('有手写 SQL，读写需人工核')
            if r['端口（未展开）']:
                notes.append('端口未展开：' + r['端口（未展开）'])
            if r['端'] == 'B端':
                hits = bmap.get(key, [])
                api_name = ' '.join(h[0] for h in hits)
                summary = '；'.join(h[1] for h in hits)
                pages = ' '.join(sorted({u for h in hits for u in h[2]}))
            else:
                names, users = omap.get(key, ([], []))
                api_name, summary, pages = ' '.join(names), '', ' '.join(users)
            rows.append([
                ' '.join(sorted(domain_w | domain_r)) or '（未解析）', r['端'], r['方法'], r['路径'], r['Controller#方法'],
                ' '.join(sorted(written)), ' '.join(sorted(t for t in read if t in nb)),
                short_perm(perms.get(r['Controller#方法'], ''), consts), api_name, summary, pages, '；'.join(notes)])
    rows.sort(key=lambda x: (x[0], x[1], x[3], x[2]))
    head = ['域', '端', '方法', '路径', 'Controller#方法', '写表（推断）', '读表（n_base）', '权限',
            '前端 API', '端点说明（B端）', '调用页面', '说明']
    lines = ['# 生成物：python3 scripts/gen-n-base-current-state.py。勿手改。',
             '\t'.join(head)] + ['\t'.join(c.replace('\t', ' ') for c in row) for row in rows]
    return '\n'.join(lines) + '\n'


def main():
    text = build()
    if '--check' in sys.argv:
        if not OUT.exists() or OUT.read_text(encoding='utf-8') != text:
            sys.exit('过期：' + str(OUT.relative_to(ROOT)) + '（跑 scripts/gen-n-base-current-state.py）')
        print('最新')
        return
    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text(text, encoding='utf-8')
    print(f'已生成 {OUT.relative_to(ROOT)}：{text.count(chr(10)) - 2} 行')


if __name__ == '__main__':
    main()
