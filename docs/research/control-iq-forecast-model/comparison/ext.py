"""Runs the fitted model past 30 minutes and scores it against the readings that followed. Aggregates only."""
import io, contextlib, bisect, statistics as st
from collections import defaultdict
import fc_kf as Q
from fc_kf import *
import fc_kf2
from scipy.linalg import fractional_matrix_power
Q.ucb=fc_kf2.IN['scaled']
r0=[r for r in pickle.load(open('fc_nor.pkl','rb')) if r[0]=='4+3' and r[1]=='none'][0];p=r0[2];C_=r0[3]
Gd,ph,_=runk(p,4,3,N);Sx=np.c_[Gd,ph,np.ones(N)]            # state per cycle: G, D, 4 insulin, 3 carb, 1
Fr,Kr=C_[0].copy(),C_[1].copy();Fr[9]-=110;Kr[9]-=110   # forecasts measured from 110, as the smoothed glucose is
def casc_mat(rates):
    pl=np.exp(-5*np.exp(rates));n=len(pl);M=np.zeros((n,n));m=np.zeros(n)
    for b in range(n+1):
        s=np.zeros(n);u=0.
        if b<n:s[b]=1
        else:u=1.
        x=u;o=np.zeros(n)
        for j in range(n):o[j]=pl[j]*s[j]+(1-pl[j])*x;x=o[j]
        if b<n:M[:,b]=o
        else:m=o
    return M,m
Mi,mi=casc_mat(p[:4]);Mc,mc=casc_mat(p[4:7])
low=np.zeros((8,10));low[0:4,2:6]=np.linalg.matrix_power(Mi,3);low[4:7,6:9]=np.linalg.matrix_power(Mc,3);low[7,9]=1
r=(Fr-Kr[0]*Kr-Kr[2:]@low)/Kr[1]
P3=np.vstack([Kr,r,low])
print('check: 30-minute row rebuilt from two 15-minute steps, largest difference %.2e'%np.abs(P3[0]@P3-Fr).max())
ev=np.linalg.eigvals(P3[:2,:2]);print('glucose and trend carried over 15 minutes (eigenvalues):',np.round(ev,4))
P1=fractional_matrix_power(P3,1/3);print('per-cycle step: imaginary part %.1e, insulin stages differ from the fitted ones by %.1e'%(np.abs(P1.imag).max(),np.abs(P1.real[2:6,2:6]-Mi).max()));P1=P1.real
print('basal above profile per cycle, units: mean %.4f, mean size %.4f'%((bs-pf).mean(),np.abs(bs-pf).mean()))
dev=bs-pf                                                    # basal above profile this cycle, units
def run(steps,mode):
    out=np.zeros(N)
    for i in range(N):
        s=Sx[i].copy()
        for _ in range(steps):
            s=P1@s
            if mode=='rate':s[2:6]+=mi*dev[i]
        out[i]=max(20,s[0]+110)
    return out
# scoring context from score.py
ns={'__file__':'score.py'}
with contextlib.redirect_stdout(io.StringIO()):
    exec(open(ns['__file__']).read().split("def table(")[0],ns)
truth,near,oref,ot=ns['truth'],ns['near'],ns['oref'],ns['ot']
cyc={c['ts']:c for c in ns['cycles']}
bolt=sorted(b[0] for b in B)
def acted(a,b):
    i=bisect.bisect_right(bolt,a);return i<len(bolt) and bolt[i]<=b
def fm(e):
    if not e:return 'n=0'
    a=np.abs(e);return 'n=%4d MAE %5.1f median %5.1f bias %+6.1f'%(len(e),a.mean(),np.median(a),np.mean(e))
for h in (30,45,60,90,120):
    steps=h//5;prof=run(steps,'profile');rate=run(steps,'rate')
    for lab,sel in (('all',None),('no bolus in the window',False)):
        E=defaultdict(list)
        for i in range(91,N):
            c=cyc.get(int(t[i]))
            if c is None:continue
            y=truth(c['based']+h*60)
            if y is None:continue
            if sel is not None and acted(c['based'],c['based']+h*60)!=sel:continue
            o=oref.get(near(ot,c['based'],150))
            if o is None or 'iob' not in o or len(o['iob'])<=steps:continue
            E['glucose stays put'].append(c['bg']-y);E['model, pump at profile rate'].append(prof[i]-y);E['model, pump holds current rate'].append(rate[i]-y)
            E['oref0 insulin only'].append(o['iob'][steps]-y);E['oref0 eventual BG'].append(o['eventualBg']-y)
            if h==30:E['pump logged'].append(c['F']-y)
        print(f'\n== {h} minutes ahead, {lab}')
        for k,v in E.items():print(f'   {k:32s} {fm(v)}')
