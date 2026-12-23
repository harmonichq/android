"""Tuning rounds (#222 to #225): the lock pictures of docs/design/tuning-rounds.md, at 360 dp. Every value is made up.
The Now of #238 is copied from that branch's redesign.py, as locked 2026-12-22, until it is on main.
Usage: python3 rounds.py <output folder> [image ...]; KEEP=1 also leaves the HTML, for ui-craft's precheck."""
import math, os, subprocess, sys
from statistics import NormalDist
OUT, WANT = sys.argv[1], sys.argv[2:]; sys.argv = [sys.argv[0], "-"]   # now.py draws its own sheets when imported: none of them
import now as N
from now import icon, INK, META, RULE, SURF, RAIL, BLUE, ONBLUE, OK, MEAL, AMBER, CANVAS, LOW, HIGH
BETTER = "#7fb78a"
N.I["devices"] = N.I["pump"]; N.I["chev"] = '<path d="M9 6l6 6-6 6"/>'; N.I["flat"] = '<path d="M4 12h16M14 6l6 6-6 6"/>'; N.I["down"] = '<path d="M6 6l12 12M8 18h10V8"/>'
CSS = N.CSS + f"""body{{background:#fff}}.wrap{{display:inline-block;padding:28px 36px 36px}}.cols{{display:flex;gap:40px}}.big{{font:600 30px/38px Inter;color:#15161a;margin-bottom:18px;height:38px;white-space:nowrap}}.mid2{{font:500 19px/26px Inter;color:#15161a;text-align:center;margin-bottom:14px;height:26px;white-space:nowrap}}
.h2{{display:flex;justify-content:space-between;align-items:flex-start}}.ob{{padding-top:2px;width:112px}}.ob i{{font-style:normal;display:block;font-size:12px;color:{META};height:18px;line-height:14px}}.ob p{{display:flex;align-items:center;gap:8px;height:28px;font-size:20px;font-weight:600}}.ob u{{text-decoration:none;font-size:13px;font-weight:400;color:{META};margin-left:-3px}}
.sw4{{display:flex;background:{SURF};border-radius:10px;padding:3px;margin-top:6px;font-size:13px;font-weight:500;color:{META}}}.sw4 b{{font-weight:500;flex:1;height:24px;display:grid;place-items:center;border-radius:7px}}.sw4 .on{{background:{RULE};color:{INK}}}
.rq{{background:{SURF};border-radius:16px;margin-top:12px}}.rq .a{{position:relative;padding:12px 16px 14px}}.rq .a>i{{font-style:normal;display:block;font-size:13px;color:{META};line-height:16px}}.rq .x{{position:absolute;right:0;top:0;width:44px;height:40px;display:grid;place-items:center}}
.rq .r{{display:flex;align-items:center;gap:10px;margin-top:6px;height:44px}}.rq .r b{{white-space:nowrap;font-size:20px;font-weight:600}}.rq .r b.n{{font-size:28px;flex:none}}.rq .r b.n u{{text-decoration:none;font-size:15px;font-weight:400;color:{META}}}.rq .m{{white-space:nowrap;font-size:13px;line-height:16px;color:{META}}}.rq .m em{{font-style:normal;color:{INK}}}.rq .a+.a{{border-top:1px solid {RULE}}}.rq .rp{{display:flex;align-items:center;height:44px;margin:6px 0 -10px;border-top:1px solid {RULE};font-size:15px}}.rq .rp span{{flex:1}}.rq .rp em{{font-style:normal;color:{META};margin-right:6px}}.rq .go{{margin-left:auto;height:44px;border-radius:12px;padding:0 22px;display:grid;place-items:center;font-size:16px;font-weight:600;background:#1e3257;color:{BLUE}}}
.rq .tag{{margin-left:auto;margin-right:4px;font-size:12px;color:{META};border:1px solid {RULE};border-radius:8px;padding:0 8px;height:24px;display:grid;place-items:center}}.rq .pg{{height:4px;border-radius:2px;background:{RULE};margin-top:2px}}.rq .pg div{{height:4px;border-radius:2px;background:{INK}}}.rq .cap2{{font-size:13px;line-height:16px;color:{META};margin-top:8px}}.rq .cap2 em{{font-style:normal;color:{INK}}}
.sheet2{{padding:0 20px 24px;display:block}}.f{{display:flex;align-items:center;justify-content:space-between;min-height:51px;padding:5px 0;font-size:15px;color:{META}}}.f+.f{{border-top:1px solid {RULE}}}.f b{{font-size:17px;font-weight:500;color:{INK};text-align:right;max-width:215px;line-height:21px}}.f.am,.f.am b{{color:{AMBER}}}
.sg{{display:flex;background:{RAIL};border-radius:12px;padding:3px}}.sg span{{height:40px;padding:0 13px;min-width:50px;display:grid;place-items:center;border-radius:9px;font-size:15px;font-weight:500;color:{META};white-space:nowrap}}.sg .on{{background:{RULE};color:{INK}}}.full{{height:56px;border-radius:16px;background:{BLUE};color:{ONBLUE};font-size:17px;font-weight:600;display:grid;place-items:center;margin-top:16px}}
.vd{{font-size:28px;font-weight:600;line-height:36px;margin:2px 0 8px}}.fg{{display:flex;gap:24px;margin:8px 0 6px}}.fg i{{font-style:normal;font-size:12px;color:{META};display:block}}.fg b{{font-size:18px;font-weight:600;white-space:nowrap}}.fg u,.tc u{{text-decoration:none;font-size:13px;font-weight:400;color:{META}}}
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
BADGE = f'<b data-value style="position:absolute;right:8px;top:0;min-width:16px;height:16px;border-radius:8px;background:{META};color:{CANVAS};font:600 11px/16px Inter;text-align:center">1</b>'
def nav(on, badge=False): return '<div class="nav">' + "".join(f'<div class="{"on" if n == on else ""}"><span style="position:relative">{icon(n)}{BADGE if badge and n == "now" else ""}</span>{n.title()}</div>' for n in ("now", "day", "insights", "overview", "devices")) + '</div>'
S = {   # one made-up moment each: time, glucose, arrow, on board, carbs on board, chart
    "bed":  dict(t="10:32", v=FLAT, a="flat", ob="0.00", cob="0", low=109, times=("7:32", "8:32", "9:32", "10:32")),
    "high": dict(t="10:32", v=UP, a="flat", ob="0.10", cob="0", low=221, times=("7:32", "8:32", "9:32", "10:32")),
    "night":dict(t="3:02", v=FLAT, a="flat", ob="0.00", cob="0", low=110, times=("12:02", "1:02", "2:02", "3:02")),
    "low":  dict(t="4:12", v=DIP, a="down", ob="0.60", cob="0", low=58, times=("1:12", "2:12", "3:12", "4:12")),
    "dawn": dict(t="7:10", v=[v+2 for v in FLAT], a="flat", ob="0.00", cob="0", low=112, times=("4:10", "5:10", "6:10", "7:10")),
    "after":dict(t="5:52", v=[v+13 for v in FLAT], a="flat", ob="0.00", cob="0", low=121, times=("2:52", "3:52", "4:52", "5:52")),
    "ratio":dict(t="2:40", v=FLAT, a="flat", ob="0.00", cob="0", low=111, times=("11:40", "12:40", "1:40", "2:40"))}
WAITS = 'class="pg"'
def now(s, card="", ch=0, float_=""):
    s = S[s]; g = round(s["v"][-1]); col = HIGH if g > 180 else LOW if g < 70 else INK; ac = col if col != INK else OK
    head = (f'<div class="h2"><div class="num" style="color:{col}">{g}{icon(s["a"], 40, ac, 2.6)}</div><div class="ob"><i>On board</i><p>{icon("drop", 16, BLUE)}<span>{s["ob"]}</span><u>U</u></p><p>{icon("carbs", 16, MEAL)}<span>{s["cob"]}</span><u>g</u></p></div></div><div class="ago">2 min ago</div>')
    c = f'<div class="rq">{card}</div>' if card else ""
    m = " · Step " in card; run = m and "Turn Control-IQ on" not in card; two = lambda t, on: f'<span style="line-height:19px">{t}<small style="display:block;font-size:12px;line-height:15px;font-weight:500">Ends round</small></span>' if on else t
    act = f'<div class="act"><div class="btn p" role="button" data-primary>{icon("drop", 22)}{two("Bolus", run and "Bolus " not in card)}</div><div class="btn" style="background:{RAIL}">{icon("carbs", 22, MEAL)}{two("Log carbs", run)}</div></div>'
    return (f'<div class="ph">{sb(s["t"])}<div class="bar">Now<div class="ib">{icon("gear")}</div></div><div class="main">{head}{chart(s["v"], 530-99-6-36-(ch+12 if card else 0), s["times"], s["low"])}<div class="sw4"><b class="on">3h</b><b>6h</b><b>12h</b><b>24h</b></div>{c}</div>{act}{nav("now", m and WAITS not in card)}{float_}</div>')
X = f'<div class="x">{icon("x", 18, META)}</div>'; PUMP = '<span class="tag">On pump</span>'; TAPB = f'<span class="tag" style="display:flex;align-items:center;gap:4px;white-space:nowrap">{icon("drop", 12, BLUE)}Bolus</span>'
def step(name, n, of, text, right="", pct=None, cap=""):
    bar = f'<div class="pg"><div style="width:{pct}%"></div></div><div class="cap2">{cap}</div>' if pct is not None else ""
    return f'<div class="a"><i>{name} · Step {n} of {of}</i>{X}<div class="r"><b>{text}</b>{right}</div>{bar}</div>'
def offer(name, text, low=""): return f'<div class="a"><i>{name}</i>{X}<div class="r"><b>{text}</b><div class="go" role="button">Start</div></div>{low and f"""<div class="cap2">{low}</div>"""}</div>'
def note(title, text, *acts):
    return f'<div class="nt"><div class="o"><s>{icon("drop", 12, ONBLUE)}</s>Harmonic · now</div><div class="h">{title}</div><div class="p">{"".join(f"<div>{l}</div>" for l in text.split("<br>"))}</div>{acts and f"""<div class="k">{"".join(f"<span>{a}</span>" for a in acts)}</div>""" or ""}</div>'
def lockscreen(t, n): return f'<div class="ph" style="background:#16130f"><div class="sb"><span></span><span>84%</span></div><div style="text-align:center;font-size:72px;font-weight:300;margin:70px 0 40px;letter-spacing:-.02em">{t}</div><div style="margin:0 10px">{n}</div></div>'
seg = lambda words, on: '<div class="sg">' + "".join(f'<span class="{"on" if i == on else ""}">{w}</span>' for i, w in enumerate(words)) + '</div>'
row = lambda l, v, am=False: f'<div class="f{" am" if am else ""}"><span>{l}</span>{v if v.startswith("<div") else f"<b>{v}</b>"}</div>'
panel = lambda behind, title, body, btn, off=False: behind[:-6] + f'<div class="over"></div><div class="sheet2" data-screen="{title}, {btn}"><div class="hd"></div><h3>{title}</h3>{body}<div class="full" role="button" {"aria-disabled=true style=background:"+RAIL+";color:#7d746a" if off else "data-primary"}>{btn}</div></div></div>'
def sw(on): return f'<i style="width:52px;height:32px;border-radius:16px;background:{BLUE if on else RAIL};{"" if on else f"box-shadow:inset 0 0 0 2px {RULE};"}position:relative;display:inline-block"><i style="position:absolute;top:{4 if on else 8}px;{"right:4px" if on else "left:8px"};width:{24 if on else 16}px;height:{24 if on else 16}px;border-radius:12px;background:{ONBLUE if on else META}"></i></i>'
HEADS = lambda n: f'<div style="position:absolute;left:8px;right:8px;top:36px;filter:drop-shadow(0 8px 18px #000c)">{n}</div>'
STK = 800
# The band: blue is what was measured, the pump's value a white line in the middle, 60 % either way, on every card, page and report.
CSS += f""".vd{{font-size:28px;font-weight:600;line-height:36px;margin:2px 0 6px}}.fg{{display:flex;justify-content:space-between;margin:6px 0 12px}}.fg i{{font-style:normal;font-size:12px;color:{META};display:block}}.fg b{{font-size:18px;font-weight:600;white-space:nowrap}}.fg u{{text-decoration:none;font-size:13px;font-weight:400;color:{META}}}.bn{{display:flex;justify-content:space-between;font-size:15px;line-height:20px;margin-bottom:8px}}.bn span{{color:{META}}}
.k8{{background:{SURF};border-radius:16px;margin-bottom:12px;padding:14px 16px}}.k8 u{{text-decoration:none;font-size:13px;font-weight:400;color:{META}}}.k8 .top{{display:flex;align-items:center;height:36px;gap:10px;margin-right:-4px}}.k8 .top h4{{font-size:17px;font-weight:600;flex:1;white-space:nowrap}}.go7{{height:36px;border-radius:18px;padding:0 16px;white-space:nowrap;display:grid;place-items:center;font-size:15px;font-weight:600;background:#2f4058;color:{BLUE}}}
.m7{{display:flex;align-items:baseline;gap:6px;font-size:20px;line-height:26px;font-weight:600;margin-top:2px;white-space:nowrap}}.sug{{display:flex;justify-content:space-between;align-items:baseline;border-top:1px solid {RULE};margin-top:8px;padding-top:9px;font-size:15px;color:{BLUE}}}.sug b{{font-size:20px;font-weight:600}}.sug em{{font-style:normal;color:{INK}}}
.k8 .two{{display:flex;justify-content:space-between}}.k8 .two i{{font-style:normal;display:block;font-size:13px;line-height:17px;color:{META}}}.k8 .two b{{font-size:22px;line-height:28px;font-weight:600;white-space:nowrap}}
.k8 .lx{{display:flex;align-items:center;min-height:56px;border-top:1px solid {RULE};font-size:15px;line-height:19px}}.k8 .lx>span{{flex:1}}.k8 .lx small{{display:block;font-size:13px;line-height:17px;color:{META}}}.k8 .rd{{min-height:44px}}.k8 .rd em,.k8 .hr em{{font-style:normal;width:44px;text-align:right;color:{META}}}.k8 .rd b,.k8 .hr b{{font-weight:500;width:62px;text-align:right}}.k8 .rd .cv{{width:24px;display:flex;justify-content:flex-end;margin-right:-4px}}
.k8 .hr{{display:flex;align-items:center;height:28px;font-size:13px;color:{META};margin-bottom:4px}}.k8 .hr span{{flex:1;font-size:17px;font-weight:600;color:{INK}}}.k8 .hr b{{font-weight:400}}.sn{{font-size:15px;font-weight:600;color:{BLUE};padding:0 14px}}.dn{{height:40px;border-radius:20px;padding:0 20px;display:grid;place-items:center;font-size:15px;font-weight:600;background:{BLUE};color:{ONBLUE}}}.k8 .old{{font-size:20px;line-height:26px;font-weight:600;white-space:nowrap}}
.pt{{display:flex;align-items:center;height:60px;border-bottom:1px solid {RULE}}}.pt>span{{flex:1;font-size:17px;font-weight:500;line-height:21px}}.pt small{{display:block;font-size:13px;font-weight:400;line-height:18px;color:{META}}}.pt .im{{text-align:right;margin-right:8px;font-size:17px;font-weight:600;white-space:nowrap;line-height:21px}}
.stk{{height:{STK}px;background:{CANVAS};border-radius:24px;padding:20px 20px;box-sizing:border-box;color:{INK};overflow:hidden}}.stk .rq{{margin:0 0 12px}}.stk .nt{{margin-bottom:12px;padding-bottom:16px}}"""
# name: unit, on pump, range, estimate, count, ±, suggested, decimals, readings on the plot
SET = {
 "Overnight basal": ("U/h", 0.85, 0.67, 1.15, 0.91, "5 nights", 26, None, 2, (.74, .88, .92, .93, 1.12)),
 "Carb ratio": ("g/U", 10.0, 8.0, 11.2, 9.6, "34 meals", 16, None, 1, tuple(9.6 + 1.25*NormalDist().inv_cdf((i+.5)/34) for i in range(34))),
 "Correction factor": ("mg/dL/U", 36, 40, 54, 47, "5 tests", 14, "39", 0, (44, 46, 48, 50, 47, 45, 49, 42))}
X8 = lambda on: lambda v: 144 + (v/on-1)/.6*144
def band(on, lo, hi, pm, y, h):
    x = X8(on); a, b = x(lo), x(hi); o = max(.3, min(.75, (10/pm)**1.35*.85))
    return track(y+h/2) + f'<rect x="{a:.1f}" y="{y}" width="{b-a:.1f}" height="{h}" rx="6" fill="{SURF}"/><rect x="{a:.1f}" y="{y}" width="{b-a:.1f}" height="{h}" rx="6" fill="{BLUE}" opacity="{o:.2f}"/>'
track = lambda y: "".join(f'<circle cx="{c}" cy="{y}" r="1" fill="{META}" opacity=".6"/>' for c in range(4, 288, 8))
pump = lambda y, h: f'<rect x="142.5" y="{y}" width="3" height="{h}" rx="1.5" fill="{INK}" stroke="{SURF}" stroke-width="3" paint-order="stroke"/>'
onp = lambda y, v: f'<text x="144" y="{y}" text-anchor="middle" font-size="13" fill="{META}">On pump <tspan fill="{INK}" font-weight="600">{v}</tspan></text>'
svg = lambda h, body, m=8: f'<svg width="288" height="{h}" style="display:block;margin-top:{m}px;overflow:visible">{body}</svg>'
CHEV = icon("chev", 18, META, 2)
R4 = "".join(f'<circle cx="{c}" cy="17" r="1" fill="{META}" opacity=".6"/>' for c in (-12, -4, 292, 300))
def report(behind, title, figs, rows, setting, was, now_, spoiled=None, ask=False):
    """A setting's band before (its outline) and after (filled)."""
    on, (a0, b0, p0), (a1, b1, p1) = SET[setting][1], was, now_; x = X8(on)
    f = "".join(f'<div><i>{l}</i><b>{v} <u>{u}</u></b></div>' for l, v, u in figs)
    b = f'<svg width="320" height="34" viewBox="-16 0 320 34" style="display:block;margin-bottom:8px">{R4}{band(on, a1, b1, p1, 6, 22)}{"" if spoiled or ask else f"""<rect x="{x(a0):.1f}" y="6" width="{x(b0)-x(a0):.1f}" height="22" rx="6" fill="none" stroke="{META}" stroke-width="1.5" stroke-dasharray="3 3"/>"""}{pump(0, 34)}</svg>'
    c = f'<div class="f" style="border-top:1px solid {RULE}"><span style="color:{INK};font-size:17px;font-weight:600">Turn Control-IQ on<br><span style="font-size:13px;font-weight:400;color:{META}">On pump</span></span><b style="color:{AMBER}">Off</b></div>'
    return panel(behind, title, f'{"" if ask else f"""<div class="vd" style="color:{AMBER if spoiled else BETTER}">{"Spoiled" if spoiled else "Counted"}</div>"""}{spoiled or f"""<div class="fg">{f}</div>"""}{rows}<div class="bn"{" style=margin-top:12px" if spoiled else ""}>{setting}<span>{f"±{p0} % → " if not (spoiled or ask) else ""}±{p1} %</span></div>{b}' + ("" if spoiled else row("Carbs eaten" if title.startswith("Overnight") else "Other carbs eaten", seg(("No", "Yes"), None if ask else 0))) + c, "Done", ask)
GO = '<div class="go7" role="button">Start test</div>'
def page(title, body, h=780): return f'<div class="ph" style="height:{h}px" data-screen="{title}">{sb("2:30")}<div class="bar" style="padding-left:4px;justify-content:flex-start;gap:4px"><div class="ib">{icon("back", 24, INK)}</div>{title}</div><div style="flex:1;overflow:hidden;padding:4px 20px 0">{body}</div>{nav("insights")}</div>'
def tuning(h=780):
    o = ""
    for n, (u, on, lo, hi, est, ev, pm, sug, d, _) in SET.items():
        o += (f'<div class="k8" style="padding-top:10px"><div class="top"><h4>{n}</h4>{GO if n != "Overnight basal" else ""}{CHEV}</div><div class="m7"><u>Measured</u> {lo:.{d}f} to {hi:.{d}f} <u>{u}</u><u style="margin-left:auto">{ev}</u></div>'
              + svg(56, band(on, lo, hi, pm, 6, 22) + pump(0, 34) + onp(51, f"{on:.{d}f}")) + (f'<div class="sug"><span>Suggested</span><b>{sug} <u>{u}</u></b></div>' if sug else "") + '</div>')
    return page("Tuning", o, h)
def tuning2():
    card = lambda n, go, m, c, b, sug="": f'<div class="k8" style="padding-top:10px"><div class="top"><h4>{n}</h4>{go}{CHEV}</div><div class="m7"><u>Measured</u> {m}<u style="margin-left:auto">{c}</u></div>{svg(56, b)}{sug}</div>'
    line = lambda x: f'<rect x="{x-1.5}" y="0" width="3" height="34" rx="1.5" fill="{INK}" stroke="{SURF}" stroke-width="3" paint-order="stroke"/>'
    return page("Tuning", card("Overnight basal", "", "0.67 to 1.15 <u>U/h</u>", "8 nights", band(.85, .67, 1.15, 26, 6, 22) + pump(0, 34) + onp(51, "0.85"), '<div class="sug"><span>Suggested</span><b style="font-size:17px">12 to 2 AM <u>+2</u></b></div>')
        + card("Carb ratio", GO, "8.0 to 11.2 <u>g/U</u>", "35 readings", band(10, 8, 11.2, 16, 6, 22) + line(120) + line(168) + onp(51, "9.0 to 11.0"))
        + card("Correction factor", GO, f'<span style="color:{META};font-weight:500">No data</span>', "", track(17) + pump(0, 34) + onp(51, "36")), H)
def plot(on, lo, hi, est, pm, d, dots):
    x = X8(on); placed = []; ds = ""; r, gap = (4, 11) if len(dots) <= 15 else (2.5, 6)
    for v in sorted(dots):   # stacked as the app stacks them
        l = 0
        while any(q == l and abs(c-x(v)) < r*2+1 for c, q in placed): l += 1
        placed.append((x(v), l)); ds += f'<circle cx="{x(v):.1f}" cy="{74-r-6-gap*l}" r="{r}" fill="{INK if lo <= v <= hi else "#7d746a"}"/>'
    a, b = x(est*.9), x(est*1.1)
    return svg(112, onp(12, f"{on:.{d}f}") + band(on, lo, hi, pm, 30, 44) + f'<rect x="{x(est)-1:.1f}" y="26" width="2" height="52" fill="{BLUE}"/>{pump(20, 62)}{ds}<path d="M{a:.1f} 84v6H{b:.1f}v-6" fill="none" stroke="{META}" stroke-width="1.5"/><text x="{(a+b)/2:.1f}" y="107" text-anchor="middle" font-size="13" fill="{META}">Goal ±10 %</text>', 10)
DONE, SNOOZE = '<div class="dn" role="button" data-primary>Done</div>', '<div class="sn">Snooze</div>'
def measured(n, hours=""):
    u, on, lo, hi, est, ev, pm, sug, d, dots = SET[n]; f = lambda v: f"{v:.{d}f}"
    sg = f'<div class="lx" style="margin:10px 0 -8px"><span><small style="color:{BLUE}">Suggested</small><b class="old">{f(on)} → {sug}</b></span>{SNOOZE}{DONE}</div>' if sug else ""
    return f'<div class="k8">{hours}<div class="two"><div><i>Measured</i><b>{f(lo)} to {f(hi)} <u>{u}</u></b></div><div style="text-align:right"><i>Estimate</i><b>{f(est)} <u>±{pm} %</u></b></div></div>{plot(on, lo, hi, est, pm, d, dots)}{sg}</div>'
def readings(u, sources):
    rows = "".join(f'<div class="lx rd" style="{f"color:{META}" if off else ""}"><span>{l}{"<small>Not counted</small>" if off else ""}</span><em>{c}</em><b>{v}</b><div class="cv">{icon("chev", 16, META, 2)}</div></div>' for l, c, v, off in sources)
    return f'<div class="k8" style="padding-bottom:4px"><div class="hr" style="padding-right:20px"><span>Readings</span><em>Count</em><b>{u}</b></div>{rows}</div>'
def tests(rows):
    t = "".join(f'<div class="lx" style="min-height:52px"><span>{l}{f"<small>{c}</small>" if c else ""}</span>{ctl}</div>' for l, c, ctl in rows)
    return f'<div class="k8" style="padding-bottom:4px"><div class="hr"><span>Tests</span></div>{t}</div>'
BR = readings("U/h", (("Test nights", 2, "0.90", False), ("Everyday nights", 3, "0.93", False)))
BT = tests((("Ask to test at bedtime", "", sw(True)),))
CT = lambda on=True: tests((("Carb-rise test", "2 h", GO), ("Fast carbs", "", seg(("15 g", "20 g"), 0)), ("Ask to test at bedtime", "Overnight correction", sw(on))))
H = 912
CF = page("Correction factor", measured("Correction factor") + readings("mg/dL/U", (("Carb-rise tests", 4, 47, False), ("Overnight corrections", 1, 47, False), ("After-test corrections", 3, 45, False), ("Rescue carbs", 6, 63, True))) + CT(), H)
RATIO = page("Carb ratio", measured("Carb ratio") + readings("g/U", (("Everyday meals", 34, "9.6", False),)) + tests((("Carb ratio", "3 h 30 min", GO), ("Fast carbs", "", seg(("15 g", "20 g"), 1)))), H)
BASAL = page("Overnight basal", measured("Overnight basal") + BR + BT, H)
# Several suggestions: one row for each; the band is the chosen one's.
ENT = (("12 to 2 AM", "0.85 → 0.76"), ("4 to 6 AM", "0.85 → 0.93"), ("Basal 2 to 5 PM", "1.10 → 0.99"))
def several():
    u = "U/h"
    rows = "".join(f'<div class="lx" style="min-height:60px;{f"margin:0 -16px;padding:0 16px;background:{RULE};border:0" if i == 0 else "border:0" if i == 1 else ""}"><span><small>{h}</small><b class="old">{v}</b></span>{SNOOZE + DONE if i == 0 else """<div class="go7" role="button">Done</div>"""}</div>' for i, (h, v) in enumerate(ENT))
    top = (f'<div class="k8"><div class="two"><div><i>Measured 12 to 2 AM</i><b>0.60 to 0.78 <u>{u}</u></b></div><div style="text-align:right"><i>Estimate</i><b>0.69 <u>±13 %</u></b></div></div>{plot(.85, .60, .78, .69, 13, 2, (.61, .65, .67, .69, .70, .73, .76, .80))}</div>')
    return page("Overnight basal", top + f'<div class="k8" style="padding-bottom:8px"><div class="hr" style="margin-bottom:8px"><span>Suggested</span><b>{u}</b></div>{rows}</div>' + readings(u, (("Test nights", 2, "0.72", False), ("Everyday nights", 6, "0.68", False))) + BT, H)
def insights():
    o = ""
    for n, (u, on, lo, hi, est, ev, pm, sug, d, _) in SET.items():
        o += (f'<div style="padding-top:12px"><div style="display:flex;justify-content:space-between;font-size:15px;line-height:20px"><span>{n}</span><span style="color:{META}">{lo:.{d}f} to {hi:.{d}f}</span></div>' + svg(24, band(on, lo, hi, pm, 5, 14) + pump(0, 24), 6)
              + "".join(f'<div style="display:flex;align-items:center;justify-content:space-between;margin-top:10px"><span>{h and f"<small style=display:block;font-size:13px;line-height:17px;color:{META}>{h}</small>"}<b class="old">{v} <u>{u}</u></b></span><div class="go7" role="button">Done</div></div>' for h, v in (ENT if n == "Overnight basal" else (("", f"{on:.{d}f} → {sug}"),) if sug else ())) + '</div>')
    pat = lambda t, c, l, v, ch, col: f'<div class="pt"><span>{t}<small>{c}</small></span><div class="im"><small>{l}</small>{v} <span style="color:{col};font-size:15px">{ch}</span></div>{icon("down2", 20, META, 2)}</div>'
    rows = pat("High after breakfast", "9 of 14 mornings", "Peak", 224, "+38", HIGH)
    return (f'<div class="ph" style="height:{H}px" data-screen="Insights">{sb("2:30")}<div class="bar">Insights</div><div style="flex:1;overflow:hidden;padding:4px 20px 0"><div class="k8"><div class="top" style="height:24px"><h4>Tuning</h4>{CHEV}</div>{o}</div>'
            f'<div style="font-size:17px;font-weight:600;margin-top:20px">Patterns</div>{rows}</div>{nav("insights")}</div>')
N.I["down2"] = '<path d="M6 9l6 6 6-6"/>'
# Notes and rounds.
LOWA = "Low alert: Pump, under 70"
BASAL_NOTE = note("Test tonight", "Overnight basal<br>118 · On board 0.00 U<br>Control-IQ off overnight", "Start", "Dismiss")
COR_NOTE = note("Test tonight", f"Overnight correction<br>236 · On board 0.10 U<br>Control-IQ off overnight<br>Low alert: Off on pump", "Start", "Dismiss")
CO = '<span style="white-space:nowrap">Control-IQ on</span>'
def cor_start(ok): 
    low = "Pump, under 70" if ok else f'<span style="display:inline-flex;align-items:center;gap:6px;white-space:nowrap">{icon("warn", 18, AMBER, 2)}Off on pump</span>'
    return panel(now("high"), "Overnight correction", row("Measures", "Correction factor") + row("Correction", "Pump’s calculator") + row("Control-IQ", "Off overnight") + row("Ends on", "Second bolus, carbs, " + CO) + row("On board", "0.10 U") + row("Low alert", low, not ok), "Start", not ok)
N.I["warn"] = '<path d="M12 4L2.500 20h19zM12 10v4.500M12 17.300v.2"/>'
ASK = f'<div class="rp"><span>Report</span><em>New</em>{icon("chev", 16, META, 2)}</div>'
def last(name, n, badge=ASK): return f'<div class="a"><i>{name} · Step {n} of {n}</i><div class="r"><b>Turn Control-IQ on</b>{PUMP}</div>{badge}</div>'
SUG = f'<div class="a"><i>Suggested bolus</i>{X}<div class="r"><b class="n">1.20 <u>U</u></b><span class="m">of <em>2.40 U</em><br>needed ›</span><div class="go" role="button">Deliver</div></div></div>'
stack = lambda *cards: '<div class="stk" data-screen="states">' + "".join(c if c.startswith('<div class="nt') else f'<div class="rq">{c}</div>' for c in cards) + '</div>'
OB, CR, OC = "Overnight basal", "Carb ratio", "Overnight correction"
FAST = '<div class="f"><span>Fast carbs</span>' + seg(("15 g", "20 g"), 1) + '</div>'
def ratio_start(): return panel(tuning(), CR, row("Measures", CR) + row("Checks", "Fast carbs only") + row("Takes", "About 3 h 30 min") + FAST + row("Control-IQ", "Off until the end") + row("Ends on", "Second bolus, other carbs, " + CO) + row("On board", "0.00 U"), "Start")
WAIT = step(OB, 2, 3, "Waiting for morning", "", 50, "<em>3 of 6 h</em> · Drift +6 mg/dL")
def bolus_panel():
    p = N.panel(1); p = p[p.index('<div class="over">'):-6]
    p = (p.replace("<h3>Bolus</h3>", f'<h3>Bolus<span style="margin-left:auto;font-size:15px;font-weight:500;color:{AMBER}">Control-IQ Off</span></h3>').replace("<b>212</b>", "<b>120</b>").replace("6.70", "4.78").replace('<div class="btn p"', '<div class="btn p" role="button" data-primary').replace('<div class="sheet2">', '<div class="sheet2" data-screen="Bolus panel" style="padding:0">').replace('class="hero" style="', 'class="hero" style="white-space:nowrap;'))
    return now("dawn", last(OB, 3), 137)[:-6] + p + '</div>'
def source():
    r = (("Dec 20, 2:14 AM", "15 g · 58 → 152", 63), ("Dec 18, 4:40 PM", "12 g · 61 → 138", 64), ("Dec 15, 11:05 AM", "10 g · 64 → 125", 61), ("Dec 11, 3:31 AM", "15 g · 52 → 147", 63), ("Dec 9, 5:20 PM", "8 g · 66 → 120", 68), ("Dec 4, 1:48 AM", "15 g · 55 → 142", 58))
    rows = "".join(f'<div class="lx"><span>{a}<small>{b}</small></span><b style="font-weight:500">{v}</b></div>' for a, b, v in r)
    return page("Rescue carbs", f'<div class="k8" style="padding-bottom:4px"><div class="hr"><span style="color:{META}">Not counted</span><b>mg/dL/U</b></div>{rows}</div>', H)
def none():
    top = f'<div class="k8"><div class="two"><div><i>Measured</i><b style="color:{META};font-weight:500">No data</b></div></div>{svg(62, onp(12, 36) + track(41) + pump(20, 42), 10)}</div>'
    return page("Correction factor", top + readings("mg/dL/U", (("Rescue carbs", 3, 62, True),)) + CT(False).replace("Ask to test at bedtime", '<div style="padding-top:9px">Ask to test at bedtime</div>').replace("Overnight correction", "Overnight correction</small><small style=\"margin-bottom:9px\">After 2 test nights"), H)
BREP = lambda: report(now("dawn"), OB, (("Drift", "+12", "mg/dL"), ("Over", "6", "h"), ("This night", "0.89", "U/h")), "", OB, (.67, 1.15, 26), (.70, 1.11, 22))
L = {   # the six lock sheets
 "1-tuning-pages": (("Tuning", tuning(H)), ("Overnight basal", BASAL), ("Carb ratio", RATIO), ("Correction factor", CF)),
 "2-suggestions-insights-report": (("Several suggestions", several()), ("Tuning, other states", tuning2()), ("Insights", insights()), ("Carb-rise report", report(now("after"), "Carb-rise test", (("Rise", "71", "mg/dL"), ("Per gram", "4.7", "mg/dL"), ("This test", "47", "mg/dL/U")), "", "Correction factor", (39, 55, 15), (40, 54, 14))), ("Spoiled report", report(now("dawn"), OB, (), "", OB, (.67, 1.15, 26), (.67, 1.15, 26), row("Reason", "Bolus, 1:12 AM") + row("Step", "2 of 3")))),
 "3-overnight-basal": (("Offer at bedtime", now("bed", offer(OB, "Test tonight"), 92, HEADS(BASAL_NOTE))), ("Start", panel(now("bed"), OB, row("Measures", OB) + row("Control-IQ", "Off overnight") + row("Ends on", "Bolus, carbs, " + CO) + row("On board", "0.00 U"), "Start")), ("Overnight", now("night", WAIT, 122)), ("Morning", now("dawn", last(OB, 3), 137)), ("Report", BREP()),
                       ("Every step, and alerts", stack(step(OB, 1, 3, "Turn Control-IQ off", PUMP), WAIT, last(OB, 3), note("Turn Control-IQ off", "Overnight basal · Step 1 of 3"), note("Turn Control-IQ on", "Overnight basal · Step 3 of 3<br>Control-IQ Off", "Dismiss")))),
 "4-carb-ratio": (("Start", ratio_start()), ("Step 3", now("ratio", step(CR, 3, 5, "Bolus and eat 20 g"), 92)), ("Every step", stack(step(CR, 1, 5, "Turn Control-IQ off", PUMP), step(CR, 2, 5, "Waiting for steady glucose", "", 40, "<em>12 of 30 min</em>"), step(CR, 3, 5, "Bolus and eat 20 g"), step(CR, 3, 5, "Eat 20 g now", '<div class="go" role="button">Done</div>'), step(CR, 4, 5, "Wait to level off", "", 33, "<em>1 of 3 h</em> · Change +22 mg/dL"), last(CR, 5))),
                  ("Report opens", report(now("after"), CR, (("Before", "118", "mg/dL"), ("After", "131", "mg/dL"), ("This test", "8.8", "g/U")), row("Checks", "Fast carbs only"), CR, (8.0, 11.2, 16), (8.0, 11.2, 16), ask=True)), ("Report", report(now("after"), CR, (("Before", "118", "mg/dL"), ("After", "131", "mg/dL"), ("This test", "8.8", "g/U")), row("Checks", "Fast carbs only"), CR, (8.0, 11.2, 16), (8.0, 11.0, 15)))),
 "5-overnight-correction": (("Offer at bedtime", now("high", offer(OC, "Test tonight", LOWA) + SUG, 208)), ("Start", cor_start(True)), ("Low alert off", cor_start(False)), ("Step 1", now("high", step(OC, 1, 4, "Bolus the correction", TAPB), 92)),
                            ("Steps, low alert off", stack(step(OC, 1, 4, "Bolus the correction", TAPB), step(OC, 2, 4, "Turn Control-IQ off", PUMP), step(OC, 3, 4, "Waiting for morning", "", 42, "<em>3 of 7 h</em> · Drop 74 mg/dL"), last(OC, 4), COR_NOTE)),
                            ("Report", report(now("dawn"), OC, (("Drop", "118", "mg/dL"), ("This night", "44", "mg/dL/U"), ("Carb-rise tests", "47", "mg/dL/U")), "", "Correction factor", (40, 54, 14), (40, 53, 13)))),
 "6-weak-readings-bolus": (("Weak readings", CF), ("Rescue carbs", source()), ("Before any test", none()), ("Bolus, Control-IQ off", bolus_panel()))}
def shoot(name, items):
    if WANT and name not in WANT: return
    tall = max(H if f'height:{H}px' in b else STK if 'class="stk"' in b else 780 for _, b in items); w = 72 + len(items)*360 + (len(items)-1)*40; h = 28 + 56 + tall + 36; p = f"{OUT}/{name}"
    open(p+".html", "w").write(f'<!doctype html><meta charset="utf-8"><style>{CSS}</style><div class="wrap" data-frame="360"><div class="cols">' + "".join(f'<div style="width:360px" data-screen="{c}"><div class="big" data-value>{c}</div>{b}</div>' for c, b in items) + '</div></div>')
    if os.path.exists(p+".png"): os.remove(p+".png")
    subprocess.run([N.CHROME, "--headless=new", "--disable-gpu", "--hide-scrollbars", "--allow-file-access-from-files", "--force-device-scale-factor=2", f"--window-size={max(w, 500)},{h}", "--virtual-time-budget=3000", f"--screenshot={p}.png", f"file://{p}.html"], capture_output=True, timeout=90)   # Chrome can exit with an error after a good picture, so the picture is what is checked
    if not (os.path.exists(p+".png") and open(p+".png", "rb").read()[-8:-4] == b"IEND"): raise SystemExit(f"Chrome could not draw {name}")
    if not os.environ.get("KEEP"): os.remove(p+".html")
for n, items in L.items(): shoot(f"rounds-lock-{n}", items)
