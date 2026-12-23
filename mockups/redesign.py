"""Now redesigned (issue #238): three directions, each quiet and busy, at 360x780 dp. Every value is made up."""
import math, re, sys
ARGS = sys.argv[1:]; sys.argv = [sys.argv[0], "-"]   # now.py draws its own sheets when imported: none of them
import now as N
from now import icon, INK, META, RULE, SURF, RAIL, BLUE, OK, MEAL, AMBER
sys.argv = [sys.argv[0]] + ARGS
N.I["devices"] = N.I["pump"]; N.I["down"] = '<path d="M6 6l12 12M8 18h10V8"/>'; N.I["chev"] = '<path d="M9 6l6 6-6 6"/>'
N.CSS += f""".tb{{display:flex;background:{SURF};border-radius:16px;margin-top:12px}}.tb div{{flex:1;padding:10px 12px;white-space:nowrap}}.tb div+div{{border-left:1px solid {RULE}}}.tb i,.col i,.q i{{font-style:normal;display:block;font-size:12px;color:{META}}}.tb b{{font-size:20px;font-weight:600;display:block;margin-top:3px}}.tb u,.col u,.q u{{text-decoration:none;font-size:13px;font-weight:400;color:{META}}}
.less{{font-size:13px;color:{META};height:28px;display:flex;align-items:center;gap:16px;padding-left:2px}}.less b{{color:{INK};font-weight:500}}
.q{{background:{SURF};border-radius:16px;margin-top:12px}}.q>div{{display:flex;align-items:center;padding:0 8px 0 16px}}.q>div+div{{border-top:1px solid {RULE}}}.q .ask{{height:68px}}.q .way{{height:52px;padding-right:16px}}.q .t{{flex:1;white-space:nowrap}}.q b{{font-size:22px;font-weight:600;display:block;margin-top:1px}}.q .way b{{font-size:17px;font-weight:500}}
.q .x{{width:48px;height:48px;display:grid;place-items:center}}.q .go{{height:48px;border-radius:24px;padding:0 20px;display:grid;place-items:center;font-size:17px;font-weight:600;background:#1f3a3a;color:{MEAL}}}.q .r{{font-size:15px;color:{META}}}
.hd{{display:flex;align-items:flex-start;justify-content:space-between}}.col{{width:128px;padding-top:6px}}.col div{{display:flex;justify-content:space-between;align-items:baseline;height:30px}}.col b{{font-size:17px;font-weight:600}}"""
NAV = '<div class="nav">' + "".join(f'<div class="{"on" if n == "now" else ""}"><span>{icon(n)}</span>{n.title()}</div>' for n in ("now", "day", "insights", "overview", "devices")) + '</div>'
ACT = f'<div class="act"><div class="btn p">{icon("drop", 22)}Bolus</div><div class="btn q" style="margin:0;border-radius:16px;background:{RAIL}">{icon("carbs", 22, MEAL)}Log carbs</div></div>'
QUIET = dict(v=[118 + 80*math.exp(-((i-13)/6)**2) - 16*math.exp(-((i-28)/5)**2) + 32/(1+math.exp(-(i-33)/1.8))*.85 for i in range(37)], n="142", a="up", ob="2.45", cob="12", low="104", busy=False)
BUSY = dict(v=[150 + 34*math.exp(-((i-10)/5)**2) - 54/(1+math.exp(-(i-27)/3.5)) for i in range(37)], n="96", a="down", ob="1.10", cob="0", low="62", busy=True)
def chart(s, h): N.V = s["v"]; return f'<div style="margin-top:8px">{N.chart(320, h)}</div><div class="seg"><b class="on">3h</b><b>6h</b><b>12h</b><b>24h</b></div>'
reading = lambda s: f'<div><div class="num">{s["n"]}{icon(s["a"], 40, OK, 2.6)}</div><div class="ago">3 min ago</div></div>'
table = lambda s: f'<div class="tb"><div><i>On board</i><b>{s["ob"]} <u>U</u></b></div><div><i>Carbs on board</i><b>{s["cob"]} <u>g</u></b></div><div><i>Lowest</i><b{" style=color:"+N.LOW if s["busy"] else ""}>{s["low"]} <u>mg/dL</u></b></div></div>'
LESS = '<div class="less"><span>Bolus 40m ago <b>3.15 U</b></span><span>Basal <b>0.85 U/h</b></span></div>'
ASK = f'<div class="ask"><div class="t"><i>Carbs needed</i><b>15 <u>g</u> <span class="r" style="font-weight:400;margin-left:8px">Low in 25 min</span></b></div><div class="x">{icon("x", 22, META)}</div><div class="go">Log</div></div>'
WAY = '<div class="way"><div class="t"><i>Carb-rise test · 2 of 5</i><b>Wait for flat</b></div><span class="r">12 of 30 min</span></div>'
queue = lambda s: f'<div class="q">{ASK}{WAY}</div>' if s["busy"] else ""
QH = 12 + 68 + 1 + 52   # the queue's height, with its margin
def phone(body): return f'<div class="ph">{N.BAR("Now")}<div class="main">{body}</div>{ACT}{NAV}</div>'
MAIN = 780 - 32 - 56 - 82 - 80   # what is left between the title bar and the buttons
def a(s):   # chart, then the numbers, then what is asked and under way, by the buttons
    used = 99 + 8 + 50 + 12 + 62 + 28 + (QH if s["busy"] else 0)
    return phone(reading(s) + chart(s, MAIN - used) + table(s) + LESS + queue(s))
def b(s):   # the numbers beside the reading, then what is asked and under way, then the chart in what is left
    col = f'<div class="col"><div><i>On board</i><b>{s["ob"]} <u>U</u></b></div><div><i>Carbs on board</i><b>{s["cob"]} <u>g</u></b></div><div><i>Lowest</i><b{" style=color:"+N.LOW if s["busy"] else ""}>{s["low"]}</b></div></div>'
    used = 99 + 28 + (QH if s["busy"] else 0) + 8 + 50
    return phone(f'<div class="hd">{reading(s)}{col}</div>' + LESS + queue(s) + chart(s, MAIN - used))
def c(s):   # what is asked and under way straight under the reading, then the chart, then the numbers
    used = 99 + (QH if s["busy"] else 0) + 8 + 50 + 12 + 62 + 28
    return phone(reading(s) + queue(s) + chart(s, MAIN - used) + table(s) + LESS)
for name, cap, f in (("rd1-a", "A. Chart first", a), ("rd1-b", "B. Numbers first", b), ("rd1-c", "C. What needs you first", c)):
    N.shoot(name, [(f"{cap}, quiet", f(QUIET)), (f"{cap}, busy", f(BUSY))])

