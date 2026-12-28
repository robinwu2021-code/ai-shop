#!/usr/bin/env python3
"""实体、Mapper、JDBC 语句与正式库现场结构核对。

    python3 scripts/check-mapper-schema.py --columns 现场列.tsv --out 目录 [--mysql "docker exec -i 容器 mysql -uroot"]

现场列.tsv：库、表、列、类型、可空、默认值（<NULL> 为没有）、extra、排序规则（information_schema.columns 导出）。
1. 实体：每个持久化字段在所连库的表里有没有；表里非空、无默认、实体又没有的列（通用插入会失败）。
2. 语句：Mapper 注解与 JdbcTemplate 的 SQL 展开成静态语句，在 --mysql（只装了结构的一次性库）上逐条 PREPARE。
Mapper 连哪个库按 .81 的绑定；未登记归属的 JDBC 不判断句柄，只要有一个正式库能通过就算对。
动态 SQL 按「所有 if 都成立、choose 取第一支、foreach 一个元素」展开；展不开的单列为未判定。
"""
import argparse
import collections
import importlib.util
import re
import subprocess
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
spec = importlib.util.spec_from_file_location('legacy', ROOT / 'scripts/gen-legacy-db-usage.py')
legacy = importlib.util.module_from_spec(spec)
spec.loader.exec_module(legacy)

DBS = ['n_base', 'n_trade_full', 'n_industry', 'n_member', 'n_service', 'n_inventory_svc', 'n_secret']
HANDLE_DB = {'main': 'n_base', 'platform': 'n_base', 'common': 'n_base', 'job': 'n_base', 'trade': 'n_trade_full',
             'product': 'n_trade_full', 'industry': 'n_industry', 'memberMarketing': 'n_member', 'invoice': 'n_service',
             'notification': 'n_service', 'print': 'n_service', 'risk': 'n_service',
             'media': 'n_service', 'secret': 'n_secret'}
MARKERS = {'PlatformTableMapper': 'platform', 'PlatformSqlMapper': 'platform', 'TradeTableMapper': 'trade',
           'TradeSqlMapper': 'trade', 'ProductTableMapper': 'product', 'IndustryTableMapper': 'industry',
           'MemberMarketingTableMapper': 'memberMarketing', 'MemberMarketingSqlMapper': 'memberMarketing',
           'CommonTableMapper': 'common', 'RiskTableMapper': 'risk', 'JobTableMapper': 'job',
           'MediaTableMapper': 'media'}
# 单独注册的 Mapper 和只通过行业 Mapper 继承的查询接口。
EXPLICIT = {'ConfigRevisionMapper': 'industry', 'FoodProductionEvidenceMapper': 'industry', 'DishOwnership': 'industry'}
MODE_SWITCH = {'AuditLogMapper'}  # 旧结构映射，按 schema-mode 切换，设计库走 AuditRecordMapper
SKIP = ('backend/pay/', 'backend/inventory/')


def snake(s):
    return re.sub(r'([A-Z])', r'_\1', s).lower().lstrip('_')


def handle(pkg, names):
    for prefix, h in (('ai.neargo.secret', 'secret'), ('ai.neargo.shop.invoice.mapper', 'invoice'),
                      ('ai.neargo.shop.printing', 'print'), ('ai.neargo.shop.print.core', 'print'),
                      ('ai.neargo.shop.message.mapper', 'notification'), ('ai.neargo.shop.realtime.core.mapper', 'notification')):
        if pkg.startswith(prefix):
            return h
    return next((h for m, h in MARKERS.items() if m in names), 'trade' if pkg.startswith('ai.neargo.shop.retail.commerce') else 'main')


# ---------- Java 字符串表达式 ----------
TOKEN = re.compile(r'"""\n?(.*?)"""|"((?:[^"\\\n]|\\.)*)"|([A-Za-z_][\w.]*(?:\([^()]*\))?)|(\+)|(\s+|//[^\n]*|/\*.*?\*/)|(.)', re.S)


