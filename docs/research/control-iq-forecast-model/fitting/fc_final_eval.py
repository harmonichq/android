"""Final evaluation. Parameters fitted on days 1-4 only (fc_nor.py); printed scores are recomputed here."""
import fc_kf as Q
from fc_kf import *
import fc_kf2
from collections import Counter
from fc_lib import tr as trend
SC=fc_kf2.IN['scaled'];Q.ucb=SC
r0=[r for r in pickle.load(open('fc_nor.pkl','rb')) if r[0]=='4+3' and r[1]=='none'][0];p=r0[2];C_=r0[3];nu,nc=4,3;nq=7
Gd,ph,g_=runk(p,nu,nc,N);M=np.c_[Gd,ph,np.ones(N)];Fh=np.maximum(20,M@C_[0]);Kh=np.maximum(20,M@C_[1]);kh=np.floor(Gd[:,0]+110)
use=np.arange(N)>90
isinv=np.array([any(x[0]=='i' for x in T_) for T_ in TOK]);none_=NT==0
sG=np.full(N,99);sI=np.full(N,99) # cycles since the end of last missing gap / last invalid
cg=ci=99
for i in range(N):
    if none_[i]:cg=0
    elif cg<99:cg+=1
    if isinv[i]:ci=0
    elif ci<99:ci+=1
    sG[i],sI[i]=cg,ci
cat_={'all cycles':use,'unbroken (no gap or invalid in last 3)':use&(sG>3)&(sI>3),'first 3 after a missing gap':use&(sG>=1)&(sG<=3)&(sI>3),'   cycle 1 after gap':use&(sG==1)&(sI>3),'   first 3 after gap of 5+':use&False,'no reading this cycle':use&none_&(sI>3),'invalid reading this cycle':use&(sI==0),'first 3 after invalid':use&(sI>=1)&(sI<=3)}
gl_=np.zeros(N,int);run=0;last=0
for i in range(N):
    if none_[i]:run+=1
    else:
        if run:last=run
        run=0
    gl_[i]=last
cat_['   first 3 after gap of 5+']=use&(sG>=1)&(sG<=3)&(sI>3)&(gl_>=5)
fm=lambda e:'n%5d  med %.3f  p90 %.3f  max %6.2f'%(len(e),*np.percentile(np.abs(e),[50,90]),np.abs(e).max()) if len(e) else 'n    0'
print('=== 1. One continuous run, no resets, 90-cycle warm-up; error in mg/dL')
for lab,z in cat_.items():
    for s_,w in (('train',train),('HELD-OUT',test)):print(f'{lab:40s} {s_:8s} F {fm((Fh-F)[z&w])} | K {fm((Kh-K)[z&w])}')
for s_,w in (('train',train),('HELD-OUT',test)):
    e=np.abs(Fh-F)[use&w];print(s_,'share of F within 0.05/0.1/0.5/1:',[round(float((e<x).mean()),3) for x in (.05,.1,.5,1)],' k3 exact %.3f within1 %.3f'%((kh==k3)[use&w].mean(),(np.abs(kh-k3)<=1)[use&w].mean()))
print('\n=== 2. Ablations: same rates and filter constants, output rows refitted on train; HELD-OUT F, all | unbroken | first 3 after gap')
def irl(M_,y):return irls(M_,y,.01,80)
def abl(lab,M_,extra_ok=None):
    ok=use&~satb&np.isfinite(M_).all(1);keep=np.abs(M_[ok]).max(0)>0;w=np.zeros(M_.shape[1]);w[keep]=irl(M_[ok&train][:,keep],F[ok&train]);e=np.nan_to_num(M_)@w-F
    print(f'{lab:52s}',*[fm(e[ok&test&cat_[c]]) for c in ('all cycles','unbroken (no gap or invalid in last 3)','first 3 after a missing gap')],sep=' | ')
