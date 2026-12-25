"""演练用：真接口开一家餐饮店、上菜单、点单收款。数据库只读，唯一写库是「主体核准」（本机没有支付后台）。

环境变量：REHEARSE_BASE 后端地址，REHEARSE_MYSQL 能接 `-N 库名`、从标准输入读语句的命令，REHEARSE_LOG 应用日志（取验证码、看报错）。
"""
import json, os, re, subprocess, threading, time, uuid, datetime, urllib.request, urllib.error

B = os.environ.get('REHEARSE_BASE', 'http://127.0.0.1:18190')
MYSQL = os.environ.get('REHEARSE_MYSQL', 'mysql').split()
LOG = os.environ.get('REHEARSE_LOG', 'app.log')
U = datetime.timezone.utc
if not re.match(r'https?://(127\.0\.0\.1|localhost)[:/]', B + '/'): raise SystemExit('只能指向本机的演练后端：' + B)

RID = threading.local()   # 这个线程最近一次请求的追踪号，对日志用
OTP = threading.Lock()


def raw(m,p,b=None,tok=None,store=None,h=None):
    hd={'Content-Type':'application/json','Idempotency-Key':str(uuid.uuid4())}
    if tok: hd['Authorization']='Bearer '+tok
    if store: hd['X-Store-No']=store
    hd.update(h or {})
    r=urllib.request.Request(B+p,method=m,headers=hd,data=None if b is None else json.dumps(b).encode())
    try: x=urllib.request.urlopen(r,timeout=40); s,t,RID.v=x.status,x.read().decode(),x.headers.get('X-Request-Id')
    except urllib.error.HTTPError as e: s,t,RID.v=e.code,e.read().decode(),e.headers.get('X-Request-Id')
    try: j=json.loads(t)
    except Exception: j={'raw':t[:300]}
    return s,j
def call(*a,**k):
    s,j=raw(*a,**k)
    if s!=200 or j.get('code')!=0: raise SystemExit(f'失败 {a[0]} {a[1]} → {s} {json.dumps(j,ensure_ascii=False)[:900]}\n请求 {json.dumps(a[2] if len(a)>2 else None,ensure_ascii=False)[:600]}')
    return j.get('data')
def sql(q,db='n_base'):
    r=subprocess.run(MYSQL+['-N',db],input=q,capture_output=True,text=True)
    if r.returncode: raise SystemExit('SQL '+r.stderr)
    return [l.split('\t') for l in r.stdout.splitlines()]
def wait(what,f,n=60):
    t=time.time()
    while time.time()-t<n:
        v=f()
        if v: return v
        time.sleep(.3)
    raise SystemExit('等不到：'+what)
def iso(d): return d.astimezone(U).strftime('%Y-%m-%dT%H:%M:%S.000Z')
def now(): return datetime.datetime.now(U)
def otp(ph):
    while True:
        st, x = raw('POST', '/biz/auth/otp/send', {'phone': ph})
        if x.get('code') != 10450: break
        time.sleep(int((re.findall(r'\d+', x['msg']) or [5])[0]) + 1)   # 发得太密，照它说的等
    if x.get('code'): raise SystemExit('发验证码失败 ' + str(x))
    time.sleep(.4)
    return re.findall(r'\[sms-stub\] otp to \S+ = (\d+)', open(LOG, errors='replace').read())[-1]
def ops(): return call('POST','/ops/auth/login',{'username':'admin','password':'admin123'})['token']
def login(ph):
  with OTP: return call('POST','/biz/auth/login',{'grantType':'PHONE_OTP','principal':ph,'agreed':True,'credential':otp(ph)})['token']
