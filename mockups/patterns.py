"""A pattern opened (#367): the draft pictures of docs/design/pattern-details.md, at 360 x 780 dp. Every value is made up.
Sizes, colors and icons are the app's own (harmonic-ui). Usage: python3 patterns.py <output folder> [picture ...]"""
import math, os, re, subprocess, sys, tempfile
OUT, WANT = os.path.abspath(sys.argv[1]), sys.argv[2:]
ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__))); UI = f"{ROOT}/harmonic-ui/src/main"
CHROME = "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome"
INK, BODY, META, RULE, CANVAS, SURF, RAIL, BLUE = "#f2ede2", "#cfc8bd", "#a49c90", "#3f3833", "#0f0d0b", "#221e1b", "#2b2622", "#7aa8e6"
OK, HIGH, LOW, MEAL, TARGET, PICKED, NAV, WORSE = "#9bd98f", "#efcf4c", "#ee6457", "#86bdbd", "#7ec476", "#33465f", "#2f4058", "#e07a70"

def paths(file):
    """The app's own icons, by name, out of its Kotlin."""
    text = open(f"{UI}/java/com/harmonichq/ui/{file}").read()
    return {m[1]: "".join(re.findall(r'"([^"]*)"', m[2])) for m in re.finditer(r'val (\w+) = (?:HarmonicIcons\.)?line\(((?:[^()"]|"[^"]*")*)\)', text)}
ICONS = paths("theme/HarmonicIcons.kt") | {f"day{k}": v for k, v in paths("day/DayIcons.kt").items()}
def icon(n, s=24, c=INK, w=1.7, fill=False, at=None):
    pos = f'x="{at[0]}" y="{at[1]}" ' if at else ""
    return f'<svg {pos}width="{s}" height="{s}" viewBox="0 0 24 24" fill="{c if fill else "none"}" stroke="{c}" stroke-width="{w}" stroke-linecap="round" stroke-linejoin="round"><path d="{ICONS[n]}"/></svg>'

FACES = "".join(f'@font-face{{font-family:Inter;font-weight:{w};src:url(file://{UI}/res/font/inter_{n}.ttf)}}' for w, n in ((400, "regular"), (500, "medium"), (600, "semibold"), (700, "bold")))
CSS = FACES + f"""*{{box-sizing:border-box;margin:0}}body{{background:{CANVAS};color:{INK};font:400 15px/20px Inter;font-feature-settings:"tnum";width:360px;height:780px;overflow:hidden;position:relative;margin:60px 70px}}html{{background:{CANVAS}}}
b{{font-weight:600}}i{{font-style:normal}}svg{{display:block;flex:none}}.g{{color:{META}}}.s{{font-size:13px;line-height:17px;color:{META}}}.l{{font-size:12px;line-height:16px;color:{META}}}
.bar{{height:56px;display:flex;align-items:center;font-size:22px;font-weight:600;padding:0 16px 0 20px}}.bar.bk{{padding:0 0 0 16px;gap:16px;white-space:nowrap}}.bar .r{{margin-left:auto}}
.main{{position:absolute;top:56px;left:0;right:0;bottom:80px;overflow:hidden}}.in{{padding:0 20px}}
.nav{{position:absolute;left:0;right:0;bottom:0;height:80px;background:{SURF};display:flex}}.nav div{{flex:1;display:flex;flex-direction:column;align-items:center;padding-top:10px;font-size:12px;font-weight:500;line-height:15px;color:{META};gap:4px}}
.nav span{{width:56px;height:30px;border-radius:15px;display:grid;place-items:center}}.nav .on{{color:{INK}}}.nav .on span{{background:{NAV}}}
.tabs{{height:40px;background:{SURF};border-radius:12px;padding:3px;display:flex;margin:4px 20px 0}}.tabs i{{flex:1;display:grid;place-items:center;border-radius:9px;font-size:14px;font-weight:500;color:{META}}}.tabs .on{{background:{RULE};color:{INK}}}
.card{{background:{SURF};border-radius:16px}}.row{{display:flex;align-items:center;border-bottom:1px solid {RULE}}}.row>.t{{flex:1;min-width:0}}
.pick{{background:{SURF};border-radius:12px;padding:3px}}.pick div{{height:48px;border-radius:9px;display:flex;align-items:center;padding:0 13px;font-weight:500;color:{META}}}.pick .on{{background:{RULE};color:{INK}}}.pick div>span{{margin-left:auto}}.pick b{{color:{INK}}}.pick .g{{font-weight:400}}
.key{{display:flex;align-items:center;gap:16px;font-size:13px;color:{BODY};height:24px}}.key i{{display:flex;align-items:center;gap:6px}}.key i:before{{content:"";width:14px;height:3px;border-radius:2px;background:var(--c)}}.peak{{display:flex;align-items:baseline;color:{META}}}.peak .r{{margin-left:auto}}.peak b{{font-size:20px;line-height:26px;color:{INK}}}"""

