"""The chosen sizing rule (low check on Harmonic's forecast) and oref0, split by time since the last carb entry. Held-out half. Aggregates only."""
import io,contextlib
with contextlib.redirect_stdout(io.StringIO()):exec(open('grid2.py').read())
def since(t):
    i=bisect.bisect_right(carbt,t);return (t-carbt[i-1])/60 if i else 1e9
G=(('within 1 h of a carb entry',0,60),('1 to 3 h after',60,180),('over 3 h after',180,1e12),('all',0,1e12))
print(f'his carb-free pump corrections: {len(MAN)} (whole span)')
for nm,lo,hi in G:
    sel=[r for r in R2 if lo<=since(r['t'])<hi];man=[m for m in MAN if lo<=since(m[0])<hi]
    print(f'== {nm}: {100*len(sel)/len(R2):.0f}% of readings; {len(man)} of his corrections ({100*len(man)/len(MAN):.0f}%)')
    for lab,f in (('oref0',lambda r:r['smb']),('chosen rule',f2)):
        U=np.array([f(r) for r in sel]);mk=U>=.05;Sg=[r for r,x in zip(sel,mk) if x];u=U[mk]
        after=np.array([r['lo3']-x*r['isf'] for r,x in zip(Sg,u)]);tg=np.array([r['tgt'] for r in Sg]);hit=0
        for tb,*_ in man:
            W=rows[bisect.bisect_left(rt,tb-1800):bisect.bisect_right(rt,tb)];hit+=bool(W) and max(f(r) for r in W)>=.05
        print(f"   {lab:12s} readings with a suggestion {100*mk.mean():4.1f}%  share of all suggested units {100*u.sum()/max(1e-9,sum(x for x in (f(r) for r in R2) if x>=.05)):3.0f}% | room {100*(after>=tg).mean():3.0f}%  under 70 {100*(after<70).mean():4.1f}% | offered before his correction {100*hit/max(1,len(man)):3.0f}%")
