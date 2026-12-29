"""The whole meal workflow (#419), its structure: one Meal screen from Now to the diary and Carbs, at 360x780 dp.
Every food and figure is made up. Usage: python3 meal_flow.py [sheet ...]   Writes now/mw*.png and build/meal-flow.html, which can be tapped through."""
import base64, os, re, sys
HERE = os.path.dirname(os.path.abspath(__file__))
want = sys.argv[1:]
sys.argv = [sys.argv[0], "-none-"]
M = {"__file__": f"{HERE}/meals.py"}; exec(open(M["__file__"]).read(), M)
sys.argv = [sys.argv[0]] + want
icon, S, button, row, field, SW, words, cells, head, title, shoot = (M[k] for k in "icon S button row field SW words cells head title shoot".split())
BLUE, ONBLUE, INK, META, RULE, RAIL, AMBER, MEAL, SURF, CARET, CHEV, SHOTS = (M[k] for k in "BLUE ONBLUE INK META RULE RAIL AMBER MEAL SURF CARET CHEV SHOTS".split())
CANVAS, LOW, I = M["W"]["CANVAS"], M["W"]["LOW"], M["W"]["I"]
I["meal"] = '<path d="M3 2v7c0 1.100.9 2 2 2h4a2 2 0 0 0 2-2V2M7 2v20M21 15V2a5 5 0 0 0-5 5v6c0 1.100.9 2 2 2h3zm0 0v7"/>'
I["scan"] = '<path d="M3 7V5a2 2 0 0 1 2-2h2M17 3h2a2 2 0 0 1 2 2v2M21 17v2a2 2 0 0 1-2 2h-2M7 21H5a2 2 0 0 1-2-2v-2M8 7v10M12 7v10M16 7v10"/>'
I["down"] = '<path d="M6 9l6 6 6-6"/>'
go = lambda to, html: re.sub(r"^<(\w+)", rf'<\1 data-go="{to}"', html, count=1)
SPIN = f'<span style="width:16px;height:16px;border-radius:8px;border:2.5px solid {RULE};border-top-color:{BLUE};display:inline-block"></span>'
abs_ = lambda x, y, w, h, html, st="": f'<div style="position:absolute;left:{x}px;top:{y}px;width:{w}px;height:{h}px;{st}">{html}</div>'

# Now, as shipped, with the time moved to the morning and Meal beside its two buttons.
def base(three=True):
    times = "".join(f'<span style="position:absolute;left:{x}px;top:2px;font-size:12px;color:{c}">{t}</span>' for x, t, c in ((20, "5:10", META), (88, "6:10", META), (175, "7:10", META), (243, "8:10", INK)))
    b = lambda w, fill, ink, i, c, t, to: go(to, f'<div class="btn" style="flex:none;width:{w}px;background:{fill};color:{ink};gap:6px;font-size:16px">{icon(i, 20, c)}{t}</div>')
    acts = f'<div style="display:flex;gap:8px;padding:0 20px">{b(92, BLUE, ONBLUE, "drop", ONBLUE, "Bolus", "bolus")}{b(86, RAIL, INK, "meal", INK, "Meal", "open")}{b(126, RAIL, INK, "carbs", MEAL, "Log carbs", "log")}</div>' if three else ""
    return abs_(0, 562, 280, 20, times, f"background:{CANVAS}") + (abs_(0, 630, 360, 56, acts, f"background:{CANVAS}") if three else "")
PH = lambda inner, shot="now_high": f'<div class="ph" style="background:url(file://{SHOTS}/{shot}.png) 0 0/360px 780px">{inner}</div>'
def sheet(body, tall=False, keys=False, shot="now_high"):
    kb = letters() if keys else ""
    st = "top:44px;" if tall or keys else ""
    return PH(base() + f'<div class="over" style="background:#000a"></div><div class="sheet2" style="{st}"><div class="hd"></div><div class="pad" style="padding-bottom:{12 if keys else 34}px;flex:1;display:flex;flex-direction:column;min-height:0">{body}</div>{kb}</div>', shot)