# Round 2 (2026-12-22): the numbers beside the reading, the chart straight under it, the window switch in the age's
# line, the last bolus named on its own dot, and Lowest marked on the chart's scale.
N.CSS += f""".h2{{display:flex;justify-content:space-between;align-items:flex-start}}.ob{{padding-top:2px;width:112px}}.ob i{{font-style:normal;display:block;font-size:12px;color:{META};height:14px;line-height:14px}}.ob p{{display:flex;align-items:center;gap:8px;height:24px;font-size:19px;font-weight:600}}.ob em{{font-style:normal;display:block;font-size:12px;color:{META};height:14px;line-height:16px}}.ob em b{{color:{INK};font-weight:500}}.q .ask i{{display:flex;gap:14px}}.q .go{{padding:0 16px}}.ob u{{text-decoration:none;font-size:13px;font-weight:400;color:{META};margin-left:-3px}}
.ago2{{display:flex;justify-content:space-between;align-items:center;margin-top:4px;font-size:15px;color:{META}}}.win{{display:flex;gap:18px;font-size:14px;font-weight:500}}.win .on{{color:{INK}}}
.q .tint{{background:#22324a;color:{BLUE}}}"""
def chart2(s, h, w=320, G=58):
    V = s["v"]; k = h; x1, y0, y1 = w-G, 14, h-44; Y = lambda g: y1-(g-50)/170*(y1-y0); X = lambda i: x1*i/36; p = [(X(i), Y(g)) for i, g in enumerate(V)]
    st = lambda g, c: f'<stop offset="{(Y(g)-Y(220))/(Y(50)-Y(220)):.3f}" stop-color="{c}"/>'
    end = N.HIGH if V[-1] > 180 else OK; low = s["lowv"]; lc = N.LOW if low < 70 else INK
    under = low < 70 or Y(low)-Y(180) < 48   # the word goes under the value where it would meet a scale label above
    vy = max(Y(low)+5, Y(70)+21) if low < 70 else min(max(Y(low)+5, Y(180)+20), Y(70)-14); wy = vy+15 if under else vy-17
    out = (f'<svg width="{w}" height="{h}" style="display:block;margin-top:6px"><defs><linearGradient id="z{k}" gradientUnits="userSpaceOnUse" x1="0" x2="0" y1="{Y(220)}" y2="{Y(50)}">{st(181,N.HIGH)}{st(179,OK)}{st(71,OK)}{st(69,N.LOW)}</linearGradient><linearGradient id="f{k}" x2="0" y2="1"><stop stop-color="#7f9bbf" stop-opacity=".34"/><stop offset="1" stop-color="#7f9bbf" stop-opacity="0"/></linearGradient></defs>'
        + "".join(f'<path d="M0 {Y(g)}H{x1+6}" stroke="#7ec476" stroke-opacity=".6" stroke-width="1.5" stroke-dasharray="1 6" stroke-linecap="round"/><text x="{w}" y="{Y(g)+4}" text-anchor="end" font-size="12" fill="{META}">{g}</text>' for g in (180, 70))
        + f'<path d="{N.smooth(p)}L{x1} {y1+8}L0 {y1+8}Z" fill="url(#f{k})"/><path d="{N.smooth(p)}" fill="none" stroke="url(#z{k})" stroke-width="3.5" stroke-linecap="round"/><circle cx="{x1}" cy="{p[-1][1]}" r="10" fill="{end}" opacity=".28"/><circle cx="{x1}" cy="{p[-1][1]}" r="5.5" fill="#fff" stroke="{end}" stroke-width="3"/>'
        # Lowest, on the chart's own scale, past now
        + f'<circle cx="{x1+15}" cy="{Y(max(low, 50))}" r="4.5" fill="none" stroke="{lc}" stroke-width="2"/><text x="{w}" y="{wy}" text-anchor="end" font-size="12" fill="{META}">Lowest</text><text x="{w}" y="{vy}" text-anchor="end" font-size="15" font-weight="600" fill="{lc}">{s["low"]}</text>'
        # the pump's boluses, the last one named
        + f'<circle cx="{X(9)}" cy="{y1+10}" r="5" fill="{BLUE}"/><circle cx="{X(28)}" cy="{y1+10}" r="5" fill="{BLUE}"/><text x="{X(28)+10}" y="{y1+14.5}" font-size="12" fill="{INK}">{s["bolus"]}<tspan fill="{META}"> U</tspan></text>'
        + "".join(f'<text x="{X(i)}" y="{h-6}" text-anchor="{a}" font-size="12" fill="{META}">{t}</text>' for i, t, a in ((0, "11:30", "start"), (12, "12:30", "middle"), (24, "1:30", "middle"), (36, "2:30", "middle"))) + '</svg>')
    return out
def head2(s):
    col = s.get("col", INK); ac = s.get("col", OK)
    ob = f'<div class="ob"><i>On board</i><p>{icon("drop", 16, BLUE)}<span>{s["ob"]}</span><u>U</u></p><p>{icon("carbs", 16, MEAL)}<span>{s["cob"]}</span><u>g</u></p><em>Basal <b>0.85 U/h</b></em></div>'
    return (f'<div class="h2"><div class="num" style="color:{col}">{s["n"]}{icon(s["a"], 40, ac, 2.6)}</div>{ob}</div>'
            f'<div class="ago2"><span>3 min ago</span><span class="win"><b class="on">3h</b><b>6h</b><b>12h</b><b>24h</b></span></div>')
ASK2 = lambda t, n, u, more, go, cls="": f'<div class="ask"><div class="t"><i><span>{t}</span><span>{more}</span></i><b>{n} <u>{u}</u></b></div><div class="x">{icon("x", 22, META)}</div><div class="go {cls}">{go}</div></div>'
def d(s):
    rows = s.get("rows", ""); qh = s.get("qh", 0)
    return phone(head2(s) + chart2(s, MAIN - 99 - 6 - qh) + (f'<div class="q">{rows}</div>' if rows else ""))
Q2 = dict(QUIET, lowv=104, bolus="3.15")
B2 = dict(BUSY, lowv=62, bolus="3.15", rows=ASK2("Carbs needed", "15", "g", "Low in 25 min", "Log") + WAY, qh=QH)
S2 = dict(v=[112 + 100/(1+math.exp(-(i-26)/3.6)) + 6*math.sin(i/4) - 16*i/36 for i in range(37)], n="196", a="up", col=N.HIGH, ob="0.80", cob="34", low="164", lowv=164, bolus="3.15",
          rows=ASK2("Suggested", "0.30", "U", "Still needed 0.90 U", "Deliver", "tint"), qh=12 + 68)

# With Forecast on chart turned on: the lines as they are drawn today, and Lowest marked on Harmonic's line, not at the edge.
def chart3(s, h, w=320, G=34):
    V = s["v"]; k = f"c{h}"; x1, y0, y1 = w-G, 14, h-44; xn = x1*.6; Y = lambda g: y1-(g-50)/170*(y1-y0); X = lambda i: xn*i/36; p = [(X(i), Y(g)) for i, g in enumerate(V)]
    st = lambda g, c: f'<stop offset="{(Y(g)-Y(220))/(Y(50)-Y(220)):.3f}" stop-color="{c}"/>'
    low = s["lowv"]; F = [V[-1] + (low-V[-1])*math.sin(math.pi*j/20) if j <= 10 else low + 20*((j-10)/14)**1.5 for j in range(25)]; fp = [(xn+(x1-xn)*j/24, Y(g)) for j, g in enumerate(F)]
    lx, ly = fp[10]
    return (f'<svg width="{w}" height="{h}" style="display:block;margin-top:6px"><defs><linearGradient id="z{k}" gradientUnits="userSpaceOnUse" x1="0" x2="0" y1="{Y(220)}" y2="{Y(50)}">{st(181,N.HIGH)}{st(179,OK)}{st(71,OK)}{st(69,N.LOW)}</linearGradient><linearGradient id="f{k}" x2="0" y2="1"><stop stop-color="#7f9bbf" stop-opacity=".34"/><stop offset="1" stop-color="#7f9bbf" stop-opacity="0"/></linearGradient></defs>'
        + "".join(f'<path d="M0 {Y(g)}H{x1+6}" stroke="#7ec476" stroke-opacity=".6" stroke-width="1.5" stroke-dasharray="1 6" stroke-linecap="round"/><text x="{w}" y="{Y(g)+4}" text-anchor="end" font-size="12" fill="{META}">{g}</text>' for g in (180, 70))
        + f'<path d="{N.smooth(p)}L{xn} {y1+8}L0 {y1+8}Z" fill="url(#f{k})"/><path d="{N.smooth(p)}" fill="none" stroke="url(#z{k})" stroke-width="3.5" stroke-linecap="round"/>'
        + f'<path d="{N.smooth(fp[6:])}" fill="none" stroke="{INK}" stroke-opacity=".55" stroke-width="2" stroke-dasharray="5 5" stroke-linecap="round"/><path d="{N.smooth(fp[:7])}" fill="none" stroke="{BLUE}" stroke-width="2.5" stroke-linecap="round"/>'
        + "".join(f'<circle cx="{fp[j][0]}" cy="{fp[j][1]}" r="4" fill="{BLUE}"/>' for j in (3, 6))
        + f'<circle cx="{xn}" cy="{p[-1][1]}" r="10" fill="{OK}" opacity=".28"/><circle cx="{xn}" cy="{p[-1][1]}" r="5.5" fill="#fff" stroke="{OK}" stroke-width="3"/>'
        + f'<circle cx="{lx}" cy="{ly}" r="5" fill="{N.CANVAS}" stroke="{INK}" stroke-width="2"/><text x="{lx}" y="{ly+22}" text-anchor="middle" font-size="12" fill="{META}">Lowest <tspan fill="{INK}" font-weight="600" font-size="13">{s["low"]}</tspan></text>'
        + f'<circle cx="{X(9)}" cy="{y1+10}" r="5" fill="{BLUE}"/><circle cx="{X(28)}" cy="{y1+10}" r="5" fill="{BLUE}"/><text x="{X(28)+10}" y="{y1+14.5}" font-size="12" fill="{INK}">{s["bolus"]}<tspan fill="{META}"> U</tspan></text>'
        + "".join(f'<text x="{x}" y="{h-6}" text-anchor="{a}" font-size="12" fill="{c}">{t}</text>' for x, t, a, c in ((0, "11:30", "start", META), (xn/2, "1:00", "middle", META), (xn, "2:30", "middle", INK), (x1, "4:30", "end", META))) + '</svg>')
