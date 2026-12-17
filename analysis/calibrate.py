#!/usr/bin/env python3
# معايرة Trading Brain على شموع دقيقة حقيقية من Binance Vision (بلا مفتاح).
# يحاكي منطق v1.1 كما هو (نسخة الاختبار الرجعي: إشارة عند إغلاق i ودخول عند i+1)
# ومتغيرات عتبات، وتجميع 5 دقائق، ومحرك اتجاه/زخم أبطأ 15 دقيقة و60 دقيقة.
# تقسيم زمني: النصف الأول معايرة، الثاني تحقق. التكاليف كما في التطبيق:
# رسوم 0.05% + انزلاق 0.02% لكل جهة = 14bp ذهابًا وإيابًا.
# الاستخدام: python3 calibrate.py [days]  (الافتراضي 28)
import json, math, os, sys, time, urllib.request
import numpy as np

SYMBOLS = ["BTC", "ETH", "SOL", "AVAX", "LINK", "DOGE", "SUI"]
FEE = 0.0005
SLIP = 0.0002
COST_BP = 14.0
HERE = os.path.dirname(os.path.abspath(__file__))
CACHE = os.path.join(HERE, "candles_cache.npz")


def fetch(days):
    # أرشيف Binance Vision اليومي الرسمي (نفس شموع المنصة) لأيام UTC كاملة،
    # لأن ترقيم API بشموع 1000 اصطدم بحد الوزن (HTTP 418). اليوم الجاري
    # يُجلب بطلب API واحد لكل عملة.
    if os.path.exists(CACHE):
        z = np.load(CACHE)
        if int(z["days"]) >= days:
            return z["times"], z["close"], z["high"], z["low"], int(z["end_ms"])
    import datetime, io, zipfile
    today = datetime.datetime.now(datetime.timezone.utc).date()
    dates = [today - datetime.timedelta(days=d) for d in range(days, 0, -1)]
    all_close, all_high, all_low, times = {}, {}, {}, None
    for sym in SYMBOLS:
        sym_cache = os.path.join(HERE, f"candles_{sym}.json")
        if os.path.exists(sym_cache):
            with open(sym_cache) as f:
                saved = json.load(f)
            if saved.get("archive_days", 0) >= days:
                rows = {int(k): tuple(v) for k, v in saved["rows"].items()}
                ts = sorted(rows)
                if times is None:
                    times = ts
                h = np.empty(len(times)); l = np.empty(len(times)); c = np.empty(len(times))
                last = None
                for i, t in enumerate(times):
                    if t in rows:
                        last = rows[t]
                    h[i], l[i], c[i] = last
                all_high[sym], all_low[sym], all_close[sym] = h, l, c
                print(sym, len(ts), "candles (cache)", flush=True)
                continue
        rows = {}
        for d in dates:
            url = (f"https://data.binance.vision/data/spot/daily/klines/{sym}USDT/1m/"
                   f"{sym}USDT-1m-{d.isoformat()}.zip")
            req = urllib.request.Request(url, headers={"User-Agent": "TradingBrain-calibration"})
            with urllib.request.urlopen(req, timeout=30) as r:
                blob = r.read()
            with zipfile.ZipFile(io.BytesIO(blob)) as zf:
                text = zf.read(zf.namelist()[0]).decode()
            for line in text.strip().splitlines():
                parts = line.split(",")
                t = int(parts[0])
                if t > 10**15:
                    t //= 1000
                rows[t] = (float(parts[2]), float(parts[3]), float(parts[4]))
        # اليوم الجاري من API (طلب واحد)
        try:
            url = f"https://data-api.binance.vision/api/v3/klines?symbol={sym}USDT&interval=1m&limit=1000"
            req = urllib.request.Request(url, headers={"User-Agent": "TradingBrain-calibration"})
            with urllib.request.urlopen(req, timeout=20) as r:
                data = json.loads(r.read())
            for row in data:
                rows[int(row[0])] = (float(row[2]), float(row[3]), float(row[4]))
        except Exception as e:
            print(sym, "today fetch skipped:", e, flush=True)
        ts = sorted(rows)
        if times is None:
            times = ts
        h = np.empty(len(times)); l = np.empty(len(times)); c = np.empty(len(times))
        last = None
        for i, t in enumerate(times):
            if t in rows:
                last = rows[t]
            h[i], l[i], c[i] = last
        all_high[sym], all_low[sym], all_close[sym] = h, l, c
        with open(sym_cache, "w") as f:
            json.dump({"archive_days": days, "rows": {str(k): v for k, v in rows.items()}}, f)
        print(sym, len(ts), "candles", flush=True)
    close = np.column_stack([all_close[s] for s in SYMBOLS])
    high = np.column_stack([all_high[s] for s in SYMBOLS])
    low = np.column_stack([all_low[s] for s in SYMBOLS])
    times_arr = np.array(times, dtype=np.int64)
    end_ms = int(times_arr[-1])
    np.savez_compressed(CACHE, times=times_arr, close=close, high=high, low=low,
                        days=days, end_ms=end_ms)
    return times_arr, close, high, low, end_ms


