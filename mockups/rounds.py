"""Tuning rounds not yet designed (#222 to #225): wireframes for the owner's choices, at 360x780 dp. Every value is made up.
The Now of #238 is copied from that branch's redesign.py, as locked 2026-12-22, until it is on main.
Usage: python3 rounds.py <output folder> [image ...]"""
import math, os, subprocess, sys
OUT, WANT = sys.argv[1], sys.argv[2:]; sys.argv = [sys.argv[0], "-"]   # now.py draws its own sheets when imported: none of them
import now as N
from now import icon, INK, META, RULE, SURF, RAIL, BLUE, ONBLUE, OK, MEAL, AMBER, CANVAS, LOW, HIGH
BETTER, BEFORE = "#7fb78a", "#4f7257"
N.I["devices"] = N.I["pump"]; N.I["chev"] = '<path d="M9 6l6 6-6 6"/>'; N.I["flat"] = '<path d="M4 12h16M14 6l6 6-6 6"/>'; N.I["down"] = '<path d="M6 6l12 12M8 18h10V8"/>'
CSS = N.CSS + f"""body{{background:#fff}}.wrap{{display:inline-block;padding:28px 36px 36px}}.cols{{display:flex;gap:40px}}.big{{font:600 30px/38px Inter;color:#15161a;margin-bottom:18px;height:38px;white-space:nowrap}}.mid2{{font:500 19px/26px Inter;color:#15161a;text-align:center;margin-bottom:14px;height:26px;white-space:nowrap}}
.h2{{display:flex;justify-content:space-between;align-items:flex-start}}.ob{{padding-top:2px;width:112px}}.ob i{{font-style:normal;display:block;font-size:12px;color:{META};height:18px;line-height:14px}}.ob p{{display:flex;align-items:center;gap:8px;height:28px;font-size:20px;font-weight:600}}.ob u{{text-decoration:none;font-size:13px;font-weight:400;color:{META};margin-left:-3px}}
.sw4{{display:flex;background:{SURF};border-radius:10px;padding:3px;margin-top:6px;font-size:13px;font-weight:500;color:{META}}}.sw4 b{{font-weight:500;flex:1;height:24px;display:grid;place-items:center;border-radius:7px}}.sw4 .on{{background:{RULE};color:{INK}}}
.rq{{background:{SURF};border-radius:16px;margin-top:12px}}.rq .a{{position:relative;padding:12px 16px 14px}}.rq .a>i{{font-style:normal;display:block;font-size:13px;color:{META};line-height:16px}}.rq .x{{position:absolute;right:0;top:0;width:44px;height:40px;display:grid;place-items:center}}
.rq .r{{display:flex;align-items:center;gap:10px;margin-top:6px;height:44px}}.rq .r b{{white-space:nowrap;font-size:20px;font-weight:600}}.rq .go{{margin-left:auto;height:44px;border-radius:12px;padding:0 22px;display:grid;place-items:center;font-size:16px;font-weight:600;background:#1e3257;color:{BLUE}}}
.rq .tag{{margin-left:auto;margin-right:4px;font-size:12px;color:{META};border:1px solid {RULE};border-radius:8px;padding:0 8px;height:24px;display:grid;place-items:center}}.rq .pg{{height:4px;border-radius:2px;background:{RULE};margin-top:2px}}.rq .pg div{{height:4px;border-radius:2px;background:{INK}}}.rq .cap2{{font-size:13px;line-height:16px;color:{META};margin-top:8px}}.rq .cap2 em{{font-style:normal;color:{INK}}}
.sheet2{{padding:0 20px 24px;display:block}}.f{{display:flex;align-items:center;justify-content:space-between;min-height:51px;padding:5px 0;font-size:15px;color:{META}}}.f+.f{{border-top:1px solid {RULE}}}.f b{{font-size:17px;font-weight:500;color:{INK};text-align:right;max-width:215px;line-height:21px}}.f.am,.f.am b{{color:{AMBER}}}
.sg{{display:flex;background:{RAIL};border-radius:12px;padding:3px}}.sg span{{height:40px;padding:0 13px;min-width:50px;display:grid;place-items:center;border-radius:9px;font-size:15px;font-weight:500;color:{META};white-space:nowrap}}.sg .on{{background:{RULE};color:{INK}}}.full{{height:56px;border-radius:16px;background:{BLUE};color:{ONBLUE};font-size:17px;font-weight:600;display:grid;place-items:center;margin-top:16px}}
.vd{{font-size:28px;font-weight:600;line-height:36px;margin:2px 0 8px}}.fg{{display:flex;gap:24px;margin:8px 0 6px}}.fg i{{font-style:normal;font-size:12px;color:{META};display:block}}.fg b{{font-size:18px;font-weight:600;white-space:nowrap}}.fg u,.tc u{{text-decoration:none;font-size:13px;font-weight:400;color:{META}}}
.kn{{display:flex;justify-content:space-between;font-size:15px;margin-top:14px}}.kn span{{color:{META}}}.br{{background:{RULE};overflow:hidden;position:relative}}.br div{{position:absolute;left:0;top:0;bottom:0}}
.tc{{background:{SURF};border-radius:16px;padding:12px 14px 14px 16px;margin-bottom:12px;flex:none}}.tc .l{{display:flex;justify-content:space-between;align-items:baseline;white-space:nowrap}}.tc .n{{font-size:17px;font-weight:500}}.tc .m{{font-size:15px;color:{META}}}.tc .v{{font-size:22px;font-weight:600}}.tc .t{{font-size:13px;color:{META};margin-top:6px}}.tc .bt{{display:flex;align-items:center;justify-content:space-between;margin-top:8px;min-height:48px;font-size:15px}}.tc .bt span{{display:flex;align-items:center;gap:12px}}.tc .st2{{height:48px;border-radius:24px;padding:0 20px;display:grid;place-items:center;font-size:17px;font-weight:600;background:#2f4058;color:{BLUE};margin-left:auto}}
.src{{border-top:1px solid {RULE};margin-top:12px}}.src div{{display:flex;align-items:center;height:36px;font-size:15px}}.src span{{flex:1}}.src em{{font-style:normal;color:{META};width:26px;text-align:right}}.src b{{font-weight:500;width:46px;text-align:right}}
.nt{{background:#2a2522;border-radius:24px;padding:14px 16px 24px;color:{INK}}}.nt .o{{display:flex;align-items:center;gap:8px;font-size:12px;color:{META}}}.nt .o s{{width:20px;height:20px;border-radius:10px;background:{BLUE};display:grid;place-items:center}}.nt .h{{font-size:16px;font-weight:600;margin-top:8px}}.nt .p{{font-size:14px;line-height:19px;color:{META};margin-top:3px;background:none}}.nt .k{{display:flex;gap:24px;margin-top:12px;font-size:14px;font-weight:600;color:{BLUE}}}"""
FLAT = [128 + 7*math.sin(i/5) - 10*i/36 for i in range(37)]; FLAT = [v + (118-FLAT[-1]) for v in FLAT]
UP = [150 + 86/(1+math.exp(-(i-12)/4)) + 4*math.sin(i/3) for i in range(37)]; UP = [v + (236-UP[-1]) for v in UP]
DIP = [132 - 66/(1+math.exp(-(i-24)/4)) + 3*math.sin(i/4) for i in range(37)]; DIP = [v + (64-DIP[-1]) for v in DIP]
def chart(V, h, times, low, w=320):
    k = f"r{h}{int(V[0]*10)}{int(V[-1])}"; x1, y0, y1 = w-72, 14, h-76; top = max(220, max(V)+14); Y = lambda g: y1-(g-50)/(top-50)*(y1-y0); X = lambda i: x1*i/36; p = [(X(i), Y(g)) for i, g in enumerate(V)]
    st = lambda g, c: f'<stop offset="{(Y(g)-Y(top))/(Y(50)-Y(top)):.3f}" stop-color="{c}"/>'
    end = HIGH if V[-1] > 180 else LOW if V[-1] < 70 else OK; ly = Y(low)+5 if low > 200 else min(max(Y(low)+5, Y(180)+20), Y(70)-14)
    o = (f'<svg width="{w}" height="{h}" style="display:block;margin-top:6px"><defs><linearGradient id="z{k}" gradientUnits="userSpaceOnUse" x1="0" x2="0" y1="{Y(top)}" y2="{Y(50)}">{st(181,HIGH)}{st(179,OK)}{st(71,OK)}{st(69,LOW)}</linearGradient><linearGradient id="f{k}" x2="0" y2="1"><stop stop-color="#7f9bbf" stop-opacity=".34"/><stop offset="1" stop-color="#7f9bbf" stop-opacity="0"/></linearGradient></defs>'
        + "".join(f'<path d="M0 {Y(g)}H{x1+6}" stroke="#7ec476" stroke-opacity=".6" stroke-width="1.5" stroke-dasharray="1 6" stroke-linecap="round"/><text x="{w}" y="{Y(g)+4}" text-anchor="end" font-size="12" fill="{META}">{g}</text>' for g in (180, 70))
        + f'<path d="{N.smooth(p)}L{x1} {y1+4}L0 {y1+4}Z" fill="url(#f{k})"/><path d="{N.smooth(p)}" fill="none" stroke="url(#z{k})" stroke-width="3.5" stroke-linecap="round"/>'
        + f'<circle cx="{x1+15}" cy="{Y(low)}" r="4.5" fill="none" stroke="{INK}" stroke-width="2"/><text x="{w}" y="{ly-17}" text-anchor="end" font-size="12" fill="{META}">Lowest</text><text x="{w}" y="{ly}" text-anchor="end" font-size="15" font-weight="600" fill="{INK}">{low}<tspan dx="5" font-weight="400" fill="{META}">›</tspan></text>'
        + f'<circle cx="{x1}" cy="{p[-1][1]}" r="10" fill="{end}" opacity=".28"/><circle cx="{x1}" cy="{p[-1][1]}" r="5.5" fill="#fff" stroke="{end}" stroke-width="3"/>')
    by, base = y1+19, y1+54; R = base-13
    o += f'<path d="M0 {R}H{x1}V{base}H0Z" fill="{BLUE}" fill-opacity=".3"/><path d="M0 {R}H{x1}" stroke="{BLUE}" stroke-width="1.5"/><text x="{w}" y="{by+4.5}" text-anchor="end" font-size="12" fill="{META}">Basal</text><text x="{w}" y="{base-1}" text-anchor="end" font-size="12" fill="{INK}">0.85<tspan fill="{META}"> U/h</tspan></text>'
    return o + "".join(f'<text x="{x}" y="{h-6}" text-anchor="{a}" font-size="12" fill="{c}">{t}</text>' for x, t, a, c in zip((0, x1/3, x1*2/3, x1), times, ("start", "middle", "middle", "end"), (META, META, META, INK))) + '</svg>'
