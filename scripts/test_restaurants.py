#!/usr/bin/env python3
"""Tests restaurants.py through its commands, on made-up menus and a made-up SparkyFitness server.
Also checks the menus in restaurants/. Run: python3 scripts/test_restaurants.py"""
import contextlib
from http.server import BaseHTTPRequestHandler, HTTPServer
import io
import json
import os
from pathlib import Path
import tempfile
import threading
import unittest
from unittest import mock
from urllib.parse import parse_qs, urlparse

import restaurants

BURGER = dict(name="Barn Burger", serving="1 burger", unit="burger", calories=500, protein=25, carbs=40, fat=26.5, sodium=900)
FRIES = dict(name="Fries, Small", serving="85 g", unit="serving", calories=240, protein=3, carbs=30, fat=12)


def menu(*items, **other):
    return dict(restaurant="Burger Barn", sources=["https://example.com/menu.pdf"], read="2027-01-01", items=list(items), **other)


class Server(BaseHTTPRequestHandler):
    """SparkyFitness's food calls, as v1.14.1 answers them. Any other call is a 404."""

    def do_GET(self):
        url = urlparse(self.path)
        query = {k: v[0] for k, v in parse_qs(url.query).items()}
        if self.refused() or url.path != "/api/foods/foods-paginated" or query["foodFilter"] != "mine":
            return self.answer(404, {})
        size, page = int(query["itemsPerPage"]), int(query["currentPage"])
        self.answer(200, dict(foods=self.server.foods[size * (page - 1):size * page], totalCount=len(self.server.foods)))

    def do_POST(self):
        body = self.body()
        if self.refused() or self.path != "/api/foods":
            return self.answer(404, {})
        self.answer(201, self.server.save(body.pop("name"), body.pop("brand"), **body))

    def do_PUT(self):
        body = self.body()
        for food in self.server.foods:
            if self.path == f"/api/foods/food-variants/{food['default_variant']['id']}" and body.pop("food_id") == food["id"]:
                food["default_variant"].update(body)
                return self.answer(200, food["default_variant"])
        self.answer(404, {})

    def body(self):
        self.server.writes.append(self.command)
        return json.loads(self.rfile.read(int(self.headers["Content-Length"])))

    def refused(self):
        return self.headers["X-API-Key"] != "made-up-key"

    def answer(self, status, body):
        self.send_response(status)
        if status == 302:
            self.send_header("Location", self.server.elsewhere)
        self.end_headers()
        self.wfile.write(json.dumps(body).encode())

    def log_message(self, *_):
        pass


class FakeSparkyFitness(HTTPServer):
    def __init__(self):
        super().__init__(("127.0.0.1", 0), Server)
        self.foods, self.writes = [], []
        self.address = f"http://127.0.0.1:{self.server_port}"

    def save(self, name, brand, **variant):
        n = len(self.foods)
        self.foods.append(dict(id=f"f{n}", name=name, brand=brand, default_variant=dict(id=f"v{n}", **variant)))
        return self.foods[-1]