def rolling_corr_beta(x, y, w):
    """corr/beta لنافذة w تنتهي عند كل مؤشر (شاملة). x,y عوائد متوازية."""
    n = len(x)
    cx = np.concatenate([[0], np.cumsum(x)]); cy = np.concatenate([[0], np.cumsum(y)])
    cxx = np.concatenate([[0], np.cumsum(x * x)]); cyy = np.concatenate([[0], np.cumsum(y * y)])
    cxy = np.concatenate([[0], np.cumsum(x * y)])
    idx = np.arange(n)
    lo = np.maximum(0, idx - w + 1)
    cnt = (idx - lo + 1).astype(float)
    sx = cx[idx + 1] - cx[lo]; sy = cy[idx + 1] - cy[lo]
    sxx = cxx[idx + 1] - cxx[lo]; syy = cyy[idx + 1] - cyy[lo]
    sxy = cxy[idx + 1] - cxy[lo]
    cov = sxy - sx * sy / cnt
    vx = sxx - sx * sx / cnt
    vy = syy - sy * sy / cnt
    with np.errstate(divide="ignore", invalid="ignore"):
        corr = np.where((vx > 0) & (vy > 0), cov / np.sqrt(vx * vy), 0.0)
        beta = np.where(vx > 0, cov / vx, 0.0)
    corr[cnt < 20] = 0.0; beta[cnt < 20] = 0.0
    return np.clip(corr, -1, 1), beta


def rolling_std(x, w):
    n = len(x)
    cx = np.concatenate([[0], np.cumsum(x)]); cxx = np.concatenate([[0], np.cumsum(x * x)])
    idx = np.arange(n); lo = np.maximum(0, idx - w + 1); cnt = (idx - lo + 1).astype(float)
    sx = cx[idx + 1] - cx[lo]; sxx = cxx[idx + 1] - cxx[lo]
    var = (sxx - sx * sx / cnt) / np.maximum(cnt - 1, 1)
    return np.sqrt(np.maximum(var, 0))


def leadlag_signals(close):
    """إشارات Lead-Lag كما في Engine.analyze: نافذة 180 شمعة، تأخر 0..3."""
    T, S = close.shape
    rets = np.zeros_like(close)
    rets[1:] = np.log(close[1:] / close[:-1])
    impulse = rets[:, 0] * 10000.0
    sig = {}
    for s in range(1, S):
        best_corr = np.full(T, -2.0); best_beta = np.zeros(T); best_lag = np.zeros(T, dtype=int)
        for lag in range(4):
            x = np.zeros(T); x[lag:] = rets[:T - lag, 0] if lag else rets[:, 0]
            if lag == 0:
                x = rets[:, 0].copy()
            corr, beta = rolling_corr_beta(x, rets[:, s], 179)
            better = corr > best_corr
            best_corr = np.where(better, corr, best_corr)
            best_beta = np.where(better, beta, best_beta)
            best_lag = np.where(better, lag, best_lag)
        moved = rets[:, s] * 10000.0
        expected = best_beta * impulse
        edge = np.sign(impulse) * (expected - moved) - COST_BP
        edge = np.where(impulse == 0, -COST_BP, edge)
        vol = rolling_std(rets[:, s], 60) * 10000.0
        # احتمال عادل 5 (نفس صيغة التطبيق تقريبًا)
        lc = np.log(close[:, s])
        mom = np.zeros(T)
        mom[15:] = 0.6 * (lc[15:] - lc[10:-5]) / 5 + 0.4 * (lc[15:] - lc[:-15]) / 15
        sigma = np.maximum(rolling_std(rets[:, s], 60), 0.0001)
        z = (mom * 5 * 0.5) / (sigma * math.sqrt(5))
        fair5 = 1 / (1 + np.exp(-1.2 * z))
        sig[s] = dict(corr=best_corr, beta=best_beta, lag=best_lag, edge=edge,
                      moved=moved, vol=vol, fair5=np.clip(fair5, 0.05, 0.95))
    return impulse, sig