def smooth(p):
    d = f"M{p[0][0]:.1f} {p[0][1]:.1f}"
    for i in range(len(p)-1):
        a, b, c, e = p[max(i-1, 0)], p[i], p[i+1], p[min(i+2, len(p)-1)]
        d += f"C{b[0]+(c[0]-a[0])/6:.1f} {b[1]+(c[1]-a[1])/6:.1f} {c[0]-(e[0]-b[0])/6:.1f} {c[1]-(e[1]-b[1])/6:.1f} {c[0]:.1f} {c[1]:.1f}"
    return d
def text(x, y, t, anchor="middle", c=META, size=12, w=400): return f'<text x="{x:.1f}" y="{y:.1f}" text-anchor="{anchor}" font-size="{size}" font-weight="{w}" fill="{c}">{t}</text>'
def dotted(y, x1): return f'<path d="M0 {y:.1f}H{x1}" stroke="{TARGET}" stroke-opacity=".6" stroke-width="1.5" stroke-dasharray="0.01 6" stroke-linecap="round"/>'

def against(own, usual, color, anchor, window, width, h=150, top=262):
    """The shipped chart of a pattern against Typical. own and usual are minute -> (middle, half the band)."""
    x1, y0, y1 = width-28, 6, h-26; w0, w1 = window
    x = lambda m: 2+(x1-2)*(m-w0)/(w1-w0); y = lambda g: y1-(g-50)/(top-50)*(y1-y0)
    o = "".join(dotted(y(g), x1+4) + text(width, y(g)+4, g, "end") for g in (180, 70))
    for f, c in ((usual, META), (own, color)):
        if not f: continue
        at = [w0+(w1-w0)*i/24 for i in range(25)]; mid = [f(m) for m in at]
        up, dn = [(x(m), y(g+s)) for m, (g, s) in zip(at, mid)], [(x(m), y(g-s*.8)) for m, (g, s) in zip(at, mid)][::-1]
        o += f'<path d="{smooth(up)}L{smooth(dn)[1:]}Z" fill="{c}" opacity=".2"/><path d="{smooth([(x(m), y(g)) for m, (g, _) in zip(at, mid)])}" fill="none" stroke="{c}" stroke-width="3" stroke-linecap="round"/>'
    o += "".join(text(min(max(x(m), 0 if m else 14), width-9), h-6, f"{m//60}h" if m else anchor, "start" if not m and w0 == 0 else "middle") for m in range(0, w1+1, 60)).replace('x="14.0"', 'x="0"')
    return f'<svg width="{width}" height="{h}">{o}</svg>'
bump = lambda base, up, at, wide, end=0: lambda m: (base + up*math.exp(-((m-at)/wide)**2) + end*max(0, m)/240, 13 + .07*up*math.exp(-((m-at)/wide)**2) + 5)
MEALS = bump(124, 34, 122, 80, 2); LONE = lambda m: (204-86*(1-math.exp(-m/75)), 18)
PATTERN = bump(140, 86, 92, 70, 14); UNDER = bump(136, 96, 96, 72, 16); LATE = bump(158, 62, 66, 60, -6)
STACK = lambda m: (214-154/(1+math.exp(-(m-80)/20)) + 40/(1+math.exp(-(m-208)/14)), 14)

