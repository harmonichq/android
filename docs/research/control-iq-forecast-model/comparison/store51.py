"""The sizing-rule comparison over the whole oref0 replay (about 51 days), with the model's inputs rebuilt
from the engine's store (readings, boluses, basal against profile). Open loop. Aggregates only."""
import io,contextlib,json,re,math,bisect,sqlite3,datetime as _dt
src=open('loop.py').read().split("# --- 1. the rules")[0]
with contextlib.redirect_stdout(io.StringIO()):exec(src)
import model as M
import os;S=os.environ['HARMONIC_DATA']
db=sqlite3.connect(f'file:{S}/new/harmonic.sqlite?immutable=1',uri=True)
def ts(s):return int((_dt.datetime.strptime(s[:19],'%Y-%m-%d %H:%M:%S')-_dt.datetime(1970,1,1)).total_seconds())+7*3600
O={}
for l in open(S+'/oref-smb.jsonl'):
    o=json.loads(l);O[o['t']]=o
ot=sorted(O);T0=ot[0]-2*86400;T1=ot[-1]+4*3600
cg=[(ts(t),bg) for t,bg in db.execute('select t,bg from cgm_readings where bg is not null order by t') if T0<=ts(t)<=T1]
ct=[c[0] for c in cg]
nmin=(T1-T0)//60+2;devr=np.zeros(nmin);profr=np.full(nmin,np.nan)
for t,dur,rate,prof_ in db.execute('select t,duration_mins,basal_rate,profile_basal_rate from basal_events where duration_mins>0 and basal_rate is not null and profile_basal_rate is not null order by t'):
    a=(ts(t)-T0)//60;b=a+int(round(dur))
    if b<0 or a>=nmin:continue
    a=max(a,0);b=min(b,nmin);devr[a:b]=(rate-prof_)/60.;profr[a:b]=prof_
bol=[(ts(c or t),ins,(carbs or 0)*(ins/req if req else 0)) for t,c,ins,req,carbs in db.execute('select t,completion_t,insulin,requested_insulin,carbs from bolus_events where insulin>0 order by t') if T0<=ts(t)<=T1]
bol.sort();bt=[b[0] for b in bol]
seg=json.loads(db.execute('select segments_json from profile_settings where idp=active_idp order by captured_at desc limit 1').fetchone()[0]);TARGET=float(seg[0][4])
def bg_at(t,tol=150):
    i=bisect.bisect_left(ct,t);best=None
    for j in (i-1,i):
        if 0<=j<len(ct) and abs(ct[j]-t)<=tol and (best is None or abs(ct[j]-t)<abs(ct[best]-t)):best=j
    return None if best is None else cg[best][1]
def num(pat,txt):
    m=re.search(pat,txt);return float(m.group(1)) if m else None
def floor5(u):return math.floor(u*20+1e-9)/20
m=M.Model();rows=[];prev=None;warm=0;e30=[]
for t,bg in cg:
    if prev is None:steps=1
    else:steps=min(60,max(1,round((t-prev)/300)))
    if prev is not None and t-prev>3*3600:m=M.Model();warm=0          # a long gap: start again
    a=((prev if prev else t-300)-T0)//60;b=(t-T0)//60
    d=float(devr[a:b].sum());i0=bisect.bisect_right(bt,prev if prev else t-300);i1=bisect.bisect_right(bt,t)
    ins=d+sum(x[1] for x in bol[i0:i1]);carbs=sum(x[2] for x in bol[i0:i1])
    g,dd,f30,k15=m.cycle([("v",bg,steps)],ins,carbs);warm+=1;prev=t
    if warm<=90 or t not in O:continue
    o=O[t]
    if o.get('error') or 'reason' not in o:continue
    isf=num(r'ISF: ([\d.]+)',o['reason']);cr=num(r'CR: ([\d.]+)',o['reason'])
    if not isf:continue
    fut=[bg_at(t+k*60) for k in range(5,185,5)]
    if sum(v is not None for v in fut)<30:continue
    y30=fut[5];fut=[v for v in fut if v is not None]
    if y30 is not None:e30.append(f30-y30)
    s=np.array([g-110,dd]+m.ins+m.carb+[1.0]);L=[];hold=float(devr[max(b-5,0):b].sum())
    for k in range(24):
        s=P1@s;s[2:6]+=mi*hold;L.append(max(20,s[0]+110))
    pr=profr[b-1] if np.isfinite(profr[b-1]) else None
    if pr is None:continue
    j=bisect.bisect_right(bt,t)-1
    rows.append(dict(t=t,bg=bg,L=L,isf=isf,tgt=TARGET,cr=cr,iob=o.get('iobUnits',0.),cob=o.get('cobGrams',0.),smb=o['smbUnits'],ireq=o.get('insulinReq') or 0.,
        lo3=min(fut),hi2=max(fut[:24]),mean2=float(np.mean(fut[:24])),end2=fut[min(23,len(fut)-1)],largest=floor5(pr*0.5),recent=(t-bt[j])<180 if j>=0 else False,ev=o.get('eventualBg')))