def simulate(close, start, end, entry_fn, expiry_bars, max_pos=3):
    """محاكاة عامة: entry_fn(i, open_syms) -> (sym, dir, stop_pct, take_mult) أو None.
    الدخول عند إغلاق i+1، الخروج بوقف/هدف/زمني على إغلاقات لاحقة."""
    equity = 1000.0; peak = equity; maxdd = 0.0
    pnls = []; open_pos = []
    for i in range(start, end - 1):
        still = []
        for p in open_pos:
            if i <= p["entry_i"]:
                still.append(p); continue
            price = close[i, p["sym"]]
            hit_stop = price <= p["stop"] if p["dir"] > 0 else price >= p["stop"]
            hit_take = price >= p["take"] if p["dir"] > 0 else price <= p["take"]
            if hit_stop or hit_take or i >= p["expiry_i"]:
                exit_exec = price * (1 - p["dir"] * SLIP)
                gross = p["dir"] * (exit_exec - p["entry"]) * p["qty"]
                exit_fee = exit_exec * p["qty"] * FEE
                equity += gross - exit_fee
                pnls.append(gross - p["entry_fee"] - exit_fee)
            else:
                still.append(p)
        open_pos = still
        unreal = sum(p["dir"] * (close[i, p["sym"]] - p["entry"]) * p["qty"] for p in open_pos)
        mark = equity + unreal
        peak = max(peak, mark)
        if peak > 0:
            maxdd = max(maxdd, (peak - mark) / peak * 100)
        if len(open_pos) >= max_pos:
            continue
        cand = entry_fn(i, {p["sym"] for p in open_pos}, equity)
        if cand is None:
            continue
        sym, direction, stop_pct, take_mult = cand
        if sym in {p["sym"] for p in open_pos}:
            continue
        notional = min(equity * 0.005 / stop_pct, equity * 0.25)
        if notional < 10:
            continue
        entry_raw = close[i + 1, sym]
        entry_exec = entry_raw * (1 + direction * SLIP)
        entry_fee = notional * FEE
        equity -= entry_fee
        open_pos.append(dict(sym=sym, dir=direction, entry=entry_exec,
                             qty=notional / entry_exec, entry_fee=entry_fee,
                             entry_i=i + 1, expiry_i=i + 1 + expiry_bars,
                             stop=entry_exec * (1 - direction * stop_pct),
                             take=entry_exec * (1 + direction * stop_pct * take_mult)))
    for p in open_pos:
        price = close[end - 1, p["sym"]]
        exit_exec = price * (1 - p["dir"] * SLIP)
        gross = p["dir"] * (exit_exec - p["entry"]) * p["qty"]
        exit_fee = exit_exec * p["qty"] * FEE
        equity += gross - exit_fee
        pnls.append(gross - p["entry_fee"] - exit_fee)
    wins = sum(1 for x in pnls if x > 0)
    return dict(trades=len(pnls), wins=wins,
                win_rate=round(wins * 100 / len(pnls), 1) if pnls else 0.0,
                net=round(sum(pnls), 2), final=round(equity, 2),
                expectancy=round(sum(pnls) / len(pnls), 3) if pnls else 0.0,
                maxdd_pct=round(maxdd, 2))