def e(s): return phone(head2(s) + chart3(s, MAIN - 99 - 6))
N.shoot("rd2", [("Quiet", d(Q2)), ("Quiet, Forecast on chart on", e(Q2)), ("Carbs needed in a round", d(B2)), ("Suggested bolus", d(S2))])

# Round 3 (2026-12-22): Forecast on chart on in every picture. The window switch is in the title bar; Basal is in the
# chart's delivery lane, with the boluses.
N.CSS += f""".bar .sw{{display:flex;background:{SURF};border-radius:10px;padding:3px;margin-left:auto;font-size:13px;font-weight:500;color:{META}}}.bar .sw b{{font-weight:500;width:40px;height:26px;display:grid;place-items:center;border-radius:7px}}.bar .sw .on{{background:{RULE};color:{INK}}}
.ob3 p{{height:28px;font-size:20px}}.ob3 i{{height:18px}}"""
BAR3 = f'<div class="sb"><span>2:30</span><span>100%</span></div><div class="bar">Now<div class="sw"><b class="on">3h</b><b>6h</b><b>12h</b><b>24h</b></div><div class="ib">{icon("gear")}</div></div>'
def head3(s):
    col = s.get("col", INK); ac = s.get("col", OK)
    ob = f'<div class="ob ob3"><i>On board</i><p>{icon("drop", 16, BLUE)}<span>{s["ob"]}</span><u>U</u></p><p>{icon("carbs", 16, MEAL)}<span>{s["cob"]}</span><u>g</u></p></div>'
    return f'<div class="h2"><div class="num" style="color:{col}">{s["n"]}{icon(s["a"], 40, ac, 2.6)}</div>{ob}</div><div class="ago">3 min ago</div>'
def chart4(s, h):
    svg = chart3(s, h); w, x1, y1 = 320, 286, h-44; low = s["lowv"]; lc = N.LOW if low < 70 else INK
    svg = svg.replace("</svg>", f'<text x="{x1}" y="{y1+14.5}" text-anchor="end" font-size="12" fill="{META}">Basal <tspan fill="{INK}">0.85 U/h</tspan></text></svg>')
    if low < 80:   # the label goes left of the ring, under the line and clear of the lane
        import re
        m = re.search(r'<circle cx="([\d.]+)" cy="([\d.]+)" r="5" fill="#0f0d0b"', svg); lx, ly = float(m.group(1)), float(m.group(2))
        svg = re.sub(r'<text x="[\d.]+" y="[\d.]+" text-anchor="middle" font-size="12" fill="[^"]+">Lowest .*?</text>', f'<text x="{lx-10}" y="{ly+13}" text-anchor="end" font-size="12" fill="{META}">Lowest <tspan fill="{lc}" font-weight="600" font-size="13">{s["low"]}</tspan></text>', svg)
        svg = svg.replace(f'r="5" fill="#0f0d0b" stroke="{INK}"', f'r="5" fill="#0f0d0b" stroke="{lc}"')
    return svg
def g(s):
    rows = s.get("rows", ""); qh = s.get("qh", 0)
    return f'<div class="ph">{BAR3}<div class="main">{head3(s) + chart4(s, MAIN - 99 - 6 - qh) + (f"""<div class="q">{rows}</div>""" if rows else "")}</div>{ACT}{NAV}</div>'
N.shoot("rd3", [("Quiet", g(Q2)), ("Carbs needed in a round", g(B2)), ("Suggested bolus", g(S2))])

# Round 4 (2026-12-22): the window switch is the chart's own foot, slim, straight under its times.
N.CSS += f""".sw4{{display:flex;background:{SURF};border-radius:10px;padding:3px;margin-top:6px;font-size:13px;font-weight:500;color:{META}}}.sw4 b{{font-weight:500;flex:1;height:24px;display:grid;place-items:center;border-radius:7px}}.sw4 .on{{background:{RULE};color:{INK}}}"""
SW4 = '<div class="sw4"><b class="on">3h</b><b>6h</b><b>12h</b><b>24h</b></div>'
def g4(s):
    rows = s.get("rows", ""); qh = s.get("qh", 0)
    return phone(head3(s) + chart4(s, MAIN - 99 - 6 - 36 - qh) + SW4 + (f'<div class="q">{rows}</div>' if rows else ""))
N.shoot("rd4", [("Quiet", g4(Q2)), ("Carbs needed in a round", g4(B2)), ("Suggested bolus", g4(S2))])

# Round 5 (2026-12-22): the window is one small button in the chart's own corner, by its times; a tap steps 3h, 6h, 12h, 24h.
def g5(s):
    rows = s.get("rows", ""); qh = s.get("qh", 0); h = MAIN - 99 - 6 - qh
    chip = f'<rect x="286" y="{h-25}" width="34" height="24" rx="8" fill="{RULE}"/><text x="303" y="{h-8.5}" text-anchor="middle" font-size="12.5" font-weight="600" fill="{INK}">3h</text></svg>'
    return phone(head3(s) + chart4(s, h).replace("</svg>", chip) + (f'<div class="q">{rows}</div>' if rows else ""))
N.shoot("rd5", [("Quiet", g5(Q2)), ("Carbs needed in a round", g5(B2)), ("Suggested bolus", g5(S2))])

# Round 6 (2026-12-22): the window row with no box of its own: plain labels under the chart's times, only the chosen one marked.
N.CSS += f""".sw6{{display:flex;justify-content:space-between;width:286px;margin-top:4px;font-size:13px;font-weight:500;color:{META}}}.sw6 b{{font-weight:500;width:44px;height:26px;display:grid;place-items:center;border-radius:13px}}.sw6 .on{{background:{RAIL};color:{INK}}}"""
SW6 = '<div class="sw6"><b class="on">3h</b><b>6h</b><b>12h</b><b>24h</b></div>'
def g6(s):
    rows = s.get("rows", ""); qh = s.get("qh", 0)
    return phone(head3(s) + chart4(s, MAIN - 99 - 6 - 30 - qh) + SW6 + (f'<div class="q">{rows}</div>' if rows else ""))
N.shoot("rd6", [("Quiet", g6(Q2)), ("Carbs needed in a round", g6(B2)), ("Suggested bolus", g6(S2))])

