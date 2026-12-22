import io,contextlib
src=open('loop.py').read().split("# --- 1. the rules")[0]
with contextlib.redirect_stdout(io.StringIO()):exec(src)
s=np.r_[0,0,mi,0,0,0,0];out=[]
for k in range(1,73):
    out.append(s[0]);s=P1@s
print('glucose change per unit, pump holding its rate, by minutes after:',{5*k:round(float(out[k]),1) for k in (3,6,9,12,18,24,36,48,71)})
print('lowest: %.1f at %d minutes'%(min(out),5*int(np.argmin(out))))
print('30-minute forecast change per unit already on board at its strongest: %.1f'%min(Fr[2:6]@np.linalg.matrix_power(Mi,k)@mi for k in range(60)))
print('pump correction factor field, median: %.0f mg/dL per unit'%np.median(cf))