sb = lambda t: f'<div class="sb"><span>{t}</span><span>84%</span></div>'
def nav(on): return '<div class="nav">' + "".join(f'<div class="{"on" if n == on else ""}"><span>{icon(n)}</span>{n.title()}</div>' for n in ("now", "day", "insights", "overview", "devices")) + '</div>'
S = {   # one made-up moment each: time, glucose, arrow, on board, carbs on board, chart
    "bed":  dict(t="10:32", v=FLAT, a="flat", ob="0.00", cob="0", low=109, times=("7:32", "8:32", "9:32", "10:32")),
    "high": dict(t="10:32", v=UP, a="flat", ob="0.10", cob="0", low=221, times=("7:32", "8:32", "9:32", "10:32")),
    "night":dict(t="1:40", v=FLAT, a="flat", ob="0.00", cob="0", low=110, times=("10:40", "11:40", "12:40", "1:40")),
    "low":  dict(t="4:12", v=DIP, a="down", ob="0.60", cob="0", low=58, times=("1:12", "2:12", "3:12", "4:12")),
    "dawn": dict(t="6:04", v=[v+2 for v in FLAT], a="flat", ob="0.00", cob="0", low=112, times=("3:04", "4:04", "5:04", "6:04")),
    "after":dict(t="5:52", v=[v+13 for v in FLAT], a="flat", ob="0.00", cob="0", low=121, times=("2:52", "3:52", "4:52", "5:52")),
    "ratio":dict(t="2:40", v=FLAT, a="flat", ob="0.00", cob="0", low=111, times=("11:40", "12:40", "1:40", "2:40"))}
