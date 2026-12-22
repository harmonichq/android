"""Fits nothing new: applies the research note's stop / lower / raise rules, checks them against the dose the pump
recorded each cycle, then steps the forecast model forward with those rules closing the loop. Aggregates only."""
import io, contextlib, bisect, math
from collections import defaultdict
import fc_kf as Q
from fc_kf import *
import fc_kf2
from scipy.linalg import fractional_matrix_power
exec(open('ext.py').read().split("dev=bs-pf")[0].split('"""',2)[2].replace("print(","(lambda *a,**k:None)("))   # state Sx, step P1, cascade input mi, rows
AGE=[0,15,30,45,60,90,120,150,180,220,225];FR=[.99,.92,.78,.62,.48,.27,.14,.07,.03,.005,0.]
def curve(m):
    if m>=225:return 0.
    j=bisect.bisect_right(AGE,m)-1;return FR[j]+(FR[j+1]-FR[j])*(m-AGE[j])/(AGE[j+1]-AGE[j])
CUR=[curve(5*k+2.5) for k in range(46)]
uall=Q.uins                                   # units above profile per cycle, boluses included
prof=A('prof')/1000.;a1=A('a1')/1000.;a0=A('a0')/1000.;Xlog=A('X');cf=A('k5').astype(float)
bb=np.array([c['b'] for c in C]);tdi=bb[:,2].astype(float);lowf=bb[:,3]/200.;sleepw=bb[:,4]/200.;thr=bb[:,5].astype(float)
def xterm(hist):                              # hist: newest last
    return max(0.,sum(u*CUR[k] for k,u in enumerate(reversed(hist[-46:]))))
def risk(F):
    if F>=112.5 or F<=0:return 0.
    return 10*(1.509*(math.log(F)**1.084-5.381))**2
def decide(F,K,X,pr,cfv,tdiv,thrv,g):
    """Returns (units of basal this cycle, state name)."""
    if K<70:return 0.,'stop'
    if F<112.5:
        r=pr/(1+2.5*risk(F));return (0. if r<0.1 else r)/12,'lower'
    if F>thrv and cfv>0:
        need=(min(F-thrv,90)/cfv-X)/6;top=(1.5 if (g>=180 and X<1.0) else 1.0)*tdiv/288
        ex=min(max(need,0.),top)
        return pr/12+math.floor(ex*1000)/1000,('raise' if ex>0 else 'profile')
    return pr/12,'profile'
# --- 1. the rules against what the pump recorded
ns={'__file__':'score.py'}
with contextlib.redirect_stdout(io.StringIO()):
    exec(open(ns['__file__']).read().split("def table(")[0],ns)
truth,near,oref,ot,state_at=ns['truth'],ns['near'],ns['oref'],ns['ot'],ns['state_at']
cyc={c['ts']:c for c in ns['cycles']}
NAMES={0:'holding profile',1:'raising',2:'lowering',3:'stopped',4:'not in control'}
print('units check (medians): profile U/h %.2f, cycle dose U %.3f, CF field %.0f, TDI field %.0f, threshold %.0f, X %.2f'%(np.median(prof),np.median(a1),np.median(cf),np.median(tdi),np.median(thr),np.median(Xlog)))
res=defaultdict(list);conf=defaultdict(int)
for i in range(91,N-1):
    if not np.isfinite(K[i]):continue
    stt=state_at(int(t[i])+200)
    if stt is None:continue
    u,name=decide(F[i],K[i],Xlog[i],prof[i],cf[i],tdi[i],thr[i],k3[i])
    # the dose recorded in the NEXT cycle's record is the one this decision commanded
    for lag,lab in ((0,'same record'),(1,'next record')):
        res[(lab,NAMES[stt])].append(u-a1[i+lag])
    conf[(NAMES[stt],name)]+=1
for lab in ('same record','next record'):
    print(f'\nrule dose minus recorded dose, units per cycle ({lab}):')
    for nm in NAMES.values():
        e=np.abs(res[(lab,nm)])
        if len(e):print(f'   pump state {nm:16s} n={len(e):4d} median {np.median(e):.4f} p90 {np.percentile(e,90):.4f} within 0.002: {100*(e<=.002).mean():3.0f}%')
print('\nrule says (columns) against pump state (rows):')
cols=['profile','raise','lower','stop']
for nm in NAMES.values():print(f'   {nm:16s}',{c:conf[(nm,c)] for c in cols})

