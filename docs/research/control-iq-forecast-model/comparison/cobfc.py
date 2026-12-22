"""Does adding the carbs still on board to Harmonic's forecast line make it closer after a carb entry?
Average miss at 30 to 120 minutes, against the line alone and oref0's with-carbs line. Aggregates only."""
import sys;sys.argv=['x']
from cob import *
def score(out,label,kisf=1.,kcr=1.):
    mid=ot[len(ot)//2]
    def preds(t,h):
        r=RW.get(t);o=out.get(t)
        if r is None or o is None or not r['warm'] or o['age'] is None or o['age']>180 or o['bg'] is None:return None
        truth=bg_at(t+h*60)
        if truth is None:return None
        k=h//5;L=r['L'][k-1];c=o['cob'];csf=o['isf']/o['cr'];age=o['age']
        i=bisect.bisect_left(bt,t-225*60);j=bisect.bisect_right(bt,t)
        ins=sum(bol[x][1]*(left((t-bol[x][0])/60)-left((t-bol[x][0])/60+h)) for x in range(i,j))*o['isf']
        oc=O[t].get('cob') or O[t].get('iob');p={'stays put':o['bg'],'line alone':L}
        if oc:p["oref0's with-carbs line"]=oc[min(k,len(oc)-1)]
        for T in (2,3,4):
            a=c*min(1.,h/max(T*60-age,30.))*csf
            p[f'line + carbs over {T} h']=L+a;p[f'line + carbs over {T} h - bolus insulin']=L+a-ins
        a=min(c,max(o['rate'],0.)*h/5)*csf
        p['line + carbs at the rate seen']=L+a;p['line + carbs at the rate seen - bolus insulin']=L+a-ins
        p['line - bolus insulin']=L-ins
        return age,truth,p
    for half,sel in (('first half',[t for t in ot if t<mid]),('second half',[t for t in ot if t>=mid])):
        print(f'== {label}; {half}; readings within three hours after a carb entry')
        for grp,lo,hi in (('all',0,180),('0 to 30 min after',0,30),('30 to 90',30,90),('90 to 180',90,180)):
            if half=='first half' and grp!='all':continue
            acc={}
            for h in (30,60,90,120):
                for t in sel:
                    x=preds(t,h)
                    if x is None or not (lo<=x[0]<hi or (hi==180 and x[0]==180)):continue
                    if "oref0's with-carbs line" not in x[2]:continue
                    for nm,v in x[2].items():acc.setdefault(nm,{}).setdefault(h,[]).append(v-x[1])
            n=len(next(iter(acc.values()))[30]);print(f'  {grp} (n={n}); average miss (and lean) at 30 / 60 / 90 / 120 min')
            for nm,d in acc.items():
                print(f"    {nm:48s} "+'  '.join(f'{np.mean(np.abs(d[h])):5.1f} ({np.mean(d[h]):+5.1f})' for h in (30,60,90,120)))
if __name__=='__main__':
    score(pickle.load(open('cob_out.pkl','rb')),'bolus insulin only')
