#!/usr/bin/env python3
"""零售商户端 957 个接口的改名对照：现固定 URL → 按四条命名规则算出的目标固定 URL。

    python3 scripts/gen-retail-url-rename.py            # 重新生成 TSV
    python3 scripts/gen-retail-url-rename.py --check    # 校验 TSV 是最新的、目标不撞名、目标自己合规
    python3 scripts/gen-retail-url-rename.py --stats    # 只打印统计

输入  docs/technical/零售-接口评审明细.tsv（评审时的 957 行，不改它）
输出  docs/technical/零售-接口改名对照.tsv
规则  scripts/url_naming.py（四条规则的词表与判定），本文件只放「零售这 957 个怎么改」的决定：
      PREFIX（前缀拆分表）、TAIL（尾段怎么换）、OVERRIDE（逐条定的）。

算法（每一行）：
  1. 外部契约原样不动。
  2. OVERRIDE 里逐条定过的，用它。
  3. 否则：按 PREFIX 换前缀（最长匹配）→ 每段取单数 → 按方法和处理方法名定最后的动作词。
  4. 现固定 URL 相同的行（新旧处理方法并存）目标相同；目标不同的两个接口不准撞名。
"""
import csv
import collections
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from url_naming import ACTIONS, MAX_SEGMENTS, SYNONYMS, in_scope, is_plural, segments, singular, violations  # noqa: E402

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), '..'))
SRC = os.path.join(ROOT, 'docs/technical/零售-接口评审明细.tsv')
OUT = os.path.join(ROOT, 'docs/technical/零售-接口改名对照.tsv')
PAIRS = os.path.join(ROOT, 'backend/shop-app/src/test/resources/retail-method-pairs.tsv')

from retail_url_rename_rules import GOVERNANCE_FEATURE, GOVERNANCE_FROM, GOVERNANCE_TO, LIST_HANDLERS, MERGE, NOUN_VERB, OVERRIDE, PREFIX, REMOVED, SINGLETON_PLURAL  # noqa: E402


def remap_prefix(path):
    best = None
    for old in PREFIX:
        if (path == old or path.startswith(old + '/')) and (best is None or len(old) > len(best)):
            best = old
    if best is None:
        return path, None
    return PREFIX[best][0] + path[len(best):], best


def handler_kind(name):
    """从处理方法名猜动作：create / update / delete / cancel / list / get / None。"""
    n = name.lower().replace('legacy', '').replace('bypath', '').replace('bybody', '')
    for kind, heads in (
        ('create', ('create', 'add', 'new')),
        ('update', ('save', 'set', 'update', 'edit', 'change', 'patch', 'replace', 'fill', 'configure', 'remember')),
        ('delete', ('delete', 'remove', 'drop', 'unbind')),
        ('cancel', ('cancel', 'void')),
    ):
        if n.startswith(heads):
            return kind
    return None


def derive(method, url, handlers, by_id):
    """返回 (目标方法, 目标 URL, 备注)。备注非空表示自动推不出，要逐条定。
    handlers：落在这个固定 URL 上的处理方法名（新旧并存时有两个）；by_id：旧路径以 {编号} 结尾。"""
    path, _ = remap_prefix(url)
    segs = [s for s in path.split('/') if s]
    note = ''
    last = segs[-1]
    body = segs[:-1]
    names = {h.replace('legacy', '').replace('Legacy', '') for h in handlers}
    names |= {n[:1].lower() + n[1:] for n in names}
    tgt_method = 'GET' if method == 'GET' else 'POST'

    if method in ('PUT', 'PATCH'):
        tail = [SYNONYMS[last]] if last in ('disabled', 'enabled', 'active') else (
            ['status', 'update'] if last == 'status' else [singular(last), 'update'])
        if last in ('disabled', 'enabled', 'active'):
            tail = ['status', 'update']
    elif method == 'DELETE':
        tail = [singular(last), 'delete']
    elif method == 'GET':
        if last in ('list', 'get'):
            tail = [last]
        elif last in SYNONYMS:
            tail = [SYNONYMS[last]]
        elif last in SINGLETON_PLURAL:
            tail = [singular(last)] + (['get'] if len(segs) < 3 else [])
        elif is_plural(last) or names & LIST_HANDLERS:
            tail = [singular(last), 'list']
        elif by_id or 'detail' in names or len(segs) < 3:
            tail = [last, 'get']
        else:
            tail = [last]
    else:  # POST
        kind = next((k for k in map(handler_kind, sorted(names)) if k), None)
        if last in SYNONYMS:
            tail = SYNONYMS[last].split('/')
        elif last in ACTIONS:
            tail = [last]
        elif last == 'status':
            tail = ['status', 'update']
        elif last in NOUN_VERB:
            tail = NOUN_VERB[last].split('/')
        elif is_plural(last):
            tail = [singular(last), kind or 'create']
            if not kind:
                note = 'auto-create'
        elif kind:
            tail = [last, kind]
        else:
            tail = [last, '?']
            note = 'verb?'
    segs = [singular(s) for s in body] + tail
    # 动作词前面紧挨着同名段时去重（…/update/update）
    out = []
    for s in segs:
        if out and out[-1] == s and s in ACTIONS:
            continue
        out.append(s)
    return tgt_method, '/' + '/'.join(out), note


