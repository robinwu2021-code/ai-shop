"""load.py NAME SECONDS STOPFILE: one cash sale at a time, plus a mall quote, recording every answer."""
from flow import *
name=sys.argv[1]; stop=R/(name+'.stop'); out=open(R/(name+'.load'),'w'); i=0
def tick(kind,f):
    t=time.time()
    try: r=f(); s,b=r; good=s==200 and b.get('code')==0; m='' if good else f"{s} {b.get('msg')}"
    except RuntimeError as e: good=False; m=str(e)[:80]
    out.write(f"{t:.2f} {kind} {'ok' if good else 'FAIL'} {time.time()-t:.2f} {m}\n"); out.flush()
def q():
    no,t=who('T00'); return call('GET',f'/biz/stores/{no}/mall/products',t,no)
while not stop.exists():
    i+=1; tick('sale',lambda:sale('A',f'{name}-{i}')); tick('mall',q); time.sleep(.2)
