"""Of the flat-and-high stretches that went under 70 within three hours: what insulin or carbs came between the start and the low."""
import io,contextlib
src=open('plateau.py').read().replace("    why={}\n","    OUT[label]=(ep,rows,rt)\n    why={}\n",1)
OUT={}
with contextlib.redirect_stdout(io.StringIO()):exec(src)
tot={}
for label,(ep,rows,rt) in OUT.items():
    c={}
    lows=[e for e in ep if e['lo3']<70]
    for e in lows:
        k=bisect.bisect_left(rt,e['t']);tl=next(rows[x]['t'] for x in range(k,len(rows)) if rows[x]['bg']<70)
        B=allb[bisect.bisect_right(abt,e['t']):bisect.bisect_right(abt,tl)]
        own=[b for b in B if b[3] in (0,4) and b[2]==0];meal=[b for b in B if b[2]>0];auto=[b for b in B if b[3]==3]
        key=('a new meal bolus came first' if meal else 'two or more of his carb-free boluses' if len(own)>=2 else 'one of his carb-free boluses' if own else "only Control-IQ's automatic boluses" if auto else 'no bolus at all in between')
        c[key]=c.get(key,0)+1;tot[key]=tot.get(key,0)+1
    print(label,': stretches',len(ep),'; went under 70 within three hours',len(lows),c)
print('both periods:',tot)
# in the stretches that went low: did either suggester offer between the start and the low?
def rule_(r):
    if not (r['ok'] and r['warm']) or r['iob'] is None or r['recent'] or r['largest']<=0:return 0.
    low=min(r['L']);thr=r['tgt']-0.5*(r['tgt']-40)
    if not low>=thr:return 0.
    on=r['bob'];u=min(min((low-r['tgt'])/r['isf']-on,10.-max(0.,r['iob']))/2,r['largest']);u=math.floor(u*20)/20;return u if u>=.05 else 0.
T=dict(n=0,o=0,r=0,both=0,ou=0.,ru=0.);N=dict(n=0,o=0,r=0)
for label,(ep,rows,rt) in OUT.items():
    for e in ep:
        k=bisect.bisect_left(rt,e['t'])
        if e['lo3']<70:
            j=next(x for x in range(k,len(rows)) if rows[x]['bg']<70)
        else:j=bisect.bisect_right(rt,e['t']+3*3600)
        W=rows[k:j];so=sum(r['smb'] for r in W if r['smb']>=.05);sr=sum(rule_(r) for r in W)
        D=T if e['lo3']<70 else N
        D['n']+=1;D['o']+=so>0;D['r']+=sr>0
        if e['lo3']<70:T['both']+=so>0 and sr>0
print('went low:',T,' did not:',N)
