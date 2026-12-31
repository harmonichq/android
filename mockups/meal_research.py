"""Meal looks a dish up (#456): the wait, published figures, an estimate from the web with its sources, and the same dish the next time, on meal_parts.py's own screens.
Every food, restaurant and figure is made up. Usage: python3 meal_research.py   Writes build/meal-research.html, which works by touch, and now/mv*.png."""
import os
HERE = os.path.dirname(os.path.abspath(__file__))
SRC = open(f"{HERE}/meal_parts.py").read()
MORE = """
const TACO=[640,58,31,30],FRY=[330,43,4,16],ASK="Fish tacos from Casa Luna",TWO="Burger Barn medium fry, and the fish tacos from Casa Luna";
let v=[...TACO];
const looking=w=>`<div class="busy" style="min-height:62px"><s></s><div>${w}<div style="font-size:13px;line-height:18px">Only the first time. Up to a minute.</div></div></div>`;
const listed=l=>`<div class="foods" style="border-top:1px solid var(--rule)">${l.join("")}</div>`;
const mine=()=>food("Fish tacos","1 order of 3 tacos, estimated from the web",v[1],"tacos");
const out='<svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="#a49c90" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M8 16L18 6M9 6h9v9"/></svg>';
const link=(t,s)=>`<div style="display:flex;align-items:center;min-height:48px;border-top:1px solid var(--rule)"><div style="flex:1;min-width:0"><div style="font-size:15px;line-height:20px">${t}</div><div class="m" style="font-size:13px;line-height:18px">${s}</div></div>${out}</div>`;
const figs=l=>`<div>${l.map(([a,b])=>`<div class="fig"><span>${a}</span><span>${b}</span></div>`).join("")}</div>`;
const four=(n,a,x)=>figs([["Name",n],["Amount",a],["Carbs",x[1]+" g"],["Calories",x[0]],["Protein",x[2]+" g"],["Fat",x[3]+" g"]]);
const note=t=>`<div class="m" style="font-size:14px;line-height:20px;margin-bottom:4px">${t}</div>`;
const two=to=>`<div class="two" style="margin-top:14px"><div class="save alt" data-go="${to}">Remove</div><div class="save" data-go="${to}">Done</div></div>`;
Object.assign(S,{
 rtype:()=>typing(TWO,"rlook",""),
 rlook:()=>head("Meal",1)+none+quote(TWO)+busy("Looking in your diary…")+foot(0),
 rwait:()=>head("Medium fry",1,1)+none+quote(TWO)+looking("Looking up fish tacos on the web…")+listed([food("Medium fry","1 medium, from FatSecret",43,"fry")])+foot(0),
 rdone:()=>head("Medium fry, fish tacos",1,1)+total(sum([FRY,v]))+quote(TWO)+listed([food("Medium fry","1 medium, from FatSecret",43,"fry"),mine()])+foot(1),
 fry:()=>short("Medium fry","rdone")+note("Burger Barn, from FatSecret. The amount changes the rest.")+four("Medium fry","1 medium",FRY)+two("rdone"),
 tacos:()=>short("Fish tacos","rdone")+note("Casa Luna, estimated from the web. The amount changes the rest.")+four("Fish tacos","3 tacos",v)
  +`<h4 style="margin:16px 0 4px">What makes up the 58 g</h4><div style="font-size:15px;line-height:20px;margin-bottom:10px">3 corn tortillas 36 g, batter 15 g, slaw and sauce 7 g</div>${link("Casa Luna dinner menu","What is in the dish · casaluna.example")}${link("Baja fish taco, 1 taco","Carbs of a similar taco · tacofacts.example")}`+two("rdone"),
 next:()=>head("Fish tacos",1,1)+total(TACO)+quote("Casa Luna fish tacos")+listed([food("Fish tacos","3 tacos, saved estimate",58,"nexttap")])+foot(1),
 nexttap:()=>short("Fish tacos","next")+note("Casa Luna, saved estimate. The amount changes the rest.")+four("Fish tacos","3 tacos",TACO)+two("next"),
 fixed:()=>head("Fish tacos",1,1)+total([640,50,31,30])+quote("Casa Luna fish tacos")+listed([food("Fish tacos","3 tacos, saved food",50,"")])+foot(1),
 guess:()=>S.next().replace("3 tacos, saved estimate","1 serving, rough estimate").replace("nexttap","nonetap"),
 none:()=>head("Fish tacos",1,1)+`<div class="n">–<u>g carbs</u></div><div class="m" style="font-size:14px;margin-top:4px">Fish tacos needs carbs</div>`+quote("Casa Luna fish tacos")+listed([`<div class="r" data-go="nonetap"><div><em>Fish tacos</em><small class="am">Nothing found on the web</small></div>${num("–")}</div>`])+foot(0),
 nonetap:()=>short("Fish tacos","none")+`<div style="font-size:14px;line-height:20px;margin-bottom:6px"><span class="am">Nothing found on the web.</span> <span class="m">Fill in the numbers, or get a rough estimate with no sources.</span></div><div class="save" style="margin:10px 0 6px" data-go="guess">Estimate</div>`+figs([["Name","Fish tacos"],["Amount","1 serving"],["Carbs","–"],["Calories","–"],["Protein","–"],["Fat","–"]])+two("none").replace('class="save" data','class="save off" data')});
"""
SRC = SRC.replace('const LOW=["parts"', 'MORE_HERE;const LOW=["fry","tacos","nexttap","nonetap","parts"').replace('"meal-parts', '"meal-research').replace("build/meal-parts.html", "build/meal-research.html").replace("Meal, one row a food", "Meal, a dish looked up")
SRC = SRC.replace('if(a==="look")', 'if(a==="rlook")timer=setTimeout(()=>show("rwait"),2500);if(a==="rwait")timer=setTimeout(()=>show("rdone"),6000);if(a==="look")')
SRC = SRC.replace('SHOTS = {', 'NEW = NEW.replace("MORE_HERE;", MORE)\nSHOTS = {"mv1-wait": "rwait", "mv2-done": "rdone", "mv3-from-web": "tacos", "mv4-listed": "fry", "mv5-next-time": "next", "mv6-nothing": "none", "mv7-nothing-tapped": "nonetap"}\n_ = {')
SRC = SRC.replace('MENU = (', 'MENU = (("rtype", "Typing a sentence"), ("rwait", "One dish looked up"), ("rdone", "The meal"), ("fry", "The fry, tapped"), ("tacos", "The tacos, tapped"), ("next", "The tacos, next time"), ("fixed", "After you correct them"), ("none", "Nothing found"), ("nonetap", "Nothing found, tapped"))\n_ = (').replace('location.hash.slice(1)||"open"', 'location.hash.slice(1)||"rtype"')
OUT = os.environ.get("OUT", f"{HERE}/now"); SRC = SRC.replace("{HERE}/now/", "{OUT}/")
exec(SRC, {"__file__": f"{HERE}/meal_parts.py", "MORE": MORE, "OUT": OUT})
