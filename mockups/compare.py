"""Bolus compare (#123): the Bolus panel's three steps at 360x780 dp, reusing now.py's drawing.
Every value is made up: blood sugar 212, pump target 110, 1 U per 10 g, 1 U per 34, on board 0.80 U;
oref0 heading to 168, its on board 1.12 U, carbs on board 12 g, insulin required 2.10 U.
Usage: python3 compare.py [sheet ...]   Writes now/bc*.png."""
import os, sys
HERE = os.path.dirname(os.path.abspath(__file__))
want = sys.argv[1:]
sys.argv = [sys.argv[0], "-none-"]          # load now.py's drawing without redrawing its sheets
W = {"__file__": f"{HERE}/now.py"}; exec(open(W["__file__"]).read(), W)
sys.argv = [sys.argv[0]] + want
P = type("P", (), W)
icon, BLUE, ONBLUE, INK, META, RULE, SURF, RAIL, AMBER = P.icon, P.BLUE, P.ONBLUE, P.INK, P.META, P.RULE, P.SURF, P.RAIL, P.AMBER
shoot = W["shoot"]

CARET = f'<s style="display:inline-block;width:2px;height:30px;background:{BLUE};vertical-align:-5px;margin-left:2px"></s>'
KB = (lambda b: b[b.index('<div class="kb">'):-6])(P.bolus())
def sheet(body, behind=None): return (behind or P.high())[:-6] + f'<div class="over"></div><div class="sheet2"><div class="hd"></div>{body}</div></div>'
def switch(on):
    return (f'<span style="width:52px;height:32px;border-radius:16px;background:{BLUE if on else RULE};position:relative;display:inline-block;flex:none">'
            f'<span style="position:absolute;top:4px;{"right" if on else "left"}:4px;width:24px;height:24px;border-radius:12px;background:{ONBLUE if on else META}"></span></span>')
SWROW = f'<div style="display:flex;align-items:center;justify-content:space-between;height:48px;margin-top:6px;font-size:17px"><span>Pre-bolus</span>{switch(False)}</div>'
BACK = lambda t: f'<h3 style="margin-left:-6px">{icon("back", 22, INK)}{t}</h3>'
U = lambda n: f'{n} <u style="text-decoration:none;font-size:14px;font-weight:400;color:{META}">U</u>'
G = lambda n: f'{n} <u style="text-decoration:none;font-size:14px;font-weight:400;color:{META}">g</u>'
def dosebox(label, units, typed=False):
    b = f'<span>{units}{CARET if typed else ""}</span>'
    return (f'<div style="display:flex;gap:12px;margin-top:12px"><div class="in on" style="flex:1"><i>{label}</i><b>{b}<u>U</u></b></div>'
            f'<div class="btn p" style="flex:none;width:154px;height:auto">Next</div></div>')

# The entry step, with no dose: carbs and blood sugar, then Next.
def entry():
    return sheet(f'<div class="pad"><h3>Bolus</h3>{SWROW}<div class="two" style="margin-top:6px"><div class="in on"><i>Carbs</i><b><span>45{CARET}</span><u>g</u></b></div>'
                 f'<div class="in"><i>Blood sugar</i><b>212</b></div></div><div class="btn p" style="margin-top:12px">Next</div></div>{KB}')

# The four rows, pump against oref0.
ROWS = [("Blood sugar", "212", "target 110", "212", "heading to 168"),
        ("On board", U("0.80"), "", U("1.12"), ""),
        ("Carbs", G("45"), "", G("12"), "on board"),
        ("Insulin", U("6.70"), "", U("2.10"), "required")]

# A: one table, a column each.
def table():
    head = (f'<div style="display:grid;grid-template-columns:1fr 92px 112px;font-size:13px;color:{META};padding:4px 0 6px;border-bottom:1px solid {RULE}">'
            f'<span></span><span style="text-align:right">Pump</span><span style="text-align:right">oref0</span></div>')
    sub = lambda s: f'<div style="font-size:12px;color:{META};margin-top:1px">{s}</div>' if s else ""
    row = lambda n, a, asub, b, bsub: (f'<div style="display:grid;grid-template-columns:1fr 92px 112px;align-items:center;min-height:48px;padding:5px 0;border-bottom:1px solid {RULE}">'
        f'<span style="font-size:15px">{n}</span><div style="text-align:right;font-size:18px;font-weight:600">{a}{sub(asub)}</div><div style="text-align:right;font-size:18px;font-weight:600">{b}{sub(bsub)}</div></div>')
    return head + "".join(row(*r) for r in ROWS)
