"""Drives the rehearsal over HTTP. State (tokens, stores, orders) is kept in state.json."""
import json,os,subprocess,sys,threading,time,urllib.error,urllib.request,uuid
from pathlib import Path
R=Path(os.environ['REHEARSAL_DIR']); BASE='http://127.0.0.1:18480'; SF=R/'state.json'
S=json.loads(SF.read_text()) if SF.exists() else {'tokens':{},'stores':{},'orders':{}}
save=lambda:SF.write_text(json.dumps(S,indent=1))
def call(m,p,token=None,store=None,body=None,key=None,timeout=40):
    h={'Content-Type':'application/json'}
    if token: h['Authorization']='Bearer '+token
    if store: h['X-Store-No']=store
    if key: h['Idempotency-Key']=key
    q=urllib.request.Request(BASE+p,method=m,headers=h,data=None if body is None else json.dumps(body).encode())
    try:
        with urllib.request.urlopen(q,timeout=timeout) as r: s,t=r.status,r.read()
    except urllib.error.HTTPError as e: s,t=e.code,e.read()
    except OSError as e: return 0,{'msg':str(e)}
    try: return s,json.loads(t)
    except ValueError: return s,{'msg':t[:200].decode(errors='replace')}
def ok(r):
    s,b=r
    if s!=200 or b.get('code')!=0: raise RuntimeError(f'{s} {str(b)[:400]}')
    return b['data']
def sql(q):
    p=(R/'db.pass').read_text().strip()
    return [l.split('\t') for l in subprocess.run(['docker','exec','-i','-e','MYSQL_PWD='+p,'mall-rehearsal-mysql','mysql','-uroot','-N','-B','n_base','-e',q],capture_output=True,text=True,check=True).stdout.splitlines()]
def login(phone):
    if phone not in S['tokens']:
        ok(call('POST','/biz/auth/otp/send',body={'phone':phone}))
        S['tokens'][phone]=ok(call('POST','/biz/auth/login',body={'grantType':'PHONE_OTP','principal':phone,'agreed':True,'credential':'123456','marketCode':'TW'}))['token']; save()
    return S['tokens'][phone]
def opened(name,phone):
    t=login(phone)
    d=ok(call('POST','/biz/merchant/store-openings',t,body={'requestNo':'REH-'+name,'fields':{'storeName':'Reh '+name,'businessTypeCode':'RETAIL'}}))
    S['stores'][name]={'no':d['storeNo'],'phone':phone}; save(); return d['storeNo']
def who(n): s=S['stores'][n]; return s['no'],S['tokens'][s['phone']]
def context(n): no,t=who(n); return call('GET','/biz/store/context?storeNo='+no,t,no)
def products(n): no,t=who(n); return call('GET',f'/biz/stores/{no}/mall/products',t,no)
def quote(n):
    no,t=who(n); sku=ok(products(n))['products'][0]['skus'][0]
    return ok(call('POST',f'/biz/stores/{no}/mall/quotes',t,no,{'currency':'TWD','lines':[{'skuVersionNo':sku['sku']['skuVersionNo'],'quantity':1}]}))['quoteNo']
def order(n,q,req): no,t=who(n); return call('POST',f'/biz/stores/{no}/mall/orders',t,no,{'quoteNo':q,'requestNo':req})
def buy(n,req): o=ok(order(n,quote(n),req)); S['orders'].setdefault(n,[]).append(o['orderNo']); save(); return o
def sale(n,tag):
    """A counter sale paid in cash: the part of the product that must not notice the switch."""
    no,t=who(n)
    s,b=call('POST','/biz/store-orders',t,no,{'clientOrderNo':tag,'channel':'POS','currency':'TWD','lines':[{'kind':'CUSTOM','quantity':1,'unitPriceMinor':100,'name':'x','taxType':'TAXABLE'}]},'c-'+tag)
    if s!=200 or b.get('code')!=0: return s,b
    o=b['data']
    return call('POST','/biz/payment/offline-records',t,no,{'orderNo':o['storeOrderNo'],'method':'CASH','amountMinor':100,'currency':'TWD'},'p-'+tag)
