"""Devices tab (#139), a structure-step draft at 360x780 dp: the Pump tab becomes Devices, holding the pump and the sensor.
Reuses glucose.py's helpers (and through it now.py's drawing) without redrawing either file's sheets.
Every value is made up. No key, sensor name, MAC or real applicator code appears.
Usage: python3 devices.py   Writes now/dv1-*.png."""
import os, subprocess, sys
HERE = os.path.dirname(os.path.abspath(__file__))
G = {"__file__": f"{HERE}/glucose.py"}
src = open(G["__file__"]).read()
sys.argv = [sys.argv[0]]
exec(src[:src.index('\nC = "4172"')], G)          # glucose.py's helpers only, not its sheets
P, icon, row, card, btn, phone, glucose_page, settings_old, pair = G["P"], G["icon"], G["row"], G["card"], G["btn"], G["phone"], G["glucose"], G["settings"], G["pair"]
BLUE, INK, META, RULE, SURF, A, CSS, CHROME, OUT = G["BLUE"], G["INK"], G["META"], G["RULE"], G["SURF"], G["A"], G["CSS"], G["CHROME"], G["OUT"]
I = P.I
# The Devices icon: the pump's outline, smaller, with the sensor's disc beside it.
I["devices"] = '<rect x="2" y="7" width="13" height="10" rx="2"/><path d="M5.5 10.5h4v3h-4z"/><circle cx="19" cy="12" r="3"/><circle cx="19" cy="12" r=".6" fill="currentColor"/>'
TABS = (("now", "Now"), ("day", "Day"), ("insights", "Insights"), ("overview", "Overview"), ("devices", "Devices"))
CNT = P.CNT
def nav(on, badge=False):
    cell = lambda n, t: (f'<div class="{"on" if n == on else ""}"><span style="position:relative">{icon(n)}'
                         f'{P.BADGE if badge and n == "devices" else ""}{CNT if n == "day" else ""}</span>{t}</div>')
    return '<div class="nav">' + "".join(cell(n, t) for n, t in TABS) + '</div>'
def tab(title, body, on, badge=False, sc=""):
    return f'<div class="ph" data-frame="360" data-screen="{sc}">{P.BAR(title)}<div class="main" style="overflow:hidden">{body}</div>{nav(on, badge)}</div>'

# The pump's details, as the Pump tab ships them (m1, pump_notConnected), less its "Not connected" card and Connection row.
def meter(ic, n, v, u, pc, c, live):
    col = c if live else META; fill = (c if c != INK else BLUE) if live else "#4a433d"
    return (f'<div style="flex:1;background:{SURF};border-radius:16px;padding:14px 16px 16px"><div style="display:flex;align-items:center;gap:6px;font-size:13px;color:{META}">{icon(ic, 18, META)}{n}</div>'
            f'<div style="font-size:34px;font-weight:600;line-height:40px;margin-top:6px;color:{col}" data-value>{v}<span style="font-size:17px;font-weight:400;color:{META}"> {u}</span></div>'
            f'<div style="height:6px;border-radius:3px;background:{RULE};margin-top:10px"><div style="width:{pc}%;height:6px;border-radius:3px;background:{fill}"></div></div></div>')
def info(n, v, live, last=False):
    return f'<div style="display:flex;align-items:center;height:50px;font-size:17px;color:{INK if live else META};{"" if last else f"border-bottom:1px solid {RULE}"}"><span style="flex:1">{n}</span><span style="color:{META};font-size:15px" data-value>{v}</span></div>'
def seg(t, b, c, f, live, last=False):
    ink = INK if live else META
    return f'<div style="display:flex;align-items:center;height:38px;font-size:15px;{"" if last else f"border-bottom:1px solid {RULE}"}"><span style="width:84px;color:{META}">{t}</span><span style="flex:1;font-weight:600;color:{ink}">{b}</span><span style="flex:1;color:{ink}">{c}</span><span style="width:64px;text-align:right;color:{ink}">{f}</span></div>'