def nav(on): return '<div class="nav">' + "".join(f'<div class="{"on" if n == on else ""}"><span>{icon(n, 24, BLUE if n == on else META)}</span>{n}</div>' for n in ("Now", "Day", "Insights", "Overview", "Devices")) + "</div>"
def back(title): return f'<div class="bar bk"{" style=font-size:20px" if len(title) > 24 else ""}>{icon("Back")}{title}</div>'
NEXT = icon("Next", 16, META, 2)
def key(*names): return '<div class="key">' + "".join(f'<i style="--c:{c}">{n}</i>' for n, c in names) + "</div>"
def peak(name="", n="", count=""): return f'<div class="peak">{count}' + (f"""<span class="r">{name} <b>{n}</b></span>""" if name else "") + "</div>"
def pick(rows, on): return '<div class="pick">' + "".join(f'<div class="{"on" if i == on else ""}">{n}<span><b>{c}</b>{f"""<span class="g"> {of}</span>""" if of else ""}</span></div>' for i, (n, c, of) in enumerate(rows)) + "</div>"
def event(when, why, a, b, grams=0):
    """One event, 56 dp high, and 16 more for a second cause."""
    c = HIGH if b > 180 else LOW if b < 70 else INK
    return (f'<div class="row" style="height:{40+16*max(1, len(why))}px"><div class="t"><div>{when}{f"""<span class="g"> · {grams} g</span>""" if grams else ""}</div>{"".join(f"""<div class="l">{w}</div>""" for w in why)}</div>'
            f'<span class="s">{a} →</span><b style="color:{c};width:36px;text-align:right">{b}</b><span style="margin-left:10px">{NEXT}</span></div>')
def pattern(title, top, chart, keys, events): return back(title) + f'<div class="main in">{top}<div style="height:4px"></div>{chart}{keys}<div style="height:6px"></div>{"".join(event(*e) for e in events)}</div>' + nav("Insights")
def picked(rows, on, name, n): return pick(rows, on) + '<div style="height:10px"></div>' + peak(name, n)
def counted(n, of): return f'<span><b style="font-size:28px;line-height:34px">{n}</b> of {of}</span>'

U, L = "Carb undercount", "Late bolus"
E = [("May 25, 12:42 PM", [U], 128, 246, 52), ("May 24, 7:18 PM", [U], 131, 274, 64), ("May 24, 8:05 AM", [L], 164, 212, 30),
     ("May 22, 8:14 AM", [U, L], 142, 268, 38), ("May 21, 6:50 PM", [U], 118, 252, 71), ("May 20, 1:10 PM", [L], 158, 221, 45), ("May 19, 7:31 PM", [U, L], 166, 291, 58),
     ("May 18, 9:22 AM", [L], 172, 208, 26), ("May 17, 12:15 PM", [L], 160, 219, 40)]
HAM = [("All", 43, "of 137 meals"), (U, 31, ""), (L, 19, "")]
META_KEY = ("Typical", META)
def highs(on):
    own, name, top = ((PATTERN, "Pattern", 231), (UNDER, U, 238), (LATE, L, 218))[on]
    return pattern("Highs after meals", picked(HAM, on, "Peak", top), against(own, MEALS, HIGH, "Meal", (-30, 240), 320), key((name, HIGH), META_KEY), [e for e in E if on == 0 or (U, L)[on-1] in e[1]])
def corrections():
    s, a = "Correction stacking", "Correction on active insulin"
    return pattern("Lows after correcting highs", picked([("All", 7, "of 25 lows"), (s, 5, ""), (a, 3, "")], 0, "Nadir", 64), against(STACK, LONE, LOW, "Correction", (0, 240), 320), key(("Pattern", LOW), META_KEY),
                   [("May 23, 3:36 AM", [s], 224, 58), ("May 19, 11:48 PM", [a], 206, 66), ("May 14, 4:20 PM", [s, a], 238, 61), ("May 9, 2:05 AM", [s], 211, 54), ("May 4, 5:52 PM", [a], 197, 68), ("May 2, 1:27 AM", [s], 219, 63), ("Apr 28, 10:40 PM", [s], 202, 67)])