def unesc(s):
    return re.sub(r'\\(.)', lambda m: {'n': '\n', 't': ' ', 's': ' '}.get(m.group(1), m.group(1)), s.replace('\\\n', ''))


def expr(text, i, const, depth=0):
    """从 i 读一个字符串拼接表达式，遇到逗号、括号、分号停。返回 (文本, 结束位置, 是否全部解出)。"""
    out, ok, last = [], True, '+'
    while i < len(text):
        m = TOKEN.match(text, i)
        if m.group(1) is not None or m.group(2) is not None:
            out.append(unesc(m.group(1) if m.group(1) is not None else m.group(2)))
            last = 'v'
        elif m.group(3):
            v = const.get(m.group(3)) if '(' not in m.group(3) else None
            if v is None:
                ok = False
                out.append(' /*?*/ ')
            else:
                out.append(v)
            last = 'v'
        elif m.group(4):
            last = '+'
        elif m.group(5) is None:
            if m.group(6) in '{,);}' or last == 'v':
                break
            if m.group(6) == '(':  # (条件 ? a : b) 之类
                ok = False
                d, i = 1, m.end()
                while d and i < len(text):
                    d += {'(': 1, ')': -1}.get(text[i], 0)
                    i += 1
                last = 'v'
                continue
            break
        i = m.end()
    return ''.join(out), i, ok


# ---------- MyBatis 动态 SQL ----------
def expand(node):
    s = node.text or ''
    for c in node:
        t = c.tag
        inner = expand(c)
        if t == 'choose':
            inner = expand(next(iter(c)))
        elif t == 'where':
            inner = ' WHERE ' + re.sub(r'^\s*(and|or)\b', '', inner, flags=re.I) if inner.strip() else ''
        elif t == 'set':
            inner = ' SET ' + re.sub(r',\s*$', '', inner)
        elif t == 'foreach':
            inner = c.get('open', '') + inner + c.get('close', '')
        elif t == 'trim':
            for a, pat in (('prefixOverrides', r'^\s*(%s)'), ('suffixOverrides', r'(%s)\s*$')):
                if c.get(a):
                    inner = re.sub(pat % '|'.join(re.escape(x.strip()) for x in c.get(a).split('|')), '', inner, flags=re.I)
            inner = c.get('prefix', '') + ' ' + inner + ' ' + c.get('suffix', '')
        elif t == 'bind':
            inner = ''
        s += inner + (c.tail or '')
    return s


def static(sql):
    if '<script>' in sql:
        try:
            sql = expand(ET.fromstring(sql[sql.index('<script>'):sql.index('</script>') + 9]))
        except (ET.ParseError, ValueError):
            return None
    sql = re.sub(r'#\{[^}]*\}', '?', sql)
    sql = re.sub(r'(?<![:\w]):[a-zA-Z]\w*', '?', re.sub(r'\bIN\s*\(\s*:\w+\s*\)', 'IN (?)', sql, flags=re.I)) if ':' in sql else sql
    return None if '${' in sql or '/*?*/' in sql or '%s' in sql else re.sub(r'\s+', ' ', sql).strip().rstrip(';')


