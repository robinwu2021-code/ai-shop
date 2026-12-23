#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""全量 API 清单：按业务模块分组、路径不放编号、对齐 pocket 页面。

输入
  docs/technical/交易开发清单/60-API到数据库/endpoints.tsv   全部端点（gen-api-db-map.py 生成）
  docs/technical/design/数据库设计/n_base/07-API清单.tsv      四个基础域已定的新路径（以它为准）
  ../pocket/android/app/src/debug/assets/api-catalog.json      pocket 的接口 ↔ 页面（pocket 仓库生成）

输出 docs/technical/API清单/
  README.md                规则、各模块条数、撞名、pocket 对齐摘要
  endpoints.tsv            每个端点一行：模块、端、方法、现路径、新路径、编号参数、pocket 页面……
  模块/<模块>.md           按模块看
  pocket页面.tsv           pocket 每个页面调用的接口 → 后端现路径 / 新路径 / 缺口

路径规则（09-API设计 §0.6，2026-12-22 用户定）：
  1. 路径里不出现 {编号}：查询用 GET + 查询串，写操作用 POST + JSON body（PUT → …/update，DELETE → …/delete）；
  2. 编号前的集合名改单数（/ops/merchants/{merchantNo}/status → POST /ops/merchant/status）；
  3. 去掉 /biz/management 前缀；
  4. 外部契约（回调、开放接口、收银终端、设备、库存系统 API、内部接口、短链）不改。