def few():
    return pattern("Lows after meals", peak(count=counted(2, "137 meals")), against(None, MEALS, LOW, "Meal", (-30, 240), 320), key(META_KEY), [("May 16, 7:02 PM", ["Meal over-delivery"], 132, 63, 60), ("May 6, 12:31 PM", ["Meal over-delivery"], 119, 74, 48)])
def missed():
    return pattern("Missed / unannounced meal", peak("Peak", 262, counted(4, "19 highs")), against(bump(126, 128, 118, 72, 16), MEALS, HIGH, "Meal", (-60, 300), 320, top=290), key(("Pattern", HIGH), META_KEY),
                   [("May 23, 3:20 PM", [], 124, 281), ("May 15, 9:45 PM", [], 131, 257), ("May 11, 4:05 PM", [], 118, 266), ("May 2, 8:30 PM", [], 127, 254)])

# --- Insights -------------------------------------------------------------------
def head(): return f'<div class="bar">Insights<span class="r">{icon("Settings", 24, META)}</span></div><div class="main"><div class="tabs"><i class="on">Patterns</i><i>Tuning</i></div>'
def row(title, count, label="", value="", change="", chev="dayDown"):
    side = f'<div style="text-align:right;margin-right:8px"><div class="s">{label}</div><div style="font-size:17px"><b>{value}</b> <span style="font-size:15px;font-weight:500;color:{WORSE}"><i style="font-size:9px">{change[0]}</i> {change[1:]}</span></div></div>' if label else ""
    return f'<div class="row" style="height:61px"><div class="t"><div style="font-size:17px;font-weight:500">{title}</div><div class="s" style="margin-top:2px">{count}</div></div>{side}{icon(chev, 18, META, 2)}</div>'
REST = [("Highs after treating lows", "8 of 25 lows", "Peak", 247, "▲83"), ("Lows after meals", "6 of 137 meals", "Nadir", 62, "▼68"), ("Lows after correcting highs", "7 of 25 lows", "Nadir", 64, "▼54")]
def insights():
    causes = "".join(f'<div style="display:flex;height:48px;align-items:center;border-top:1px solid {RULE}">{n}<b style="margin:0 10px 0 auto">{c}</b>{icon("Next", 18, META, 2)}</div>' for n, c in ((U, 31), (L, 19)))
    card = (f'<div class="card" style="margin-top:8px;padding:4px 16px 0"><div style="display:flex;align-items:center;height:44px;font-size:20px;font-weight:600">Highs after meals<span style="margin-left:auto">{icon("dayUp", 18, META, 2)}</span></div>'
            f'<div style="display:flex;align-items:baseline" class="g"><span><b style="font-size:28px;line-height:34px;color:{INK}">43</b> of 137 meals</span><span style="margin-left:auto">Peak <b style="font-size:20px;color:{INK}">231</b></span></div>'
            f'<div style="height:10px"></div>{against(PATTERN, MEALS, HIGH, "Meal", (-30, 240), 288)}{key(("Pattern", HIGH), META_KEY)}'
            f'<div style="height:8px"></div>{causes}</div>')
    return head() + f'<div class="in">{card}{"".join(row(*r) for r in REST)}</div></div>' + nav("Insights")
def rows_only(): return head() + f'<div class="in" style="padding-top:8px">{"".join(row(*r, chev="Next") for r in [("Highs after meals", "43 of 137 meals", "Peak", 231, "▲73")] + REST)}</div></div>' + nav("Insights")

# --- Day --------------------------------------------------------------------------
def glucose(h):
    """May 22, made up: 142 at the 8:14 AM meal, 268 at its highest."""
    g = 118 + 5*math.sin(h*1.3) + 31*math.exp(-((h-7.9)/1.1)**2)
    for at, up, rise, fall in ((8.23, 145, .95, 1.5), (12.6, 62, .9, 1.4), (18.9, 74, 1.0, 1.5)):
        if h > at: t = h-at; g += up*(t/rise)**2*math.exp(2-2*t/rise) if t < rise else up*math.exp(-((t-rise)/fall)**2)
    return g
