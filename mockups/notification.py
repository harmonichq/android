"""The standing notification with a glucose chart (#137): collapsed and expanded, in a dark and a light
shade, at true dp on a 360 dp wide phone (Samsung S22). Every reading is made up.
Usage: python3 notification.py [sheet ...]   Writes now/nc1-*.png.

Geometry is Android's notification as drawn by AOSP and One UI, to be checked on the phone: card 12 dp
in from each edge (336 dp), 16 dp padding, so 304 dp of content; collapsed is the standard template
(icon, title · age, one line of text); expanded is a decorated custom view, under 256 dp."""
import math, os, sys
HERE = os.path.dirname(os.path.abspath(__file__))
want = sys.argv[1:]
sys.argv = [sys.argv[0], "-none-"]          # load now.py's drawing without redrawing its sheets
W = {"__file__": f"{HERE}/now.py"}; exec(open(W["__file__"]).read(), W)
sys.argv = [sys.argv[0]] + want
P = type("P", (), W)
icon, BLUE, ONBLUE, INK, META, RULE, SURF, RAIL = P.icon, P.BLUE, P.ONBLUE, P.INK, P.META, P.RULE, P.SURF, P.RAIL
OK, HIGH, LOW, AMBER = P.OK, P.HIGH, P.LOW, "#d7a75c"
TARGET = "#7ec476"
P.I["chev"] = '<path d="M9 6l6 6-6 6"/>'
shoot = W["shoot"]

# Shades. Ours is colorized (a foreground service's notification may be) in Surface, in both shades.
SHADE = {"dark": dict(bg="linear-gradient(#141516,#0a0a0b)", card="#2a2a2c", ink="#ececee", meta="#a2a3a7", chip="#3a3a3d"),
         "light": dict(bg="linear-gradient(#e6e8ee,#d4d7df)", card="#fbfbfd", ink="#1c1c1f", meta="#5d6067", chip="#c3c6cf")}

# --- Readings: one every 5 minutes over 3 hours, ending at 2:30. Made up.
N = 37
def series(f): return [round(f(i)) for i in range(N)]
USUAL = series(lambda i: 118 + 70*math.exp(-((i-12)/6)**2) - 14*math.exp(-((i-27)/5)**2) + 26/(1+math.exp(-(i-33)/1.6)))
LOWS = series(lambda i: 150 - 96/(1+math.exp(-(i-24)/4.5)))
HIGHS = series(lambda i: 150 + 100/(1+math.exp(-(i-20)/4)))
UNDER = series(lambda i: 120 - 90/(1+math.exp(-(i-26)/3.5)))
OVER = series(lambda i: 190 + 230/(1+math.exp(-(i-22)/4)))

def value(v): return 40 if v is not None and v < 40 else (400 if v is not None and v > 400 else v)
def level(v): return "low" if v < 70 else "high" if v > 180 else "ok"
COL = {"low": LOW, "high": HIGH, "ok": OK}

def chart(vals, w=304, h=116, old=0, until=None):
    """Dots for [vals] (None is a missing reading), 3 hours to the right edge. With [old] minutes,
    the last dot is solid and a dotted trail runs to a hollow ring at the right edge, as Now draws it."""
    x1, y0, y1 = w - 34, 8, h - 22
    shown = [value(v) for v in vals if v is not None] or [120]
    lo, hi = min(50, min(shown) - 10), max(220, max(shown) + 10)
    Y = lambda g: y1 - (g - lo) / (hi - lo) * (y1 - y0)
    span = 180  # minutes
    X = lambda m: x1 * m / span          # m: minutes from 11:30
    s = [f'<svg width="{w}" height="{h}" style="display:block">']
    for g in (180, 70):
        s.append(f'<path d="M0 {Y(g):.1f}H{x1+4}" stroke="{TARGET}" stroke-opacity=".6" stroke-width="1.5" stroke-dasharray="1 5" stroke-linecap="round"/>'
                 f'<text x="{w}" y="{Y(g)+4:.1f}" text-anchor="end" font-size="12" fill="{META}">{g}</text>')
    pts = [(i * 5 - old, v) for i, v in enumerate(vals) if v is not None]   # shift left by [old] minutes
    pts = [(m, v) for m, v in pts if m >= 0]
    for m, v in pts[:-1]:
        s.append(f'<circle cx="{X(m):.1f}" cy="{Y(value(v)):.1f}" r="2.6" fill="{COL[level(v)]}"/>')
    if pts:
        m, v = pts[-1]; c = COL[level(v)]; x, y = X(m), Y(value(v))
        if old:
            s.append(f'<circle cx="{x:.1f}" cy="{y:.1f}" r="4" fill="{c}"/>')
            if x + 10 < x1 - 8:
                s.append(f'<path d="M{x+10:.1f} {y:.1f}H{x1-8:.1f}" stroke="{META}" stroke-width="2.2" stroke-dasharray=".01 6" stroke-linecap="round"/>')
            s.append(f'<circle cx="{x1:.1f}" cy="{y:.1f}" r="4" fill="none" stroke="{META}" stroke-width="2"/>')
        else:
            s.append(f'<circle cx="{x:.1f}" cy="{y:.1f}" r="7.5" fill="{c}" opacity=".28"/><circle cx="{x:.1f}" cy="{y:.1f}" r="4" fill="#fff" stroke="{c}" stroke-width="2.4"/>')
    for m, t, a in ((0, "11:30", "start"), (60, "12:30", "middle"), (120, "1:30", "middle"), (180, "2:30", "middle")):
        s.append(f'<text x="{X(m) if m < 180 else x1:.1f}" y="{h-5}" text-anchor="{a}" font-size="12" fill="{META}">{t}</text>')
    return "".join(s) + "</svg>"