def details(live=True, low=False, sensor_row=True):
    hd = lambda n, u, al="left": f'<span style="flex:1;text-align:{al}">{n}<br>{u}</span>'
    return (f'<div style="display:flex;gap:12px;margin-top:12px;flex:none">{meter("vial", "Insulin left", "18" if low else "142", "U", 6 if low else 47, A if low else INK, live)}{meter("batt", "Battery", "78", "%", 78, INK, live)}</div>'
            f'<div style="background:{SURF};border-radius:16px;padding:0 16px;margin-top:12px;flex:none">{info("Control-IQ", "On", live)}{info("Site and cartridge", "2 days ago", live, not sensor_row)}{info("Sensor", "6 days left", live, True) if sensor_row else ""}</div>'
            f'<div style="background:{SURF};border-radius:16px;padding:14px 16px 4px;margin-top:12px;flex:none"><div style="display:flex;align-items:baseline"><span style="font-size:17px;font-weight:500;flex:1;color:{INK if live else META}">Weekday</span><span style="font-size:13px;color:{META}">Active profile</span></div>'
            f'<div style="display:flex;font-size:12px;color:{META};margin-top:10px;line-height:15px"><span style="width:84px"></span>{hd("Basal", "U/h")}{hd("Carb ratio", "g/U")}<span style="width:64px;text-align:right">Correction<br>mg/dL/U</span></div>'
            f'{seg("12 AM", "0.80", "10", "34", live)}{seg("4 AM", "1.80", "8", "30", live)}{seg("7:30 AM", "0.95", "10", "34", live, True)}</div>')
ALERT = (f'<div style="display:flex;align-items:center;gap:12px;background:{SURF};border-radius:16px;height:60px;padding:0 16px;margin-top:4px;flex:none;font-size:17px;font-weight:500;color:{A}">'
         f'{icon("warn", 24, A, 2)}<span style="flex:1">Low insulin</span><span style="font-size:13px;color:{META};font-weight:400">2:10 PM</span></div>')

# Devices: the pump's alerts, then one card of the two devices under Current source, then the pump's details.
def devices(cur=("Pump",), pump=("Connected",), sensor=("18 min ago",), alert=False, paired=True, low=False, sc="devices", sensor_go=True):
    c = (cur[0], A) if cur[0] == "No reading" else cur
    top = card(row("Current source", *c), row("Pump", *pump, go=True), row("Sensor", *sensor, go=sensor_go), top=12 if alert else 4)
    live = pump[0] == "Connected"
    asof = "" if live or not paired else f'<div style="font-size:15px;color:{META};padding:20px 0 0" data-value>As of 2:10 PM</div>'
    body = (ALERT if alert else "") + top + asof + (details(live, low) if paired else "")
    return tab("Devices", body, "devices", badge=alert or not live, sc=sc)
def scrolled(sc):
    """The same page scrolled to its end: the profile's last row and the bottom margin."""
    body = f'<div style="margin-top:-190px">{card(row("Current source", "Pump"), row("Pump", "Connected", go=True), row("Sensor", "18 min ago", go=True))}{details()}</div>'
    return tab("Devices", body, "devices", sc=sc)

# Sensor: today's Glucose page less Current source, Pump and Dexcom Share. Opened from Devices' Sensor row.
def sensor_page(value, sc, color=None, under=""):
    paired = value[0] != "Off"
    body = card(row("Sensor", *value)) + btn("Pair sensor", True, 20) + (btn("Forget sensor") if paired else "")
    return phone("Sensor", body, sc, under) .replace('<div class="ph"', '<div class="ph" style="position:relative"', 1)
# No tab bar on the Sensor page, as on its sibling Before you pair (the shell shows the bar only on a tab and Insights' pages).

# Settings afterwards: Dexcom Share takes Glucose's first place, reading as Glucose's Dexcom Share row did.
def settings(share=("3 min ago",), sc="settings"):
    return phone("Settings", card(row("Dexcom Share", *share, go=True), row("Watch", "Connected", go=True), row("Tandem Source", "Synced 2:05 PM", go=True),
                                  row("Suggested boluses", "On", go=True), row("Pre-bolus target", "80 mg/dL", go=True))
                 + card(row("Glossary", go=True), row("Send a problem report", go=True), top=12), sc)

def tap(ph, x, y):
    """A finger mark where the next tap lands, for the path frames."""
    return ph[:-6] + f'<div style="position:absolute;left:{x-22}px;top:{y-22}px;width:44px;height:44px;border-radius:22px;background:#f2ede266;border:2px solid #f2ede2"></div></div>'
