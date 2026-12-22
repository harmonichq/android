import fc_kf as Q
from fc_kf import *
cbs=np.zeros(N)
for b in B:
    j=np.searchsorted(t,b[0])
    if j<N and b[2] in rq: cbs[j]+=rq[b[2]][4]*(b[4]/b[5] if b[5]>0 else 0)
crn=carbs.copy()
IN={'full':cb/10,'scaled':cbs/10}
def job2(a):
    lab,inp,p0,nit=a;Q.ucb=IN[inp];nu,nc=4,3;m=np.where(mask_all[:ntr])[0]
    p,C_,R,e3=fit(p0,nu,nc,m,nit,14);Gd,ph,g_=runk(p,nu,nc,N);M=np.c_[Gd,ph,np.ones(N)];z=mask_all&test
    return lab,p,nu,nc,C_,q(R[:,0]),q(R[:,1]),q(e3),q((M@C_[0]-F)[z]),q((M@C_[1]-K)[z]),R,g_,M
if __name__=="__main__":
    R0=pickle.load(open('fc_kf.pkl','rb'));p0=R0[0][1]
    alt=p0.copy();alt[:7]=np.log([.0165,.0166,.054,.168,.0277,.0167,.0082])
    J=[('full',"full",p0,6),('scaled','scaled',p0,6),('scaled alt','scaled',alt,6)]
    with Pool(3) as pl:RR=pl.map(job2,J)
    pickle.dump(RR,open('fc_kf2.pkl','wb'))
    for r in RR:
        lab,p,nu,nc,C_=r[:5];nq=nu+nc
        print(lab,'train F',r[5],'K',r[6],'k3x',r[7],'| HELD-OUT F',r[8],'K',r[9],'\n   rates',np.exp(p[:nq]).round(4),'a,d,q,c',p[nq:nq+6].round(4),'gain',np.round(r[11],4),'rowG,D',C_[:,:2].round(3).tolist())
    r=min(RR,key=lambda r:np.abs(r[10]).mean());p,C_,M=r[1],r[4],r[12];eF=F-M@C_[0];eK=K-M@C_[1]
    # implied gains vs KF gains around invalid runs (training)
    nq=7;a,d=p[nq:nq+2];c=p[nq+5];ph=M[:,2:-1];rr_=ph@p[nq+6:2*nq+6]
    off=np.stack([ph@C_[j][2:2+nq]+C_[j][-1] for j in (0,1)],1);X2=np.linalg.solve(C_[:,:2],(np.stack([F,K],1)-off).T).T
    print('lab',r[0],'implied gains by position after an invalid run; run, pos, alpha, beta');inrun=0;pos=99;runl=0
    for i in range(91,N):
        if any(x[0]=='i' for x in TOK[i]):
            runl=runl+1 if inrun else 1;inrun=1;pos=0;continue
        if NT[i]!=1:inrun=0;pos=99 if NT[i]>1 else pos;continue
        inrun=0;pos+=1
        if pos<=3 and not satb[i]:
            G1=a*X2[i-1,0]+5*X2[i-1,1]+c+rr_[i-1];D1=d*X2[i-1,1];e=TOK[i][0][1]-110-G1
            if abs(e)>3:print('  ',i,runl,pos,'%.3f %.4f'%((X2[i,0]-G1)/e,(X2[i,1]-D1)/e),'e %.1f eF %.2f'%(e,eF[i]))
    i=np.where((np.abs(eF)>1)&mask_all)[0];print(len(i),'cycles >1:',i.tolist())