class Shop:
    def g(s,p): return call('GET',p,None,s.t,s.st)
    def p(s,p,b=None,**k): return call('POST',p,b or {},s.t,s.st,**k)
    def u(s,p,b): return call('PUT',p,b,s.t,s.st)
    def f(s,x): return f'/biz/x/food/stores/{s.st}{x}'
    def __init__(s,ph,policy,o,cutover=240,price=5000):
        s.o=o; s.ph=ph; s.policy=policy; s.price=price; s.t=login(ph); s.st=None
        d=call('POST','/biz/merchant/store-openings',{'requestNo':uuid.uuid4().hex,'fields':{'storeName':'演练'+policy,'market':'TW','businessTypeCode':'FOOD','hours':'00:00-00:00'}},s.t)
        s.st,s.en=d['storeNo'],d['entityNo']
        sql(f"update mch_entity set status='ACTIVE' where entity_no='{s.en}'")   # SQL：代替支付后台核准
        call('POST',f'/ops/stores/{s.st}/operational-review/decide',{'approved':True,'reason':'rehearse'},o)
        s.model=s.g(f'/biz/stores/{s.st}/features').get('commerceModel')
        s.p('/biz/x/food/store-policy/create',{'timezone':'Asia/Taipei','cutoverMinute':cutover,'effectiveFrom':iso(now()-datetime.timedelta(days=2)),'payPolicy':policy,'capabilities':[],'version':0})
        if policy=='PREPAY':
            sc={'entityNo':s.en,'storeNo':s.st}; n=call('POST','/ops/x/food/store-capability/get',sc,o)
            call('POST','/ops/x/food/store-capability/update',{**sc,'prepayDineIn':True,'prepayDiningMinutes':1,'postpayDeferRetailOrder':False,'version':n['version']},o)
        s.dish(); s.stations(); s.menu()
    def dish(s):
        s.p('/biz/store/categories',{'storeNo':s.st,'items':[{'categoryNo':'CAT140'}]})
        d=s.p('/biz/goods/save',{'categoryNo':'CAT140','title':'演练滷肉饭','skus':[{'optionValues':[],'price':s.price,'stock':0}],'fulfillments':['STORE_PICKUP','DINE_IN']})
        s.G,s.K=d['goodsNo'],d['skus'][0]['skuNo']
        s.u('/biz/goods/skus/pricing-policy',{'goodsNo':s.G,'skuNo':s.K,'promotionEligible':True,'taxClass':'STANDARD','expectedVersion':0})
        s.u(f'/biz/goods/{s.G}/inv-mode',{'mode':'OFF','confirm':True})
        s.p(f'/biz/goods/{s.G}/submit'); call('POST',f'/ops/goods/{s.G}/audit',{'approved':True},s.o); s.p(f'/biz/goods/{s.G}/toggle',{'onSale':True})
        s.u(s.f('/dishes/'+s.G),{'dishKind':'SINGLE','prepSeconds':0,'presentation':{},'measurement':{'unit':'EA','mode':'COUNT','scale':0,'allowedDeviation':0}})
    def stations(s):
        s.routes=[]; dr={}
        for n,r in (('HOT','MAKE'),('PACK','PACK')):
            x=s.p(s.f('/stations'),{'name':n,'stationType':n}); dr[x['configNo']]=x['version']; s.routes.append({'stationNo':x['configNo'],'taskRole':r})
        s.u(s.f('/sku-routes/'+s.K),{'version':s.g(s.f('/sku-routes/'+s.K))['version'],'routes':s.routes})
        for n,v in dr.items(): s.p(s.f(f'/stations/{n}:publish'),{'version':v,'effectiveAt':iso(now()-datetime.timedelta(seconds=2))})
    def menu(s):
        d=s.p(s.f('/menus'),{'name':'演练菜单','menuType':'STANDARD','timezone':'Asia/Taipei','priority':0}); s.mn=d['configNo']; v=d['version']
        for sec in ({'section':'COMPOSITION','categories':[{'name':'饭','sortNo':0,'items':[{'goodsNo':s.G,'sortNo':0,'enabled':True,'skuScope':'EXPLICIT','skuNos':[s.K],'optionMode':'INHERIT','optionGroupNos':[],'skuRecipes':[]}]}]},
                {'section':'CONTEXT','contexts':[{'orderSource':'POS','fulfillment':'DINE_IN'},{'orderSource':'POS','fulfillment':'PICKUP'}]},
                {'section':'SCHEDULE','exceptions':[],'weekSchedules':[{'weekday':i,'startTime':'00:00','endTime':'00:00','endDayOffset':1} for i in range(1,8)]}):
            v=s.u(f'/biz/x/food/menus/{s.mn}/definition',{**sec,'version':v})['menu']['version']
        s.rev=s.p(s.f(f'/menus/{s.mn}:publish'),{'version':v,'effectiveAt':iso(now()-datetime.timedelta(seconds=2))})['publication']['revisionNo']
    def table(s,code='A1'):
        if not hasattr(s,'area'): s.area=s.p('/biz/x/food/table-area/create',{'code':'A','name':'大厅','sortNo':0})['area']['areaNo']
        return s.p(s.f('/tables'),{'areaNo':s.area,'code':code,'name':code,'capacity':4,'sortNo':0})['table']
    def place(s,cart={},extra={},mode=None,ful='DINE_IN'):
        it=s.g(s.f(f'/catalog?orderSource=POS&fulfillment={ful}'))['items'][0]['menuItemNo']
        c=s.p('/biz/x/food/cart/create',{'storeNo':s.st,'orderSource':'POS','fulfillment':ful,**cart})['cart']; v=c['version']
        for r in 'AB':
            v=s.p('/biz/x/food/cart/replace-line',{'cartNo':c['cartNo'],'sourceLineRef':r,'version':v,'line':{'sourceLineRef':r,'menuNo':s.mn,'menuItemNo':it,'menuRevisionNo':s.rev,'goodsNo':s.G,'skuNo':s.K,'qty':1,'selections':[],'bundleChoices':[]}})['version']
        left=300-int(time.time())%300
        if left<20: time.sleep(left+1)
        q=s.p(s.f('/quotes'),{'cartNo':c['cartNo'],'version':v})
        return s.p('/biz/x/food/batch/place',{'storeNo':s.st,'cartNo':c['cartNo'],'version':v,'quoteNo':q['quoteNo'],'confirmationDigest':q['confirmationDigest'],'payMode':mode or s.policy,**extra})
    def tasks(s,b,role=None): return [t for r in s.routes if role in(None,r['taskRole']) for t in s.g(s.f('/kitchen/tasks?stationNo='+r['stationNo']))['records'] if t['batchNo']==b]
    def cook(s,b,kind='DINE_IN'):
        t0=time.time(); wait('进厨房',lambda:len(s.tasks(b,'MAKE'))==2); s.kitchen=time.time()-t0
        for role in ('MAKE','PACK'):
            for st in ('start','ready'):
                for t in s.tasks(b,role): s.p(f"/biz/x/food/tasks/{t['taskNo']}:{st}",{'version':t['version'],'qty':1,'reason':'rehearse'})
        L=[{'foodLineNo':i['foodLineNo'],'qty':1} for i in s.p('/biz/x/food/batch/get',{'batchNo':b})['items']]
        if kind=='PICKUP': s.p('/biz/x/food/batch/confirm-packing',{'batchNo':b,'lines':L,'reason':'rehearse'})
        s.p('/biz/x/food/batch/handover',{'batchNo':b,'kind':kind,'lines':L,'reason':'rehearse'})
    def cash(s,order,amt): return s.p('/biz/payment/offline-records',{'amountMinor':amt,'currency':'TWD','method':'CASH','orderNo':order})


