#!/usr/bin/env python3
"""把 App 会调的接口在演练后端上全打一遍，找缺表、缺列、10500 和包里没有的接口。只用于本机演练库，不要指向正式环境。

用法见同目录 README。做三件事：
  1. 静态：App 的接口清单对包里的接口（没有的列出来）；触达表对演练库现有的表（缺的列出来）。
  2. 动态：开一家后付店、一家先付店，走出桌单、订单、收款、退菜，再拿真实编号把每个接口打两次
     （只给必填、全部填上），看回码与应用日志。
  3. 汇总：有问题的列在最后，明细写进 --out 指的文件。
"""
import argparse, collections, json, os, re, subprocess, sys, time, uuid, datetime, zipfile, tempfile, glob
from concurrent.futures import ThreadPoolExecutor

import shop_flow as flow

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.abspath(os.path.join(HERE, '../../../..'))
SKIP = ('/x/beauty', '/terminal/')          # 美业不在首店；/terminal 是刷卡机本机的服务，不经商城
OFF = {'/biz/x/food/bundle/': '套餐', '/biz/x/food/batch/pickup-call/': '外带叫号', '/biz/store-orders/split-plans/': '分开付',
       '/biz/x/food/session/': '店员授权入桌'}
# 包里没有、已确认不挡首店的
KNOWN = {'/biz/stored-value/recharge/list': '储值，首店没开会员', '/biz/store/settings/public-phone': '对外电话，App 读不到就不显示'}
# 按名字和取值范围猜不出来的，按地址指定
GIVEN = {
    '/biz/auth/captcha/verify': {}, '/biz/auth/login': {'grantType': 'PASSWORD', 'agreed': True},
    '/biz/goods/inv-mode': {'mode': 'OFF', 'confirm': True}, '/biz/store/stock-alignment/preview': {'mode': 'CATALOG_TO_INVENTORY'},
    '/biz/x/food/batch/handover': {'kind': 'DINE_IN', 'recipientNo': None, 'recipientRef': None}, '/biz/x/food/batch/place': {'buyerNo': None},
    '/biz/x/food/cart/create': {'checkNo': None, 'sessionNo': None, 'buyerNo': None, 'scheduledAt': None}, '/biz/x/food/catalog/get': {'channelBindingNo': None},
    '/biz/x/food/check/open': {'reservationNo': None}, '/biz/x/food/table/create': {'code': 'Z9', 'resourceNo': None}, '/biz/x/food/table-area/create': {'code': 'Z'},
    '/biz/x/food/store-policy/create': {'capabilities': [], 'approvalRef': None}, '/biz/x/food/menu/status/update': {'status': 'DISABLED'},
    '/biz/x/food/option-group/status/update': {'status': 'DISABLED'}, '/biz/x/food/table/set-status': {'status': 'DISABLED'},
    '/biz/x/food/table-area/set-status': {'status': 'DISABLED'}, '/biz/x/food/return/kitchen/decide': {}, '/biz/x/food/notice-rule/save': {'eventType': 'TASK_OVERDUE', 'action': 'NOTIFY', 'targetKind': 'CASHIER', 'targetRef': None, 'template': '{tableLabel}'},
    '/biz/x/food/devices': {'deviceType': 'KDS'}, '/biz/x/food/option-group/item/update': {'items': []}, '/biz/x/food/dish/update': {'presentation': {}, 'measurement': {'unit': 'EA', 'mode': 'COUNT', 'scale': 0, 'allowedDeviation': 0}},
    '/biz/x/food/sales-restriction/update': {'mode': 'CLEAR'}, '/biz/payment/offline-records': {'splitShareNo': None, 'bizNo': None},
    '/biz/pricing/fee-rule': {'definition': {'kind': 'SERVICE', 'method': 'RATE', 'currency': 'TWD', 'rateBp': 1000, 'taxClass': 'STANDARD'}},
    '/biz/roles': {'perms': ['biz:order:view']}, '/biz/auth/manager-grants': {'perm': 'biz:order:view'}, '/biz/auth/manager-grants/offline': {'perm': 'biz:order:view'},
    '/biz/member-reach/schedule': {'audiences': [{'type': 'ALL'}]}, '/biz/member-reach/send': {'scene': 'NOTICE'},
}
END = re.compile(r'logout|end-sessions')      # 打完登录就没了，排在最最后
# 会让后面的接口打不下去的，放最后
LAST = re.compile(r'logout|end-sessions|password|pos-pin|devices/current|relink|store/entity$|entities$|business-day/close|cash-shift/close|day-close/create')
BAD_LOG = re.compile(r"Table '[^']*' doesn't exist|Unknown column '[^']*'|BadSqlGrammar|Unknown table|Data too long|Incorrect \w+ value|cannot be null|doesn't have a default value")

