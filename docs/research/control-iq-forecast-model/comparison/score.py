"""Scores the pump's logged forecasts and oref0's replayed lines against later readings.
Prints aggregates only: no reading, dose or timestamp."""
import bisect, json, os, sqlite3, statistics as st, struct, sys
from collections import defaultdict

S = os.environ['HARMONIC_DATA']
EPOCH_2008 = 1199145600
PHOENIX = 7 * 3600  # the pump's wall clock is UTC-7 all year

def header(c): return (c[0] | c[1] << 8) & 0xFFF

h = sqlite3.connect(f'file:{S}/new/pumpdata_historylog?mode=ro', uri=True)
rows = h.execute('select seqId, pumpTimeSec, cargo from pumpdata_historylog order by seqId').fetchall()
by = defaultdict(list)
for seq, ts, c in rows: by[header(c)].append((ts, c))

# Displayed readings by their own time (pump clock seconds since 2008).
read = {}
for ts, c in by[399]:
    read[struct.unpack_from('<I', c, 18)[0]] = struct.unpack_from('<H', c, 16)[0]
rt = sorted(read)
rejected = sorted(struct.unpack_from('<I', c, 18)[0] for ts, c in by[428])

def near(times, t, tol=150):
    i = bisect.bisect_left(times, t)
    best = None
    for j in (i - 1, i):
        if 0 <= j < len(times) and abs(times[j] - t) <= tol and (best is None or abs(times[j] - t) < abs(best - t)):
            best = times[j]
    return best

def truth(t):
    n = near(rt, t)
    return None if n is None else read[n]

states = sorted((ts, c[10]) for ts, c in by[238])
st_t = [s[0] for s in states]
NAMES = {0: 'holding profile', 1: 'raising', 2: 'lowering', 3: 'stopped', 4: 'not in control'}
def state_at(t):
    i = bisect.bisect_right(st_t, t) - 1
    return None if i < 0 else states[i][1]

k_by_t = sorted((ts, struct.unpack_from('<H', c, 14)[0] / 100) for ts, c in by[327])
k_t = [x[0] for x in k_by_t]

cycles = []
for ts, c in by[227]:
    i = bisect.bisect_right(rt, ts - 92) - 1
    if i < 0 or ts - rt[i] > 420: continue          # no fresh reading behind this cycle
    based = rt[i]
    j = near(k_t, ts, 30)
    cycles.append(dict(ts=ts, based=based, bg=read[based], F=struct.unpack_from('<H', c, 14)[0] / 100,
                       K=None if j is None else dict(k_by_t)[j], state=state_at(ts + 200)))
print(f'pump cycles {len(by[227])}, with a fresh reading behind them {len(cycles)}, days {round((rt[-1]-rt[0])/86400,1)}')

def stats(errs):
    a = sorted(abs(e) for e in errs)
    if not a: return 'n=0'
    return (f'n={len(a):5d}  MAE {st.mean(a):5.1f}  median {st.median(a):5.1f}  p90 {a[int(.9*(len(a)-1))]:5.1f}  '
            f'bias {st.mean(errs):+5.1f}  within10 {100*sum(x<=10 for x in a)/len(a):3.0f}%  within20 {100*sum(x<=20 for x in a)/len(a):3.0f}%')

def line_base(based, bg, mins):
    p = truth(based - 900)
    return None if p is None else bg + (bg - p) * mins / 15

# oref0's replayed lines, keyed by reading time on the pump's clock.
oref = {}
p = f'{S}/oref-lines.jsonl'
if os.path.exists(p):
    for l in open(p):
        o = json.loads(l)
        oref[o['t'] - EPOCH_2008 - PHOENIX] = o
ot = sorted(oref)
print(f'oref0 answers {len(oref)}, with an error {sum("error" in o for o in oref.values())}')

