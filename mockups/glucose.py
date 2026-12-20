"""Glucose sources (#124), direction A (rows), every screen and state at 360x780 dp, reusing now.py's drawing.
Every value is made up. No key, sensor name, MAC or real applicator code appears; the typed digits are made up.
Usage: python3 glucose.py [html-dir]   Writes now/gs2-*.png; with html-dir, also each phone as its own
HTML file there (data-frame 360), for precheck.py. The direction round (gs1-*) was drawn by this file at a055c7fb."""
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
.btn{{height:56px;font-size:17px}}.main .btn{{flex:none}}.open{{height:48px;font-size:15px;font-weight:600;border-radius:14px;background:{RULE};color:{INK};width:auto;padding:0 16px;flex:none}}
.tb{{background:none;color:{BLUE}}}.pri{{background:{BLUE};color:{ONBLUE}}}.sec{{background:{RAIL}}}
.cr{{display:flex;align-items:center;justify-content:space-between;min-height:60px;padding:0 16px;font-size:17px;gap:12px}}.cr+.cr{{box-shadow:inset 0 1px 0 {RULE}}}.cr .v{{font-size:15px;color:{META};display:flex;align-items:center;gap:4px;text-align:right}}
.amb{{color:{AMBER};font-size:15px;font-weight:500;padding:4px 0 10px}}.grp{{font-size:15px;color:{META};padding:2px 0 8px}}
.n{{color:{BLUE};font-weight:600;width:14px;flex:none}}
.pad{{background:#1a1715;padding:8px 8px 22px;display:grid;grid-template-columns:repeat(3,1fr);gap:6px;margin-top:auto}}.pad span{{height:50px;border-radius:8px;background:#332e2a;display:grid;place-items:center;font-size:24px}}.pad .d{{background:none}}
.fld{{height:56px;border-radius:12px;background:{RAIL};border:1px solid {RULE};display:flex;align-items:center;padding:0 16px;font-size:17px}}"""

def phone(title, body, screen, under=""):
    bar = f'<div class="sb"><span>2:30</span><span>100%</span></div><div class="bar" style="padding-left:4px;justify-content:flex-start;gap:4px"><div class="ib">{icon("back", 24, INK)}</div>{title}</div>'
    return f'<div class="ph" data-frame="360" data-screen="{screen}">{bar}<div class="main" style="overflow:hidden;flex:none">{body}</div>{under}</div>'
def row(name, value="", color=None, go=False, served=False):
    val = f'<span{" data-value" if served or any(c.isdigit() for c in value) else ""}>{value}</span>'
    style = f' style="color:{color}"' if color else ""
    chev = icon("chev", 18, META) if go else ""
    return f'<div class="cr"{" role=link" if go else ""}><div>{name}</div><div class="v"{style}>{val}{chev}</div></div>'
card = lambda *rows, top=4: f'<div class="card" style="margin-top:{top}px">{"".join(rows)}</div>'
btn = lambda t, primary=False, top=12: f'<button class="btn {"pri" if primary else "sec"}" style="margin-top:{top}px"{" data-primary" if primary else ""}>{t}</button>'
amb = lambda t: f'<div class="amb">{t}</div>'
A = AMBER

# Settings and Now: the way in.
def settings(glucose, color, sc):
    return phone("Settings", card(row("Glucose", glucose, color, go=True), row("Watch", "Connected", go=True), row("Tandem Source", "Synced 2:05 PM", go=True),
                                  row("Suggested boluses", "On", go=True), row("Pre-bolus target", "80 mg/dL", go=True))
                 + card(row("Glossary", go=True), row("Send a problem report", go=True), top=12), sc)
def now_reading(state, sc, n=None):
    n = n or P.now("dock")
    over = {"default": "", "pressed": "background:#ffffff14;", "focused": f"outline:2px solid {BLUE};outline-offset:-2px;"}[state]
    tint = f'<div style="position:absolute;left:12px;top:92px;width:220px;height:110px;border-radius:16px;{over}"></div>' if over else ""
    return n.replace('<div class="ph">', f'<div class="ph" data-frame="360" data-screen="{sc}" style="position:relative">', 1)[:-6] + tint + "</div>"

# Glucose: the sources, then Pair sensor and, with a sensor paired, Forget sensor.
def glucose(cur, pump, sensor, share, sc):
    c = (cur, A) if cur == "No reading" else (cur, None)
    paired, keys = sensor[0] not in ("Off", "No keys"), sensor[0] != "No keys"
    body = card(row("Current source", *c), row("Pump", *pump, go=True), row("Sensor", *sensor), row("Dexcom Share", *share, go=True)) + (btn("Pair sensor", True, 20) if keys else "")
    return phone("Glucose", body + (btn("Forget sensor") if paired else ""), sc)
def dialog(sc):
    behind = glucose("Pump", ("3 min ago",), ("18 min ago",), ("Not signed in",), sc)
    d = (f'<div style="position:absolute;inset:0;background:#000a"></div><div role="dialog" style="position:absolute;left:24px;right:24px;top:300px;background:{RAIL};border-radius:28px;padding:24px 16px 12px 24px">'
         f'<div style="font-size:22px;font-weight:600">Forget sensor</div><div style="display:flex;justify-content:flex-end;gap:8px;margin-top:20px">'
         f'<button class="open tb">Cancel</button><button class="open tb">Forget</button></div></div>')
    return behind.replace('<div class="ph"', '<div class="ph" style="position:relative"', 1)[:-6] + d + "</div>"

# Pair sensor: Pair pump's parts with four boxes and a digits-only keypad.
def boxes(code, active):
    b = "".join(f'<div style="flex:1;height:60px;border-radius:12px;background:{RAIL};border:2px solid {BLUE if i == active else RULE};display:grid;place-items:center;font-size:28px;font-weight:600">{code[i] if i < len(code) else ""}</div>' for i in range(4))
    return f'<div style="display:flex;gap:8px">{b}</div>'
DEXAPP = (f'<div class="grp">On your phone</div><div class="card"><div class="cr" style="min-height:76px"><div style="display:flex;gap:14px">'
          f'<div><div style="font-weight:500">Stop the Dexcom app</div><div style="font-size:14px;color:{META};margin-top:2px">Tap Force stop</div></div></div><button class="open">Open</button></div></div>')
PAD = '<div class="pad">' + "".join(f'<span>{k}</span>' for k in "123456789") + f'<span class="d"></span><span>0</span><span class="d">{icon("del", 26, META)}</span></div>'
def progress(stage, mins):
    return (f'<div style="height:60px;display:flex;align-items:center;gap:12px"><span style="width:24px;height:24px;border-radius:12px;border:3px solid {RULE};border-top-color:{BLUE};flex:none"></span>'
            f'<div style="font-size:17px">{stage}</div><div style="font-size:15px;color:{META}" data-value>{mins} min</div></div>')
def pair(sc, label="Applicator code", amber=False, typed="", stage=None, action=None, dexapp=True):
    lab = f'<div class="{"amb" if amber else "grp"}" style="padding:{20 if dexapp else 2}px 0 8px">{label}</div>'
    mid = progress(*stage) if stage else boxes(typed, len(typed) if len(typed) < 4 else -1) + (btn(action, True, 12) if action else "")
    return phone("Pair sensor", (DEXAPP if dexapp else "") + lab + mid, sc, under="" if stage else PAD)

# Dexcom Share: the Dexcom page renamed, unchanged otherwise.
def share_in(sc):
    return phone("Dexcom Share", card(row("Account", "pat.example", served=True), row("Last reading", "3 min ago")) + btn("Sign out", False, 20), sc)
def share_out(sc):
    f = lambda label, val: f'<div class="grp" style="padding-top:14px">{label}</div><div class="fld"><span data-value>{val}</span></div>'
    return phone("Dexcom Share", f("Username", "pat.example") + f("Password", "••••••••••") + btn("Sign in", True, 20), sc)

def shoot(name, items):
    w, h = len(items)*400+20, 864; p = f"{OUT}/{name}"
    open(p+".html", "w").write(f'<!doctype html><meta charset="utf-8"><style>{CSS}</style><div class="sheet">' + "".join(f'<div><div class="cap">{c}</div>{b}</div>' for c, b in items) + '</div>')
    subprocess.run([CHROME, "--headless=new", "--disable-gpu", "--hide-scrollbars", "--allow-file-access-from-files", "--force-device-scale-factor=2", f"--window-size={w},{h}", "--virtual-time-budget=3000", f"--screenshot={p}.png", f"file://{p}.html"], check=True, capture_output=True, timeout=60); os.remove(p+".html")
    if KEEP:
        os.makedirs(KEEP, exist_ok=True)
        for i, (c, b) in enumerate(items):
            open(f"{KEEP}/{name}-{i+1}-360.html", "w").write(f'<!doctype html><meta charset="utf-8"><style>{CSS}</style>{b}')

C = "4172"   # a made-up applicator code
shoot("gs2-way-in", [("Settings", settings("Pump", None, "settings")), ("Settings, no reading", settings("No reading", A, "settings-noreading")),
                     ("Now, no reading: opens Glucose too", now_reading("default", "now-noreading", P.amber()))])
shoot("gs2-now", [("Now's reading, default", now_reading("default", "now")), ("Pressed", now_reading("pressed", "now-pressed")),
                  ("Focused", now_reading("focused", "now-focused"))])
U, NS = ("3 min ago",), ("Not signed in",)
shoot("gs2-glucose-1", [("Usual", glucose("Pump", U, ("18 min ago",), NS, "glucose")),
                        ("First run, no sensor paired", glucose("Pump", U, ("Off",), NS, "glucose-first")),
                        ("Pump late, sensor feeding", glucose("Sensor", ("12 min ago",), ("2 min ago",), NS, "glucose-sensor")),
                        ("Pump late, Share feeding, no sensor", glucose("Dexcom Share", ("Not connected", A), ("Off",), ("1 min ago",), "glucose-share"))])
shoot("gs2-glucose-2", [("No reading", glucose("No reading", ("Not connected", A), ("Sensor not found", A), NS, "glucose-none")),
                        ("Warming up", glucose("Pump", U, ("Warming up",), NS, "glucose-warming")),
                        ("Sensor ended", glucose("Pump", U, ("Sensor ended", A), NS, "glucose-ended")),
                        ("Paired, no reading yet", glucose("Pump", U, ("None yet",), NS, "glucose-noneyet"))])
shoot("gs2-glucose-3", [("Paired sensor refuses sign-on", glucose("Pump", U, ("Couldn't connect", A), NS, "glucose-couldnt")),
                        ("Bluetooth off", glucose("Pump", U, ("Bluetooth off", A), NS, "glucose-btoff")),
                        ("Bluetooth not allowed", glucose("Pump", U, ("Bluetooth not allowed", A), NS, "glucose-btperm")),
                        ("Forget sensor", dialog("dialog-forget"))])
shoot("gs2-glucose-4", [("Build without the G7 keys", glucose("Pump", U, ("No keys",), NS, "glucose-nokeys")),
                        ("Dexcom Share refused", glucose("Pump", U, ("Off",), ("Wrong password", A), "glucose-sharewrong"))])
shoot("gs2-pair-1", [("Entry, Dexcom app installed", pair("pair", typed="41")), ("Entry, no Dexcom app", pair("pair-noapp", dexapp=False)),
                     ("Looking for sensor", pair("pair-looking", stage=("Looking for sensor", 2))), ("Waiting for approval", pair("pair-approval", stage=("Waiting for approval", 4)))])
shoot("gs2-pair-2", [("Checking code", pair("pair-checking", stage=("Checking code", 4))), ("Code didn't work", pair("pair-code", "Code didn't work", True, C, action="Try again")),
                     ("Sensor not found", pair("pair-notfound", "Sensor not found", True, C, action="Try again")), ("Couldn't pair", pair("pair-couldnt", "Couldn't pair", True, C, action="Try again"))])
shoot("gs2-pair-3", [("Bluetooth off", pair("pair-btoff", "Bluetooth off", True, C, action="Turn on")),
                     ("Bluetooth not allowed", pair("pair-btperm", "Bluetooth not allowed", True, C, action="Open settings"))])
shoot("gs2-share", [("Dexcom Share, signed in", share_in("share-in")), ("Dexcom Share, signed out", share_out("share-out"))])