camel = lambda s: re.sub(r'_([a-z0-9])', lambda m: m[1].upper(), s)
norm = lambda p: re.sub(r'\{[^}]*\}', '{}', p).rstrip('/')


def shapes(jar, java):
    """从包里读接口与参数；不启动应用"""
    with tempfile.TemporaryDirectory() as d:
        with zipfile.ZipFile(jar) as z: z.extractall(d, [n for n in z.namelist() if n.startswith('BOOT-INF/')])
        out = d + '/s.json'
        subprocess.run([java, '-cp', f'{d}/BOOT-INF/classes:{d}/BOOT-INF/lib/*', HERE + '/Shapes.java', out], check=True)
        return json.load(open(out))


def app_calls(doc):
    s = open(doc).read(); s = s[s.index('## 按模块列接口'):]
    return sorted(c for c in set(re.findall(r'</a>(\w+) \| `([^`]+)`', s)) if not any(x in c[1] for x in SKIP))


def resolve(calls, shape):
    index = {(e['method'], norm(e['path'])): e for e in shape['endpoints']}
    alias = {}
    for l in open(ROOT + '/backend/shop-gateway/src/main/resources/gateway/biz-noid-aliases.tsv'):
        c = l.rstrip('\n').split('\t')
        if len(c) > 2 and not l.startswith('#'): alias[(c[0], c[1])] = (c[3] if len(c) > 3 else c[0], c[2])
    for m, p in calls:
        rm, rp = alias.get((m, p), (m, p))
        yield m, p, rm, rp, index.get((m, norm(p))) or index.get((rm, norm(rp)))


def static_tables(rows):
    """清单登记的触达表里，演练库没有的"""
    have = {r[0] for r in flow.sql("select distinct table_name from information_schema.tables where table_schema like 'n\\_%'")}
    touch = {}
    for l in open(ROOT + '/docs/technical/API清单/endpoints.tsv'):
        c = l.rstrip('\n').split('\t')
        if len(c) > 11: touch[(c[2], c[3])] = {x.strip() for x in re.split('[,、]', c[11]) if '_' in x}
    lost = collections.defaultdict(list); unknown = 0
    for m, p, rm, rp, e in rows:
        t = touch.get((rm, rp)) or touch.get((m, p))
        if t is None: unknown += 1
        for x in (t or set()) - have: lost[x].append(p)
    return lost, unknown


