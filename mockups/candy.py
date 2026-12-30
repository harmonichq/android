"""Candy in Log carbs (#427), on the phone at 360x780 dp and on the watch at 454x454 px. Every food and figure is made up.
The watch's keypad is the shipped app's own picture, from its repository. Usage: python3 candy.py
Writes build/candy-page.html, which works by touch, and now/cd*.png."""
import base64, io, json, os, re, subprocess, sys
from PIL import Image
HERE = os.path.dirname(os.path.abspath(__file__))
WATCH = os.environ.get("HARMONIC_GARMIN", "/Users/connor/Code/harmonichq/garmin")
CIQ = os.path.expanduser("~/Library/Application Support/Garmin/ConnectIQ")
sys.argv = [sys.argv[0], "-none-"]          # load now.py's font, colors and icons without redrawing its sheets
W = {"__file__": f"{HERE}/now.py"}; exec(open(W["__file__"]).read(), W)
data = lambda b, t: f"data:{t};base64,{base64.b64encode(b).decode()}"
font = re.sub(r"""url\(['"]?file://([^)'"]+)['"]?\)""", lambda m: f'url({data(open(m[1], "rb").read(), "font/woff2")})', W["CSS"])
now = data(open(f"{HERE}/../harmonic-ui/src/test/snapshots/roborazzi/NowPictureTests/now_low.png", "rb").read(), "image/png")
face = "".join(f'@font-face{{font-family:{f};src:url({data(open(f"{CIQ}/Fonts/{n}.ttf", "rb").read(), "font/ttf")})}}' for f, n in (("WRoboto", "Roboto-Regular"), ("WNum", "Yantramanav-Regular")))
def png(im): b = io.BytesIO(); im.save(b, "PNG"); return data(b.getvalue(), "image/png")
def shown(name): return Image.open(f"{WATCH}/docs/evidence/w7/{name}.png").convert("RGB")
def wiped(im, x0_, x1_, y0, y1):              # the glow carried across where the words stood
    for y in range(y0, y1):
        edge = 227 - int((227 ** 2 - (227 - y) ** 2) ** .5) + 6
        x0, x1 = max(x0_, edge), min(x1_, 453 - edge)
        if x1 <= x0: continue
        a, b = im.getpixel((x0, y)), im.getpixel((x1, y))
        for x in range(x0, x1): im.putpixel((x, y), tuple(round(a[i] + (b[i] - a[i]) * (x - x0) / (x1 - x0)) for i in range(3)))
    return im
