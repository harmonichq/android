"""model.py against the numpy chain (fc_kf.runk) on the real series. Prints the largest difference only."""
import fc_kf as Q
from fc_kf import *
import sys; sys.path.insert(0, "..")
import fc_kf2, model
Q.ucb=fc_kf2.IN['scaled']
r0=[r for r in pickle.load(open('fc_nor.pkl','rb')) if r[0]=='4+3' and r[1]=='none'][0];p=r0[2];C_=r0[3]
Gd,ph,_=runk(p,4,3,N);M=np.c_[Gd,ph,np.ones(N)];Fh=np.maximum(20,M@C_[0]);Kh=np.maximum(20,M@C_[1])
m=model.Model();dg=df=dk=0
for i in range(N):
    g,d,f,k=m.cycle(Q.TOK[i],float(Q.uins[i]),float(Q.ucb[i]*10))
    dg=max(dg,abs(g-110-Gd[i,0]));df=max(df,abs(f-Fh[i]));dk=max(dk,abs(k-Kh[i]))
print('cycles',N,'largest difference: smoothed %.2e, 30-minute %.2e, 15-minute %.2e'%(dg,df,dk))
