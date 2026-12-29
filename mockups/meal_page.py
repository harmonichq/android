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
.say p{margin:0;font-size:19px;line-height:26px}.say p+p{font-size:15px;line-height:21px;color:var(--meta);margin-top:2px}.say.on{border:2px solid var(--blue);padding:13px 13px 9px}
.tools{display:flex;gap:8px;margin-top:12px;align-items:center}.t{white-space:nowrap;height:44px;border-radius:22px;background:#3b3430;padding:0 14px;display:flex;align-items:center;gap:7px;font-size:15px;font-weight:500}.t.go{background:var(--blue);color:var(--onblue);font-weight:600;margin-left:auto;padding:0 20px}
h4{font-size:14px;font-weight:500;color:var(--meta);margin:20px 0 8px;flex:none}
.tiles{display:flex;gap:10px}.tile{flex:1;background:var(--rail);border-radius:18px;padding:12px 14px 13px}.tile .a{display:flex;justify-content:space-between;align-items:flex-start}
.tile strong{display:block;font-size:16px;line-height:20px;font-weight:500;margin-top:8px;min-height:40px;margin-bottom:6px}.tile .m{font-size:13px}
.big{font-weight:600;font-variant-numeric:tabular-nums}.g{font-size:13px;color:var(--meta);font-weight:400;margin-left:3px}
.r{display:flex;align-items:center;min-height:62px;padding:8px 0;box-sizing:border-box;border-bottom:1px solid var(--rule);gap:12px}.r:last-child{border:0}.r>div:first-child{flex:1;min-width:0}.r em{font-style:normal;display:block;font-size:17px;line-height:22px}.r small{display:block;font-size:13px;line-height:18px;color:var(--meta)}
.top2{display:flex;margin-top:2px;flex:none;align-items:flex-end}.top2 .n{margin-bottom:-9px}.n{font-size:76px;line-height:76px;font-weight:500;letter-spacing:-.03em;color:var(--teal)}.n u{font-size:22px;text-decoration:none;letter-spacing:0;margin-left:6px;color:var(--ink);font-weight:400}
.side{margin-left:auto;font-size:15px;line-height:24px;display:grid;grid-template-columns:auto auto;column-gap:10px}.side b{text-align:right;font-weight:600}.side span{color:var(--meta)}
.q{display:flex;gap:12px;align-items:center;background:var(--rail);border-radius:14px;padding:10px 14px;margin:14px 0 4px;font-size:14px;line-height:19px;flex:none}.q span{flex:1}
.f{padding:12px 0 0;flex:none}.foods svg,.pie{flex:none}.f.gone{padding:9px 0 0}.l svg{margin-right:-4px}.f .l{display:flex;align-items:center;gap:8px}.f em{font-style:normal;font-size:17px;flex:1;line-height:22px}.f small{font-size:13px;color:var(--meta);line-height:18px}.track{height:4px;border-radius:2px;background:#3b3430;margin-top:7px}.fill{height:4px;border-radius:2px;background:var(--teal)}
.gone em{text-decoration:line-through;color:var(--meta)}.gone .big{color:var(--meta);font-weight:400}
.end{margin-top:auto;flex:none}.save{height:56px;border-radius:16px;background:var(--blue);color:var(--onblue);display:grid;place-items:center;font-size:17px;font-weight:600;margin-top:10px}
.more{height:48px;border-radius:24px;background:var(--rail);border:1px solid #6b6259;box-sizing:border-box;display:flex;align-items:center;padding:0 6px 0 16px;color:var(--meta);font-size:15px}.more i{margin-left:auto;display:flex;padding:8px}
.fr{display:flex;gap:6px}.short{inset:auto 0 0!important}.save.off{background:var(--rail);color:#766d63}.foods{overflow-y:auto;min-height:0;flex:0 1 auto;margin-bottom:10px}.fr span{flex:1 0 auto;padding:0 4px;height:48px;border-radius:14px;background:#3b3430;display:grid;place-items:center;font-size:16px;font-weight:500}.fr .on{background:var(--blue);color:var(--onblue);font-weight:600}
.keys{margin:auto -20px -28px;background:#1a1715;padding:8px 5px 26px}.keys div{display:flex;gap:5px;justify-content:center;margin-bottom:8px}.keys span{width:30px;height:42px;border-radius:7px;background:#332e2a;display:grid;place-items:center;font-size:19px}
.caret{display:inline-block;width:2px;height:21px;background:var(--blue);vertical-align:-4px;margin-left:1px}
.menu{position:fixed;left:16px;top:16px;display:grid;gap:10px;font-size:14px;color:#2a2c31}
""" % col
JS = """
const IC=ICONS, el=document.getElementById("phone");
const FR={"1/8":1/8,"1/4":1/4,"1/3":1/3,"1/2":1/2,"All":1}, REC={potato:["Roasted sweet potatoes","Cooked yesterday",[568,104,8,16]],soup:["Potato soup","Cooked Saturday",[1488,216,40,56]]};
let rec="potato", fr="";
const F={turkey:["Turkey breast","4 oz, as yesterday",[118,2,24,1]],rice:["Brown rice","1/2 cup, as yesterday",[109,23,2,1]],zuc:["Grilled zucchini","150 g, estimated",[32,5,2,1]],
 yam:["Sweet potatoes","150 g",[135,26,3,0]],tom:["Cherry tomatoes","50 g",[9,2,0,0]],milk:["Whole milk","240 g",[146,12,8,8]],esp:["Espresso","60 g",[5,1,0,0]],
 bread:["Sourdough bread","2 slices, 21 g each, scanned",[220,42,8,2]],mayo:["Mayonnaise","12 g, estimated",[82,0,0,9]],tb:["Turkey breast","4 oz, estimated",[118,2,24,1]],ched:["Cheddar","1 oz, estimated",[115,1,7,9]]};
const MEALS={swap:{say:"Same lunch as yesterday, no tomatoes. Swap sweet potatoes for grilled zucchini 150g",from:"Changed from yesterday’s lunch, 53 g",foods:["rice","zuc","turkey"],gone:["yam","tom"]},
 same:{from:"Lunch yesterday",foods:["yam","rice","turkey","tom"]},latte:{from:"Your usual latte",foods:["milk","esp"]},
 shared:{foods:["shared"]},
 sand:{say:"12g mayo, 4oz turkey breast, 1oz cheddar",foods:["bread","tb","ched","mayo"]}};
const head=(t,back)=>`<div class="hd2">${back?`<span data-go="open" style="display:flex;margin:0 8px 0 -4px">${IC.back}</span>`:""}<b>${t}</b><i>Lunch ${IC.down}</i></div>`;
const num=(v,s=20)=>`<span class="big" style="font-size:${s}px">${v}<span class="g">g</span></span>`;
const pie=(f,s,w=2)=>{const r=s/2-w,c=s/2,a=2*Math.PI*f,x=c+r*Math.sin(a),y=c-r*Math.cos(a);return `<svg width="${s}" height="${s}"><circle cx="${c}" cy="${c}" r="${r}" fill="#3b3430"/>${f>=1?`<circle cx="${c}" cy="${c}" r="${r}" fill="${TEAL}"/>`:`<path d="M${c} ${c}V${c-r}A${r} ${r} 0 ${f>.5?1:0} 1 ${x} ${y}Z" fill="${TEAL}"/>`}</svg>`};
const sum=l=>l.reduce((t,v)=>t.map((x,i)=>x+v[i]),[0,0,0,0]);
const total=v=>`<div class="top2"><span class="n">${v[1]}<u>g carbs</u></span><div class="side"><span>Calories</span><b>${v[0]}</b><span>Protein</span><b>${v[2]} g</b><span>Fat</span><b>${v[3]} g</b></div></div>`;
const row=(n,s,g,to)=>`<div class="r" data-go="${to}"><div><em>${n}</em><small>${s}</small></div>${num(g)}</div>`;
const typing=(t,to,under)=>head("Meal",1)+`<div class="say on"><p style="min-height:78px">${t}<s class="caret"></s></p><div class="tools"><span class="t" data-go="sand">${IC.scan}</span><span class="t">Enter numbers</span><span class="t go" data-go="${to}">Add</span></div></div>${under}<div class="keys">${["qwertyuiop","asdfghjkl","zxcvbnm"].map(l=>`<div>${[...l].map(c=>`<span>${c}</span>`).join("")}</div>`).join("")}<div><span style="width:200px"></span></div></div>`;
const S={
 open:()=>head("Meal",1)+`<div class="say" data-go="type"><p>Type what you’re eating</p><p>“Same lunch as yesterday, no tomatoes”</p><div class="tools"><span class="t" data-go="sand">${IC.scan}Scan</span><span class="t">Enter numbers</span></div></div>
  <h4>Cooked this week</h4><div class="tiles">${Object.entries(REC).map(([k,r])=>`<div class="tile" data-go="share:${k}"><div class="a"><span class="m">${r[1].replace("Cooked ","").replace(/^y/,"Y")}</span></div><strong>${r[0]}</strong>${num(r[2][1])}<span class="m"> in all</span></div>`).join("")}</div>
  <h4>Lunch again</h4><div>${row("Yesterday’s lunch","Turkey, brown rice, sweet potatoes, tomatoes",53,"same")}${row("Chicken rice bowl","4 of your last 10 lunches",62,"")}${row("Turkey sandwich","Lunch Friday",45,"")}${row("Iced latte","Most days",13,"latte")}</div>`,
 type:()=>typing(MEALS.swap.say,"swap",""),
 find:()=>typing("sweet","",`<h4>Matches</h4><div>${row("Roasted sweet potatoes","Cooked yesterday",104,"share:potato").replace('g</span></span>','g in all</span></span>')}${row("Yesterday’s lunch","Turkey, brown rice, sweet potatoes, tomatoes",53,"same")}</div>`),
 meal:k=>{if(k==="shared"){const q=REC[rec];F.shared=[q[0],`${fr==="All"?"Whole recipe":fr+" of the recipe"} (${q[2][1]} g in all), ${q[1].toLowerCase()}`,q[2].map(x=>Math.round(x*FR[fr]))]}const m=MEALS[k],l=m.foods.map(f=>F[f]),v=sum(l.map(f=>f[2])),mx=v[1];
  return head("Meal",1)+total(v)+(m.say?`<div class="q" data-go="type"><span>${m.say}</span>${IC.pen}</div>`:"")+(m.from?`<div class="m" style="font-size:14px;margin-top:8px">${m.from}</div>`:"")
  +`<div class="foods">`+l.map(f=>`<div class="f"><div class="l"><em>${f[0]}</em>${num(f[2][1])}${IC.chev}</div><small>${f[1]}</small><div class="track"><div class="fill" style="width:${f[2][1]/mx*100}%"></div></div></div>`).join("")
  +(m.gone||[]).map(g=>`<div class="f gone"><div class="l"><em>${F[g][0]}</em>${num("−"+F[g][2][1])}<span style="width:16px"></span></div></div>`).join("")+"</div>"
  +`<div class="end"><div class="more" data-go="type">Type anything else<i>${IC.scan}</i></div><div class="save">Save</div></div>`},
 share:k=>{if(k){const[a,b]=k.split("=");rec=a;fr=b||""}const r=REC[rec],v=fr?r[2].map(x=>Math.round(x*FR[fr])):["–","–","–","–"];
  return head(r[0],1).replace(/<i>.*<\\/i>/,"")+`<div class="m" style="font-size:15px">${r[1]} · ${r[2][1]} g carbs in all</div><div style="display:flex;align-items:center;gap:22px;margin-top:20px"><span class="pie" style="display:flex">${pie(fr?FR[fr]:0,104,0)}</span><div><span class="n">${v[1]}<u>g carbs</u></span><div class="m" style="font-size:14px;margin-top:6px">${fr?`${v[0]} calories · ${v[2]} g protein<br>${v[3]} g fat`:"&nbsp;<br>&nbsp;"}</div></div></div>`
  +`<h4>How much of the whole recipe?</h4><div class="fr">${Object.keys(FR).map(f=>`<span data-fr="${f}" class="${f===fr?"on":""}">${f}</span>`).join("")}<span>Other</span></div><div class="save ${fr?"":"off"}" style="margin-top:20px" ${fr?'data-go="shared"':""}>Add</div>`}};
const show=h=>{const[a,b]=h.split(":");const f=MEALS[a]?()=>S.meal(a):S[a];if(!f)return;el.innerHTML=`<div class="sh ${a==="share"?"short":""}">${f(b)}</div>`};
document.addEventListener("click",e=>{const f=e.target.closest("[data-fr]");if(f){fr=f.dataset.fr;return show("share")}const t=e.target.closest("[data-go]");if(t&&t.dataset.go)show(t.dataset.go)});
const fit=()=>document.documentElement.style.setProperty("--z",Math.min(1.4,innerHeight/(document.body.dataset.shot?780:810)));addEventListener("resize",fit);fit();show(location.hash.slice(1)||"open");
"""
import json
IC = {k: icon(k, s, c, w) for k, s, c, w in (("back", 22, col["ink"], 2), ("down", 16, col["meta"], 2), ("scan", 19, col["ink"], 2), ("pen", 16, col["meta"], 2), ("chev", 16, col["meta"], 2))}
page = f"""<!doctype html><meta charset="utf-8"><title>Meal</title><style>{STYLE.replace("NOW", now)}</style><div class="menu">{"".join(f'<a data-go="{k}">{t}</a>' for k, t in (("open", "Meal, as it opens"), ("type", "Typing a sentence"), ("find", "Typing one word"), ("swap", "What the sentence became"), ("sand", "Scanned bread, typed filling"), ("share:potato", "A share of the sweet potatoes"), ("share:soup", "A share of the soup")))}</div><div id="phone"></div><script>{JS.replace("ICONS", json.dumps(IC)).replace("${TEAL}", col["teal"])}</script>"""
os.makedirs(f"{HERE}/../build", exist_ok=True); path = os.path.realpath(f"{HERE}/../build/meal-page.html"); open(path, "w").write(page)
for n, k in (("mp1-open", "open"), ("mp2-type", "type"), ("mp3-result", "swap"), ("mp4-share", "share:potato=1/4"), ("mp6-find", "find"), ("mp5-scan", "sand")):
    shot = path.replace("meal-page", "meal-shot"); open(shot, "w").write(page.replace('<div class="menu">', '<style>.menu{display:none}body{display:block!important}</style><script>document.addEventListener("DOMContentLoaded",()=>document.body.dataset.shot=1)</script><div class="menu">'))
    subprocess.run([W["CHROME"], "--headless=new", "--disable-gpu", "--hide-scrollbars", "--force-device-scale-factor=2", "--window-size=500,780", "--virtual-time-budget=2000", f"--screenshot={HERE}/now/{n}.png", f"file://{shot}#{k}"], check=True, capture_output=True, timeout=60)
    subprocess.run(["sips", "-c", "1560", "720", "--cropOffset", "0", "0", f"{HERE}/now/{n}.png"], check=True, capture_output=True); os.remove(shot)
