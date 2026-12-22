#!/usr/bin/env python3
"""URL 命名四条规则的唯一出处（2026-12-22 用户定）。

规范正文：.claude/skills/ai-shop-dev-standards/references/java.md §4.1、
docs/technical/TDD-接口路径不带参数-全量.md「附 · URL 命名四条规则」。
读这个模块的有两处：闸门 scripts/check-url-naming.py、对照清单生成器 scripts/gen-retail-url-rename.py。
改词表、改例外只改这里。

    ① 一个资源只用一个前缀，段名一律单数
    ② 动作词一套：列表 list、详情 get、新建 create、修改 update、删除 delete、作废 cancel
    ③ 作用域不当路径层级：/biz/store、/biz/payment 这类大前缀按业务拆开
    ④ 路径最多 5 段
"""
import re

MAX_SEGMENTS = 5

# ── ① 单数 ────────────────────────────────────────────────────────────────
# 以 s 结尾但不是复数的词。新词被误判成复数时加在这里，并在提交说明里写一句它为什么不可数。
INVARIANT = {
    'goods', 'sms', 'logistics', 'stats', 'news', 'series', 'species', 'pos', 'kds', 'ops', 'os', 'ios',
    'hours', 'sales', 'gas', 'alias', 'canvas', 'atlas', 'bias', 'lens', 'kudos', 'premises',
    'https', 'dns', 'gps', 'sos', 'wms', 'cms', 'oss', 'aws', 'tls', 'cors', 'kms', 'nacos', 'ics',
}
IRREGULAR = {
    'statuses': 'status', 'bonuses': 'bonus', 'shelves': 'shelf', 'halves': 'half', 'leaves': 'leave',
    'analyses': 'analysis', 'bases': 'base', 'indices': 'index', 'people': 'person', 'children': 'child',
    'data': 'data', 'media': 'media', 'criteria': 'criterion',
}


def singular_word(w):
    """一个单词的单数形；本来就是单数时原样返回。"""
    if w in IRREGULAR:
        return IRREGULAR[w]
    if w in INVARIANT or len(w) <= 2 or not w.endswith('s'):
        return w
    if w.endswith(('ss', 'us', 'is')):
        return w
    if w.endswith('ies') and len(w) > 4:
        return w[:-3] + 'y'
    if w.endswith(('sses', 'xes', 'ches', 'shes', 'zzes')):
        return w[:-2]
    return w[:-1]


def singular(seg):
    """路径段的单数形：只看最后一个词（store-orders → store-order，sales-catalog 不变）。"""
    head, _, last = seg.rpartition('-')
    one = singular_word(last)
    return (head + '-' + one) if head else one


def is_plural(seg):
    return singular(seg) != seg


# ── ② 动作词 ──────────────────────────────────────────────────────────────
STANDARD = ('list', 'get', 'create', 'update', 'delete', 'cancel')

# 同义词表（封闭）：列在这里的词不准出现在路径最后一段，一律用右边的标准词。
# 没列在这里、也不在 STANDARD 里的业务动词，登记进 VERBS 后可用。
SYNONYMS = {
    # 作废
    'void': 'cancel', 'voids': 'cancel', 'cancellation': 'cancel', 'cancellations': 'cancel',
    'invalidate': 'cancel', 'abort': 'cancel',
    # 删除
    'remove': 'delete', 'del': 'delete', 'destroy': 'delete', 'erase': 'delete',
    # 修改（含保存、设置）
    'save': 'update', 'edit': 'update', 'modify': 'update', 'set': 'update', 'change': 'update',
    'patch': 'update', 'put': 'update',
    # 详情
    'detail': 'get', 'details': 'get', 'info': 'get', 'show': 'get', 'view': 'get', 'fetch': 'get',
    # 列表
    'search': 'list', 'query': 'list', 'page': 'list', 'all': 'list', 'find': 'list',
    # 启停：改状态字段，写成 …/status/update
    'toggle': 'status/update', 'enable': 'status/update', 'disable': 'status/update',
    'enabled': 'status/update', 'disabled': 'status/update', 'active': 'status/update',
    'deactivate': 'status/update', 'status-changes': 'status/update', 'status-change': 'status/update',
}

