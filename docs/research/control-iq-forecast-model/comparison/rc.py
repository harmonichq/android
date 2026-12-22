"""Loop's retrospective correction on Harmonic's line: how far glucose now sits from the 30-minute forecast made 30 minutes ago,
carried forward (rising to its full size by 60 minutes, as Loop's linear decay over an hour integrates). Average miss, both periods."""
import pickle,bisect,sqlite3,datetime as _dt
import numpy as np
import os;S=os.environ['HARMONIC_DATA']
db=sqlite3.connect(f'file:{S}/new/harmonic.sqlite?immutable=1',uri=True)
def ts(s):return int((_dt.datetime.strptime(s[:19],'%Y-%m-%d %H:%M:%S')-_dt.datetime(1970,1,1)).total_seconds())+7*3600
carbt=sorted([ts(t) for t, in db.execute('select t from bolus_events where carbs>0 and insulin>0')]+[ts(t) for t, in db.execute('select t from carb_entries')])
def run(pk,label):
    rows=pickle.load(open(pk,'rb'));rt=[r['t'] for r in rows]
    def near(t):
        k=bisect.bisect_left(rt,t-150);return rows[k] if k<len(rows) and abs(rows[k]['t']-t)<=150 else None
    D=[]
    for r in rows:
        p=near(r['t']-1800)
        if p is None or not (r['warm'] and p['warm']):continue
        d=r['bg']-p['L'][5];i=bisect.bisect_right(carbt,r['t']);since=(r['t']-carbt[i-1])/60 if i else 1e9
        flat=None
        for h in (30,60,90,120):
            f=near(r['t']+h*60)
            if f is None:break
        else:
            D.append((since,d,r,[near(r['t']+h*60)['bg'] for h in (30,60,90,120)]))
    print(f'== {label}: {len(D)} readings scored')
    for grp,lo,hi in (('all',0,1e12),('within 1.5 h of carbs',0,90),('1.5 to 4 h after carbs',90,240),('over 4 h after',240,1e12)):
        G=[x for x in D if lo<=x[0]<hi];
        if not G:continue
        print(f'  {grp} (n={len(G)}); average miss (lean) at 30 / 60 / 90 / 120 min')
        for nm,gain in (('line alone',0.),('line + half the correction',.5),('line + the full correction',1.)):
            out=[]
            for k,h in enumerate((30,60,90,120)):
                e=np.array([x[2]['L'][h//5-1]+gain*x[1]*min(1.,(h/60)*(2-h/60) if h<60 else 1.)-x[3][k] for x in G]);out.append(f'{np.mean(abs(e)):5.1f} ({np.mean(e):+5.1f})')
            print(f'    {nm:28s} '+'  '.join(out))
run('store2.pkl','November and December');run('store_ja.pkl','July and August')