def now_with_tab():
    return P.now("dock").replace(P.NAV("now"), nav("now"))

def shoot(name, items, rows=1):
    per = (len(items) + rows - 1) // rows
    w, h = per*400+20, 864*rows; p = f"{OUT}/{name}"
    lines = [items[i:i+per] for i in range(0, len(items), per)]
    sheet = "".join('<div class="sheet">' + "".join(f'<div><div class="cap">{c}</div>{b}</div>' for c, b in ln) + '</div>' for ln in lines)
    open(p+".html", "w").write(f'<!doctype html><meta charset="utf-8"><style>{CSS}.ph{{position:relative}}</style>{sheet}')
    subprocess.run([CHROME, "--headless=new", "--disable-gpu", "--hide-scrollbars", "--allow-file-access-from-files", "--force-device-scale-factor=2", f"--window-size={w},{h}", "--virtual-time-budget=3000", f"--screenshot={p}.png", f"file://{p}.html"], check=True, capture_output=True, timeout=60); os.remove(p+".html")

NC = ("Not connected", A)
shoot("dv1-devices", [("Devices", devices()), ("Scrolled to the end", scrolled("devices-end")), ("With a pump alert", devices(alert=True, low=True, sc="devices-alert"))])
shoot("dv1-first-run", [("First run: neither paired", devices(("No reading",), NC, ("Off",), paired=False, sc="first-neither")),
                        ("Pump paired, no sensor", devices(sensor=("Off",), sc="first-pump")),
                        ("Build without the G7 keys", devices(sensor=("No keys",), sc="nokeys", sensor_go=False))])
shoot("dv1-states", [("Sensor paired, pump not connected", devices(("Sensor",), NC, ("2 min ago",), sc="pump-off")),
                     ("Sensor ended", devices(sensor=("Sensor ended", A), sc="sensor-ended")),
                     ("Couldn't connect, Share feeding", devices(("Dexcom Share",), NC, ("Couldn't connect", A), sc="sensor-couldnt"))])
shoot("dv1-sensor", [("Sensor, from Devices' Sensor row", sensor_page(("18 min ago",), "sensor")),
                     ("No sensor paired", sensor_page(("Off",), "sensor-off")),
                     ("A stopped link", sensor_page(("Sensor not found", A), "sensor-notfound"))])
shoot("dv1-settings", [("Settings afterwards", settings()), ("Dexcom Share refused", settings(("Wrong password", A), "settings-share-bad")),
                       ("Settings today, for comparison", settings_old("Pump", None, "settings-today"))])
U, NS = ("3 min ago",), ("Not signed in",)
shoot("dv1-path", [("Today 1: Now, tap the gear", tap(now_with_tab().replace(nav("now"), P.NAV("now")), 316, 60)),
                   ("Today 2: Settings, tap Glucose", tap(settings_old("Pump", None, "p-settings"), 180, 122)),
                   ("Today 3: Glucose, tap Pair sensor", tap(glucose_page("Pump", U, ("Off",), NS, "p-glucose"), 180, 380)),
                   ("Today 4: Pair sensor", pair("p-pair", dexapp=False)),
                   ("New 1: Now, tap Devices", tap(now_with_tab(), 324, 734)),
                   ("New 2: Devices, tap Sensor", tap(devices(sensor=("Off",), sc="n-devices"), 180, 242)),
                   ("New 3: Sensor, tap Pair sensor", tap(sensor_page(("Off",), "n-sensor"), 180, 200)),
                   ("New 4: Pair sensor", pair("n-pair", dexapp=False))], rows=2)


# Round two (#139, after "needs a better CGM/pump split"): two titled sections, every row belongs to one device.
# Current source sits alone above both; each section starts with its Connection row, which opens that device's pairing.
title = lambda t, top=20: f'<div class="grp" style="padding:{top}px 0 8px">{t}</div>'
def forget():
    return f'<div class="cr" role="button"><div style="color:{BLUE};font-weight:600">Forget sensor</div></div>'
