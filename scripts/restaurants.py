#!/usr/bin/env python3
"""Check the restaurant menus in restaurants/, and load them into a SparkyFitness server.

    scripts/restaurants.py check
    scripts/restaurants.py load [--dry-run] [restaurants/<file>.json ...]

load makes each item a food of his own, with the restaurant as its brand. A food already there under that
brand and name gets the item's figures if they differ, and is otherwise left alone. Nothing is deleted, and
neither the diary nor another food is touched. With --dry-run it only says what it would do. Without files it
takes every restaurant. The server comes from SPARKYFITNESS_URL and SPARKYFITNESS_API_KEY.

See restaurants/README.md.
"""
import argparse
from datetime import date
import json
import os
from pathlib import Path
import sys
import time
import urllib.error
import urllib.request

MENUS = Path(__file__).resolve().parent.parent / "restaurants"
FIGURES = ("calories", "protein", "carbs", "fat")
# What we call a nutrient, and what SparkyFitness does.
MORE = {"fiber": "dietary_fiber", "sugar": "sugars", "sodium": "sodium", "saturated_fat": "saturated_fat",
        "trans_fat": "trans_fat", "cholesterol": "cholesterol"}
PAGE = 1000
# SparkyFitness takes 60 new foods a minute and 100 calls a minute from one key.
PAUSE = 1.1
# The key is never sent unencrypted.
SCHEME = "https://"


def text(value):
    return isinstance(value, str) and value.strip() == value != ""


def figure(value):
    return type(value) in (int, float) and value >= 0


def key(brand, name):
    """A brand and name as they are compared: capitals and spacing do not make another food."""
    return tuple(" ".join(words.casefold().split()) for words in (brand or "", name))


def item_problems(item):
    wrong = [f"{k} is not text" for k in ("name", "serving", "unit") if not text(item.get(k))]
    wrong += [f"{k} is not a figure" for k in FIGURES if not figure(item.get(k))]
    wrong += [f"{k} is not a figure" for k in MORE if k in item and not figure(item[k])]
    if item.get("estimate", True) is not True:
        wrong.append("estimate is true or left out")
    unknown = set(item) - {"name", "serving", "unit", "estimate", *FIGURES, *MORE}
    wrong += [f"{k} is not a field" for k in sorted(unknown)]
    if not wrong:
        worked_out = 4 * item["protein"] + 4 * item["carbs"] + 9 * item["fat"]
        if abs(worked_out - item["calories"]) > max(25, 0.15 * item["calories"]):
            wrong.append(f"{item['calories']} calories, but its protein, carbs and fat make {worked_out:.0f}")
    return wrong


def problems(menu):
    """What is wrong with one restaurant's file, a line for each."""
    wrong = [] if text(menu.get("restaurant")) else ["restaurant is not text"]
    sources = menu.get("sources")
    if not (isinstance(sources, list) and sources and all(text(s) and s.startswith("https://") for s in sources)):
        wrong.append("sources is not a list of https addresses")
    try:
        date.fromisoformat(menu.get("read"))
    except (TypeError, ValueError):
        wrong.append("read is not a date such as 2027-01-31")
    wrong += [f"{k} is not a field" for k in sorted(set(menu) - {"restaurant", "sources", "read", "items"})]
    if not menu.get("items"):
        wrong.append("no items")
    seen = set()
    for item in menu.get("items", []):
        name = item.get("name")
        wrong += [f"{name}: {problem}" for problem in item_problems(item)]
        if text(name):
            if key("", name) in seen:
                wrong.append(f"{name}: listed twice")
            seen.add(key("", name))
    return wrong


def read(files):
    """The menus in [files], or an exit that says everything wrong with them."""
    menus, wrong, seen = [], [], set()
    for file in files:
        try:
            menu = json.loads(file.read_text(encoding="utf-8"))
        except ValueError as e:
            wrong.append(f"{file.name}: not JSON: {e}")
            continue
        menus.append(menu)
        found = problems(menu)
        wrong += [f"{file.name}: {problem}" for problem in found]
        if not found:
            # load would add such an item twice.
            items = {key(menu["restaurant"], item["name"]): item["name"] for item in menu["items"]}
            again = [name for k, name in items.items() if k in seen]
            if again:
                wrong.append(f"{file.name}: {len(again)} items of {menu['restaurant']} are in an earlier file too, such as {again[0]}")
            seen.update(items)
    if wrong:
        sys.exit("\n".join(wrong))
    return menus