def ver(table, col, no): return int(sql(f"select version from {table} where {col}='{no}'", 'n_industry')[0][0])


def step(what, f):
    """铺数据的一步：没成就说一声，接着铺别的"""
    try: return f()
    except (SystemExit, Exception) as e: print('  铺数据没成：', what, str(e)[:300])


def open_and_trade(ph, policy, o):
    """开店并留下各种状态的单：有做到一半的、有付清的、有等同意的退菜，后面的接口才有真东西可打"""
    s = Shop(ph, policy, o)
    print(policy, '店', s.st)
    step('开班', lambda: s.p('/biz/cash-shift/open', {'deviceShiftId': uuid.uuid4().hex, 'openingMinor': 10000}, h={'X-Device-Id': 'rehearse-1'}))
    def seat(code):
        t = s.table(code)
        return s.p('/biz/x/food/check/open', {'storeNo': s.st, 'tableNos': [t['tableNo']], 'partySize': 2, 'payMode': 'POSTPAY', 'sharingMode': 'EXCLUSIVE', 'seats': [],
                   'tableVersions': [{'tableNo': t['tableNo'], 'version': t['version']}]})['check']['checkNo']
    def dine(code, pay):
        if policy == 'POSTPAY':
            c = seat(code); r = s.place({'checkNo': c})
            if pay:
                s.cook(r['batchNo']); b = s.p('/biz/x/food/checks/checkout', {'checkNo': c}); s.cash(b['storeOrderNo'], b['dueMinor'])
        else:
            r = s.place({}, {'tableNo': s.table(code)['tableNo']})
            if pay: s.cash(r['subOrderNo'], r['amountMinor'])
        if policy == 'POSTPAY' and not pay or policy == 'PREPAY' and pay: wait('进厨房', lambda: len(s.tasks(r['batchNo'], 'MAKE')) == 2)
        return r['batchNo']
    step('付清一桌', lambda: dine('A1', True))
    s.batch = step('做到一半的一桌', lambda: dine('A2', policy == 'PREPAY'))
    step('空桌', lambda: s.table('A3'))
    s.group = step('口味组', lambda: s.p('/biz/x/food/option-group/create', {'storeNo': s.st, 'name': '甜度', 'minQty': 0, 'maxQty': 1})['configNo'])
    step('外带', lambda: s.place({}, {'partyName': '王小姐'}, policy, 'PICKUP'))
    step('等同意的退菜', lambda: s.p(f'/biz/x/food/batches/{s.batch}/business-returns', {'batchVersion': ver('fnb_order_batch', 'batch_no', s.batch), 'reason': 'rehearse',
         'lines': [{'foodLineNo': s.p('/biz/x/food/batch/get', {'batchNo': s.batch})['items'][-1]['foodLineNo'], 'qty': 1}]}))
    return s