# --- The number and arrow, as Now colours them.
DEG = {"↑": -90, "↗": -45, "→": 0, "↘": 45, "↓": 90}
def arrow(t, c, s):
    return f'<span style="display:inline-block;transform:rotate({DEG[t] + 45}deg);line-height:0">{icon("up", s, c, 2.6)}</span>'
def reading(vals, trend, old=False):
    v = vals[-1]
    num = "<40" if v < 40 else ">400" if v > 400 else str(v)
    lv = level(v)
    nc = META if old else (LOW if lv == "low" else HIGH if lv == "high" else INK)
    ac = META if old else (OK if lv == "ok" else nc)
    return num.replace("<", "&lt;").replace(">", "&gt;"), nc, ac

# --- The two views.
def header(age, up):
    chev = f'<span style="width:28px;height:24px;border-radius:12px;background:#ffffff14;display:grid;place-items:center;margin-left:auto">{icon("chev", 14, INK, 2.2).replace("<svg", "<svg style=transform:rotate(" + ("-90" if up else "90") + "deg)")}</span>'
    return chev
def appicon(s=38):
    return f'<span style="width:{s}px;height:{s}px;border-radius:{s//2}px;background:{BLUE};display:grid;place-items:center;flex:none">{icon("drop", s*0.5, ONBLUE)}</span>'

def collapsed(st):
    if st.get("none"):
        title = f'<span style="color:{AMBER}">No reading</span>'
    else:
        num, nc, ac = st["r"]
        title = f'<span style="color:{nc}">{num}</span> {arrow(st["trend"], ac, 15)}'
    age = f' <span style="font-weight:400;color:{META};font-size:14px">· {st["age"]}</span>' if st.get("age") else ""
    line = (f'<span style="color:{AMBER}">Pump not connected</span>' if st.get("nopump") else f'On board <b style="color:{INK};font-weight:500">{st.get("iob","2.45")} U</b>')
    return (f'<div class="nt" style="display:flex;gap:14px;align-items:center;min-height:76px">{appicon()}'
            f'<div style="flex:1;min-width:0"><div style="font-size:16px;font-weight:600;display:flex;align-items:center;gap:4px;white-space:nowrap">{title}{age}</div>'
            f'<div style="font-size:14px;color:{META};margin-top:3px;white-space:nowrap">{line}</div></div>{header(st.get("age"), False)}</div>')