# Round 7 (2026-12-22): the lane. Basal is drawn, as the rate over time, with the boluses on it; its rate now is at the lane's end.
RATE = [0.85]*6 + [1.4]*8 + [0.85]*6 + [0.0]*6 + [0.85]*11
def lane(s, h, fc):
    import re
    w = 320; x1 = 286 if fc else w-58; xn = x1*.6 if fc else x1; y1 = h-44; X = lambda i: xn*i/36; top, bot = y1+3, y1+17
    svg = chart3(s, h) if fc else chart2(s, h)
    d = f"M0 {bot}" + "".join(f"L{X(i)} {bot-RATE[i]/1.6*14:.1f}L{X(i+1) if i < 36 else xn} {bot-RATE[i]/1.6*14:.1f}" for i in range(37)) + f"L{xn} {bot}Z"
    band = f'<path d="{d}" fill="{BLUE}" fill-opacity=".45"/>'
    svg = svg.replace(f'<circle cx="{X(9)}" cy="{y1+10}"', band + f'<circle cx="{X(9)}" cy="{y1+10}"', 1)
    svg = svg.replace(f'<text x="{X(28)+10}" y="{y1+14.5}" font-size="12"', f'<text x="{X(28)-10}" y="{y1+14.5}" text-anchor="end" font-size="12"')
    now = (f'<text x="{xn+12}" y="{y1+14.5}" font-size="12" fill="{META}">Basal <tspan fill="{INK}">0.85 U/h</tspan></text>' if fc else
           f'<text x="{w}" y="{y1+14.5}" text-anchor="end" font-size="12" fill="{INK}">0.85<tspan fill="{META}"> U/h</tspan></text><text x="{w}" y="{h-6}" text-anchor="end" font-size="12" fill="{META}">Basal</text>')
    return svg.replace("</svg>", now + "</svg>")
def g7(s, fc):
    return phone(head3(s) + lane(s, MAIN - 99 - 6 - 36, fc) + SW4)
N.shoot("rd7", [("Forecast on chart on", g7(Q2, True)), ("Forecast on chart off", g7(Q2, False))])

# Round 8 (2026-12-22): the lane redrawn as a track of its own, the same in both modes: boluses on the top row, basal's rate
# drawn on the bottom row, and "Basal" with its rate now at the track's end.
RATE8 = [0.85]*8 + [0.0]*5 + [0.85]*6 + [1.4]*9 + [0.85]*9
def chart8(s, h, fc, w=320):
    V = s["v"][:s.get("upto", 37)]; bto = s.get("bto", 36); k = f"e{h}{int(fc)}{len(V)}{bto}"; G = 34 if fc else (72 if s.get("chev") else 62); x1, y0, y1 = w-G, 14, h-76; xn = x1*.6 if fc else x1
    Y = lambda g: y1-(g-50)/170*(y1-y0); X = lambda i: xn*i/36; p = [(X(i), Y(g)) for i, g in enumerate(V)]
    st = lambda g, c: f'<stop offset="{(Y(g)-Y(220))/(Y(50)-Y(220)):.3f}" stop-color="{c}"/>'
    cv = f'<tspan dx="5" font-size="15" font-weight="400" fill="{META}">›</tspan>' if s.get("chev") else ""
    low = s["lowv"]; lc = N.LOW if low < 70 else INK; end = N.HIGH if V[-1] > 180 else OK
    o = (f'<svg width="{w}" height="{h}" style="display:block;margin-top:6px"><defs><linearGradient id="z{k}" gradientUnits="userSpaceOnUse" x1="0" x2="0" y1="{Y(220)}" y2="{Y(50)}">{st(181,N.HIGH)}{st(179,OK)}{st(71,OK)}{st(69,N.LOW)}</linearGradient><linearGradient id="f{k}" x2="0" y2="1"><stop stop-color="#7f9bbf" stop-opacity=".34"/><stop offset="1" stop-color="#7f9bbf" stop-opacity="0"/></linearGradient></defs>'
        + "".join(f'<path d="M0 {Y(g)}H{x1+6}" stroke="#7ec476" stroke-opacity=".6" stroke-width="1.5" stroke-dasharray="1 6" stroke-linecap="round"/><text x="{w}" y="{Y(g)+4}" text-anchor="end" font-size="12" fill="{META}">{g}</text>' for g in (180, 70))
        + f'<path d="{N.smooth(p)}L{p[-1][0]} {y1+4}L0 {y1+4}Z" fill="url(#f{k})"/><path d="{N.smooth(p)}" fill="none" stroke="url(#z{k})" stroke-width="3.5" stroke-linecap="round"/>')
    if s.get("noans"):
        o += f'<text x="{xn+14}" y="{Y(120)-8}" font-size="12" fill="{META}">Forecast</text><text x="{xn+14}" y="{Y(120)+10}" font-size="14" font-weight="600" fill="{N.AMBER}">{s["noans"]}{cv}</text>'
    elif fc:
        F = [V[-1] + (low-V[-1])*math.sin(math.pi*j/20) if j <= 10 else low + 20*((j-10)/14)**1.5 for j in range(25)]; fp = [(xn+(x1-xn)*j/24, Y(g)) for j, g in enumerate(F)]; lx, ly = fp[10]
        o += (f'<path d="{N.smooth(fp[6:])}" fill="none" stroke="{INK}" stroke-opacity=".55" stroke-width="2" stroke-dasharray="5 5" stroke-linecap="round"/><path d="{N.smooth(fp[:7])}" fill="none" stroke="{BLUE}" stroke-width="2.5" stroke-linecap="round"/>'
            + "".join(f'<circle cx="{fp[j][0]}" cy="{fp[j][1]}" r="4" fill="{BLUE}"/>' for j in (3, 6))
            + f'<circle cx="{lx}" cy="{ly}" r="5" fill="{N.CANVAS}" stroke="{lc}" stroke-width="2"/>'
            + (f'<text x="{lx}" y="{ly+19}" text-anchor="middle" font-size="12" fill="{META}">Lowest <tspan fill="{lc}" font-weight="600" font-size="13">{s["low"]}</tspan>{cv}</text>' if low < 80 else
               f'<text x="{lx}" y="{ly+22}" text-anchor="middle" font-size="12" fill="{META}">Lowest <tspan fill="{lc}" font-weight="600" font-size="13">{s["low"]}</tspan>{cv}</text>'))
    else:
        under = low < 70 or Y(low)-Y(180) < 48; vy = max(Y(low)+5, Y(70)+21) if low < 70 else min(max(Y(low)+5, Y(180)+20), Y(70)-14); wy = vy+15 if under else vy-17
        o += f'<circle cx="{x1+15}" cy="{Y(max(low, 50))}" r="4.5" fill="none" stroke="{lc}" stroke-width="2"/><text x="{w}" y="{wy}" text-anchor="end" font-size="12" fill="{META}">Lowest</text><text x="{w}" y="{vy}" text-anchor="end" font-size="15" font-weight="600" fill="{lc}">{s["low"]}{cv}</text>'
    o += f'<circle cx="{p[-1][0]}" cy="{p[-1][1]}" r="10" fill="{end}" opacity=".28"/><circle cx="{p[-1][0]}" cy="{p[-1][1]}" r="5.5" fill="#fff" stroke="{end}" stroke-width="3"/>'
    # the track: boluses above, basal's rate below
    by, base = y1+19, y1+54; R = lambda r: base - 1 - r/1.6*21
    step = f"M0 {R(RATE8[0])}" + "".join(f"L{X(i)} {R(RATE8[i])}L{min(X(i+1), xn)} {R(RATE8[i])}" for i in range(bto))
    o += (f'<path d="{step}L{X(bto)} {base}L0 {base}Z" fill="{BLUE}" fill-opacity=".3"/><path d="{step}" fill="none" stroke="{BLUE}" stroke-width="1.5" stroke-linejoin="round"/>'
        + (s["dots"](X, by) if s.get("dots") else f'<circle cx="{X(9)}" cy="{by}" r="4.5" fill="{BLUE}"/><circle cx="{X(28)}" cy="{by}" r="4.5" fill="{BLUE}"/><text x="{X(28)-10}" y="{by+4.5}" text-anchor="end" font-size="12" fill="{INK}">{s["bolus"]}<tspan fill="{META}"> U</tspan></text>'))
    tx, ta = (xn+12, "start") if fc else (w, "end")
    if bto == 36: o += f'<text x="{tx}" y="{by+4.5}" text-anchor="{ta}" font-size="12" fill="{META}">Basal</text><text x="{tx}" y="{base-1}" text-anchor="{ta}" font-size="12" fill="{INK}">0.85<tspan fill="{META}"> U/h</tspan></text>'
    T = ((0, "11:30", "start", META), (xn/2, "1:00", "middle", META), (xn, "2:30", "middle", INK), (x1, "4:30", "end", META)) if fc else ((0, "11:30", "start", META), (xn/3, "12:30", "middle", META), (xn*2/3, "1:30", "middle", META), (xn, "2:30", "end", INK))
    return o + "".join(f'<text x="{x}" y="{h-6}" text-anchor="{a}" font-size="12" fill="{c}">{t}</text>' for x, t, a, c in T) + '</svg>'
