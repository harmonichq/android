"""Meal asks which dish of a menu he has (#471): the app's own test pictures with the new parts drawn over them.
Every restaurant, dish and figure is made up. Usage: python3 meal_which.py   Writes now/mx1-row.png to mx5-three.png, and all of them in mx-all.png."""
import base64, os, subprocess
HERE = os.path.dirname(os.path.abspath(__file__)); UI = f"{HERE}/../harmonic-ui/src"
SHOTS = f"{UI}/test/snapshots/roborazzi/MealPictureTests"; OUT = os.environ.get("OUT", f"{HERE}/now")
CHROME = "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome"
b64 = lambda p: base64.b64encode(open(p, "rb").read()).decode()
FACE = "".join(f"@font-face{{font-family:Inter;font-weight:{w};src:url(data:font/ttf;base64,{b64(f'{UI}/main/res/font/inter_{n}.ttf')})}}" for w, n in ((400, "regular"), (500, "medium"), (600, "semibold")))
INK, META, RULE, SURF, RAIL, AMBER = "#f2ede2", "#a49c90", "#3f3833", "#221e1b", "#2b2622", "#d7a75c"
CSS = FACE + f"""*{{box-sizing:border-box}}body{{margin:0;background:#ecedf0;font-family:Inter;color:{INK};font-size:17px}}.all{{display:flex;gap:20px;padding:20px}}
.cap{{color:#222;font-size:15px;font-weight:600;height:30px}}.ph{{width:360px;height:780px;position:relative;overflow:hidden;background-size:360px 780px}}
.over{{position:absolute;left:0;right:0;background:{SURF};padding:0 20px}}
.sheet{{position:absolute;left:0;right:0;bottom:0;min-height:346px;background:{SURF};border-radius:28px 28px 0 0;padding:0 20px 18px;display:flex;flex-direction:column}}.grip{{width:36px;height:4px;border-radius:2px;background:#6b6259;margin:12px auto 18px}}
h3{{font-size:20px;line-height:24px;font-weight:600;margin:0;display:flex;gap:8px;align-items:center}}.meta{{font-size:14px;line-height:20px;color:{META};margin-top:2px}}
.head{{display:flex;font-size:12px;line-height:16px;color:{META};margin-top:14px;padding-bottom:6px;border-bottom:1px solid {RULE}}}.r{{display:flex;align-items:center;min-height:61px;border-bottom:1px solid {RULE}}}
.w{{flex:1;padding:8px 12px 8px 0;line-height:22px}}small{{display:block;font-size:13px;line-height:18px;color:{META}}}small.am{{color:{AMBER}}}
.f{{font-size:15px;text-align:right}}.head .f{{font-size:12px}}.btn{{height:56px;border-radius:16px;background:{RAIL};font-weight:600;display:flex;align-items:center;justify-content:center;margin-top:20px}}"""
W = (44, 48, 48, 42)
def phone(shot, body): return f'<div class="ph" style="background-image:url(data:image/png;base64,{b64(f"{SHOTS}/{shot}.png")})">{body}</div>'
def figures(them, bold=False): return "".join(f'<span class="f" style="width:{w}px;{"font-weight:600" if bold else ""}">{t}</span>' for w, t in zip(W, them))
def food(name, under, them, amber=False): return f'<div class="r"><div class="w">{name}<small{" class=am" if amber else ""}>{under}</small></div>{figures(them)}</div>'
def sheet(title, his, dishes):
    rows = "".join(f'<div class="r"><div class="w">{n}<small>{u}</small></div><span class="f" style="width:48px">{c}</span><span class="f" style="width:56px">{g} g</span></div>' for n, u, c, g in dishes)
    return phone("mp4-share", f'<div class="sheet"><div class="grip"></div><h3><svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="{INK}" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M20 12H4M10 6l-6 6 6 6"/></svg>{title}</h3><div class="meta">{his}</div>'
        f'<div class="head"><span class="w" style="padding:0;line-height:16px">Web estimates</span><span class="f" style="width:48px">Cal</span><span class="f" style="width:56px">Carbs</span></div>{rows}<div style="flex:1"></div><div class="btn">None of these</div></div>')
def table(total, lacks, tacos):
    line = '<div class="meta" style="margin-top:8px">Fish tacos needs a choice</div>' if lacks else ""
    return phone("mv6-nothing" if lacks else "mv2-done", f'<div class="over" style="top:164px;height:240px"><div style="display:flex;align-items:center;height:24px"><span style="flex:1;font-size:15px;color:{META}">Total</span>{figures(total, True)}</div>{line}<div style="border-top:1px solid {RULE};margin-top:9px"></div>'
        f'<div style="display:flex;font-size:14px;line-height:19px;color:{META};padding:14px 0 12px;border-bottom:1px solid {RULE}"><span style="flex:1">“Burger Barn medium fry, and the fish tacos from Casa Luna”</span><b style="color:{INK};font-weight:500;padding-left:12px">Edit</b></div>'
        + food("Medium fry", "1 medium, from FatSecret", ("330", "43 g", "4 g", "16 g")) + tacos + "</div>")
DASH = ("–",) * 4
ALL = sorted([("mx1-row", "1. His words fit two dishes", table(DASH, True, food("Fish tacos", "Which one?<br>2 dishes fit", DASH, True))),
    ("mx2-which", "2. The row, tapped", sheet("Which one?", "“Fish tacos”, Casa Luna", [("Baja fish tacos", "Battered cod, slaw. 3 tacos", 640, 58), ("Grilled fish tacos", "Mahi, mango salsa. 3 tacos", 480, 39)])),
    ("mx3-size", "3. Two sizes of one dish", sheet("Which size?", "“Fries”, Casa Luna", [("Side fries", "1 side", 280, 36), ("Large fries", "1 large", 620, 78)])),
    ("mx5-three", "5. Three dishes, with long names", sheet("Which one?", "“Chicken bowl”, Casa Luna", [("Chipotle chicken burrito bowl with cilantro rice", "Black beans, corn, avocado. 1&nbsp;bowl", 890, 96), ("Chicken fajita bowl", "Peppers, onion, no rice. 1 bowl", 520, 24), ("Kids chicken bowl", "Rice, cheese. 1 small bowl", 410, 47)])),
    ("mx4-chosen", "4. Baja fish tacos, tapped", table(("970", "101 g", "35 g", "46 g"), False, food("Baja fish tacos", "3 tacos, web estimate", ("640", "58 g", "31 g", "30 g"))))])
def shoot(name, items, caps):
    p = f"{OUT}/{name}"
    open(p + ".html", "w").write(f'<!doctype html><meta charset="utf-8"><style>{CSS}{"" if caps else ".all{padding:0}"}</style><div class="all">' + "".join(f'<div>{f"<div class=cap>{c}</div>" if caps else ""}{b}</div>' for _, c, b in items) + "</div>")
    size = (len(items) * 380 + 20, 850) if caps else (360, 780)
    subprocess.run([CHROME, "--headless=new", "--disable-gpu", "--hide-scrollbars", f"--force-device-scale-factor={2 if caps else 3}", f"--window-size={size[0]},{size[1]}", f"--screenshot={p}.png", f"file://{p}.html"], check=True, capture_output=True, timeout=60)
    os.remove(p + ".html")
for one in ALL: shoot(one[0], [one], False)
shoot("mx-all", ALL, True)