print('cycles scored: %d over %.0f days; store-built 30-minute forecast against the reading that followed: average miss %.1f, bias %+.1f'%(len(rows),(rows[-1]['t']-rows[0]['t'])/86400,np.mean(np.abs(e30)),np.mean(e30)))
MAXIOB=10.
def size(r,need):
    thr=r['tgt']-0.5*(r['tgt']-40)
    if r['recent'] or min(r['L'])<thr or r['bg']<thr:return 0.
    u=floor5(min(need/2,r['largest'],MAXIOB-r['iob']));return u if u>=0.05 else 0.
gap=lambda r,a:(min(r['L'][a:])-r['tgt'])/r['isf']
RULES={
 'oref0 as it runs today':lambda r:r['smb'],
 'A lowest 75-120, nothing more':lambda r:size(r,gap(r,14)),
 'B lowest 30-120, nothing more':lambda r:size(r,gap(r,5)),
 'C lowest 30-120 less insulin on board':lambda r:size(r,gap(r,5)-max(0,r['iob'])),
 'D as C plus carbs on board over carb ratio':lambda r:size(r,gap(r,5)-max(0,r['iob'])+(r['cob']/r['cr'] if r['cr'] else 0)),
 'E lower of B and oref0 insulin required':lambda r:size(r,min(gap(r,5),r['ireq'])),
 'F lower of A and oref0 insulin required':lambda r:size(r,min(gap(r,14),r['ireq'])),
}
base=np.array([r['lo3'] for r in rows]);tg=TARGET
print('all cycles: 3-hour low at or above target %.0f%%, under 70 %.0f%%; 2-hour mean glucose %.0f'%(100*(base>=tg).mean(),100*(base<70).mean(),np.mean([r['mean2'] for r in rows])))
print('\nrule | cycles suggested, runs, units a day if all taken, median | of suggestions: room (3h low stays at or above target after the dose at full correction factor), would go under 70, low anyway | 2h mean glucose after')
days=(rows[-1]['t']-rows[0]['t'])/86400
for nm,f in RULES.items():
    U=np.array([f(r) for r in rows]);mk=U>=0.05
    R=[r for r,k in zip(rows,mk) if k];u=U[mk]
    after=np.array([r['lo3']-x*r['isf'] for r,x in zip(R,u)])
    runs=int(np.sum(mk[1:]&~mk[:-1])+mk[0])
    print(f"{nm:42s} {mk.sum():5d} ({100*mk.mean():2.0f}%) runs {runs:4d} {u.sum()/days:5.1f} U/day median {np.median(u):.2f} | room {100*(after>=tg).mean():3.0f}% under 70 {100*(after<70).mean():3.0f}% low anyway {100*np.mean([r['lo3']<70 for r in R]):3.0f}% | {np.mean([r['mean2'] for r in R]):.0f}")
import pickle;pickle.dump(rows,open('store51.pkl','wb'))
