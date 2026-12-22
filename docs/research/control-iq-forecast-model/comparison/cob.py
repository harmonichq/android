"""Carbs on board worked out from the pump controller's insulin curve (oref0's deviation method on that curve),
against oref0's own, over the 51-day replay. Aggregates only; nothing here prints a reading, dose, time or setting."""
import pickle,math,bisect,sqlite3,json,re,sys,datetime as _dt
import numpy as np
import os;S=os.environ['HARMONIC_DATA']
rows=pickle.load(open('store2.pkl','rb'));RW={r['t']:r for r in rows}
O={}
for l in open(S+'/oref-smb.jsonl'):
    o=json.loads(l);O[o['t']]=o
ot=sorted(O)
db=sqlite3.connect(f'file:{S}/new/harmonic.sqlite?immutable=1',uri=True)
def ts(s):return int((_dt.datetime.strptime(s[:19],'%Y-%m-%d %H:%M:%S')-_dt.datetime(1970,1,1)).total_seconds())+7*3600
T0=ot[0]-8*3600;T1=ot[-1]+4*3600
cg=[(ts(t),bg) for t,bg in db.execute('select t,bg from cgm_readings where bg is not null order by t') if T0<=ts(t)<=T1];ct=[c[0] for c in cg]
def bg_at(t,tol=150):
    i=bisect.bisect_left(ct,t);best=None
    for j in (i-1,i):
        if 0<=j<len(ct) and abs(ct[j]-t)<=tol and (best is None or abs(ct[j]-t)<abs(ct[best]-t)):best=j
    return None if best is None else cg[best][1]
bol=[(ts(t),ins) for t,ins in db.execute('select t,insulin from bolus_events where insulin>0 order by t') if T0<=ts(t)<=T1];bt=[b[0] for b in bol]
# the carbs oref0 was given: entered with a bolus that delivered insulin, and logged on the watch or phone
meals=sorted((ts(t),g) for t,g in db.execute('select t,carbs from bolus_events where carbs>0 and insulin>0 union all select t,grams from carb_entries where grams>0') if ot[0]<=ts(t)<=ot[-1]-6*3600)
mt=[m[0] for m in meals]
nmin=(T1-T0)//60+2;devr=np.zeros(nmin)
for t,dur,rate,prof_ in db.execute('select t,duration_mins,basal_rate,profile_basal_rate from basal_events where duration_mins>0 and basal_rate is not null and profile_basal_rate is not null order by t'):
    a=(ts(t)-T0)//60;b=a+int(round(dur))
    if b<0 or a>=nmin:continue
    devr[max(a,0):min(b,nmin)]=(rate-prof_)/60.
AGE=[0,15,30,45,60,90,120,150,180,220,225];FR=[.99,.92,.78,.62,.48,.27,.14,.07,.03,.005,0.]
def left(m):                                  # share of a bolus still to act, the pump controller's curve
    return 1. if m<0 else (0. if m>=225 else float(np.interp(m,AGE,FR)))
MA=np.arange(0,230)+0.5
def acted(t0,t1,basal):                       # units that acted between two times
    i=bisect.bisect_left(bt,t1-225*60-600);j=bisect.bisect_right(bt,t1)
    u=sum(bol[x][1]*(left((t0-bol[x][0])/60)-left((t1-bol[x][0])/60)) for x in range(i,j))
    if basal:
        e=(t0-T0)//60;d=(t1-t0)/60.
        w=np.interp(MA,AGE,FR,right=0.)-np.interp(MA+d,AGE,FR,right=0.)
        u+=float(devr[e-230:e][::-1]@w)
    return u
def bob(t):
    i=bisect.bisect_left(bt,t-225*60);j=bisect.bisect_right(bt,t);return sum(bol[x][1]*left((t-bol[x][0])/60) for x in range(i,j))
def num(p,s):
    m=re.search(p,s);return float(m.group(1)) if m else None

def run(basal=False,floor=0.,kisf=1.,kcr=1.):
    """One pass over the readings. Returns per reading: our carbs on board, grams absorbed this step, and tallies."""
    tank=[];mi=0;isf=cr=None;out={};hist=[];tal=dict(entered=0.,absorbed=0.,expired=0.,phantom=0.,raw={},net={})
    for n,t in enumerate(ot):
        o=O[t];rs=o.get('reason','')
        isf=(num(r'ISF: ([\d.]+)',rs) or (isf/kisf if isf else None));cr=(num(r'CR: ([\d.]+)',rs) or (cr/kcr if cr else None))
        if isf is None or cr is None:continue
        isf*=kisf;cr*=kcr
        while mi<len(meals) and meals[mi][0]<=t:
            tank.append([meals[mi][0],meals[mi][1],meals[mi][1]]);tal['entered']+=meals[mi][1];tal['raw'][meals[mi][0]]=0.;tal['net'][meals[mi][0]]=0.;mi+=1
        for m in tank:
            if t-m[0]>6*3600 and m[2]>0:tal['expired']+=m[2];m[2]=0.
        tank=[m for m in tank if m[2]>0 or t-m[0]<=6*3600]
        bg=bg_at(t);g=0.;dev=None
        # the change over the last 15 minutes, per 5, as oref0 averages it
        for back in (3,2,1):
            if n-back>=0 and abs((t-ot[n-back])-300*back)<=120:
                b0=bg_at(ot[n-back])
                if bg is not None and b0 is not None:
                    dev=(bg-b0)/back+acted(ot[n-back],t,basal)*isf/back;break
        if dev is not None:
            g=max(dev,0.)*cr/isf
            for tm in tal['raw']:
                if 0<=t-tm<=6*3600:tal['raw'][tm]+=g;tal['net'][tm]+=dev*cr/isf
            live=[m for m in tank if m[2]>0]
            if live:
                take=max(dev,floor)*cr/isf
                for m in live:
                    d=min(take,m[2]);m[2]-=d;take-=d;tal['absorbed']+=d
                    if take<=0:break
            else:tal['phantom']+=g
        cob=sum(m[2] for m in tank);hist.append(g)
        out[t]=dict(cob=cob,g=g,rate=float(np.mean(hist[-6:])),isf=isf,cr=cr,bg=bg,age=(t-tank[-1][0])/60 if tank else None)
    return out,tal

