"""Candidate sizing rules reading the extended forecast, against oref0's own suggestion, cycle by cycle,
scored by what glucose did after. Open loop: nothing here was delivered. Aggregates only."""
import io,contextlib,json,re,math,bisect
src=open('loop.py').read().split("# --- 1. the rules")[0]
with contextlib.redirect_stdout(io.StringIO()):exec(src)
ns={'__file__':'score.py'}
with contextlib.redirect_stdout(io.StringIO()):exec(open(ns['__file__']).read().split("def table(")[0],ns)
truth,near=ns['truth'],ns['near'];cyc={c['ts']:c for c in ns['cycles']}
EPOCH_2008=1199145600;PHX=7*3600
import sqlite3
_seg=json.loads(sqlite3.connect('file:'+__import__('os').environ['HARMONIC_DATA']+'/new/harmonic.sqlite?immutable=1',uri=True).execute('select segments_json from profile_settings where idp=active_idp order by captured_at desc limit 1').fetchone()[0])
TARGET=float(_seg[0][4]);assert len({x[4] for x in _seg})==1
O={}
for l in open(__import__('os').environ['HARMONIC_DATA']+'/oref-smb.jsonl'):
    o=json.loads(l);O[o['t']-EPOCH_2008-PHX]=o
ot=sorted(O)
dev=bs-pf
def line(i):
    s=Sx[i].copy();out=[]
    for k in range(24):
        s=P1@s;s[2:6]+=mi*dev[i];out.append(max(20,s[0]+110))
    return out                                   # 5..120 minutes
def num(pat,txt):
    m=re.search(pat,txt);return float(m.group(1)) if m else None
bolt=sorted(b[0] for b in B)
def floor5(u):return math.floor(u*20+1e-9)/20
rows=[]
for i in range(91,N):
    c=cyc.get(int(t[i]))
    if c is None:continue
    o=O.get(near(ot,c['based'],150))
    if o is None or o.get('error') or 'reason' not in o:continue
    isf=num(r'ISF: ([\d.]+)',o['reason']);tgt=TARGET;cr=num(r'CR: ([\d.]+)',o['reason'])
    if not isf or not tgt:continue
    fut=[truth(c['based']+m*60) for m in range(5,185,5)]
    if sum(v is not None for v in fut)<30:continue
    fut=[v for v in fut if v is not None]
    L=line(i);j=bisect.bisect_right(bolt,t[i])-1
    rows.append(dict(bg=c['bg'],L=L,isf=isf,tgt=tgt,cr=cr,iob=o.get('iobUnits',0.),cob=o.get('cobGrams',0.),smb=o['smbUnits'],ireq=o.get('insulinReq') or 0.,
        lo3=min(fut),end3=fut[-1],mean2=float(np.mean(fut[:24])),largest=floor5(prof[i]*0.5),recent=(t[i]-bolt[j])<180 if j>=0 else False,ev=o.get('eventualBg')))
print('cycles scored:',len(rows))
MAXIOB=10.
def size(r,need):
    thr=r['tgt']-0.5*(r['tgt']-40)                 # oref0's own threshold
    if r['recent'] or min(r['L'])<thr or r['bg']<thr:return 0.
    u=min(need/2,r['largest'],MAXIOB-r['iob']);u=floor5(u)
    return u if u>=0.05 else 0.
RULES={
 'oref0 as it runs today':lambda r:r['smb'],
 'A lowest 75-120, nothing more':lambda r:size(r,(min(r['L'][14:])-r['tgt'])/r['isf']),
 'B lowest 30-120, nothing more':lambda r:size(r,(min(r['L'][5:])-r['tgt'])/r['isf']),
 'C lowest 30-120 less insulin on board':lambda r:size(r,(min(r['L'][5:])-r['tgt'])/r['isf']-max(0,r['iob'])),
 'D as C plus carbs on board over carb ratio':lambda r:size(r,(min(r['L'][5:])-r['tgt'])/r['isf']-max(0,r['iob'])+(r['cob']/r['cr'] if r['cr'] else 0)),
 'E lower of B and oref0 own insulin required':lambda r:size(r,min((min(r['L'][5:])-r['tgt'])/r['isf'],r['ireq'])),
}
print('\nper rule: cycles with a suggestion; total units; then of those suggestions:')
print('  wanted = glucose stayed above target for the next 3 hours even after this dose at the full correction factor')
print('  under target = this dose at the full correction factor would have put the 3-hour low under target; low = under 70')
for nm,f in RULES.items():
    U=np.array([f(r) for r in rows]);m=U>=0.05
    if not m.any():print(f'{nm:44s} never suggests');continue
    R=[r for r,k in zip(rows,m) if k];u=U[m]
    after=np.array([r['lo3']-x*r['isf'] for r,x in zip(R,u)]);tg=np.array([r['tgt'] for r in R])
    already=np.array([r['lo3']<70 for r in R])
    runs=int(np.sum(m[1:]&~m[:-1])+m[0])
    print(f"{nm:44s} cycles {m.sum():4d} ({100*m.mean():2.0f}%) runs {runs:3d} units if every one taken {u.sum():6.1f} median {np.median(u):.2f} | wanted {100*(after>=tg).mean():3.0f}% under target {100*(after<tg).mean():3.0f}% low {100*(after<70).mean():3.0f}% (low anyway, with no dose: {100*already.mean():3.0f}%) | 2h mean glucose after {np.mean([r['mean2'] for r in R]):.0f}")
allm=np.array([r['lo3'] for r in rows]);print('\nall cycles: 3-hour low under 70 in %.0f%%; 3-hour low above target in %.0f%%'%(100*(allm<70).mean(),100*np.mean([r['lo3']>=r['tgt'] for r in rows])))
