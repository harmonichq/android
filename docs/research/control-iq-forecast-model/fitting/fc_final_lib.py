"""Final filter: readings replayed in sensor-time order through one fixed-gain 2-state filter; insulin and carbs run beside it."""
import io,contextlib,sys,struct,pickle
with contextlib.redirect_stdout(io.StringIO()):
    from fc_carb import *
from fc_lib import _I428
from scipy.linalg import expm
from scipy.optimize import least_squares
sens=lambda h:struct.unpack('<I',bytes.fromhex(h)[8:12])[0]
rec=sorted([(x[1],sens(x[4]),float(x[2]),True) for x in G]+[(x[1],sens(x[4]),float(x[2]),False) for x in _I428])
def feed(use_backfill=True,invalid='last'):
    """per cycle: list of measurements to run, in order"""
    Y=[];p=0;last=np.nan;lt=-1
    for i in range(N):
        new=[]
        while p<len(rec) and rec[p][0]<sq[i]:new.append(rec[p]);p+=1
        new=sorted({r[1]//60:r for r in new if r[1]>lt+60}.values(),key=lambda r:r[1]);ys=[]
        for s_,st,v,ok in new:
            if not use_backfill and st<new[-1][1]:continue
            if ok:last=v
            elif invalid=='skip':continue
            elif invalid=='raw':last_=v;ys.append(v);continue
            if last==last:ys.append(last)
        if new:lt=new[-1][1]
        Y.append(ys)
    return Y
FEED=feed()
nst=np.array([len(y) for y in FEED])
ntr=int(train.sum())
uins=bc+(bs-pf);ucb=cb/10
warm=np.arange(N)>90
mask_all=warm&~satb