def day_chart(sel):
    W, H = 320, 278; x1, y0, y1 = W-34, 8, H-118; base = y1+70; peak = max(glucose(i/12) for i in range(289)); hi = math.ceil((peak+10)/10)*10
    x = lambda h: x1*h/24; y = lambda g: y1-(g-50)/(hi-50)*(y1-y0)
    pts = [(x(i/12), y(glucose(i/12))) for i in range(289)]; line = smooth(pts); cut = (y(180)-y0)/(y1-y0)
    o = (f'<defs><linearGradient id="z" gradientUnits="userSpaceOnUse" x1="0" x2="0" y1="{y0}" y2="{y1}"><stop offset="{cut}" stop-color="{HIGH}"/><stop offset="{cut}" stop-color="{OK}"/></linearGradient>'
         f'<linearGradient id="f" x1="0" x2="0" y1="0" y2="1"><stop offset="0" stop-color="#7f9bbf" stop-opacity=".34"/><stop offset="1" stop-color="#7f9bbf" stop-opacity="0"/></linearGradient></defs>')
    o += "".join(f'<rect x="{x(a):.1f}" y="0" width="{x(b)-x(a):.1f}" height="{y1+92}" rx="8" fill="#fff" opacity=".035"/>' for a, b in ((0, 6.8), (23, 24))) + icon("dayMoon", 15, META, at=(6, 6))
    o += "".join(dotted(y(g), x1+6) + text(W, y(g)+4, g, "end") for g in (180, 70))
    o += f'<path d="{line}L{x1} {y1+4}L0 {y1+4}Z" fill="url(#f)"/>'
    s = x(sel); o += f'<path d="M{s:.1f} {y0}V{y1-12}" stroke="{INK}" stroke-opacity=".55"/>'
    o += f'<path d="{line}" fill="none" stroke="url(#z)" stroke-width="3" stroke-linecap="round" stroke-linejoin="round"/><circle cx="{s:.1f}" cy="{y(glucose(sel)):.1f}" r="5.5" fill="{CANVAS}" stroke="{INK}" stroke-width="2.5"/>'
    o += text(s-5, y0+18, "8:14 AM", "end", c=INK, w=500) + icon("dayPattern", 16, INK, 2.4, at=(round(s-8, 1), y1-10))
    o += "".join(icon("Drop", 16, MEAL, fill=True, at=(round(x(h)-8, 1), y1+8)) for h in (8.23, 12.6, 18.9))
    o += "".join(f'<rect x="{x(h)-1:.1f}" y="{y1+44-t}" width="2" height="{t}" rx=".5" fill="{c}"/>' for h, t, c in ((3.67, 6, META), (10.5, 11, INK), (20.4, 6, META)))
    for i in range(72):
        h = i/3; d = -5-3*math.sin(i*1.7) if h < 7 else 9+5*math.sin(i*1.1) if h < 11.5 else -6-3*math.sin(i) if h < 13 else 8+6*math.sin(i*.9)
        if abs(d) > .5: o += f'<rect x="{x(h):.1f}" y="{base-max(d, 0):.1f}" width="{x1/72-1:.1f}" height="{abs(d):.1f}" rx="1" fill="{META if d > 0 else "#6b6259"}"/>'
    o += f'<path d="M0 {base}H{x1}" stroke="{META}" stroke-dasharray="3 3"/>' + text(W, base+4, "Basal", "end")
    return f'<svg width="{W}" height="{H}">{o}' + "".join(text(x(h), H-8, t, "start" if h == 0 else "middle") for h, t in ((0, "12 AM"), (6, "6 AM"), (12, "12 PM"), (18, "6 PM"), (24, "12 AM"))) + "</svg>"
