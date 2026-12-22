"""His own carb-free correction doses against what each suggester offered just before. Aggregates only."""
import pickle,math,bisect,sqlite3,json,datetime as _dt
import numpy as np
import os;S=os.environ['HARMONIC_DATA']
rows=pickle.load(open('store2.pkl','rb'));rt=[r['t'] for r in rows]
db=sqlite3.connect(f'file:{S}/new/harmonic.sqlite?immutable=1',uri=True)
def ts(s):return int((_dt.datetime.strptime(s[:19],'%Y-%m-%d %H:%M:%S')-_dt.datetime(1970,1,1)).total_seconds())+7*3600
print('profile target equals 110 on every scored reading:',all(r['tgt']==110 for r in rows),'; distinct targets:',len({r['tgt'] for r in rows}))
MAXIOB=10.
def parts(r,a=0):
    on=max(0.,r['iob'] or 0);gap=(min(r['L'][a:])-r['tgt'])/r['isf'] if r['isf']>0 else float('nan')
    return gap,on
def rule(r,a=0):
    if not (r['allowed'] and r['warm']) or r['iob'] is None or not (r['isf']>0) or r['recent'] or r['largest']<=0:return 0.
    gap,on=parts(r,a);u=min(min(gap-on,MAXIOB-on)/2,r['largest']);u=math.floor(u*20)/20;return u if u>=0.05 else 0.
allb=[(ts(t),ins,carbs or 0,opt) for t,ins,carbs,opt in db.execute('select t,insulin,carbs,bolus_options from bolus_events where insulin>0 order by t')]
carbt=sorted([b[0] for b in allb if b[2]>0]+[ts(t) for t,g in db.execute('select t,grams from carb_entries where grams>0')])
def carbs_near(t,w=1200):
    i=bisect.bisect_left(carbt,t-w);return i<len(carbt) and carbt[i]<=t+w
sugg=set()
try:
    for l in open(S+'/new/runs.jsonl'):
        o=json.loads(l)
        if o.get('kind') in ('delivered','deliver') or o.get('event')=='delivered':sugg.add(1)
except Exception:pass
for lab,opts in (('entered on the pump',(0,)),('sent from the phone (may include delivered oref0 suggestions)',(4,))):
    M=[b for b in allb if b[3] in opts and b[2]==0 and not carbs_near(b[0]) and rt[0]+1800<=b[0]<=rt[-1]]
    for cap,nm in ((99,'all sizes'),(2.0,'2 U or less')):
        N=[b for b in M if b[1]<=cap]
        if len(N)<10:print(f'{lab}, {nm}: {len(N)} doses, too few');continue
        hitR=hitO=0;ratR=[];ratO=[];why={'oref0 not allowed to microbolus':0,'insulin on board already covers the gap':0,'forecast lowest point at or under target':0,'model not warmed up or no reading':0,'bolus in the last 3 minutes':0,'under 0.05 U':0};bgs=[];lows=[]
        for tb,ins,_,_ in N:
            j1=bisect.bisect_right(rt,tb);j0=bisect.bisect_left(rt,tb-1800);W=rows[j0:j1]
            if not W:why['model not warmed up or no reading']+=1;continue
            uR=[rule(r) for r in W];uO=[r['smb'] for r in W];last=W[-1];bgs.append(last['bg']);lows.append(min(last['L']))
            if max(uR)>=.05:hitR+=1;ratR.append(max(uR)/ins)
            else:
                gap,on=parts(last)
                if not last['warm'] or last['iob'] is None:why['model not warmed up or no reading']+=1
                elif not last['allowed']:why['oref0 not allowed to microbolus']+=1
                elif last['recent']:why['bolus in the last 3 minutes']+=1
                elif gap<=0:why['forecast lowest point at or under target']+=1
                elif gap-on<0.1:why['insulin on board already covers the gap']+=1
                else:why['under 0.05 U']+=1
            if max(uO)>=.05:hitO+=1;ratO.append(max(uO)/ins)
        n=len(N);print(f"\n{lab}, {nm}: {n} carb-free doses over the span ({n/((rt[-1]-rt[0])/86400):.1f} a day), median size {np.median([b[1] for b in N]):.2f} U; glucose at the reading before: median {np.median(bgs):.0f}; forecast lowest point then: median {np.median(lows):.0f}")
        print(f"   new rule offered in the 30 minutes before: {100*hitR/n:.0f}% (its largest offer was a median {100*np.median(ratR) if ratR else 0:.0f}% of his dose)")
        print(f"   oref0 offered in the 30 minutes before:    {100*hitO/n:.0f}% (median {100*np.median(ratO) if ratO else 0:.0f}% of his dose)")
        print('   when the new rule offered nothing, why (at the last reading before):',{k:v for k,v in why.items() if v})
