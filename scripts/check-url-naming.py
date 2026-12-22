#!/usr/bin/env python3
"""URL 命名四条规则的闸门（2026-12-22 用户定；规范 java.md §4.1）：新写的固定 URL 违反任何一条就不准推。

    python3 scripts/check-url-naming.py --check     # 校验（pre-push 跑）
    python3 scripts/check-url-naming.py --shrink    # 改掉旧地址之后，把基线里已经不违反的行删掉
    python3 scripts/check-url-naming.py --selftest  # 四条规则各拿一个对的、一个错的例子自测
    python3 scripts/check-url-naming.py --explain 'POST /biz/stores/toggle'   # 这个地址违反哪几条

    ① 一个资源只用一个前缀，段名一律单数
    ② 动作词一套：list、get、create、update、delete、cancel；别的动作先登记
    ③ 作用域不当路径层级：/biz/store 这类前缀下只放它自己的东西，/biz/payment、/biz/management 不准再加
    ④ 路径最多 5 段

查什么：控制器里不带 {…} 的端点（类上的 @RequestMapping 与方法上的拼起来），加上映射表
biz-noid-aliases.tsv 给出的固定 URL。只管自家前缀 /biz、/mp、/ops、/common、/public，外部契约不管。
带 {…} 的旧路径归 check-no-id-paths.py 管，这里不看。

基线 known-url-naming.txt：立闸时已有的违反，一行是「规则 + 方法 + 地址」，四条规则各管各的，**只准变短**：
新增一行会红；基线里留着已经不违反的行也会红（不删的话，那个地址以后再写回来就免检了）。
词表、例外、作用域前缀名单都在 scripts/url_naming.py，改规则只改那一个文件。
"""
import importlib.util
import os
import re
import sys
from pathlib import Path

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from url_naming import ACTIONS, MAX_SEGMENTS, SCOPE_PREFIXES, STANDARD, SYNONYMS, in_scope, is_plural, segments, singular, violations  # noqa: E402

ROOT = Path(__file__).resolve().parent.parent
BASELINE = ROOT / 'known-url-naming.txt'
ALIASES = ROOT / 'backend/shop-gateway/src/main/resources/gateway/biz-noid-aliases.tsv'
PARSER = ROOT / 'backend/scripts/trade-dev-inventory.py'
RULES = '①②③④'
HEADER = '''# URL 命名四条规则的存量违反（规范：.claude/skills/ai-shop-dev-standards/references/java.md §4.1）。
# 一行 = 规则 + 方法 + 固定 URL。只准变短：python3 scripts/check-url-naming.py --shrink
# 不要手工往里加行。新接口照规范起名；确实是规则没覆盖的新动作，改 scripts/url_naming.py 的词表。
'''


def controller_endpoints():
    """控制器里的端点：{(方法, 完整路径): 文件}。解析借用交易开发清单的那一套（常量拼接、类级前缀都认）。"""
    spec = importlib.util.spec_from_file_location('trade_dev_inventory', PARSER)
    tdi = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(tdi)
    types, consts = tdi.parse()
    out = {}
    for t in types.values():
        if not ({'RestController', 'Controller'} & t.anns):
            continue
        text = tdi.strip_comments((ROOT / t.file).read_text(encoding='utf-8', errors='replace'))
        cm = re.search(r'@RequestMapping\s*\(([^)]*)\)\s*(?:@\w+(?:\([^)]*\))?\s*)*(?:public\s+)?(?:final\s+)?class\s+'
                       + re.escape(t.simple) + r'\b', text)
        cls_paths = tdi.mapping_paths(cm.group(1), t.simple, consts) if cm else ['']
        for mm in tdi.MAPPING.finditer(t.body):
            if mm.group(1) == 'Request':
                rm = re.search(r'RequestMethod\.(\w+)', mm.group(2) or '')
                verb = rm.group(1) if rm else 'ANY'
            else:
                verb = mm.group(1).upper()
            for cp in cls_paths:
                for mp in tdi.mapping_paths(mm.group(2), t.simple, consts):
                    path = ('/' + cp.strip('/') + '/' + mp.strip('/')).replace('//', '/').rstrip('/') or '/'
                    out.setdefault((verb, path), t.file)
    return out


