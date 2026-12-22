"""One Loop input per reading, from the engine's store: 10 h of glucose and carbs, 16 h of insulin, the pump profile in force.
Loop's own defaults except: suspend threshold = the rule's low threshold, so both hold back at the same glucose."""
import pickle,sqlite3,json,bisect,sys,datetime as _dt
import os;S=os.environ['HARMONIC_DATA']
db=sqlite3.connect(f'file:{S}/new/harmonic.sqlite?immutable=1',uri=True)
def ts(s):return int((_dt.datetime.strptime(s[:19],'%Y-%m-%d %H:%M:%S')-_dt.datetime(1970,1,1)).total_seconds())+7*3600
def iso(e):return _dt.datetime.utcfromtimestamp(e).strftime('%Y-%m-%dT%H:%M:%SZ')
G=[(ts(t),bg) for t,bg in db.execute('select t,bg from cgm_readings where bg>38 order by t')];gt=[g[0] for g in G]
B=[(ts(t),ins) for t,ins in db.execute('select t,insulin from bolus_events where insulin>0 order by t')];bt=[b[0] for b in B]
BA=[(ts(t),dur,rate) for t,dur,rate in db.execute('select t,duration_mins,basal_rate from basal_events where duration_mins>0 and basal_rate is not null order by t')];bat=[b[0] for b in BA]
C=sorted([(ts(t),c) for t,c in db.execute('select t,carbs from bolus_events where carbs>0 and insulin>0')]+[(ts(t),g) for t,g in db.execute('select t,grams from carb_entries where grams>0')]);ct=[c[0] for c in C]
caps=[(ts(c),json.loads(j)) for c,j in db.execute('select captured_at,segments_json from profile_settings where idp=active_idp order by captured_at')];capt=[c[0] for c in caps]
def segs(t):
    i=bisect.bisect_right(capt,t)-1;return caps[max(i,0)][1]
def sched(seg,a,b,col):
    out=[];day=(a-7*3600)//86400*86400+7*3600-86400          # local midnight before a, as epoch
    while day<b:
        for k,s in enumerate(seg):
            st=day+s[0]*60;en=day+(seg[k+1][0]*60 if k+1<len(seg) else 86400)
            if en>a and st<b:out.append((max(st,a),min(en,b),float(s[col])))
        day+=86400
    return out
def one(t):
    seg=segs(t);a0=t-16*3600;a=t-30*3600;b=t+8*3600
    cur=[s for s in seg if s[0]*60<=((t-7*3600)%86400)][-1];tgt=float(cur[4])
    val=lambda col:[dict(startDate=iso(x),endDate=iso(y),value=v) for x,y,v in sched(seg,a,b,col)]
    doses=[dict(type='bolus',startDate=iso(x),endDate=iso(x),volume=u) for x,u in B[bisect.bisect_left(bt,a0):bisect.bisect_right(bt,t)]]
    doses+=[dict(type='basal',startDate=iso(x),endDate=iso(min(x+int(d*60),t)),volume=r*min(d*60,t-x)/3600) for x,d,r in BA[bisect.bisect_left(bat,a0):bisect.bisect_left(bat,t)] if t>x]
    doses.sort(key=lambda d:d['startDate'])
    return dict(predictionStart=iso(t),
        glucoseHistory=[dict(date=iso(x),value=v) for x,v in G[bisect.bisect_left(gt,t-10*3600):bisect.bisect_right(gt,t)]],
        doses=doses,carbEntries=[dict(date=iso(x),grams=g,absorptionTime=10800) for x,g in C[bisect.bisect_left(ct,t-10*3600):bisect.bisect_right(ct,t)]],
        basal=val(1),sensitivity=val(2),carbRatio=val(3),
        target=[dict(startDate=iso(x),endDate=iso(y),lowerBound=v,upperBound=v) for x,y,v in sched(seg,a,b,4)],
        suspendThreshold=tgt-0.5*(tgt-40),maxBolus=10,maxBasalRate=4*max(s[1] for s in seg),
        recommendationInsulinType='novolog',recommendationType='automaticBolus')
for pk,out in (('store2.pkl','loop-nd.in.jsonl'),('store_ja.pkl','loop-ja.in.jsonl')):
    rows=pickle.load(open(pk,'rb'))
    with open(f'{S}/loop-run/{out}','w') as f:
        for r in rows:f.write(json.dumps(one(r['t']))+'\n')
    print(out,len(rows))
