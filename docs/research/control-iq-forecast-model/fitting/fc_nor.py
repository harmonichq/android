import fc_kf as Q
from fc_kf import *
import fc_kf2
Q.ucb=fc_kf2.IN['scaled']
def job(a):
    lab,ri,rm,mode=a;nu,nc=len(ri),len(rm);nq=nu+nc;m=np.where(mask_all[:ntr])[0]
    mapp=lambda x:np.r_[x[:nq+6],np.zeros(nq)] if mode=='none' else (np.r_[x[:nq+6],x[nq+6:nq+6+nu],np.zeros(nc)] if mode=='ins' else np.r_[x[:nq+6],np.zeros(nu),x[nq+6:]])
    x=np.r_[np.log(ri),np.log(rm),.947,.916,-1.16,.115,-2.89,.7,np.zeros({'none':0,'ins':nu,'meal':nc}[mode])]
    sc=np.r_[np.ones(nq)*.1,.01,.01,.1,.02,.1,.3,np.ones(len(x)-nq-6)*.3];W=np.ones((len(m),2))
    def lin(p):
        Gd,ph,_=runk(p,nu,nc,ntr);M=np.clip(np.nan_to_num(np.c_[Gd[m],ph[m],np.ones(len(m))],nan=1e5),-1e5,1e5);R=[];C_=[]
        for j,Y in enumerate((F,K)):
            w=np.sqrt(W[:,j]);A_=M*w[:,None];s=np.linalg.norm(A_,axis=0)+1e-12;c=np.linalg.lstsq(A_/s,w*Y[m],rcond=1e-10)[0]/s;R.append(M@c-Y[m]);C_.append(c)
        e3=M[:,0]+110-k3[m]-.5;return np.array(R).T,np.array(C_),np.sign(e3)*np.maximum(np.abs(e3)-.5,0)
    for k in range(8):
        def f(x):
            R,_,e3=lin(mapp(x));return np.clip(np.nan_to_num(np.r_[(R*np.sqrt(W)).ravel(),e3*2],nan=1e3),-1e3,1e3)
        z=least_squares(f,x,max_nfev=15,x_scale=sc);x=z.x;R,C_,e3=lin(mapp(x));W=1/np.maximum(np.abs(R),.01)
    p=mapp(x);Gd,ph,g_=runk(p,nu,nc,N);M=np.c_[Gd,ph,np.ones(N)];z=mask_all&test
    return lab,mode,p,C_,q(R[:,0]),q(R[:,1]),q(e3),q((M@C_[0]-F)[z]),q((M@C_[1]-K)[z]),nq
if __name__=="__main__":
    A4=(.0168,.0169,.0757,.0747);M3=(.0742,.0308,.0077)
    J=[('4+3',A4,M3,'none'),('4+2',A4,(.07,.071),'none'),('3+2',(.05,.055,.057),(.07,.071),'none'),('4+3',A4,M3,'ins'),('4+3',A4,M3,'meal'),('5+4',(.0168,.0169,.0757,.0747,.03),(.07,.0308,.0077,.02),'none')]
    with Pool(6) as pl:RR=pl.map(job,J)
    pickle.dump(RR,open('fc_nor.pkl','wb'))
    for r in RR:
        nq=r[-1];p=r[2];print(r[0],r[1],'train F',r[4],'K',r[5],'k3x',r[6],'| HELD-OUT F',r[7],'K',r[8],'\n    rates',np.exp(p[:nq]).round(4),'a,d,q,c',p[nq:nq+6].round(4),'rowG,D',r[3][:,:2].round(3).tolist())