def now(s, card="", ch=0, float_=""):
    s = S[s]; g = round(s["v"][-1]); col = HIGH if g > 180 else LOW if g < 70 else INK; ac = col if col != INK else OK
    head = (f'<div class="h2"><div class="num" style="color:{col}">{g}{icon(s["a"], 40, ac, 2.6)}</div><div class="ob"><i>On board</i><p>{icon("drop", 16, BLUE)}<span>{s["ob"]}</span><u>U</u></p><p>{icon("carbs", 16, MEAL)}<span>{s["cob"]}</span><u>g</u></p></div></div><div class="ago">2 min ago</div>')
    c = f'<div class="rq">{card}</div>' if card else ""
    act = f'<div class="act"><div class="btn p">{icon("drop", 22)}Bolus</div><div class="btn" style="background:{RAIL}">{icon("carbs", 22, MEAL)}Log carbs</div></div>'
    return (f'<div class="ph">{sb(s["t"])}<div class="bar">Now<div class="ib">{icon("gear")}</div></div><div class="main">{head}{chart(s["v"], 530-99-6-36-(ch+12 if card else 0), s["times"], s["low"])}<div class="sw4"><b class="on">3h</b><b>6h</b><b>12h</b><b>24h</b></div>{c}</div>{act}{nav("now")}{float_}</div>')
X = f'<div class="x">{icon("x", 18, META)}</div>'; PUMP = '<span class="tag">On pump</span>'
def step(name, n, of, text, right="", pct=None, cap=""):
    bar = f'<div class="pg"><div style="width:{pct}%"></div></div><div class="cap2">{cap}</div>' if pct is not None else ""
    return f'<div class="a"><i>{name} · Step {n} of {of}</i>{X}<div class="r"><b>{text}</b>{right}</div>{bar}</div>'
def offer(name, text): return f'<div class="a"><i>{name}</i>{X}<div class="r"><b>{text}</b><div class="go">Start</div></div></div>'
def note(title, text, *acts):
    return f'<div class="nt"><div class="o"><s>{icon("drop", 12, ONBLUE)}</s>Harmonic · now</div><div class="h">{title}</div><div class="p">{text}</div><div class="k">{"".join(f"<span>{a}</span>" for a in acts)}</div></div>'