def g8(s, fc=True):
    rows = s.get("rows", ""); qh = s.get("qh", 0)
    return phone(head3(s) + chart8(s, MAIN - 99 - 6 - 36 - qh, fc) + SW4 + (f'<div class="q">{rows}</div>' if rows else ""))
N.shoot("rd8", [("Forecast on chart on", g8(Q2)), ("Forecast on chart off", g8(Q2, False)), ("Carbs needed in a round", g8(B2))])
N.shoot("rd9", [("Carbs needed in a round", g8(B2)), ("Suggested bolus", g8(S2))])

# Round 10 (2026-12-22): the request card. The X is in the card's corner, the action is a button like the screen's others,
# a warning looks like one, and the round's step says what it waits for and shows how far along it is.
N.CSS += f""".rq{{background:{SURF};border-radius:16px;margin-top:12px;overflow:hidden}}.rq .a{{position:relative;padding:12px 16px 14px}}.rq .a>i{{font-style:normal;display:block;font-size:13px;color:{META};line-height:16px}}
.rq .x{{position:absolute;right:0;top:0;width:44px;height:40px;display:grid;place-items:center}}.rq .r{{display:flex;align-items:center;gap:10px;margin-top:6px;height:44px}}.rq .r b{{white-space:nowrap;flex:none;font-size:28px;font-weight:600;line-height:44px}}.rq .r b u{{text-decoration:none;font-size:15px;font-weight:400;color:{META}}}
.rq .w{{display:flex;align-items:center;gap:5px;font-size:13px;font-weight:500;color:{N.LOW};background:{N.LOW}26;border-radius:8px;padding:0 8px;height:24px}}.rq .m{{white-space:nowrap;font-size:13px;line-height:16px;color:{META}}}.rq .m em{{font-style:normal;color:{INK}}}
.rq .go{{margin-left:auto;flex:none;height:44px;border-radius:12px;padding:0 22px;display:grid;place-items:center;font-size:16px;font-weight:600;background:#17393a;color:{MEAL}}}.rq .go.d{{background:#1e3257;color:{BLUE}}}
.rq .s{{border-top:1px solid {RULE};padding:11px 16px 14px}}.rq .s>i{{font-style:normal;display:flex;justify-content:space-between;font-size:12px;color:{META};line-height:15px}}.rq .s p{{display:flex;justify-content:space-between;align-items:baseline;font-size:16px;font-weight:500;line-height:22px;margin:3px 0 8px}}.rq .s p span{{font-size:13px;font-weight:400;color:{META}}}.rq .s p span em{{font-style:normal;color:{INK}}}
.rq .pg{{height:4px;border-radius:2px;background:{RULE}}}.rq .pg div{{height:4px;border-radius:2px;background:{INK}}}"""
WARN = f'<svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="{N.LOW}" stroke-width="2.6" stroke-linecap="round" stroke-linejoin="round"><path d="M12 3 2 20h20zM12 10v4M12 17.5v.1"/></svg>'
def ask10(t, n, u, more, go, cls=""):
    return f'<div class="a"><i>{t}</i><div class="x">{icon("x", 18, META)}</div><div class="r"><b>{n} <u>{u}</u></b>{more}<div class="go {cls}">{go}</div></div></div>'
STEP10 = '<div class="s"><i><span>Carb-rise test · Step 2 of 5</span><span>12 of 30 min</span></i><p>Waiting for steady glucose</p><div class="pg"><div style="width:40%"></div></div></div>'
def g10(s, rows, qh):
    return phone(head3(s) + chart8(s, MAIN - 99 - 6 - 36 - qh, True) + SW4 + f'<div class="rq">{rows}</div>')
N.shoot("rd10", [("Carbs needed in a round", g10(B2, ask10("Carbs needed", "15", "g", f'<span class="w">{WARN}Low in 25 min</span>', "Log") + STEP10, 12+92+76)),
                 ("Suggested bolus", g10(S2, ask10("Suggested bolus", "0.30", "U", '<span class="m">of <em>0.90 U</em><br>needed</span>', "Deliver", "d"), 12+92))])

# Round 11 (2026-12-22): under way, in the request card's place and shape: a pending pre-bolus, and a bolus going out.
N.CSS += f""".rq .a .pg{{margin-top:10px;height:8px;background:none;display:flex;gap:4px}}.rq .a .pg div{{background:{BLUE};height:8px;border-radius:4px;flex:none}}.rq .a .pg span{{flex:1;height:8px;border-radius:4px;background:{RULE};position:relative}}.rq .a .pg span::after{{content:"";position:absolute;right:2px;top:2px;width:4px;height:4px;border-radius:2px;background:{BLUE}}}.rq .e{{margin-left:auto;text-align:right;white-space:nowrap;font-size:13px;line-height:17px;color:{META}}}.rq .e em{{font-style:normal;color:{INK};font-size:17px;font-weight:600}}.btn.stop{{background:{N.LOW}26;color:{N.LOW}}}"""
BOL = f'<div class="btn p">{icon("drop", 22)}Bolus</div>'
def way11(t, n, u, more, pct, x=True):
    return f'<div class="a"><i>{t}</i>{f"""<div class="x">{icon("x", 18, META)}</div>""" if x else ""}<div class="r"><b>{n} <u>{u}</u></b><span class="e">{more}</span></div><div class="pg"><div style="width:{pct}%"></div><span></span></div></div>'
def g11(s, rows, btn):
    return g10(s, rows, 12+106).replace(BOL, btn)
N.shoot("rd11", [("Pre-bolus pending", g11(Q2, way11("Pre-bolus", "4.50", "U", "<em>18</em> of 30 min<br>sent 2:12 PM", 60), f'<div class="btn p">{icon("drop", 22)}Finish</div>')),
                 ("Bolus going out", g11(Q2, way11("Bolus", "1.25", "U", "of <em>6.70 U</em><br>delivered", 19, x=False), f'<div class="btn stop">{icon("x", 22, N.LOW)}Cancel bolus</div>'))])

# Round 12 (2026-12-22): one figure leads an under-way card, the dose. Its progress is the bar, with small words under it.
N.CSS += f""".rq .cap{{display:flex;justify-content:space-between;font-size:13px;line-height:16px;color:{META};margin-top:8px}}.rq .cap em{{font-style:normal;color:{INK}}}.rq .a.w12 .r{{height:38px;margin-top:4px}}.rq .a.w12 .r b{{line-height:38px}}.rq .a.w12 .pg{{margin-top:8px}}"""
def way12(t, n, u, left, right, pct, x=True):
    return f'<div class="a w12"><i>{t}</i>{f"""<div class="x">{icon("x", 18, META)}</div>""" if x else ""}<div class="r"><b>{n} <u>{u}</u></b></div><div class="pg"><div style="width:{pct}%"></div><span></span></div><div class="cap"><span>{left}</span><span>{right}</span></div></div>'