PNG = bytes.fromhex('89504e470d0a1a0a0000000d49484452000000010000000108060000001f15c4890000000d49444154789c6360606060000000050001a5f645400000000049454e44ae426082')


def version_of(x, no):
    """回应里编号是 no 的那一段的版本"""
    if isinstance(x, dict):
        if no in x.values() and isinstance(x.get('version'), int): return x['version']
        x = list(x.values())
    if isinstance(x, list): return next((v for v in (version_of(y, no) for y in x) if v is not None), None)


def upload(s):
    """菜品图片：表单上传"""
    b = uuid.uuid4().hex
    body = (f'--{b}\r\nContent-Disposition: form-data; name="file"; filename="a.png"\r\nContent-Type: image/png\r\n\r\n').encode() + PNG + f'\r\n--{b}--\r\n'.encode()
    r = urllib.request.Request(B + '/biz/upload/image', body, {'Content-Type': 'multipart/form-data; boundary=' + b, 'Authorization': 'Bearer ' + s.t, 'X-Store-No': s.st})
    try: x = urllib.request.urlopen(r, timeout=40); st, t = x.status, x.read()
    except urllib.error.HTTPError as e: x = e; st, t = e.code, e.read()
    RID.v = x.headers.get('X-Request-Id')
    return st, json.loads(t or b'{}')