class NoRedirect(urllib.request.HTTPRedirectHandler):
    """The key goes to his server and nowhere else."""

    def redirect_request(self, *_):
        return None


class SparkyFitness:
    def __init__(self, address, api_key):
        self.address, self.api_key = address.rstrip("/"), api_key
        self.opener = urllib.request.build_opener(NoRedirect)

    def call(self, method, path, body=None):
        request = urllib.request.Request(
            self.address + path, method=method, data=None if body is None else json.dumps(body).encode(),
            headers={"X-API-Key": self.api_key, "Content-Type": "application/json", "User-Agent": "harmonic-restaurants"})
        try:
            with self.opener.open(request, timeout=30) as answer:
                return json.load(answer)
        except urllib.error.HTTPError as e:
            sys.exit(f"SparkyFitness answered {e.code}: {e.read(300).decode(errors='replace')}\nIt is safe to run again.")
        except (urllib.error.URLError, OSError) as e:
            sys.exit(f"No answer from SparkyFitness: {getattr(e, 'reason', e)}\nIt is safe to run again.")

    def foods(self):
        """His own foods by brand and name. One he saved twice is there twice."""
        found, page = {}, 1
        while True:
            foods = self.call("GET", f"/api/foods/foods-paginated?foodFilter=mine&currentPage={page}"
                                     f"&itemsPerPage={PAGE}&sortBy=name:asc")["foods"]
            for food in foods:
                found.setdefault(key(food["brand"], food["name"]), []).append(food)
            if len(foods) < PAGE:
                return found
            page += 1


def serving(item):
    """[item] as SparkyFitness keeps a food's serving. Meal shows a food with ai_confidence as an estimate."""
    return {"serving_size": 1, "serving_unit": item["unit"], **{k: item[k] for k in FIGURES},
            **{theirs: item[ours] for ours, theirs in MORE.items() if ours in item},
            "ai_confidence": "medium" if item.get("estimate") else None}


def same(kept, wanted):
    """Whether SparkyFitness has [wanted] already. It may send a figure as text."""
    for field, value in wanted.items():
        has = kept.get(field)
        if field == "ai_confidence":
            if (has is None) != (value is None):
                return False
        elif isinstance(value, str) or has is None:
            if has != value:
                return False
        elif abs(float(has) - value) > 0.001:
            return False
    return True


def load(menus, server, dry_run):
    there = server.foods()
    for menu in menus:
        new = changed = unchanged = 0
        for item in menu["items"]:
            wanted = serving(item)
            found = there.get(key(menu["restaurant"], item["name"]), [])
            stale = [food for food in found if not same(food["default_variant"], wanted)]
            calls = [("PUT", f"/api/foods/food-variants/{food['default_variant']['id']}", {"food_id": food["id"], "source": "manual", **wanted})
                     for food in stale]
            if not found:
                calls = [("POST", "/api/foods", {"name": item["name"], "brand": menu["restaurant"], **wanted})]
            new += not found
            changed += bool(stale)
            unchanged += bool(found and not stale)
            if dry_run and calls:
                print(f"{'change' if stale else 'add'}: {menu['restaurant']}, {item['name']}")
            elif calls:
                for call in calls:
                    server.call(*call)
                    time.sleep(PAUSE)
        print(f"{menu['restaurant']}: {new} new, {changed} changed, {unchanged} unchanged" + (" (dry run)" if dry_run else ""))


def main():
    parser = argparse.ArgumentParser(description="Check restaurant menus, and load them into SparkyFitness.")
    commands = parser.add_subparsers(dest="command", required=True)
    commands.add_parser("check")
    loading = commands.add_parser("load")
    loading.add_argument("--dry-run", action="store_true")
    loading.add_argument("files", nargs="*", type=Path)
    args = parser.parse_args()
    menus = read(getattr(args, "files", None) or sorted(MENUS.glob("*.json")))
    if args.command == "check":
        print(f"{sum(len(m['items']) for m in menus)} items of {len(menus)} restaurants are fine.")
        return
    # A pasted key can end in a line break, which the error about it would print with the key.
    address, api_key = (os.getenv(name, "").strip() for name in ("SPARKYFITNESS_URL", "SPARKYFITNESS_API_KEY"))
    if not address or not api_key:
        sys.exit("Set SPARKYFITNESS_URL and SPARKYFITNESS_API_KEY.")
    if not address.startswith(SCHEME):
        sys.exit(f"SPARKYFITNESS_URL has to start with {SCHEME}")
    load(menus, SparkyFitness(address, api_key), args.dry_run)


if __name__ == "__main__":
    main()