def letters():
    k = lambda t, w=1: f'<span style="flex:{w};height:42px;border-radius:7px;background:#332e2a;display:grid;place-items:center;font-size:19px">{t}</span>'
    line = lambda s, pad=0: f'<div style="display:flex;gap:5px;padding:0 {pad}px">{"".join(k(c) for c in s)}</div>'
    return f'<div style="background:#1a1715;padding:8px 5px 24px;display:flex;flex-direction:column;gap:8px">{line("qwertyuiop")}{line("asdfghjkl", 16)}{line("zxcvbnm", 50)}<div style="display:flex;gap:5px;padding:0 50px">{k(",")}{k("", 5)}{k(".")}</div></div>'
I["pen"] = '<path d="M17 3a2.800 2.800 0 1 1 4 4L7.500 20.500 2 22l1.500-5.500z"/>'
PEN = '<span style="flex:none;display:flex">' + icon("pen", 15, META, 2) + '</span>'


def top(kind="Breakfast", back="now", name="", pick=True):
    called = f'<span style="flex:1;min-width:0;display:flex;align-items:center;gap:8px;padding-right:10px"><span style="font-size:20px;font-weight:600;white-space:nowrap;overflow:hidden;text-overflow:ellipsis">{name or "Meal"}</span>{PEN if name and pick else ""}</span>'
    return f'<div style="display:flex;align-items:center;height:48px;margin-top:-8px;flex:none"><span data-go="{back}" style="display:flex;margin-left:-2px;margin-right:8px">{icon("back", 22, INK)}</span>{called}<span style="display:flex;align-items:center;gap:4px;height:48px">{S(kind, 15, 400, META)}{icon("down", 16, META, 2) if pick else ""}</span></div>'
def add(text="", on=False, to="type"):
    shown = f'{S(text, 17)}{CARET if on else ""}' if text or on else S("Add food", 17, 400, META)
    return (f'<div style="margin-top:2px;min-height:56px;flex:none;border-radius:16px;background:{RAIL};border:{2 if on else 1}px solid {BLUE if on else "#6b6259"};display:flex;align-items:center;padding:2px 4px 2px 14px">'
            + go(to, f'<span style="flex:1;line-height:23px">{shown}</span>') + go("scan", f'<span style="width:48px;height:48px;display:grid;place-items:center">{icon("scan", 24, INK)}</span></div>'))

# What he has eaten: the ones he mostly eats at this hour first.
EATEN = [("Iced latte", "Breakfast yesterday", 13), ("Oatmeal with banana", "Breakfast Tuesday", 54), ("Turkey sandwich", "Lunch yesterday", 41), ("Chicken rice bowl", "Dinner Tuesday", 62), ("Greek yogurt", "Breakfast Monday", 9), ("Spaghetti bolognese", "Dinner Monday", 72), ("Banana", "Snack Sunday", 27)]
def had(n, when, g, to="latte"): return go(to, f'<div style="display:flex;align-items:center;min-height:54px;border-bottom:1px solid {RULE}"><span style="flex:1">{S(n, 15, 400, INK, "display:block")}{S(when, 12, 400, META)}</span><span>{S(g, 15, 600)}{S(" g carbs", 12, 400, META)}</span></div>')
listed = lambda rows, to="latte": f'<div style="margin-top:6px;overflow:hidden;min-height:0">{"".join(had(*r, to=to) for r in rows)}</div>'

# The meal: rows in every way he can add one, with the total they add up to.
def table(rows, known=True):
    total = tuple(sum(r[2][k] for r in rows if r[2]) for k in range(4))
    if not known: total = ("–",)*4
    out = f'<div style="display:flex;margin-top:10px;flex:none"><span style="flex:1"></span>{head()}</div><div style="display:flex;align-items:center;min-height:44px;border-bottom:1px solid {META};flex:none">{S("Total", 17, 600, INK, "flex:1")}{cells(total, 17)}</div>'
    for n, p, v, note in rows:
        tag = {"wait": f'<span style="display:flex;align-items:center;gap:8px;margin-top:3px">{SPIN}{S("Estimating", 12, 400, META)}</span>', "look": f'<span style="display:flex;align-items:center;gap:8px;margin-top:3px">{SPIN}{S("Looking in your diary", 12, 400, META)}</span>', "": f'<span style="display:flex;align-items:center;gap:4px;margin-top:2px">{S(p, 12, 400, META)}{CHEV()}</span>',
               "unsure": f'<span style="display:flex;align-items:center;gap:4px;margin-top:2px">{S(p + " ·", 12, 400, META)}{S("Unsure", 12, 500, AMBER)}{CHEV()}</span>'}.get(note) or f'<span style="display:flex;align-items:center;gap:4px;margin-top:2px">{S(note, 12, 500, AMBER)}{CHEV()}</span>'
        to = {"No carbs listed": "label", "Not found": "notfound", "Can't reach SparkyFitness": "pie", "Can't reach Claude": "claudepanel", "wait": "", "look": "", "": "fix"}.get(note, "fix")
        out += go(to, f'<div style="display:flex;align-items:baseline;flex-wrap:wrap;padding:10px 0;border-bottom:1px solid {RULE}"><span style="flex:1;min-width:0;padding-right:4px">{S(n, 15, 400, INK, "display:block;line-height:19px")}</span>{cells(v, 15) if v else ""}<span style="flex-basis:100%">{tag}</span></div>')
    return out
