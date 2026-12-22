from fc_lib import *
from scipy.signal import lfilter
from scipy.optimize import least_squares
import sys
e0=np.r_[t[0]-300,t]
bs=np.diff(Ib(e0));pf=np.diff(Ip_(e0));bc=np.zeros(N);bsp=np.diff(cumbol(e0))
for s_,x,v in bseg:
    j=np.searchsorted(t,x)
    if j<N:bc[j]+=v
bad=(nl_!=1)|inv|satb
segs=[];i=0
while i<N:
    if not bad[i]:
        j=i
        while j<N and not bad[j]:j+=1
        if j-i>=14:segs.append((i,j))
        i=j
    else:i+=1
tr=[s for s in segs if s[1]<=train.sum()+3];te=[s for s in segs if s not in tr]
print('segments',len(tr),sum(b-a for a,b in tr),'| test',len(te),sum(b-a for a,b in te))
def basis(poles,x):
    """real basis filtered signals; poles: list of ('r',lam) or ('c',rho,theta)"""
    o=[]
    for p in poles:
        if p[0]=='r': o.append(lfilter([1],[1,-p[1]],x))
        else:
            z=lfilter([1],[1,-p[1]*np.exp(1j*p[2])],x.astype(complex));o+= [z.real,z.imag]
    return np.stack(o,1)
def design(poles,sg,ins):
    G_=[];I_=[]
    n=sum(1 if p[0]=='r' else 2 for p in poles)
    tot=sum(b-a for a,b in sg);row=0
    M=np.zeros((tot,1+n*(1+len(ins))+n*len(sg)))
    for k,(a,b) in enumerate(sg):
        T=b-a;M[row:row+T,0]=1
        M[row:row+T,1:1+n]=basis(poles,g[a:b]-120)
        for q_,v in enumerate(ins): M[row:row+T,1+n*(q_+1):1+n*(q_+2)]=basis(poles,v[a:b])
        im=np.zeros(T);im[0]=1
        M[row:row+T,1+n*(1+len(ins))+n*k:1+n*(1+len(ins))+n*(k+1)]=basis(poles,im)
        row+=T
    return M,1+n*(1+len(ins))
def cat(v,sg):return np.concatenate([v[a:b] for a,b in sg])
def unpack(p,nr,nc):
    return [('r',np.tanh(x)) for x in p[:nr]]+[('c',np.tanh(p[nr+2*i]),p[nr+2*i+1]) for i in range(nc)]
def fit(nr,nc,ins,starts=6,it=6,seed=0,p0=None,sg=None,fl=.01):
    sg=tr if sg is None else sg
    Y=np.stack([cat(F,sg),cat(K,sg)],1);best=None
    for s in range(starts):
        rs=np.random.RandomState(seed+s)
        p=np.r_[np.arctanh(np.sort(rs.uniform(.3,.98,nr))),np.ravel([[np.arctanh(rs.uniform(.4,.9)),rs.uniform(.1,.8)] for _ in range(nc)])] if p0 is None else p0+rs.normal(0,.05,len(p0))*(s>0)
        W=np.ones_like(Y)
        def f(p,full=False):
            M,_=design(unpack(p,nr,nc),sg,ins);r=[]
            for j in range(2):
                w=np.sqrt(W[:,j]);A_=M*w[:,None];sc=np.linalg.norm(A_,axis=0)+1e-12
                b_=np.linalg.lstsq(A_/sc,w*Y[:,j],rcond=1e-11)[0]/sc
                r.append(M@b_-Y[:,j] if full else w*(M@b_-Y[:,j]))
            return np.array(r) if full else np.concatenate(r)
        try:
            for k in range(it):
                q_=least_squares(f,p,max_nfev=30,x_scale=.1);p=q_.x;r=f(p,True);W=1/np.maximum(np.abs(r.T),fl)
        except Exception as ex: continue
        c=np.abs(r).mean()
        if best is None or c<best[0]:best=(c,p,r)
    return best
if __name__=="__main__":
    insets={'bc,bas-prof':[bc+bs-pf],'spread,bas-prof':[bsp+bs-pf],'bc|bas':[bc,bs]}
    for nm_,ins in insets.items():
        for nr,nc in ((1,1),(2,1),(3,1),(4,1),(2,2),(3,2),(4,2)):
            b=fit(nr,nc,ins,starts=4)
            if b is None: print('fail');continue
            print(nm_,nr,nc,'F',q(b[2][0]),'K',q(b[2][1]),[tuple(np.round(x[1:],4)) for x in unpack(b[1],nr,nc)],flush=True)