# 业务动词表：不属于六个标准动作、有自己业务含义的动作。动词原形，一个动作一个词。
# 新动作先查这里有没有同义的；没有再加，并在 java.md §4.1 的表里补一行说明。
VERBS = {
    # 流程：提交、审核、发布
    'submit', 'approve', 'reject', 'publish', 'confirm', 'accept', 'decline', 'withdraw', 'revoke',
    'resume', 'pause', 'stop', 'retry', 'resolve', 'decide', 'revise', 'discard', 'archive', 'rollback',
    'reset', 'refresh', 'apply', 'adopt', 'activate', 'close', 'dissolve', 'release', 'claim', 'reserve',
    'dispute', 'reconcile', 'generate', 'upgrade', 'initialize', 'prepare', 'copy', 'fork', 'merge',
    'assign', 'link', 'grant', 'bind', 'designate', 'invite', 'nudge', 'enroll', 'map', 'start',
    # 试算、预览、校验（不落库或只读）
    'preview', 'quote', 'check', 'precheck', 'verify', 'lookup', 'plan', 'parse', 'recognize',
    'describe', 'geocode', 'reverse', 'compare', 'probe', 'test', 'dry-run', 'peek', 'export',
    # 交易与收款
    'pay', 'collect', 'refund', 'issue', 'reissue', 'redeem', 'consume', 'correct', 'return',
    'allocate', 'adjust', 'receive', 'ship', 'deliver', 'arrive', 'post', 'complete', 'park',
    # 发票与打印
    'allowance', 'resend', 'retransmit', 'reprint', 'rotate', 'download', 'print', 'seal',
    # 文件
    'upload', 'import',
    # 账号与登录
    'login', 'logout', 'enter', 'register', 'unregister', 'deregister', 'send', 'challenge',
    'rename', 'switch',
    # 消息
    'read', 'read-all', 'subscribe', 'ack', 'stream', 'schedule', 'report', 'reply', 'appeal',
    'tag', 'select', 'open', 'execute', 'sync', 'cutoff',
}
ACTIONS = set(STANDARD) | VERBS


# ── ③ 作用域不当路径层级 ───────────────────────────────────────────────────
# 门店号、品牌号、连锁号、主体号是作用域（B 端从 X-Store-No 等请求头取），不是路径层级。
# 这些前缀下面只放「它自己」的东西：左边是前缀，右边是允许的下一段。
# 其余业务挂到自己的业务前缀下（对照 docs/technical/零售-接口改名对照.md §3 的拆分表）。
# 值为空集合 = 这个前缀整个退役，不准再往下加任何东西。
SCOPE_PREFIXES = {
    '/biz/store': {
        'list', 'get', 'create', 'update', 'rename', 'mine', 'default', 'context', 'operating-context',
        'status', 'slug', 'announcement', 'photo', 'setting', 'poster', 'qrcode', 'share-kit', 'scope',
        'entity', 'feature', 'entitlement', 'subscription', 'plan-status', 'end-access', 'end-session',
        'pos-access',
    },
    '/biz/brand': {'list', 'get', 'create', 'update', 'status', 'command', 'audit-event', 'legal-entity',
                   'legal-entity-candidate'},
    '/biz/chain': {
        'list', 'get', 'create', 'update', 'status', 'overview', 'peer', 'peer-stock', 'store', 'store-group',
        'store-change', 'store-dispatch', 'dispatch', 'dispatch-progress', 'franchise',
        'franchise-invitation', 'hq-role', 'entity-candidate', 'settlement-designation',
    },
    '/biz/entity': {
        'list', 'get', 'create', 'create-result', 'command', 'contact', 'file', 'profile-draft',
        'profile-template', 'recognition', 'review', 'revise', 'revision', 'channel-request',
        'onboarding-status', 'payment-merchant',
    },
    '/biz/payment': set(),
    '/biz/management': set(),
}

# 外部契约：地址登记在第三方、印在纸上，或是服务之间已约定的契约，四条规则都不管。
EXTERNAL = [re.compile(p) for p in (
    r'^/(open|pay-ops|internal|terminal|device|api|actuator|error|s|l|q|c)(/|$)',
    r'^/checkout/v1(/|$)', r'^/pay/callback(/|$)', r'(^|/)callbacks?(/|$)', r'(^|/)webhooks?(/|$)',
    r'^/ops/opskit(/|$)', r'^/public/standee(/|$)',
)]
# 自家三端加公共前缀：只有这些前缀下的固定 URL 受四条规则约束。
OWN = re.compile(r'^/(biz|mp|ops|common|public)(/|$)')


VERSION = re.compile(r'v\d+')


def in_scope(path):
    return bool(OWN.match(path)) and '{' not in path and not any(e.search(path) for e in EXTERNAL)


def segments(path):
    """④ 的数法：按 / 切，端前缀（biz、mp、ops）算一段；行业前缀 x/<行业> 两段合算一段；版本段（v2）不算。"""
    segs = [s for s in path.split('/') if s and not VERSION.fullmatch(s)]
    if len(segs) >= 3 and segs[1] == 'x':
        segs = [segs[0], 'x/' + segs[2]] + segs[3:]
    return segs


def violations(method, path):
    """这条固定 URL 违反四条里的哪几条，返回 ['①', '②', …]。不在约束范围内的返回空。"""
    if not in_scope(path):
        return []
    segs = segments(path)
    out = []
    # ① 段名单数
    if any(is_plural(s) for s in segs[1:] if '/' not in s):
        out.append('①')
    # ② 最后一段：同义词不准用；至少三段（端/资源/动作或视图）；POST 必须以动作词结尾
    last = segs[-1]
    if last in SYNONYMS or len(segs) < 3 or (method == 'POST' and last not in ACTIONS):
        out.append('②')
    # ③ 作用域前缀下只放它自己的东西
    for prefix, own in SCOPE_PREFIXES.items():
        if path == prefix or path.startswith(prefix + '/'):
            child = path[len(prefix):].strip('/').split('/')[0]
            if child and child not in own:
                out.append('③')
            break
    # ④ 最多 5 段
    if len(segs) > MAX_SEGMENTS:
        out.append('④')
    return out
