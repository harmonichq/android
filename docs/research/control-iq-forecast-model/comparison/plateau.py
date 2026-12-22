"""His case: past the spike, one and a half to four hours after carbs, glucose flat and well above target.
How often each suggester offers, how much, and what glucose then did. Aggregates only."""
import pickle,math,bisect,sqlite3,json,re,sys,datetime as _dt
import numpy as np
import os;S=os.environ['HARMONIC_DATA']
db=sqlite3.connect(f'file:{S}/new/harmonic.sqlite?immutable=1',uri=True)
def ts(s):return int((_dt.datetime.strptime(s[:19],'%Y-%m-%d %H:%M:%S')-_dt.datetime(1970,1,1)).total_seconds())+7*3600
allb=[(ts(t),ins,carbs or 0,opt) for t,ins,carbs,opt in db.execute('select t,insulin,carbs,bolus_options from bolus_events where insulin>0 order by t')];abt=[b[0] for b in allb]
entries=sorted(ts(t) for t,g in db.execute('select t,grams from carb_entries'))
carbt=sorted([b[0] for b in allb if b[2]>0]+entries)
AGE=[0,15,30,45,60,90,120,150,180,220,225];FR=[.99,.92,.78,.62,.48,.27,.14,.07,.03,.005,0.]
def run(pk,jl,label):
    rows=pickle.load(open(pk,'rb'));rt=[r['t'] for r in rows];O={}
    for l in open(S+'/'+jl):
        o=json.loads(l);O[o['t']]=o
    ix={r['t']:k for k,r in enumerate(rows)}
    for r in rows:
        o=O[r['t']];rs=o.get('reason','');thr=r['tgt']-0.5*(r['tgt']-40)
        r['ok']=(not o.get('error')) and o.get('eventualBg') is not None and r['isf']>0 and 'SMB disabled' not in rs and r['bg']>thr
        i=bisect.bisect_left(abt,r['t']-225*60);j=bisect.bisect_right(abt,r['t'])
        r['bob']=sum(allb[x][1]*float(np.interp((r['t']-allb[x][0])/60,AGE,FR)) for x in range(i,j))
        i=bisect.bisect_right(carbt,r['t']);r['since']=(r['t']-carbt[i-1])/60 if i else 1e9
    def rule(r):
        if not (r['ok'] and r['warm']) or r['iob'] is None or r['recent'] or r['largest']<=0:return 0.
        low=min(r['L']);thr=r['tgt']-0.5*(r['tgt']-40)
        if not low>=thr:return 0.
        on=r['bob'];u=min(min((low-r['tgt'])/r['isf']-on,10.-max(0.,r['iob']))/2,r['largest']);u=math.floor(u*20)/20;return u if u>=.05 else 0.
    def later(r,mins):
        k=bisect.bisect_left(rt,r['t']+mins*60-150);return rows[k]['bg'] if k<len(rows) and abs(rows[k]['t']-r['t']-mins*60)<=450 else None
    def flat(r):
        k=ix[r['t']]
        return k>=3 and abs(rows[k-3]['t']-(r['t']-900))<=200 and -10<=r['bg']-rows[k-3]['bg']<=5
    sel=[r for r in rows if 90<=r['since']<=240 and r['bg']>=r['tgt']+30 and flat(r) and r['warm']]
    # one per stretch: a new episode after 60 minutes without one
    ep=[];last=-1e12
    for r in sel:
        if r['t']-last>3600:ep.append(r)
        last=r['t']
    days=(rows[-1]['t']-rows[0]['t'])/86400
    print(f'== {label}: {len(rows)} readings over {days:.0f} days; readings in his case {len(sel)} ({100*len(sel)/len(rows):.1f}%), in {len(ep)} stretches ({len(ep)/days:.1f} a day)')
    gap=np.array([(r['bg']-r['tgt'])/r['isf'] for r in sel]);print(f"   gap to target at the correction factor: median {np.median(gap):.1f} U; bolus insulin still acting: median {np.median([r['bob'] for r in sel]):.1f} U; Largest (one offer's cap): median {np.median([r['largest'] for r in sel]):.2f} U")
    for nm,f in (('oref0',lambda r:r['smb']),('rule',rule)):
        U=np.array([f(r) for r in sel]);mk=U>=.05
        hit=sum(any(f(x)>=.05 for x in rows[ix[e['t']]:bisect.bisect_right(rt,e['t']+1800)]) for e in ep)
        print(f"   {nm:6s} offers on {100*mk.mean():3.0f}% of those readings, median {np.median(U[mk]) if mk.any() else 0:.2f} U; offers within 30 min of the start of {100*hit/len(ep):3.0f}% of stretches")
    def what(R,lab):
        if not R:return
        lo=np.array([r['lo3'] for r in R]);b2=[later(r,120) for r in R];b2=np.array([x for x in b2 if x is not None]);tg=np.array([r['tgt'] for r in R])
        resc=np.mean([bisect.bisect_right(entries,r['t']+3*3600)>bisect.bisect_right(entries,r['t']) for r in R])
        own=np.mean([any(b[3] in (0,4) and b[2]==0 for b in allb[bisect.bisect_right(abt,r['t']):bisect.bisect_right(abt,r['t']+7200)]) for r in R])
        print(f"   {lab} (n={len(R)}): two hours on, median {np.median(b2):.0f}, still 30 or more above target {100*np.mean(b2>=tg[0]+30):.0f}%; lowest in three hours under 70: {100*np.mean(lo<70):.0f}%; rescue carbs logged within three hours {100*resc:.0f}%; he gave a carb-free bolus within two hours {100*own:.0f}%")
    what(ep,'what followed, per stretch')
    what([e for e in ep if rule(e)>=.05],'  where the rule offered at the start')
    what([e for e in ep if rule(e)<.05],'  where it did not')
    why={}
    for e in ep:
        if rule(e)>=.05:continue
        thr=e['tgt']-0.5*(e['tgt']-40)
        k=('oref0 did not reach its decision or refused' if not e['ok'] else 'insulin on board unknown or a bolus in the last 3 minutes' if e['iob'] is None or e['recent'] else 'our forecast goes under the low line' if not min(e['L'])>=thr else 'bolus insulin still acting covers the gap' if (min(e['L'])-e['tgt'])/e['isf']-e['bob']<.1 else 'near Max on board or under 0.05 U')
        why[k]=why.get(k,0)+1
    print('   no offer at the start, by reason:',why)
run('store2.pkl','oref-smb.jsonl','November and December')
run('store_ja.pkl','oref-julaug.jsonl','July and August')
