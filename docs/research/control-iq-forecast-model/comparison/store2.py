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
caps=[(ts(c),json.loads(j)) for c,j in db.execute('select captured_at,segments_json from profile_settings where idp=active_idp order by captured_at')]
capt=[c[0] for c in caps]
def target_at(t):
    i=max(bisect.bisect_right(capt,t)-1,0);segs=caps[i][1];mod=((t-7*3600)%86400)//60
    cur=segs[0]
    for sg in segs:
        if sg[0]<=mod:cur=sg
    return float(cur[4])
print('profile captures in the span: %d; distinct targets: %d'%(sum(T0<=c<=T1 for c in capt),len({target_at(t) for t in ot[::50]})))
m=M.Model();rows=[];prev=None;warm=0;skipped=0
for t,bg in cg:
    steps=1 if prev is None else min(60,max(1,round((t-prev)/300)))
    if prev is not None and t-prev>3*3600:m=M.Model();warm=0
    a=((prev if prev else t-300)-T0)//60;b=(t-T0)//60
    d=float(devr[a:b].sum());i0=bisect.bisect_right(bt,prev if prev else t-300);i1=bisect.bisect_right(bt,t)
    ins=d+sum(x[1] for x in bol[i0:i1]);carbs=sum(x[2] for x in bol[i0:i1])
    g,dd,f30,k15=m.cycle([("v",bg,steps)],ins,carbs);warm+=1;prev=t
    if t not in O:continue
    o=O[t];fut=[bg_at(t+k*60) for k in range(5,185,5)]
    if sum(v is not None for v in fut)<30:skipped+=1;continue
    fut=[v for v in fut if v is not None]
    s=np.array([g-110,dd]+m.ins+m.carb+[1.0]);L=[]
    for k in range(24):
        s=P1@s;L.append(max(20,s[0]+110))                      # pump at profile rate, as ordered
    pr=profr[b-1] if np.isfinite(profr[b-1]) else None
    rs=o.get('reason','');isf=num(r'ISF: ([\d.]+)',rs);mg=num(r'minGuardBG (-?[\d.]+)',rs);tgt=target_at(t);thr=tgt-0.5*(tgt-40)
    j=bisect.bisect_right(bt,t)-1
    allowed=(not o.get('error')) and isf and mg is not None and mg>=thr and 'SMB disabled' not in rs and bg>thr
    rows.append(dict(t=t,bg=bg,L=L,isf=isf or float('nan'),tgt=tgt,iob=o.get('iobUnits'),smb=o.get('smbUnits',0.) if not o.get('error') else 0.,allowed=bool(allowed),warm=warm>90,
        lo3=min(fut),mean2=float(np.mean(fut[:24])),largest=(pr or 0)*0.5,recent=(t-bt[j])<180 if j>=0 else False))
print('readings scored: %d over %.0f days (left out for too few later readings: %d); oref0 allowed to microbolus on %.0f%%'%(len(rows),(rows[-1]['t']-rows[0]['t'])/86400,skipped,100*np.mean([r['allowed'] for r in rows])))
MAXIOB=10.
def rule(r,a,order='cap-then-halve'):
    if not (r['allowed'] and r['warm']) or r['iob'] is None or not (r['isf']>0) or r['recent'] or r['largest']<=0:return 0.
    on=max(0.,r['iob']);need=(min(r['L'][a:])-r['tgt'])/r['isf']-on
    if order=='cap-then-halve':u=min(min(need,MAXIOB-on)/2,r['largest'])
    else:u=min(need/2,r['largest'],MAXIOB-on)
    u=math.floor(u*20)/20;return u if u>=0.05 else 0.
import pickle;pickle.dump(rows,open('store2.pkl','wb'))
mid=rows[len(rows)//2]['t'];H={'first half':[r for r in rows if r['t']<mid],'second half':[r for r in rows if r['t']>=mid],'all':rows}
def show(nm,R,f):
    U=np.array([f(r) for r in R]);mk=U>=0.05;days=(R[-1]['t']-R[0]['t'])/86400
    S=[r for r,k in zip(R,mk) if k];u=U[mk];after=np.array([r['lo3']-x*r['isf'] for r,x in zip(S,u)]);tg=np.array([r['tgt'] for r in S])
    runs=int(np.sum(mk[1:]&~mk[:-1])+mk[0])
    print(f"   {nm:34s} readings {100*mk.mean():4.1f}%  runs/day {runs/days:4.1f}  units/day if all taken {u.sum()/days:5.1f}  median {np.median(u):.2f} | room {100*(after>=tg).mean():3.0f}%  would go under 70 {100*(after<70).mean():4.1f}%")
    return mk
for h,R in H.items():
    base=np.array([r['lo3'] for r in R]);print(f"\n{h}: {len(R)} readings; 3-hour low at or above target {100*np.mean([r['lo3']>=r['tgt'] for r in R]):.0f}%, under 70 {100*(base<70).mean():.0f}%")
    mo=show('oref0 as it runs today',R,lambda r:r['smb'])
    for a,lab in ((0,'5 to 120'),(5,'30 to 120'),(14,'75 to 120')):
        mk=show('ordered rule, lowest '+lab,R,lambda r:rule(r,a))
        if a==0:
            only=mo&~mk;print(f"      where only oref0 suggested: {only.sum()} readings, 3-hour low at or above target in {100*np.mean([r['lo3']>=r['tgt'] for r,k in zip(R,only) if k]):.0f}%, under 70 in {100*np.mean([r['lo3']<70 for r,k in zip(R,only) if k]):.0f}%")
            show('  same, halve before the cap',R,lambda r:rule(r,0,'halve-first'))