# --- 2. the closed loop: the pump's forecast feeds its own rule, the rule's dose feeds the next step
xc=np.array([xterm(list(uall[:i+1])) for i in range(N)])
print('\ninsulin term rebuilt from deliveries against the logged one: median difference %.3f U'%np.median(np.abs(xc-Xlog)[91:]))
bolt=sorted(b[0] for b in B)
HS=(6,9,12,18,24)
def sim(i,auto):
    s=Sx[i].copy();hist=list(uall[:i+1]);out={};tot=0.;nb=0
    j0=bisect.bisect_right(bolt,t[i])-1;since=(t[i]-bolt[j0])/60 if j0>=0 else 999
    off=Xlog[i]-xc[i]                         # keep the logged term's level at the start
    for step in range(1,25):
        Fv=max(20,Fr@s+110);Kv=max(20,Kr@s+110);X=max(0.,xterm(hist)+off*CUR[min(step,45)]/CUR[0])
        u,_=decide(Fv,Kv,X,prof[i],cf[i],tdi[i],thr[i],s[0]+110)
        dv=u-prof[i]/12
        if auto and Fv>=180 and thr[i]>=150 and since>=60 and cf[i]>0:
            amt=0.6*((Fv-110)/cf[i]-X)
            if amt>=0.05:dv+=amt;since=0;nb+=1
        since+=5;tot+=dv;hist.append(dv)
        s=P1@s;s[2:6]+=mi*dv
        if step in HS:out[step]=max(20,s[0]+110)
    return out,tot,nb
R={a:[sim(i,a) if i>90 else None for i in range(N)] for a in (False,True)}
dev=bs-pf
def hold(i,steps):
    s=Sx[i].copy()
    for _ in range(steps):s=P1@s;s[2:6]+=mi*dev[i]
    return max(20,s[0]+110)
def fm(e):
    if not e:return 'n=0'
    a=np.abs(e);return 'n=%4d MAE %5.1f median %5.1f bias %+6.1f'%(len(e),a.mean(),np.median(a),np.mean(e))
def acted(a,b):
    k=bisect.bisect_right(bolt,a);return k<len(bolt) and bolt[k]<=b
for h in (30,45,60,90,120):
    steps=h//5
    for lab,sel in (('all',None),('no bolus in the window',False)):
        E=defaultdict(list)
        for i in range(91,N):
            c=cyc.get(int(t[i]))
            if c is None:continue
            y=truth(c['based']+h*60)
            if y is None or (sel is not None and acted(c['based'],c['based']+h*60)!=sel):continue
            o=oref.get(near(ot,c['based'],150))
            if o is None or 'iob' not in o or len(o['iob'])<=steps:continue
            E['glucose stays put'].append(c['bg']-y);E['model, pump holds its rate'].append(hold(i,steps)-y)
            E['model, pump responds (basal only)'].append(R[False][i][0][steps]-y);E['model, pump responds (with auto bolus)'].append(R[True][i][0][steps]-y)
            E['oref0 insulin only'].append(o['iob'][steps]-y)
        print(f'\n== {h} minutes ahead, {lab}')
        for k,v in E.items():print(f'   {k:40s} {fm(v)}')
tb=[r[1] for r in R[False][91:]];ta=[r[1] for r in R[True][91:]];nb=[r[2] for r in R[True][91:]]
print('\nsimulated two hours, basal only: insulin against profile, units: mean %+.2f, p10 %+.2f, p90 %+.2f'%(np.mean(tb),np.percentile(tb,10),np.percentile(tb,90)))
print('with auto bolus: mean %+.2f; cycles whose two hours include an auto bolus: %.0f%%'%(np.mean(ta),100*np.mean(np.array(nb)>0)))
# what the pump really delivered against profile over the same two hours
real=[float(uall[i+1:i+25].sum()) for i in range(91,N-25)];realb=[float((bs-pf)[i+1:i+25].sum()) for i in range(91,N-25)]
print('really delivered against profile over the next two hours: all insulin mean %+.2f, basal only mean %+.2f'%(np.mean(real),np.mean(realb)))
sb=np.array(tb[:len(realb)]);rb=np.array(realb)
print('simulated against real basal-against-profile over two hours: correlation %.2f, mean gap %+.2f U, typical gap %.2f U'%(np.corrcoef(sb,rb)[0,1],(sb-rb).mean(),np.median(np.abs(sb-rb))))

# --- 3. where the raise rule misses
print('\nraise rule, by condition (rule dose minus recorded, units per cycle):')
G=defaultdict(list)
for i in range(91,N-1):
    if not np.isfinite(K[i]) or state_at(int(t[i])+200)!=1:continue
    u,_=decide(F[i],K[i],Xlog[i],prof[i],cf[i],tdi[i],thr[i],k3[i]);e=abs(u-a1[i])
    j=bisect.bisect_right(bolt,t[i])-1;rec=j>=0 and t[i]-bolt[j]<3600
    top=(1.5 if (k3[i]>=180 and Xlog[i]<1.0) else 1.0)*tdi[i]/288
    G['asleep threshold (under 150)' if thr[i]<150 else 'awake threshold'].append(e)
    G['within an hour after a bolus' if rec else 'no bolus in the last hour'].append(e)
    G['at the top rate' if u-prof[i]/12>=math.floor(top*1000)/1000-1e-9 else 'below the top rate'].append(e)
for k,v in G.items():v=np.array(v);print(f'   {k:30s} n={len(v):3d} median {np.median(v):.4f} p90 {np.percentile(v,90):.4f} within 0.002: {100*(v<=.002).mean():3.0f}%')