SPACE = '<div style="flex:1"></div>'
def meal(rows, save="Save", kind="p", known=True, tail="", to="saved", what="Breakfast", back="now", name="", stands=False):
    body = table(rows, known)
    if stands: body = body.replace(CHEV(), "").replace('data-go="fix"', "")
    return sheet(top(what, back, name, not stands) + ("" if stands else add()) + body + SPACE + (tail or go(to, button(save, kind))), tall=True)
LATTE = [("Whole milk", "240 g · Breakfast yesterday", (146, 12, 8, 8), ""), ("Espresso", "60 g · Breakfast yesterday", (5, 1, 0, 0), "")]
BAR = ("Oat crunch bar", "1 bar, 40 g", (190, 29, 3, 7), ""); YOG = ("Vanilla yogurt", "1 cup, 150 g", (140, 20, 8, 3), "")
EGGS = [("Scrambled eggs", "2 large · Estimated", (182, 2, 12, 13), ""), ("Banana", "1 medium", (105, 27, 1, 0), "unsure")]
WORDS = "two scrambled eggs and a banana"
BOWL = [("White rice, cooked", "1 cup", (205, 45, 4, 0), ""), ("Grilled chicken thigh", "1 medium", (210, 0, 26, 11), ""), ("Teriyaki sauce", "2 tbsp", (48, 9, 2, 0), ""), ("Steamed broccoli", "1 cup", (55, 8, 4, 1), "")]
def two(a, b): return f'<div style="display:flex;gap:12px;flex:none"><div style="flex:1;display:grid">{a}</div><div style="flex:1;display:grid">{b}</div></div>'
def typing(text, rows, to, est="wait", back="open", name="", what="Breakfast"):
    end = two(go("own", button("Enter figures", "q", 8)), go(est, button("Add", "q" if rows else "p", 8))) if text else f'<div style="flex:none">{go("own", button("Enter figures", "q", 8))}</div>'
    return sheet(top(what, back, name) + add(text, True) + listed(rows, to) + SPACE + end, keys=True)

def saved(name, total, first="Bolus", when="Breakfast · 8:10"):
    act = lambda fill, ink, i, c, t, to: go(to, f'<div class="btn" style="background:{fill};color:{ink};gap:8px">{icon(i, 22, c)}{t}</div>')
    fig = '<div style="display:flex;margin-top:14px">' + "".join(f'<span style="flex:1">{S(v, 22, 600 if k == 1 else 400, INK, "display:block")}{S(h, 12, 400, INK if k == 1 else META)}</span>' for k, (v, h) in enumerate(zip(total, M["HEADS"]))) + '</div>'
    return sheet(f'<div style="display:flex;align-items:center;gap:8px;height:32px">{icon("check", 22, INK, 2.4)}{S("Saved in SparkyFitness", 20, 600, INK, "flex:1")}{go("now", S("Done", 17, 600, BLUE, "height:48px;display:flex;align-items:center"))}</div><div style="margin-top:12px">{S(name, 17, 400, INK, "display:block")}{S(when, 14, 400, META)}</div>{fig}<div style="display:flex;gap:12px;margin-top:20px">{act(BLUE, ONBLUE, "drop", ONBLUE, first, "bolusfull")}{act(RAIL, INK, "carbs", MEAL, "Log carbs", "logfull")}</div>')
