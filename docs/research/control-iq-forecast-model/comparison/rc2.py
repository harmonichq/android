"""In his flat-and-high stretches where the rule holds back for meal insulin: does running above the forecast (Loop's discrepancy)
tell apart the ones still high two hours later from the ones that came down?"""
import io,contextlib
src=open('plateau.py').read().replace("    why={}\n","    OUT[label]=(ep,rows,rt,rule,later)\n    why={}\n",1)
OUT={}
with contextlib.redirect_stdout(io.StringIO()):exec(src)
X=[]
for label,(ep,rows,rt,rule,later) in OUT.items():
    for e in ep:
        if rule(e)>=.05:continue
        k=bisect.bisect_left(rt,e['t']-1800-150)
        if not (k<len(rows) and abs(rows[k]['t']-(e['t']-1800))<=150):continue
        d=e['bg']-rows[k]['L'][5];b2=later(e,120)
        if b2 is None:continue
        X.append((d,b2>=e['tgt']+30,e['lo3']<70,b2-e['bg']))
d=np.array([x[0] for x in X]);hi=np.array([x[1] for x in X]);lo=np.array([x[2] for x in X])
print('held-back stretches scored:',len(X),'; still high two hours on:',int(hi.sum()),'; went under 70:',int(lo.sum()))
print('running above the 30-minute-old forecast by (median): still high %+.0f, came down %+.0f, went low %+.0f'%(np.median(d[hi]),np.median(d[~hi]),np.median(d[lo]) if lo.any() else float('nan')))
for cut in (0,10,20):
    m=d>=cut;print(f'  above the forecast by {cut}+ : {int(m.sum())} stretches; still high two hours on {100*hi[m].mean():.0f}% (others {100*hi[~m].mean():.0f}%); went under 70: {100*lo[m].mean():.0f}% (others {100*lo[~m].mean():.0f}%)')
print('link between the gap to the old forecast and the change over the next two hours: r=%+.2f'%np.corrcoef(d,[x[3] for x in X])[0,1])