def leadlag_entry(impulse, sig, imp_thr, corr_thr, edge_thr, fair_gate=True):
    order_cache = {}
    def fn(i, open_syms, equity):
        imp = impulse[i]
        if abs(imp) < imp_thr or imp == 0:
            return None
        direction = 1 if imp > 0 else -1
        cands = sorted(sig.keys(), key=lambda s: -sig[s]["edge"][i])
        for s in cands:
            g = sig[s]
            if s in open_syms:
                continue
            if g["corr"][i] < corr_thr or g["edge"][i] < edge_thr or g["vol"][i] > 80:
                continue
            if fair_gate:
                if direction > 0 and g["fair5"][i] < 0.51:
                    continue
                if direction < 0 and g["fair5"][i] > 0.49:
                    continue
            stop_pct = min(max(2.0 * g["vol"][i] / 10000.0, 0.002), 0.01)
            return s, direction, stop_pct, 1.5
        return None
    return fn


def aggregate(close, high, low, factor):
    T = (len(close) // factor) * factor
    c = close[:T].reshape(-1, factor, close.shape[1])[:, -1, :]
    h = high[:T].reshape(-1, factor, close.shape[1]).max(axis=1)
    l = low[:T].reshape(-1, factor, close.shape[1]).min(axis=1)
    return c, h, l


def ema(x, span):
    a = 2 / (span + 1)
    out = np.empty_like(x); out[0] = x[0]
    for i in range(1, len(x)):
        out[i] = a * x[i] + (1 - a) * out[i - 1]
    return out


def atr(high, low, close, w=14):
    prev = np.roll(close, 1); prev[0] = close[0]
    tr = np.maximum(high - low, np.maximum(np.abs(high - prev), np.abs(low - prev)))
    out = np.zeros_like(close)
    cs = np.concatenate([[0], np.cumsum(tr)])
    idx = np.arange(len(close)); lo = np.maximum(0, idx - w + 1)
    out = (cs[idx + 1] - cs[lo]) / (idx - lo + 1)
    return out


def trend_signals(close, high, low, roc_bars, roc_thr_pct, donchian=0):
    """محرك اتجاه: EMA20/50 + زخم ROC، أو كسر دونشيان. يعيد دالة دخول."""
    T, S = close.shape
    ema20 = np.column_stack([ema(close[:, s], 20) for s in range(S)])
    ema50 = np.column_stack([ema(close[:, s], 50) for s in range(S)])
    atrs = np.column_stack([atr(high[:, s], low[:, s], close[:, s]) for s in range(S)])
    roc = np.zeros_like(close)
    roc[roc_bars:] = (close[roc_bars:] / close[:-roc_bars] - 1) * 100
    hi_prev = np.full_like(close, np.nan); lo_prev = np.full_like(close, np.nan)
    if donchian:
        for s in range(S):
            for i in range(donchian, T):
                hi_prev[i, s] = high[i - donchian:i, s].max()
                lo_prev[i, s] = low[i - donchian:i, s].min()
    def fn(i, open_syms, equity):
        if i < 60:
            return None
        best = None
        for s in range(S):
            if s in open_syms:
                continue
            direction = 0
            if donchian:
                if close[i, s] > hi_prev[i, s] and ema20[i, s] > ema50[i, s]:
                    direction = 1
                elif close[i, s] < lo_prev[i, s] and ema20[i, s] < ema50[i, s]:
                    direction = -1
            else:
                if ema20[i, s] > ema50[i, s] and roc[i, s] >= roc_thr_pct:
                    direction = 1
                elif ema20[i, s] < ema50[i, s] and roc[i, s] <= -roc_thr_pct:
                    direction = -1
            if direction == 0:
                continue
            stop_pct = min(max(1.5 * atrs[i, s] / close[i, s], 0.003), 0.03)
            score = abs(roc[i, s])
            if best is None or score > best[0]:
                best = (score, s, direction, stop_pct, 2.0)
        if best is None:
            return None
        return best[1], best[2], best[3], best[4]
    return fn


def main():
    days = int(sys.argv[1]) if len(sys.argv) > 1 else 28
    times, close, high, low, end_ms = fetch(days)
    T = len(close)
    mid = T // 2
    results = {"days": days, "candles": int(T),
               "from": time.strftime("%Y-%m-%d %H:%M UTC", time.gmtime(times[0] / 1000)),
               "to": time.strftime("%Y-%m-%d %H:%M UTC", time.gmtime(times[-1] / 1000)),
               "symbols": SYMBOLS}
    print(json.dumps({k: results[k] for k in ("days", "candles", "from", "to")}))

    impulse, sig = leadlag_signals(close)
    # توزيع النبضة والحافة: لماذا صفر؟
    results["impulse_abs_ge_4bp_pct"] = round(float((np.abs(impulse[200:]) >= 4).mean() * 100), 2)
    edges = np.concatenate([sig[s]["edge"][200:] for s in sig])
    results["edge_bp_percentiles"] = {str(p): round(float(np.percentile(edges, p)), 1)
                                      for p in (50, 90, 99, 99.9, 100)}
    results["edge_ge_5bp_pct_of_alt_minutes"] = round(float((edges >= 5).mean() * 100), 3)
    corrs = np.concatenate([sig[s]["corr"][200:] for s in sig])
    results["corr_ge_060_pct"] = round(float((corrs >= 0.60).mean() * 100), 2)

    def run_ll(imp_t, corr_t, edge_t, fair=True):
        fn = leadlag_entry(impulse, sig, imp_t, corr_t, edge_t, fair)
        return (simulate(close, 200, mid, fn, 15),
                simulate(close, mid, T, fn, 15),
                simulate(close, 200, T, fn, 15))

    results["leadlag_current_4_060_5"] = run_ll(4, 0.60, 5)
    print("current", results["leadlag_current_4_060_5"], flush=True)

    grid = []
    for imp_t in (2, 4, 6, 8, 12):
        for corr_t in (0.40, 0.50, 0.60, 0.70):
            for edge_t in (-10, -5, 0, 5):
                tr, te, _ = run_ll(imp_t, corr_t, edge_t)
                grid.append(dict(imp=imp_t, corr=corr_t, edge=edge_t, train=tr, test=te))
    grid_sorted = sorted(grid, key=lambda g: (g["train"]["expectancy"]
                                               if g["train"]["trades"] >= 30 else -999),
                         reverse=True)
    results["leadlag_grid_top_train"] = grid_sorted[:8]
    for g in grid_sorted[:8]:
        print("grid", g["imp"], g["corr"], g["edge"], g["train"], g["test"], flush=True)
    # متغيرات مفسّرة مسبقًا
    for name, params in [("ll_4_050_0", (4, 0.50, 0)), ("ll_8_060_0", (8, 0.60, 0)),
                         ("ll_12_060_m5", (12, 0.60, -5)), ("ll_2_040_m10", (2, 0.40, -10))]:
        results[name] = run_ll(*params)
        print(name, results[name], flush=True)

    # تجميع 5 دقائق
    c5, h5, l5 = aggregate(close, high, low, 5)
    imp5, sig5 = leadlag_signals(c5)
    mid5 = len(c5) // 2
    for name, params in [("ll5m_current_scaled", (9, 0.60, 5)), ("ll5m_9_050_0", (9, 0.50, 0))]:
        fn = leadlag_entry(imp5, sig5, *params)
        results[name] = (simulate(c5, 200, mid5, fn, 3),
                         simulate(c5, mid5, len(c5), fn, 3),
                         simulate(c5, 200, len(c5), fn, 3))
        print(name, results[name], flush=True)

    # محرك اتجاه أبطأ
    for factor, label, expiry in ((15, "15m", 96), (60, "60m", 48)):
        cf, hf, lf = aggregate(close, high, low, factor)
        midf = len(cf) // 2
        variants = [
            (f"trend{label}_roc16_05", trend_signals(cf, hf, lf, 16, 0.5)),
            (f"trend{label}_roc16_10", trend_signals(cf, hf, lf, 16, 1.0)),
            (f"trend{label}_roc4_03", trend_signals(cf, hf, lf, 4, 0.3)),
            (f"donchian{label}_20", trend_signals(cf, hf, lf, 16, 0.5, donchian=20)),
        ]
        for name, fn in variants:
            results[name] = (simulate(cf, 70, midf, fn, expiry),
                             simulate(cf, midf, len(cf), fn, expiry),
                             simulate(cf, 70, len(cf), fn, expiry))
            print(name, results[name], flush=True)

    with open(os.path.join(HERE, "calibration_results.json"), "w") as f:
        json.dump(results, f, ensure_ascii=False, indent=1, default=str)
    print("saved calibration_results.json")


if __name__ == "__main__":
    main()