class Values:
    """给参数填值：先用这家店真有的编号，再按名字和取值范围猜"""
    FIXED = {'currency': 'TWD', 'reason': 'rehearse', 'name': '演练', 'market': 'TW', 'marketCode': 'TW', 'timezone': 'Asia/Taipei', 'phone': '+886912345678',
             'orderSource': 'POS', 'fulfillment': 'DINE_IN', 'payMode': 'POSTPAY', 'businessTypeCode': 'FOOD', 'industryCode': 'FOOD', 'typeCode': 'FOOD',
             'method': 'CASH', 'platform': 'ANDROID', 'page': 1, 'size': 20, 'limit': 20, 'partySize': 2, 'persons': 2, 'taskRole': 'MAKE', 'stationType': 'HOT',
             'configKind': 'MENU', 'menuType': 'STANDARD', 'kind': 'ADDON', 'sharingMode': 'EXCLUSIVE', 'scene': 'KITCHEN', 'provider': 'UBER_EATS',
             'legalForm': 'ENTERPRISE', 'locale': 'zh-TW', 'level': '1', 'roleCode': 'STORE_MANAGER', 'role': 'STORE_MANAGER', 'email': 'a@example.com',
             'sourceLineRef': 'A', 'hours': '00:00-00:00', 'openHours': '00:00-00:00', 'code': 'A1', 'title': '演练', 'keyword': '演练', 'q': '演练',
             'inventoryMode': 'NONE', 'sourceKind': 'SPEC_VALUE', 'status': 'ACTIVE', 'taxClass': 'STANDARD', 'uom': 'EA', 'unit': 'EA', 'weekday': 1,
             'originPrice': 6000, 'price': 5000, 'cutoverMinute': 240, 'capacity': 4, 'qty': 1, 'scale': 0, 'fields': {}, 'result': 'PLAYED', 'startNo': 0,
             'triggerType': 'KITCHEN_RELEASED', 'triggerTypes': ['KITCHEN_RELEASED'], 'pin': '1357', 'newPin': '1357', 'currentPin': '1357',
             'loginPhone': '+886912345679', 'objectType': 'ORDER', 'payChannel': 'CASH', 'pickupNo': '1', 'periodCode': '11512', 'taxNo': '12345675', 'loginEmail': 'b@example.com', 'password': 'Rehearse123', 'newPassword': 'Rehearse123', 'token': 'rehearse-token-00000001',
             'zone': 'Asia/Taipei', 'taxId': '12345675', 'carrierType': '3J0002', 'uomCode': 'EA', 'disposition': 'CANCEL', 'action': 'CLOSE', 'channelCode': 'POS'}

    def __init__(s, shop, day):
        s.shop = shop; s.day = day; s.no = {}; s.lists = collections.defaultdict(list); s.version = {}; s.by_db()

    def by_db(s):
        """这家店在各库里有的编号，按列名收"""
        cols = collections.defaultdict(list); owned = {}
        for db, t, c in flow.sql("select table_schema,table_name,column_name from information_schema.columns where table_schema like 'n\\_%'"
                                 " and table_schema<>'n_secret' and (column_name like '%\\_no' or column_name in ('version','revision'))"):
            cols[(db, t)].append(c)
            if c in ('store_no', 'entity_no'): owned.setdefault((db, t), set()).add(c)
        q = []
        for (db, t), who in owned.items():
            w = f"store_no='{s.shop.st}'" if 'store_no' in who else f"entity_no='{s.shop.en}'"
            for c in cols[(db, t)]:
                if c.endswith('_no') and c not in ('store_no', 'entity_no'):
                    v = next((x for x in ('version', 'revision') if x in cols[(db, t)]), "''")
                    q.append(f"(select '{t}','{c}',`{c}`,{v} from `{db}`.`{t}` where {w} and `{c}` is not null order by 1 desc limit 5)")
        for i in range(0, len(q), 60):
            for t, c, v, ver in flow.sql(' union all '.join(q[i:i + 60]) + ';'):
                k = camel(c); s.lists[k].append(v); s.lists[t + '.' + k].append(v); s.no.setdefault(k, v)
                if ver.isdigit(): s.version[v] = max(int(ver), s.version.get(v, 0))
        s.config = {'MENU': s.shop.mn, 'STATION': s.shop.routes[0]['stationNo'], 'OPTION_GROUP': s.shop.group}

    def harvest(s, x):
        """从回应里收编号和版本"""
        if isinstance(x, list): [s.harvest(y) for y in x[:20]]
        elif isinstance(x, dict):
            nos = [v for k, v in x.items() if k.endswith('No') and isinstance(v, str) and v]
            for k, v in x.items():
                if k.endswith('No') and isinstance(v, str) and v: s.no.setdefault(k, v); s.lists[k].append(v)
                s.harvest(v)
            v = x.get('version', x.get('revision'))
            if nos and isinstance(v, int): s.version[nos[0]] = v

    def of(s, name, path):
        if name == 'storeNo': return s.shop.st
        if name == 'entityNo': return s.shop.en
        if name in ('configNo', 'menuNo', 'stationNo', 'groupNo'):
            kind = next((k for w, k in (('menu', 'MENU'), ('station', 'STATION'), ('option-group', 'OPTION_GROUP')) if '/' + w in path), None)
            v = s.config.get({'menuNo': 'MENU', 'stationNo': 'STATION', 'groupNo': 'OPTION_GROUP'}.get(name, kind))
            if v: return v
        if name in ('goodsNo', 'skuNo'): return {'goodsNo': s.shop.G, 'skuNo': s.shop.K}[name]
        return s.no.get(name)

    def fill(s, t, name, path, deep, pattern=None, size=None, low=None, used=None):
        k = t['t']
        if k == 'object':
            o = {}; used = {}
            for f in t['fields']:
                if not (deep or f.get('required')): continue
                v = s.fill(f['type'], f['name'], path, deep, f.get('pattern'), f.get('size'), f.get('min'), used)
                if v is not None: o[f['name']] = v
                if f['name'].endswith('No') and isinstance(v, str): used[f['name']] = v
            for f in ('version', 'expectedVersion', 'expectedRevision'):
                got = [s.version[v] for v in used.values() if v in s.version]
                if f in o and got and isinstance(o[f], int): o[f] = got[0]
            return o
        if k == 'list':
            one = name[:-1] if name.endswith('s') else name
            if name.endswith('Nos'): return [x for x in [s.of(name[:-1], path)] if x]
            v = s.fill(t['of'], one, path, deep)
            return [] if v is None else [v]
        if k == 'enum': return s.FIXED[name] if s.FIXED.get(name) in t['values'] else t['values'][0]
        if k == 'bool': return False
        if k == 'map': return {}
        if k in ('any', 'deep'): return None
        now = datetime.datetime.now(datetime.timezone.utc)
        if k == 'date': return s.day
        if k == 'time': return '10:00'
        if k == 'month': return s.day[:7]
        if k == 'datetime': return now.strftime('%Y-%m-%dT%H:%M:%S')
        if k == 'instant': return (now + datetime.timedelta(days=name in ('to', 'endAt', 'expiresAt', 'validTo'))).strftime('%Y-%m-%dT%H:%M:%S.000Z')
        if k == 'uuid': return str(uuid.uuid4())
        if k == 'number':
            v = s.FIXED.get(name)
            if isinstance(v, int) and not isinstance(v, bool): return v
            if name.endswith(('ersion', 'evision')): return 0
            if name in ('from', 'to', 'startAt', 'endAt', 'openedAtMs'): return int(time.time() * 1000)
            return max(1, int(low or 0))
        if name in ('businessDate', 'date'): return s.day
        if name in ('from', 'to', 'since'): return s.day
        if name == 'month': return s.day[:7]
        if name in ('requestNo', 'requestKey', 'clientOrderNo', 'grantLocalId', 'deviceShiftId', 'requestId', 'factNo', 'localNo'): return uuid.uuid4().hex
        v = s.of(name, path) or s.FIXED.get(name)
        v = v if isinstance(v, str) else None
        if pattern and not (v and re.fullmatch(pattern.replace(r'\p{Cntrl}', r'\x00-\x1f'), v)):
            if re.fullmatch(r'\|?[A-Z_]+(\|[A-Z_]+)*', pattern): return pattern.strip('|').split('|')[0]
            n = re.fullmatch(r'\[0-9(?:A-Fa-f|a-f)?\]\{(\d+)(?:,\d+)?\}|\\d\{(\d+)\}|\[a-f0-9\]\{(\d+)\}', pattern)
            if n: return '1' * int(next(g for g in n.groups() if g))
            return {'[A-Z]{1,3}': 'AB', '09[0-9]{8}': '0912345678'}.get(pattern, 'A1')
        if v: return v
        if name.endswith('No'): return 'NONE1'
        return 'A1'