abl('final',M)
o=np.ones(N)
abl('no carbs',np.c_[Gd,ph[:,:nu],o]);abl('no insulin',np.c_[Gd,ph[:,nu:],o]);abl('insulin-on-board X (now, previous) + carbs',np.c_[Gd,X,np.r_[0,X[:-1]],ph[:,nu:],o])
tr0=np.nan_to_num(trend);abl('final + sensor trend byte',np.c_[M,tr0,live*1.]);abl('trend byte instead of filter trend',np.c_[Gd[:,0],tr0,live*1.,ph,o])
def withins(u_,c_):
    a_,b_=Q.uins,Q.ucb;Q.uins,Q.ucb=u_,c_;x=runk(p,nu,nc,N)[1];Q.uins,Q.ucb=a_,b_;return x
abl('basal counted in total, not above profile',np.c_[Gd,withins(bc+bs,SC),o]);abl('boluses only, basal ignored',np.c_[Gd,withins(bc,SC),o]);abl('carbs of interrupted bolus counted in full',np.c_[Gd,withins(uins,cb/10),o])
def alt(kind):
    T0=Q.TOK;T1=[]
    lastv=np.nan
    for i,tk in enumerate(T0):
        lt=FL[i]
        if kind=='hold1':x=[('v',lt[-1],1)] if lt else []
        elif kind=='kalman':x=[('v',lt[-1],1+missed[i])] if lt else []
        elif kind=='invskip':x=[k_ for k_ in tk if k_[0]=='v']
        T1.append(x)
    Q.TOK=T1;g=runk(p,nu,nc,N)[0];Q.TOK=T0;return g
FL=gl;missed=np.r_[0,nm[:-1]]
abl('gap: fixed gain, backfill ignored',np.c_[alt('hold1'),ph,o]);abl('gap: Kalman gain by elapsed time, backfill ignored',np.c_[alt('kalman'),ph,o]);abl('invalid readings treated as missing',np.c_[alt('invskip'),ph,o])
print('\n=== 3. Parameters');a,d,q0,q1,q2,c=p[nq:nq+6];l0,l2=np.exp(q0),np.exp(q2)
print('G- = %.4f*G + 5*D + (%.4f);  D- = %.4f*D   (G measured from 110)'%(a,c,d));print('normal gains: alpha %.4f beta %.5f'%g_)
print('noise ratio Q/R: GG %.4f GD %.5f DD %.5f'%(l0*l0,l0*q1,q1*q1+l2*l2))
A_=np.array([[a,5],[0,d]]);Qm=np.array([[l0*l0,l0*q1],[l0*q1,q1*q1+l2*l2]]);P=np.eye(2)
for _ in range(300):Pm=A_@P@A_.T+Qm;k_=Pm[:,0]/(Pm[0,0]+1);P=Pm-np.outer(k_,Pm[0])
out=[];Pp=P
for n in range(16):Pp=A_@Pp@A_.T+Qm;out.append(Pp[:,0]/(Pp[0,0]+1))
print('gain on the first valid reading after n invalid ones (n: alpha,beta):',[(n,round(out[n][0],3),round(out[n][1],4)) for n in (0,1,2,3,4,7,10,15)])
im=np.zeros(40);im[0]=1;bi=np.stack(casc(im,np.exp(p[:nu])),1);bm=np.stack(casc(im/10,np.exp(p[nu:nq])),1)
for j,nm_ in enumerate(('F','K')):
    print('%s = %.3f + %.4f*G + %.3f*D + sum wI[k]*U[k] + sum wC[k]*C[k]'%(nm_,C_[j][-1],C_[j][0],C_[j][1]))
    print('  wI (mg/dL per unit, lag k=0..35 cycles):',(bi@C_[j][2:2+nu]).round(3)[:36].tolist());print('  wC (mg/dL per gram, lag k=0..35):',(bm@C_[j][2+nu:2+nq]).round(3)[:36].tolist())
print('insulin rates /min',np.exp(p[:nu]).round(4),'carb rates /min',np.exp(p[nu:nq]).round(4));print('invalid-reading cycles: train',int((isinv&train&use).sum()),'held-out',int((isinv&test).sum()))