pad = wiped(shown("log-carbs-empty"), 150, 304, 10, 102)
lit = subprocess.run(["git", "-C", WATCH, "show", "origin/main:resources/drawables/lit/BarTeal.png"], check=True, capture_output=True).stdout
logged = shown("logged"); logged.paste((0, 0, 0), (150, 215, 320, 300))
I = W["I"]; icon = W["icon"]
I["scan"] = '<path d="M4 8V6a2 2 0 0 1 2-2h2M16 4h2a2 2 0 0 1 2 2v2M20 16v2a2 2 0 0 1-2 2h-2M8 20H6a2 2 0 0 1-2-2v-2M8 9v6M12 9v6M16 9v6"/>'
I["chev"] = '<path d="M9 5l7 7-7 7"/>'; I["tick"] = '<path d="M5 12.500l4.500 4.500L19 7.500"/>'
col = dict(ink="#f2ede2", meta="#a49c90", rule="#3f3833", surf="#221e1b", rail="#2b2622", blue="#7aa8e6", onblue="#0d1522", teal="#86bdbd", onteal="#0b1d1d", amber="#d7a75c")
STYLE = font + face + """
:root{--ink:%(ink)s;--meta:%(meta)s;--rule:%(rule)s;--surf:%(surf)s;--rail:%(rail)s;--blue:%(blue)s;--onblue:%(onblue)s;--teal:%(teal)s;--onteal:%(onteal)s;--amber:%(amber)s}
body{margin:0;min-height:100vh;display:flex;gap:44px;align-items:center;justify-content:center;background:#ecedf1}
.dev{zoom:var(--z,1)}.dev p{text-align:center;font-size:15px;font-weight:500;color:#2a2c31;margin:0 0 8px}
#phone{width:360px;height:780px;border-radius:30px;overflow:hidden;position:relative;background:#0f0d0b url(NOW) 0 0/360px 780px;color:var(--ink);user-select:none;font-size:17px}
.dim{position:absolute;inset:0;background:#000a}.page{position:absolute;inset:0;background:#0f0d0b;padding:0 20px}
.sh{position:absolute;left:0;right:0;bottom:0;background:var(--surf);border-radius:28px 28px 0 0;padding:26px 20px 16px;display:flex;flex-direction:column}
.sh.full{top:44px}.sh::before{content:"";position:absolute;top:10px;left:162px;width:36px;height:4px;border-radius:2px;background:#6b6259}
.h{display:flex;align-items:center;height:44px;font-size:20px;font-weight:600;gap:8px}.sh .h:has(svg){margin-left:-6px}.page .h{height:56px;font-size:22px;margin:0 0 4px -4px;gap:16px}.h svg{flex:none}
[data-go],[data-do]{cursor:pointer}
.inp{display:flex;gap:12px;margin-top:8px}.f{flex:1;height:56px;border:2px solid var(--teal);border-radius:16px;background:var(--rail);display:flex;align-items:center;padding:0 14px;min-width:0}
.f i{font-style:normal;color:var(--meta);font-size:15px;flex:1;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}.f b{font-size:22px;font-weight:600}.f u{text-decoration:none;color:var(--meta);font-size:15px;margin-left:5px}.f.b{border-color:var(--blue);margin-top:8px;flex:none}
.caret{display:inline-block;width:2px;height:24px;background:var(--teal);margin-left:2px}.b .caret{background:var(--blue)}
.bt{height:56px;border-radius:16px;display:grid;place-items:center;font-size:17px;font-weight:600;background:var(--teal);color:var(--onteal);width:112px;flex:none}
.bt.w{width:auto}.bt.p{background:var(--blue);color:var(--onblue)}.bt.s{background:var(--rail);color:var(--ink)}.bt.off{background:var(--rail);color:var(--meta)}
.each{font-size:14px;color:var(--meta);height:20px;margin-top:8px}
.cr{display:flex;flex-wrap:wrap;gap:8px;margin-top:10px}.cr span{height:48px;border-radius:14px;background:var(--rail);padding:0 16px;display:grid;place-items:center;font-size:16px;font-weight:500;white-space:nowrap;flex:none}.cr .on{background:var(--teal);color:#071c1c;font-weight:600}
.ln{display:flex;align-items:center;height:48px;margin-top:4px;border:0!important}.ln span{flex:1}
.kb{margin:8px -20px -16px;background:#1a1715;padding:8px 8px 22px;display:grid;grid-template-columns:repeat(4,1fr);gap:6px}.kb span{height:46px;border-radius:8px;background:#332e2a;display:grid;place-items:center;font-size:22px}.kb .d{background:#26221f}
.qw{margin:auto -20px 0;background:#1a1715;padding:8px 5px 26px}.page .qw{position:absolute;left:0;right:0;bottom:0;margin:0}.qw div{display:flex;gap:5px;justify-content:center;margin-bottom:8px}.qw span{width:30px;height:42px;border-radius:7px;background:#332e2a;display:grid;place-items:center;font-size:19px}
h4{font-size:14px;font-weight:500;color:var(--meta);margin:16px 0 2px}
.r{display:flex;align-items:center;min-height:60px;gap:12px}.r+.r{border-top:1px solid var(--rule)}.r div{flex:1;min-width:0;line-height:22px}.r small{display:block;font-size:14px;line-height:19px;color:var(--meta)}.r em{font-style:normal;font-size:15px;color:var(--meta)}.r em.a{color:var(--amber)}.r b{font-size:20px;font-weight:600}.r b.e{min-width:92px;height:42px;box-sizing:border-box;border:1px solid #6b6259;border-radius:12px;background:var(--rail);padding:0 14px;display:flex;align-items:center;justify-content:flex-end}.r b.e.now{border:2px solid var(--blue)}.r u{text-decoration:none;font-size:14px;color:var(--meta);margin-left:4px;font-weight:400}
.card{background:var(--surf);border-radius:16px;padding:0 16px;margin-bottom:12px}
.big{font-size:40px;line-height:46px;font-weight:600;margin-top:26px;text-align:center}
#watch{width:454px;height:454px;border-radius:50%%;overflow:hidden;position:relative;background:#000;color:var(--ink);user-select:none;zoom:.7}
#watch>svg{position:absolute;inset:0}#watch text{font-family:WRoboto;font-size:31px;text-anchor:middle}#watch .n{font-family:WNum}
.wl{position:absolute;inset:0;overflow-y:auto;scrollbar-width:none;font:400 36px WRoboto;padding:150px 0 170px}.wl svg{position:absolute;right:16px}.wl div{position:relative;height:96px;display:flex;align-items:center;justify-content:center;gap:14px;border-bottom:1px solid #333;margin:0 40px}
.menu{display:grid;gap:9px;font-size:14px;color:#2a2c31;align-self:center;width:190px}.menu b{font-weight:600;margin-top:8px}.menu a{cursor:pointer}
""" % col
JS = """
const IC=ICONS,$=i=>document.getElementById(i);
const F={sk:{n:"Skittles",c:.9,k:4,s:"0.9 g carbs each"},st:{n:"Starburst",c:4,k:20,s:"4 g carbs each"},gl:{n:"Glucose tablets",c:4,k:15,s:"4 g carbs each"},g:{n:"Grams",c:1,s:""},ba:{n:"Banana",c:27,k:105,s:"1 medium, 27 g carbs each"}};
let list=["sk","st","gl"],sel="sk",txt="",extra=null,scr="log";
const grams=(f,t)=>Math.round(F[f].c*(parseFloat(t)||0));
const sheet=(h,full)=>`<div class="dim"></div><div class="sh ${full?"full":""}">${h}</div>`;
const kb=`<div class="kb">${["1","2","3","⌫","4","5","6","","7","8","9","",".","0","",""].map(k=>`<span class="${/[0-9]/.test(k)?"":"d"}" ${k?`data-do="k${k}"`:""}>${k}</span>`).join("")}</div>`;
const qw=`<div class="qw">${["qwertyuiop","asdfghjkl","zxcvbnm"].map(l=>`<div>${[...l].map(c=>`<span>${c}</span>`).join("")}</div>`).join("")}<div><span style="width:200px"></span></div></div>`;
const head=(t,back)=>`<div class="h">${back?`<span data-go="${back}" style="display:flex">${IC.back}</span>`:""}${t}</div>`;
const line=(t,to)=>`<div class="ln" data-go="${to}"><span>${t}</span>${IC.chev}</div>`;
const row=(n,s,r="",to="")=>`<div class="r" ${to?`data-go="${to}"`:""}><div>${n}${s?`<small>${s}</small>`:""}</div>${r}</div>`;
const P={
 log(){const g=grams(sel,txt),all=[...(extra?[extra]:[]),...list],chip=k=>`<span class="${k===sel?"on":""}" data-do="s${k}">${F[k].n}</span>`;
  return sheet(head("Log carbs")+`<div class="inp"><div class="f"><i>${sel==="g"?"Carbs":F[sel].n}</i><b>${txt}</b><s class="caret"></s>${sel==="g"?"<u>g</u>":""}</div><div class="bt ${g?"":"off"}" ${g?'data-do="log"':""}>${g?`Log ${g} g`:"Log"}</div></div>
  ${sel==="g"?"":`<div class="each">${F[sel].s}</div>`}<div class="cr">${all.map(chip).join("")}${chip("g")}</div><div>${line("Find a food","find")}${line("Meal","meal")}</div>${kb}`)},
 none(){return sheet(head("Log carbs")+`<div class="inp"><div class="f"><i>Carbs</i><b></b><s class="caret"></s><u>g</u></div><div class="bt off">Log</div></div><div>${line("Find a food","find")}${line("Meal","meal")}</div>${kb}`)},
 find(){return sheet(head("Find a food","log")+`<div class="f b"><b style="font-size:17px;font-weight:400">banana</b><s class="caret"></s></div><h4>Matches</h4><div>${row("Banana","1 medium","","pick")}${row("Banana bread","1 slice","")}${row("Banana chips","30 g","")}</div>${qw}`,1)},
 meal(){return sheet(`<div class="h"><span data-go="log" style="display:flex">${IC.back}</span><span style="flex:1">Meal</span><span style="font-size:15px;font-weight:400;color:var(--meta);display:flex;align-items:center;gap:4px">Blood sugar ${IC.down}</span></div><div style="margin-top:6px;background:var(--rail);border:1px solid #6b6259;border-radius:20px;padding:14px;line-height:23px;position:relative"><span style="position:absolute;right:14px;top:16px">${IC.scan}</span>Type what you’re eating<div class="each" style="margin-top:2px;height:auto">“Same lunch as yesterday,<br>no tomatoes”</div></div><h4>Had before</h4><div>${row("Cereal, milk, Skittles","Yesterday")}${row("Peanut butter toast, juice","2 of your last 10")}</div>`,1)},
 logged(){return sheet(`<div style="text-align:center;padding:22px 0 40px"><div style="width:64px;height:64px;border-radius:32px;background:var(--teal);display:grid;place-items:center;margin:auto">${IC.tick}</div><div class="big">${grams(sel,txt)} g</div><div style="color:var(--meta);margin-top:4px">Logged${sel==="g"?"":`<br>${txt} ${F[sel].n}`}</div></div>`)},
 settings(){return `<div class="page">${head("Settings","log")}<div class="card">${row("Dexcom Share","","<em>3 min ago</em>"+IC.chev)}${row("SparkyFitness","","<em>Connected</em>"+IC.chev,"sparky")}${row("Candy","","<em>"+F[list[0]].n+"</em>"+IC.chev,"candy")}${row("Claude","","<em>Connected</em>"+IC.chev)}</div><div class="card">${row("Glossary","",IC.chev)}${row("Send a problem report","",IC.chev)}</div></div>`},
 candy(){return `<div class="page">${head("Candy","settings")}<div class="card">${list.map((k,i)=>row(F[k].n,F[k].s,(i?"":"<em>Default</em>")+IC.chev,"edit:"+k)).join("")}</div><div class="bt w s" data-go="add">Add candy</div></div>`},
 empty(){return `<div class="page">${head("Candy","settings")}<div class="bt w s" data-go="add" style="margin-top:4px">Add candy</div></div>`},
 add(){return `<div class="page">${head("Add candy","candy")}<div class="f b" style="margin:4px 0 0"><i style="flex:none;margin-right:12px">Name</i><b style="font-size:17px;font-weight:400">sour patch</b><s class="caret"></s></div><h4>In SparkyFitness</h4><div>${row("Sour Patch Kids","30 g","","match")}${row("Sour Patch Watermelon","7 pieces","")}</div><h4>New</h4>${row("“sour patch”","Enter its carbs","","typed")}${qw}</div>`},
 match(){return form("Sour Patch Kids","",30,"24","","add")},
 filled(){return form("Sour Patch Kids","8",30,"24","3 g carbs, 12.5 calories each","add")},
 typed(){return form("Sour patch","1","","","","add")},
 edit(k){const f=F[k],box=(id,v,u,w)=>`<b class="e" style="${w?"flex:1;justify-content:flex-start;margin-left:12px":""}"><input id="${id}" value="${v}" size="1" style="all:unset;flex:1;min-width:0;width:${w?"100%":"44px"};text-align:${w?"left":"right"};font:${w?"400 17px":"600 20px"} inherit;font-size:${w?17:20}px;font-weight:${w?400:600}">${u?`<u>${u}</u>`:""}</b>`;
  return `<div class="page">${head(f.n,"candy")}<div class="card"><div class="r">Name${box("en",f.n,"",1)}</div>${row("Carbs each","",box("ec",f.c,"g"))}${row("Calories each","",box("ek",f.k,""))}</div><div class="bt w p off" id="es" data-do="e${k}" style="margin-bottom:12px">Save</div>${list[0]===k?"":`<div class="bt w s" data-do="d${k}" style="margin-bottom:12px">Make default</div>`}<div class="bt w s" data-do="r${k}">Remove</div></div>`},
 sparky(){return `<div class="page">${head("SparkyFitness","settings")}<div class="card">${row("Server","","<em>food.example.com</em>")}${row("Low treatments","","<em>Blood sugar</em>")}</div><div class="bt w s">Disconnect</div></div>`},
};
P.setwait=()=>P.settings().replace("<em>Connected</em>",'<em class="a">2 not sent</em>').replace('data-go="sparky"','data-go="waiting"');
P.waiting=()=>P.sparky().replace("</div><div class=\\"bt",row("Not sent yet",'<span style="color:var(--amber)">Can’t reach SparkyFitness</span>',"<em>2</em>")+"</div><div class=\\"bt");
P.nocat=()=>P.sparky().replace("Low treatments</div>",'Low treatments<small style="color:var(--amber)">Add Blood sugar there</small></div>').replace("<em>Blood sugar</em>",'<em class="a">Not found</em>');
const caret='<s class="caret" style="background:var(--blue)"></s>';
const form=(n,p,size,c,each,back)=>`<div class="page">${head("Add candy",back)}<div class="card">${row("Name","","<b class='e' style='width:218px;font-size:17px;font-weight:400;justify-content:flex-start'>"+n+"</b>")}${row("Pieces",size?"In "+size+" g":"",`<b class="e ${p?"":"now"}">${p||caret}</b>`)}${row("Carbs",size?"In "+size+" g":p==="1"?"In 1 piece":"",`<b class="e ${p&&!c?"now":""}">${c||(p?caret:"")}<u>g</u></b>`)}</div><div class="each" style="margin:0 0 16px">${each}</div><div class="bt w p ${each?"":"off"}" ${each?'data-do="addit"':`data-go="${size?"filled":"filledt"}"`}>Add</div></div>`;
P.filledt=()=>form("Sour patch","1","","3","3 g carbs, 12 calories each","add");
const draw=()=>{const[a,b]=scr.split(":");$("phone").innerHTML=P[a](b)};
let ws="pad",wk="sk",wt="",wl=["sk","st","gl"];
const wg=()=>{const c=F[wk].c;return Math.round(wt.split("+").reduce((s,x)=>s+(+x||0),0)*c)};
const wdraw=()=>{const g=wg(),n=cut(F[wk].n);
 if(ws==="list")$("watch").innerHTML=`<div class="wl">${[...wl,"g"].map(k=>`<div data-w="p${k}">${F[k].n}${k===wk?IC.wtick:""}</div>`).join("")}</div>`;
 else if(ws==="done")$("watch").innerHTML=`<img src="${LOGGED}" width="454"><svg viewBox="0 0 454 454"><text class="n" x="227" y="280" font-size="78" style="font-size:78px" fill="#f2ede2">${g} g</text>${wk==="g"?"":`<text x="227" y="362" fill="#a49c90">${wt} ${n}</text>`}</svg>`;
 else $("watch").innerHTML=`<img src="${PAD}" width="454"><svg viewBox="0 0 454 454">${g?`<image href="${LIT}" x="0" y="376"/><text x="227" y="422" style="font-size:34px" fill="#071a1a">Log ${g} g</text>`:""}
  ${wl.length?`<text class="n" x="227" y="50" style="font-size:46px" fill="#f2ede2">${wt||"0"}${wk==="g"?" g":""}</text><text x="213" y="87" fill="#86bdbd">${n}</text><path d="M${213+wide(n)/2+12} 73l8 8 8-8" fill="none" stroke="#86bdbd" stroke-width="3.5" stroke-linecap="round" stroke-linejoin="round"/>`
  :`<text x="227" y="39" fill="#86bdbd">Log carbs</text><text class="n" x="227" y="93" style="font-size:54px" fill="#f2ede2">${wt||"0"} g</text>`}</svg>`};
const cut=t=>{if(wide(t)<=232)return t;while(wide(t+"…")>232)t=t.slice(0,-1);return t.trim()+"…"};
const cv=document.createElement("canvas").getContext("2d"),wide=t=>{cv.font="31px WRoboto";return cv.measureText(t).width};
const edited=()=>{const k=scr.split(":")[1],n=$("en").value.trim(),c=+$("ec").value,q=$("ek").value;return n&&c>0&&q!==""&&+q>=0&&(n!==F[k].n||c!==F[k].c||+q!==F[k].k)?{n,c,k:+q,s:`${c} g carbs each`}:null};
document.addEventListener("input",()=>$("es").classList.toggle("off",!edited()));
document.addEventListener("click",e=>{let t=e.target.closest("[data-go]");
 if(t){let g=t.dataset.go;if(g==="pick"){extra=sel="ba";txt="";g="log"}else if(g==="log"&&scr==="settings"){txt="";sel=list[0]||"g"}scr=g;return draw()}
 t=e.target.closest("[data-do]");if(t){const a=t.dataset.do[0],v=t.dataset.do.slice(1);const d=t.dataset.do;
  if(d==="log"){scr="logged";draw();return setTimeout(()=>{extra=null;sel=list[0];txt="";scr="log";draw()},1800)}
  if(d==="addit"){F.sp={n:"Sour Patch Kids",c:3,k:12.5,s:"3 g carbs each"};if(!list.includes("sp"))list.push("sp");wl=[...list];scr="candy"}
  else if(a==="e"){const x=edited();if(!x)return;F[v]=x;scr="candy"}
  else if(a==="k")txt=v==="⌫"?txt.slice(0,-1):(n=>(sel==="g"?/^\\d{1,3}$/:/^\\d{1,2}(\\.\\d?)?$/).test(n)?n:txt)(txt+v);else if(a==="s"){if(sel!==v)txt="";sel=v}
  else if(a==="d"){list=[v,...list.filter(x=>x!==v)];sel=v;wl=[...list];wk=v;scr="candy"}else if(a==="r"){list=list.filter(x=>x!==v);sel=list[0]||"g";wl=[...list];wk=sel;scr=list.length?"candy":"empty"}
  draw();return wdraw()}
 t=e.target.closest("[data-w]");if(t){const k=t.dataset.w.slice(1);if(k!==wk)wt="";wk=k;ws="pad";return wdraw()}
 const w=e.target.closest("#watch");if(w&&ws==="pad"){const b=w.getBoundingClientRect(),x=(e.clientX-b.left)/b.width*454,y=(e.clientY-b.top)/b.height*454;
  if(y<102){if(wl.length)ws="list"}else if(y>=376){if(wg()){ws="done";setTimeout(()=>{ws="pad";wk=wl[0]||"g";wt="";wdraw()},1800)}}
  else{const k="123456789+0<"[Math.min(3,Math.floor((y-102)/68.5))*3+(x<170?0:x<284?1:2)];wt=k==="<"?wt.slice(0,-1):(k==="+"&&(!wt||wt.endsWith("+")))||(k==="0"&&(!wt||wt.endsWith("+")))?wt:(wt+k).slice(0,7)}wdraw()}
 t=e.target.closest("[data-set]");if(t)go(t.dataset.set)});
const go=h=>{for(const p of h.split("&")){const[k,v]=p.split("=");if(k==="s")scr=v;if(k==="k"){sel=v;if(v==="ba")extra=v}if(k==="t")txt=v;if(k==="n")setTimeout(()=>{$("en").value=v;$("es").classList.remove("off")});if(k==="wk")wk=v;if(k==="wt")wt=v;if(k==="ws")ws=v;if(k==="wl")wl=v?v.split("."):[];if(k==="x"&&!v)extra=null}draw();wdraw()};
const fit=()=>document.documentElement.style.setProperty("--z",Math.min(1.4,innerHeight/840));addEventListener("resize",fit);fit();
document.fonts.load("31px WRoboto").then(()=>go(decodeURIComponent(location.hash.slice(1))||"s=log"));
"""
IC = {k: icon(n, s, c, w) for k, n, s, c, w in (("back", "back", 24, col["ink"], 2), ("chev", "chev", 18, col["meta"], 2), ("down", "down", 16, col["meta"], 2), ("tick", "tick", 34, col["onteal"], 3), ("scan", "scan", 19, col["ink"], 2), ("wtick", "tick", 34, col["teal"], 3))}
LINKS = (("Phone", ""), ("Log carbs", "s=log&k=sk&t="), ("12 Skittles", "s=log&k=sk&t=12"), ("Plain grams", "s=log&k=g&t=15"), ("Find a food", "s=find"), ("Several things", "s=meal"), ("Candy in Settings", "s=settings"), ("The candy list", "s=candy"), ("Add candy", "s=add"), ("Change a candy", "s=edit:st"), ("Not sent yet", "s=setwait"),
         ("Watch", ""), ("Log carbs", "ws=pad&wk=sk&wt="), ("12 Skittles", "ws=pad&wk=sk&wt=12"), ("The list", "ws=list"), ("Plain grams", "ws=pad&wk=g&wt=15"))
