"""Puts right the captures of the pump's settings that name the wrong active profile, and the changes they
made up (#329, docs/adr/adr-329-wrong-profile-numbers.md).

The captures of the app's first day have the active segment's index in the high byte of the active
profile's number (#65): 2562 is profile 2 in its eleventh segment. No profile has that number, so the
engine saw a switch to an unknown profile and one back, watched both as changes the person made, and
missed a real change made between them.
"""

from __future__ import annotations

import json

from ciq_autotune.watched_change import _pump_changes

_WRONG = ("active_idp > 255 AND EXISTS (SELECT 1 FROM profile_settings named WHERE named.captured_at = profile_settings.captured_at "
          "AND named.idp = profile_settings.active_idp & 255) AND NOT EXISTS (SELECT 1 FROM profile_settings named "
          "WHERE named.captured_at = profile_settings.captured_at AND named.idp = profile_settings.active_idp)")


def repair(store) -> None:
    """Gives those captures their profile's number, and takes out of the watched changes what only the wrong
    numbers said, all in one transaction. The engine's next look at the changes, which every Insights read
    makes after a write, records what the captures say now. Without such a capture this changes nothing."""
    if store.conn.execute(f"SELECT 1 FROM profile_settings WHERE {_WRONG} LIMIT 1").fetchone() is None:
        return
    with store._write_transaction():
        before = _changes(store)
        store.conn.execute(f"UPDATE profile_settings SET active_idp = active_idp & 255 WHERE {_WRONG}")
        after = _changes(store)
        _forget(store, gone={at for at in before if at not in after}, other={at for at in before if at in after and before[at] != after[at]})
        store._advance_revision(recorded_data=True)


def _changes(store) -> dict:
    """What changed on the pump, by the capture that first shows it."""
    return {str(change.at): change.blocks for change in _pump_changes(store.settings_snapshots())}


def _forget(store, gone: set, other: set) -> None:
    """Removes the watched changes dated at either, one that never happened or was another change, and opens
    again those that ended for one in ``gone``. The newest change is then for the engine to find again."""
    for record in store.follow_up_records("trial"):
        if record["changed_at"] in gone | other:
            store.conn.execute("DELETE FROM follow_up_records WHERE kind = 'trial' AND id = ?", (record["id"],))
            store.conn.execute("UPDATE follow_up_frontier SET trial_id = NULL, detected_at = NULL WHERE trial_id = ?", (record["id"],))
        elif record["ending"].get("kind") in ("superseded", "reverted") and record["ending"].get("effective_at") in gone:
            store.conn.execute("UPDATE follow_up_records SET record_json = ? WHERE kind = 'trial' AND id = ?",
                               (json.dumps({**record, "ending": store._follow_up_unavailable()}), record["id"]))
