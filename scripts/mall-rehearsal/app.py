#!/usr/bin/env python3
"""start/stop the rehearsal processes: app.py start old|new|plat [key=value...]; app.py stop NAME [-9]"""
import json,os,signal,subprocess,sys,time,urllib.request
from pathlib import Path
R=Path(os.environ['REHEARSAL_DIR'])
r=lambda n:(R/n).read_text().strip()
DB='jdbc:mysql://127.0.0.1:3599/%s?useSSL=false&allowPublicKeyRetrieval=true&characterEncoding=UTF-8&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true'
HOST='http://127.0.0.1:18480'; PLAT='http://127.0.0.1:18481'
JAVA=subprocess.run(['/usr/libexec/java_home','-v','21'],capture_output=True,text=True).stdout.strip()+'/bin/java'
def ds(p,db,user='root',pw=None): return {p+'.url':DB%db,p+'.username':user,p+'.password':pw or r('db.pass'),p+'.driver-class-name':'com.mysql.cj.jdbc.Driver'}
def shop(old):
    c={'server.address':'127.0.0.1','server.port':18480,'spring.profiles.active':'api,ops','logging.file.name':str(R/'x.log'),
     **ds('spring.datasource','n_base'),'spring.flyway.enabled':False,'spring.sql.init.mode':'never',**ds('shop.datasources.service','n_service'),
     **ds('shop.datasources.common61','n_base'),'shop.modules.common.datasource':'common61','shop.modules.platform.datasource':'common61','shop.modules.member-marketing.datasource':'common61','shop.modules.industry.datasource':'common61','shop.master-data.common-dictionary-enabled':True,
     'neargo.secret.env':'SANDBOX','neargo.secret.datasource.share-primary':True,
     'neargo.secret.master-keys':[{'alias':'local-pay','namespace':'PAY','material':r('acc.key'),'active':True}],
     'shop.auth.token-store':'db','shop.sms.stub':True,'shop.pay.stub':True,'shop.auth.otp.fixed':'123456','shop.otp.rate-limit':False,'shop.ops.auth.second-factor':'off','shop.seed.enabled':True,
     'shop.services.targets.PAY':'http://127.0.0.1:9','shop.nacos.enabled':False,'shop.nacos.register.enabled':False,
     'shop.outbox.pump.enabled':False,'shop.invoice.delivery.local-worker':False,'shop.invoice.stub.enabled':True,
     'shop.inventory.enabled':False,'inventory.enabled':False,'shop.inventory.stock-authority':'PLATFORM','shop.food.enabled':False,
     'shop.beauty.enabled':False,'shop.storage.root':str(R/'storage'),'shop.staff.default-password':'Reh-Staff-7','shop.mail.otp-stub-allowed':True,
     'shop.notify.cred-key':'A'*43+'=','shop.merchant.registration-markets':'CN,TW',
     'shop.capabilities.onboarding-v2':True,'shop.capabilities.plan-confirmation':True,
     'commerce.enabled':True,'commerce.store-creation.enabled':True,'commerce.catalog.enabled':True,'commerce.access.active-key-id':'local','commerce.access.keys.local':r('acc.key'),
     'commerce.mall.enabled':True,'commerce.mall.http.enabled':True,'commerce.mall.http.buyer.enabled':True,'commerce.mall.http.operator.enabled':True,
     'commerce.mall.payment.enabled':True,'commerce.mall.offline.enabled':True,'commerce.mall.refund.enabled':True,
     'commerce.mall.payment.mode':'ZERO_ONLY','commerce.mall.payment.routes':'INTERNAL:ZERO','commerce.mall.payment.platform-merchant-no':'platform','commerce.mall.offline.profile-no':'bank',
     'shop.modules.mall.datasource':'platform','shop.modules.foundation.datasource':'platform',
     'shop.commerce.mall.handover.enabled':True,'shop.commerce.mall.handover.tokens.rehearsal':r('op.tok')}
    if not old: c.update({'shop.services.targets.PLATSTORE':PLAT,'shop.commerce.mall.gateway-signing-key':r('k1'),'shop.commerce.mall.host-signing-key':r('k2')})
    return c
def plat():
    p=r('plat.pass')
    c={'server.address':'127.0.0.1','server.port':18481,'spring.profiles.active':'store-trade','shop.nacos.enabled':False,
     'platstore.gateway.signing-key':r('k1'),'platstore.trade.host-signing-key':r('k2'),'platstore.trade.host-url':HOST,
     **ds('spring.datasource','n_base','platstore',p),'platstore.trade.recovery.enabled':False,'platstore.trade.recovery.delay-ms':3000,
     'commerce.mall.payment.platform-merchant-no':'platform','commerce.mall.payment.routes':'INTERNAL:ZERO','commerce.mall.offline.profile-no':'bank','platstore.catalog.enabled':True}
    for k in ('platstore.trade.mall.jdbc-url','platstore.trade.foundation.jdbc-url','platstore.catalog.foundation-url'): c[k]=DB%'n_base'
    for k in ('platstore.trade.mall.','platstore.trade.foundation.','platstore.catalog.foundation-'): c[k+'username']='platstore'; c[k+'password']=p
    return c
def jar(n): return {'old':R/'old.jar','new':R/'new.jar','plat':R/'plat.jar'}[n]
def alive(pid):
    try: os.kill(pid,0); return subprocess.run(['ps','-o','stat=','-p',str(pid)],capture_output=True,text=True).stdout.strip()[:1] not in ('Z','')
    except OSError: return False
def main(a):
    n=a[1]; pidf=R/(n+'.pid'); log=R/(n+'.out')
    if a[0]=='start':
        c=plat() if n=='plat' else shop(n=='old')
        c['logging.file.name']=str(R/(n+'.applog'))
        for kv in a[2:]:
            k,v=kv.split('=',1); c[k]=v
        env=dict(os.environ,SPRING_APPLICATION_JSON=json.dumps(c)); t=time.time()
        p=subprocess.Popen([JAVA,'-Xmx1g','-Duser.timezone=UTC','-jar',str(jar(n))],env=env,stdout=open(log,'a'),stderr=subprocess.STDOUT,cwd=R,start_new_session=True)
        pidf.write_text(str(p.pid)); base=PLAT if n=='plat' else HOST
        while time.time()-t<180:
            if p.poll() is not None: print(n,'EXITED'); return 1
            try:
                s=urllib.request.urlopen(base+('/actuator/health'),timeout=2).status
                print(f'{n} up {time.time()-t:.1f}s'); return 0
            except urllib.error.HTTPError as e:
                if e.code in (401,403,404) : print(f'{n} answering {e.code} {time.time()-t:.1f}s'); return 0
            except OSError: pass
            time.sleep(.3)
        print('timeout'); return 1
    pid=int(pidf.read_text()); t=time.time()
    if alive(pid): os.kill(pid,signal.SIGKILL if '-9' in a else signal.SIGTERM)
    while alive(pid) and time.time()-t<60: time.sleep(.1)
    print(n,'stopped',f'{time.time()-t:.1f}s',alive(pid))
import urllib.error
sys.exit(main(sys.argv[1:]))