LINE = lambda to="frombolus": go(to, row(S("Meal"), icon("chev", 20, META, 2)))
def bolus(carbs="", name="", line="frombolus"):
    said = S("Carbs", 17, 400, INK, "display:block") + (S(name, 14, 400, META) if name else "")
    return sheet(title("Bolus", False) + row(S("Pre-bolus"), SW(False)) + row(f"<span>{said}</span>", field(carbs, not carbs)) + LINE(line) + row(S("Blood sugar"), field("212", unit=None))
                 + row(S("Correction"), f'<span style="display:flex;gap:14px;align-items:center">{S("+ 2.20 " + S("U", 13, 400, META), 17, 600)}{SW(True)}</span>') + button("Next", "p", 6))
def log(v="", name=""):
    f = f'<div style="flex:7;height:56px;border-radius:16px;background:{RAIL};border:2px solid {MEAL};display:flex;align-items:center;justify-content:space-between;padding:0 14px">{S("Carbs", 15, 400, META)}<span>{S(v, 20, 600)}{CARET.replace(BLUE, MEAL)} {S("g", 15, 400, META)}</span></div>'
    c = f"background:{MEAL};color:#071c1c" if v else f"background:{RAIL};color:{META}"
    return sheet(title("Log carbs", False) + f'<div style="display:flex;gap:12px;margin-top:12px">{f}<div class="btn" style="flex:3;{c}">Log</div></div>' + (f'<div style="margin-top:8px">{S(name, 14, 400, META)}</div>' if name else "") + LINE("open"))
def figures(name, vals, unit="g", amount="", on=1, called=None, say="", done=True, to="mixed", remove=True, again=False):
    f = lambda k, h, v, u: row(S(h), field(v, k == on, u))
    box = f'<span style="width:212px;height:42px;border-radius:12px;background:{RAIL};border:{2 if on < 0 else 1}px solid {BLUE if on < 0 else "#6b6259"};display:flex;align-items:center;padding:0 14px"><span style="font-size:17px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis">{name if called is None else called}</span>{CARET if on < 0 else ""}</span>'
    body = row(S("Name"), box) + f(0, "Amount", amount, unit) + "".join(f(k+1, h, v, "g" if k else None) for k, (h, v) in enumerate(zip(M["HEADS"], vals)))
    end = go(to, button("Done", "p" if done else "off"))
    return sheet(title(name) + (f'<div style="display:flex;align-items:center;justify-content:space-between;min-height:48px">{S(say, 15, 500, AMBER)}{S("Try again", 15, 600, BLUE)}</div>' if again else words(say) if say else "") + body + SPACE + (two(go(to, button("Remove", "q")), end) if remove else f'<div style="flex:none">{end}</div>'), tall=True)
def scanner():
    bars = "".join(f'<i style="width:{w}px;height:120px;background:#1b1b1b;margin-right:{g}px"></i>' for w, g in zip([3, 1, 4, 2, 1, 3, 2, 5, 1, 2, 4, 1, 3, 2, 1, 4, 2, 3, 1, 2]*2, [2, 3, 1, 2, 4, 2, 1, 3, 2, 2]*4))
    return (f'<div class="ph" data-go="bar" style="background:#3a3a3c"><div style="padding:46px 20px 0;display:flex;justify-content:space-between">{icon("x", 26, "#fff", 2)}<span></span></div>'
            f'<div style="margin:150px 30px 0;height:200px;border-radius:20px;border:3px solid #fff;display:flex;align-items:center;justify-content:center;background:#e9e6df;overflow:hidden">{bars}</div><div style="text-align:center;margin-top:28px;color:#fff;font-size:17px">Google\'s scanner</div></div>')

# Two other ideas for the whole, to set the first against.
def inside():
    a = "".join(f'<div style="display:flex;align-items:center;min-height:44px;border-bottom:1px solid {RULE}">{S(t, 15, 400, INK, "flex:1")}{icon("chev", 18, META, 2)}</div>' for t in ("Describe", "Eaten before", "Scan barcode", "Enter figures"))
    return sheet(title("Bolus", False) + row(S("Pre-bolus"), SW(False)) + row(S("Carbs"), field("", True)) + f'<div style="margin-left:16px">{a}</div>' + row(S("Blood sugar"), field("212", unit=None)) + row(S("Correction"), SW(True)) + button("Next", "p", 6))