def alias_endpoints():
    """映射表给出的固定 URL：{(方法, 固定 URL): 'biz-noid-aliases.tsv'}。"""
    out = {}
    for line in ALIASES.read_text(encoding='utf-8').splitlines():
        if not line.strip() or line.startswith('#'):
            continue
        cols = line.split('\t')
        if len(cols) >= 2 and cols[1].startswith('/'):
            out.setdefault((cols[0].strip().upper(), cols[1].strip()), ALIASES.name)
    return out


def scan():
    """{(规则, 方法, 地址): 出处}，只含违反的。"""
    found = {}
    eps = alias_endpoints()
    for k, v in controller_endpoints().items():
        eps.setdefault(k, v)
    total = 0
    for (verb, path), src in eps.items():
        if not in_scope(path):
            continue
        total += 1
        # PUT、PATCH、DELETE、不限方法的，按写操作判 ②
        for rule in violations('GET' if verb == 'GET' else 'POST', path):
            found[(rule, verb, path)] = src
    return found, total


def baseline():
    if not BASELINE.exists():
        return set()
    out = set()
    for line in BASELINE.read_text(encoding='utf-8').splitlines():
        if line.strip() and not line.startswith('#'):
            parts = line.split()
            if len(parts) == 3:
                out.add(tuple(parts))
    return out


def write_baseline(keys):
    BASELINE.write_text(HEADER + ''.join(f'{r} {m} {p}\n' for r, m, p in sorted(keys)), encoding='utf-8')


def why(rule, verb, path):
    """这一条为什么红、该怎么写。"""
    segs = segments(path)
    last = segs[-1]
    if rule == '①':
        bad = [s for s in segs[1:] if '/' not in s and is_plural(s)]
        return '段名用单数：' + '、'.join(f'{s} → {singular(s)}' for s in bad)
    if rule == '②':
        if last in SYNONYMS:
            return f'「{last}」是同义词，统一写 {SYNONYMS[last]}'
        if len(segs) < 3:
            return '至少三段：/<端>/<资源>/<动作或视图>'
        return (f'写操作的最后一段要是动作词，「{last}」不是。标准词：{"、".join(STANDARD)}；'
                '别的动作先查 scripts/url_naming.py 的 VERBS 有没有同义的，没有再登记')
    if rule == '③':
        prefix = next(p for p in SCOPE_PREFIXES if path == p or path.startswith(p + '/'))
        if not SCOPE_PREFIXES[prefix]:
            return f'{prefix} 整个退役，不准再往下加；按业务挂到自己的前缀（拆分表见 docs/technical/零售-接口改名对照.md §3）'
        return f'{prefix} 下只放它自己的东西；这个业务挂到自己的前缀（拆分表见 docs/technical/零售-接口改名对照.md §3）'
    return f'{len(segs)} 段，最多 {MAX_SEGMENTS} 段：相邻的资源段用连字符并成一段，动作词不丢'


SELFTEST = [
    # (方法, 地址, 应该违反的规则)
    ('GET', '/biz/coupon/list', ''),
    ('GET', '/biz/coupon-batches/list', '①'),
    ('POST', '/biz/store-order/refund/create', ''),
    ('POST', '/biz/store-orders/refund/create', '①'),
    ('POST', '/biz/coupon/cancel', ''),
    ('POST', '/biz/coupon/void', '②'),
    ('POST', '/biz/coupon/toggle', '②'),
    ('POST', '/biz/coupon', '②'),
    ('GET', '/biz/coupon/detail', '②'),
    ('POST', '/biz/coupon/status/update', ''),
    ('POST', '/biz/after-sale/approve', ''),
    ('GET', '/biz/store/setting', ''),
    ('POST', '/biz/store/member/create', '③'),
    ('GET', '/biz/payment/link/list', '③'),
    ('POST', '/biz/auth/pos-pin-recovery/verify', ''),
    ('POST', '/biz/auth/pos-pin/recovery/challenge/verify', '④'),
    ('POST', '/biz/x/food/menu/item/update', ''),
    ('POST', '/biz/pay/v2/onboarding/draft/submit', ''),
    ('GET', '/biz/store/mall/offline/order/claims', '①③④'),
    ('POST', '/open/v1/orders', ''),
    ('POST', '/pay/callback/newebpay/notifies', ''),
]