def isolated():
    return [(t,g) for k,(t,g) in enumerate(meals) if (k==0 or t-meals[k-1][0]>6*3600) and (k==len(meals)-1 or meals[k+1][0]-t>6*3600)]
def compare(out,tal,label):
    ours=[];theirs=[]
    for t in ot:
        if t in out and O[t].get('cobGrams') is not None:ours.append(out[t]['cob']);theirs.append(O[t]['cobGrams'])
    a=np.array(ours);b=np.array(theirs);on=(a>0.5)|(b>0.5);d=(a-b)[on]
    print(f'== {label}')
    print(f'  meals {len(meals)}; readings with carbs on board: ours {100*(a>0.5).mean():.0f}%, oref0 {100*(b>0.5).mean():.0f}%')
    print(f'  gap ours-oref0 where either has carbs: median {np.median(d):+.1f} g, typical size {np.median(abs(d)):.1f} g, one in ten above {np.percentile(abs(d),90):.0f} g')
    print(f"  of entered carbs: counted absorbed {100*tal['absorbed']/tal['entered']:.0f}%, dropped at six hours {100*tal['expired']/tal['entered']:.0f}%; rises with nothing entered come to {100*tal['phantom']/tal['entered']:.0f}% of entered grams")
    raw=np.array([tal['raw'][t]/g for t,g in meals if t in tal['raw']])
    print(f'  rise in the six hours after an entry, as a share of what was entered: median {100*np.median(raw):.0f}%; above 100% for {100*(raw>1).mean():.0f}% of entries; under 50% for {100*(raw<.5).mean():.0f}%')
    iso=isolated();print(f'  entries with no other within six hours: {len(iso)}')
    for key,nm in (('raw','rises only'),('net','rises less falls')):
        for hrs_lbl,sel in (('alone',iso),):
            x=np.array([tal[key][t]/g for t,g in sel if t in tal[key]])
            print(f'    alone, six hours after, {nm}, as a share of entered: median {100*np.median(x):.0f}%, middle half {100*np.percentile(x,25):.0f}% to {100*np.percentile(x,75):.0f}%')
    for hrs in (1,2,3,4,5):
        x=[];y=[]
        for tm,g in iso:
            i=bisect.bisect_left(ot,tm+hrs*3600)
            if i<len(ot) and ot[i]-tm-hrs*3600<600 and ot[i] in out and O[ot[i]].get('cobGrams') is not None:x.append(out[ot[i]]['cob']/g);y.append(O[ot[i]]['cobGrams']/g)
        print(f'    {hrs} h after: share still on board, median ours {100*np.median(x):.0f}% oref0 {100*np.median(y):.0f}% (n={len(x)})')
    go=[];gt=[]
    for tm,g in iso:
        a1=b1=360
        for i in range(bisect.bisect_left(ot,tm+600),bisect.bisect_left(ot,tm+6*3600)):
            t=ot[i]
            if t in out and out[t]['cob']<0.05*g and a1==360:a1=(t-tm)/60
            if O[t].get('cobGrams') is not None and O[t]['cobGrams']<0.05*g and b1==360:b1=(t-tm)/60
        go.append(a1);gt.append(b1)
    print(f'    minutes until carbs are gone: median ours {np.median(go):.0f}, oref0 {np.median(gt):.0f}; still some at six hours: ours {100*np.mean(np.array(go)>=360):.0f}%, oref0 {100*np.mean(np.array(gt)>=360):.0f}%')

if __name__=='__main__':
    out,tal=run();pickle.dump(out,open('cob_out.pkl','wb'));compare(out,tal,'bolus insulin only, no floor')
    o2,t2=run(floor=8.);compare(o2,t2,"bolus insulin only, oref0's floor of 8 mg/dL per 5 minutes")
    o3,t3=run(basal=True);pickle.dump(o3,open('cob_out_basal.pkl','wb'));compare(o3,t3,'with basal above or below profile counted, no floor')
    for nm,kw in (('correction factor a fifth higher',dict(kisf=1.2)),('correction factor a fifth lower',dict(kisf=.8)),('carb ratio a fifth higher',dict(kcr=1.2)),('carb ratio a fifth lower',dict(kcr=.8))):
        o4,t4=run(**kw);compare(o4,t4,nm)
