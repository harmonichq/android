from fc_final_lib import *
from multiprocessing import Pool
def casc(x,rates):
    o=[];y=x
    for r in rates:y=lfilter([1-np.exp(-5*r)],[1,-np.exp(-5*r)],y);o.append(y)
    return o
def runf(p,nu,nc,n1,Y=FEED):
    q_=nu+nc;ph=np.stack(casc(uins,np.exp(np.clip(p[:nu],-7,1)))+casc(ucb,np.exp(np.clip(p[nu:q_],-7,1))),1)
    a,d,al,be,c=p[q_:q_+5];r=ph@p[q_+5:2*q_+5];r=np.r_[0,r[:-1]]
    Gd=np.zeros((n1,2));G_,D_=FEED[0][0]-110. if FEED[0] else 0.,0.
    for i in range(n1):
        m=len(Y[i])
        for k,y in enumerate(Y[i]):
            Gm=a*G_+5*D_+c+r[max(0,i-(m-1-k))];e=y-110-Gm;G_=Gm+al*e;D_=d*D_+be*e
        Gd[i]=G_,D_
    return Gd,ph
def fit(p,nu,nc,m,nit=8,nf=15,fl=.01):
    W=np.ones((len(m),2))
    def lin(p,W):
        Gd,ph=runf(p,nu,nc,ntr);M=np.clip(np.nan_to_num(np.c_[Gd[m],ph[m],np.ones(len(m))],nan=1e5),-1e5,1e5);R=[];C_=[]
        for j,Y in enumerate((F,K)):
            w=np.sqrt(W[:,j]);A_=M*w[:,None];sc=np.linalg.norm(A_,axis=0)+1e-12;c=np.linalg.lstsq(A_/sc,w*Y[m],rcond=1e-10)[0]/sc;R.append(M@c-Y[m]);C_.append(c)
        e3=M[:,0]+110-k3[m]-.5;return np.array(R).T,np.array(C_),np.sign(e3)*np.maximum(np.abs(e3)-.5,0)
    sc=np.r_[np.ones(nu+nc)*.1,.01,.01,.01,.005,.3,np.ones(nu+nc)*.3]
    for k in range(nit):
        def f(p):
            with np.errstate(all='ignore'):R,_,e3=lin(p,W)
            return np.clip(np.nan_to_num(np.r_[(R*np.sqrt(W)).ravel(),e3*2],nan=1e3),-1e3,1e3)
        z=least_squares(f,p,max_nfev=nf,x_scale=sc);p=z.x;R,C_,e3=lin(p,W);W=1/np.maximum(np.abs(R),fl)
    return p,C_,R,e3
def job(a):
    ri,rm,lab=a;nu,nc=len(ri),len(rm);m=np.where(mask_all[:ntr])[0]
    try:p,C_,R,e3=fit(np.r_[np.log(ri),np.log(rm),.95,.91,.65,.067,0.,np.zeros(nu+nc)],nu,nc,m)
    except Exception as e:return lab,str(e)
    Gd,ph=runf(p,nu,nc,N);M=np.c_[Gd,ph,np.ones(N)];z=mask_all&test
    return lab,p,nu,nc,C_,q(R[:,0]),q(R[:,1]),q(e3),q((M@C_[0]-F)[z]),q((M@C_[1]-K)[z]),R
if __name__=="__main__":
    print('steps per cycle',np.unique(nst,return_counts=True))
    J=[((.0165,.0166,.054,.168),(.0277,.0167,.0082),'4+3'),((.0324,.062,.1645),(.0646,.0647),'3+2f'),((.0165,.054,.168),(.0277,.0167),'3+2'),((.0165,.0166,.054,.168),(.0277,.0167),'4+2'),((.017,.017,.07,.07,.02),(.03,.05,.008),'5+3')]
    with Pool(5) as pl:RR=pl.map(job,J)
    for r in RR:
        if len(r)==2:print(r);continue
        lab,p,nu,nc,C_=r[:5];nq=nu+nc
        print(lab,'train F',r[5],'K',r[6],'k3x',r[7],'| HELD-OUT F',r[8],'K',r[9],'\n   rates',np.exp(p[:nq]).round(4),'a,d,al,be,c',p[nq:nq+5].round(4),'rowG,D',C_[:,:2].round(3).tolist())
    pickle.dump(RR,open('fc_fsemi.pkl','wb'))
    b=RR[0];R=b[-1];m=np.where(mask_all[:ntr])[0];o=np.argsort(-np.abs(R[:,0]))[:30];i=m[o];print(np.c_[i,R[o],nst[i],inv[i],bc[i],bc[i-1],cb[i],dt[i]].round(2))
