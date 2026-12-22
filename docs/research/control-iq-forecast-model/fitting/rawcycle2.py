"""Assemble one row per 5-minute cycle from the raw records and print stretches where basal is not at profile."""
import sqlite3, struct, sys, pickle
con = sqlite3.connect("file:PATH_TO_A_COPY_OF/pumpdata_historylog?mode=ro", uri=True)
rows = con.execute("select seqId,typeId,pumpTimeSec,cargo from pumpdata_historylog order by seqId").fetchall()
cyc = []; cur = None
ev = []
for seq, ty, t, c in rows:
    d = c[10:]
    if ty == 399:
        cur = dict(t=t, g=struct.unpack("<H", d[6:8])[0], rate=struct.unpack("<b", d[3:4])[0], cgm_raw=d.hex()); cyc.append(cur)
    elif cur is None: continue
    elif ty == 227:
        u = struct.unpack("<8H", d); cur.update(t227=t - cur["t"], a0=u[0], a1=u[1], F=u[2] / 100, prof227=u[3], X=u[4] / 1000, lim=u[5] / 1000, b12=d[12], b13=d[13], b14=d[14], b15=d[15])
    elif ty == 71:
        u = struct.unpack("<8H", d); cur.update(k0=u[0], k1=u[1], K=u[2] / 100, k3=u[3], k4=u[4], k5=u[5], k6=u[6], k7=u[7])
    elif ty == 237:
        f = struct.unpack("<4f", d); cur.update(m0=f[0], m1=f[1], m2=f[2], m3=f[3], t237=t - cur["t"])
    elif ty == 279:
        u = struct.unpack("<8H", d); cur.update(src=u[0], cmd=u[2], prof=u[3], alg=u[4], temp=u[5], tb=t - cur["t"])
    elif ty == 81:
        f = struct.unpack("<3f", d[:12]); cur.update(dtb=f[0], lastbasal=f[1], piob=f[2])
    elif ty == 332:
        f = struct.unpack("<2f", d[:8]); cur.update(tdi_a=f[0], tdi_b=f[1], tdi_c=struct.unpack("<H", d[8:10])[0])
    elif ty in (238, 229, 230, 313, 64, 65, 66, 20, 280, 55, 434, 427, 16, 48, 11, 12):
        ev.append((t, ty, d.hex())); cur.setdefault("ev", []).append(ty)
pickle.dump((cyc, ev), open("rawcyc2.pkl", "wb"))
print("cycles", len(cyc), " with t227:", sum("F" in c for c in cyc), " with basal:", sum("cmd" in c for c in cyc))
import collections
for k in ("a0", "a1", "b12", "b13", "b14", "b15", "k0", "k1", "k4", "k5", "k6", "k7", "src", "temp", "t227", "tb"):
    print(k, collections.Counter(c.get(k) for c in cyc).most_common(8))
start = int(sys.argv[1]) if len(sys.argv) > 1 else None
idx = [i for i, c in enumerate(cyc) if c.get("cmd") is not None and c["cmd"] != c["prof"]]
print("cycles off profile:", len(idx))
if start is None: start = idx[0] - 6
print("  i   g rate |  F(227)  X(227)  lim   b12 b13 b14 b15 a0 a1 |  K(71) k3 k5 |  m0    m1        m2      | src cmd  prof alg  | piob  ev")
for i in range(start, start + 75):
    c = cyc[i]; g = lambda k, f="{}": f.format(c[k]) if k in c else "-"
    print(f"{i:4d} {c['g']:3d} {c['rate']:+3d} | {g('F','{:7.2f}')} {g('X','{:6.3f}')} {g('lim','{:6.3f}')} {g('b12')} {g('b13')} {g('b14')} {g('b15')} {g('a0')} {g('a1')} | {g('K','{:7.2f}')} {g('k3')} {g('k5')} | {g('m0','{:5.3f}')} {g('m1','{:9.2e}')} {g('m2','{:9.2e}')} | {g('src')} {g('cmd')} {g('prof')} {g('alg')} | {g('piob','{:.2f}')} {c.get('ev','')}")