def lockscreen(t, n): return f'<div class="ph" style="background:#16130f"><div class="sb"><span></span><span>84%</span></div><div style="text-align:center;font-size:72px;font-weight:300;margin:70px 0 40px;letter-spacing:-.02em">{t}</div><div style="margin:0 10px">{n}</div></div>'
seg = lambda words, on: '<div class="sg">' + "".join(f'<span class="{"on" if i == on else ""}">{w}</span>' for i, w in enumerate(words)) + '</div>'
row = lambda l, v, am=False: f'<div class="f{" am" if am else ""}"><span>{l}</span>{v if v.startswith("<div") else f"<b>{v}</b>"}</div>'
panel = lambda behind, title, body, btn: behind[:-6] + f'<div class="over"></div><div class="sheet2"><div class="hd"></div><h3>{title}</h3>{body}<div class="full">{btn}</div></div></div>'
fill = lambda pm: 0 if pm is None else min(1, (10/pm)**2)*100
def bar(h, pm, was=None): return f'<div class="br" style="height:{h}px;border-radius:{h/2}px"><div style="width:{fill(pm)}%;background:{BETTER}"></div>' + (f'<div style="width:{fill(was)}%;background:{BEFORE}"></div>' if was else "") + '</div>'
CIQ = f'<div class="f" style="border-top:1px solid {RULE};margin-top:4px"><span style="color:{INK};font-size:17px;font-weight:600">Turn Control-IQ on<br><span style="font-size:13px;font-weight:400;color:{META}">On pump</span></span><b style="color:{AMBER}">Off</b></div>'
def report(behind, title, figs, rows, setting, was, pm):
    f = "".join(f'<div><i>{l}</i><b>{v} <u>{u}</u></b></div>' for l, v, u in figs)
    body = (f'<div class="vd" style="color:{BETTER}">Counted</div><div class="fg">{f}</div>{rows}<div class="kn">{setting}<span>±{was} % → ±{pm} %</span></div><div style="margin:8px 0 10px">{bar(12, pm, was)}</div>'
            + row("Other carbs eaten", seg(("No", "Yes"), 0)) + CIQ)
    return panel(behind, title, body, "Done")
def sw(on): return f'<i style="width:52px;height:32px;border-radius:16px;background:{BLUE if on else RAIL};{"" if on else f"box-shadow:inset 0 0 0 2px {RULE};"}position:relative;display:inline-block"><i style="position:absolute;top:{4 if on else 8}px;{"right:4px" if on else "left:8px"};width:{24 if on else 16}px;height:{24 if on else 16}px;border-radius:12px;background:{ONBLUE if on else META}"></i></i>'
def card(name, right, val, unit, prog, pm, rng, ev, bot="", extra=""):
    b = f'<div class="bt">{bot}</div>' if bot else ""
    return (f'<div class="tc"><div class="l"><span class="n">{name}</span><span class="m">{right}</span></div><div class="l" style="margin:4px 0 9px"><span class="v">{val} <u>{unit}</u></span><span class="m">Programmed {prog}</span></div>{bar(8, pm)}'
            f'<div class="l t"><span>{rng}</span><span>±{pm} % · {ev}</span></div>{extra}{b}</div>')
START = '<div class="st2">Start</div>'; OFFER = lambda on: f'<span>Offer rounds{sw(on)}</span>'
def tuning(basal=None, ratio=None, cf=None, scroll=0):
    basal = basal or card("Overnight basal", "Looks right", "0.88", "U/h", "0.85", 14, "0.75 to 1.01", "4 nights", OFFER(True))
    ratio = ratio or card("Carb ratio", "Looks right", "9.6", "g/U", "10.0", 10, "8.6 to 10.6", "34 meals", START)
    cf = cf or card("Correction factor", "Looks right", "38", "mg/dL/U", "34", 20, "30 to 46", "3 tests", OFFER(False)+START)
    return (f'<div class="ph">{sb("2:30")}<div class="bar" style="padding-left:4px;justify-content:flex-start;gap:4px"><div class="ib">{icon("back", 24, INK)}</div>Tuning</div>'
            f'<div style="flex:1;overflow:hidden;padding:4px 20px 0"><div style="margin-top:{-scroll}px">{basal}{ratio}{cf}</div></div>{nav("insights")}</div>')
HEADS = lambda n: f'<div style="position:absolute;left:8px;right:8px;top:36px;filter:drop-shadow(0 8px 18px #000c)">{n}</div>'