class Restaurants(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.folder = Path(folder.name)
        self.server = FakeSparkyFitness()
        threading.Thread(target=self.server.serve_forever, args=(0.01,), daemon=True).start()
        self.addCleanup(self.server.server_close)
        self.addCleanup(self.server.shutdown)

    def run_it(self, *args, api_key="made-up-key", scheme="http://"):
        """What the command prints, or how it refuses. The made-up server has no https."""
        env = dict(SPARKYFITNESS_URL=self.server.address + "/", SPARKYFITNESS_API_KEY=api_key)
        out = io.StringIO()
        with mock.patch.object(restaurants, "MENUS", self.folder), mock.patch.object(restaurants, "PAUSE", 0), \
                mock.patch.object(restaurants, "SCHEME", scheme), mock.patch.dict(os.environ, env), mock.patch("sys.argv", ["restaurants.py", *args]), \
                contextlib.redirect_stdout(out):
            try:
                restaurants.main()
            except SystemExit as e:
                return f"refused: {e.code}"
        return out.getvalue().strip()

    def keep(self, menu, file="burger-barn.json"):
        (self.folder / file).write_text(json.dumps(menu))

    def figures(self, name):
        return [food["default_variant"] for food in self.server.foods if food["name"] == name]

    # check

    def test_the_menus_in_the_repo_are_fine(self):
        restaurants.read(sorted(restaurants.MENUS.glob("*.json")))

    def test_check_takes_a_right_menu(self):
        self.keep(menu(BURGER, dict(FRIES, estimate=True)))
        self.assertEqual("2 items of 1 restaurants are fine.", self.run_it("check"))

    def test_check_names_each_thing_wrong(self):
        for wrong, said in (
            (menu(), "no items"),
            (dict(menu(BURGER), sources=[]), "sources"),
            (dict(menu(BURGER), read="January"), "read"),
            (dict(menu(BURGER), restaurant=""), "restaurant"),
            (menu({k: v for k, v in BURGER.items() if k != "carbs"}), "Barn Burger: carbs is not a figure"),
            (menu(dict(BURGER, carbs="40")), "Barn Burger: carbs is not a figure"),
            (menu(dict(BURGER, sugars=4)), "Barn Burger: sugars is not a field"),
            (menu(dict(BURGER, estimate=False)), "Barn Burger: estimate"),
            (menu(BURGER, dict(BURGER, name="barn  burger")), "barn  burger: listed twice"),
            # 40 g typed as 4.
            (menu(dict(BURGER, carbs=4)), "Barn Burger: 500 calories, but its protein, carbs and fat make 354"),
        ):
            with self.subTest(said):
                self.keep(wrong)
                answer = self.run_it("check")
                self.assertIn("refused: burger-barn.json: ", answer)
                self.assertIn(said, answer)

    # load

    def test_the_first_load_adds_and_the_second_changes_nothing(self):
        self.keep(menu(BURGER, dict(FRIES, estimate=True)))
        self.assertEqual("Burger Barn: 2 new, 0 changed, 0 unchanged", self.run_it("load"))
        self.assertEqual(["Burger Barn"] * 2, [food["brand"] for food in self.server.foods])
        self.assertEqual([dict(id="v0", serving_size=1, serving_unit="burger", calories=500, protein=25, carbs=40, fat=26.5,
                               sodium=900, ai_confidence=None)], self.figures("Barn Burger"))
        self.assertEqual("medium", self.figures("Fries, Small")[0]["ai_confidence"])
        self.assertEqual("Burger Barn: 0 new, 0 changed, 2 unchanged", self.run_it("load"))
        self.assertEqual(["POST", "POST"], self.server.writes)

    def test_a_changed_figure_updates_that_food_alone(self):
        self.keep(menu(BURGER, FRIES))
        self.run_it("load")
        self.keep(menu(BURGER, dict(FRIES, carbs=32)))
        self.assertEqual("Burger Barn: 0 new, 1 changed, 1 unchanged", self.run_it("load"))
        self.assertEqual(["POST", "POST", "PUT"], self.server.writes)
        self.assertEqual([(32, "manual")], [(f["carbs"], f["source"]) for f in self.figures("Fries, Small")])

    def test_a_food_saved_by_hand_is_used(self):
        # Every figure the same, as text, under other capitals.
        self.server.save("Barn burger", "burger barn", serving_size="1.0", serving_unit="burger", calories="500.00",
                         protein="25", carbs="40.0", fat="26.5", sodium="900", ai_confidence=None)
        # With its fat missing, and for another serving.
        self.server.save("Fries, Small", "Burger Barn", serving_size=85, serving_unit="g", calories=240, protein=3, carbs=30, fat=None)
        self.keep(menu(BURGER, FRIES))
        self.assertEqual("Burger Barn: 0 new, 1 changed, 1 unchanged", self.run_it("load"))
        self.assertEqual(["PUT"], self.server.writes)
        self.assertEqual([(1, "serving", 12)], [(f["serving_size"], f["serving_unit"], f["fat"]) for f in self.figures("Fries, Small")])

    def test_the_same_name_of_another_brand_is_left_alone(self):
        self.server.save("Fries, Small", "Casa Luna", calories=1)
        self.server.save("Fries, Small", None, calories=2)
        self.keep(menu(FRIES))
        self.assertEqual("Burger Barn: 1 new, 0 changed, 0 unchanged", self.run_it("load"))
        self.assertEqual([1, 2, 240], [f["calories"] for f in self.figures("Fries, Small")])

    def test_a_food_past_the_first_page_is_found(self):
        self.keep(menu(BURGER, FRIES))
        self.run_it("load")
        with mock.patch.object(restaurants, "PAGE", 1):
            self.assertEqual("Burger Barn: 0 new, 0 changed, 2 unchanged", self.run_it("load"))

    def test_a_dry_run_says_what_it_would_do_and_writes_nothing(self):
        self.server.save("Fries, Small", "Burger Barn", calories=1)
        self.keep(menu(BURGER, FRIES))
        self.assertEqual("add: Burger Barn, Barn Burger\nchange: Burger Barn, Fries, Small\n"
                         "Burger Barn: 1 new, 1 changed, 0 unchanged (dry run)", self.run_it("load", "--dry-run"))
        self.assertEqual([], self.server.writes)

    def test_only_the_restaurants_named_are_loaded(self):
        self.keep(menu(BURGER))
        self.keep(dict(menu(FRIES), restaurant="Casa Luna"), "casa-luna.json")
        self.assertEqual("Casa Luna: 1 new, 0 changed, 0 unchanged", self.run_it("load", str(self.folder / "casa-luna.json")))

    def test_a_menu_with_a_mistake_is_not_loaded(self):
        self.keep(menu(FRIES, dict(BURGER, carbs=4)))
        self.assertIn("refused", self.run_it("load"))
        self.assertEqual([], self.server.writes)

    def test_an_item_in_two_files_is_not_loaded(self):
        self.keep(menu(BURGER, FRIES))
        self.keep(dict(menu(dict(BURGER, name="Barn burger")), restaurant="burger barn"), "burger-barn-new.json")
        said = "1 items of Burger Barn are in an earlier file too, such as Barn Burger"
        self.assertEqual(f"refused: burger-barn.json: {said}", self.run_it("check"))
        self.assertIn(said, self.run_it("load"))
        file = str(self.folder / "burger-barn.json")
        self.assertIn("burger-barn.json: 2 items of Burger Barn", self.run_it("load", file, file))
        self.assertEqual([], self.server.writes)

    def test_a_key_pasted_with_a_line_break_works(self):
        self.keep(menu(BURGER))
        self.assertEqual("Burger Barn: 1 new, 0 changed, 0 unchanged", self.run_it("load", api_key="made-up-key\r\n"))

    def test_an_address_without_https_is_refused(self):
        self.keep(menu(BURGER))
        self.assertEqual("refused: SPARKYFITNESS_URL has to start with https://", self.run_it("load", scheme="https://"))

    def test_the_key_is_not_sent_on_by_a_redirect(self):
        other = FakeSparkyFitness()
        self.addCleanup(other.server_close)
        self.server.elsewhere = other.address
        self.keep(menu(BURGER))
        with mock.patch.object(Server, "do_GET", lambda request: request.answer(302, {})):
            self.assertIn("refused: SparkyFitness answered 302", self.run_it("load"))


if __name__ == "__main__":
    unittest.main()
