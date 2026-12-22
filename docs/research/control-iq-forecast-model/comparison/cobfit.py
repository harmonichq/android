"""Is there any usable signal? Fit, on the first half, how much of the remaining carbs and of the bolus insulin still to act
to add to the line at each horizon; score on the second half. And how far counting basal moves carbs on board."""
import sys;sys.argv=['x']
from cob import *
out=pickle.load(open('cob_out.pkl','rb'));ob=pickle.load(open('cob_out_basal.pkl','rb'))
a=np.array([out[t]['cob'] for t in ot if t in out and t in ob]);b=np.array([ob[t]['cob'] for t in ot if t in out and t in ob]);on=(a>.5)|(b>.5)
print(f'counting basal moves carbs on board by a typical {np.median(abs(a-b)[on]):.1f} g, one in ten above {np.percentile(abs(a-b)[on],90):.0f} g; median shift {np.median((b-a)[on]):+.1f} g')
mid=ot[len(ot)//2]
for h in (30,60,90,120):
    X=[];Y=[];H=[];base=[]
    for t in ot:
        r=RW.get(t);o=out.get(t)
        if r is None or o is None or not r['warm'] or o['age'] is None or o['age']>180 or o['bg'] is None:continue
        truth=bg_at(t+h*60)
        if truth is None:continue
        L=r['L'][h//5-1];csf=o['isf']/o['cr']
        i=bisect.bisect_left(bt,t-225*60);j=bisect.bisect_right(bt,t)
        ins=sum(bol[x][1]*(left((t-bol[x][0])/60)-left((t-bol[x][0])/60+h)) for x in range(i,j))*o['isf']
        X.append([o['cob']*csf,-ins,1.]);Y.append(truth-L);H.append(t>=mid);base.append(truth-o['bg'])
    X=np.array(X);Y=np.array(Y);H=np.array(H);base=np.array(base)
    w,*_=np.linalg.lstsq(X[~H],Y[~H],rcond=None);res=Y[H]-X[H]@w
    w2,*_=np.linalg.lstsq(X[~H][:,2:],Y[~H],rcond=None)
    print(f'{h:3d} min: share of the carbs effect to add {w[0]:+.2f}, of the insulin effect {w[1]:+.2f}; second-half miss: line alone {np.mean(abs(Y[H])):.1f}, line shifted by a constant {np.mean(abs(Y[H]-w2[0])):.1f}, line with fitted shares {np.mean(abs(res)):.1f}, stays put {np.mean(abs(base[H])):.1f}; link between remaining carbs and the line\'s miss r={np.corrcoef(X[H][:,0],Y[H])[0,1]:+.2f}')