# What each view shows.
BASAL_NOTE = note("Overnight basal", "118 · On board 0.00 U<br>Control-IQ off overnight", "Start", "Dismiss")
COR_NOTE = note("Overnight correction", f'236 · On board 0.10 U<br>Control-IQ off overnight<br><span style="color:{AMBER}">Low alert: Pump, under 70</span>', "Start", "Dismiss")
CO = '<span style="white-space:nowrap">Control-IQ on</span>'
def basal_start(): return panel(now("bed"), "Overnight basal", row("Measures", "Overnight basal") + row("Control-IQ", "Off overnight") + row("Ends on", "Bolus, carbs, " + CO) + row("On board", "0.00 U"), "Start")
def cor_start(low, am=False): return panel(now("high"), "Overnight correction", row("Measures", "Correction factor") + row("Correction", "Pump’s calculator") + row("Control-IQ", "Off overnight") + low + row("Ends on", "Second bolus, carbs, " + CO) + row("On board", "0.10 U"), "Start")
NIGHT = step("Overnight basal", 2, 3, "Waiting for morning", "", 42, "<em>3 of 7 h</em> · Drift +6 mg/dL")
RES = lambda on: panel(now("low"), "Log carbs", f'<div style="display:flex;gap:12px;margin-top:4px"><div class="in on" style="border-color:{MEAL}"><i>Carbs</i><b><span>15<s style="display:inline-block;width:2px;height:30px;background:{MEAL};vertical-align:-5px;margin-left:2px"></s></span><u>g</u></b></div><div class="btn" style="height:auto;background:{MEAL};color:#071c1c">Log</div></div><div class="f" style="margin-top:8px"><span style="color:{INK};font-size:17px">Rescue</span><div>{sw(on)}</div></div>', "").replace('<div class="full"></div>', '')
line = lambda n, c, v, off=False: f'<div style="{f"color:{META}" if off else ""}"><span>{n}{" · Not counted" if off else ""}</span><em>{c}</em><b style="{f"color:{META}" if off else ""}">{v}</b></div>'
SRC = '<div class="src">' + line("Carb-rise tests", 3, 38) + line("Overnight corrections", 1, 44) + line("Follow-up corrections", 3, 36) + line("Rescue carbs", 6, 57, True) + '</div>'
CFB = lambda extra: card("Correction factor", "Looks right", "38", "mg/dL/U", "34", 16, "32 to 44", "4 tests", OFFER(True)+START, extra)
ONE = f'<div class="src"><div style="height:44px;margin-bottom:-8px"><span>Readings</span><span style="flex:none;color:{META};display:flex;align-items:center;gap:6px">13{icon("chev", 16, META, 2)}</span></div></div>'
HELD = card("Carb ratio", "Looks right", "9.6", "g/U", "10.0", 22, "7.4 to 11.8", "34 meals", START)
Q = {
 "q1-bedtime-offer": (("A: notification only", now("bed", float_=HEADS(BASAL_NOTE))), ("B: also on Now", now("bed", offer("Overnight basal", "Test tonight"), 92, HEADS(BASAL_NOTE)))),
 "q3-low-alert": (("A: names who alerts", cor_start(row("Low alert", "Pump or sensor app", True))), ("B: shows pump’s setting", cor_start(row("Low alert", "Pump, under 70", True)))),
 "q4-carb-ratio-bar": (("A: meals alone", tuning()), ("B: held by correction", tuning(ratio=HELD))),
 "q5-rescue-mark": (("A: off until tapped", RES(False)), ("B: on when low", RES(True))),
 "q6-readings-by-source": (("A: rows on the card", tuning(cf=CFB(SRC), scroll=106)), ("B: behind one row", tuning(cf=CFB(ONE))))}
CARBS = row("Checks", "Fast carbs only")
O = {
 "basal": (("Offered at bedtime", Q["q1-bedtime-offer"][1][1]), ("Start", basal_start()), ("Overnight, step 2 of 3", now("night", NIGHT, 122)),
           ("Report in the morning", report(now("dawn"), "Overnight basal", (("Drift", "+12", "mg/dL"), ("Over", "6", "h"), ("This night", "0.90", "U/h")), "", "Overnight basal", 16, 14))),
 "carb-ratio": (("Tuning page", tuning(ratio=HELD)), ("Start", panel(tuning(ratio=HELD), "Carb ratio", row("Measures", "Carb ratio") + CARBS + row("Takes", "About 3 h 30 min") + '<div class="f"><span>Fast carbs</span>' + seg(("15 g", "20 g"), 1) + '</div>' + row("Control-IQ", "Off until the end") + row("Ends on", "Second bolus, other carbs, " + CO) + row("On board", "0.00 U"), "Start")),
                ("Step 3 of 5", now("ratio", step("Carb ratio", 3, 5, "Bolus and eat 20 g"), 92)),
                ("Report", report(now("after"), "Carb ratio", (("Before", "118", "mg/dL"), ("After", "131", "mg/dL"), ("This test", "8.5", "g/U")), CARBS, "Carb ratio", 22, 21))),
 "correction": (("Offered at bedtime", lockscreen("10:32", COR_NOTE)), ("Start", cor_start(row("Low alert", "Pump, under 70", True))), ("Step 1 of 4", now("high", step("Overnight correction", 1, 4, "Bolus the correction"), 92)),
                ("Report in the morning", report(now("dawn"), "Overnight correction", (("Drop", "118", "mg/dL"), ("This night", "44", "mg/dL/U"), ("Carb-rise tests", "38", "mg/dL/U")), "", "Correction factor", 20, 17))),
 "weak-readings": (("Log carbs in a low", RES(True)), ("Readings by source", tuning(ratio=HELD, cf=CFB(SRC), scroll=106)))}
