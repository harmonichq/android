import sqlite3,struct,pickle,collections
con=sqlite3.connect("file:PATH_TO_A_COPY_OF/pumpdata_historylog?immutable=1",uri=True)
r=con.execute("select seqId,typeId,pumpTimeSec,cargo from pumpdata_historylog where typeId in (428,400) order by seqId").fetchall()
I=[];T400=[]
for sq,ty,t,c in r:
    d=c[10:]
    if ty==428: I.append((t,sq,struct.unpack("<H",d[6:8])[0],struct.unpack("<b",d[3:4])[0],d.hex()))
    else: T400.append((t,sq))
pickle.dump((I,T400),open('fc_428.pkl','wb'))
from fc_lib import *
import bisect
live4={a for a,_ in T400};b01=[x[0] in live4 for x in G if x[4][4:6]=='01'];b02=[x[0] in live4 for x in G if x[4][4:6]=='02']
print('type400 at same second: flag01',sum(b01),len(b01),' flag02',sum(b02),len(b02),'; trend0 in 02',sum(x[3]==0 for x in G if x[4][4:6]=='02'))
print('428 byte2',collections.Counter(x[4][4:6] for x in I),'byte1..', [collections.Counter(x[4][2*q:2*q+2] for x in I).most_common(4) for q in (0,1,2,3,7,12)])
rows=[]
for x in I:
    i=np.searchsorted(sq,x[1])
    if i>=N: continue
    rows.append((i,x[2],x[4][4:6]=='01',live[i],k3[i-1],k3[i],round(F[i]-F[i-1],2),round(K[i]-K[i-1],2),(t[i]-t0)/86400))
rows=np.array(rows);print('i g flag01 live99 k3_1 k3 dF dK day');print(rows)
fz=(rows[:,3]==0)&(rows[:,1]>0)
print('428-only cycles',fz.sum(),'k3 unchanged',(rows[fz,4]==rows[fz,5]).sum())
c=~live&np.r_[False,np.ones(N-1,bool)];has=np.zeros(N,bool);has[rows[:,0].astype(int)]=True
dk=k3-np.r_[0,k3[:-1]]
print('no live reading, no 428: n',(c&~has).sum(),'k3 unchanged',(dk[c&~has]==0).sum());z=np.where(c&~has&(dk!=0))[0]
print(np.c_[z,dk[z],F[z]-F[z-1],nback[z],nm[z]][:40])
