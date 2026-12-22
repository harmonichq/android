"""What moves in the rule's amounts when the model gets an empty cycle for each missing five minutes. Aggregates only."""
import io,contextlib
src=open('plateau.py').read().replace("    sel=[r for r","    OUT[pk]=(rows,rule)\n    return\n    sel=[r for r",1).split("run('store2.pkl'")[0]
OUT={}
with contextlib.redirect_stdout(io.StringIO()):
    exec(src)
    for pk,jl in (('store2.pkl','oref-smb.jsonl'),('store3.pkl','oref-smb.jsonl'),('store_ja.pkl','oref-julaug.jsonl'),('store3_ja.pkl','oref-julaug.jsonl')):run(pk,jl,pk)
for a,b,lab in (('store2.pkl','store3.pkl','November and December'),('store_ja.pkl','store3_ja.pkl','July and August')):
    (R0,f0),(R1,f1)=OUT[a],OUT[b];U0=np.array([f0(r) for r in R0]);U1=np.array([f1(r) for r in R1]);days=(R0[-1]['t']-R0[0]['t'])/86400
    w0=np.mean([r['warm'] for r in R0]);w1=np.mean([r['warm'] for r in R1])
    dl=np.array([abs(min(x['L'])-min(y['L'])) for x,y in zip(R0,R1)])
    print(f"{lab}: {len(R0)} readings; same amount on {100*np.mean(U0==U1):.1f}%; offers {100*np.mean(U0>=.05):.1f}% -> {100*np.mean(U1>=.05):.1f}%; units a day if all taken {U0.sum()/days:.1f} -> {U1.sum()/days:.1f}; warmed up {100*w0:.1f}% -> {100*w1:.1f}%; Lowest moved by more than 5 mg/dL on {100*np.mean(dl>5):.1f}% (largest {dl.max():.0f})")