# Q7: the Tuning card redrawn. The same three settings in both: barely measured, a suggestion, well measured and in agreement.
CSS += f""".k7{{background:{SURF};border-radius:16px;margin-bottom:12px;padding:14px 16px}}.k7 .hd7{{display:flex;justify-content:space-between;align-items:center}}.k7 .m7{{display:flex;align-items:baseline;gap:6px;font-size:20px;line-height:26px;font-weight:600;margin-top:2px;white-space:nowrap}}.k7 h4{{font-size:17px;font-weight:600;line-height:22px}}.go7{{height:36px;border-radius:18px;padding:0 16px;white-space:nowrap;display:grid;place-items:center;font-size:15px;font-weight:600;background:#2f4058;color:{BLUE}}}
.k7 .sug{{display:flex;justify-content:space-between;align-items:baseline;border-top:1px solid {RULE};margin-top:8px;padding-top:9px;font-size:15px;color:{BLUE}}}.k7 .sug b{{font-size:20px;font-weight:600}}.k7 u{{text-decoration:none;font-size:13px;font-weight:400;color:{META}}}
.k7 .c3{{display:grid;grid-template-columns:88px 1fr auto;margin-top:7px}}.k7 .c3 i{{font-style:normal;display:block;font-size:12px;line-height:16px;color:{META}}}.k7 .c3 b{{font-size:20px;line-height:26px;font-weight:600;white-space:nowrap}}.k7 .dt{{display:flex;align-items:center;gap:12px;font-size:13px;color:{META};margin-top:7px;height:18px}}.k7 .dt .br{{flex:1}}
.k7 .do{{display:flex;align-items:center;justify-content:space-between;height:48px;font-size:15px;border-top:1px solid {RULE}}}.k7 .acts{{margin:10px 0 -14px}}"""
SET7 = (("Overnight basal", "U/h", 0.85, 0.61, 1.21, "3 nights", 32, None, 2), ("Carb ratio", "g/U", 10.0, 7.1, 9.3, "34 meals", 13.5, "9.0", 1), ("Correction factor", "mg/dL/U", 36, 33, 41, "12 tests", 10, None, 0))
TIME7 = {"Carb ratio": "3 h 30 min", "Correction factor": "2 h"}
def strip7(on, lo, hi, d, sug, pm):   # the pump's value is the middle of every strip, 50 % either way; the less is known, the wider and fainter the band
    x = lambda v: 144 + (v/on-1)/.5*144; a, b = x(lo), x(hi); c = BLUE if sug else INK; o = max(.16, min(.85, (10/pm)**1.5*.85))
    dots = "".join(f'<circle cx="{x0}" cy="17" r="1" fill="{META}" opacity=".6"/>' for x0 in range(4, 288, 8))
    return (f'<svg width="288" height="56" style="display:block;margin-top:10px">{dots}<rect x="{a}" y="6" width="{b-a}" height="22" rx="5" fill="{SURF}"/><rect x="{a}" y="6" width="{b-a}" height="22" rx="5" fill="{c}" opacity="{o:.2f}"/>'
            f'<rect x="142" y="0" width="4" height="34" rx="2" fill="{OK}" stroke="{SURF}" stroke-width="3" paint-order="stroke"/><text x="144" y="51" text-anchor="middle" font-size="13" fill="{META}">On pump <tspan fill="{INK}" font-weight="600">{on:.{d}f}</tspan></text></svg>')
def page7(body): return f'<div class="ph">{sb("2:30")}<div class="bar" style="padding-left:4px;justify-content:flex-start;gap:4px"><div class="ib">{icon("back", 24, INK)}</div>Tuning</div><div style="flex:1;overflow:hidden;padding:4px 20px 0">{body}</div>{nav("insights")}</div>'
def a7():
    o = ""
    for n, u, on, lo, hi, ev, pm, sug, d in SET7:
        go = '<div class="go7">Start test</div>' if n in TIME7 else ""
        o += f'<div class="k7"><div class="hd7" style="height:{32 if go else 24}px"><h4>{n}</h4>{go}</div><div class="m7"><u>Measured</u> {lo:.{d}f} to {hi:.{d}f} <u>{u}</u><u style="margin-left:auto">{ev}</u></div>{strip7(on, lo, hi, d, sug, pm)}' + (f'<div class="sug"><span>Suggested</span><b>{sug} <u>{u}</u></b></div>' if sug else "") + '</div>'
    return page7(o + f'<div class="k7" style="display:flex;align-items:center;justify-content:space-between;height:56px;padding:0 16px;font-size:15px">Ask to test at bedtime{sw(True)}</div>')
def b7():
    o = ""
    for n, u, on, lo, hi, ev, pm, sug, d in SET7:
        f = lambda v: f"{v:.{d}f}"
        cols = f'<div><i>On pump</i><b>{f(on)}</b></div><div><i>Measured</i><b style="font-weight:400">{f(lo)} to {f(hi)}</b></div>' + (f'<div style="text-align:right"><i style="color:{BLUE}">Suggested</i><b style="color:{BLUE}">{sug}</b></div>' if sug else "<div></div>")
        acts = (f'<div class="do"><span>Test now <u>{TIME7[n]}</u></span><div class="go7">Start</div></div>' if n in TIME7 else "") + (f'<div class="do"><span>Ask to test at bedtime</span>{sw(n == "Overnight basal")}</div>' if n != "Carb ratio" else "")
        o += f'<div class="k7" style="padding-top:11px;margin-bottom:10px"><h4>{n} <u>{u}</u></h4><div class="c3">{cols}</div><div class="dt">Data<div style="flex:1">{bar(6, pm)}</div><span style="width:58px;text-align:right">{ev}</span></div><div class="acts">{acts}</div></div>'
    return page7(o)