def expanded(st):
    age = f' · {st["age"]}' if st.get("age") else ""
    head = f'<div style="display:flex;align-items:center;gap:8px;font-size:13px;color:{META};height:24px">{appicon(20)}Harmonic{age}{header(None, True)}</div>'
    if st.get("none"):
        left = (f'<div><div style="font-size:34px;font-weight:600;line-height:38px;color:{AMBER};letter-spacing:.02em">– –</div>'
                f'<div style="font-size:14px;color:{AMBER};font-weight:500">No reading</div></div>')
    else:
        num, nc, ac = st["r"]
        left = f'<div style="display:flex;align-items:center;gap:8px;font-size:34px;font-weight:600;line-height:38px;letter-spacing:-.02em;color:{nc}">{num}{arrow(st["trend"], ac, 24)}</div>'
    right = (f'<div style="color:{AMBER};font-size:14px;font-weight:500;text-align:right">Pump not connected</div>' if st.get("nopump") else
             f'<div style="text-align:right"><div style="font-size:12px;color:{META}">On board</div><div style="font-size:17px;font-weight:600">{st.get("iob","2.45")} <span style="font-size:13px;font-weight:400;color:{META}">U</span></div></div>')
    row = f'<div style="display:flex;justify-content:space-between;align-items:center;margin-top:10px;min-height:44px">{left}{right}</div>'
    return f'<div class="nt">{head}{row}<div style="margin-top:10px">{chart(st["vals"], w=st.get("w", 304), old=st.get("old", 0))}</div></div>'

def ours(view, st, tile=False):
    body = (collapsed if view == "c" else expanded)(st)
    return f'<div style="background:{SURF};color:{INK};border-radius:24px;padding:{"10px 16px" if view == "c" else "14px 16px 14px"};margin:0 12px">{body}</div>'

def other(sh):
    s = SHADE[sh]
    return (f'<div style="background:{s["card"]};color:{s["ink"]};border-radius:24px;padding:14px 16px;margin:6px 12px 0;display:flex;gap:14px;align-items:center;min-height:76px">'
            f'<span style="width:38px;height:38px;border-radius:19px;background:#5b7fd1;display:grid;place-items:center;flex:none">{icon("day", 20, "#fff")}</span>'
            f'<div style="flex:1"><div style="font-size:16px;font-weight:500">Dentist <span style="font-weight:400;color:{s["meta"]};font-size:14px">· 1h</span></div>'
            f'<div style="font-size:14px;color:{s["meta"]};margin-top:3px">Tomorrow, 9:00 AM</div></div>'
            f'<span style="width:28px;height:24px;border-radius:12px;background:{s["chip"]}"></span></div>')

def phone(sh, view, st, above=False):
    s = SHADE[sh]
    qs = (f'<div style="display:flex;gap:10px;padding:8px 20px 16px">' + "".join(f'<span style="flex:1;height:52px;border-radius:26px;background:{s["chip"]}"></span>' for _ in range(4)) + '</div>')
    sb = f'<div class="sb" style="color:{s["ink"]}"><span>2:30</span><span>100%</span></div>'
    stack = (other(sh) + '<div style="height:6px"></div>' + ours(view, st)) if above else (ours(view, st) + other(sh))
    return f'<div class="ph" style="background:{s["bg"]}">{sb}{qs}{stack}</div>'

def lock(st):
    clock = f'<div style="text-align:center;font-size:72px;font-weight:300;margin:70px 0 6px;letter-spacing:-.02em;color:#f2f2f2">2:30</div><div style="text-align:center;font-size:15px;color:#cfcfcf;margin-bottom:34px">Sun, Dec 20</div>'
    return f'<div class="ph" style="background:radial-gradient(420px 500px at 30% 20%,#2b3346,#0b0c10)"><div class="sb"><span></span><span>100%</span></div>{clock}{ours("e", st)}</div>'

