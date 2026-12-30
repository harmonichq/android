"""Meal, one row for each food he names and his words once while they are estimated (#434), on meal_page.py's own screens.
Every food and figure is made up. Usage: python3 meal_parts.py   Writes build/meal-parts.html, which works by touch, and now/mr*.png."""
import json, os, subprocess
from concurrent.futures import ThreadPoolExecutor
HERE = os.path.dirname(os.path.abspath(__file__))
P = {"__file__": f"{HERE}/meal_page.py"}; exec(open(P["__file__"]).read().split("import json\n")[0], P)     # its parts, without redrawing its pictures
icon, col = P["icon"], P["col"]
IC = {k: icon(k, s, c, w) for k, s, c, w in (("back", 22, col["ink"], 2), ("down", 16, col["meta"], 2), ("scan", 19, col["ink"], 2), ("pen", 16, col["meta"], 2), ("chev", 16, col["meta"], 2))}
NEW = """
// A food he named: the parts it was estimated from, each [name, amount, unit, figures for that amount].
const start=()=>({name:"Turkey sandwich",parts:[["Sourdough bread",2,"slices",[220,42,8,2]],["Turkey breast",4,"oz",[118,2,24,1]],["Cheddar",1,"oz",[115,1,7,9]],["Mayonnaise",1,"tbsp",[94,0,0,10]]]});
let sand=start(),apple=true,at=0,much="",timer;
const SAY="A turkey sandwich with cheddar and mayo, and an apple",APPLE=[95,25,0,0];
const of=p=>sum(p.map(x=>x[3]));
const food=(n,s,v,to)=>`<div class="r" data-go="${to}"><div><em>${n}</em><small>${s}</small></div>${num(v)}</div>`;
const short=(t,to)=>head(t,1).replace(/<i>.*<\\/i>/,"").replace('data-go="open"',`data-go="${to}"`);
const quote=t=>`<div class="q" data-go="type"><span>“${t}”</span><u>Edit</u></div>`;
const busy=w=>`<div class="busy"><s></s>${w}</div>`;
const foot=ok=>`<div class="end"><div class="more" data-go="more">Type anything else<i>${IC.scan}</i></div><div class="save ${ok?"":"off"}" ${ok?'data-go="saved"':""}>Save</div></div>`;
const none=`<div class="n">–<u>g carbs</u></div><div style="height:22px"></div>`;
const rowsOf=k=>MEALS[k].foods.map(f=>F[f]).filter(f=>f[2]).map(f=>food(f[0],f[1].replace(/ g$/," g, as yesterday"),f[2][1],"")).join("");
Object.assign(S,{
 type:()=>typing(SAY,"look",""),
 look:()=>head("Meal",1)+none+quote(SAY)+busy("Looking in your diary…")+foot(0),
 est:()=>head("Meal",1)+none+quote(SAY)+busy("Estimating…")+foot(0),
 mixwait:()=>head("Yesterday’s lunch",1,1)+none+quote(MEALS.wait.say)+busy("Estimating grilled zucchini…")+`<div class="foods" style="border-top:1px solid var(--rule)">${rowsOf("wait")}</div>`+foot(0),
 done:()=>{const l=[];if(sand.parts.length)l.push([sand.name,`${sand.parts.length>1?sand.parts.length+" ingredients, e":"E"}stimated`,of(sand.parts),"parts"]);if(apple)l.push(["Apple","1 medium, estimated",APPLE,"apple"]);
  if(!l.length)return S.open();
  return head(l.map((x,i)=>i?x[0].toLowerCase():x[0]).join(", "),1,1)+total(sum(l.map(x=>x[2])))+quote(SAY)+`<div class="foods" style="border-top:1px solid var(--rule)">${l.map(x=>food(x[0],x[1],x[2][1],x[3])).join("")}</div>`+foot(1)},
 parts:()=>short(sand.name,"done")+total(of(sand.parts)).replace('class="n"','class="n" style="margin-top:0"')+`<div class="foods" style="border-top:1px solid var(--rule);margin-top:14px">${sand.parts.map((p,i)=>food(p[0],`${p[1]} ${p[2]}, estimated`,p[3][1],"part:"+i)).join("")}</div><div class="two" style="margin-top:12px"><div class="save alt" data-go="drop">Remove</div><div class="save" data-go="done">Done</div></div>`,
 part:i=>{if(i!==undefined){at=+i;much=""+sand.parts[at][1]}const p=sand.parts[at],by=(parseFloat(much)||0)/p[1],v=p[3].map(x=>Math.round(x*by));
  return short(p[0],"parts")+`<div class="m" style="font-size:14px;line-height:20px">Estimated. The amount changes the rest.</div><div>${[["Name",p[0]],["Amount",`<b data-step="-1">−</b>${much} ${p[2]}<b data-step="1">+</b>`],["Carbs",v[1]+" g"],["Calories",v[0]],["Protein",v[2]+" g"],["Fat",v[3]+" g"]].map(([a,b])=>`<div class="fig"><span>${a}</span><span>${b}</span></div>`).join("")}</div><div class="two" style="margin-top:8px"><div class="save alt" data-go="dropPart">Remove</div><div class="save" data-go="keep">Done</div></div>`},
 dropPart:()=>{sand.parts.splice(at,1);return sand.parts.length?S.parts():S.done()},
 keep:()=>{const p=sand.parts[at],by=parseFloat(much)/p[1];p[3]=p[3].map(x=>Math.round(x*by));p[1]=+much;return S.parts()},
 drop:()=>{sand.parts=[];return S.done()},
 apple:()=>short("Apple","done")+`<div class="m" style="font-size:14px;line-height:20px">1 medium, estimated. The amount changes the rest.</div><div>${[["Name","Apple"],["Amount","182 g"],["Carbs","25 g"],["Calories","95"],["Protein","0 g"],["Fat","0 g"]].map(([a,b])=>`<div class="fig"><span>${a}</span><span>${b}</span></div>`).join("")}</div><div class="two" style="margin-top:8px"><div class="save alt" data-go="dropApple">Remove</div><div class="save" data-go="done">Done</div></div>`,
 dropApple:()=>{apple=false;return S.done()},
 saved:()=>{const c=(sand.parts.length?of(sand.parts)[1]:0)+(apple?25:0);return head("Saved",0).replace(/<i>.*<\\/i>/,"")+`<div class="m" style="font-size:14px">Turkey sandwich, apple · Lunch</div><div class="n" style="margin-top:14px">${c}<u>g carbs</u></div><div class="save" style="margin-top:22px">Bolus</div><div class="two"><div class="save alt">Log carbs</div><div class="save alt" data-go="open">Done</div></div>`}});
const LOW=["parts","part","keep","dropPart","apple","saved"];
const show=h=>{clearTimeout(timer);const[a,b]=h.split(":");if(!S[a])return;if(a==="open"||a==="type"){sand=start();apple=true}const html=S[a](b);
 const low=LOW.includes(a)&&!(a==="dropPart"&&!sand.parts.length);el.innerHTML=`<div class="sh ${low?"short":""}">${html}</div>`;
 if(!location.hash&&!document.body.dataset.shot){if(a==="look")timer=setTimeout(()=>show("est"),2500);if(a==="est")timer=setTimeout(()=>show("done"),3500)}};
document.addEventListener("click",e=>{const s=e.target.closest("[data-step]");if(s){much=""+Math.max(.5,(parseFloat(much)||0)+.5*s.dataset.step);return show("part")}const t=e.target.closest("[data-go]");if(t&&t.dataset.go)show(t.dataset.go)});
const fit=()=>document.documentElement.style.setProperty("--z",document.body.dataset.shot?1:Math.min(1.4,innerHeight/810));addEventListener("resize",fit);fit();show(location.hash.slice(1)||"open");
"""
CSS = """.busy{display:flex;align-items:center;gap:8px;font-size:15px;color:var(--meta);min-height:48px;border-top:1px solid var(--rule)}
.busy s{width:12px;height:12px;border:2.5px solid var(--rule);border-top-color:var(--blue);border-radius:50%;animation:t 1s linear infinite}@keyframes t{to{transform:rotate(1turn)}}
.fig b{font-weight:500;color:var(--blue);padding:8px 10px;cursor:pointer}.menu a{cursor:pointer}.n{line-height:44px}"""
SHOTS = {"mr1-looking": "look", "mr2-estimating": "est", "mr3-rows": "done", "mr4-parts": "parts", "mr5-part": "part:0", "mr6-mixed": "mixwait"}
MENU = (("open", "Meal, as it opens"), ("type", "Typing a sentence"), ("look", "Just added"), ("est", "Being estimated"), ("mixwait", "Some known, some estimated"), ("done", "What it became"), ("parts", "The sandwich, tapped"), ("part:0", "Its bread, tapped"), ("saved", "Saved"))
JS = P["JS"].split("const show=")[0] + NEW
page = f"""<!doctype html><meta charset="utf-8"><title>Meal, one row a food</title><style>{P["STYLE"].replace("NOW", P["now"])}{CSS}</style><div class="menu">{"".join(f'<a data-go="{k}">{t}</a>' for k, t in MENU)}</div><div id="phone"></div><script>{JS.replace("ICONS", json.dumps(IC))}</script>"""
os.makedirs(f"{HERE}/../build", exist_ok=True); path = os.path.realpath(f"{HERE}/../build/meal-parts.html"); open(path, "w").write(page)
def shoot(nk):
    n, k = nk; shot = path.replace("meal-parts", f"meal-shot-{n}")
    open(shot, "w").write(page.replace('<div class="menu">', '<style>.menu{display:none}body{display:block!important}.busy s{animation:none}</style><script>document.addEventListener("DOMContentLoaded",()=>{document.body.dataset.shot=1;dispatchEvent(new Event("resize"))})</script><div class="menu">'))
    subprocess.run([P["W"]["CHROME"], "--headless=new", "--disable-gpu", "--hide-scrollbars", "--force-device-scale-factor=2", "--window-size=500,780", "--virtual-time-budget=2000", f"--screenshot={HERE}/now/{n}.png", f"file://{shot}#{k}"], check=True, capture_output=True, timeout=60)
    subprocess.run(["sips", "-c", "1560", "720", "--cropOffset", "0", "0", f"{HERE}/now/{n}.png"], check=True, capture_output=True); os.remove(shot)
with ThreadPoolExecutor(3) as pool: list(pool.map(shoot, SHOTS.items()))
