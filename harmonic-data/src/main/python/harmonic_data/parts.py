"""How much of a bolus sent from the app was for food and how much was a correction (#330, docs/adr/adr-330-food-and-correction.md).

The app sends the pump the whole dose as food, or with no carbs neither part, so the pump's record of it says
that. The engine reads the two parts: which setting a low after it speaks to, whether a correction was
stacked, and whether its size was changed from the one worked out, which is the two together.

``app_parts``, in the store beside the engine's tables, has a row for each such bolus, with what the app wrote
down when it sent it. The parts are worked out from that, or without it from the bolus's carbs and carb ratio.
"""

from __future__ import annotations

from harmonic_data.filled import SENT

# In units: ``worked``, the size worked out; ``for_carbs``, what it had for its carbs; ``taken``, what was taken off
# that for a pre-bolus before it. NULL where the app wrote none down.
_CREATE = ("CREATE TABLE IF NOT EXISTS app_parts "
           "(seq_num INTEGER PRIMARY KEY, worked REAL, for_carbs REAL, taken REAL)")

# As the app sends one: all food, to the pump's 32-bit rounding, or neither part. Any other has its parts from the pump.
_NO_PARTS = f"bolus_options = {SENT} AND correction_insulin = 0 AND (food_insulin = 0 OR abs(food_insulin - requested_insulin) < 0.005)"

#: The app writes a bolus down within this many seconds of when the pump has it asked for.
_SAME_BOLUS = 180


def restore(store, boluses: list) -> None:
    """Puts the parts into these rows, as the engine makes them of the pump's records, so that writing them
    again changes nothing. After ``filled.restore``, whose carb ratio they can need."""
    store.conn.execute(_CREATE)
    for row in boluses:
        held = store.conn.execute("SELECT worked, for_carbs, taken FROM app_parts WHERE seq_num = ?", (row["seq_num"],)).fetchone()
        parts = held and _parts(row["requested_insulin"], row["carbs"], row["carb_ratio"], *held)
        if parts:
            row["food_insulin"], row["correction_insulin"] = parts


def fill(store, asked: dict, sent: list, others: bool = False) -> int:
    """Gives the stored boluses sent from the app their parts, where these are known; returns how many changed.

    ``asked`` has when each was asked for, in Unix seconds, by sequence number. ``sent`` is what the app wrote
    down: ``t`` in Unix milliseconds, ``hundredths`` and ``carbs`` as sent, and ``worked``, ``forCarbs`` and
    ``taken`` in hundredths, each null where not known. ``others``: also the boluses the phone has no records
    of. After ``filled.fill``, whose carb ratio they can need."""
    store.conn.execute(_CREATE)
    changed = 0
    with store._write_transaction():
        for seq, at in asked.items():
            row = store.conn.execute(
                f"SELECT requested_insulin, ifnull(carbs, 0) FROM bolus_events LEFT JOIN app_parts USING (seq_num) "
                f"WHERE seq_num = ? AND (app_parts.seq_num IS NOT NULL OR {_NO_PARTS})", (seq,)).fetchone()
            if row:
                wrote = _written_down(sent, at, *row)
                # What was found before stays, and what was written down since is added.
                store.conn.execute("INSERT INTO app_parts VALUES (?, ?, ?, ?) ON CONFLICT DO UPDATE SET worked = ifnull(worked, excluded.worked), "
                                   "for_carbs = ifnull(for_carbs, excluded.for_carbs), taken = ifnull(taken, excluded.taken)",
                                   (seq, *(None if wrote.get(k) is None else wrote[k] / 100 for k in ("worked", "forCarbs", "taken"))))
        if others:
            store.conn.execute(f"INSERT OR IGNORE INTO app_parts (seq_num) SELECT seq_num FROM bolus_events WHERE {_NO_PARTS}")
        for seq, t, food, correction, *known in store.conn.execute(
                "SELECT seq_num, t, food_insulin, correction_insulin, requested_insulin, carbs, carb_ratio, worked, for_carbs, taken "
                "FROM app_parts JOIN bolus_events USING (seq_num)").fetchall():
            parts = _parts(*known)
            if parts and parts != (food, correction):
                store.conn.execute("UPDATE bolus_events SET food_insulin = ?, correction_insulin = ? WHERE seq_num = ?", (*parts, seq))
                store.touched.add(t[:10])
                changed += 1
        if changed:
            store._advance_revision(recorded_data=True)
    return changed


def _written_down(sent: list, at: int, units: float, carbs: float) -> dict:
    """What the app wrote down of the bolus asked for ``at``, or nothing."""
    same = [s for s in sent if abs(s["t"] / 1000 - at) <= _SAME_BOLUS and abs(s["hundredths"] - units * 100) <= 1 and s["carbs"] == round(carbs)]
    return min(same, key=lambda s: abs(s["t"] / 1000 - at), default={})


def _parts(units, carbs, ratio, worked, for_carbs, taken) -> tuple | None:
    """The food and correction parts, which make the size worked out: of the one sent, where the app wrote no other down.
    None where it is not known what the carbs needed. A correction that would take off from the food leaves no part."""
    if for_carbs is None:
        if carbs and not ratio:
            return None
        for_carbs = carbs / ratio if carbs else 0.0
    worked = units if worked is None else worked
    food = round(min(max(for_carbs - (taken or 0.0), 0.0), worked), 2)
    return food, round(worked - food, 2)