def partial_sql(raw, per_file, shared, owners):
    # 部分 SQL 常量含外部枚举，仍需展开可见表名供联查审查，但不能作为可 PREPARE 的 SQL。
    partial = collections.defaultdict(dict)
    qualified = {}
    for _ in range(4):
        for f, n, t, i in raw:
            if n.isupper() and n not in per_file[f]:
                v, _, _ = expr(t, i, collections.ChainMap(per_file[f], shared, partial[f], qualified))
                if re.search(r'\b(?:FROM|JOIN|UPDATE|INTO)\s+[a-z]+_', v, re.I):
                    if len(v) > 100_000:
                        raise ValueError(f'请检查循环引用的 SQL 常量 {f} {n}')
                    partial[f][n] = v
                    owner = Path(f).stem
                    if owners[owner] == 1:
                        qualified[f'{owner}.{n}'] = v
    return partial, qualified


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--columns', required=True)
    ap.add_argument('--out', required=True)
    ap.add_argument('--mysql')
    a = ap.parse_args()
    cols = collections.defaultdict(dict)
    for line in open(a.columns, encoding='utf-8'):
        p = line.rstrip('\n').split('\t')
        cols[p[0], p[1]][p[2]] = p[3:]
    home = collections.defaultdict(list)
    for db, t in cols:
        home[t].append(db)

    files = [f for f in subprocess.run(['git', 'ls-files', '--cached', '--others', '--exclude-standard', 'backend/*.java', 'backend-plugins/*.java'], cwd=ROOT, capture_output=True,
                                       text=True, check=True).stdout.split('\n') if '/src/main/java/' in f and not f.startswith(SKIP)]
    texts = {f: (ROOT / f).read_text(encoding='utf-8', errors='replace') for f in files if (ROOT / f).exists()}

    # 类 → (表, 父类, 字段)
    classes = {}
    for f, t in texts.items():
        for m in re.finditer(r'((?:@[\w.]+(?:\((?:[^()"]|"[^"]*"|\([^()]*\))*\))?\s*)*)(?:public |abstract |static |final )*class (\w+)(?:<[^>]*>)?(?:\s+extends\s+([\w.]+))?[^{]*\{', t):
            body = legacy.body_after(t, m.start(2))
            flat = re.sub(r'/\*.*?\*/|//[^\n]*', '', body[1:], flags=re.S)
            fields = {}
            depth0 = re.sub(r'\{(?:[^{}]|\{(?:[^{}]|\{[^{}]*\})*\})*\}', '{}', flat)
            for x in re.finditer(r'((?:@[\w.]+(?:\((?:[^()"]|"[^"]*"|\([^()]*\))*\))?\s*)*)(?:private|protected|public)\s+(?!static|class|enum|record|interface)(?:final\s+)?([\w.<>,\[\]? ]+?)\s+(\w+)\s*(?:=[^;]*)?;', depth0):
                if 'exist = false' in x.group(1) or 'exist=false' in x.group(1):
                    continue
                n = re.search(r'Table(?:Field|Id)\(\s*(?:value\s*=\s*)?"`?([^"`]+)`?"', x.group(1))
                fields[n.group(1) if n else snake(x.group(3))] = x.group(2)
            tn = re.search(r'@TableName\(\s*(?:value\s*=\s*)?"(?:\w+\.)?`?(\w+)', m.group(1))
            if m.group(2) not in classes or tn:
                classes[m.group(2)] = (tn.group(1).lower() if tn else None, (m.group(3) or '').split('.')[-1], fields, f)

    def fields_of(c, seen=()):
        if c not in classes or c in seen:
            return {}
        return {**fields_of(classes[c][1], (*seen, c)), **classes[c][2]}

    # 字符串常量
    # OWNER、PAY 等短名跨类同名。限定名只按声明类展开，绝不能从别的文件借值。
    per_file = collections.defaultdict(dict)
    shared = {}
    owners = collections.Counter(Path(f).stem for f in texts)
    raw = [(f, m.group(1), t, m.end()) for f, t in texts.items() for m in re.finditer(r'\bString (\w+)\s*=\s*', t)]
    for _ in range(4):
        for f, n, t, i in raw:
            v, _, ok = expr(t, i, collections.ChainMap(per_file[f], shared))
            if ok and v:
                per_file[f][n] = v
                owner = Path(f).stem
                if owners[owner] == 1:
                    shared[f'{owner}.{n}'] = v

    partial, qualified = partial_sql(raw, per_file, shared, owners)

    bindings = []
    problems, stmts, mappers = [], [], 0
    iface = re.compile(r'\binterface\s+(\w+)\s*(?:<[^{]*?>)?\s*(?:extends\s+([^{]+))?\{')
    fragments = []
    for f, t in texts.items():
        pkg = re.search(r'^package\s+([\w.]+);', t, re.M)
        pkg = pkg.group(1) if pkg else ''
        const = collections.ChainMap(per_file[f], shared)
        spans = []
        for m in iface.finditer(t):
            names = set(re.findall(r'\b[A-Z]\w*', m.group(2) or ''))
            body = legacy.body_after(t, m.start())
            if not names & (set(MARKERS) | {'BaseMapper'}) and not re.search(r'@(Select|Update|Insert|Delete)\b', body):
                continue
            if m.group(1) in MARKERS:
                continue
            mappers += 1
            if m.group(1) in MODE_SWITCH:
                continue
            h = EXPLICIT.get(m.group(1)) or handle(pkg, names)
            db = HANDLE_DB[h]
            spans.append((m.start(), m.start() + len(body) + 200))
            g = re.search(r'(?:BaseMapper|\w+TableMapper)\s*<\s*([\w.]+)', m.group(2) or '')
            ent = g.group(1).split('.')[-1] if g else None
            if ent in classes and classes[ent][0]:
                tb, fs = classes[ent][0], fields_of(ent)
                bindings.append((db, tb, h, m.group(1), ent, f))
                where = f'{Path(classes[ent][3]).name}'
                if (db, tb) not in cols:
                    problems.append(('表不在所连库', f, m.group(1), h, db, tb, '', '别的库有：' + ','.join(home[tb]) if home.get(tb) else '正式库都没有'))
                else:
                    have = cols[db, tb]
                    for c in fs:
                        if c not in have:
                            problems.append(('实体多列', f, m.group(1), h, db, tb, c, where))
                    for c, (ty, nul, dft, extra, *_ ) in have.items():
                        if c not in fs and nul == 'NO' and dft == '<NULL>' and 'auto_increment' not in extra and 'GENERATED' not in extra:
                            problems.append(('实体缺必填列', f, m.group(1), h, db, tb, c, f'{ty}；{where}'))
            for x in re.finditer(r'@(Select|Update|Insert|Delete)\(\s*(?:value\s*=\s*)?(\{)?', body):
                i, parts, ok = x.end(), [], True
                while True:
                    start = i
                    s, i, o = expr(body, i, const)
                    if not o:
                        s, _, _ = expr(body, start, collections.ChainMap(const, partial[f], qualified))
                    parts.append(s)
                    ok &= o
                    if x.group(2) and i < len(body) and body[i] == ',':
                        i += 1
                        continue
                    break
                name = re.search(r'\)\s*(?:@\w+(?:\([^)]*\))?\s*)*(?:default\s+)?[\w<>,.\[\]? ]+\s(\w+)\s*\(', body[i:])
                fragments.append(' '.join(parts))
                stmts.append((f, f'{m.group(1)}.{name.group(1) if name else "?"}', h, [db], static(' '.join(parts)) if ok else None))
        if re.search(r'\b(JdbcTemplate|NamedParameterJdbcTemplate|JdbcClient|JdbcOperations|Connection)\b', t):
            # 成本服务通过 transactionManager 构造 JdbcTemplate，会员库有同名异构表。
            targets = ['n_base'] if str(f).endswith('/promotion/cost/impl/BrandPromotionCostServiceImpl.java') else DBS
            if str(f).endswith('/promotion/cost/impl/BrandCostOrderFacts.java'):
                targets = ['n_trade_full']
            last = -1
            for x in re.finditer(r'"""\s*|"', t):
                if x.start() < last or any(p <= x.start() < q for p, q in spans):
                    continue
                s, e, ok = expr(t, x.start(), const)
                if not ok:
                    s, _, _ = expr(t, x.start(), collections.ChainMap(const, partial[f], qualified))
                last = max(e, x.end())
                if re.match(r'\s*(SELECT\b.*\bFROM|INSERT\s+(IGNORE\s+)?INTO|UPDATE\s+\w+.*\bSET|DELETE\s+FROM)\b', s, re.I | re.S):
                    fragments.append(s)
                    stmts.append((f, f'行{t.count(chr(10), 0, x.start()) + 1}', 'jdbc', targets, static(s) if ok else None))

    todo = [s for s in stmts if s[4]]
    result = collections.Counter({'未判定': len(stmts) - len(todo)})
    if a.mysql:
        lines, key = [], []
        for n, s in enumerate(todo):
            for db in s[3]:
                q = s[4].replace('\\', '\\\\').replace("'", "\\'")
                lines += [f"USE {db}; PREPARE s FROM '{q}';"]
                key.append((n, db))
        r = subprocess.run(a.mysql.split() + ['--force', '--default-character-set=utf8mb4'], input='\n'.join(lines + ["SELECT 'mapper_scan_finished';"]), capture_output=True, text=True)
        if r.returncode or 'mapper_scan_finished' not in r.stdout:
            raise RuntimeError('MySQL PREPARE 未完成 ' + r.stderr[-500:])
        err = {}
        for m in re.finditer(r'ERROR (\d+) \(\w+\) at line (\d+): (.*)', r.stderr):
            err[key[int(m.group(2)) - 1]] = (m.group(1), m.group(3))
        if len(err) != len(re.findall(r'^ERROR ', r.stderr, re.M)):
            raise RuntimeError('MySQL 错误无法按语句定位 ' + r.stderr[-500:])
        for n, s in enumerate(todo):
            bad = {db: err.get((n, db)) for db in s[3]}
            if not all(bad.values()):
                result['通过'] += 1
                continue
            # 选最接近的库：语法错 > 缺列 > 缺表
            rank = {'1146': 2, '1054': 1}
            db, (code, msg) = min(bad.items(), key=lambda kv: rank.get(kv[1][0], 0) if kv[1][0] != '1054' else 1)
            kind = {'1146': '语句缺表', '1054': '语句缺列', '1064': '语句展开后语法不对'}.get(code, '语句其他错误')
            result[kind] += 1
            miss = re.search(r"'([^']*)'", msg)
            tb = miss.group(1).split('.')[-1] if miss else ''
            note = msg[:160] + (f'；别的库有：{",".join(home[tb])}' if code == '1146' and home.get(tb) else '；正式库都没有' if code == '1146' else '')
            problems.append((kind, s[0], s[1], s[2], db, tb if code == '1146' else '', tb if code == '1054' else '', note + ' ｜ ' + s[4][:300]))
    out = Path(a.out)
    out.mkdir(parents=True, exist_ok=True)
    with (out / 'statements.tsv').open('w', encoding='utf-8') as stream:
        for (file, name, binding, _, sql), fragment in zip(stmts, fragments, strict=True):
            print(file, name, binding, '静态' if sql else '动态', ' '.join((sql or '').split()),
                  ' '.join(fragment.split()), sep='\t', file=stream)
    if a.mysql:
        with (out / 'prepared.tsv').open('w', encoding='utf-8') as stream:
            for n, (file, name, binding, dbs, _) in enumerate(todo):
                for db in dbs:
                    if (n, db) not in err:
                        print(file, name, binding, db, sep='\t', file=stream)
    with (out / 'bindings.tsv').open('w', encoding='utf-8') as stream:
        for row in sorted(bindings):
            print(*row, sep='\t', file=stream)
    problems.sort()
    (out / 'problems.tsv').write_text('\n'.join('\t'.join(x.replace('\t', ' ') for x in p) for p in [('问题', '文件', '位置', '句柄', '库', '表', '列', '说明')] + problems) + '\n', encoding='utf-8')
    print(f'Mapper {mappers} 个，语句 {len(stmts)} 条：', dict(result))
    print('问题：', dict(collections.Counter(p[0] for p in problems)))


if __name__ == '__main__':
    sys.exit(main())
