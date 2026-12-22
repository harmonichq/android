"""Rescue carbs he did log, over the whole store: how many, when, against how many lows, and what followed. Aggregates only."""
import sqlite3,bisect,datetime as _dt,collections
import numpy as np
import os;S=os.environ['HARMONIC_DATA']
db=sqlite3.connect(f'file:{S}/new/harmonic.sqlite?immutable=1',uri=True)
def ts(s):return int((_dt.datetime.strptime(s[:19],'%Y-%m-%d %H:%M:%S')-_dt.datetime(1970,1,1)).total_seconds())
cg=[(ts(t),bg) for t,bg in db.execute('select t,bg from cgm_readings where bg is not null order by t')];ct=[c[0] for c in cg]
def at(t,tol=450):
    i=bisect.bisect_left(ct,t);b=None
    for j in (i-1,i):
        if 0<=j<len(ct) and abs(ct[j]-t)<=tol and (b is None or abs(ct[j]-t)<abs(ct[b]-t)):b=j
    return None if b is None else cg[b][1]
def window(t0,t1):return [cg[i][1] for i in range(bisect.bisect_left(ct,t0),bisect.bisect_right(ct,t1))]
ent=[(ts(t),g,src,t[:7]) for t,g,src in db.execute("select t,grams,source from carb_entries order by t")]
bolc=[(ts(t),c,t[:7]) for t,c in db.execute('select t,carbs from bolus_events where carbs>0 and insulin>0')]
print('readings span days: %.0f; carb entries logged outside a bolus: %d (with grams %d); carbs entered with a bolus: %d'%((ct[-1]-ct[0])/86400,len(ent),sum(e[1] is not None for e in ent),len(bolc)))
# low episodes: first reading under 70 after 60 minutes at or above it
lows=[];last=-1e12
for t,bg in cg:
    if bg<70:
        if t-last>3600:lows.append(t)
        last=t
allc=sorted([e[0] for e in ent]+[b[0] for b in bolc]);et=sorted(e[0] for e in ent)
def near(lst,t,a,b):
    i=bisect.bisect_left(lst,t-a);return i<len(lst) and lst[i]<=t+b
by=collections.OrderedDict()
for t in lows:
    m=_dt.datetime.utcfromtimestamp(t).strftime('%Y-%m');d=by.setdefault(m,[0,0,0]);d[0]+=1;d[1]+=near(et,t,45*60,30*60);d[2]+=near(allc,t,45*60,30*60)
print('month: lows | with a logged carb entry from 45 min before to 30 after | with any carbs logged then | carb entries that month')
cnt=collections.Counter(e[3] for e in ent)
for m,d in by.items():print(f'  {m}: {d[0]:3d} | {d[1]:3d} ({100*d[1]/d[0]:3.0f}%) | {d[2]:3d} ({100*d[2]/d[0]:3.0f}%) | {cnt.get(m,0)}')
T=sum(d[0] for d in by.values());print(f'  all: {T} lows; logged entry near {sum(d[1] for d in by.values())} ({100*sum(d[1] for d in by.values())/T:.0f}%)')
# the logged entries: which look like rescue or pre-emptive carbs, and what followed
res=[]
for t,g,src,m in ent:
    b=at(t);b15=at(t-900);nxt=window(t,t+1800)
    if b is None:continue
    falling=b15 is not None and b-b15<=-5
    kind='treating a low' if b<70 else ('heading low' if (b<100 and falling) or (nxt and min(nxt)<75) else 'other')
    res.append((kind,g,b,at(t+1800),at(t+3600),at(t+5400),min(window(t,t+7200) or [b]),max(window(t,t+7200) or [b]),src))
print('logged entries by what glucose was doing:',dict(collections.Counter(r[0] for r in res)),'; by source:',dict(collections.Counter((r[0],r[8]) for r in res)))
for kind in ('treating a low','heading low','other'):
    R=[r for r in res if r[0]==kind and r[1]];
    if not R:continue
    g=np.array([r[1] for r in R]);print(f'== {kind}: {len(R)} with grams; grams median {np.median(g):.0f}, middle half {np.percentile(g,25):.0f} to {np.percentile(g,75):.0f}')
    for lab,k in (('30 min',3),('60 min',4),('90 min',5)):
        d=np.array([r[k]-r[2] for r in R if r[k] is not None]);pg=np.array([(r[k]-r[2])/r[1] for r in R if r[k] is not None])
        print(f'   change by {lab}: median {np.median(d):+.0f} mg/dL, per gram {np.median(pg):+.1f} (middle half {np.percentile(pg,25):+.1f} to {np.percentile(pg,75):+.1f})')
    print(f'   in the two hours after: went under 70 (again) {100*np.mean([r[6]<70 for r in R]):.0f}%, under 54 {100*np.mean([r[6]<54 for r in R]):.0f}%, over 180 {100*np.mean([r[7]>180 for r in R]):.0f}%, over 250 {100*np.mean([r[7]>250 for r in R]):.0f}%')