def chat():
    me = lambda t: f'<div style="align-self:flex-end;max-width:240px;background:#2f4058;border-radius:16px;padding:10px 14px;margin-top:12px;font-size:15px;line-height:20px">{t}</div>'
    it = lambda t, rows: f'<div style="align-self:flex-start;width:270px;background:{RAIL};border-radius:16px;padding:10px 14px;margin-top:12px;font-size:15px;line-height:22px">{t}' + "".join(f'<div style="display:flex;justify-content:space-between">{S(n, 15)}{S(str(v) + " g", 15, 600)}</div>' for n, v in rows) + '</div>'
    return sheet(top() + f'<div style="display:flex;flex-direction:column;flex:1">{me(WORDS)}{it("", [("Scrambled eggs", 2), ("Banana", 27)])}{me("Barcode 0 12345 67890 5")}{it("", [("Oat crunch bar", 29)])}{me("only half the banana")}{it("", [("Banana", 14), ("Total", 45)])}</div>' + add() + button("Save, 45 g carbs"), tall=True)

# Settings, Claude: SparkyFitness's page with the key alone.
def claude(on=False):
    page = M["connect"]("on" if on else "").replace("SparkyFitness", "Claude")
    if on: return page.replace("Server", "API key").replace("food.example.com", "Connected")
    return re.sub(r'<div style="margin-top:14px"><span[^>]*>Server address</span>.*?</div></div>', "", page, count=1)
MANY = [("Miso soup", "1 bowl", (84, 8, 6, 3), ""), ("Edamame", "1/2 cup", (94, 7, 9, 4), ""), ("Pickled ginger", "1 tbsp", (8, 2, 0, 0), ""), ("Green tea with honey", "1 mug", (64, 17, 0, 0), "unsure"), ("Homemade sourdough grilled cheese sandwich", "1 sandwich", (1180, 112, 38, 64), "")]

