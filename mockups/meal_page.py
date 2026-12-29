"""Meal, designed whole (#419): what is cooked and usual now, a sentence, its result, and a share of a recipe, at 360x780 dp.
Every food and figure is made up. Usage: python3 meal_page.py   Writes build/meal-page.html, which works by touch, and now/mp*.png."""
import base64, os, re, subprocess, sys
HERE = os.path.dirname(os.path.abspath(__file__))
sys.argv = [sys.argv[0], "-none-"]          # load now.py's font, colors and icons without redrawing its sheets
W = {"__file__": f"{HERE}/now.py"}; exec(open(W["__file__"]).read(), W)
uri = lambda m: f'url(data:{"image/png" if m[1].endswith("png") else "font/woff2"};base64,{base64.b64encode(open(m[1], "rb").read()).decode()})'
font = re.sub(r"""url\(['"]?file://([^)'"]+)['"]?\)""", uri, W["CSS"])
now = uri({1: f"{HERE}/../harmonic-ui/src/test/snapshots/roborazzi/NowPictureTests/now_high.png"})
I = W["I"]
I["chev"] = '<path d="M9 5l7 7-7 7"/>'; I["pen"] = '<path d="M17 3a2.800 2.800 0 1 1 4 4L7.500 20.500 2 22l1.500-5.500z"/>'
I["scan"] = '<path d="M4 8V6a2 2 0 0 1 2-2h2M16 4h2a2 2 0 0 1 2 2v2M20 16v2a2 2 0 0 1-2 2h-2M8 20H6a2 2 0 0 1-2-2v-2M8 9v6M12 9v6M16 9v6"/>'
icon = W["icon"]
col = dict(ink="#f2ede2", meta="#a49c90", rule="#3f3833", surf="#221e1b", rail="#2b2622", blue="#7aa8e6", onblue="#0d1522", teal="#86bdbd")

