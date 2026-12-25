#!/usr/bin/env python3
"""从 near-pay 的代码生成它对商城开放的内部接口清单，给 NearPayInternalApiContractTest 比对。

用法：python3 scripts/gen-near-pay-internal-api.py <near-pay 仓库目录> [提交或分支，缺省 HEAD]

只读 near-pay 已提交的代码（git），不连它的服务。只收 /internal/ 开头的端点。每行「方法 路径」，
路径变量一律写成 {}；行尾标 RETIRED 的是路径还在、但一律回「已下线」的，等于没有。
"""
import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
OUT = ROOT / 'backend/shop-app/src/test/resources/contract/near-pay-internal-api.txt'
MAPPING = re.compile(r'@(?:[\w.]+\.)?(Request|Get|Post|Put|Delete|Patch)Mapping\s*(?:\(((?:[^()"]|"[^"]*")*)\))?')
CONST = re.compile(r'\bString\s+([A-Z][A-Z0-9_]*)\s*=\s*([^;]+);')


def git(repo, *args):
    return subprocess.run(['git', '-C', repo, *args], capture_output=True, text=True, check=True).stdout


def read_all(repo, ref):
    names = [f for f in git(repo, 'ls-tree', '-r', '--name-only', ref, 'backend').splitlines()
             if f.endswith('.java') and '/src/main/' in f]
    cat = subprocess.Popen(['git', '-C', repo, 'cat-file', '--batch'], stdin=subprocess.PIPE, stdout=subprocess.PIPE)
    out = {}
    for name in names:
        cat.stdin.write(f'{ref}:{name}\n'.encode())
        cat.stdin.flush()
        size = int(cat.stdout.readline().split()[2])
        out[name] = cat.stdout.read(size).decode()
        cat.stdout.read(1)
    return out


def constants(sources):
    return {(Path(name).stem, m[1]): m[2] for name, text in sources.items() for m in CONST.finditer(text)}


def evaluate(expr, cls, known, depth=0):
    out = ''
    for part in re.split(r'\s*\+\s*', expr.strip()):
        if re.fullmatch(r'"[^"]*"', part):
            out += part[1:-1]
            continue
        names = part.split('.')
        owner = names[-2] if len(names) > 1 else cls
        raw = known.get((owner, names[-1]))
        value = None if raw is None or depth > 8 else evaluate(raw, owner, known, depth + 1)
        if value is None:
            return None
        out += value
    return out


def paths(args):
    """注解参数里的路径表达式；没写路径的就是空路径"""
    args = (args or '').strip()
    named = re.search(r'(?:value|path)\s*=\s*(\{(?:[^{}"]|"[^"]*")*\}|(?:[^,"]|"[^"]*")+)', args)
    if named:
        args = named[1].strip()
    elif re.match(r'(consumes|produces|params|headers|method)\s*=', args):
        args = ''
    else:
        args = re.split(r',\s*(?:consumes|produces|params|headers|method)\s*=', args)[0]
    if args.startswith('{'):
        args = args[1:-1]
    return [p.strip() for p in args.split(',') if p.strip()] or ['""']


def gate(sources):
    """最外层直接回 410 的旧入口（LegacyPaymentEntryGate）"""
    text = next((t for n, t in sources.items() if n.endswith('/LegacyPaymentEntryGate.java')), '')
    block = re.search(r'RETIRED\s*=\s*List\.of\((.*?)\);', text, re.S)
    globs = re.findall(r'"([^"]+)"', block[1]) if block else []
    return [re.compile(re.escape(g).replace(r'/\*\*', '(?:/.*)?').replace(r'\*', '[^/]+')) for g in globs]


def main():
    repo, ref = sys.argv[1], sys.argv[2] if len(sys.argv) > 2 else 'HEAD'
    commit = git(repo, 'rev-parse', '--short=10', ref).strip()
    day = git(repo, 'log', '-1', '--format=%cs', ref).strip()
    sources = read_all(repo, ref)
    # near-pay 也引用本仓库 shop-base 里的路径常量
    own = {str(p): p.read_text() for p in (ROOT / 'backend/shop-base/src/main/java').rglob('*InternalApi.java')}
    known = {**constants(own), **constants(sources)}
    blocked = gate(sources)
    found, unread = {}, []
    for name, text in sources.items():
        if not re.search(r'@(Rest)?Controller\b', text):
            continue
        cls = Path(name).stem
        start = re.search(r'\bclass\s+' + cls + r'\b', text).start()
        bases = [''] + [evaluate(p, cls, known) for m in MAPPING.finditer(text[:start]) for p in paths(m[2])]
        bases = bases[1:] or bases
        marks = list(MAPPING.finditer(text, start))
        for i, m in enumerate(marks):
            body = text[m.end():marks[i + 1].start() if i + 1 < len(marks) else len(text)]
            for expr in paths(m[2]):
                tail = evaluate(expr, cls, known)
                if tail is None or None in bases:
                    unread.append(f'{cls} {m[0]}')
                    continue
                for base in bases:
                    path = re.sub(r'\{[^}]*\}', '{}', base + tail)
                    if path.startswith('/internal/'):
                        dead = 'retired()' in body or any(g.fullmatch(path) for g in blocked)
                        found[f'{m[1].upper()} {path}'] = dead
    if unread:
        sys.exit('这些端点的路径读不出来，先补脚本：\n' + '\n'.join(unread))
    lines = [f'# near-pay 对商城开放的内部接口，由 scripts/gen-near-pay-internal-api.py 生成，不要手改',
             f'# near-pay {commit}（{day}）']
    lines += sorted(k + (' RETIRED' if dead else '') for k, dead in found.items())
    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text('\n'.join(lines) + '\n')
    print(f'{OUT.relative_to(ROOT)}：near-pay {commit}，{len(found)} 条，其中已下线 {sum(found.values())} 条')


if __name__ == '__main__':
    main()