NAME = "Scrambled eggs, banana, oat crunch bar"
MIX = EGGS + [BAR]
SAME = "dinner today was the same as lunch yesterday"
wait = [(WORDS, "", None, "wait")]
STUCK = f'<div style="flex:none">{button("Save", "off")}</div>'
P = {
 "now": ("Now", PH(base())),
 "running": ("While a bolus runs, as shipped", PH("", "now_bolusRunning")),
 "waiting": ("Saved, carbs not used yet", sheet(top() + add() + f'<div style="margin-top:6px;overflow:hidden;min-height:0">{had("Iced latte", "Breakfast 8:10 · Saved, carbs not used", 13, "savedlatte")}{"".join(had(*r) for r in EATEN[1:])}</div>' + SPACE, tall=True)),
 "open": ("Meal, as it opens", sheet(top() + add() + listed(EATEN) + SPACE, tall=True)),
 "latte": ("A tap adds it", meal(LATTE, to="savedlatte", name="Iced latte").replace('data-go="type"', 'data-go="more"')),
 "more": ("A tap on Add food", typing("", EATEN[1:6], "both", back="latte", name="Iced latte")),
 "both": ("Two usuals", meal(LATTE + [("Oatmeal", "1 cup · Breakfast Tuesday", (158, 27, 6, 3), ""), ("Banana", "1 medium · Breakfast Tuesday", (105, 27, 1, 0), "")], name="Iced latte, oatmeal with banana")),
 "savedlatte": ("Saved in SparkyFitness", saved("Iced latte", (151, 13, 8, 8)).replace("bolusfull", "bolusfulllatte").replace("logfull", "logfulllatte")),
 "bolusfulllatte": ("Bolus, carbs in", bolus("13", "Iced latte")), "logfulllatte": ("Log carbs, carbs in", log("13", "Iced latte")),
 "type": ("Typing", typing(WORDS, [], "latte")),
 "wait": ("Estimating", meal(wait, known=False, tail=STUCK)),
 "scan": ("Barcode", scanner()),
 "bar": ("Barcode added meanwhile", meal(wait + [BAR], known=False, tail=STUCK)),
 "mixed": ("Everything in", meal(MIX, name=NAME)),
 "fix": ("A tap on a row", figures("Oat crunch bar", (190, 29, 3, 7), "bar", "1", 0)),
 "own": ("Enter figures", figures("Protein shake", ("", "", "", ""), "g", "", 0, done=False, to="mixed", remove=False)),
 "saved": ("Saved in SparkyFitness", saved(NAME, tuple(sum(r[2][k] for r in MIX) for k in range(4)))),
 "bolusfull": ("Bolus, carbs in", bolus("58", NAME)), "logfull": ("Log carbs, carbs in", log("58", NAME)),
 "bolus": ("Bolus, started first", bolus()), "log": ("Log carbs, started first", log()),
 "frombolus": ("Meal, from Bolus", meal(LATTE, "Save, use 13 g", to="bolusfulllatte", back="bolus", name="Iced latte")),
 "same": ("Said as a sentence", typing(SAME, [], "sameadded", est="looking", what="Dinner")),
 "looking": ("Finding it in the diary", meal([(SAME, "", None, "look")], known=False, tail=STUCK, what="Dinner")),
 "sameadded": ("Found, with what it is and when", meal([("Turkey sandwich", "1 sandwich · Lunch yesterday", (380, 41, 26, 13), "")], what="Dinner", name="Turkey sandwich")),
 "noclaude": ("Claude does not answer", meal([(SAME, "", None, "Can't reach Claude")], known=False, tail=STUCK, what="Dinner")),
 "empty": ("Nothing eaten yet", sheet(top() + add() + SPACE, tall=True)),
 "unread": ("Diary not read", sheet(top() + add() + f'<div style="display:flex;align-items:center;justify-content:space-between;min-height:48px;margin-top:4px">{S("Can&apos;t reach SparkyFitness", 15, 500, AMBER)}{S("Try again", 15, 600, BLUE)}</div>' + SPACE, tall=True)),
 "many": ("More than fit", sheet(top(what := "Dinner", "now", "Teriyaki dinner") + add() + f'<div style="flex:1;min-height:0;overflow:hidden;-webkit-mask-image:linear-gradient(#000 calc(100% - 28px),transparent)">{table(BOWL + MANY)}</div>' + f'<div style="flex:none">{button("Save")}</div>', tall=True)),
 "claude": ("Settings, Claude", claude()), "claudeon": ("Connected", claude(True)),
 "reopened": ("Left, and opened again", meal([("Turkey sandwich", "1 sandwich · Lunch yesterday", (380, 41, 26, 13), "")], name="Turkey sandwich").replace('<div style="display:flex;margin-top:10px;flex:none">', f'<div style="display:flex;align-items:center;justify-content:space-between;min-height:48px;flex:none">{S("Started 7:20", 15, 400, META)}{S("Clear", 15, 600, BLUE)}</div><div style="display:flex;margin-top:0;flex:none">', 1)),
 "saving": ("Saving", meal(LATTE, name="Iced latte", stands=True, tail=f'<div class="btn" style="background:{RAIL};color:{META};gap:10px;flex:none">{SPIN}Saving</div>')),
 "savedonly": ("Saved, carbs already used", sheet(f'<div style="display:flex;align-items:center;gap:8px;height:32px">{icon("check", 22, INK, 2.4)}{S("Saved in SparkyFitness", 20, 600)}</div><div style="margin-top:12px">{S("Iced latte", 17, 400, INK, "display:block")}{S("Breakfast · 8:10", 14, 400, META)}</div>' + button("Done", "p", 20))),
 "second": ("A second meal, from Bolus", meal([BAR], "Save, add 29 g", name="Oat crunch bar", back="bolusfulllatte")),
 "typed": ("Another number typed in Carbs", meal(LATTE, "Save, use 13 g, not 30 g", name="Iced latte", back="bolus")),
 "claudepanel": ("A tap on Can't reach Claude", figures(SAME, ("", "", "", ""), "g", "", -1, called="", say="Can't reach Claude", done=False, again=True)),
 "ice": ("A few letters", typing("ice", [("Iced latte", "Breakfast yesterday", 13), ("Rice pudding", "Snack Sunday", 38), ("Ice cream", "Saved food · 1 cup", 24)], "latte")),
 "trouble": ("Rows with no carbs yet", meal([EGGS[0], ("a slice of my mom's pie", "", None, "Can't reach SparkyFitness"), ("Granola bites", "", None, "No carbs listed"), ("Barcode 012345678905", "", None, "Not found")], known=False, tail=STUCK)),
 "label": ("No carbs listed", figures("Granola bites", (140, "", 3, 6), "g", "30", 2, say="No carbs listed", done=False)),
 "pie": ("A tap on the one with no answer", figures("a slice of my mom's pie", ("", "", "", ""), "g", "", 0, say="Can't reach SparkyFitness", done=False, again=True)),
 "eggs": ("Words in", meal(EGGS, name="Scrambled eggs, banana").replace('data-go="scan"', 'data-go="mixed"')),
 "notfound": ("A barcode nobody knows", figures("Barcode 012345678905", ("", "", "", ""), "g", "", -1, called="", say="Not found", done=False)),
 "unsaved": ("Not saved", meal(LATTE, name="Iced latte", stands=True, tail=f'<div style="flex:none">{words("Meal not saved · Can&apos;t reach SparkyFitness")}{button("Try again", "p", 12)}</div>')),
 "a": ("A. The meal comes first", meal(MIX, name=NAME)), "b": ("B. More ways in, under Carbs", inside()), "c": ("C. A chat", chat()),
}
sheets = {"mw1-directions": "a b c", "mw2-usual-1": "now open latte", "mw2-usual-2": "savedlatte bolusfulllatte logfulllatte", "mw3-mixed-1": "type wait scan", "mw3-mixed-2": "bar mixed saved", "mw4-find": "ice same looking sameadded", "mw9-more": "more both waiting", "mw10-running": "now running",
          "mw5-correct": "fix own label", "mw6-trouble-1": "trouble pie notfound", "mw6-trouble-2": "unsaved", "mw8-hard": "noclaude empty unread many", "mw11-claude": "claude claudeon", "mw12-saves": "saving savedonly reopened", "mw13-carbs-in": "second typed claudepanel", "mw7-from-bolus": "bolus frombolus bolusfulllatte"}