menu = "".join(f"<a data-set='{k}'>{t}</a>" if k else f"<b>{t}</b>" for t, k in LINKS)
js = JS.replace("ICONS", json.dumps(IC)).replace("${LOGGED}", png(logged)).replace("${PAD}", png(pad)).replace("${LIT}", data(lit, "image/png"))
page = f'<!doctype html><meta charset="utf-8"><title>Candy</title><style>{STYLE.replace("NOW", now)}</style><div class="menu">{menu}</div><div class="dev"><p>Phone</p><div id="phone"></div></div><div class="dev"><p>Watch</p><div id="watch"></div></div><script>{js}</script>'
os.makedirs(f"{HERE}/../build", exist_ok=True); path = os.path.realpath(f"{HERE}/../build/candy-page.html"); open(path, "w").write(page)
def shoot(nk):
    n, k = nk; watch = n.startswith("cw"); w, h, cut = (454, 454, "#phone") if watch else (360, 780, "#watch")
    shot = path.replace("candy-page", f"candy-shot-{n}")
    open(shot, "w").write(page.replace("</style>", f".menu,.dev p,.dev:has({cut}){{display:none}}body{{display:block}}.dev{{zoom:1!important}}#watch{{zoom:1}}#phone,#watch{{margin:0}}</style>", 1))
    subprocess.run([W["CHROME"], "--headless=new", "--disable-gpu", "--hide-scrollbars", "--force-device-scale-factor=2", f"--window-size=500,{h}", "--virtual-time-budget=2500", f"--screenshot={HERE}/now/{n}.png", f"file://{shot}#{k}"], check=True, capture_output=True)
    Image.open(f"{HERE}/now/{n}.png").crop((0, 0, w * 2, h * 2)).save(f"{HERE}/now/{n}.png", optimize=True); os.remove(shot)
from concurrent.futures import ThreadPoolExecutor
SHOTS = (("cd1-log", "s=log"), ("cd2-count", "s=log&t=12"), ("cd3-grams", "s=log&k=g&t=15"), ("cd4-find", "s=find"), ("cd5-found", "s=log&k=ba&t="), ("cd6-meal", "s=meal"), ("cd7-settings", "s=settings"), ("cd8-candy", "s=candy"), ("cd9-add", "s=add"),
         ("cd10-match", "s=match"), ("cd11-edit", "s=edit:st"), ("cd17-changed", "s=edit:st&n=Starburst minis"), ("cd12-waiting", "s=waiting"), ("cd13-nocategory", "s=nocat"), ("cd14-none", "s=none"), ("cd15-filled", "s=filled"), ("cd16-notsent", "s=setwait"), ("cw1-pad", "wt="), ("cw2-count", "wt=12"), ("cw3-list", "ws=list"), ("cw4-long", "wk=gl&wt=4"), ("cw5-grams", "wk=g&wt=15"), ("cw6-logged", "wt=12&ws=done"))
with ThreadPoolExecutor(4) as pool: list(pool.map(shoot, SHOTS))