Q["q7-tuning-card"] = (("A: range against pump", a7()), ("B: columns and rows", b7()))
# Q8: the band on the Tuning page, and a page for each setting behind it. Blue is what was measured, as in the app's own estimate plot.
CSS += f""".k8{{background:{SURF};border-radius:16px;margin-bottom:12px;padding:14px 16px}}.k8 u{{text-decoration:none;font-size:13px;font-weight:400;color:{META}}}.k8 .top{{display:flex;align-items:center;height:36px;gap:10px;margin-right:-4px}}.k8 .top h4{{font-size:17px;font-weight:600;flex:1;white-space:nowrap}}
.k8 .two{{display:flex;justify-content:space-between}}.k8 .two i{{font-style:normal;display:block;font-size:13px;line-height:17px;color:{META}}}.k8 .two b{{font-size:22px;line-height:28px;font-weight:600;white-space:nowrap}}
.k8 .lx{{display:flex;align-items:center;min-height:56px;border-top:1px solid {RULE};font-size:15px;line-height:19px}}.k8 .lx>span{{flex:1}}.k8 .lx small{{display:block;font-size:13px;line-height:17px;color:{META}}}.k8 .lx.f1{{border-top:0}}.k8 .rd{{min-height:44px}}.k8 .rd em,.k8 .hr em{{font-style:normal;width:44px;text-align:right;color:{META}}}.k8 .rd b,.k8 .hr b{{font-weight:500;width:62px;text-align:right}}.k8 .rd .cv{{width:24px;display:flex;justify-content:flex-end;margin-right:-4px}}
.k8 .hr{{display:flex;align-items:center;height:28px;font-size:13px;color:{META}}}.k8 .hr span{{flex:1;font-size:17px;font-weight:600;color:{INK}}}.k8 .hr b{{font-weight:400}}.k8 .sn{{font-size:15px;font-weight:600;color:{BLUE};padding:0 14px}}.k8 .dn{{height:40px;border-radius:20px;padding:0 20px;display:grid;place-items:center;font-size:15px;font-weight:600;background:{BLUE};color:{ONBLUE}}}"""
SET8 = {   # name: unit, on pump, range, estimate, count, ±, suggested, decimals, readings on the plot
 "Overnight basal": ("U/h", 0.85, 0.67, 1.15, 0.91, "5 nights", 26, None, 2, (.74, .88, .92, .93, 1.12)),
 "Carb ratio": ("g/U", 10.0, 8.0, 11.2, 9.6, "34 meals", 16, None, 1, ()),
 "Correction factor": ("mg/dL/U", 36, 40, 54, 47, "5 tests", 14, "39", 0, (44, 46, 48, 50, 47, 45, 49, 42))}
X8 = lambda on: lambda v: 144 + (v/on-1)/.6*144   # the pump's value is the middle, 60 % either way, on every card and page
def band8(on, lo, hi, pm, y, h):
    x = X8(on); a, b = x(lo), x(hi); o = max(.2, min(.6, (10/pm)**1.5*.6))
    return "".join(f'<circle cx="{c}" cy="{y+h/2}" r="1" fill="{META}" opacity=".6"/>' for c in range(4, 288, 8)) + f'<rect x="{a:.1f}" y="{y}" width="{b-a:.1f}" height="{h}" rx="6" fill="{SURF}"/><rect x="{a:.1f}" y="{y}" width="{b-a:.1f}" height="{h}" rx="6" fill="{BLUE}" opacity="{o:.2f}"/>'
pump8 = lambda y, h: f'<rect x="142.5" y="{y}" width="3" height="{h}" rx="1.5" fill="{INK}" stroke="{SURF}" stroke-width="3" paint-order="stroke"/>'
on8 = lambda y, v, d: f'<text x="144" y="{y}" text-anchor="middle" font-size="13" fill="{META}">On pump <tspan fill="{INK}" font-weight="600">{v:.{d}f}</tspan></text>'
def tuning8():
    o = ""
    for n, (u, on, lo, hi, est, ev, pm, sug, d, _) in SET8.items():
        go = '<div class="go7">Start test</div>' if n != "Overnight basal" else ""
        o += (f'<div class="k8" style="padding-top:10px"><div class="top"><h4>{n}</h4>{go}{icon("chev", 18, META, 2)}</div><div class="k7" style="padding:0;margin:0;background:none"><div class="m7"><u>Measured</u> {lo:.{d}f} to {hi:.{d}f} <u>{u}</u><u style="margin-left:auto">{ev}</u></div></div>'
              f'<svg width="288" height="56" style="display:block;margin-top:8px">{band8(on, lo, hi, pm, 6, 22)}{pump8(0, 34)}{on8(51, on, d)}</svg>' + (f'<div class="k7" style="padding:0;margin:0;background:none"><div class="sug"><span>Suggested</span><b>{sug} <u>{u}</u></b></div></div>' if sug else "") + '</div>')
    return page8("Tuning", o)