# B: two cards side by side, Pump and oref0, the same four lines in each.
def cards():
    def card(name, i):
        lines = "".join(f'<div style="padding:5px 0"><div style="font-size:12px;color:{META}">{r[0]}{" · "+r[i+1] if r[i+1] else ""}</div><div style="font-size:18px;font-weight:600">{r[i]}</div></div>' for r in ROWS)
        return f'<div style="flex:1;background:{RAIL};border-radius:16px;padding:8px 14px 8px"><div style="font-size:15px;font-weight:600;padding:2px 0 4px">{name}</div>{lines}</div>'
    return f'<div style="display:flex;gap:12px;margin-top:4px">{card("Pump", 1)}{card("oref0", 3)}</div>'
# C: each row's label, then its two values on one line, pump left and oref0 right.
def pairs():
    sub = lambda s: f' <span style="font-size:13px;font-weight:400;color:{META}">{s}</span>' if s else ""
    head = f'<div style="display:flex;justify-content:space-between;font-size:13px;color:{META};padding:2px 0 2px"><span>Pump</span><span>oref0</span></div>'
    row = lambda n, a, asub, b, bsub: (f'<div style="padding:6px 0;border-top:1px solid {RULE}"><div style="font-size:13px;color:{META};text-align:center">{n}</div>'
        f'<div style="display:flex;justify-content:space-between;font-size:18px;font-weight:600"><span>{a}{sub(asub)}</span><span>{b}{sub(bsub)}</span></div></div>')
    return head + "".join(row(*r) for r in ROWS)
def compare(rows, typed=None):
    return sheet(f'<div class="pad">{BACK("Bolus")}{rows}{dosebox("Bolus", typed or "6.70", bool(typed))}</div>{KB}')

shoot("bc1-layout", [("1. Entry, no dose", entry()), ("A. One table", compare(table())), ("B. Two cards", compare(cards())), ("C. Label over each pair", compare(pairs()))])

# Round 2, on A ("A, one table", 2026-12-20): the oref0 column while it works and when it cannot answer.
P.I["ring"] = '<path d="M12 3a9 9 0 1 0 9 9" />'
RING = lambda s=18: f'<span style="display:inline-block;vertical-align:-3px">{icon("ring", s, META, 2.4)}</span>'
def table2(cell=None, span=None, under=""):
    """cell: what each oref0 cell shows in place of its value. span: one block across the oref0 column's four rows."""
    cols = "1fr 92px 112px"
    head = (f'<div style="display:grid;grid-template-columns:{cols};font-size:13px;color:{META};padding:4px 0 6px;border-bottom:1px solid {RULE}">'
            f'<span></span><span style="text-align:right">Pump</span><span style="text-align:right">oref0</span></div>')
    sub = lambda s: f'<div style="font-size:12px;color:{META};margin-top:1px">{s}</div>' if s else ""
    body = ""
    for i, (n, a, asub, b, bsub) in enumerate(ROWS):
        o = (f'<div style="text-align:right;font-size:18px;font-weight:600">{b}{sub(bsub)}</div>' if cell is None and span is None else
             f'<div style="text-align:right">{cell}</div>' if span is None else
             (f'<div style="grid-row:span 4;align-self:stretch;display:flex;align-items:center;justify-content:flex-end;text-align:right;padding-left:8px">{span}</div>' if i == 0 else ""))
        body += (f'<div style="display:grid;grid-template-columns:{cols};grid-template-rows:auto;align-items:center;min-height:58px;border-bottom:1px solid {RULE}">'
                 f'<span style="font-size:15px">{n}</span><div style="text-align:right;font-size:18px;font-weight:600">{a}{sub(asub)}</div>{o}</div>')
    if span is not None:   # one cell over the four rows: draw the oref0 column as an overlay
        rows = "".join(f'<div style="display:grid;grid-template-columns:{cols};align-items:center;min-height:58px;border-bottom:1px solid {RULE}"><span style="font-size:15px">{n}</span>'
                       f'<div style="text-align:right;font-size:18px;font-weight:600">{a}{sub(asub)}</div><span></span></div>' for n, a, asub, b, bsub in ROWS)
        body = (f'<div style="position:relative">{rows}<div style="position:absolute;top:0;bottom:0;right:0;width:112px;display:flex;align-items:center;justify-content:flex-end;text-align:right">{span}</div></div>')
    return head + body + under