STYLE = font + """
:root{--ink:%(ink)s;--meta:%(meta)s;--rule:%(rule)s;--surf:%(surf)s;--rail:%(rail)s;--blue:%(blue)s;--onblue:%(onblue)s;--teal:%(teal)s}
body{margin:0;min-height:100vh;display:grid;place-items:center;background:#ecedf1}
#phone{width:360px;height:780px;border-radius:30px;overflow:hidden;position:relative;background:NOW 0 0/360px 780px;color:var(--ink);zoom:var(--z,1);user-select:none}
#phone::before{content:"";position:absolute;inset:0;background:#000a}
.sh{position:absolute;inset:44px 0 0;background:var(--surf);border-radius:28px 28px 0 0;padding:26px 20px 28px;box-sizing:border-box;display:flex;flex-direction:column}
.sh::before{content:"";position:absolute;top:10px;left:162px;width:36px;height:4px;border-radius:2px;background:#6b6259}
.hd2{display:flex;align-items:center;height:44px;flex:none}.hd2 b{font-size:22px;font-weight:600;flex:1}.hd2 i{font-style:normal;color:var(--meta);font-size:15px;display:flex;align-items:center;gap:4px}
[data-go]{cursor:pointer}.m{color:var(--meta)}
.say{margin-top:6px;background:var(--rail);border:1px solid #6b6259;border-radius:20px;padding:14px 14px 10px;flex:none}
.say p{margin:0;font-size:17px;line-height:23px}.say p+p{text-wrap:balance;font-size:14px;line-height:20px;color:var(--meta);margin-top:2px}.say.on{border:2px solid var(--blue);padding:13px 13px 9px}
.line{display:flex;align-items:center;padding:12px 6px 12px 14px}.line>div{flex:1}.sc{width:44px;height:44px;display:grid;place-items:center}.tools .t:first-child{padding:0 8px 0 0}.tools{display:flex;gap:8px;margin-top:12px;align-items:center}.t{white-space:nowrap;height:44px;border-radius:22px;padding:0 10px;color:var(--meta);display:flex;align-items:center;gap:7px;font-size:15px;font-weight:500}.t.go{background:var(--blue);color:var(--onblue);font-weight:600;margin-left:auto;padding:0 20px}
h4{font-size:14px;font-weight:500;color:var(--meta);margin:20px 0 8px;flex:none}
.big{font-size:17px;font-weight:600;font-variant-numeric:tabular-nums}.g{font-size:13px;color:var(--meta);font-weight:400;margin-left:3px}
.r{display:flex;align-items:center;min-height:62px;padding:8px 0;box-sizing:border-box;border-bottom:1px solid var(--rule);gap:12px}.r:last-child{border:0}.r>div:first-child{flex:1;min-width:0}.r em{font-style:normal;display:block;font-size:17px;line-height:22px}.r small{display:block;font-size:13px;line-height:18px;color:var(--meta)}
.n{font-size:40px;line-height:44px;font-weight:600;margin-top:6px}.n u{font-size:17px;text-decoration:none;letter-spacing:0;margin-left:6px;color:var(--ink);font-weight:400}
.q{background:none;border-radius:0;display:flex;gap:12px;align-items:flex-start;padding:12px 0;margin-top:12px;border-top:1px solid var(--rule);color:var(--meta);font-size:14px;line-height:19px;flex:none}.q span{flex:1}.q u{color:var(--ink);text-decoration:none;font-weight:500}.nm{font-size:19px!important;white-space:nowrap;overflow:hidden;text-overflow:ellipsis;margin-right:6px}.hd2 svg{flex:none}.hd2 i{white-space:nowrap;margin-left:auto!important;padding-left:12px}.t.soft{background:var(--surf,#332e2a);color:var(--ink)}.fig span:last-child{background:var(--rail);border-radius:10px;padding:8px 12px;min-width:44px;text-align:right}.am{color:#d9a93f!important}.fig{padding:0;display:flex;align-items:center;justify-content:space-between;min-height:52px;border-bottom:1px solid var(--rule);font-size:16px}.fig span:first-child{color:var(--meta)}.two{display:flex;gap:10px}.two .save{flex:1}.alt{background:var(--rail)!important;color:var(--ink)!important}
.end{margin-top:auto;flex:none}.save{height:56px;border-radius:16px;background:var(--blue);color:var(--onblue);display:grid;place-items:center;font-size:17px;font-weight:600;margin-top:10px}
.more{height:48px;border-radius:24px;background:var(--rail);border:1px solid #6b6259;box-sizing:border-box;display:flex;align-items:center;padding:0 6px 0 16px;color:var(--meta);font-size:15px}.more i{margin-left:auto;display:flex;padding:8px}
.fr{display:flex;gap:6px}.short{inset:auto 0 0!important}.save.off{background:var(--rail);color:#766d63}.foods{max-height:341px;overflow-y:auto;min-height:0;flex:0 1 auto;}.fr span{flex:1 0 auto;padding:0 4px;height:48px;border-radius:14px;background:var(--rail);display:grid;place-items:center;font-size:16px;font-weight:500}.fr .on{background:var(--blue);color:var(--onblue);font-weight:600}
.keys{margin:auto -20px -28px;background:#1a1715;padding:8px 5px 26px}.keys div{display:flex;gap:5px;justify-content:center;margin-bottom:8px}.keys span{width:30px;height:42px;border-radius:7px;background:#332e2a;display:grid;place-items:center;font-size:19px}
.caret{display:inline-block;width:2px;height:21px;background:var(--blue);vertical-align:-4px;margin-left:1px}
.menu{position:fixed;left:16px;top:16px;display:grid;gap:10px;font-size:14px;color:#2a2c31}
""" % col
JS = """
const IC=ICONS, el=document.getElementById("phone");
const FR={"1/8":1/8,"1/4":1/4,"1/3":1/3,"1/2":1/2,"All":1}, REC={potato:["Roasted sweet potatoes","Cooked yesterday",[568,104,8,16]],soup:["Potato soup","Cooked Saturday",[1488,216,40,56]],lentil:["Lentil soup","Cooked Saturday, makes 6 servings",[190,28,12,3],"serving"],bread:["Sourdough bread","Scanned, 21 g carbs a slice",[110,21,4,1],"slice"]};
const UN={"1/2":.5,"1":1,"1 1/2":1.5,"2":2},parts=q=>q[3]?UN:FR;
let rec="potato", fr="";
const F={none:["Banana bread","Not found. Tap to fix",null],busy:["Grilled zucchini","150 g, estimating…",null],
 taco:["Beef tacos","2 tacos, estimated",[380,30,20,20]],bean:["Black beans","1/2 cup, estimated",[114,20,8,0]],mrice:["Mexican rice","1/2 cup, estimated",[130,24,3,3]],chip:["Tortilla chips","1 oz, estimated",[140,19,2,7]],guac:["Guacamole","2 tbsp, estimated",[45,2,1,4]],salsa:["Salsa","2 tbsp, estimated",[10,2,0,0]],beer:["Beer","12 oz, estimated",[153,13,2,0]],
 turkey:["Turkey breast","4 oz, as yesterday",[118,2,24,1]],rice:["Brown rice","1/2 cup, as yesterday",[109,23,2,1]],zuc:["Grilled zucchini","150 g, estimated",[32,5,2,1]],
 yam:["Sweet potatoes","150 g",[135,26,3,0]],tom:["Cherry tomatoes","50 g",[9,2,0,0]],milk:["Whole milk","240 g",[146,12,8,8]],esp:["Espresso","60 g",[5,1,0,0]],
 bread:["Sourdough bread","2 slices, scanned",[220,42,8,2]],mayo:["Mayonnaise","12 g, estimated",[82,0,0,9]],tb:["Turkey breast","4 oz, estimated",[118,2,24,1]],ched:["Cheddar","1 oz, estimated",[115,1,7,9]]};
const MEALS={swap:{name:"Turkey, rice, zucchini",say:"Same lunch as yesterday, no tomatoes. Swap sweet potatoes for grilled zucchini 150g",foods:["rice","zuc","turkey"],gone:["yam","tom"]},
 same:{name:"Yesterday’s lunch",foods:["yam","rice","turkey","tom"]},latte:{name:"Iced latte",foods:["milk","esp"]},
 shared:{foods:["shared"]},
 miss:{name:"Yesterday’s lunch",say:"Same lunch as yesterday, plus a slice of the banana bread from Sunday",foods:["none","yam","rice","turkey","tom"]},
 wait:{name:"Yesterday’s lunch",say:"Same lunch as yesterday, plus 150g grilled zucchini",foods:["busy","yam","rice","turkey","tom"]},
 long:{name:"Taco night",say:"Tacos, beans, rice, chips and guac, and a beer",foods:["taco","bean","mrice","chip","guac","salsa","beer"]},
 sand:{name:"Turkey sandwich",say:"12g mayo, 4oz turkey breast, 1oz cheddar",foods:["bread","tb","ched","mayo"]}};
const head=(t,back,ren)=>`<div class="hd2">${back?`<span data-go="open" style="display:flex;margin:0 8px 0 -4px">${IC.back}</span>`:""}<b ${ren?'data-go="name" class="nm"':""}>${t}</b>${ren?IC.pen:""}<i>Lunch ${IC.down}</i></div>`;
const num=(v,u="g")=>`<span class="big">${v}<span class="g">${u}</span></span>`;
const sum=l=>l.reduce((t,v)=>t.map((x,i)=>x+v[i]),[0,0,0,0]);
const line=v=>`${v[0]} calories · ${v[2]} g protein · ${v[3]} g fat`;
const total=v=>`<div class="n">${v[1]}<u>g carbs</u></div><div class="m" style="font-size:14px;margin-top:4px">${v[0]==="–"?"Waiting for one food":line(v)}</div>`;
const row=(n,s,to)=>`<div class="r" data-go="${to}"><div><em>${n}</em><small>${s}</small></div></div>`;
const keys=`<div class="keys">${["qwertyuiop","asdfghjkl","zxcvbnm"].map(l=>`<div>${[...l].map(c=>`<span>${c}</span>`).join("")}</div>`).join("")}<div><span style="width:200px"></span></div></div>`;
const typing=(t,to,under,add="",title="Meal")=>head(title,1)+`<div class="say on"><p style="min-height:69px">${t}<s class="caret"></s></p><div class="tools"><span class="t" data-go="share:bread">${IC.scan}</span><span class="t">Enter numbers</span><span class="t go ${add}" data-go="${to}">Add</span></div></div>${under}${keys}`;
const panel=(t,rows,to,top="")=>head(t,1).replace(/<i>.*<\/i>/,"").replace('data-go="open"',`data-go="${to}"`)+(top||`<div class="m" style="font-size:14px;line-height:20px">As yesterday. The amount changes the rest.</div>`)+`<div>${rows.map(([a,b])=>`<div class="fig"><span>${a}</span><span>${b}</span></div>`).join("")}</div><div class="two" style="margin-top:8px">${t==="Banana bread"?'<div class="save alt" data-go="miss">Remove</div><div class="save off">Done</div>':`<div class="save alt" data-go="${to}">Remove</div><div class="save" data-go="${to}">Done</div>`}</div>`;
const S={
 open:()=>head("Meal",1)+`<div class="say line" data-go="type"><div><p>Type what you’re eating</p><p>“Same lunch as yesterday,<br>no tomatoes”</p></div><span class="sc" data-go="share:bread">${IC.scan}</span></div>
  <h4>Cooked this week</h4><div>${Object.entries(REC).slice(0,2).map(([k,r])=>row(r[0],r[1].replace("Cooked ","").replace(/^y/,"Y"),"share:"+k)).join("")}<div class="r" data-go="cooked" style="min-height:48px"><div class="m" style="font-size:15px">5 more</div>${IC.chev}</div></div>
  <h4>Lunch again</h4><div>${row("Yesterday’s lunch","Turkey, rice, sweet potatoes, tomatoes","same")}${row("Chicken rice bowl","4 of your last 10 lunches","")}${row("Turkey sandwich","Lunch Friday","")}</div>`,
 type:()=>typing(MEALS.swap.say,"swap",""),
 find:()=>typing("sweet","",`<h4>Matches</h4><div>${row("Roasted sweet potatoes","Cooked yesterday","share:potato")}${row("Yesterday’s lunch","Turkey, rice, sweet potatoes, tomatoes","same")}${row("Burger and fries","Friday, “burger, half the sweet potato fries”","")}</div>`,"soft"),
 more:()=>typing("","","","soft","Add to meal").replace('data-go="open"','data-go="swap"'),
 meal:k=>{if(k==="shared"){const q=REC[rec];F.shared=[q[0],q[3]?`${fr} ${q[3]}${UN[fr]>1?"s":""}`:`${fr==="All"?"Whole recipe":fr+" of the recipe"}, ${q[1].toLowerCase()}`,q[2].map(x=>Math.round(x*parts(q)[fr]))]}const m=MEALS[k],l=m.foods.map(f=>F[f]),ok=l.every(f=>f[2]),v=ok?sum(l.map(f=>f[2])):["–","–","–","–"],busy=m.foods.includes("busy");
  return head(m.name||l[0][0],1,1)+total(v).replace("Waiting for one food",busy?"Waiting for grilled zucchini":"Banana bread needs carbs")+(m.say?`<div class="q" data-go="type"><span>“${m.say}”</span><u>Edit</u></div>`:'<div style="height:12px"></div>')
  +`<div class="foods" style="border-top:1px solid var(--rule)">${l.map(f=>`<div class="r" data-go="${f===F.none?"fix":f===F.busy?"":"food"}"><div><em>${f[0]}</em><small ${f===F.none?'class="am"':""}>${f[1]}</small></div>${num(f[2]?f[2][1]:"–")}</div>`).join("")}</div>`
  +(m.gone?`<div class="m" style="font-size:14px;line-height:20px;padding-top:10px;border-top:1px solid var(--rule)">Left out: ${m.gone.map(g=>F[g][0].toLowerCase().replace(/ /g,"\u00a0")).join(", ")}</div>`:"")
  +`<div class="end"><div class="more" data-go="more">Type anything else<i>${IC.scan}</i></div><div class="save ${ok?"":"off"}" ${ok?'data-go="saved"':""}>Save</div></div>`},
 cooked:()=>head("Cooked this week",1).replace(/<i>.*<\/i>/,"")+`<div style="margin-top:6px">${row("Roasted sweet potatoes","Yesterday","share:potato")}${row("Potato soup","Saturday","share:soup")}${row("Lentil soup","Saturday, 6 servings","share:lentil")}${[["Banana muffins","Friday, 12 servings"],["Chili","Thursday"],["Granola","Wednesday, 10 servings"],["Pasta sauce","Wednesday"]].map(x=>row(x[0],x[1],"")).join("")}</div>`,
 food:()=>panel("Brown rice",[["Name","Brown rice"],["Amount","1/2 cup"],["Carbs","23 g"],["Calories","109"],["Protein","2 g"],["Fat","1 g"]],"swap"),
 fix:()=>panel("Banana bread",[["Name","Banana bread"],["Amount","1 slice"],["Carbs","–"],["Calories","–"],["Protein","–"],["Fat","–"]],"miss",`<div style="font-size:14px;line-height:20px;margin-bottom:6px"><span class="am">Not found in your meals or recipes.</span> <span class="m">Fill in the numbers, or have it estimated.</span></div><div class="save" style="margin:10px 0 6px">Estimate</div>`),
 name:()=>head("Meal name",1).replace(/<i>.*<\/i>/,"")+`<div class="say on" style="padding:13px"><p>Turkey, rice, zucchini<s class="caret"></s></p></div><div class="save" data-go="swap" style="margin:14px 0 18px">Done</div>${keys}`,
 saved:()=>head("Saved",0).replace(/<i>.*<\/i>/,"")+`<div class="m" style="font-size:14px">Turkey, rice, zucchini · Lunch</div><div class="n" style="margin-top:14px">30<u>g carbs</u></div><div class="save" style="margin-top:22px">Bolus</div><div class="two"><div class="save alt">Log carbs</div><div class="save alt" data-go="open">Done</div></div>`,
 left:()=>S.open().replace("<h4>Cooked",`<h4>Not finished</h4><div>${row("Turkey, rice, zucchini","Started 12:20","swap").replace(/<\/div>$/,'<span class="m" data-go="open" style="padding:12px 0 12px 16px;font-size:15px">Clear</span></div>')}</div><h4>Cooked`),
 unused:()=>S.open().replace("<h4>Cooked",`<h4>Saved, carbs not used</h4><div>${row("Turkey, rice, zucchini","Saved 12:24","saved")}</div><h4>Cooked`),
 other:()=>head("Roasted sweet potatoes",1).replace(/<i>.*<\/i>/,"")+`<div class="m" style="font-size:14px">Cooked yesterday</div><div class="n" style="margin-top:14px">17<u>g carbs</u></div><div class="m" style="font-size:14px;margin-top:4px">${line([95,17,1,3])}</div><h4>How much of the whole recipe?</h4><div class="say on" style="padding:13px;margin:0"><p>1/6<s class="caret"></s></p></div><div class="save" style="margin:14px 0 18px">Add</div><div class="keys">${["123","456","789"].map(l=>`<div>${[...l].map(c=>`<span style="width:108px">${c}</span>`).join("")}</div>`).join("")}<div>${["/","0",".","space"].map(c=>`<span style="width:80px;${c==="space"?"font-size:14px":""}">${c}</span>`).join("")}</div></div>`,
 dose:()=>S.meal("swap").replace(">Save<",">Save, use 30 g<"),
 share:k=>{if(k){const[a,b]=k.split("=");rec=a;fr=b||""}const r=REC[rec],v=fr?r[2].map(x=>Math.round(x*parts(r)[fr])):["–","–","–","–"];
  return head(r[0],1).replace(/<i>.*<\\/i>/,"")+`<div class="m" style="font-size:14px">${r[1]}</div><div class="n" style="margin-top:14px">${v[1]}<u>g carbs</u></div><div class="m" style="font-size:14px;margin-top:4px">${fr?line(v):"&nbsp;"}</div>`
  +`<h4>${r[3]?`How many ${r[3]}s?`:"How much of the whole recipe?"}</h4><div class="fr">${(r[3]?["1/2","1","1 1/2","2"]:Object.keys(FR)).map(f=>`<span data-fr="${f}" class="${f===fr?"on":""}">${f}</span>`).join("")}<span data-go="other">Other</span></div><div class="save ${fr?"":"off"}" style="margin-top:20px" ${fr?'data-go="shared"':""}>Add</div>`},
 again:()=>S.share("potato=1/4").replace(/<div class="save.*$/,`<div class="two" style="margin-top:20px"><div class="save alt" data-go="open">Remove</div><div class="save" data-go="shared">Done</div></div>`)};
const show=h=>{const[a,b]=h.split(":");const f=MEALS[a]?()=>S.meal(a):S[a];if(!f)return;el.innerHTML=`<div class="sh ${["share","again","other","food","fix","name","share:lentil","saved"].includes(a)?"short":""}">${f(b)}</div>`};
document.addEventListener("click",e=>{const f=e.target.closest("[data-fr]");if(f){fr=f.dataset.fr;return show("share")}const t=e.target.closest("[data-go]");if(t&&t.dataset.go)show(t.dataset.go)});
const fit=()=>document.documentElement.style.setProperty("--z",Math.min(1.4,innerHeight/(document.body.dataset.shot?780:810)));addEventListener("resize",fit);fit();show(location.hash.slice(1)||"open");
"""
import json
IC = {k: icon(k, s, c, w) for k, s, c, w in (("back", 22, col["ink"], 2), ("down", 16, col["meta"], 2), ("scan", 19, col["ink"], 2), ("pen", 16, col["meta"], 2), ("chev", 16, col["meta"], 2))}
page = f"""<!doctype html><meta charset="utf-8"><title>Meal</title><style>{STYLE.replace("NOW", now)}</style><div class="menu">{"".join(f'<a data-go="{k}">{t}</a>' for k, t in (("open", "Meal, as it opens"), ("type", "Typing a sentence"), ("find", "Typing one word"), ("more", "Adding to a meal"), ("share:bread", "A scan asks how many"), ("other", "Another share"), ("dose", "Opened from Bolus"), ("swap", "What the sentence became"), ("sand", "Scanned bread, typed filling"), ("share:potato", "A share of the sweet potatoes"), ("share:soup", "A share of the soup"), ("again", "A share, tapped again"), ("cooked", "Everything cooked this week"), ("share:lentil", "A recipe split into servings"), ("miss", "Something not found"), ("fix", "Fixing it"), ("wait", "Still estimating"), ("food", "One food"), ("name", "Renaming the meal"), ("long", "A long meal"), ("saved", "Saved"), ("left", "Left unfinished"), ("unused", "Saved, carbs not used")))}</div><div id="phone"></div><script>{JS.replace("ICONS", json.dumps(IC)).replace("${TEAL}", col["teal"])}</script>"""
os.makedirs(f"{HERE}/../build", exist_ok=True); path = os.path.realpath(f"{HERE}/../build/meal-page.html"); open(path, "w").write(page)
def shoot(nk):
    n, k = nk
    shot = path.replace("meal-page", f"meal-shot-{n}"); open(shot, "w").write(page.replace('<div class="menu">', '<style>.menu{display:none}body{display:block!important}</style><script>document.addEventListener("DOMContentLoaded",()=>document.body.dataset.shot=1)</script><div class="menu">'))
    subprocess.run([W["CHROME"], "--headless=new", "--disable-gpu", "--hide-scrollbars", "--force-device-scale-factor=2", "--window-size=500,780", "--virtual-time-budget=2000", f"--screenshot={HERE}/now/{n}.png", f"file://{shot}#{k}"], check=True, capture_output=True, timeout=60)
    subprocess.run(["sips", "-c", "1560", "720", "--cropOffset", "0", "0", f"{HERE}/now/{n}.png"], check=True, capture_output=True); os.remove(shot)
from concurrent.futures import ThreadPoolExecutor
with ThreadPoolExecutor(4) as pool: list(pool.map(shoot, (("mp1-open", "open"), ("mp2-type", "type"), ("mp3-result", "swap"), ("mp4-share", "share:potato=1/4"), ("mp4-again", "again"), ("mp6-find", "find"), ("mp5-scan", "sand"), ("mp17-cooked", "cooked"), ("mp18-more", "more"), ("mp19-scanned", "share:bread"), ("mp20-other", "other"), ("mp21-frombolus", "dose"), ("mp7-notfound", "miss"), ("mp8-fix", "fix"), ("mp9-waiting", "wait"), ("mp10-food", "food"), ("mp11-name", "name"), ("mp12-servings", "share:lentil=1"), ("mp13-long", "long"), ("mp14-saved", "saved"), ("mp15-unfinished", "left"), ("mp16-unused", "unused"))))