用法：python3 backend/scripts/gen-api-catalog.py [--check]
"""
import collections
import json
import os
import re
import sys

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), '..', '..'))
SRC = os.path.join(ROOT, 'docs/technical/交易开发清单/60-API到数据库/endpoints.tsv')
NBASE = os.path.join(ROOT, 'docs/technical/design/数据库设计/n_base/07-API清单.tsv')
# 在工作树里跑时用 POCKET_DIR 指到 pocket 仓库
POCKET = os.path.abspath(os.path.join(os.environ.get('POCKET_DIR', os.path.join(ROOT, '..', 'pocket')), 'android/app/src/debug/assets/api-catalog.json'))
OUT = os.path.join(ROOT, 'docs/technical/API清单')
# 已上线的新路径：网关别名表（TDD-pocket接口路径对齐），每行「方法 新路径 现有端点模板」
ALIASES = os.path.join(ROOT, 'backend/shop-gateway/src/main/resources/gateway/biz-noid-aliases.tsv')
# 餐饮商家端：旧地址 → 正式地址的对照表（人工定的，NoIdPathAliasFilterTest 与代码对账）；查询也用 POST，以它为准
FOOD = os.path.join(ROOT, 'docs/technical/餐饮-接口网址对照.md')
# 旧路径方法（legacyXxx、xxxByPath）↔ 同控制器正式方法的无编号新路径（「已上线」开头，pocket页面.tsv 才会标「是·后端已上线」）
PAIRED = '已上线（新路径处理器）'

# 自家前端用的前缀才改路径；其余是外部契约
OWN_PREFIXES = ('/biz/', '/ops/', '/mp/', '/common/')

# 不可数 / 本身就是单数的集合名
UNCOUNTABLE = {'goods', 'staff', 'personnel', 'inventory', 'media', 'news', 'stock', 'info', 'data',
               'settings', 'series', 'feedback', 'fulfillment', 'points', 'stored-value', 'pricing', 'status'}

# (正则, 模块)：从上往下第一个命中为准；对整条路径匹配
MODULES = [
    # 行业插件（backend-plugins）按行业归，pocket 的页面也按行业分组
    (r'/x/food/|/internal/food/|/fnb/|dish', '餐饮'),
    (r'/x/beauty/|/internal/beauty/', '美业'),
    (r'/x/commerce/|channel-source|channel-order|/internal/\w+/commerce|/(internal|callback)/commerce/|external-certificate', '渠道对接'),
    (r'/x/retail/|/internal/retail/', '零售'),
    (r'/(auth|captcha|test-identities|test-phones)(/|$)|^/biz/(management/)?context(/|$)|/identities', '登录与身分'),
    (r'stored-value', '储值'),
    (r'entitlement|card-product', '权益与卡'),
    (r'/points(/|$)', '积分'),
    (r'invoice', '发票'),
    (r'settle|payable|payout|/finance|/debts|split-record|refund-split|settlement', '结算与财务'),
    (r'after-sale|refund', '售后退款'),
    (r'/(pay|payment|payments|deposit|checkout)(/|$)|order-payment|payment-result|pay-ops|terminal/pay|open/pay|/pay/callback', '收款支付'),
    (r'fulfillment|pickup|delivery|express|logistics|shipment|freight', '履约与物流'),
    (r'order|/quote|/cart|/period', '订单'),
    (r'appointment|schedule|/persons|personnel|admission|resource-booking|/biz/resources|service-execution|guest-registration', '预约与排班'),
    (r'inventory|stock|/open/v1/items', '库存'),
    (r'spec|categor|pickable-props|business-types|industr|spu-std|sku-identity', '规格与类目'),
    (r'/(goods|skus|product|products|store-sales-catalog)(/|$)|pricing|platform-mall|biz-mall', '商品'),
    (r'activit|campaign|coupon|marketing|promotion|group-buy|group-request|/groups?(/|$)|/demands|fission|attribution|/topics|/favorite|/track|^/(confirm|query|release|reserve)$', '营销活动'),
    (r'member|/customers|/mp/user|my-memberships|/my-coupons', '会员'),
    (r'print', '打印与设备'),
    (r'message|notify|msg-template|push|inapp|/stream', '消息通知'),
    (r'/review|ticket|question|/help|/faqs|feedback', '评价与客服'),
    (r'content|/media|material|upload|rule-text|appearance|banned-word', '内容与媒体'),
    (r'chain|brand', '连锁与品牌'),
    (r'merchant-plan|plan-def|industry-plan|/plans?(/|$)|plan-status', '套餐与计划'),
    (r'/role|/perm|/staff|/staffs|/grant|/spaces|/space/|/management/spaces', '员工与角色'),
    (r'entit|qualification|onboarding|/payout-account|legal-subject', '主体'),
    (r'risk|blacklist|market-phone', '风控'),
    (r'/store|/merchant|communit|auth-codes|service-scope|/regions|/geo|/location|/place|coverage|/s/|/l/', '门店'),
    (r'dashboard|report|stats|cross-store', '报表'),
    (r'/ai/|recognition', 'AI'),
    (r'app-version|feature-flag|/jobs|audit-log|api-resources|/menu|master-data|/config|/markets|scene-channel|business-ends|/opskit|/search|/wx|/reports|/upload|/common/app|/internal/job|/internal/elec|^/l(/|$)', '系统'),
]


def module_of(path):
    for pat, mod in MODULES:
        if re.search(pat, path):
            return mod
    return '其他'


def singular(word):
    if word in UNCOUNTABLE or not word.endswith('s') or word.endswith(('ss', 'us', 'is')):
        return word
    if word.endswith('ies'):
        return word[:-3] + 'y'
    if word.endswith(('sses', 'xes', 'ches', 'shes')):
        return word[:-2]
    return word[:-1]


def own(path):
    return path.startswith(OWN_PREFIXES)


def derive(method, path):
    """按 §0.6 推导新路径；返回 (新路径, 编号参数列表)。"""
    segs = [s for s in path.split('/') if s]
    if len(segs) > 1 and segs[0] == 'biz' and segs[1] == 'management':
        segs = [segs[0]] + segs[2:]
        if len(segs) > 1 and segs[1] == 'spaces':
            segs[1] = 'space' if len(segs) > 2 and segs[2].startswith('{') else segs[1]
    out, params = [], []
    for s in segs:
        # {编号} 或 {编号}:动作（Google 式自定义动词，餐饮插件常用）→ 编号拿掉、动作成为下一段
        m = re.fullmatch(r'\{(\w+)(?::[^}]*)?\}(?::([\w-]+))?', s)   # {view:a|b} 正则变量同样当编号
        if m:
            params.append(m.group(1))
            if out:
                out[-1] = singular(out[-1])
            if m.group(2):
                out.append(m.group(2))
            continue
        m = re.fullmatch(r'([\w-]+):([\w-]+)', s)
        if m:   # 无编号的 集合:动作 → 集合/动作
            out += [m.group(1), m.group(2)]
            continue
        out.append(s)
    return '/' + '/'.join(out), params


def norm(path):
    """把 {x} 与 :x 统一成 {}，用于不同写法的同一模板比对。"""
    return re.sub(r'\{[^}]*\}|(?<=/):\w+', '{}', path.rstrip('/'))


def pocket_matches(eps, method, template):
    """pocket 模板 → 后端端点：先按 {}/:x 统一后精确比；没有时把 pocket 的 :x 当通配
    （它常用 :command / :action 代表一组具体动作段，如 /counts/:no/:command → /counts/{no}/submit）。"""
    key = norm(template)
    exact = [e for e in eps if e['方法'] == method and norm(e['路径']) == key]
    if exact:
        return exact
    pat = '^' + '/'.join('[^/]+' if s == '{}' else re.escape(s) for s in key.split('/')) + '$'
    return [e for e in eps if e['方法'] == method and re.match(pat, norm(e['路径']))]


def load_endpoints():
    rows = collections.OrderedDict()
    with open(SRC, encoding='utf-8') as f:
        head = f.readline().rstrip('\n').split('\t')
        for line in f:
            c = dict(zip(head, line.rstrip('\n').split('\t')))
            k = (c['方法'], c['路径'])
            r = rows.setdefault(k, {'端': c['端'], '方法': c['方法'], '路径': c['路径'],
                                    'ctl': [], 'tables': []})
            if c['Controller#方法'] and c['Controller#方法'] not in r['ctl']:
                r['ctl'].append(c['Controller#方法'])
            for t in (c.get('触达表') or '').split('、'):
                t = t.strip()
                if t and t not in r['tables']:
                    r['tables'].append(t)
    return list(rows.values())


def load_nbase():
    """07 TSV 的「新路径」列：'GET /biz/x（a、b 走查询串）'。"""
    fixed = {}
    if not os.path.exists(NBASE):
        return fixed
    with open(NBASE, encoding='utf-8') as f:
        lines = [l for l in f if not l.startswith('#')]
    head = lines[0].rstrip('\n').split('\t')
    for line in lines[1:]:
        c = dict(zip(head, line.rstrip('\n').split('\t')))
        np_ = (c.get('新路径（编号不进路径）') or '').strip()
        m = re.match(r'(GET|POST|PUT|PATCH|DELETE)\s+(\S+?)(?:（(.*)）)?$', np_)
        if m and c.get('路径'):
            params = re.split(r'[、,]', m.group(3).split(' 走')[0]) if m.group(3) else []
            fixed[(c['方法'], norm(c['路径']))] = (m.group(2), [p.strip() for p in params if p.strip()])
    return fixed


def load_aliases():
    """(方法, 归一化现路径) → (新路径, 参数, 新方法)；模板里的 {名} 就是端上参数名。"""
    out = {}
    if not os.path.exists(ALIASES):
        return out
    with open(ALIASES, encoding='utf-8') as f:
        for line in f:
            if not line.strip() or line.startswith('#'):
                continue
            cols = line.rstrip('\n').split('\t')
            method, new, template = cols[:3]
            # 第 4 列：现有端点的方法（22 号 D4「一律 POST」，与新路径方法不同时才写）
            target = cols[3] if len(cols) > 3 else method
            # 同一端点有多个别名时，以符合现行规范的那条为准（GET 查询优先于 12-14 的 POST …/get）
            hit = out.get((target, norm(template)))
            if hit is None or (target == 'GET' and method == 'GET') or (target != 'GET' and method == 'POST' and hit[2] != 'POST'):
                out[(target, norm(template))] = (new, re.findall(r'\{(\w+)}', template), method)
    return out


def load_food():
    """(方法, 归一化旧地址) → (新地址, 参数)；归别的任务、还没定新地址的行不取。"""
    out = {}
    with open(FOOD, encoding='utf-8') as f:
        for line in f:
            m = re.match(r'\| `(\w+) (/biz/x/food/[^`]+)` \| `(/biz/x/food/[^`]+)` \|', line)
            if m:
                out[(m[1], norm(m[2]))] = (m[3], re.findall(r'\{(\w+)', m[2]))
    return out


def load_pocket():
    if not os.path.exists(POCKET):
        return None
    with open(POCKET, encoding='utf-8') as f:
        return json.load(f)


def build():
    eps = load_endpoints()
    fixed = load_nbase()
    aliases = load_aliases()
    food = load_food()
    handled = {(e['方法'], e['路径']) for e in eps}
    pocket = load_pocket()
    pages = {r['id']: r for r in (pocket or {}).get('resources', [])}
    for e in eps:
        e['pocket'] = []
    for a in (pocket or {}).get('apis', []):
        a['_eps'] = pocket_matches(eps, a['method'], a['template'])
        for e in a['_eps']:
            e['pocket'] = sorted(set(e['pocket']) | set(a.get('resources') or []))

    # 路径清理后旧路径单留在 legacyXxx 方法里，与同一控制器的 xxx（挂无编号新路径）成对：
    # 旧路径的新路径就是那条已上线的真处理器，不再按规则推导（否则与它撞名、被加 /detail、/update）。
    handler_paths = collections.defaultdict(list)
    for e in eps:
        if '{' not in e['路径']:
            for c in e['ctl']:
                handler_paths[(e['方法'], c)].append(e['路径'])

    def legacy_pair(e):
        """旧路径方法与同一控制器里的正式方法成对：legacyXxx ↔ xxx、xxxByPath ↔ xxx、xxx ↔ xxxByBody。
        查询的正式方法若是 POST（12-14 的写法），不算配上：查询用 GET，由映射表提供。"""
        for c in e['ctl']:
            cls, _, meth = c.partition('#')
            names = [meth + 'ByBody']
            if meth.startswith('legacy') and len(meth) > len('legacy'):
                names.append(meth[len('legacy')].lower() + meth[len('legacy') + 1:])
            if meth.endswith('ByPath'):
                names.append(meth[:-len('ByPath')])
            want = 'GET' if e['方法'] == 'GET' else 'POST'
            for name in names:
                hit = handler_paths.get((want, f'{cls}#{name}'), []) or handler_paths.get((e['方法'], f'{cls}#{name}'), [])
                if len(hit) == 1:
                    return hit[0], want if handler_paths.get((want, f'{cls}#{name}')) else e['方法']
        return None

    for e in eps:
        e['模块'] = module_of(e['路径'])
        e['新方法'] = e['方法']
        key = (e['方法'], norm(e['路径']))
        paired = legacy_pair(e) if '{' in e['路径'] else None
        if not own(e['路径']):
            e['新路径'], e['参数'], e['来源'] = e['路径'], [], '外部契约，不改'
        elif key in food:
            (e['新路径'], e['参数']), e['新方法'] = food[key], 'POST'
            e['来源'] = PAIRED if ('POST', e['新路径']) in handled else '已上线（网关别名）'
        elif key in aliases:
            e['新路径'], e['参数'], e['新方法'] = aliases[key]
            e['来源'] = '已上线（网关别名）'
        elif paired:
            (e['新路径'], e['新方法']), e['参数'] = paired, re.findall(r'\{(\w+)}', e['路径'])
            e['来源'] = PAIRED
        elif key in fixed:
            e['新路径'], e['参数'] = fixed[key]
            e['来源'] = '07 已定'
        elif '{' not in e['路径'] and '/management/' not in e['路径'] and ':' not in e['路径']:
            e['新路径'], e['参数'], e['来源'] = e['路径'], [], '不变'
        else:
            e['新路径'], e['参数'] = derive(e['方法'], e['路径'])
            e['来源'] = '按规则推导'

    # 撞名：两个不同的旧端点落到同一个「方法 + 新路径」
    def resolve():
        seen = collections.defaultdict(list)
        for e in eps:
            seen[(e['新方法'], e['新路径'])].append(e)
        hit = 0
        for (m, p), group in seen.items():
            if len(group) < 2:
                continue
            # 保留原本就没有编号的那条，其余加后缀
            keep = [g for g in group if g['路径'] == p] or [group[0]]
            for g in group:
                if g is keep[0] or not own(g['路径']) or g['来源'] == PAIRED \
                        or g['来源'] == '07 已定' and keep[0]['来源'] != '07 已定':
                    continue
                if g['路径'].startswith('/biz/management/') and not p.startswith('/biz/space/'):
                    g['新路径'] = '/biz/space/' + p[len('/biz/'):]
                else:
                    g['新路径'] = p + ('/detail' if m == 'GET' else '/update')
                g['来源'] += '（避撞名）'
                hit += 1
        return hit
    renamed = resolve()
    renamed += resolve()
    dup = collections.Counter((e['新方法'], e['新路径']) for e in eps if e['来源'] != PAIRED)
    collisions = sorted(k for k, n in dup.items() if n > 1)

    # pocket 页面 → 接口
    page_rows = []
    missing = []
    for a in (pocket or {}).get('apis', []):
        matched = a['_eps'] or [None]
        if not a['_eps']:
            missing.append(a)
        for rid in a.get('resources') or ['（未关联页面）']:
            r = pages.get(rid, {})
            for e in matched:
                sug = derive(a['method'], re.sub(r'/:(\w+)(?=/|$)', r'/{\1}', a['template'])) if e is None else None
                page_rows.append({'页面': rid, '页面名': r.get('name', ''), '方法': a['method'],
                                  'pocket 现调用': a['template'],
                                  '后端现路径': e['路径'] if e else '（后端没有）',
                                  '新方法': e['新方法'] if e else a['method'],
                                  '新路径': e['新路径'] if e else sug[0] + '（建议）',
                                  '参数': '、'.join(e['参数'] if e else sug[1]),
                                  '模块': e['模块'] if e else module_of(a['template']),
                                  '要改': ('否' if e['新路径'] == e['路径'] else
                                         '是·后端已上线' if e['来源'].startswith('已上线') else '是')
                                  if e else '后端缺'})
    page_rows.sort(key=lambda r: (r['页面'], r['方法'], r['pocket 现调用'], r['后端现路径']))
    return eps, page_rows, missing, collisions, renamed, pocket


def param_where(method):
    return '查询串' if method in ('GET', 'DELETE') else 'body'


def render(eps, page_rows, missing, collisions, renamed, pocket):
    files = {}
    mods = collections.OrderedDict()
    order = [m for _, m in MODULES] + ['其他']
    for m in dict.fromkeys(order):
        mods[m] = [e for e in eps if e['模块'] == m]
    pages = {r['id']: r for r in (pocket or {}).get('resources', [])}

    def page_names(codes):
        return '、'.join('%s %s' % (c, pages.get(c, {}).get('name', '')) for c in codes)

    # endpoints.tsv
    cols = ['模块', '端', '方法', '现路径', '新方法', '新路径', '编号参数', '参数位置', '来源', 'pocket 页面', 'Controller#方法', '触达表']
    lines = ['\t'.join(cols)]
    for m, rows in mods.items():
        for e in sorted(rows, key=lambda e: (e['新路径'], e['方法'])):
            lines.append('\t'.join([m, e['端'], e['方法'], e['路径'], e['新方法'], e['新路径'], '、'.join(e['参数']),
                                    param_where(e['新方法']) if e['参数'] else '', e['来源'],
                                    '、'.join(e['pocket']), '、'.join(e['ctl']), '、'.join(e['tables'])]))
    files['endpoints.tsv'] = '\n'.join(lines) + '\n'

    # pocket页面.tsv
    pc = ['页面', '页面名', '方法', 'pocket 现调用', '后端现路径', '新方法', '新路径', '参数', '模块', '要改']
    files['pocket页面.tsv'] = '\n'.join(['\t'.join(pc)] + ['\t'.join(r[c] for c in pc) for r in page_rows]) + '\n'

    # pocket页面.md：按页面看
    out = ['# pocket 页面 → 后端接口', '',
           '> 由 `backend/scripts/gen-api-catalog.py` 生成，不要手改。页面与调用来自 pocket 仓库 '
           '`android/app/src/debug/assets/api-catalog.json`（静态调用关系推得，是上界）。规则见 [README](README.md)。', '',
           '「要改」：是 = 新路径与 pocket 现调用不同，pocket 要换；是·后端已上线 = 后端已接新路径（旧路径留作别名），pocket 可以换了；'
           '否 = 不变；后端缺 = pocket 在调、后端没有。', '']
    by_page = collections.OrderedDict()
    for r in page_rows:
        by_page.setdefault((r['页面'], r['页面名']), []).append(r)
    for (code, name), rows in by_page.items():
        need = sum(1 for r in rows if r['要改'] != '否')
        out += ['## %s %s（%d 个接口%s）' % (code, name, len(rows), '，%d 处要动' % need if need else ''), '',
                '| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |', '|---|---|---|---|---|---|---|']
        for r in rows:
            out.append('| %s | `%s` | %s | %s | %s | %s | %s |' % (
                r['方法'], r['pocket 现调用'], r['新方法'], '`%s`' % r['新路径'] if r['新路径'] else '—',
                r['参数'], r['模块'], r['要改']))
        out.append('')
    files['pocket页面.md'] = '\n'.join(out)

    # 模块/*.md
    for m, rows in mods.items():
        if not rows:
            continue
        out = ['# %s' % m, '',
               '> 由 `backend/scripts/gen-api-catalog.py` 生成，不要手改。规则见 [README](../README.md)。', '',
               '共 %d 个端点，其中改路径 %d 个，pocket 在用 %d 个。' % (
                   len(rows), sum(1 for e in rows if e['新路径'] != e['路径']), sum(1 for e in rows if e['pocket'])), '']
        for end in ['B端', '运营端', 'C端']:
            sub = [e for e in rows if e['端'] == end]
            if not sub:
                continue
            out += ['## %s（%d）' % (end, len(sub)), '', '| 方法 | 新路径 | 编号参数 | 现路径 | pocket 页面 |', '|---|---|---|---|---|']
            for e in sorted(sub, key=lambda e: (e['新路径'], e['方法'])):
                same = e['新路径'] == e['路径']
                out.append('| %s | `%s` | %s | %s | %s |' % (
                    e['新方法'], e['新路径'],
                    ('%s（%s）' % ('、'.join(e['参数']), param_where(e['新方法']))) if e['参数'] else '',
                    '同左' if same else '`%s%s`' % ('' if e['新方法'] == e['方法'] else e['方法'] + ' ', e['路径']), page_names(e['pocket'])))
            out.append('')
        rest = [e for e in rows if e['端'] not in ('B端', '运营端', 'C端')]
        if rest:
            out += ['## 其他端（%d）' % len(rest), '', '| 端 | 方法 | 新路径 | 现路径 | 来源 |', '|---|---|---|---|---|']
            for e in sorted(rest, key=lambda e: (e['端'], e['新路径'])):
                out.append('| %s | %s | `%s` | %s | %s |' % (e['端'], e['方法'], e['新路径'],
                                                          '同左' if e['新路径'] == e['路径'] else '`%s`' % e['路径'], e['来源']))
            out.append('')
        files['模块/%s.md' % m] = '\n'.join(out)

    # README
    src = collections.Counter(e['来源'].split('（')[0] for e in eps)
    used = [e for e in eps if e['pocket']]
    page_codes = sorted({r['页面'] for r in page_rows if r['页面'] != '（未关联页面）'})
    pocket_change = sorted({(r['方法'], r['pocket 现调用']) for r in page_rows if r['要改'].startswith('是')})
    pocket_live = sorted({(r['方法'], r['pocket 现调用']) for r in page_rows if r['要改'] == '是·后端已上线'})
    out = ['# 全量 API 清单（按业务模块 · 路径不放编号 · 对齐 pocket）', '',
           '> 由 `python3 backend/scripts/gen-api-catalog.py` 生成，不要手改；`--check` 校验是否最新。',
           '> 输入：[60-API到数据库/endpoints.tsv](../交易开发清单/60-API到数据库/endpoints.tsv)（`backend` 与 `backend-plugins` 全部端点）、'
           '[n_base 07 清单](../design/数据库设计/n_base/07-API清单.tsv)（四个基础域已定的新路径，以它为准）、'
           'pocket 仓库 `android/app/src/debug/assets/api-catalog.json`（页面 ↔ 接口，pocket 生成）。', '',
           '状态：新路径已全部可用（网关改写到现有端点，旧路径照常可用）；进度见 [TDD-接口路径不带参数-全量](../TDD-接口路径不带参数-全量.md)。', '',
           '## 规则', '',
           '1. **路径里不出现 `{编号}`**：查询用 GET，参数放 `?` 后面；写操作用 POST，参数放 JSON body（PUT → `…/update`，DELETE → `…/delete`）'
           '（[09-API设计 §0.6](../design/数据库设计/n_base/09-API设计.md)，2026-12-22 用户定）。',
           '2. **编号前的集合名改单数**：`POST /ops/merchants/{merchantNo}/status` → `POST /ops/merchant/status {merchantNo}`；'
           '列表、新建仍用复数。不可数名词（goods、staff、inventory…）不变，撞名时详情加 `/detail`。',
           '3. 去掉 `/biz/management` 前缀（`/biz/management/spaces/{managementNo}/grants` → `/biz/space/grants`）。',
           '4. **作用域编号可省**：B 端 `storeNo` 不传取 `X-Store-No`，`entityNo` 取 `X-Entity-No`，`chainNo` 取 `X-Chain-No` 或当前门店所在连锁。',
           '5. **外部契约不改**：回调、开放接口（`/open`、`/pay-ops`、`/checkout/v1`）、收银终端、设备打印、库存系统 API（`/api/inventory`）、'
           '内部接口（`/internal`）、短链（`/s/`、`/l/`）。',
           '6. **过渡**：旧路径都保留为别名，运营端与 pocket 切换、旧路径没有流量后再删。', '',
           '## 总数', '',
           '| 项 | 数 |', '|---|---:|',
           '| 端点 | %d |' % len(eps),
           '| 路径要改 | %d |' % sum(1 for e in eps if e['新路径'] != e['路径']),
           '| 其中沿用 n_base 07 已定 | %d |' % src.get('07 已定', 0),
           '| 其中按规则推导 | %d |' % src.get('按规则推导', 0),
           '| 推导后撞名、已加后缀 | %d |' % renamed,
           '| 仍撞名（要人工定） | %d |' % len(collisions),
           '| 外部契约不改 | %d |' % src.get('外部契约，不改', 0),
           '| pocket 在调的接口 | %d（%d 个后端有，%d 个后端没有） |' % (
               len((pocket or {}).get('apis', [])), len((pocket or {}).get('apis', [])) - len(missing), len(missing)),
           '| pocket 已关联接口的页面 | %d |' % len(page_codes),
           '| pocket 要换路径的接口 | %d |' % len(pocket_change),
           '| 其中后端新路径已上线（旧路径留作别名） | %d |' % len(pocket_live), '',
           '## 按模块', '',
           '| 模块 | 端点 | 要改路径 | B端 | 运营端 | C端 | 其他 | pocket 在用 |', '|---|---:|---:|---:|---:|---:|---:|---:|']
    for m, rows in mods.items():
        if not rows:
            continue
        cnt = collections.Counter(e['端'] for e in rows)
        out.append('| [%s](模块/%s.md) | %d | %d | %d | %d | %d | %d | %d |' % (
            m, m, len(rows), sum(1 for e in rows if e['新路径'] != e['路径']),
            cnt['B端'], cnt['运营端'], cnt['C端'], len(rows) - cnt['B端'] - cnt['运营端'] - cnt['C端'],
            sum(1 for e in rows if e['pocket'])))
    out += ['', '## pocket 对齐', '',
            '逐页逐接口见 [pocket页面.md](pocket页面.md)（数据版 [pocket页面.tsv](pocket页面.tsv)：页面编号、页面名、pocket 现调用 → 后端现路径 → 新路径）。'
            'pocket 侧怎么改交给 pocket 会话；节奏同 [10-pocket接口对照表](../design/数据库设计/n_base/10-pocket接口对照表.md)：'
            '后端新路径上线并在 166 冒烟后再交付，旧路径保留别名到 pocket 发版。', '']
    if missing:
        out += ['### pocket 在调、后端没有的接口（%d）' % len(missing), '',
                '后端补这些时直接按建议路径做（同一规则），pocket 也直接接新路径，不再经过旧路径。', '',
                '| 方法 | pocket 现调用 | 建议路径 | 编号参数 | 页面 |', '|---|---|---|---|---|']
        for a in sorted(missing, key=lambda a: (a['template'], a['method'])):
            p, ps = derive(a['method'], re.sub(r'/:(\w+)(?=/|$)', r'/{\1}', a['template']))
            out.append('| %s | `%s` | `%s` | %s | %s |' % (a['method'], a['template'], p, '、'.join(ps),
                                                         page_names(a.get('resources') or [])))
        out.append('')
    if collisions:
        out += ['## 仍撞名（要人工定）', '', '| 方法 | 新路径 | 现路径 |', '|---|---|---|']
        for m, p in collisions:
            olds = [e['路径'] for e in eps if e['新方法'] == m and e['新路径'] == p]
            out.append('| %s | `%s` | %s |' % (m, p, '<br>'.join('`%s`' % o for o in olds)))
        out.append('')
    files['README.md'] = '\n'.join(out)
    return files


def main():
    check = '--check' in sys.argv
    eps, page_rows, missing, collisions, renamed, pocket = build()
    if pocket is None:
        print('⚠ 找不到 pocket 的 api-catalog.json（%s），页面对齐列留空' % POCKET)
    files = render(eps, page_rows, missing, collisions, renamed, pocket)
    stale = []
    for rel, text in files.items():
        p = os.path.join(OUT, rel)
        old = open(p, encoding='utf-8').read() if os.path.exists(p) else None
        if old != text:
            stale.append(rel)
            if not check:
                os.makedirs(os.path.dirname(p), exist_ok=True)
                with open(p, 'w', encoding='utf-8') as f:
                    f.write(text)
    if check:
        if stale:
            print('✗ API 清单不是最新：%s；运行 python3 backend/scripts/gen-api-catalog.py' % '、'.join(stale[:5]))
            sys.exit(1)
        print('✓ API 清单是最新的')
        return
    other = sum(1 for e in eps if e['模块'] == '其他')
    print('✓ 写出 docs/technical/API清单：端点 %d，改路径 %d，撞名 %d，未归类 %d，pocket 缺口 %d（变化 %d 个文件）' % (
        len(eps), sum(1 for e in eps if e['新路径'] != e['路径']), len(collisions), other, len(missing), len(stale)))


if __name__ == '__main__':
    main()