ERR = "Could not read the pump's basal"
ERRW = lambda size=14: f'<span style="color:{AMBER};font-size:{size}px;font-weight:500;line-height:1.35">{ERR}</span>'
shoot("bc2-states", [
    ("Answered, typed 5.50", compare(table(), "5.50")),
    ("Waiting A. A ring in each cell", compare(table2(cell=RING()))),
    ("Waiting B. One ring for the column", compare(table2(span=RING(28)))),
    ("Error A. In the oref0 column", compare(table2(span=ERRW()))),
    ("Error B. Under the table", compare(table2(cell=f'<span style="color:{META};font-size:18px">&nbsp;</span>',
        under=f'<div style="padding-top:8px;text-align:right">{ERRW(15)}</div>')))])

# Round 3 (waiting A and error B, "whatever you recommend", 2026-12-20): Pre-bolus and Finish on the same three steps.
# Pre-bolus: blood sugar 212, pre-bolus target 80, dose 3.08 (prebolus.py's numbers). Finish: 142, 45 g, dose 3.62, the pump's on board 3.40.
PRE = [("Blood sugar", "212", "target 80", "212", "heading to 176"), ("On board", U("0.80"), "", U("1.12"), ""),
       ("Carbs", G("0"), "", G("12"), "on board"), ("Insulin", U("3.08"), "", U("2.10"), "required")]
FIN = [("Blood sugar", "142", "target 110", "142", "heading to 128"), ("On board", U("3.40"), "", U("3.65"), ""),
       ("Carbs", G("45"), "", G("0"), "on board"), ("Insulin", U("3.62"), "", U("0.40"), "required")]
def rows_of(r):
    global ROWS; keep = ROWS; ROWS = r
    try: return table()
    finally: ROWS = keep
NOW142 = lambda: P.now("dock", "", 290).replace("2.45 <u>U</u>", "3.40 <u>U</u>")   # Now at the meal: 142, a pre-bolus on board
def comp(title, rows, units): return sheet(f'<div class="pad">{BACK(title)}{rows_of(rows)}{dosebox(title, units)}</div>{KB}', NOW142() if title == "Finish" else None)
def pre_entry():
    sw = SWROW.replace(switch(False), switch(True))
    return sheet(f'<div class="pad"><h3>Pre-bolus</h3>{sw}<div class="two" style="margin-top:6px"><div class="in"><i>Blood sugar</i><b>212</b></div>'
                 f'<div class="in on"><i>Target</i><b><span>80{CARET}</span></b></div></div><div class="btn p" style="margin-top:12px">Next</div></div>{KB}')
def fin_entry():
    return sheet(f'<div class="pad"><h3>Finish</h3><div class="two"><div class="in on"><i>Carbs</i><b><span>45{CARET}</span><u>g</u></b></div>'
                 f'<div class="in"><i>Blood sugar</i><b>142</b></div></div><div class="btn p" style="margin-top:12px">Next</div></div>{KB}', NOW142())
shoot("bc3-prebolus", [("Pre-bolus, entry", pre_entry()), ("Pre-bolus, compare", comp("Pre-bolus", PRE, "3.08")),
                       ("Finish, entry", fin_entry()), ("Finish, compare", comp("Finish", FIN, "3.62"))])

# The whole set, as it would lock ("Yes, as drawn", 2026-12-20). The confirm step is today's recap, unchanged.
ln = lambda n, how, u: f'<div class="ln"><div><i>{n}</i>{"<em>"+how+"</em>" if how else ""}</div><b>{u} <u>U</u></b></div>'
def confirm(adjusted=None, dose="6.70"):
    adj = ln("Adjusted", "", adjusted) if adjusted else ""
    return sheet(f'<div class="pad" style="padding-bottom:34px">{BACK("Bolus")}{ln("Carbs", "45 g, 1 U per 10 g", "4.50")}{ln("Blood sugar", "212, target 110, 1 U per 34", "+ 3.00")}{ln("On board", "", "− 0.80")}{adj}'
                 f'<div style="display:flex;align-items:center;justify-content:space-between;padding:16px 0"><span style="font-size:17px;font-weight:600">Bolus</span><div class="hero" style="font-size:44px;line-height:48px">{dose} <u>U</u></div></div>'
                 f'<div class="btn p">Deliver</div></div>')
WAIT = lambda: compare(table2(cell=RING()))
ERROR = lambda: compare(table2(cell=f'<span style="font-size:18px">&nbsp;</span>', under=f'<div style="padding-top:8px;text-align:right">{ERRW(15)}</div>'))
shoot("bc4-final", [("1. Entry", entry()), ("2. Compare", compare(table())), ("Compare, typed 5.50", compare(table(), "5.50")), ("3. Confirm, typed 5.50", confirm("− 1.20", "5.50")),
                    ("oref0 waiting", WAIT()), ("oref0 error", ERROR()), ("Pre-bolus, compare", comp("Pre-bolus", PRE, "3.08")), ("Finish, compare", comp("Finish", FIN, "3.62"))])
