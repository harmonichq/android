"""The on-board figure Now shows (the pump's displayed one: boluses and basal against profile on its slower curve,
rebuilt here from the store) against the figure chosen; and which oref0 refusal stood before his corrections."""
import io,contextlib
src=open('grid.py').read().split("print(f'held-out half")[0]
exec(src)
T0=rt[0]-6*3600;nmin=(rt[-1]-T0)//60+2;devr=np.zeros(nmin)
for t,dur,rate,prof_ in db.execute('select t,duration_mins,basal_rate,profile_basal_rate from basal_events where duration_mins>0 and basal_rate is not null and profile_basal_rate is not null order by t'):
    a=(ts(t)-T0)//60;b=a+int(round(dur))
    if b<0 or a>=nmin:continue
    devr[max(a,0):min(b,nmin)]=(rate-prof_)/60.
SA=[0,60,120,270];SF=[1.,.78,.36,0.]
def slow(m):return float(np.interp(m,SA,SF)) if m<270 else 0.
W5=np.array([slow(5*k+2.5) for k in range(54)])
AGE=[0,15,30,45,60,90,120,150,180,220,225];FR=[.99,.92,.78,.62,.48,.27,.14,.07,.03,.005,0.]
abt=[b[0] for b in allb]
for r in rows:
    i=bisect.bisect_left(abt,r['t']-270*60);j=bisect.bisect_right(abt,r['t'])
    bs=sum(allb[x][1]*slow((r['t']-allb[x][0])/60) for x in range(i,j))
    e=(r['t']-T0)//60;d5=devr[e-270:e].reshape(54,5).sum(1)[::-1]
    r['pump']=max(0.,bs+float(d5@W5));r['bslow']=bs
    r['bob']=sum(allb[x][1]*float(np.interp((r['t']-allb[x][0])/60,AGE,FR)) for x in range(i,j) if r['t']-allb[x][0]<225*60)
def mk(key):
    def f(r):
        if not (r['allowed'] and r['warm']) or r['iob'] is None or not (r['isf']>0) or r['recent'] or r['largest']<=0:return 0.
        on=r[key];u=min(min((min(r['L'])-r['tgt'])/r['isf']-on,10.-on)/2,r['largest']);u=math.floor(u*20)/20;return u if u>=0.05 else 0.
    return f
print('medians, units: oref0 on board %.2f; pump displayed (rebuilt) %.2f; bolus only, pump display curve %.2f; bolus only, faster curve %.2f'%tuple(np.median([r[k] for r in rows if r['iob'] is not None]) for k in ('iob','pump','bslow','bob')))
line('oref0 as it runs today',lambda r:r['smb'])
line('bolus insulin still acting, faster curve (chosen)',mk('bob'))
line('the pump displayed figure, rebuilt (what Now shows)',mk('pump'))
line('bolus only on the pump display curve',mk('bslow'))
# which refusal stood at the last reading before each correction the chosen rule did not anticipate
f=mk('bob');why={}
for tb,ins,_,_ in MAN:
    W=rows[bisect.bisect_left(rt,tb-1800):bisect.bisect_right(rt,tb)]
    if not W:why['no reading']=why.get('no reading',0)+1;continue
    if max(f(r) for r in W)>=.05:continue
    r=W[-1];o=O[r['t']];rs=o.get('reason','');thr=r['tgt']-0.5*(r['tgt']-40);mg=re.search(r'minGuardBG (-?[\d.]+)',rs)
    if not r['warm']:k='model not warmed up'
    elif o.get('error'):k='oref0 gave an error (sensor check or old reading)'
    elif 'SMB disabled' in rs:k='oref0: glucose jumped more than 20%'
    elif mg and float(mg.group(1))<thr:k='oref0: its own forecast goes under its low threshold'
    elif r['bg']<=thr:k='oref0: glucose at or under its low threshold'
    elif r['recent']:k='bolus in the last 3 minutes'
    elif (min(r['L'])-r['tgt'])/r['isf']<=0:k='our forecast lowest point at or under target'
    else:k='on-board insulin covers the gap'
    why[k]=why.get(k,0)+1
print('corrections with no offer first, by what stood in the way:',why)
def f2(r):
    if not (r['jumpok'] and r['warm']) or r['iob'] is None or r['recent'] or r['largest']<=0:return 0.
    low=min(r['L']);thr=r['tgt']-0.5*(r['tgt']-40)
    if low<thr:return 0.
    on=r['bob'];u=min(min((low-r['tgt'])/r['isf']-on,10.-on)/2,r['largest']);u=math.floor(u*20)/20;return u if u>=0.05 else 0.
line('chosen figure; oref0 low-forecast refusal replaced by ours',f2)