def g12(s, rows, btn): return g10(s, rows, 12+112).replace(BOL, btn)
N.shoot("rd12", [("Pre-bolus pending", g12(Q2, way12("Pre-bolus", "4.50", "U", "<em>18</em> of 30 min", "Sent 2:12 PM", 60), f'<div class="btn p">{icon("drop", 22)}Finish</div>')),
                 ("Bolus going out", g12(Q2, way12("Bolus", "6.70", "U", "<em>1.25 U</em> delivered", "", 19, x=False), f'<div class="btn stop">{icon("x", 22, N.LOW)}Cancel bolus</div>'))])

# Round 13 (2026-12-22): a pre-bolus has no clock to run down, so no bar: the dose, and how long ago it went.
N.CSS += f""".rq .a.w12{{height:120px;box-sizing:border-box;padding-bottom:0}}.rq .a.w13 .e em{{font-size:15px}}"""
def pre13(n, ago):
    return f'<div class="a w13"><i>Pre-bolus</i><div class="x">{icon("x", 18, META)}</div><div class="r"><b>{n} <u>U</u></b><span class="e" style="margin-right:4px">Sent <em>{ago}</em> ago</span></div></div>'
N.shoot("rd13", [("Pre-bolus pending", g10(Q2, pre13("4.50", "18 min"), 12+92).replace(BOL, f'<div class="btn p">{icon("drop", 22)}Finish</div>')),
                 ("Bolus going out", g10(Q2, way12("Bolus", "6.70", "U", "<em>1.25 U</em> delivered", "", 19, x=False), 12+120).replace(BOL, f'<div class="btn stop">{icon("x", 22, N.LOW)}Cancel bolus</div>'))])

# Round 14 (2026-12-22): the bolus card, shorter: the dose and "delivered" share a line, the bar closes the card.
N.CSS += f""".rq .a.w14{{height:100px;box-sizing:border-box;padding-bottom:0}}.rq .a.w14 .r{{height:38px;margin-top:4px}}.rq .a.w14 .r b{{line-height:38px}}.rq .a.w14 .pg{{margin-top:6px}}.rq .a.w14 .e em{{font-size:15px}}"""
def bol14(n, done, pct):
    return f'<div class="a w14"><i>Bolus</i><div class="r"><b>{n} <u>U</u></b><span class="e"><em>{done} U</em> delivered</span></div><div class="pg"><div style="width:{pct}%"></div><span></span></div></div>'
N.shoot("rd14", [("Pre-bolus pending", g10(Q2, pre13("4.50", "18 min"), 12+92).replace(BOL, f'<div class="btn p">{icon("drop", 22)}Finish</div>')),
                 ("Bolus going out", g10(Q2, bol14("6.70", "1.25", 19), 12+100).replace(BOL, f'<div class="btn stop">{icon("x", 22, N.LOW)}Cancel bolus</div>'))])

# Round 15 (2026-12-22): trouble. No reading, pump not connected, and a forecast with no answer.
def head15(s, kind):
    hd = head3(s)
    if kind == "noread":
        d = f'<span style="width:46px;height:9px;border-radius:5px;background:{N.AMBER}"></span>'
        hd = re.sub(r'<div class="num".*?</div><div class="ob', f'<div class="num" style="display:flex;align-items:center;gap:12px;height:76px">{d*2}</div><div class="ob', hd, flags=re.S).replace('<div class="ago">3 min ago</div>', f'<div class="ago" style="color:{N.AMBER}">No reading · 34 min</div>')
    if kind == "nopump":
        hd = re.sub(r'<div class="ob ob3">.*?</div></div><div class="ago"', f'<div class="ob ob3" style="color:{N.AMBER};font-size:15px;font-weight:600;line-height:20px;padding-top:20px;display:flex;align-items:center;gap:6px;width:auto"><span style="width:84px">Pump not connected</span>{icon("chev", 20, N.AMBER, 2.4)}</div></div><div class="ago"', hd, flags=re.S)
    return hd
def g15(s, kind): return phone(head15(s, kind) + chart8(s, MAIN - 99 - 6 - 36, True) + SW4)
N.shoot("rd15", [("No reading", g15(dict(Q2, upto=30, noans="No reading"), "noread")), ("Pump not connected", g15(dict(Q2, bto=31, noans="No answer"), "nopump")), ("Forecast paused", g15(dict(Q2, noans="Paused"), ""))])

# Round 16 (2026-12-22): a round on its own, in the same card: a step that waits, and steps that ask something of him.
N.CSS += f""".rq .a.w16 .r b{{font-size:20px}}.rq .a.w16 .pg{{height:4px;margin-top:2px}}.rq .a.w16 .pg div,.rq .a.w16 .pg span{{height:4px}}.rq .a.w16 .pg div{{background:{INK}}}.rq .a.w16 .pg span::after{{display:none}}.rq .tag{{font-size:12px;color:{META};border:1px solid {RULE};border-radius:8px;padding:0 8px;height:24px;display:grid;place-items:center}}"""
def rnd16(n, text, right="", pct=None):
    bar = f'<div class="pg"><div style="width:{pct}%"></div><span></span></div>' if pct is not None else ""
    return f'<div class="a w16"><i>Carb-rise test · Step {n} of 5</i><div class="x">{icon("x", 18, META)}</div><div class="r"><b>{text}</b>{right}</div>{bar}</div>'
N.shoot("rd16", [("Step 1: asks, on the pump", g10(Q2, rnd16(1, "Turn Control-IQ off", '<span class="tag" style="margin-left:auto;margin-right:4px">On pump</span>'), 12+92)),
                 ("Step 2: waits", g10(Q2, rnd16(2, "Waiting for steady glucose", "", 40).replace('</span></div></div>', '</span></div><div class="cap" style="margin-top:6px"><span><em>12</em> of 30 min</span></div></div>').replace('class="a w16"', 'class="a w16" style="height:114px;box-sizing:border-box;padding-bottom:0"'), 12+114)),
                 ("Step 3: asks", g10(Q2, rnd16(3, "Eat 15 g now", '<div class="go">Done</div>'), 12+92))])

# Round 17 (2026-12-22): a tap on Lowest opens the Forecast page; a chevron beside it says so.
C17 = dict(Q2, chev=1)
N.shoot("rd17", [("Forecast on chart on", g8(C17)), ("Forecast on chart off", g8(C17, False)), ("Forecast paused", g8(dict(C17, noans="Paused")))])

# The lock's pictures (2026-12-22): every state, as settled element by element above.
for _s in (Q2, B2, S2): _s["chev"] = 1
FIN = f'<div class="btn p">{icon("drop", 22)}Finish</div>'; STOP = f'<div class="btn stop">{icon("x", 22, N.LOW)}Cancel bolus</div>'; CV = f' <span style="color:{META};font-weight:400">›</span>'
N.shoot("lock-a", [("Quiet", g8(Q2)), ("Quiet, Forecast on chart off", g8(Q2, False)),
                   ("Carbs needed in a round", g10(B2, ask10("Carbs needed", "15", "g", f'<span class="w">{WARN}Low in 25 min ›</span>', "Log") + STEP10, 12+92+76)),
                   ("Suggested bolus", g10(S2, ask10("Suggested bolus", "0.30", "U", f'<span class="m">of <em>0.90 U</em><br>needed{CV}</span>', "Deliver", "d"), 12+92))])
N.shoot("lock-b", [("Pre-bolus pending", g10(Q2, pre13("4.50", "18 min"), 12+92).replace(BOL, FIN)), ("Bolus going out", g10(Q2, bol14("6.70", "1.25", 19), 12+100).replace(BOL, STOP)),
                   ("Round, step 1", g10(Q2, rnd16(1, "Turn Control-IQ off", '<span class="tag" style="margin-left:auto;margin-right:4px">On pump</span>'), 12+92)),
                   ("Round, step 3", g10(Q2, rnd16(3, "Eat 15 g now", '<div class="go">Done</div>'), 12+92))])