def insulin():
    parts = (("Set basal", "19.20", 19.2, "#6b6259"), ("Meal", "18.90", 18.9, MEAL), ("Correction", "1.60", 1.6, "#d9d2c6"), ("Control-IQ", "6.30", 6.3, f"repeating-linear-gradient(135deg,{RULE} 0 2px,#d9d2c6 2px 3.5px)"))
    bars = "".join(f'<i style="flex:{v};border-radius:3px;background:{c}"></i>' for _, _, v, c in parts)
    keys = "".join(f'<div><div class="l" style="display:flex;align-items:center;gap:5px"><i style="width:8px;height:8px;border-radius:2px;background:{c}"></i>{n}</div><b style="font-size:17px;line-height:22px">{t}</b></div>' for n, t, _, c in parts)
    return f'<div class="card" style="margin-top:12px;padding:12px 16px"><div style="display:flex;align-items:baseline"><span class="g">Insulin</span><b style="margin-left:auto;font-size:22px;line-height:26px">46.00 <span style="font-size:15px;font-weight:400" class="g">U</span></b></div><div style="display:flex;gap:2px;height:12px;margin:9px 0 11px">{bars}</div><div style="display:flex;justify-content:space-between">{keys}</div></div>'
def logged(t, ic, name, under=(), grams="", units="", on=False):
    look = f"background:{PICKED};border-radius:12px;margin:0 -10px;padding:0 10px;border-color:transparent" if on else ""
    return (f'<div class="row" style="height:{33+16*max(1, len(under))}px;{look}"><span style="width:80px" class="{"" if on else "g"}">{t}</span>{ic}<div class="t" style="padding-left:10px"><div>{name}</div>{"".join(f"""<div class="l" style="color:{BODY if on else META}">{u}</div>""" for u in under)}</div>'
            f'<span style="margin-right:16px;color:{BODY if on else META}">{grams}</span><b>{units} <span style="font-weight:400;color:{BODY if on else META}">U</span></b></div>')
def day():
    d = lambda c, f=False: icon("Drop", 18, c, fill=f)
    title = f'<div class="bar bk">{icon("Back")}<span style="display:flex;align-items:center;gap:6px">Thu, May 22{icon("dayDown", 20, BLUE, 2.2)}</span></div>'
    list_ = (logged("3:40 AM", d(META), "Control-IQ", units="0.24") + logged("8:14 AM", d(MEAL, True), "Meal", (U, L), "38 g", "4.10", True) + logged("10:30 AM", d(INK), "Correction", units="1.60")
             + logged("12:36 PM", d(MEAL, True), "Meal", grams="62 g", units="6.70"))
    return title + f'<div class="main in"><div style="position:relative;margin-top:4px">{day_chart(8.23)}<span style="position:absolute;right:1px;top:-1px">{icon("dayGrow", 18, META, 2)}</span></div>{insulin()}<div style="height:8px"></div>{list_}</div>' + nav("Insights")

PICTURES = {"1-insights": insights, "2-pattern": lambda: highs(0), "3-one-cause": lambda: highs(2), "4-day": day, "5-corrections": corrections, "6-few": few, "7-missed-meal": missed, "b1-insights-rows": rows_only}
os.makedirs(OUT, exist_ok=True)
for name, draw in PICTURES.items():
    if WANT and name not in WANT: continue
    with tempfile.NamedTemporaryFile("w", suffix=".html", delete=False) as f: f.write(f'<!doctype html><meta charset="utf-8"><style>{CSS}</style>{draw()}')
    # Chrome's window is never under 500 wide, so the phone is cut out of the middle of a wider one.
    subprocess.run([CHROME, "--headless=new", "--disable-gpu", "--hide-scrollbars", "--allow-file-access-from-files", "--force-device-scale-factor=3", "--window-size=500,900", f"--screenshot={OUT}/{name}.png", f"file://{f.name}"], check=True, capture_output=True)
    subprocess.run(["sips", "-c", "2340", "1080", f"{OUT}/{name}.png"], check=True, capture_output=True); os.unlink(f.name); print(name)