def sensor_section(conn=("18 min ago",), session="6 days left", keys=True, top=20, live=True):
    paired = conn[0] not in ("Off", "No keys")
    sname = "Session" if live else f'<span style="color:{META}">Session</span>'   # grey with the pump's other last-known values (#139 build ruling)
    rows = [row("Connection", *conn, go=keys)] + ([row(sname, session)] if session else []) + ([forget()] if paired and keys else [])
    return title("Sensor", top) + card(*rows, top=0)
def pump_section(conn=("Connected",), alert=False, paired=True, low=False, top=20):
    live = conn[0] == "Connected"
    asof = "" if live or not paired else f'<div style="font-size:15px;color:{META};padding:20px 0 0" data-value>As of 2:10 PM</div>'
    al = ALERT.replace("margin-top:4px", "margin-top:12px") if alert else ""
    return title("Pump", top) + card(row("Connection", *conn, go=True), top=0) + al + asof + (details(live, low, sensor_row=False) if paired else "")
def source(cur):
    c = (cur, A) if cur == "No reading" else (cur,)
    return card(row("Current source", *c))
def devices2(order, cur="Pump", pconn=("Connected",), sconn=("18 min ago",), session="6 days left", paired=True, alert=False, end=False, sc=""):
    sens = lambda top: sensor_section(sconn, session, top=top, live=pconn[0] == "Connected")
    pmp = lambda top: pump_section(pconn, alert, paired, top=top)
    body = source(cur) + (pmp(20) + sens(20) if order == "pump" else sens(20) + pmp(20))
    if end:
        body = f'<div style="display:flex;flex-direction:column;justify-content:flex-end;height:100%;padding-bottom:20px">{body}</div>'
    return tab("Devices", body, "devices", badge=alert or pconn[0] != "Connected", sc=sc)
for order in ("pump", "sensor"):
    shoot(f"dv2-{order}-first", [
        ("Usual", devices2(order, sc=f"{order}-usual")),
        ("Scrolled to the end", devices2(order, end=True, sc=f"{order}-end")),
        ("Pump not connected, sensor paired", devices2(order, "Sensor", ("Not connected", A), ("2 min ago",), sc=f"{order}-pumpoff")),
        ("First run: neither paired", devices2(order, "No reading", ("Not connected", A), ("Off",), None, paired=False, sc=f"{order}-first"))])

# The locked order, sensor first (Connor, "Sensor first, locked"): the states the build is checked against.
def sensor_section_nokeys():
    return title("Sensor") + card(row("Connection", "No keys"), row("Session", "6 days left"), top=0)
def forget_dialog(sc):
    behind = devices2("sensor", sc=sc)
    d = (f'<div style="position:absolute;inset:0;background:#000a"></div><div role="dialog" style="position:absolute;left:24px;right:24px;top:300px;background:{G["RAIL"]};border-radius:28px;padding:24px 16px 12px 24px">'
         f'<div style="font-size:22px;font-weight:600">Forget sensor</div><div style="display:flex;justify-content:flex-end;gap:8px;margin-top:20px">'
         f'<button class="open tb">Cancel</button><button class="open tb">Forget</button></div></div>')
    return behind[:-6] + d + "</div>"
def nokeys(sc):
    body = source("Pump") + sensor_section_nokeys() + pump_section()
    return tab("Devices", body, "devices", sc=sc)
shoot("dv2-states", [("A pump alert", devices2("sensor", alert=True, sc="alert")),
                     ("Sensor ended", devices2("sensor", sconn=("Sensor ended", A), session="Ended", sc="ended")),
                     ("Couldn't connect, Share feeding", devices2("sensor", "Dexcom Share", ("Not connected", A), ("Couldn't connect", A), sc="couldnt"))])
shoot("dv2-more", [("Pump paired, no sensor", devices2("sensor", sconn=("Off",), sc="nosensor")),
                   ("Build without the G7 keys", nokeys("nokeys")),
                   ("Forget sensor", forget_dialog("forget"))])
shoot("dv2-settings", [("Settings afterwards", settings()), ("Dexcom Share refused", settings(("Wrong password", A), "settings-share-bad"))])
shoot("dv2-path", [("Now: tap the reading or Devices", tap(now_with_tab(), 150, 125)),
                   ("Devices: tap Sensor's Connection", tap(devices2("sensor", sconn=("Off",), sc="path-devices"), 180, 229)),
                   ("Pair sensor", pair("path-pair", dexapp=False))])
