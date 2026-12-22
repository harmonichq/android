"""Kalman filter over every sensor step. tokens per cycle: ('v',y,nsteps) valid reading, ('i',last) invalid reading."""
from fc_final_lib import *
from fc_fsemi import casc
from multiprocessing import Pool
def tokens():
    T_=[];p=0;last=np.nan;lt=None
    for i in range(N):
        new=[]
        while p<len(rec) and rec[p][0]<sq[i]:new.append(rec[p]);p+=1
        new=sorted({r[1]//60:r for r in new if lt is None or r[1]>lt+60}.values(),key=lambda r:r[1]);tk=[]
        for s_,st,v,ok in new:
            n=1 if lt is None else max(1,int(round((st-lt)/300)));lt=st
            if ok:last=v;tk.append(('v',v,min(n,60)))
            elif last==last:tk.append(('i',last,min(n,60)))
        T_.append(tk)
    return T_
TOK=tokens();NT=np.array([len(x) for x in TOK]);RESET=True
# trial flags
def runk(p,nu,nc,n1,opt={}):
    q_=nu+nc;ph=np.stack(casc(uins,np.exp(np.clip(p[:nu],-7,1)))+casc(ucb,np.exp(np.clip(p[nu:q_],-7,1))),1)
    a,d,q0,q1,q2,c=p[q_:q_+6];b=5.;r=ph@p[q_+6:2*q_+6];r=np.r_[0,r[:-1]]
    l0,l2=np.exp(np.clip(q0,-12,6)),np.exp(np.clip(q2,-12,6));Q00,Q01,Q11=l0*l0,l0*q1,q1*q1+l2*l2
    def pred(P):
        A0,A1,A2=P;t0=a*A0+b*A1;t1=a*A1+b*A2
        return a*t0+b*t1+Q00,d*t1+Q01,d*d*A2+Q11
    def upd(P):
        s=P[0]+1;k0,k1=P[0]/s,P[1]/s;return (P[0]*(1-k0),P[1]*(1-k0),P[2]-k1*P[1]),k0,k1
    P=(1.,0.,.1)
    for _ in range(150):Pm=pred(P);P,al,be=upd(Pm)
    Pss=P
    Gd=np.zeros((n1,2));G_,D_=(TOK[0][0][1]-110. if TOK[0] else 0.),0.
    for i in range(n1):
        m=sum(x[2] for x in TOK[i]);k=0
        for ty,y,n in TOK[i]:
            for _ in range(n):
                rr=r[max(0,i-max(0,m-1-k))];k+=1;G_,D_=a*G_+b*D_+c+rr,d*D_;P=pred(P)
            e=y-110-G_
            if ty=='v':
                P,k0,k1=upd(P);P=Pss if RESET else P;G_+=k0*e;D_+=k1*e
            else:G_+=al*e;D_+=be*e
        Gd[i]=G_,D_
    return Gd,ph,(al,be)
def fit(p,nu,nc,m,nit=8,nf=15,fl=.01):
    W=np.ones((len(m),2))
    def lin(p,W):
        Gd,ph,_=runk(p,nu,nc,ntr);M=np.clip(np.nan_to_num(np.c_[Gd[m],ph[m],np.ones(len(m))],nan=1e5),-1e5,1e5);R=[];C_=[]
        for j,Y in enumerate((F,K)):
            w=np.sqrt(W[:,j]);A_=M*w[:,None];sc=np.linalg.norm(A_,axis=0)+1e-12;c=np.linalg.lstsq(A_/sc,w*Y[m],rcond=1e-10)[0]/sc;R.append(M@c-Y[m]);C_.append(c)
        e3=M[:,0]+110-k3[m]-.5;return np.array(R).T,np.array(C_),np.sign(e3)*np.maximum(np.abs(e3)-.5,0)
    sc=np.r_[np.ones(nu+nc)*.1,.01,.01,.1,.02,.1,.3,np.ones(nu+nc)*.3]
    for k in range(nit):
        def f(p):
            with np.errstate(all='ignore'):R,_,e3=lin(p,W)
            return np.clip(np.nan_to_num(np.r_[(R*np.sqrt(W)).ravel(),e3*2],nan=1e3),-1e3,1e3)
        z=least_squares(f,p,max_nfev=nf,x_scale=sc);p=z.x;R,C_,e3=lin(p,W);W=1/np.maximum(np.abs(R),fl)
    return p,C_,R,e3
def job(a):
    ri,rm,lab,nit=a;nu,nc=len(ri),len(rm);m=np.where(mask_all[:ntr])[0]
    try:p,C_,R,e3=fit(np.r_[np.log(ri),np.log(rm),.955,.93,-.2,.08,-2.2,0.,np.zeros(nu+nc)],nu,nc,m,nit)
    except Exception as e:return lab,str(e)
    Gd,ph,g_=runk(p,nu,nc,N);M=np.c_[Gd,ph,np.ones(N)];z=mask_all&test
    return lab,p,nu,nc,C_,q(R[:,0]),q(R[:,1]),q(e3),q((M@C_[0]-F)[z]),q((M@C_[1]-K)[z]),R,g_
if __name__=="__main__":
    J=[((.0165,.0166,.054,.168),(.0277,.0167,.0082),'4+3',7),((.0165,.0166,.075,.075),(.0277,.0167),'4+2',8),((.0165,.0166,.054,.168),(.017,.05,.01),'4+3b',7),((.0165,.054,.168),(.0277,.0167),'3+2',9)]
    with Pool(4) as pl:RR=pl.map(job,J)
    pickle.dump(RR,open('fc_kf.pkl','wb'))
    for r in RR:
        if len(r)==2:print(r);continue
        lab,p,nu,nc,C_=r[:5];nq=nu+nc
        print(lab,'train F',r[5],'K',r[6],'k3x',r[7],'| HELD-OUT F',r[8],'K',r[9],'\n   rates',np.exp(p[:nq]).round(4),'a,d,q,c',p[nq:nq+6].round(4),'steady gain',np.round(r[-1],4),'rowG,D',C_[:,:2].round(3).tolist())
    lab,p,nu,nc,C_=RR[0][:5];Gd,ph,_=runk(p,nu,nc,N);eF=F-np.c_[Gd,ph,np.ones(N)]@C_[0];eK=K-np.c_[Gd,ph,np.ones(N)]@C_[1]
    i=np.where((np.abs(eF)>1)&mask_all)[0];print(len(i),'cycles >1');print(np.c_[i,eF[i],eK[i],NT[i],inv[i],bc[i],cb[i]][:70].round(2))
