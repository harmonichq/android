"""How much of an extra small bolus the simulated pump takes back over two hours. Aggregates only."""
import io,contextlib
src=open('loop.py').read().split("R={a:[sim(i,a)")[0]
src=src.replace("def sim(i,auto):","def sim(i,auto,extra=0.):").replace("        since+=5;tot+=dv;hist.append(dv)","        if step==1:dv+=extra\n        since+=5;tot+=dv;hist.append(dv)")
assert "extra=0." in src and "dv+=extra" in src
with contextlib.redirect_stdout(io.StringIO()):exec(src)
NM={0:'holding profile',1:'raising',2:'lowering',3:'stopped',4:'not in control'}
idx=[i for i in range(91,N) if np.isfinite(K[i])]
for auto in (False,True):
    base={i:sim(i,auto) for i in idx}
    for b in (0.3,0.6,1.0):
        rows=[]
        for i in idx:
            o,tot,nb=sim(i,auto,b);o0,tot0,nb0=base[i]
            back=(tot0-(tot-b))/b                      # share of the extra insulin removed elsewhere
            rows.append((state_at(int(t[i])+200),back,o0[24]-o[24],k3[i]))
        r=np.array([(x[1],x[2]) for x in rows]);st=np.array([x[0] if x[0] is not None else -1 for x in rows]);g=np.array([x[3] for x in rows])
        print(f"\nextra {b} U, simulated pump {'with' if auto else 'without'} automatic bolus, n={len(r)}")
        print('   share taken back over two hours: mean %3.0f%%, median %3.0f%%, one in ten above %3.0f%%, none taken back in %3.0f%% of cycles'%(100*r[:,0].mean(),100*np.median(r[:,0]),100*np.percentile(r[:,0],90),100*(r[:,0]<0.01).mean()))
        print('   forecast at two hours lowered by: mean %.1f, median %.1f mg/dL (with the pump holding its rate instead: %.1f)'%(r[:,1].mean(),np.median(r[:,1]),-(np.linalg.matrix_power(P1,23)@np.r_[0,0,mi,0,0,0,0])[0]*b))
        for k,nm in NM.items():
            m=st==k
            if m.sum()>20:print(f'      pump {nm:16s} n={m.sum():4d} mean share back {100*r[m,0].mean():3.0f}%  glucose lowered {r[m,1].mean():5.1f}')
        for lo,hi in ((0,100),(100,140),(140,180),(180,400)):
            m=(g>=lo)&(g<hi)
            if m.sum()>20:print(f'      smoothed glucose {lo:3d} to {hi:3d}  n={m.sum():4d} mean share back {100*r[m,0].mean():3.0f}%  glucose lowered {r[m,1].mean():5.1f}')
