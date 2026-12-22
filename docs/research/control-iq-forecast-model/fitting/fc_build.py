"""Per-forecast series, straight from the same log rawcycle2.py decodes (opened immutable: no writes)."""
import sqlite3,struct,pickle,numpy as np,collections
con=sqlite3.connect("file:PATH_TO_A_COPY_OF/pumpdata_historylog?immutable=1",uri=True)
rows=con.execute("select seqId,typeId,pumpTimeSec,cargo from pumpdata_historylog order by seqId").fetchall()
C=[];G=[];B=[];R=[];gaps=[];k=None;ps=None;pt=None
for sq,ty,t,c in rows:
    d=c[10:]
    if ps is not None and sq!=ps+1: gaps.append((pt,t,sq-ps-1))
    ps,pt=sq,t
    if ty==399: G.append((t,sq,struct.unpack("<H",d[6:8])[0],struct.unpack("<b",d[3:4])[0],d.hex()))
    elif ty==71:
        u=struct.unpack("<8H",d)
        if C and abs(t-C[-1]['t'])<5 and 'K' not in C[-1]: C[-1].update(K=u[2]/100,k3=u[3],k5=u[5])
        else: k=(t,u)
    elif ty==227:
        u=struct.unpack("<8H",d); C.append(dict(t=t,sq=sq,F=u[2]/100,a0=u[0],a1=u[1],prof=u[3],X=u[4]/1000,b=tuple(d[10:16])))
        if k and abs(k[0]-t)<5: C[-1].update(K=k[1][2]/100,k3=k[1][3],k5=k[1][5]); k=None
    elif ty==279:
        u=struct.unpack("<8H",d); R.append((t,u[2],u[3],u[0]))
    elif ty==20: B.append((t,)+struct.unpack("<HH3f",d))
pickle.dump(dict(C=C,G=G,B=B,R=R,gaps=gaps),open("fc_series.pkl","wb"))
if __name__=="__main__":
    t=np.array([c['t'] for c in C]);print(len(C),len(G),len(B),len(R),'no K',sum('K' not in c for c in C))
    print('dt',collections.Counter(np.diff(t).tolist()).most_common(12))
    print('seq gaps',len(gaps),'missing records',sum(x[2] for x in gaps),'mins',[round((b-a)/60) for a,b,_ in gaps][:60],'at h',[round((a-t[0])/3600,1) for a,b,_ in gaps][:60])
    print('span days',(t[-1]-t[0])/86400)
    gt=np.array([x[0] for x in G]);j=np.searchsorted(gt,t,side='right')-1
    print('age',np.percentile(t-gt[j],[0,10,25,50,75,90,99]))
    print('new per cycle',collections.Counter(np.diff(j).tolist()).most_common())
    print('G byte variety',[collections.Counter(x[4][2*q:2*q+2] for x in G).most_common(5) for q in range(16)])
    print('bolus fields',[tuple(round(v,3) for v in b[1:]) for b in B[:6]])
