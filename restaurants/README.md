# Restaurant menus

Each file here is one restaurant's menu with the nutrition it publishes. `scripts/restaurants.py` loads the menus into a [SparkyFitness](https://github.com/CodeWithCJ/SparkyFitness) server as foods with the restaurant as their brand. Meal uses a saved food before it looks a dish up anywhere else ([docs/meals.md](../docs/meals.md)).

## Load them into your server

You need Python 3.9 or later and your own SparkyFitness server, reached over https. Make an API key there that is not read-only.

1. Set the address and key for this terminal. `read -s` keeps the key out of your shell history.

   ```bash
   export SPARKYFITNESS_URL="https://your-server.example"
   ```

   ```bash
   read -s SPARKYFITNESS_API_KEY && export SPARKYFITNESS_API_KEY
   ```

2. See what would change. This writes nothing.

   ```bash
   python3 scripts/restaurants.py load --dry-run
   ```

3. Load them. This takes a little over a second for each food it adds or changes.

   ```bash
   python3 scripts/restaurants.py load
   ```

To load some of the restaurants, name their files after `load`.

It is safe to run again, also after it stopped halfway:

- A food already there under the same brand and name is changed only when its figures or serving differ. Capitals and spacing do not count. A food you saved by hand is treated the same way.
- The file wins. A figure you changed on the server goes back to the file's.
- The diary, foods of other brands and foods other people share with you are left alone.
- Nothing is deleted. When a menu drops or renames an item, delete the old food in SparkyFitness yourself.

## Add or refresh a restaurant

1. Give a Claude agent with web access [research-prompt.md](research-prompt.md) and the restaurant's name. It writes `restaurants/<restaurant>.json`.
2. Run `python3 scripts/restaurants.py check`.
3. Read `git diff`. There is one item on each line, so a changed figure is easy to see. Compare a few with the source.
4. Commit the file, then load it as above.

Keep a name as it is when you refresh, unless the restaurant renamed the item: a new name is a new food on the server.

## The file

| Field | What it is |
| --- | --- |
| `restaurant` | its name, which becomes the brand |
| `sources` | the restaurant's own pages or PDFs the figures are from |
| `read` | the date they were read |
| `items` | one line for each item that can be ordered, and each size of it |

| Field of an item | What it is |
| --- | --- |
| `name` | its name on the menu, with its size |
| `serving` | the serving as the restaurant prints it |
| `unit` | one word for one of it, such as `burger` or `cup`: the food's serving is 1 of these |
| `calories`, `protein`, `carbs`, `fat` | for that one; calories in kcal, the rest in grams. Carbs are total carbs |
| `fiber`, `sugar`, `saturated_fat`, `trans_fat`, `sodium`, `cholesterol` | left out when not published; sodium and cholesterol are in milligrams |
| `estimate` | `true` when the restaurant does not publish all four figures. Meal shows the food as an estimate |

`check` refuses a file with a missing or unknown field, an item listed twice, or calories that are off by more than 15% and 25 kcal from 4 a gram of protein and carbs and 9 a gram of fat.