def tour(s, record):
    """桌台、菜单、叫号、预约这些要两张真桌单、版本对得上才走得通，照顺序真做一遍。record 记下每次的回应"""
    def go(path, body):
        RID.v = None; st, j = raw('POST', path, body, s.t, s.st); record('POST', path, st, j, body)
        return j.get('data') or {}
    food = lambda path, **body: go('/biz/x/food/' + path, body)
    cv = lambda c: ver('fnb_check', 'check_no', c)
    tv = lambda t: {'tableNo': t, 'version': ver('fnb_table', 'table_no', t)}
    at = lambda hours: iso(now() + datetime.timedelta(hours=hours))
    st, j = upload(s); record('POST', '/biz/upload/image', st, j, None)
    tables = [s.table('T%d' % i)['tableNo'] for i in range(1, 7)]
    if s.policy == 'POSTPAY':
        def seat(t): return s.p('/biz/x/food/check/open', {'storeNo': s.st, 'tableNos': [t], 'partySize': 2, 'payMode': 'POSTPAY', 'sharingMode': 'EXCLUSIVE', 'seats': [], 'tableVersions': [tv(t)]})['check']['checkNo']
        a, b = seat(tables[0]), seat(tables[1])
        batch = s.place({'checkNo': a})['batchNo']; wait('进厨房', lambda: len(s.tasks(batch, 'MAKE')) == 2)
        l1, l2 = [i['foodLineNo'] for i in s.p('/biz/x/food/batch/get', {'batchNo': batch})['items']]
        food('check/transfer', checkNo=a, version=cv(a), targetTableNos=[tables[2]], reason='rehearse', tableVersions=[tv(tables[0]), tv(tables[2])])
        food('check/gift/create', checkNo=a, version=cv(a), items=[{'foodLineNo': l2}], reason='rehearse')
        gifts = food('gift/list', checkNo=a, page=1, size=20).get('records') or []
        food('check/gift/revoke', checkNo=a, version=cv(a), giftNos=[g['giftNo'] for g in gifts], reason='rehearse')
        food('check/line/split', source={'checkNo': a, 'version': cv(a)}, target={'checkNo': b, 'version': cv(b)}, items=[{'foodLineNo': l1, 'qty': 1}], reason='rehearse')
        c, d = seat(tables[3]), seat(tables[4])
        food('check/merge', source={'checkNo': c, 'version': cv(c)}, target={'checkNo': d, 'version': cv(d)}, reason='rehearse')
        food('table/record/list', checkNo=a, page=1, size=20)
    else:
        r = s.place({}, {'tableNo': tables[0]}); s.cash(r['subOrderNo'], r['amountMinor']); wait('进厨房', lambda: len(s.tasks(r['batchNo'], 'MAKE')) == 2)
        food('table/transfer', fromTableNo=tables[0], fromVersion=tv(tables[0])['version'], toTableNo=tables[1], toVersion=tv(tables[1])['version'], reason='rehearse')
        food('table/record/list', batchNo=r['batchNo'], page=1, size=20)
        food('gift/list', page=1, size=20)
    food('reservation/create', storeNo=s.st, partySize=2, startAt=at(3), endAt=at(5), contactRef='guest', tables=[tv(tables[5])])
    food('sales-restriction/update', storeNo=s.st, skuNo=s.K, mode='SOLD_OUT', reason='rehearse')
    food('notice-rule/save', eventType='DINING_SETTLEMENT_CHANGED', action='NOTIFY', targetKind='CASHIER', template='{tableLabel} 桌已结帐', voice=False, enabled=True, version=0)
    # 口味的选项就是规格值，照 App 的做法：建规格、读回值编号、放进组里发布，再把菜单重新发布
    s.p('/biz/spec-dims', {'name': '甜度', 'labels': ['全糖', '半糖'], 'usageType': 'OPTION'})
    values = [v['valueNo'] for d in s.g('/biz/my-spec-dims') if d['name'] == '甜度' for v in d['values']]
    food('option-group/item/update', groupNo=s.group, version=0, goodsNos=[s.G], selectionRules={'mutexSets': [], 'requires': []},
         items=[{'optionItemNo': uuid.uuid4().hex, 'sourceKind': 'SPEC_VALUE', 'specValueNo': v, 'minQty': 0, 'maxQty': 1, 'defaultQty': 0, 'sortNo': i} for i, v in enumerate(values)])
    g = food('option-group/get', storeNo=s.st, configNo=s.group)
    food('option-group/publish', storeNo=s.st, configNo=s.group, version=g.get('version', 1), effectiveAt=iso(now() - datetime.timedelta(seconds=2)))
    m = food('menu/get', storeNo=s.st, configNo=s.mn); v = version_of(m, s.mn)
    food('menu/definition/update', menuNo=s.mn, version=v, section='CONTEXT', contexts=[{'orderSource': 'POS', 'fulfillment': 'DINE_IN'}, {'orderSource': 'POS', 'fulfillment': 'PICKUP'}])
    m = food('menu/get', storeNo=s.st, configNo=s.mn); v = version_of(m, s.mn)
    food('menu/publish', storeNo=s.st, configNo=s.mn, version=v, effectiveAt=iso(now()))