def page8(title, body): return f'<div class="ph" style="height:{H8}px">{sb("2:30")}<div class="bar" style="padding-left:4px;justify-content:flex-start;gap:4px"><div class="ib">{icon("back", 24, INK)}</div>{title}</div><div style="flex:1;overflow:hidden;padding:4px 20px 0">{body}</div>{nav("insights")}</div>'
def setting8(n, sources, tests):
    u, on, lo, hi, est, ev, pm, sug, d, dots = SET8[n]; x = X8(on); f = lambda v: f"{v:.{d}f}"; placed = []; ds = ""
    for v in sorted(dots):   # stacked as the app stacks them
        l = 0
        while any(q == l and abs(c-x(v)) < 9 for c, q in placed): l += 1
        placed.append((x(v), l)); ds += f'<circle cx="{x(v):.1f}" cy="{64-11*l}" r="4" fill="{INK if lo <= v <= hi else "#7d746a"}"/>'
    a, b = x(est*.9), x(est*1.1); m = (a+b)/2
    plot = (f'<svg width="288" height="112" style="display:block;margin-top:10px">{on8(12, on, d)}{band8(on, lo, hi, pm, 30, 44)}<rect x="{x(est)-1:.1f}" y="26" width="2" height="52" fill="{BLUE}"/>{pump8(20, 62)}{ds}'
            f'<path d="M{a:.1f} 84v6H{b:.1f}v-6" fill="none" stroke="{META}" stroke-width="1.5"/><text x="{m:.1f}" y="107" text-anchor="middle" font-size="13" fill="{META}">Goal ±10 %</text></svg>')
    sg = f'<div class="lx" style="margin:10px 0 -8px"><span><small style="color:{BLUE}">Suggested</small><b style="font-size:20px;line-height:26px;font-weight:600;white-space:nowrap">{f(on)} → {sug}</b></span><div class="sn">Snooze</div><div class="dn">Done</div></div>' if sug else ""
    top = f'<div class="k8"><div class="two"><div><i>Measured</i><b>{f(lo)} to {f(hi)} <u>{u}</u></b></div><div style="text-align:right"><i>Estimate</i><b>{f(est)} <u>±{pm} %</u></b></div></div>{plot}{sg}</div>'
    rows = "".join(f'<div class="lx rd"{f""" style="color:{META}" """ if off else ""}><span>{l}{"<small>Not counted</small>" if off else ""}</span><em>{c}</em><b>{v}</b><div class="cv">{icon("chev", 16, META, 2)}</div></div>' for l, c, v, off in sources)
    data = f'<div class="k8" style="padding-bottom:4px"><div class="hr" style="padding-right:20px;margin-bottom:4px"><span>Readings</span><em>Count</em><b>{u}</b></div>{rows}</div>'
    t = "".join(f'<div class="lx" style="min-height:52px"><span>{l}{f"<small>{c}</small>" if c else ""}</span>{ctl}</div>' for l, c, ctl in tests)
    return page8(n, top + data + f'<div class="k8" style="padding-bottom:4px"><div class="hr" style="margin-bottom:4px"><span>Tests</span></div>{t}</div>')
H8 = 912
V8 = (("Tuning", tuning8()),
      ("Overnight basal", setting8("Overnight basal", (("Test nights", 2, "0.90", False), ("Everyday nights", 3, "0.93", False)), (("Ask to test at bedtime", "", sw(True)),))),
      ("Correction factor", setting8("Correction factor", (("Carb-rise tests", 4, 47, False), ("Overnight corrections", 1, 47, False), ("After-test corrections", 3, 45, False), ("Rescue carbs", 6, 63, True)),
          (("Carb-rise test", "2 h", '<div class="go7">Start test</div>'), ("Fast carbs", "", seg(("15 g", "20 g"), 0)), ("Ask to test at bedtime", "Overnight correction", sw(True))))))
def shoot(name, items, cls, tall=780):
    if WANT and name not in WANT: return
    w = 72 + len(items)*360 + (len(items)-1)*40; h = 28 + (56 if cls == "big" else 40) + tall + 36; p = f"{OUT}/{name}"
    open(p+".html", "w").write(f'<!doctype html><meta charset="utf-8"><style>{CSS}</style><div class="wrap"><div class="cols">' + "".join(f'<div style="width:360px"><div class="{cls}">{c}</div>{b}</div>' for c, b in items) + '</div></div>')
    if os.path.exists(p+".png"): os.remove(p+".png")
    subprocess.run([N.CHROME, "--headless=new", "--disable-gpu", "--hide-scrollbars", "--allow-file-access-from-files", "--force-device-scale-factor=2", f"--window-size={w},{h}", "--virtual-time-budget=3000", f"--screenshot={p}.png", f"file://{p}.html"], capture_output=True, timeout=60)   # Chrome can exit with an error after a good picture, so the picture is what is checked
    if not (os.path.exists(p+".png") and open(p+".png", "rb").read()[-8:-4] == b"IEND"): raise SystemExit(f"Chrome could not draw {name}")
    os.remove(p+".html")
for n, items in Q.items(): shoot(f"rounds-{n}-A-vs-B", items, "big")
for n, items in O.items(): shoot(f"rounds-{n}-overview", items, "mid2")
for l, item in zip("AB", Q["q7-tuning-card"]): shoot(f"rounds-q7-{l}", (item,), "big")
shoot("rounds-q8-tuning-drill-in", V8, "big", H8)
for n, item in zip(("1-tuning", "2-overnight-basal", "3-correction-factor"), V8): shoot(f"rounds-q8-{n}", (item,), "big", H8)
