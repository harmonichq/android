import pickle,numpy as np,struct
np.set_printoptions(precision=4,suppress=True,linewidth=200)
D=pickle.load(open('fc_series.pkl','rb'));C,G,B,R=D['C'],D['G'],D['B'],D['R']
N=len(C);A=lambda k:np.array([c[k] for c in C],float)
t,F,K,k3,X,a0,a1,prof,k5=[A(k) for k in ['t','F','K','k3','X','a0','a1','prof','k5']];sq=A('sq')
gsq=np.array([x[1] for x in G])
g=np.full(N,np.nan);tr=np.full(N,np.nan);gt=np.full(N,np.nan);nback=np.zeros(N,int);age=np.full(N,np.nan)
j0=0
for i in range(N):
    j=np.searchsorted(gsq,sq[i])
    for x in G[j0:j]:
        if x[4][4:6]=='01': g[i]=x[2];tr[i]=x[3];gt[i]=x[0]
        else: nback[i]+=1
    j0=j
live=np.isfinite(g);dt=np.r_[300,np.diff(t)]
nm=np.zeros(N,int)
for i in range(N): nm[i]=0 if live[i] else (nm[i-1]+1 if i else 1)
since=np.zeros(N,int) # cycles live in a row before this
for i in range(1,N): since[i]=since[i-1]+1 if live[i] and live[i-1] else 0
gapb=np.r_[0,nm[:-1]]*live # length of gap just ended
t0=t[0];train=(t-t0)<4*86400;test=~train
bt=np.array([b[0] for b in B],float);bu=np.array([b[4] for b in B])
bol=np.zeros(N)
for a,b in zip(bt,bu):
    j=np.searchsorted(t,a)
    if j<N: bol[j]+=b
rt=np.array([r[0] for r in R],float);rr=np.array([r[1] for r in R])/1000.;rp=np.array([r[2] for r in R])/1000.
def integ(v):
    e=np.r_[rt,rt[-1]+300];cs=np.r_[0,np.cumsum(v*np.diff(e)/3600)];return lambda x:np.interp(x,e,cs)
bas=np.r_[0,np.diff(integ(rr)(t))];pr=np.r_[0,np.diff(integ(rp)(t))]
L=lambda a,n:np.r_[np.full(n,np.nan),a[:-n]] if n else a.astype(float)
def irls(M,y,fl=.01,it=60):
    s=np.abs(M).max(0)+1e-12;M=M/s
    w=np.linalg.lstsq(M,y,rcond=None)[0]
    for _ in range(it):
        W=1/np.maximum(np.abs(M@w-y),fl);w=np.linalg.solve(M.T@(M*W[:,None])+1e-9*np.eye(M.shape[1]),M.T@(W*y))
    return w/s
def q(e):
    e=np.abs(e);return "n%5d med %.3f p90 %.3f max %.2f"%(len(e),*np.percentile(e,[50,90]),e.max()) if len(e) else "n 0"
# bolus delivery spread from activation (55) to completion (20)
_cyc,_ev=pickle.load(open('rawcyc2.pkl','rb'))
_st={struct.unpack('<HH',bytes.fromhex(h)[:4])[0]:a for a,ty,h in _ev if ty==55}
bseg=[]
for b in B:
    e=b[0];s_=_st.get(b[2],_st.get(b[1],None))
    if s_ is None or e-s_>1200 or e<=s_: s_=e-max(13,25*b[5])
    bseg.append((s_,e,b[4]))
def cumbol(x):
    x=np.asarray(x,float);o=np.zeros_like(x)
    for s_,e,v in bseg:o+=v*np.clip((x-s_)/(e-s_),0,1)
    return o
Ib=integ(rr);Ip_=integ(rp)
def deliv(edges):
    "units delivered, profile units, between edges"
    return np.diff(Ib(edges))+np.diff(cumbol(edges)),np.diff(Ip_(edges))
carbs=np.zeros(N);cin=np.zeros(N,bool);reqs=[]
for a,ty,h in _ev:
    if ty==64:
        v=struct.unpack("<HBBHHfI",bytes.fromhex(h));reqs.append((a,)+v)
        j=np.searchsorted(t,a)
        if j<N:carbs[j]+=v[3]
rq={v[1]:v for v in reqs}
# all live readings per cycle
gl=[[] for _ in range(N)];gtl=[[] for _ in range(N)]
_j=0
for i in range(N):
    j=np.searchsorted(gsq,sq[i])
    for x in G[_j:j]:
        if x[4][4:6]=='01': gl[i].append(float(x[2]));gtl[i].append(x[0])
    _j=j
nl_=np.array([len(x) for x in gl])
satb=(F<=20.5)|(K<=20.5)
_I428,_T400=pickle.load(open('fc_428.pkl','rb')) if __import__('os').path.exists('fc_428.pkl') else ([],[])
inv=np.zeros(N,bool);ginv=np.full(N,np.nan)
for x in _I428:
    i=np.searchsorted(sq,x[1])
    if i<N and x[4][4:6]=='01': inv[i]=True;ginv[i]=x[2]