SPEC = ('.claude/skills/ai-shop-dev-standards/references/java.md', 'docs/technical/TDD-接口路径不带参数-全量.md')
SPEC_BLOCK = re.compile(r'<!-- url-naming:begin.*?<!-- url-naming:end -->', re.S)


def spec_in_sync():
    """规范写在两处，必须逐字相同。"""
    blocks = [SPEC_BLOCK.search((ROOT / f).read_text(encoding='utf-8')) for f in SPEC]
    if not all(blocks):
        print('  ✗ 规范里找不到 url-naming:begin … end 这一段：' + '、'.join(f for f, b in zip(SPEC, blocks) if not b))
        return False
    if blocks[0].group(0) != blocks[1].group(0):
        print(f'  ✗ 规范两处不一致：{SPEC[0]} 与 {SPEC[1]} 的 url-naming 段要逐字相同')
        return False
    return True


def selftest():
    bad = 0
    for verb, path, want in SELFTEST:
        got = ''.join(violations(verb, path))
        if got != want:
            bad += 1
            print(f'  ✗ {verb} {path}：应该是「{want}」，判成「{got}」')
    hit = {r for _, _, want in SELFTEST for r in want}
    for r in RULES:
        if r not in hit:
            bad += 1
            print(f'  ✗ 规则 {r} 没有反例')
    print('✗ 自测不过' if bad else f'✓ 自测 {len(SELFTEST)} 例，四条规则各有正反例')
    return 1 if bad else 0


def main():
    mode = sys.argv[1] if len(sys.argv) > 1 else '--check'
    if mode == '--selftest':
        return selftest()
    if mode == '--explain':
        verb, _, path = sys.argv[2].partition(' ')
        got = violations('GET' if verb.upper() == 'GET' else 'POST', path)
        if not in_scope(path):
            print('不在约束范围内（外部契约、带 {…}，或不是自家前缀）')
        for r in got:
            print(f'{r} {why(r, verb, path)}')
        if in_scope(path) and not got:
            print('✓ 合规')
        return 1 if got else 0
    found, total = scan()
    known = baseline()
    if mode == '--init':
        if BASELINE.exists():
            print('基线已经有了。它只准变短：用 --shrink；不要重录')
            return 1
        write_baseline(found)
        print(f'基线写入 {len(found)} 行')
        return 0
    if mode == '--shrink':
        keep = known & set(found)
        write_baseline(keep)
        print(f'基线 {len(known)} → {len(keep)} 行')
        return 0
    if selftest() or not spec_in_sync():
        return 1
    added = sorted(k for k in found if k not in known)
    gone = sorted(k for k in known if k not in found)
    count = {r: sum(1 for k in found if k[0] == r) for r in RULES}
    if added or gone:
        print('URL 命名四条规则：')
        for r, verb, path in added:
            print(f'  NEW  {r} {verb} {path}    ← {found[(r, verb, path)]}')
            print(f'       {why(r, verb, path)}')
        for r, verb, path in gone:
            print(f'  GONE {r} {verb} {path}    ← 已经不违反，跑 --shrink 从基线删掉')
        print('✗ 与基线不符（规范：.claude/skills/ai-shop-dev-standards/references/java.md §4.1）')
        return 1
    print(f'✓ 固定 URL {total} 个；存量违反都在基线里（只准变短）：'
          + '、'.join(f'{r} {count[r]}' for r in RULES))
    return 0


if __name__ == '__main__':
    sys.exit(main())
