"""Can insulin's effect be read off outcomes after his own boluses? 31 days of the store. Aggregates only."""
import sqlite3,bisect,datetime as dt,os
import numpy as np
S=os.environ['HARMONIC_DATA']
db=sqlite3.connect(f'file:{S}/new/harmonic.sqlite?immutable=1',uri=True)
def ts(s):return dt.datetime.strptime(s[:19],'%Y-%m-%d %H:%M:%S').timestamp()
cg=[(ts(t),bg) for t,bg in db.execute('select t,bg from cgm_readings where bg is not null order by t')]
ct=[c[0] for c in cg]
bol=[(ts(t),ins,carbs or 0,isf,desc) for t,ins,carbs,isf,desc in db.execute('select t,insulin,carbs,isf,description from bolus_events where insulin>0 order by t')]
carb=sorted([b[0] for b in bol if b[2]>0]+[ts(t) for t,g in db.execute('select t,grams from carb_entries where grams>0')])
bt=[b[0] for b in bol]
def bg_at(t,tol=240):
    i=bisect.bisect_left(ct,t)
    for j in sorted((i-1,i),key=lambda j:abs(ct[j]-t) if 0<=j<len(ct) else 9e9):
        if 0<=j<len(ct) and abs(ct[j]-t)<=tol:return cg[j][1]
def any_in(lst,a,b):
    i=bisect.bisect_left(lst,a);return i<len(lst) and lst[i]<=b
print('days %.0f, boluses %d, with carbs %d'%((ct[-1]-ct[0])/86400,len(bol),sum(b[2]>0 for b in bol)))
isfs=[b[3] for b in bol if b[3]];print('profile correction factor on boluses: median %.0f'%np.median(isfs))
for H in (120,180,240):
    X=[];Y=[];n_b=0
    for t0,g0 in cg[::3]:
        if any_in(carb,t0-3*3600,t0+H*60):continue
        g1=bg_at(t0+H*60)
        if g1 is None:continue
        i=bisect.bisect_left(bt,t0);u=0.
        while i<len(bt) and bt[i]<=t0+H*60:
            if bt[i]<=t0+20*60:u+=bol[i][1]
            else:u=None;break
            i+=1
        if u is None:continue
        iprev=sum(b[1] for b in bol[bisect.bisect_left(bt,t0-4*3600):bisect.bisect_left(bt,t0)])
        slope=(g0-(bg_at(t0-900) or g0))
        X.append([1,g0-110,slope,iprev,u]);Y.append(g1-g0);n_b+=u>0
    X=np.array(X);Y=np.array(Y)
    co,res,_,_=np.linalg.lstsq(X,Y,rcond=None);r=Y-X@co
    # rough standard error of the units coefficient
    cov=np.linalg.inv(X.T@X)*r.var();se=cov[4,4]**.5
    print(f'{H} min: carb-free windows {len(Y)}, with a bolus in the first 20 min {n_b}; change per unit {co[4]:+.1f} mg/dL (rough standard error {se:.1f}, windows overlap so the true one is larger); per unit of earlier insulin {co[3]:+.1f}')