def build(e, m, p, rp, val, deep):
    named = dict(zip(re.findall(r'\{(\w+)\}', e['path']), re.findall(r'\{(\w+)\}', rp)))   # 无编号地址用别名表里的参数名
    q = {}; body = None; head = {}
    for x in e['params']:
        n = x['name']
        if x['in'] == 'path':
            n = named.get(n, n)
            v = val.fill(x['type'], n, p, True)
            if m == 'GET': q[n] = v
            else: body = {**(body or {}), n: v}
        elif x['in'] == 'query':
            if deep or x.get('required'):
                q[n] = val.fill(x['type'], n, p, True)
        elif x['in'] == 'body':
            v = val.fill(x['type'], '', p, deep)
            body = {**(body or {}), **v} if isinstance(v, dict) else v
        elif x['in'] == 'form':
            for f in x['type'].get('fields', []):
                if deep or f.get('required'):
                    v = val.fill(f['type'], f['name'], p, True, f.get('pattern'))
                    if v is not None: q[f['name']] = v
        elif x['in'] == 'header' and n not in ('Idempotency-Key', 'X-Store-No'):
            if x.get('required') or n == 'X-Device-Id': head[n] = {'X-Device-Id': 'rehearse-1'}.get(n, '1')
    # 无编号地址：原来在查询串或路径里的，非 GET 时一律放正文
    if m != 'GET' and rp != p and q: body = {**(body or {}), **q}; q = {}
    if isinstance(body, dict):
        for k, v in GIVEN.get(p, {}).items():
            if v is None: body.pop(k, None)
            else: body[k] = v
    url = p
    if q:
        from urllib.parse import urlencode
        url += '?' + urlencode([(k, w) for k, v in q.items() for w in (v if isinstance(v, list) else [v])
                                if w is not None and not isinstance(w, dict)])
    return url, (body if m != 'GET' else None), head


