#!/usr/bin/env python3
# جولة ثانية: عتبات Lead-Lag أشد، ومتغيرات اتجاه أدق، على نفس كاش 28 يومًا.
import json, os
import numpy as np
from calibrate import (fetch, leadlag_signals, leadlag_entry, simulate,
                       aggregate, trend_signals, HERE)

times, close, high, low, _ = fetch(28)
T = len(close); mid = T // 2
impulse, sig = leadlag_signals(close)
out = {}
for name, params in [
    ("ll_4_060_10", (4, 0.60, 10)), ("ll_4_060_15", (4, 0.60, 15)),
    ("ll_4_070_10", (4, 0.70, 10)), ("ll_8_060_10", (8, 0.60, 10)),
    ("ll_4_060_5_nofair", None),
]:
    if params is None:
        fn = leadlag_entry(impulse, sig, 4, 0.60, 5, fair_gate=False)
    else:
        fn = leadlag_entry(impulse, sig, *params)
    out[name] = (simulate(close, 200, mid, fn, 15),
                 simulate(close, mid, T, fn, 15),
                 simulate(close, 200, T, fn, 15))
    print(name, out[name], flush=True)

c15, h15, l15 = aggregate(close, high, low, 15)
mid15 = len(c15) // 2
for name, fn, expiry in [
    ("trend15_roc4_02", trend_signals(c15, h15, l15, 4, 0.2), 96),
    ("trend15_roc4_03", trend_signals(c15, h15, l15, 4, 0.3), 96),
    ("trend15_roc4_05", trend_signals(c15, h15, l15, 4, 0.5), 96),
    ("trend15_roc8_03", trend_signals(c15, h15, l15, 8, 0.3), 96),
    ("trend15_roc4_03_exp16", trend_signals(c15, h15, l15, 4, 0.3), 16),
    ("donchian15_10", trend_signals(c15, h15, l15, 16, 0.5, donchian=10), 96),
    ("donchian15_20", trend_signals(c15, h15, l15, 16, 0.5, donchian=20), 96),
    ("donchian15_40", trend_signals(c15, h15, l15, 16, 0.5, donchian=40), 96),
]:
    out[name] = (simulate(c15, 70, mid15, fn, expiry),
                 simulate(c15, mid15, len(c15), fn, expiry),
                 simulate(c15, 70, len(c15), fn, expiry))
    print(name, out[name], flush=True)

with open(os.path.join(HERE, "calibration2_results.json"), "w") as f:
    json.dump(out, f, ensure_ascii=False, indent=1, default=str)
print("saved calibration2_results.json")