for name, ids in sheets.items(): shoot(name, [P[i] for i in ids.split()])

uri = lambda m: f'url(data:{"image/png" if m[1].endswith("png") else "font/woff2"};base64,{base64.b64encode(open(m[1], "rb").read()).decode()})'
css = re.sub(r"""url\(['"]?file://([^)'"]+)['"]?\)""", uri, M["W"]["CSS"])
shot = lambda n: uri({1: f"{SHOTS}/{n}.png"})
pages = "".join(f'<section id="{k}"><div class="cap">{c}</div>{b}</section>' for k, (c, b) in P.items() if k not in "a b c running empty unread many claude claudeon reopened saving savedonly second typed".split())
pages = pages.replace(f"url(file://{SHOTS}/now_high.png)", "var(--now)")
os.makedirs(f"{HERE}/../build", exist_ok=True)
open(f"{HERE}/../build/meal-flow.html", "w").write(f"""<!doctype html><meta charset="utf-8"><title>Meal</title><style>{css}:root{{--now:{shot("now_high")}}}
section{{zoom:var(--z,1)}}body{{display:grid;place-items:center;min-height:100vh}}section{{display:none}}section.on{{display:block}}[data-go]:not([data-go=""]){{cursor:pointer}}.jump{{position:fixed;left:16px;top:16px;display:flex;flex-direction:column;gap:6px}}.jump a{{color:#2a2c31;font-size:14px;cursor:pointer}}</style>
<div class="jump">{"".join(f'<a data-go="{k}">{t}</a>' for k, t in (("now", "Start"), ("same", "Same as lunch yesterday"), ("ice", "A few letters"), ("trouble", "Rows with no carbs yet"), ("unsaved", "Not saved"), ("waiting", "Saved, carbs not used yet")))}</div>{pages}
<script>const show=i=>{{document.querySelectorAll("section").forEach(s=>s.classList.toggle("on",s.id===i));if(i==="wait")setTimeout(()=>document.getElementById("wait").classList.contains("on")&&show("eggs"),2500);if(i==="looking")setTimeout(()=>document.getElementById("looking").classList.contains("on")&&show("sameadded"),2500);if(i==="bar")setTimeout(()=>document.getElementById("bar").classList.contains("on")&&show("mixed"),2500)}};
document.addEventListener("click",e=>{{const t=e.target.closest("[data-go]");if(t&&t.dataset.go)show(t.dataset.go)}});const fit=()=>document.documentElement.style.setProperty("--z",Math.min(1.4,innerHeight/830));addEventListener("resize",fit);fit();show("now")</script>""")