def sweep(shop, day, rows):
    """一家店把每个接口打两次；会把登录、班次弄没的留到最后逐个打"""
    toured = []
    def record(m, p, st, j, body): toured.append((m, p, shop.policy, True, st, j.get('code'), str(j.get('msg') or j.get('raw') or '')[:120], flow.RID.v, body))
    flow.step('走一圈桌台', lambda: flow.tour(shop, record)); flow.step('店里每天做的', lambda: flow.daily(shop, record))
    val = Values(shop, day)
    order = sorted((r for r in rows if r[4] and r[1] != '/biz/upload/image'), key=lambda r: (r[2] != 'GET' and not re.search(r'/(list|get|board|preview)$', r[1]), r[1]))
    def one(r):
        m, p, rm, rp, e = r; got = []
        for deep in (False, True):
            url, body, head = build(e, m, p, rp, val, deep)
            if m != 'GET' and body is None: body = {}
            flow.RID.v = None
            try: st, j = flow.raw(m, url, body, shop.t, shop.st, head)
            except Exception as x: st, j = 0, {'code': -1, 'msg': repr(x)}
            if st == 401 and LAST.search(p) and not END.search(p): shop.t = flow.login(shop.ph)
            if j.get('code') == 0: val.harvest(j.get('data'))
            got.append((m, p, shop.policy, deep, st, j.get('code'), str(j.get('msg') or j.get('raw') or '')[:120], flow.RID.v, body))
        return got
    with ThreadPoolExecutor(3) as pool: done = [x for g in pool.map(one, [r for r in order if not LAST.search(r[1])]) for x in g]
    return toured + done + [x for r in sorted(order, key=lambda r: bool(END.search(r[1]))) if LAST.search(r[1]) for x in one(r)]


def read_log(log):
    """同一线程上，出错的行在这次请求的访问行之前，按访问行的追踪号归到请求；归不到的是后台线程"""
    line = re.compile(r'^\d{4}-\S+ +\w+ .*?\[([^\]]*)\] ([\w.]+) *: (.*)'); open_, by_rid = {}, {}; at = None
    for l in log:
        m = line.match(l)
        if m:
            at = m[1].strip(); rid = re.search(r'\brid=(\w+)', m[3])
            if m[2] == 'api.access' and rid: by_rid[rid[1]] = open_.pop(at, ([], [])); continue
        h, e = open_.setdefault(at, ([], []))
        for x in BAD_LOG.findall(l):
            if x not in h: h.append(x)
        x = re.match(r'(?:Caused by: )?[\w.$]+(?:Exception|Error)\b.*', l)
        if x and len(e) < 6: e.append(x[0].strip()[:220])
    return by_rid, [f'{t} {x}' for t, (h, _) in open_.items() for x in h]