N.shoot("lock-c", [("No reading", g15(dict(Q2, upto=30, noans="No reading"), "noread")), ("Pump not connected", g15(dict(Q2, bto=31, noans="No answer"), "nopump")), ("Forecast paused", g15(dict(Q2, noans="Paused"), ""))])

# Gutter round (2026-12-22): keep the buttons from jumping when a card appears. A: a fixed slot for the card, quiet when empty. B: switch and buttons pinned, the card between the chart and the switch.
N.CSS += f""".rq .a.q0{{background:none;border:1px solid {RULE};height:92px;box-sizing:border-box;display:flex;align-items:center;justify-content:center}}.rq .a.q0 i{{position:static;color:{META};font-size:14px}}.rq.up{{margin-top:6px;margin-bottom:0}}"""
QUIET0 = '<div class="a q0"><i>Nothing needed</i></div>'
SUG = ask10("Suggested bolus", "0.30", "U", '<span class="m">of <em>0.90 U</em><br>needed</span>', "Deliver", "d")
S17 = dict(S2, chev=1)
def gB(s, rows, qh): return phone(head3(s) + chart8(s, MAIN - 99 - 6 - 36 - qh, True) + f'<div class="rq up">{rows}</div>' + SW4)
N.shoot("gut1", [("A. Fixed slot, quiet", g10(C17, QUIET0, 12+92)), ("A. Fixed slot, suggestion", g10(S17, SUG, 12+92)),
                 ("B. Pinned controls, quiet", g8(C17)), ("B. Pinned controls, suggestion", gB(S17, SUG, 12+92))])

# Dots round (2026-12-22): boluses close together pile into a smear on real data. Today, A: neighbours merge into one pill with their total, B: thin bars sized by amount.
BOLS = [(7, 2.1), (8.5, 0.6), (11, 0.4), (31.5, 0.3), (32.7, 0.3), (33.9, 0.3), (35.2, 0.3)]
LBL = lambda x, y, t, a="end": f'<text x="{x}" y="{y}" text-anchor="{a}" font-size="12" fill="{INK}">{t}<tspan fill="{META}"> U</tspan></text>'
def dots0(X, by): return "".join(f'<circle cx="{X(i)}" cy="{by}" r="4.5" fill="{BLUE}"/>' for i, _ in BOLS) + LBL(X(35.2)+4, by-9, "0.30")
def dotsA(X, by):
    groups = []
    for i, u in BOLS:
        if groups and X(i) - X(groups[-1][-1][0]) < 12: groups[-1].append((i, u))
        else: groups.append([(i, u)])
    o = "".join(f'<rect x="{X(g[0][0])-4.5}" y="{by-4.5}" width="{X(g[-1][0])-X(g[0][0])+9}" height="9" rx="4.5" fill="{BLUE}"/>' for g in groups)
    return o + LBL(X(groups[-1][0][0])-10, by+4.5, f"{sum(u for _, u in groups[-1]):.2f}")
def dotsB(X, by): return "".join(f'<rect x="{X(i)-1.5}" y="{by+5-(4+u/2.1*10)}" width="3" height="{4+u/2.1*10}" rx="1.5" fill="{BLUE}"/>' for i, u in BOLS) + LBL(X(31.5)-7, by+4.5, "0.30")
D17 = dict(C17, bolus="0.30")
N.shoot("dots1", [("Today", g8(dict(D17, dots=dots0))), ("A. Neighbours merge, total shown", g8(dict(D17, dots=dotsA))), ("B. Thin bars sized by amount", g8(dict(D17, dots=dotsB)))])

# Lock sheet d (2026-12-22): the fixed slot, and bolus dots that merge with their neighbours and show the total.
N.shoot("lock-d", [("Quiet", g10(dict(C17, dots=dotsA), QUIET0, 12+92)), ("Suggested bolus", g10(dict(S17, dots=dotsA), SUG, 12+92))])

# Slot round 2 (2026-12-22): two things at once must not move the screen either. A: the slot holds one thing in full and the next as one slim line. B: the slot is always tall enough for two.
N.CSS += f""".rq .f{{border-top:1px solid {RULE};height:31px;display:flex;justify-content:space-between;align-items:center;padding:0 16px;font-size:13px;color:{META}}}.rq .f em{{font-style:normal;color:{INK}}}.rq.fx{{display:flex;flex-direction:column;justify-content:center}}"""
CARB = ask10("Carbs needed", "15", "g", f'<span class="w">{WARN}Low in 25 min</span>', "Log")
RND = rnd16(2, "Waiting for steady glucose", "", 40).replace("Step 2 of 5</i>", "Step 2 of 5 · 12 of 30 min</i>")
LINE = '<div class="f"><span>Carb-rise test · <em>Step 2 of 5</em></span><span><em>12</em> of 30 min</span></div>'
def gH(s, rows, H): return phone(head3(s) + chart8(s, MAIN - 99 - 6 - 36 - 12 - H, True) + SW4 + f'<div class="rq fx" style="height:{H}px">{rows}</div>')
B17 = dict(B2, chev=1, rows="", qh=0)
N.shoot("slot2", [("A. One thing + a slim line: round alone", gH(C17, RND, 124)), ("A. Carbs needed arrives", gH(B17, CARB + LINE, 124)),
                  ("B. Room for two: round alone", gH(C17, RND, 168)), ("B. Carbs needed arrives", gH(B17, CARB + STEP10, 168))])

# Slot round 3 (2026-12-22): the slim line at a full 48 dp touch target, with tap-to-swap, beside room for two.
N.CSS += f""".rq .f.t{{height:47px;font-size:14px}}.rq .f.t.lo{{color:{N.LOW}}}.rq .f.t.lo em{{color:{N.LOW};font-weight:600}}.rq .f.t svg{{margin-left:8px;vertical-align:-3px}}"""
UP = f'<svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="{META}" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round"><path d="m6 15 6-6 6 6"/></svg>'
LINE48 = f'<div class="f t"><span>Carb-rise test · <em>Step 2</em></span><span><em>12</em> of 30 min{UP}</span></div>'
CARB48 = f'<div class="f t lo"><span>{WARN} Carbs needed · <em>15 g</em></span><span>Low in 25 min{UP}</span></div>'
N.shoot("slot3", [("A. Round alone", gH(C17, RND, 140)), ("A. Carbs needed arrives", gH(B17, CARB + LINE48, 140)), ("A. After tapping the line", gH(B17, RND + CARB48, 140)),
                  ("B. Round alone", gH(C17, RND, 168)), ("B. Carbs needed arrives", gH(B17, CARB + STEP10, 168))])

# Slot round 4 (2026-12-22): what a tap on the line does. A: swaps the two. B: opens a list of everything queued, each in full.
MORE = f'<div class="f t"><span>Pre-bolus · <em>4.50 U</em></span><span><em>2</em> more{UP.replace("m6 15 6-6 6 6", "m9 6 6 6-6 6")}</span></div>'
N.CSS += f""".sheet2 .ql{{padding:6px 16px 20px}}.sheet2 .ql h4{{font-size:17px;font-weight:600;margin:4px 4px 2px}}.sheet2 .ql .rq{{background:{N.RAIL if hasattr(N, "RAIL") else "#2a2622"};margin-top:10px}}"""
def lst(back, parts): return back[:-6] + f'<div class="over"></div><div class="sheet2"><div class="hd"></div><div class="ql"><h4>Asked and under way</h4>' + "".join(f'<div class="rq">{p}</div>' for p in parts) + '</div></div></div>'
BACK3 = gH(B17, CARB + MORE, 140)
N.shoot("slot4", [("A. Swap: two things", gH(B17, CARB + LINE48, 140)), ("A. Swap: after tapping the line", gH(B17, RND + CARB48, 140)),
                  ("B. List: three things", BACK3), ("B. List: after tapping the line", lst(BACK3, [CARB, pre13("4.50", "18 min"), RND]))])

