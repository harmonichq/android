"""Glucose sources (#124): Glucose, Sensor and Pair sensor at 360x780 dp, reusing now.py's drawing.
Every value is made up. No key, sensor name, MAC or real code appears.
Usage: python3 glucose.py [html-dir]   Writes now/gs*.png; with html-dir, also each phone as its own
HTML file there (data-frame 360), for precheck.py."""
import os, subprocess, sys
HERE = os.path.dirname(os.path.abspath(__file__))
KEEP = sys.argv[1] if len(sys.argv) > 1 else None
sys.argv = [sys.argv[0], "-none-"]          # load now.py's drawing without redrawing its sheets
W = {"__file__": f"{HERE}/now.py"}; exec(open(W["__file__"]).read(), W)
P = type("P", (), W)
icon, BLUE, ONBLUE, INK, META, RULE, SURF, RAIL, AMBER = P.icon, P.BLUE, P.ONBLUE, P.INK, P.META, P.RULE, P.SURF, P.RAIL, "#d7a75c"
CSS, CHROME, OUT = W["CSS"], W["CHROME"], W["OUT"]
P.I["chev"] = '<path d="M9 6l6 6-6 6"/>'
CSS += f"""button{{border:0;font:inherit;color:inherit;width:100%;cursor:pointer}}
.btn{{height:56px;font-size:17px;flex:none}}.open{{height:48px;font-size:15px;font-weight:600;border-radius:14px;background:{RULE};color:{INK};width:auto;padding:0 16px;flex:none}}
.cr{{display:flex;align-items:center;justify-content:space-between;min-height:60px;padding:0 16px;font-size:17px;gap:12px}}.cr+.cr{{box-shadow:inset 0 1px 0 {RULE}}}.cr .v{{font-size:15px;color:{META};display:flex;align-items:center;gap:4px;text-align:right}}
.amb{{color:{AMBER};font-size:15px;font-weight:500;padding:4px 0 10px}}.grp{{font-size:15px;color:{META};padding:2px 0 8px}}
.n{{color:{BLUE};font-weight:600;width:14px;flex:none}}"""

def phone(title, body, screen):
    bar = f'<div class="sb"><span>2:30</span><span>100%</span></div><div class="bar" style="padding-left:4px;justify-content:flex-start;gap:4px"><div class="ib">{icon("back", 24, INK)}</div>{title}</div>'
    return f'<div class="ph" data-frame="360" data-screen="{screen}">{bar}<div class="main" style="overflow:hidden">{body}</div></div>'
def row(name, value="", color=None, go=False, lead=""):
    val = f'<span{" data-value" if any(c.isdigit() for c in value) else ""}>{value}</span>'
    style = f' style="color:{color}"' if color else ""
    chev = icon("chev", 18, META) if go else ""
    return f'<div class="cr"{" role=link" if go else ""}><div style="display:flex;gap:14px">{lead}<div>{name}</div></div><div class="v"{style}>{val}{chev}</div></div>'
card = lambda *rows, top=4: f'<div class="card" style="margin-top:{top}px">{"".join(rows)}</div>'
btn = lambda t, primary=False, top=12: f'<button class="btn {"p" if primary else "q"}" style="margin-top:{top}px"{" data-primary" if primary else ""}>{t}</button>'
amb = lambda t: f'<div class="amb">{t}</div>'

# The made-up states each direction draws.
TYPICAL = dict(cur="Pump", pump=("3 min ago", None), sensor=("18 min ago", None), share=("Not signed in", None))
HARD = dict(cur="Dexcom Share", pump=("Not connected", AMBER), sensor=("Sensor not found", AMBER), share=("2 min ago", None))

# A. Rows: every page is a card of rows, as Dexcom Share and Tandem Source are.
def a_glucose(s, sc):
    return phone("Glucose", card(row("Current source", s["cur"]), row("Pump", *s["pump"]), row("Sensor", *s["sensor"], go=True), row("Dexcom Share", *s["share"], go=True)), sc)
def a_sensor(sc):
    return phone("Sensor", amb("Not an xDrip G7 code") + card(row("Keys", "Not imported"), row("Sensor", "None"), top=0) + btn("Paste", True, 20), sc)

# B. Order: Current source alone, then the three sources numbered in the order the feed tries them.
def b_glucose(s, sc):
    n = lambda i: f'<span class="n">{i}</span>'
    return phone("Glucose", card(row("Current source", s["cur"]))
        + f'<div class="grp" style="padding-top:20px">Order</div>'
        + card(row("Pump", *s["pump"], lead=n(1)), row("Sensor", *s["sensor"], go=True, lead=n(2)), row("Dexcom Share", *s["share"], go=True, lead=n(3)), top=0), sc)
def b_sensor(sc):
    step = lambda i, name, value, action="": (f'<div class="cr" style="min-height:72px"><span style="display:flex;gap:14px;align-items:center"><span class="n">{i}</span><span>{name}<div style="font-size:14px;color:{META}">{value}</div></span></span>{action}</div>')
    return phone("Sensor", amb("Not an xDrip G7 code") + card(step(1, "Keys", "Not imported", '<button class="open">Paste</button>'), step(2, "Sensor", "None"), top=0)
        , sc)

