import pickle,math,numpy as np
rows=pickle.load(open('store51.pkl','rb'));MAXIOB=10.
def floor5(u):return math.floor(u*20+1e-9)/20
def size(r,need):
    thr=r['tgt']-0.5*(r['tgt']-40)
    if r['recent'] or min(r['L'])<thr or r['bg']<thr:return 0.
    u=floor5(min(need/2,r['largest'],MAXIOB-r['iob']));return u if u>=0.05 else 0.
gap=lambda r,a:(min(r['L'][a:])-r['tgt'])/r['isf']
R={'oref0':lambda r:r['smb'],'C 30-120 less on board':lambda r:size(r,gap(r,5)-max(0,r['iob'])),'C2 75-120 less on board':lambda r:size(r,gap(r,14)-max(0,r['iob'])),'C3 5-120 less on board':lambda r:size(r,gap(r,0)-max(0,r['iob']))}
day=np.array([r['t']//86400 for r in rows]);days=np.unique(day);lo=np.array([r['lo3'] for r in rows]);isf=np.array([r['isf'] for r in rows]);tg=rows[0]['tgt']
U={k:np.array([f(r) for r in rows]) for k,f in R.items()}
def stats(u,idx):
    m=u[idx]>=0.05;a=lo[idx][m]-u[idx][m]*isf[idx][m];return (a<70).mean(),(a>=tg).mean(),m.mean()
rng=np.random.default_rng(1);byday={d:np.where(day==d)[0] for d in days}
for k in U:
    if k=='oref0':continue
    D=[]
    for _ in range(400):
        idx=np.concatenate([byday[d] for d in rng.choice(days,len(days))])
        a=stats(U[k],idx);b=stats(U['oref0'],idx);D.append((a[0]-b[0],a[1]-b[1],a[2]-b[2]))
    D=np.array(D)*100;s=stats(U[k],np.arange(len(rows)))
    print(f"{k:26s} suggests {100*s[2]:2.0f}% room {100*s[1]:2.0f}% under70 {100*s[0]:2.0f}% | against oref0, points (95% range by resampling days): under 70 {np.percentile(D[:,0],2.5):+.1f} to {np.percentile(D[:,0],97.5):+.1f}; room {np.percentile(D[:,1],2.5):+.1f} to {np.percentile(D[:,1],97.5):+.1f}; share of cycles {np.percentile(D[:,2],2.5):+.1f} to {np.percentile(D[:,2],97.5):+.1f}")
both=(U['oref0']>=.05)&(U['C 30-120 less on board']>=.05);print('cycles where both suggest: %d; only oref0: %d; only C: %d'%(both.sum(),((U['oref0']>=.05)&~both).sum(),((U['C 30-120 less on board']>=.05)&~both).sum()))
for nm,mk in (('only oref0',(U['oref0']>=.05)&~both),('only C',(U['C 30-120 less on board']>=.05)&~both),('both',both)):
    print(f'   {nm:10s} 3h low at or above target {100*(lo[mk]>=tg).mean():.0f}%, under 70 {100*(lo[mk]<70).mean():.0f}%')