def fallback(view, st):
    """If One UI ignores colorize: a white card; the expanded content sits on its own dark tile so the glucose colours stay fixed."""
    s = SHADE["light"]
    if view == "c":
        num, nc, ac = st["r"]
        card = (f'<div style="background:{s["card"]};color:{s["ink"]};border-radius:24px;padding:10px 16px;margin:0 12px"><div style="display:flex;gap:14px;align-items:center;min-height:76px">{appicon()}'
                f'<div style="flex:1"><div style="font-size:16px;font-weight:600;display:flex;align-items:center;gap:4px">{num} {arrow(st["trend"], s["ink"], 15)}<span style="font-weight:400;color:{s["meta"]};font-size:14px">· {st["age"]}</span></div>'
                f'<div style="font-size:14px;color:{s["meta"]};margin-top:3px">On board <b style="color:{s["ink"]};font-weight:500">2.45 U</b></div></div>'
                f'<span style="width:28px;height:24px;border-radius:12px;background:{s["chip"]};display:grid;place-items:center">{icon("chev", 14, s["ink"], 2.2).replace("<svg", "<svg style=transform:rotate(90deg)")}</span></div></div>')
    else:
        e = expanded(dict(st, w=284))
        h_end = e.index('</div>', e.index('Harmonic')) + 6
        head = e[:h_end].replace(f'color:{META}', f'color:{s["meta"]}').replace("#ffffff14", s["chip"]).replace(f'stroke="{INK}"', f'stroke="{s["ink"]}"')
        card = (f'<div style="background:{s["card"]};color:{s["ink"]};border-radius:24px;padding:14px 16px;margin:0 12px">{head}'
                f'<div style="background:{SURF};color:{INK};border-radius:14px;padding:4px 10px 8px;margin-top:8px">{e[h_end:]}</div></div>')
    sb = f'<div class="sb" style="color:{s["ink"]}"><span>2:30</span><span>100%</span></div>'
    qs = '<div style="display:flex;gap:10px;padding:8px 20px 16px">' + "".join(f'<span style="flex:1;height:52px;border-radius:26px;background:{s["chip"]}"></span>' for _ in range(4)) + '</div>'
    return f'<div class="ph" style="background:{s["bg"]}">{sb}{qs}{card}{other("light")}</div>'

# --- States.
def state(vals, trend, age="3m", **kw):
    st = dict(vals=vals, trend=trend, age=age, r=reading(vals, trend, kw.get("old")), **kw)
    return st
GAP = USUAL[:10] + [None]*9 + USUAL[19:]
FEW = [None]*34 + [131, 128, 126]
NONE_EVER = [None]*N
usual = state(USUAL, "↗")
S = {
    "usual": usual,
    "low": state(LOWS, "↘", iob="0.62"),
    "high": state(HIGHS, "↗", iob="3.10"),
    "under": state(UNDER, "↓", iob="0.40"),
    "over": state(OVER, "↑", iob="4.85"),
    "old": state(USUAL, "↗", age="20m", old=20),
    "none": dict(vals=USUAL, trend="↗", age=None, old=40, none=True),
    "nopump": state(USUAL, "↗", nopump=True),
    "gap": state(GAP, "→"),
    "few": state(FEW, "↘", age="1m"),
    "never": dict(vals=NONE_EVER, trend="→", age=None, none=True),
}

shoot("nc1-usual", [("Dark shade, collapsed", phone("dark", "c", usual)), ("Dark shade, expanded", phone("dark", "e", usual)),
                    ("Light shade, collapsed", phone("light", "c", usual)), ("Light shade, expanded", phone("light", "e", usual))])
shoot("nc1-low-high", [("Low, dark", phone("dark", "e", S["low"])), ("Low, light", phone("light", "e", S["low"], above=True)),
                       ("High, dark", phone("dark", "e", S["high"])), ("High, light", phone("light", "e", S["high"], above=True))])
shoot("nc1-bounds", [("Under 40, dark", phone("dark", "e", S["under"])), ("Under 40, collapsed", phone("light", "c", S["under"])),
                     ("Over 400, dark", phone("dark", "e", S["over"])), ("Over 400, collapsed", phone("light", "c", S["over"]))])
shoot("nc1-old-none", [("Old reading (20 min)", phone("dark", "e", S["old"])), ("Old, collapsed", phone("light", "c", S["old"])),
                       ("No reading (40 min)", phone("dark", "e", S["none"])), ("No reading, collapsed", phone("light", "c", S["none"]))])
shoot("nc1-pump-gap", [("Pump not connected", phone("dark", "e", S["nopump"])), ("Pump not connected, collapsed", phone("light", "c", S["nopump"])),
                       ("A gap in the readings", phone("dark", "e", S["gap"])), ("Gap, light", phone("light", "e", S["gap"], above=True))])
shoot("nc1-few-never", [("Three readings so far", phone("dark", "e", S["few"])), ("Three readings, light", phone("light", "e", S["few"], above=True)),
                        ("No reading yet (warming up)", phone("dark", "e", S["never"])), ("No reading yet, collapsed", phone("light", "c", S["never"]))])
shoot("nc1-lock", [("Lock screen, expanded", lock(usual)), ("Lock screen, low", lock(S["low"]))])
shoot("nc1-fallback", [("If One UI ignores colorize: collapsed", fallback("c", S["high"])), ("If One UI ignores colorize: expanded", fallback("e", S["high"]))])
