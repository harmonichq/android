"""oref0, Harmonic's rule and Loop (its own code) on the same readings, scored on decisions, not on forecast closeness.
1. Before each of his own carb-free corrections: did it offer, how early.  2 and 3. At moments 30 or more above target with no bolus of
his and no carbs for the next three hours, so what followed is what no action did: was offering, or staying quiet, right. Aggregates only."""
import io,contextlib,json
src=open('plateau.py').read().replace("    sel=[r for r","    OUT[label]=(rows,rt,ix,rule,later)\n    sel=[r for r",1)
OUT={}
with contextlib.redirect_stdout(io.StringIO()):exec(src)
own=[b for b in allb if b[3] in (0,4)];ownt=[b[0] for b in own]
for label,lf in (('November and December','loop-nd'),('July and August','loop-ja')):
    rows,rt,ix,rule,later=OUT[label];LO={}
    for l in open(f'{S}/loop-run/{lf}.out.jsonl'):
        o=json.loads(l);LO[o['t']]=o
    F={'oref0':lambda r:r['smb'],'our rule':rule,'Loop':lambda r:LO[r['t']].get('auto',0.) if r['t'] in LO else 0.}
    days=(rows[-1]['t']-rows[0]['t'])/86400
    print(f'== {label}: {len(rows)} readings, {days:.0f} days')
    for nm,f in F.items():
        U=np.array([f(r) for r in rows]);print(f'   {nm:8s} offers on {100*np.mean(U>=.05):4.1f}% of readings, median offer {np.median(U[U>=.05]):.2f} U')
    # 1. his own carb-free corrections
    cor=[b for b in own if b[2]==0 and rt[0]+7200<b[0]<rt[-1]]
    print(f'   1. his own carb-free corrections: {len(cor)}, median {np.median([b[1] for b in cor]):.1f} U')
    for nm,f in F.items():
        hit=0;lead=[]
        for b in cor:
            W=rows[bisect.bisect_left(rt,b[0]-7200):bisect.bisect_right(rt,b[0])];off=[r for r in W if f(r)>=.05]
            if any(r['t']>=b[0]-3600 for r in off):hit+=1
            if off:lead.append((b[0]-off[0]['t'])/60)
        print(f'      {nm:8s} offered in the hour before {100*hit/len(cor):3.0f}%; first offer in the two hours before, median {np.median(lead) if lead else float("nan"):3.0f} min ahead')
    # 2 and 3. clean high moments
    def clean(r):
        a=r['t'];b=a+3*3600
        return bisect.bisect_right(ownt,b)==bisect.bisect_right(ownt,a) and bisect.bisect_right(carbt,b)==bisect.bisect_right(carbt,a)
    sel=[r for r in rows if r['warm'] and r['bg']>=r['tgt']+30 and clean(r) and later(r,120) is not None]
    ep=[];last=-1e12
    for r in sel:
        if r['t']-last>3600:ep.append(r)
        last=r['t']
    def kind(r):
        return 'low' if r['lo3']<70 else 'high' if later(r,120)>=r['tgt']+30 else 'down'
    K=[kind(e) for e in ep];n=len(ep)
    print(f"   2 and 3. high moments left alone for three hours: {n}; then stayed high {100*K.count('high')/n:.0f}%, came down {100*K.count('down')/n:.0f}%, went under 70 {100*K.count('low')/n:.0f}%")
    for nm,f in F.items():
        o=[any(f(x)>=.05 for x in rows[ix[e['t']]:bisect.bisect_right(rt,e['t']+1800)]) for e in ep]
        A=[k for k,y in zip(K,o) if y];Q=[k for k,y in zip(K,o) if not y]
        p=lambda L,k:100*L.count(k)/len(L) if L else float('nan')
        print(f"      {nm:8s} offered at {len(A):3d}: stayed high {p(A,'high'):3.0f}%, came down {p(A,'down'):3.0f}%, went low {p(A,'low'):3.0f}% | quiet at {len(Q):3d}: stayed high {p(Q,'high'):3.0f}%, came down {p(Q,'down'):3.0f}%, went low {p(Q,'low'):3.0f}%")