def main():
    a = argparse.ArgumentParser()
    a.add_argument('--jar', required=True); a.add_argument('--app', required=True, help='NearShop-Pocket-API清单.md')
    a.add_argument('--java', default='java'); a.add_argument('--out', default='api-check.tsv'); a.add_argument('--static', action='store_true')
    a = a.parse_args()
    shape = shapes(a.jar, a.java); rows = list(resolve(app_calls(a.app), shape))
    print(f'App 会调 {len(rows)} 个（不含美业与刷卡机本机），包里 {len(shape["endpoints"])} 个')
    gone = [r for r in rows if not r[4]]
    print(f'\n一、App 会调、包里没有：{len(gone)}'); [print('  ', r[0], r[1], f'（已知：{KNOWN[r[1]]}）' if r[1] in KNOWN else '') for r in gone]
    lost, unknown = static_tables(rows)
    print(f'\n二、清单登记的触达表里库中没有的：{len(lost)} 张（{unknown} 个接口清单没登记触达表）')
    for t, ps in sorted(lost.items()): print('  ', t, '←', ' '.join(ps[:4]), f'等 {len(ps)} 个' if len(ps) > 4 else '')
    if a.static: return
    ops = flow.ops(); run = str(int(time.time()))[-7:]
    with ThreadPoolExecutor(2) as pool:
        shops = list(pool.map(lambda x: flow.open_and_trade('+8869' + run + str(x[0]), x[1], ops), enumerate(('POSTPAY', 'PREPAY'))))
    day = (flow.now() + datetime.timedelta(hours=4)).date().isoformat()   # 台湾时间，换日 04:00（shop_flow 开店时设的）
    log = open(flow.LOG, errors='replace'); log.seek(0, 2)
    with ThreadPoolExecutor(2) as pool: done = [x for one in pool.map(lambda s: sweep(s, day, rows), shops) for x in one]
    time.sleep(2); by_rid, loose = read_log(log)
    worst = {}; detail = open(a.out, 'w')
    detail.write('方法\t地址\t店\t填法\tHTTP\t回码\t说明\t日志\t请求\n')
    for m, p, pay, deep, st, code, msg, rid, body in sorted(done, key=lambda x: (x[1], x[0], x[2], x[3])):
        hits, errs = by_rid.get(rid, ([], []))
        level = 5 if hits else 4 if st >= 500 or st == 0 or code == 10500 else 3 if st == 404 and not msg else 2 if code == 10400 else 1 if code else 0
        if level >= 4: msg += ' | ' + ' '.join(errs[:2])
        detail.write('\t'.join(map(str, (m, p, pay, '全填' if deep else '必填', st, code, msg.replace('\t', ' ').replace('\n', ' '), ';'.join(hits), json.dumps(body, ensure_ascii=False)[:900]))) + '\n')
        w = worst.setdefault((m, p), {'bad': (0, ''), 'best': 9}); w['best'] = min(w['best'], level if level < 3 else 9)
        if level >= 3 and level >= w['bad'][0]: w['bad'] = (level, f'{pay} {st}/{code} {";".join(hits)} {msg}')
    detail.close()
    print('\n后台线程里的缺表缺列：', len(loose)); [print('  ', x) for x in sorted(set(loose))]
    off = lambda p: next((f'（App 里关着：{v}）' for k, v in OFF.items() if p.startswith(k)), '')
    for lv, title in ((5, '日志里有缺表、缺列或写不进去'), (4, '回 10500 或 5xx'), (3, '回 404')):
        got = [(k, w) for k, w in worst.items() if w['bad'][0] == lv]
        print(f'\n{title}：{len(got)}')
        for (m, p), w in got: print('  ', m, p, off(p), w['bad'][1][:420])
    c = collections.Counter({0: '成功', 1: '业务拒绝', 2: '只到参数检查', 9: '只有出错'}[w['best']] for w in worst.values())
    print('\n每个接口走得最深的一次：', dict(c))
    print('只到参数检查的（没有真正验证到）：'); print('  ', ' '.join(p for (m, p), w in worst.items() if w['best'] == 2))


if __name__ == '__main__': main()
