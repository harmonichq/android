"""Speak a meal into the watch (#430), at 454x454 px. Every food and figure is made up.
The home, dose and logged screens are the shipped app's own pictures, from its repository, and so are the buttons and the glow.
Usage: python3 watch_meal.py. Writes build/watch-meal-page.html, which works by touch, and now/wm*.png."""
import base64, io, json, os, subprocess
from concurrent.futures import ThreadPoolExecutor
from PIL import Image
HERE = os.path.dirname(os.path.abspath(__file__))
WATCH = os.environ.get("HARMONIC_GARMIN", "/Users/connor/Code/harmonichq/garmin")
CIQ = os.path.expanduser("~/Library/Application Support/Garmin/ConnectIQ")
CHROME = "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome"
b64 = lambda b, t: f"data:{t};base64,{base64.b64encode(b).decode()}"
shipped = lambda p: subprocess.run(["git", "-C", WATCH, "show", f"origin/main:{p}"], check=True, capture_output=True).stdout
face = "".join(f'@font-face{{font-family:{f};src:url({b64(open(f"{CIQ}/Fonts/{n}.ttf", "rb").read(), "font/ttf")})}}' for f, n in (("W", "Roboto-Regular"), ("N", "Yantramanav-Regular")))
LIT = {n: b64(shipped(f"resources/drawables/lit/{n}.png"), "image/png") for n in ("GlowBlue", "B159x56Blue", "B159x56Dark", "B159x56Surf", "B300x80Blue", "B300x80Teal", "B206x96Dark", "B92x92Teal", "B92x92Blue", "B92x92Red", "B92x92Amber")}
LIT |= {"carbs44": b64(shipped("resources/drawables/carbs44.png"), "image/png")}
PIC = {n: b64(shipped(f"docs/evidence/w7/{n}.png"), "image/png") for n in ("home", "home-suggested", "home-pre-bolus-waiting", "home-pump-not-connected", "bolus", "logged", "logging")}
STYLE = face + """
body{margin:0;min-height:100vh;display:flex;gap:48px;align-items:center;justify-content:center;background:#ecedf1;font:15px -apple-system,sans-serif;color:#2a2c31}
.dev p{text-align:center;font-weight:500;margin:0 0 12px}.w{width:454px;height:454px;border-radius:50%;overflow:hidden;position:relative;background:#000;user-select:none;zoom:var(--z,1)}
.w>svg,.w>img{position:absolute;inset:0}.w text{font-family:W;font-size:31px;text-anchor:middle}.w .n{font-family:N}.w [data-go]{cursor:pointer}
.w .list{position:absolute;left:0;width:454px;overflow-y:auto;scrollbar-width:none}.list svg{display:block}
@keyframes t{to{transform:rotate(360deg)}}.spin{animation:t 1.1s linear infinite;transform-origin:227px 154px}
.menu{display:grid;gap:9px;width:180px;font-size:14px}.menu b{margin-top:8px}.menu a{cursor:pointer}
"""
JS = r"""
const L=LITS,P=PICS,INK="#f2ede2",META="#a49c90",BLUE="#7aa8e6",TEAL="#86bdbd",LOW="#ee675c",WARN="#d7a75c",OFF="#5d5851",ONB="#0d1522",ONT="#0b1d1d",ONA="#241a08",ONR="#2a0c09";
const cv=document.createElement("canvas").getContext("2d"),wide=(t,p=31)=>{cv.font=p+"px W";return cv.measureText(t).width},cut=(t,w)=>{if(wide(t)<=w)return t;while(wide(t+"…")>w)t=t.slice(0,-1);return t.trim()+"…"};
const T=(x,y,t,c=INK,p=31,a="middle")=>`<text x="${x}" y="${y+p*.355}" style="font-size:${p}px;text-anchor:${a}" fill="${c}">${t}</text>`,N=(x,y,t,p,c=INK)=>`<text class="n" x="${x}" y="${y+p*.36}" style="font-size:${p}px" fill="${c}">${t}</text>`;
const img=(n,x,y,w,h)=>`<image href="${L[n]}" x="${x-10}" y="${y-5}"/>`,glow=`<image href="${L.GlowBlue}" x="0" y="0"/>`;
const svg=(b,h=454)=>`<svg width="454" height="${h}" viewBox="0 0 454 ${h}">${b}</svg>`,go=(to,b)=>`<g data-go="${to}">${b}</g>`;
const mic=(x,y,s,c,w=3.2)=>`<g transform="translate(${x} ${y}) scale(${s})" fill="none" stroke="${c}" stroke-width="${w/s}" stroke-linecap="round" stroke-linejoin="round"><rect x="-4" y="-12" width="8" height="14" rx="4"/><path d="M-8.500-2v.5a8.500 8.500 0 0 0 17 0V-2M0 7v5M-4.500 12h9"/></g>`;
const wrap=(t,w)=>{const o=[""];for(const x of t.split(" ")){const n=(o.at(-1)+" "+x).trim();if(wide(n)<=w)o[o.length-1]=n;else o.push(x)}return o};
const small=(k,look,t,to)=>go(to,img("B159x56"+look,[64,231][k],336)+T([64,231][k]+79.5,365,t,look==="Dark"?OFF:look==="Blue"?ONB:INK));
const foot=(look,t,to)=>go(to,img("B300x80"+look,77,312)+T(227,353,t,look==="Teal"?ONT:ONB,36));
const ring=(c,spin,frac)=>`<circle cx="227" cy="154" r="52" fill="none" stroke="#2a2f37" stroke-width="9"/><circle ${spin?'class="spin"':'transform="rotate(-90 227 154)"'} cx="227" cy="154" r="52" fill="none" stroke="${c}" stroke-width="9" stroke-linecap="round" stroke-dasharray="${326.7*(spin?.3:frac)} 400"/>`;
const disc=(look,ch,c)=>img("B92x92"+look,181,52)+(ch==="x"?`<path d="M212 83l30 30M242 83l-30 30" stroke="${c}" stroke-width="7" stroke-linecap="round"/>`:T(227,101,ch,c,62));
const bad=(look,ch,t,sub,sc,btn,px=42,foot_="Blue")=>svg(glow+disc(look,ch,look==="Red"?ONR:ONA)+T(227,200,t,INK,px)+(sub?T(227,258,sub,sc):"")+foot(foot_,"Try again",btn));
const home=(p="home")=>`<img src="${P[p]}">`+svg(go("starting",`<rect x="100" y="401" width="254" height="53" fill="transparent"/><circle cx="227" cy="424" r="25" fill="url(#g)" /><path d="M203 418a25 25 0 0 1 48 0" fill="none" stroke="#7a7d83" stroke-width="1.500"/>${mic(227,424,1.1,INK,2.900)}`)+`<defs><linearGradient id="g" x1="0" x2="0" y1="0" y2="1"><stop stop-color="#4a4d54"/><stop offset="1" stop-color="#24262a"/></linearGradient></defs>`);
const M={
 lunch:{g:30,words:"same lunch as yesterday no tomatoes swap sweet potatoes for grilled zucchini 150 grams",f:[["Brown rice","1/2 cup, as yesterday",23],["Grilled zucchini","150 g, estimated",5],["Turkey breast","4 oz, as yesterday",2]],out:"sweet potatoes, cherry tomatoes"},
 one:{g:14,words:"my typical morning latte",f:[["Iced latte","1 cup, as yesterday",14]]},
 none:{g:null,words:"the soup I had on Monday and a slice of sourdough toast",f:[["The soup I had on Monday","Fix on phone",null],["Sourdough toast","1 slice, estimated",19]]},
 many:{g:71,words:"two scrambled eggs a slice of sourdough toast with peanut butter half a cup of blueberries a glass of orange juice and a hash brown",f:[["Orange juice","1 cup, estimated",26],["Sourdough toast","1 slice, estimated",19],["Blueberries","1/2 cup, estimated",11],["Peanut butter, crunchy, unsalted","2 tbsp, unsure",7],["Hash brown","1 piece, estimated",6],["Scrambled eggs","2 eggs, estimated",2]]}};
const list=(m,X0=64,X1=390)=>{let y=0,b="";tops=[];m.f.forEach(([n,a,g],i)=>{const r=g===null?"–":g+" g",ns=g===null?wrap(n,X1-X0-wide(r)-16).slice(0,2):[cut(n,X1-X0-wide(r)-16)];tops.push(y);if(i)b+=`<path d="M${X0} ${y}H${X1}" stroke="#3a3631" stroke-width="2"/>`;b+=ns.map((l,k)=>T(X0,y+25+k*36,l,INK,31,"start")).join("")+T(X1,y+25,r,INK,31,"end");y+=36*(ns.length-1);b+=T(X0,y+61,cut(a,X1-X0),g===null||/unsure/.test(a)?WARN:META,31,"start");y+=84});
 const para=t=>{tops.push(y);b+=`<path d="M${X0} ${y}H${X1}" stroke="#3a3631" stroke-width="2"/>`;y+=7;for(const l of wrap(t,X1-X0)){if(l!==wrap(t,X1-X0)[0])tops.push(y);b+=T(X0,y+18,l,META,31,"start");y+=36}y+=9};
 if(m.out)para("Left out: "+m.out);para("“"+m.words+"”");const last=tops.find(t=>y-t<=214);return[b,Math.max(214,last+214)]};let tops=[];
const rail=(h,at)=>{if(h<=214)return"";const p=a=>{const r=a*Math.PI/180;return`${227+219*Math.cos(r)} ${227+219*Math.sin(r)}`},len=Math.max(8,40*214/h),a=-23+(40-len)*at/(h-214);return`<path d="M${p(-23)}A219 219 0 0 1 ${p(17)}" fill="none" stroke="#2a2f37" stroke-width="6" stroke-linecap="round"/><path class="thumb" d="M${p(a)}A219 219 0 0 1 ${p(a+len)}" fill="none" stroke="#a49c90" stroke-width="6" stroke-linecap="round"/>`};
const buttons=(m,v)=>{const dead=m.g===null;return small(0,dead||v==="away"?"Dark":"Blue",v==="pre"?"Finish":"Bolus",dead||v==="away"?"":"save-bolus")+(dead?img("B159x56Dark",231,336)+T(310.5,365,"Log carbs",OFF):small(1,"Surf","Log carbs","save-log"))};
const top_=m=>T(227,28,"Meal",META)+N(227,73,m.g===null?"–":m.g+" g",54);
let dir="B";
const S={
 home:()=>home(),suggested:()=>home("home-suggested"),
 starting:()=>svg(glow+ring("#a49c90",1)+mic(227,154,1.9,META,4)+T(227,256,"Starting",META)),
 talk:()=>svg(glow+ring(BLUE,0,sec/60)+mic(227,154,1.9,BLUE,4)+T(227,256,"Talk now",INK,42)+foot("Blue","Done","working")),
 working:()=>svg(glow+ring(TEAL,1)+`<image href="${L.carbs44}" x="205" y="132"/>`+T(227,256,"Working",META)),
 heard:()=>{const w=wrap("“"+M[meal].words+"”",350);const l=w.slice(0,4);if(w.length>4)l[3]=cut(l[3]+"…",300);return svg(glow+ring(TEAL,1)+`<image href="${L.carbs44}" x="205" y="132"/>`+l.map((t,i)=>T(227,242+i*38,t,META)).join(""))},
 meal:()=>{const m=M[meal],[b,h]=list(m);
  if(dir==="A"){const H=104+h+12+56+70;return `<div class="list" style="top:0;height:454px">${svg(glow+top_(m)+`<g transform="translate(0 104)">${b}</g><g transform="translate(0 ${104+h+12-336})">${buttons(m,mode)}</g>`,H)}</div>`}
  return svg(glow+top_(m)+buttons(m,mode)+`<g class="rail">${rail(h,0)}</g>`)+`<div class="list" data-h="${h}" style="top:104px;height:214px">${svg(b,h)}</div>`},
 saving:()=>svg(glow+ring(TEAL,1)+`<image href="${L.carbs44}" x="205" y="132"/>`+N(227,256,M[meal].g+" g",78)+T(227,314,"Saving",META)),
 dose:()=>`<img src="${P.bolus}">`+svg(`<clipPath id="c"><rect x="122" y="62" width="244" height="38"/></clipPath><rect x="122" y="62" width="244" height="38"/><g clip-path="url(#c)">${glow}</g>`+T(124,81,M[meal].g+" g",INK,31,"start")+T(356,81,(M[meal].g/10).toFixed(2),INK,31,"end")+`<rect x="116" y="169" width="222" height="112"/><clipPath id="d"><rect x="116" y="169" width="222" height="112"/></clipPath><g clip-path="url(#d)">${glow}</g>`+img("B206x96Dark",124,174)+N(214,224,(M[meal].g/10+.14).toFixed(2),88)+T(306,243,"U",META)+`<rect x="77" y="312" width="300" height="80" fill="transparent" data-go="home"/>`),
 logged:()=>`<img src="${P.logged}">`+svg(`<rect x="130" y="212" width="194" height="80" fill="#000"/>`+N(227,256,M[meal].g+" g",78)),
 notsaved:()=>bad("Red","x","Meal not saved","Can’t reach SparkyFitness",LOW,"save-"+via,42,via==="log"?"Teal":"Blue"),
 nothing:()=>bad("Amber","?","Nothing heard","","","starting"),
 noanswer:()=>bad("Amber","?","No answer from phone","","","starting",35),
 open:()=>bad("Amber","!","Open Harmonic on phone","","","starting",35),
 mic:()=>bad("Amber","!","Microphone off","Allow it on phone",WARN,"starting"),
 changed:()=>svg(glow+`<g transform="translate(0 56)">${disc("Amber","!",ONA)}</g>`+T(227,254,"Changed on phone",INK,42)),
};
let scr="home",meal="lunch",mode="",sec=4,auto=0;
const draw=()=>document.querySelectorAll(".w").forEach(w=>{dir=w.dataset.dir;w.innerHTML=S[scr]();const l=w.querySelector(".list");if(l){const g=w.querySelector(".rail");if(g)l.onscroll=()=>g.innerHTML=rail(+l.dataset.h,l.scrollTop);if(end){l.scrollTop=9999;if(g)g.innerHTML=rail(+l.dataset.h,l.scrollTop)}}});
let end=0,clock,via="bolus";
const show=(s,play=1)=>{clearTimeout(auto);clearInterval(clock);end=0;scr=s;
 if(s==="save-bolus"||s==="save-log"){via=s.slice(5);scr="saving";auto=setTimeout(()=>show(s==="save-log"?"logged":"dose"),1300)}
 else if(s==="talk"&&play){sec=0;clock=setInterval(()=>{sec++;draw()},1000)}
 else if(play){const n={starting:["talk",3000],working:["heard",1500],heard:["meal",2500],logged:["home",2500],changed:["home",2500]}[s];if(n)auto=setTimeout(()=>show(n[0]),n[1])}draw()};
const BACK={starting:"home",talk:"home",working:"home",heard:"home",meal:"home",dose:"meal",notsaved:"meal",nothing:"home",noanswer:"home",open:"home",mic:"home"};
const set=h=>{mode="";for(const p of h.split("&")){const[k,v]=p.split("=");if(k==="m")meal=v;if(k==="v")mode=v;if(k==="t")sec=+v;if(k==="b")via=v}const q=new URLSearchParams(h);show(q.get("s")||"home",!q.has("still"));if(q.has("end")){end=1;draw()}};
document.addEventListener("click",e=>{const g=e.target.closest("[data-go]");if(g&&g.dataset.go)return show(g.dataset.go);if(e.target.closest("[data-back]"))return BACK[scr]&&show(BACK[scr]);const s=e.target.closest("[data-set]");if(s)set(s.dataset.set)});
let drag;document.addEventListener("pointerdown",e=>{const l=e.target.closest(".list");drag=l&&[l,e.clientY,l.scrollTop]});document.addEventListener("pointermove",e=>{if(drag)drag[0].scrollTop=drag[2]-(e.clientY-drag[1])});document.addEventListener("pointerup",()=>{if(drag&&drag[0].dataset.h){const y=drag[0].scrollTop;list(M[meal]);drag[0].scrollTo({top:tops.reduce((a,b)=>Math.abs(b-y)<Math.abs(a-y)?b:a),behavior:"smooth"})}drag=0});
const fit=()=>document.documentElement.style.setProperty("--z",Math.max(.6,Math.min(1.3,(innerWidth-300)/(document.querySelectorAll(".w").length*454+48),innerHeight/540)));addEventListener("resize",fit);fit();
Promise.all([document.fonts.load("31px W"),document.fonts.load("31px N")]).then(()=>set(decodeURIComponent(location.hash.slice(1))||"s=home"));
"""
SHOTS = {  # name: (what the page's menu calls it, its state)
    "wm1-home": ("Home", "s=home"), "wm2-asked": ("Home, a suggested bolus", "s=suggested"), "wm3-starting": ("Starting", "s=starting"), "wm4-talk": ("Talk now", "s=talk&t=9"),
    "wm5-working": ("Working", "s=working"), "wm6-heard": ("Working, words heard", "s=heard&m=lunch"), "wm7-meal": ("The meal", "s=meal&m=lunch"), "wm8-meal-end": ("Its end", "s=meal&m=lunch&end"),
    "wm9-many": ("Many foods", "s=meal&m=many"), "wm9-many-end": ("Many foods, the end", "s=meal&m=many&end"), "wm10-one": ("One food", "s=meal&m=one"), "wm11-nofigures": ("A food not found", "s=meal&m=none"), "wm12-prebolus": ("A pre-bolus waits", "s=meal&m=lunch&v=pre"),
    "wm13-away": ("Pump not connected", "s=meal&m=lunch&v=away"), "wm14-saving": ("Saving", "s=saving&m=lunch"), "wm15-dose": ("Dose", "s=dose&m=lunch"), "wm16-logged": ("Logged", "s=logged&m=lunch"),
    "wm17-notsaved": ("Meal not saved, from Bolus", "s=notsaved&b=bolus"), "wm17-notsaved-log": ("Meal not saved, from Log carbs", "s=notsaved&b=log"), "wm18-nothing": ("Nothing heard", "s=nothing"), "wm19-noanswer": ("No answer", "s=noanswer"), "wm20-open": ("Phone restarted", "s=open"), "wm21-mic": ("Microphone not allowed", "s=mic"), "wm22-changed": ("Changed on phone", "s=changed"),
}
js = JS.replace("LITS", json.dumps(LIT)).replace("PICS", json.dumps(PIC))
dev = lambda d, t: f'<div class="dev"><p>{t}</p><div class="w" data-dir="{d}"></div></div>'
menu = '<div class="menu"><a data-back style="font-weight:600">← Swipe back</a>' + "".join(f'<a data-set="{s}">{t}</a>' for t, s in SHOTS.values()) + "</div>"
page = lambda body, more="": f'<!doctype html><meta charset="utf-8"><title>Speak a meal</title><style>{STYLE}{more}</style>{body}<script>{js}</script>'
os.makedirs(f"{HERE}/../build", exist_ok=True); path = os.path.realpath(f"{HERE}/../build/watch-meal-page.html")
open(path, "w").write(page(menu + dev("B", "Made-up food. Tap, and drag the list")))
def shoot(n, state, d="B"):
    shot = path.replace("page", f"shot-{n}"); out = f"{HERE}/now/{n}.png"
    open(shot, "w").write(page(f'<div class="w" data-dir="{d}"></div>', "body{display:block;background:#000}.w{zoom:1!important}.spin{animation:none!important}"))
    subprocess.run([CHROME, "--headless=new", "--disable-gpu", "--hide-scrollbars", "--force-device-scale-factor=2", "--window-size=500,560", "--virtual-time-budget=1000", f"--screenshot={out}", f"file://{shot}#{state}&still"], check=True, capture_output=True)
    Image.open(out).crop((0, 0, 908, 908)).save(out, optimize=True); os.remove(shot)
jobs = [(n, s, "B") for n, (_, s) in SHOTS.items()] + [("wm7-meal-a", "s=meal&m=lunch", "A"), ("wm8-meal-end-a", "s=meal&m=lunch&end", "A")]
with ThreadPoolExecutor(4) as pool: list(pool.map(lambda j: shoot(*j), jobs))
W = 6; sheet = Image.new("RGB", (W * 470, -(-len(jobs) // W) * 470), "#1b1c20")
for i, (n, *_) in enumerate(jobs): sheet.paste(Image.open(f"{HERE}/now/{n}.png").resize((454, 454)), (i % W * 470 + 8, i // W * 470 + 8))
sheet.save(os.path.realpath(f"{HERE}/../build/watch-meal-sheet.png"))