def daily(s, record):
    """店里每天会做、但参数猜不出来的：停用再启用菜单、改菜发布、员工、号段、报价建单、收款更正、盘点。照 App 送的内容打"""
    hx = lambda: uuid.uuid4().hex
    def go(m, path, body=None, **k):
        RID.v = None; st, j = raw(m, path, body, s.t, s.st, **k); record(m, path.split('?')[0], st, j, body)
        return j.get('data')
    menu = lambda: version_of(s.p('/biz/x/food/menu/get', {'storeNo': s.st, 'configNo': s.mn}), s.mn)
    go('POST', '/biz/x/food/menus/disable', {'menuNo': s.mn, 'version': menu(), 'reason': 'rehearse'})
    go('POST', '/biz/x/food/menu/status/update', {'configNo': s.mn, 'version': menu(), 'status': 'DRAFT', 'reason': 'rehearse'})
    go('POST', '/biz/x/food/menu/publish', {'storeNo': s.st, 'configNo': s.mn, 'version': menu(), 'effectiveAt': iso(now() - datetime.timedelta(seconds=1))})
    go('POST', '/biz/goods/save', {'goodsNo': s.G, 'categoryNo': 'CAT140', 'title': '改名滷肉饭', 'skus': [{'skuNo': s.K, 'optionValues': [], 'price': s.price, 'stock': 0}],
                                   'fulfillments': ['STORE_PICKUP', 'DINE_IN']})
    go('POST', '/biz/goods/publish', {'goodsNo': s.G})
    go('GET', '/biz/order/summary?orderChannel=ONLINE,PLATFORM')
    go('POST', '/biz/number/segment/allocate', {'prefix': 'SH', 'size': 20})
    role = (go('GET', '/biz/role-templates') or {})
    role = next((t for t in (role if isinstance(role, list) else next((v for v in role.values() if isinstance(v, list)), []))), {})   # 新店没有现成角色，照 App 采用样板
    who = go('POST', '/biz/staff', {'accountKind': 'STORE_ONLY', 'displayName': '演练店员', 'storeNo': s.st,
                                    'adoption': {'templateCode': role.get('templateCode'), 'rev': role.get('rev'), 'requestNo': hx()}}) or {}
    no = who.get('mchAccountNo') or (who.get('staff') or {}).get('mchAccountNo')
    go('POST', '/biz/staff/contact', {'mchAccountNo': no, 'loginPhone': '+8869' + str(int(time.time() * 1000))[-8:]})
    go('POST', '/biz/staff/status', {'mchAccountNo': no, 'active': False})
    go('POST', '/biz/staff/status', {'mchAccountNo': no, 'active': True})
    # 柜台建单、盘点要一件记库存的商品
    d = s.p('/biz/goods/save', {'categoryNo': 'CAT140', 'title': '演练瓶装水', 'skus': [{'optionValues': [], 'price': s.price, 'stock': 8}], 'fulfillments': ['STORE_PICKUP']})
    s.p(f"/biz/goods/{d['goodsNo']}/submit"); call('POST', f"/ops/goods/{d['goodsNo']}/audit", {'approved': True}, s.o); s.p(f"/biz/goods/{d['goodsNo']}/toggle", {'onSale': True})
    sku = d['skus'][0]['skuNo']; s.u('/biz/goods/skus/pricing-policy', {'goodsNo': d['goodsNo'], 'skuNo': sku, 'promotionEligible': True, 'taxClass': 'STANDARD', 'expectedVersion': 0})
    lines = [{'kind': 'SKU', 'skuNo': sku, 'quantity': 1, 'unitPriceMinor': s.price}]
    q = go('POST', '/biz/store-order/quote/create', {'clientOrderNo': 'POS-' + hx()[:28], 'currency': 'TWD', 'lines': lines}) or {}
    go('POST', '/biz/store-order/quote/confirm', {**{k: q.get(k) for k in ('quoteNo', 'confirmationDigest', 'clientOrderNo')}, 'lines': lines})
    o = go('POST', '/biz/store-orders', {'clientOrderNo': 'POS-' + hx()[:28], 'channel': 'POS', 'currency': 'TWD', 'orderKind': 'NORMAL', 'lines': lines, 'adjustments': []}) or {}
    cash = {'amountMinor': s.price, 'currency': 'TWD', 'method': 'CASH', 'note': '演练'}
    r = go('POST', '/biz/payment/offline-records', cash) or {}
    go('POST', '/biz/payment/offline-record/void', {'recordNo': r.get('recordNo'), 'reason': 'rehearse', 'expectedVersion': r.get('version')})
    r = go('POST', '/biz/payment/offline-records', {**cash, 'orderNo': o.get('storeOrderNo')}) or {}
    go('POST', '/biz/payment/offline-record/refund', {'recordNo': r.get('recordNo'), 'amountMinor': s.price, 'reason': 'rehearse', 'expectedVersion': r.get('version')})
    day = now().date(); near = datetime.timedelta(1)
    go('GET', f'/biz/payment/offline-records?from={day - near}&to={day + near}&size=1')
    go('POST', '/biz/store-orders/offline-import', {'clientOrderNo': 'OFF-' + hx()[:20], 'localNo': 'A0001', 'deviceId': 'rehearse-1', 'staffId': 'U1', 'staffName': '演练', 'orderedAt': iso(now()),
        'trade': 'RETAIL', 'currency': 'TWD', 'totalMinor': s.price, 'source': 'OFFLINE',
        'lines': [{'skuNo': s.K, 'name': '演练', 'qty': 1, 'unitPriceMinor': s.price, 'discountMinor': 0, 'gift': False, 'taxType': 'TAXABLE'}]}, h={'Idempotency-Key': hx()})
    item = go('GET', '/biz/inventory/item-by-sku?skuNo=' + sku) or {}
    count = go('POST', '/biz/inventory/counts', {'itemIds': [item.get('itemId')]}) or {}
    go('PUT', f"/biz/inventory/count/lines?countNo={count.get('no')}", [{'itemId': item.get('itemId'), 'countedQty': 6, 'reasonCode': 'CHECK'}])
    go('POST', '/biz/inventory/count/post', {'countNo': count.get('no')})
    go('POST', '/biz/inventory/adjust', {'itemId': item.get('itemId'), 'countedQty': 5, 'reasonCode': 'MANUAL'})
    stock = go('POST', '/biz/inventory/inbounds', {'sourceType': 'PURCHASE', 'lines': [{'itemId': item.get('itemId'), 'qty': 3, 'uom': item.get('baseUom') or 'EA', 'unitCostMinor': 100}]}) or {}
    go('POST', '/biz/inventory/inbound/post', {'inboundNo': stock.get('no')})