def table(title, sel, mins):
    print(f'\n== {title}: {mins} minutes ahead')
    idx = mins // 5
    cols = defaultdict(list)
    for cy in sel:
        y = truth(cy['based'] + mins * 60)
        if y is None: continue
        o = oref.get(near(ot, cy['based'], 150)) if ot else None
        vals = {'hold': cy['bg'], 'straight line': line_base(cy['based'], cy['bg'], mins),
                'pump': cy['K'] if mins == 15 else cy['F'] if mins == 30 else None}
        if o and 'error' not in o:
            for name, key in (('oref0 insulin only', 'iob'), ('oref0 with carbs', 'cob'), ('oref0 on trend', 'uam'), ('oref0 zero basal', 'zt')):
                a = o.get(key)
                vals[name] = a[idx] if a and len(a) > idx else None
        need = [k for k in ('hold', 'straight line', 'pump', 'oref0 insulin only') if not (k == 'pump' and mins not in (15, 30)) and not (k.startswith('oref0') and not ot)]
        paired = all(vals.get(k) is not None for k in need)
        for k, v in vals.items():
            if v is not None:
                cols[k].append(v - y)
                if paired and k in need: cols['[same points] ' + k].append(v - y)
    for k in sorted(cols, key=lambda k: (k.startswith('['), k)): print(f'  {k:38s} {stats(cols[k])}')

if '--pump' in sys.argv or True:
    for m in (15, 30): table('all cycles', cycles, m)
    for s, name in NAMES.items():
        sel = [c for c in cycles if c['state'] == s]
        if len(sel) >= 30: table(f'pump {name}', sel, 30)
    rej = [c for c in cycles if any(0 <= c['based'] - r <= 1800 for r in rejected)]
    if rej: table('within 30 minutes after a rejected reading', rej, 30)
    print('\n== which lead time the pump\'s two values match best (MAE by minutes ahead)')
    for key in ('K', 'F'):
        out = []
        for m in range(5, 50, 5):
            e = [c[key] - truth(c['based'] + m * 60) for c in cycles if c[key] is not None and truth(c['based'] + m * 60) is not None]
            out.append(f'{m}m {st.mean(abs(x) for x in e):.1f}')
        print(f'  {key}: ' + '  '.join(out))

# oref0 alone over the whole replay window, against the same store's readings.
if oref:
    s = sqlite3.connect(f'file:{S}/ciq-snap.db?mode=ro&immutable=1', uri=True)
    import datetime as dt
    def sec(t): return int(dt.datetime.strptime(t, '%Y-%m-%d %H:%M:%S').replace(tzinfo=dt.timezone.utc).timestamp()) - EPOCH_2008
    sr = {sec(t): bg for t, bg in s.execute("select t, bg from cgm_readings where bg is not null and t >= '2026-11-20'")}
    stt = sorted(sr)
    def tr(t):
        n = near(stt, t); return None if n is None else sr[n]
    print(f'\n== oref0 over the whole replay ({len(oref)} answers, {round((ot[-1]-ot[0])/86400)} days), against the store\'s readings')
    for mins in (15, 30, 60, 120):
        idx = mins // 5; cols = defaultdict(list)
        for t in ot:
            o = oref[t]
            if 'error' in o or 'iob' not in o: continue
            y = tr(t + mins * 60); bg = tr(t)
            if y is None or bg is None: continue
            pv = tr(t - 900)
            cols['hold'].append(bg - y)
            if pv is not None: cols['straight line'].append(bg + (bg - pv) * mins / 15 - y)
            for name, key in (('oref0 insulin only', 'iob'), ('oref0 with carbs', 'cob'), ('oref0 on trend', 'uam'), ('oref0 zero basal', 'zt')):
                a = o.get(key)
                if a and len(a) > idx: cols[name].append(a[idx] - y)
        print(f'  -- {mins} minutes ahead')
        for k in sorted(cols): print(f'     {k:22s} {stats(cols[k])}')
    print('\n== oref0 eventual BG against the reading N minutes later (MAE)')
    out = []
    for mins in (30, 60, 90, 120, 180, 240):
        e = [oref[t]['eventualBg'] - tr(t + mins * 60) for t in ot if 'eventualBg' in oref[t] and tr(t + mins * 60) is not None]
        out.append(f'{mins}m {st.mean(abs(x) for x in e):.1f} (n={len(e)})')
    print('  ' + '  '.join(out))
