"""Extended bolus, sent from the Bolus panel and stopped on Now (#324): the app's own test pictures with the new parts drawn over them.
Every value is made up. Usage: python3 extended_send.py   Writes now/es1-send.png and now/es2-running.png."""
import base64, os, subprocess
HERE = os.path.dirname(os.path.abspath(__file__)); UI = f"{HERE}/../harmonic-ui/src"
SHOTS = f"{UI}/test/snapshots/roborazzi"
CHROME = "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome"
b64 = lambda p: base64.b64encode(open(p, "rb").read()).decode()
FACE = "".join(f"@font-face{{font-family:Inter;font-weight:{w};src:url(data:font/ttf;base64,{b64(f'{UI}/main/res/font/inter_{n}.ttf')})}}" for w, n in ((400, "regular"), (500, "medium"), (600, "semibold")))
INK, META, RULE, SURF, RAIL, BLUE, ON, LOW = "#f2ede2", "#a49c90", "#3f3833", "#221e1b", "#2b2622", "#7aa8e6", "#0d1522", "#ee6457"
CSS = FACE + f"""*{{box-sizing:border-box}}body{{margin:0;background:#ecedf0;font-family:Inter;color:{INK};font-size:17px}}.all{{display:flex;gap:20px;padding:20px}}
.cap{{color:#222;font-size:15px;font-weight:600;height:30px}}.ph{{width:360px;height:780px;position:relative;overflow:hidden;background-size:360px 780px}}
.sheet{{position:absolute;left:0;right:0;bottom:0;background:{SURF};border-radius:28px 28px 0 0;padding:0 20px 34px}}.grip{{width:36px;height:4px;border-radius:2px;background:#6b6259;margin:12px auto 18px}}
h3{{font-size:20px;font-weight:600;margin:0 0 8px;display:flex;gap:10px;align-items:center}}.ln{{display:flex;justify-content:space-between;align-items:center;height:60px;border-bottom:1px solid {RULE}}}
.ln em,.meta{{display:block;font-style:normal;font-size:15px;color:{META}}}u{{text-decoration:none;color:{META};font-size:14px;font-weight:400}}b{{font-weight:600}}
.row{{display:flex;justify-content:space-between;align-items:center;height:56px}}.btn{{height:56px;border-radius:16px;background:{BLUE};color:{ON};font-weight:600;display:flex;align-items:center;justify-content:center}}
.rnd{{width:48px;height:48px;border-radius:24px;background:{RAIL};border:1px solid {RULE};font-size:24px;display:flex;align-items:center;justify-content:center}}
.card{{position:absolute;left:20px;right:20px;top:526px;height:92px;border-radius:16px;background:{SURF};padding:12px 16px}}"""
def switch(on, dim=False):
    c = BLUE if on else RAIL
    return f'<span style="width:52px;height:32px;border-radius:16px;background:{c};border:{0 if on else 2}px solid {RULE};position:relative;opacity:{.4 if dim else 1}"><span style="position:absolute;border-radius:12px;{"right:4px;top:4px;width:24px;height:24px;background:"+ON if on else "left:6px;top:6px;width:16px;height:16px;background:"+META}"></span></span>'
def phone(shot, body): return f'<div class="ph" style="background-image:url(data:image/png;base64,{b64(f"{SHOTS}/{shot}.png")})">{body}</div>'
def ln(n, how, u): return f'<div class="ln"><span>{n}<em>{how}</em></span><b style="color:{META if u == "0.00" else INK}">{u} <u>U</u></b></div>'
def step(name, big, small): return f'<div class="row"><span>{name}</span><span style="display:flex;align-items:center;gap:8px"><span class="rnd">−</span><span style="width:132px;text-align:center"><b>{big}</b><em class="meta" style="font-size:14px">{small}</em></span><span class="rnd">+</span></span></div>'
def recap(on, now="50 %", nu="2.25 U", time="2 h", lu="2.25 U"):
    more = step("Now", nu, now) + step("Later", lu, "over " + time) if on else ""
    return phone("BolusCorrectionPictureTests/recap_aboveTarget_off", '<div class="sheet"><div class="grip"></div><h3><svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="#f2ede2" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M20 12H4M10 6l-6 6 6 6"/></svg>Bolus</h3>'
        + ln("Carbs", "45 g, 1 U per 10 g", "4.50") + ln("Blood sugar", "212, target 110, + 3.00 U not used", "0.00") + ln("On board", "− 0.80 U not used", "0.00")
        + f'<div class="row"><b>Bolus</b><b style="font-size:22px">4.50 <u>U</u></b></div><div class="row"><span>Extended</span>{switch(on)}</div>{more}<div class="btn" style="margin-top:8px">Deliver</div></div>')
def card(right, sub="to come, until 4:40 PM", units="1.20"):
    return f'<div class="card"><div style="display:flex;justify-content:space-between"><span class="meta">Extended bolus</span></div><div style="display:flex;align-items:baseline;gap:8px;margin-top:10px"><b style="font-size:26px">{units}</b><u>U</u><span class="meta">{sub}</span></div>{right}</div>'
STOP = f'<span style="position:absolute;right:8px;top:-2px;height:48px;padding:0 8px;display:flex;align-items:center;color:{LOW};font-weight:600">Stop</span>'
def done(title, sub): return phone("NowPictureTests/result_canceled", f'<div class="sheet" style="height:243px;text-align:center"><div class="grip"></div><div style="width:64px;height:64px;border-radius:32px;background:{LOW};margin:32px auto 18px;display:flex;align-items:center;justify-content:center"><svg width="32" height="32" viewBox="0 0 24 24" stroke="#1f0a08" stroke-width="2.6" stroke-linecap="round"><path d="M6 6l12 12M18 6L6 18"/></svg></div><div style="font-size:28px;font-weight:600">{title}</div><div class="meta" style="font-size:17px;margin-top:4px">{sub}</div></div>')
def shoot(name, items):
    p = f"{HERE}/now/{name}"
    open(p + ".html", "w").write(f'<!doctype html><meta charset="utf-8"><style>{CSS}</style><div class="all">' + "".join(f'<div><div class="cap">{c}</div>{b}</div>' for c, b in items) + "</div>")
    subprocess.run([CHROME, "--headless=new", "--disable-gpu", "--hide-scrollbars", "--force-device-scale-factor=2", f"--window-size={len(items)*380+20},850", f"--screenshot={p}.png", f"file://{p}.html"], check=True, capture_output=True, timeout=60)
    os.remove(p + ".html")
shoot("es1-send", [("1. The recap, as it opens", recap(False)), ("2. One tap on Extended", recap(True)), ("3. Changed: 30 % now, 3 h", recap(True, "30 %", "1.35 U", "3 h", "3.15 U"))])
shoot("es2-running", [("1. The later part runs", phone("NowPictureTests/prebolus_pending", card(STOP) + '<div class="btn" style="position:absolute;left:20px;top:630px;width:154px;gap:10px"><svg width="22" height="22" viewBox="0 0 24 24"><path d="M12 2.700l5.700 5.700a8 8 0 1 1-11.300 0z" fill="#0d1522"/></svg>Bolus</div>')),
    ("2. After Stop", done("Bolus stopped", "3.30 U of 4.50 U delivered"))])
