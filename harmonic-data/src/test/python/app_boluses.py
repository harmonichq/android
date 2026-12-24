"""A bolus sent from the app is not an Override on Overview (#328, docs/adr/adr-328-overview-boluses.md).

The pump marks every bolus sent to it over Bluetooth as one whose calculated size was changed, whether
or not it was, for it calculated none. The engine's insulin summary took that mark at its word, and had no
delivery method for such a bolus. Here the summary counts it as Food or Correction, by the engine's own
split, which Day draws too, and as Standard. Override keeps the boluses whose size was changed on the pump.
"""

from __future__ import annotations

from ciq_autotune import insulin_summary

from harmonic_data.filled import SENT

_overridden = insulin_summary._overridden

insulin_summary._overridden = lambda bolus: bolus.bolus_options != SENT and _overridden(bolus)
insulin_summary._METHOD_BY_CODE = {**insulin_summary._METHOD_BY_CODE, SENT: "standard"}