def load():
    rows = list(csv.DictReader(open(SRC, encoding='utf-8'), delimiter='\t'))
    return [r for r in rows if (r['固定URL方法'], r['固定URL']) not in REMOVED]


def load_pairs():
    """方法合规留下的新旧写法对照：[(旧方法, 旧地址), (新方法, 新地址)]。一对是同一个接口，目标必须相同。"""
    out = []
    for line in open(PAIRS, encoding='utf-8'):
        if not line.strip() or line.startswith('#'):
            continue
        c = line.rstrip('\n').split('\t')
        out.append(((c[0], c[1].split('?')[0]), (c[2], c[3])))
    return out


def same_interface(keys, pairs):
    """这几个现固定 URL 是不是靠新旧写法对照连成一个接口。"""
    keys = set(keys)
    group = {next(iter(keys))}
    grew = True
    while grew:
        grew = False
        for a, b in pairs:
            if (a in group) != (b in group) and a in keys and b in keys:
                group |= {a, b}
                grew = True
    return group == keys


def build():
    rows = load()
    # 现固定 URL 相同的行是同一个接口（新旧处理方法并存），一起推
    groups = collections.defaultdict(list)
    for r in rows:
        groups[(r['固定URL方法'], r['固定URL'])].append(r)
    out, notes = [], []
    for r in rows:
        method, url = r['固定URL方法'], r['固定URL']
        ctrl, _, handler = r['Controller#方法'].partition('#')
        key = (method, url)
        note = ''
        if not in_scope(url):
            tm, tu = method, url
        elif (method, url, ctrl) in OVERRIDE:
            tm, tu = OVERRIDE[(method, url, ctrl)].split(' ')
        elif key in OVERRIDE:
            tm, tu = OVERRIDE[key].split(' ')
        else:
            same = [g for g in groups[key] if (method, url, g['Controller#方法'].split('#')[0]) not in OVERRIDE]
            tm, tu, note = derive(method, url, {g['Controller#方法'].split('#')[1] for g in same},
                                  any(g['现路径'].rstrip('/').endswith('}') for g in same))
        if r['功能'] == GOVERNANCE_FEATURE and tu.startswith(GOVERNANCE_FROM):
            tu = GOVERNANCE_TO + tu[len(GOVERNANCE_FROM):]
        out.append((r, tm, tu))
        if note == 'verb?':
            notes.append((note, method, url, handler, tu))
    return out, notes


RULE_NAMES = '①②③④'


def render(built):
    head = ['功能', '现方法', '现路径', '现固定URL方法', '现固定URL', '目标方法', '目标固定URL', '违反', '要改',
            'Controller#方法', 'Pocket在调']
    lines = ['\t'.join(head)]
    for r, tm, tu in built:
        method, url = r['固定URL方法'], r['固定URL']
        bad = violations('POST' if method != 'GET' else 'GET', url)
        if method not in ('GET', 'POST'):
            bad = ['方法'] + bad
        changed = (tm, tu) != (method, url)
        lines.append('\t'.join([r['功能'], r['方法'], r['现路径'], method, url, tm, tu, ''.join(bad),
                                '是' if changed else '', r['Controller#方法'], r['Pocket在调']]))
    return '\n'.join(lines) + '\n'


