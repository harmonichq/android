"""Positive evidence that oref0 reached its microbolus decision (its answer carries an eventual BG), against the gate the replay used."""
import io,contextlib
with contextlib.redirect_stdout(io.StringIO()):exec(open('grid2.py').read())
ev=lambda r:O[r['t']].get('eventualBg') is not None
print('readings:',len(rows),'; oref0 answer has an eventual BG:',sum(map(ev,rows)),'; passed the replay gate without one:',sum(r['jumpok'] and not ev(r) for r in rows),'; has one but an error:',sum(ev(r) and bool(O[r['t']].get('error')) for r in rows))
print('eventual BG under target where the replay gate passed: %.0f%% of gate-passed readings'%(100*np.mean([O[r['t']]['eventualBg']<r['tgt'] for r in rows if r['jumpok'] and ev(r)])))
def f3(r):return f2(r) if ev(r) else 0.
def f4(r):return f2(r) if ev(r) and O[r['t']]['eventualBg']>=r['tgt'] else 0.
line('chosen rule as replayed',f2);line('chosen rule, eventual BG required to be present',f3);line("chosen rule, also oref0's eventual BG at or above target",f4)