# C. Lead: the page opens on its one answer, large, with the detail in a card under it.
def c_glucose(s, sc):
    lead = (f'<div style="padding:8px 0 18px"><div style="font-size:15px;color:{META}">Current source</div>'
            f'<div style="font-size:34px;font-weight:600;letter-spacing:-.01em;margin-top:2px">{s["cur"]}</div></div>')
    return phone("Glucose", lead + card(row("Pump", *s["pump"]), row("Sensor", *s["sensor"], go=True), row("Dexcom Share", *s["share"], go=True), top=0), sc)
def c_sensor(sc):
    lead = (f'<div style="padding:8px 0 18px"><div style="font-size:15px;color:{META}">Link</div>'
            f'<div style="font-size:34px;font-weight:600;letter-spacing:-.01em;margin-top:2px">Off</div></div>')
    return phone("Sensor", lead + amb("Not an xDrip G7 code") + card(row("Keys", "Not imported"), row("Sensor", "None"), top=0) + btn("Paste", True, 20), sc)

# Pair sensor, the same in every direction: Pair pump's parts with four boxes.
def boxes(code, active):
    b = "".join(f'<div style="flex:1;height:60px;border-radius:12px;background:{RAIL};border:2px solid {BLUE if i == active else RULE};display:grid;place-items:center;font-size:28px;font-weight:600">{code[i] if i < len(code) else ""}</div>' for i in range(4))
    return f'<div style="display:flex;gap:8px">{b}</div>'
DEXAPP = (f'<div class="grp">On your phone</div><div class="card"><div class="cr" style="min-height:76px"><span style="display:flex;gap:14px"><span class="n">1</span>'
          f'<span><span style="font-weight:500">Stop the Dexcom app</span><div style="font-size:14px;color:{META};margin-top:2px">Tap Force stop</div></span></span><button class="open">Open</button></div></div>')
KB = (lambda b: b[b.index('<div class="kb">'):-6])(P.bolus())
def pair(label, below, sc, amber=False, kb=True):
    lab = f'<div class="{"amb" if amber else "grp"}" style="padding:20px 0 8px">{label}</div>'
    body = DEXAPP + lab + below
    p = phone("Pair sensor", body, sc)
    return p[:-6] + (KB if kb else "") + "</div>" if kb else p
def looking(stage, mins):
    return (f'<div style="height:60px;display:flex;align-items:center;gap:12px"><span style="width:24px;height:24px;border-radius:12px;border:3px solid {RULE};border-top-color:{BLUE}"></span>'
            f'<span style="font-size:17px">{stage}</span><span style="font-size:15px;color:{META}" data-value>{mins} min</span></div>')

def shoot(name, items):
    w, h = len(items)*400+20, 864; p = f"{OUT}/{name}"
    open(p+".html", "w").write(f'<!doctype html><meta charset="utf-8"><style>{CSS}</style><div class="sheet">' + "".join(f'<div><div class="cap">{c}</div>{b}</div>' for c, b in items) + '</div>')
    subprocess.run([CHROME, "--headless=new", "--disable-gpu", "--hide-scrollbars", "--allow-file-access-from-files", "--force-device-scale-factor=2", f"--window-size={w},{h}", "--virtual-time-budget=3000", f"--screenshot={p}.png", f"file://{p}.html"], check=True, capture_output=True, timeout=60); os.remove(p+".html")
    if KEEP:
        os.makedirs(KEEP, exist_ok=True)
        for i, (c, b) in enumerate(items):
            open(f"{KEEP}/{name}-{i+1}-360.html", "w").write(f'<!doctype html><meta charset="utf-8"><style>{CSS}</style>{b}')

shoot("gs1-a-rows", [("A. Glucose", a_glucose(TYPICAL, "glucose")), ("A. Pump late, sensor lost", a_glucose(HARD, "glucose-hard")), ("A. Sensor, paste refused", a_sensor("sensor-nokeys"))])
shoot("gs1-b-order", [("B. Glucose", b_glucose(TYPICAL, "glucose")), ("B. Pump late, sensor lost", b_glucose(HARD, "glucose-hard")), ("B. Sensor, paste refused", b_sensor("sensor-nokeys"))])
shoot("gs1-c-lead", [("C. Glucose", c_glucose(TYPICAL, "glucose")), ("C. Pump late, sensor lost", c_glucose(HARD, "glucose-hard")), ("C. Sensor, paste refused", c_sensor("sensor-nokeys"))])
shoot("gs1-pair", [("Pair sensor", pair("Applicator code", boxes("41", 2), "pair")),
                   ("Looking", pair("Applicator code", looking("Looking for sensor", 2), "pair-looking", kb=False)),
                   ("Code refused", pair("Code didn't work", boxes("", 0), "pair-refused", amber=True))])
