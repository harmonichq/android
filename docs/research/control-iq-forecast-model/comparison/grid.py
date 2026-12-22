"""How much insulin on board to take off, and whether oref0's own low-forecast refusal is kept: suggestion quality
on the held-out half against the share of his own carb-free pump corrections that had an offer first. Aggregates only."""
import pickle,math,bisect,sqlite3,json,re,datetime as _dt
import numpy as np
import os;S=os.environ['HARMONIC_DATA']
rows=pickle.load(open('store2.pkl','rb'));rt=[r['t'] for r in rows]
O={}
for l in open(S+'/oref-smb.jsonl'):
    o=json.loads(l);O[o['t']]=o
for r in rows:
    o=O[r['t']];rs=o.get('reason','');thr=r['tgt']-0.5*(r['tgt']-40)
    r['jumpok']=(not o.get('error')) and r['isf']>0 and 'SMB disabled' not in rs and r['bg']>thr      # everything but its low-forecast refusal
db=sqlite3.connect(f'file:{S}/new/harmonic.sqlite?immutable=1',uri=True)
def ts(s):return int((_dt.datetime.strptime(s[:19],'%Y-%m-%d %H:%M:%S')-_dt.datetime(1970,1,1)).total_seconds())+7*3600
allb=[(ts(t),ins,carbs or 0,opt) for t,ins,carbs,opt in db.execute('select t,insulin,carbs,bolus_options from bolus_events where insulin>0 order by t')]
carbt=sorted([b[0] for b in allb if b[2]>0]+[ts(t) for t,g in db.execute('select t,grams from carb_entries where grams>0')])
def carbs_near(t,w=1200):
    i=bisect.bisect_left(carbt,t-w);return i<len(carbt) and carbt[i]<=t+w
MAN=[b for b in allb if b[3]==0 and b[2]==0 and not carbs_near(b[0]) and rt[0]+1800<=b[0]<=rt[-1]]
def rule(r,k,gate):
    ok=r['allowed'] if gate=='all' else r['jumpok']
    if not (ok and r['warm']) or r['iob'] is None or not (r['isf']>0) or r['recent'] or r['largest']<=0:return 0.
    on=max(0.,r['iob']);low=min(r['L']);thr=r['tgt']-0.5*(r['tgt']-40)
    if gate!='all' and low<thr:return 0.                                   # our own forecast under the threshold
    u=min(min((low-r['tgt'])/r['isf']-k*on,10.-on)/2,r['largest']);u=math.floor(u*20)/20;return u if u>=0.05 else 0.
mid=rows[len(rows)//2]['t'];R2=[r for r in rows if r['t']>=mid];days=(R2[-1]['t']-R2[0]['t'])/86400
def line(nm,f):
    U=np.array([f(r) for r in R2]);mk=U>=.05;Sg=[r for r,x in zip(R2,mk) if x];u=U[mk]
    after=np.array([r['lo3']-x*r['isf'] for r,x in zip(Sg,u)]);tg=np.array([r['tgt'] for r in Sg])
    hit=0
    for tb,ins,_,_ in MAN:
        W=rows[bisect.bisect_left(rt,tb-1800):bisect.bisect_right(rt,tb)]
        hit+=bool(W) and max(f(r) for r in W)>=.05
    print(f"{nm:58s} readings {100*mk.mean():4.1f}%  units/day {u.sum()/days:5.1f} | room {100*(after>=tg).mean():3.0f}%  under 70 {100*(after<70).mean():4.1f}% | offered before his correction {100*hit/len(MAN):3.0f}%")
print(f'held-out half; his carb-free pump corrections over the whole span: {len(MAN)}')
line('oref0 as it runs today',lambda r:r['smb'])
for gate,gl in (('all','all oref0 refusals kept'),('jump','oref0 jump and sensor refusals kept, low check on our forecast')):
    for k in (1.0,0.75,0.5,0.25,0.0):
        line(f'{gl}; on board x {k}',lambda r,k=k,gate=gate:rule(r,k,gate))

# variant: take off, in full, only insulin from boluses (his, automatic, delivered suggestions) still acting
AGE=[0,15,30,45,60,90,120,150,180,220,225];FR=[.99,.92,.78,.62,.48,.27,.14,.07,.03,.005,0.]
def curve(m):
    if m>=225:return 0.
    j=bisect.bisect_right(AGE,m)-1;return FR[j]+(FR[j+1]-FR[j])*(m-AGE[j])/(AGE[j+1]-AGE[j])
abt=[b[0] for b in allb]
for r in rows:
    i=bisect.bisect_left(abt,r['t']-225*60);j=bisect.bisect_right(abt,r['t'])
    r['bob']=sum(allb[x][1]*curve((r['t']-allb[x][0])/60) for x in range(i,j))
def rule_b(r):
    if not (r['allowed'] and r['warm']) or r['iob'] is None or not (r['isf']>0) or r['recent'] or r['largest']<=0:return 0.
    on=max(0.,r['iob']);u=min(min((min(r['L'])-r['tgt'])/r['isf']-r['bob'],10.-on)/2,r['largest']);u=math.floor(u*20)/20;return u if u>=0.05 else 0.
print('median bolus insulin still acting %.2f U against oref0 on board %.2f U'%(np.median([r['bob'] for r in rows]),np.median([r['iob'] for r in rows if r['iob'] is not None])))
line('all oref0 refusals kept; bolus insulin still acting, in full',rule_b)
