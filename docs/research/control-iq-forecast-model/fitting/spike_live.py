"""Spike for ticket 175: does the model keep its accuracy with only what the app knows when a reading arrives?"""
import json
import fc_kf as Q
from fc_kf import *
import fc_kf2
SC=fc_kf2.IN['scaled'];Q.ucb=SC
r0=[r for r in pickle.load(open('fc_nor.pkl','rb')) if r[0]=='4+3' and r[1]=='none'][0];p=r0[2];C_=r0[3];nu,nc=4,3
use=(np.arange(N)>90)&test
def score(lab):
    Gd,ph,g_=runk(p,nu,nc,N);M=np.c_[Gd,ph,np.ones(N)]
    for nm,Y,c in (('30 min',F,C_[0]),('15 min',K,C_[1])):
        e=np.abs(np.maximum(20,M@c)-Y)[use];print(f'{lab:58s} {nm} n{len(e)} med {np.median(e):.3f} p90 {np.percentile(e,90):.3f} max {e.max():.2f}')
score('as fitted (everything the pump recorded before the cycle)')
u0,c0,T0=Q.uins.copy(),Q.ucb.copy(),Q.TOK
for lead in (150,240):
    bc2=np.zeros(N);cb2=np.zeros(N)
    for b in B:
        j=np.searchsorted(t,b[0])
        if j<N and t[j]-b[0]<lead:j+=1
        if j<N:
            bc2[j]+=b[4]
            if b[2] in rq:cb2[j]+=rq[b[2]][4]*(b[4]/b[5] if b[5]>0 else 0)
    Q.uins=bc2+(bs-pf);Q.ucb=cb2/10;score(f'boluses finishing in the last {lead}s not yet known')
    Q.TOK=[[k for k in tk if k[0]=='v'] for tk in T0];score(f'  and rejected readings unknown (treated as missing)');Q.TOK=T0
Q.uins,Q.ucb=u0,c0
json.dump(dict(insulin_stages=nu,carb_stages=nc,p=[float(x) for x in p],rows=dict(F=[float(x) for x in C_[0]],K=[float(x) for x in C_[1]]),
  layout='p = log rates per minute (4 insulin, 3 carb), then a, d, q0, q1, q2, c, then 7 zeros; rows = G, D, 4 insulin stages, 3 carb stages, constant'),open('constants.json','w'),indent=1)
