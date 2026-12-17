import os,sys; from pathlib import Path
L=[l.split(' ',4) for l in (Path(os.environ['REHEARSAL_DIR'])/(sys.argv[1]+'.load')).read_text().splitlines()]; t0=float(L[0][0])
for k in('sale','mall'):
    x=[l for l in L if l[1]==k]; f=[l for l in x if l[2]=='FAIL']
    runs=[]
    for l in x:
        if l[2]=='FAIL':
            if runs and runs[-1][3]: runs[-1][1]=float(l[0]); runs[-1][2].add(l[4])
            else: runs.append([float(l[0]),float(l[0]),{l[4]},True])
        elif runs: runs[-1][3]=False
    print(k,len(x),'failed',len(f),[f"{a-t0:.1f}-{b-t0:.1f}s {sorted(m)}" for a,b,m,_ in runs])