def stats(built):
    c = collections.Counter()
    by_target = collections.defaultdict(set)
    self_bad = []
    for r, tm, tu in built:
        method, url = r['固定URL方法'], r['固定URL']
        bad = violations('POST' if method != 'GET' else 'GET', url)
        for b in bad:
            c[b] += 1
        if method not in ('GET', 'POST'):
            c['方法'] += 1
        if (tm, tu) == (method, url):
            c['不用改'] += 1
        else:
            c['要改'] += 1
            if r['Pocket在调']:
                c['要改且Pocket在调'] += 1
        if not in_scope(url):
            c['外部契约'] += 1
        # 现固定 URL 相同（新旧处理方法并存）算同一个接口；MERGE 里登记过的是有意合并
        by_target[(tm, tu)].add((method, url))
        if in_scope(tu) and violations(tm, tu):
            self_bad.append((tm, tu, violations(tm, tu)))
    pairs = load_pairs()
    clashes = {k: v for k, v in by_target.items()
               if len(v) > 1 and f'{k[0]} {k[1]}' not in MERGE and not same_interface(v, pairs)}
    # 一对新旧写法的目标必须相同（新模型靠查询串分流的那几对，旧地址上还挂着旧模型，另算）
    target_of = collections.defaultdict(set)
    for r, tm, tu in built:
        target_of[(r['固定URL方法'], r['固定URL'])].add((tm, tu))
    for a, b in pairs:
        if a in target_of and b in target_of and not (target_of[a] & target_of[b]):
            clashes[('新旧写法目标不同', f'{a} / {b}')] = target_of[a] | target_of[b]
    c['新旧写法成对'] = sum(1 for a, b in pairs if a in target_of and b in target_of)
    return c, clashes, self_bad, len(by_target)


def main():
    mode = sys.argv[1] if len(sys.argv) > 1 else ''
    built, notes = build()
    c, clashes, self_bad, uniq = stats(built)
    text = render(built)
    if mode == '--draft':
        seen = set()
        for r, tm, tu in built:
            k = (r['固定URL方法'], r['固定URL'], tm, tu)
            if k in seen:
                continue
            seen.add(k)
            flag = '' if (tm, tu) != (r['固定URL方法'], r['固定URL']) else '='
            print(f"{r['功能'][:5]}\t{r['固定URL方法'][:3]} {r['固定URL']}\t→ {tm[:3]} {tu}\t{flag}\t{r['Controller#方法'].replace('Controller', '').replace('Biz', '')}")
        return 0
    print(f'接口 {len(built)}，目标固定 URL {uniq} 个')
    print('违反：' + '、'.join(f'{k} {c[k]}' for k in ('①', '②', '③', '④', '方法')))
    print(f"要改 {c['要改']}（其中 Pocket 在调 {c['要改且Pocket在调']}），不用改 {c['不用改']}（含外部契约 {c['外部契约']}）")
    print(f'撞名 {len(clashes)}，目标自身不合规 {len(self_bad)}，自动推不出 {len(notes)}')
    for k, v in sorted(clashes.items()):
        print('  撞名', k, sorted(v))
    for x in self_bad:
        print('  不合规', x)
    for n in notes:
        print('  待定', n)
    if mode == '--stats':
        return 0
    if mode == '--check':
        cur = open(OUT, encoding='utf-8').read() if os.path.exists(OUT) else ''
        ok = cur == text and not clashes and not self_bad and not notes
        print('✓ 对照清单是最新的' if ok else '✗ 对照清单过期或有问题：python3 scripts/gen-retail-url-rename.py')
        return 0 if ok else 1
    open(OUT, 'w', encoding='utf-8').write(text)
    print(f'写入 {os.path.relpath(OUT, ROOT)}')
    return 1 if (clashes or self_bad or notes) else 0


if __name__ == '__main__':
    sys.exit(main())
