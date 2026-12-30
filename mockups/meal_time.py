"""Meal's share of a dish, a saved food's amount and the time he ate (#443), on meal_parts.py's own screens. Every food and figure is made up.
Usage: python3 meal_time.py   Writes build/meal-time.html, which works by touch, and now/mq*.png."""
import os
HERE = os.path.dirname(os.path.abspath(__file__))
SRC = open(f"{HERE}/meal_parts.py").read()
MORE = """
let share="All",ate="now",day="";
const BY={"1/2":.5,"3/4":.75,"All":1,"1 1/2":1.5},when=()=>`<span data-go="clock" style="margin-left:auto;display:flex;align-items:center;gap:4px;font-size:15px;font-weight:400;color:var(--meta);white-space:nowrap">Eaten ${ate} ${IC.down}</span>`;
const timed=h=>h.replace(/<div class="n">(.*?<\\/u>)/,(m,a)=>`<div class="n" style="display:flex;align-items:baseline">${a}${when()}`);
const dated=h=>day?h.replace("</i></div>",`</i></div><div class="m" style="font-size:15px;margin-bottom:4px">For ${day}</div>`):h;
const S0={...S};
const cut=()=>sand.parts.map(([n,a,u,v])=>[n,a*BY[share],u,v.map(x=>Math.round(x*BY[share]))]);
Object.assign(S,{
 open:()=>dated(S0.open()),
 parts:k=>{if(k)share=k;const l=cut();return short(sand.name,"done")+total(of(l)).replace('class="n"','class="n" style="margin-top:0"')+`<div class="foods" style="border-top:1px solid var(--rule);margin-top:14px;max-height:250px">${l.map((p,i)=>food(p[0],`${p[1]} ${p[2]}, estimated`,p[3][1],"part:"+i)).join("")}</div><h4>How much of it?</h4><div class="fr">${Object.keys(BY).map(f=>`<span data-go="parts:${f}" class="${f===share?"on":""}">${f}</span>`).join("")}<span>Other</span></div><div class="two" style="margin-top:20px"><div class="save alt" data-go="drop" style="margin-top:0">Remove</div><div class="save" data-go="done" style="margin-top:0">Done</div></div>`},
 done:()=>{const l=[[sand.name,(share==="All"?"":share+" of it, ")+"4 ingredients, estimated",of(cut()),"parts"],["Apple","1 medium, estimated",APPLE,"apple"]];
  return timed(dated(head("Turkey sandwich, apple",1,1)+total(sum(l.map(x=>x[2])))))+quote(SAY)+`<div class="foods" style="border-top:1px solid var(--rule)">${l.map(x=>food(x[0],x[1],x[2][1],x[3])).join("")}</div>`+foot(1)},
 clock:()=>{ate=ate==="now"?"12:20":"now";return S.done()},
 early:()=>{ate="12:20";share="1/2";return S.done()},
 past:()=>{day="yesterday";ate="12:20";return S.open()},
 pastmeal:()=>{day="yesterday";ate="12:20";return S.done()},
 find:()=>typing("oat","",`<h4>Matches</h4><div>${row("Oat milk","Saved food, 100 g","oat")}</div>`,"soft"),
 oat:()=>short("Oat milk","done")+`<div class="m" style="font-size:14px;line-height:20px">Saved food. The amount changes the rest.</div><div>${[["Name","Oat milk"],["Amount",'<u style="text-decoration:none;background:#7aa8e666">100</u> g'],["Carbs","7 g"],["Calories","48"],["Protein","1 g"],["Fat","2 g"]].map(([a,b])=>`<div class="fig"><span>${a}</span><span ${a==="Amount"?'style="border:2px solid var(--blue);padding:6px 10px"':""}>${b}</span></div>`).join("")}</div><div class="two" style="margin-top:8px"><div class="save alt" data-go="find">Remove</div><div class="save" data-go="done">Done</div></div><div class="keys" style="margin-top:14px">${["123","456","789"].map(l=>`<div>${[...l].map(c=>`<span style="width:108px">${c}</span>`).join("")}</div>`).join("")}<div>${[".","0","⌫"].map(c=>`<span style="width:108px">${c}</span>`).join("")}</div></div>`});
"""
SRC = SRC.replace('const LOW=["parts"', 'MORE_HERE;const LOW=["oat","parts"').replace('"meal-parts', '"meal-time').replace("build/meal-parts.html", "build/meal-time.html").replace("Meal, one row a food", "Meal, how much and when")
SRC = SRC.replace('SHOTS = {', 'NEW = NEW.replace("MORE_HERE;", MORE)\nSHOTS = {"mq1-share": "parts", "mq2-half": "parts:1/2", "mq3-earlier": "early", "mq4-saved-food": "oat", "mq5-past-day": "past", "mq6-past-meal": "pastmeal"}\n_ = {')
SRC = SRC.replace('MENU = (', 'MENU = (("find", "A saved food, found"), ("oat", "Tapped"), ("done", "The meal"), ("parts", "The sandwich, tapped"), ("parts:1/2", "Half of it"), ("early", "Eaten earlier"), ("past", "Opened from yesterday on Food"), ("pastmeal", "Its meal"))\n_ = (')
exec(SRC, {"__file__": f"{HERE}/meal_parts.py", "MORE": MORE})