# Quiet slot round (2026-12-22): the empty "Nothing needed" box feels dead on the phone. A: the quiet slot holds the pump's status, no box. B: no slot when quiet, the chart takes the room.
N.CSS += f""".rq.pl{{background:none}}.rq .ps{{display:flex;justify-content:space-between;padding:0 4px}}.rq .ps div{{flex:1}}.rq .ps i{{font-style:normal;display:block;font-size:13px;color:{META};line-height:18px}}.rq .ps b{{font-size:22px;font-weight:600;line-height:30px}}.rq .ps b u{{text-decoration:none;font-size:14px;font-weight:400;color:{META}}}"""
PS = '<div class="ps"><div><i>Control-IQ</i><b>On</b></div><div><i>Insulin left</i><b>142 <u>U</u></b></div><div><i>Battery</i><b>78 <u>%</u></b></div></div>'
def gP(s): return gH(s, PS, 140).replace('class="rq fx"', 'class="rq fx pl"')
def gT(s, rows=""): return phone(head3(s) + chart8(s, MAIN - 99 - 6 - 36 - (12 + 140 if rows else 0), True) + SW4 + (f'<div class="rq fx" style="height:140px">{rows}</div>' if rows else ""))
N.shoot("quiet2", [("A. Pump status: quiet", gP(C17)), ("A. Pump status: suggestion", gH(S17, SUG, 140)),
                   ("B. Tall chart: quiet", gT(C17)), ("B. Tall chart: suggestion", gT(S17, SUG))])

# Quiet slot round 2 (2026-12-22): the quiet slot says why nothing is needed, from the forecast and the last bolus. Beside the tall chart.
N.CSS += f""".rq .ps b s{{text-decoration:none;display:block;font-size:13px;font-weight:400;color:{META};line-height:17px}}.rq .why{{font-size:13px;color:{META};padding:0 4px 10px}}"""
WHY = '<div class="why">Nothing needed</div><div class="ps"><div><i>Lowest</i><b>104<s>in 45 min</s></b></div><div><i>Bolus needed</i><b>0 <u>U</u><s>2.45 U acting</s></b></div><div><i>Last bolus</i><b>3.15 <u>U</u><s>25 min ago</s></b></div></div>'
def gW(s): return gH(s, WHY, 140).replace('class="rq fx"', 'class="rq fx pl"')
N.shoot("quiet3", [("C. Says why: quiet", gW(C17)), ("C. Says why: suggestion", gH(S17, SUG, 140)),
                   ("B. Tall chart: quiet", gT(C17)), ("B. Tall chart: suggestion", gT(S17, SUG))])

# Quiet slot round 3 (2026-12-22): "says why", drawn properly. Three takes on the same quiet view.
TICK = f'<svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="#8fd28a" stroke-width="2.6" stroke-linecap="round" stroke-linejoin="round" style="vertical-align:-3px;margin-right:6px"><path d="m5 12.5 4.5 4.5L19 7.5"/></svg>'
N.CSS += f""".rq .qh{{font-size:13px;line-height:16px;color:{META};padding:0 16px}}.rq .c3{{display:grid;grid-template-columns:1fr 1fr 1fr;margin-top:10px}}.rq .c3 div{{padding:0 0 0 16px;border-left:1px solid {RULE}}}.rq .c3 div:first-child{{border-left:0}}.rq .c3 i{{font-style:normal;display:block;font-size:12px;line-height:15px;color:{META}}}.rq .c3 b{{display:block;font-size:22px;font-weight:600;line-height:30px;white-space:nowrap}}.rq .c3 b u{{text-decoration:none;font-size:12px;font-weight:400;color:{META}}}.rq .c3 s{{text-decoration:none;display:block;font-size:12px;line-height:15px;color:{META};white-space:nowrap}}
.rq .r2{{display:flex;justify-content:space-between;align-items:baseline;padding:0 16px;height:34px;line-height:34px;font-size:14px;color:{META}}}.rq .r2+.r2{{border-top:1px solid {RULE}}}.rq .r2 b{{font-size:16px;font-weight:600;color:{INK}}}.rq .r2 b u{{text-decoration:none;font-size:13px;font-weight:400;color:{META}}}.rq .r2 em{{font-style:normal;color:{META};font-size:13px;margin-left:8px}}
.rq .big{{padding:0 16px;font-size:20px;font-weight:600;line-height:26px}}.rq .sen{{padding:6px 16px 0;font-size:14px;line-height:20px;color:{META}}}.rq .sen em{{font-style:normal;color:{INK}}}"""
QW1 = f'<div class="qh">{TICK}Nothing needed</div><div class="c3"><div><i>Forecast low</i><b>104 <u>mg/dL</u></b><s>in 45 min</s></div><div><i>Needed</i><b>0 <u>U</u></b><s>2.45 U on board</s></div><div><i>Last bolus</i><b>3.15 <u>U</u></b><s>25 min ago</s></div></div>'
QW2 = f'<div class="qh" style="padding-bottom:6px">{TICK}Nothing needed</div><div class="r2"><span>Forecast low</span><span><b>104 <u>mg/dL</u></b><em>in 45 min</em></span></div><div class="r2"><span>Bolus needed</span><span><b>0 <u>U</u></b><em>2.45 U acting</em></span></div><div class="r2"><span>Last bolus</span><span><b>3.15 <u>U</u></b><em>25 min ago</em></span></div>'
QW3 = f'<div class="big">{TICK}Nothing needed</div><div class="sen">Forecast stays above <em>104 mg/dL</em>, with <em>2.45 U</em> still acting.<br>Last bolus <em>3.15 U</em>, 25 min ago.</div>'
N.shoot("quiet4", [("C1. Three columns", gH(C17, QW1, 140)), ("C2. Three rows", gH(C17, QW2, 140)), ("C3. A sentence", gH(C17, QW3, 140))])

# Quiet slot round 4 (2026-12-22): C2's "Nothing needed" line at the top of the card, over C1's three columns.
N.CSS += f""".rq.tp{{justify-content:flex-start}}.rq.tp .qh{{padding-top:14px}}.rq.tp .c3{{margin-top:14px}}"""
QW4 = QW1
N.shoot("quiet5", [("Quiet", gH(C17, QW4, 140).replace('class="rq fx"', 'class="rq fx tp"')), ("Suggestion", gH(S17, SUG, 140))])

# No-answer slot (2026-12-22): what the slot says when the Forecast has no answer. Today it is an empty gap.
NA_S = dict(Q2, bto=31, noans="No answer")
def gN(rows): return phone(head15(NA_S, "nopump") + chart8(NA_S, MAIN - 99 - 6 - 36 - 12 - 140, True) + SW4 + f'<div class="rq fx tp" style="height:140px{"" if rows else ";background:none;border:0"}">{rows}</div>')
DASH = f'<svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="{N.AMBER}" stroke-width="2.6" stroke-linecap="round" style="vertical-align:-3px;margin-right:6px"><path d="M6 12h12"/></svg>'
NA1 = f'<div class="qh">{DASH}No answer</div><div class="c3" style="grid-template-columns:1.25fr 1fr 1fr"><div><i>Pump</i><b style="font-size:14px;color:{N.AMBER}">Not connected</b><s>for 4 min</s></div><div><i>Reading</i><b>142 <u>mg/dL</u></b><s>3 min ago</s></div><div><i>Last bolus</i><b>3.15 <u>U</u></b><s>25 min ago</s></div></div>'
N.shoot("noans1", [("A. Empty (today)", gN("")), ("B. Says why", gN(NA1))])
