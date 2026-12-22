from fc_poles import *
from fc_lib import _ev
cb=np.zeros(N);cr=carbs.copy();food=np.zeros(N);corr=np.zeros(N)
f66={}
for a,ty,h in _ev:
    if ty==66:
        d_=bytes.fromhex(h);f66[struct.unpack('<H',d_[:2])[0]]=struct.unpack('<3f',d_[4:16])
for b in B:
    j=np.searchsorted(t,b[0])
    if j<N:
        i_=b[2]
        if i_ in rq: cb[j]+=rq[i_][4]
        if i_ in f66:
            fo,co_,to=f66[i_];food[j]+=b[4]*(fo/to if to>0 else 0);corr[j]+=b[4]*(1-(fo/to if to>0 else 0))
dev=bc+bs-pf
if __name__=="__main__":
    print('boluses w/o carbs >.5U',((bc>.5)&(cb==0)).sum(),'with',((bc>.5)&(cb>0)).sum(),'corr(bc,cb)',np.corrcoef(bc[bc>0],cb[bc>0])[0,1])
    print('b20 extra vs food', food.sum(),corr.sum(),bc.sum())
    for nm_,ins in {'dev':[dev],'dev+carbs@completion':[dev,cb],'dev+carbs@request':[dev,cr],'food|corr+bas':[food,corr+bs-pf],'dev|bas':[bc,bs-pf]}.items():
      for nr in (2,3):
        b=fit(nr,1,ins,starts=3,it=8);r=b[2]
        print(nm_,nr,'F',q(r[0]),'K',q(r[1]),[tuple(np.round(x[1:],4)) for x in unpack(b[1],nr,1)],flush=True)
        if len(ins)>1 and nr==2:
            pp=unpack(b[1],nr,1);M,nk=design(pp,tr,ins)
            for j,Y in enumerate((F,K)):
                W=1/np.maximum(np.abs(r[j]),.01);A_=M*np.sqrt(W)[:,None];co=np.linalg.lstsq(A_,np.sqrt(W)*cat(Y,tr),rcond=1e-11)[0]
                im=np.zeros(20);im[0]=1;Bz=basis(pp,im);n_=Bz.shape[1]
                for z in range(len(ins)): print('   out',j,'in',z,Bz@co[1+n_*(z+1):1+n_*(z+2)])
