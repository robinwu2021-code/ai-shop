"""check.py snap NAME | check.py diff OLD NEW | check.py state"""
from flow import *
import hashlib
T={'mall_order':'id','mall_order_item':'id','mall_order_component':'id','mall_payment_ref':'id','mall_refund':'id','mch_subscription_account':'id','mch_subscription_period':'id',
   'mch_store_end_grant':'id','mch_store_end_grant_revision':None,'mall_fulfillment_task':'id','mch_entity_plan':'id','mch_store':'id','mch_entity':'id'}
SKIP={'updated_at'}
def rows(t):
    cols=[r[0] for r in sql(f"select column_name from information_schema.columns where table_schema='n_base' and table_name='{t}' order by ordinal_position")]
    out={}
    for (j,) in sql("select json_object("+','.join(f"'{c}',`{c}`" for c in cols)+f") from {t}"):
        r=json.loads(j.replace('\\\\','\\')) if '\\' in j else json.loads(j); key=str(r.get('id') or r.get('store_no')+'/'+str(r.get('entitlement_code','')))
        out[key]={k:v for k,v in r.items() if k not in SKIP}
    return out
def pages():
    o={}
    for n in S['stores']:
        no,t=who(n); o[n]={}
        for k,p in {'context':'/biz/store/context?storeNo='+no,'products':f'/biz/stores/{no}/mall/products','subscription':f'/biz/stores/{no}/subscription','orders':f'/biz/stores/{no}/mall/orders','features':f'/biz/stores/{no}/features','plan':'/biz/store/plan-status?storeNo='+no}.items():
            s,b=call('GET',p,t,no); o[n][k]=[s,b.get('code'),b.get('data') if s==200 and b.get('code')==0 else b.get('msg')]
    return o
def state():
    print('writers',sql('select provider,state,count(*) from mall_store_writer group by 1,2 order by 1,2'),'tickets',sql('select count(*) from mall_store_writer_ticket')[0][0],
      'no row',sql("select count(*) from mch_store s where commerce_model='STORE_V1' and not exists(select 1 from mall_store_writer w where w.store_no=s.store_no)")[0][0],
      'no subscription',[r[0] for r in sql("select s.store_no from mch_store s where commerce_model='STORE_V1' and not exists(select 1 from mch_subscription_account a where a.store_no=s.store_no)")],
      'tasks',sql("select task_type,status,count(*) from mall_fulfillment_task group by 1,2 order by 1,2"),
      'accounts per store',sql('select max(c) from (select count(*) c from mch_subscription_account group by store_no) x')[0][0])
def walk(a,b,p=''):
    if isinstance(a,dict) and isinstance(b,dict):
        for k in sorted(set(a)|set(b)): yield from walk(a.get(k,'<none>'),b.get(k,'<none>'),p+'.'+k)
    elif isinstance(a,list) and isinstance(b,list) and len(a)==len(b):
        for i,(x,y) in enumerate(zip(a,b)): yield from walk(x,y,p+f'[{i}]')
    elif a!=b: yield p,str(a)[:70],str(b)[:70]
if __name__=='__main__':
    a=sys.argv
    if a[1]=='state': state()
    if a[1]=='snap': (R/f'snap-{a[2]}.json').write_text(json.dumps({'tables':{t:rows(t) for t in T},'pages':pages()})); state()
    if a[1]=='diff':
        x,y=(json.loads((R/f'snap-{n}.json').read_text()) for n in a[2:4])
        for t in T:
            o,n=x['tables'][t],y['tables'][t]; ch={}
            for k in o.keys()&n.keys():
                for p,u,v in walk(o[k],n[k]): ch.setdefault(p,[]).append(f'{k}:{u}->{v}')
            print(f'{t}: {len(o)} -> {len(n)}, gone {len(o.keys()-n.keys())}, new {len(n.keys()-o.keys())}, changed',{p:(len(v),v[0]) for p,v in ch.items()} or 0)
        agg={}
        for n in x['pages']:
            for p,u,v in walk(x['pages'][n],y['pages'].get(n,{})): agg.setdefault(p,[]).append(f'{n}:{u}->{v}')
        for p,v in agg.items(): print('page',p,len(v),v[0])
        if not agg: print('pages identical')
