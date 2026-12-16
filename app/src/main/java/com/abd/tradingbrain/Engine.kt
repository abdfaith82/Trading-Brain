package com.abd.tradingbrain

import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sign
import kotlin.math.sqrt

// عقل التداول v1.0 — محركات تحليل وتداول ورقي فقط.
// لا مفاتيح منصات، لا تنفيذ حقيقي، لا أرباح مضمونة.

val SYMBOLS = listOf("BTC", "ETH", "SOL", "AVAX", "LINK", "DOGE", "SUI")

const val FEE_RATE = 0.0005 // رسوم 0.05% لكل جهة
const val SLIP_RATE = 0.0002 // انزلاق 0.02% لكل جهة
const val ROUND_TRIP_COST_BP = 14.0 // (5+2) × 2 نقطة أساس

data class Candle(
    val time: Long,
    val open: Double,
    val high: Double,
    val low: Double,
    val close: Double,
    val volume: Double
)

data class LeadLag(
    val symbol: String,
    val price: Double,
    val corr: Double,
    val beta: Double,
    val lagMin: Int,
    val impulseBp: Double,
    val movedBp: Double,
    val expectedBp: Double,
    val edgeBp: Double,
    val direction: Int,
    val volBp: Double,
    val fair5: Double,
    val fair15: Double
)

data class FairRow(
    val symbol: String,
    val price: Double,
    val p5: Double,
    val p15: Double
)

data class Position(
    val symbol: String,
    val direction: Int,
    val entryPrice: Double,
    val qty: Double,
    val notional: Double,
    val entryFee: Double,
    val entryTime: Long,
    val expiryTime: Long,
    val stopPrice: Double,
    val takePrice: Double,
    val reason: String
)

data class ClosedTrade(
    val symbol: String,
    val direction: Int,
    val entryPrice: Double,
    val exitPrice: Double,
    val notional: Double,
    val netPnl: Double,
    val entryTime: Long,
    val exitTime: Long,
    val exitReason: String
)

data class AuditEntry(
    val time: Long,
    val agent: String,
    val text: String
)

data class BacktestResult(
    val trades: Int,
    val wins: Int,
    val winRate: Double,
    val netPnl: Double,
    val finalEquity: Double,
    val expectancy: Double,
    val maxDrawdownPct: Double,
    val candlesUsed: Int,
    val note: String
)

internal data class SimPosition(
    val symbol: String,
    val direction: Int,
    val entryPrice: Double,
    val qty: Double,
    val notional: Double,
    val entryFee: Double,
    val entryIndex: Int,
    val expiryIndex: Int,
    val stopPrice: Double,
    val takePrice: Double
)

object MarketData {
    // مصدر عام بلا مفتاح اختُبر حيًا قبل البناء: Binance Vision أساسي،
    // وCoinbase Exchange احتياطي (api.binance.com أعاد 451 عند الاختبار).
    fun fetchCandles(symbol: String, limit: Int = 180): List<Candle> {
        try {
            return fetchBinanceVision(symbol, limit)
        } catch (primary: Exception) {
            try {
                return fetchCoinbase(symbol, limit)
            } catch (fallback: Exception) {
                throw IllegalStateException(
                    "فشل المصدران: Binance Vision (${primary.message}) وCoinbase (${fallback.message})"
                )
            }
        }
    }

    private fun fetchCoinbase(symbol: String, limit: Int): List<Candle> {
        // صيغة Coinbase: [timeSec, low, high, open, close, volume] تنازليًا.
        val url = URL("https://api.exchange.coinbase.com/products/$symbol-USD/candles?granularity=60")
        val conn = url.openConnection() as HttpURLConnection
        conn.connectTimeout = 8000
        conn.readTimeout = 8000
        conn.requestMethod = "GET"
        conn.setRequestProperty("User-Agent", "TradingBrain/1.0 (paper trading, educational)")
        conn.setRequestProperty("Accept", "application/json")
        try {
            val code = conn.responseCode
            if (code != 200) throw IllegalStateException("HTTP $code من Coinbase")
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val arr = JSONArray(body)
            val out = ArrayList<Candle>()
            for (i in 0 until arr.length()) {
                val row = arr.getJSONArray(i)
                out.add(
                    Candle(
                        time = row.getLong(0) * 1000L,
                        open = row.getDouble(3),
                        high = row.getDouble(2),
                        low = row.getDouble(1),
                        close = row.getDouble(4),
                        volume = row.getDouble(5)
                    )
                )
            }
            val sorted = out.sortedBy { it.time }.takeLast(limit)
            if (sorted.size < 30) throw IllegalStateException("شموع Coinbase غير كافية لـ $symbol")
            return sorted
        } finally {
            conn.disconnect()
        }
    }

    private fun fetchBinanceVision(symbol: String, limit: Int): List<Candle> {
        val host = "data-api.binance.vision"
        val url = URL("https://$host/api/v3/klines?symbol=${symbol}USDT&interval=1m&limit=$limit")
        val conn = url.openConnection() as HttpURLConnection
        conn.connectTimeout = 8000
        conn.readTimeout = 8000
        conn.requestMethod = "GET"
        conn.setRequestProperty("User-Agent", "TradingBrain/1.0 (paper trading, educational)")
        conn.setRequestProperty("Accept", "application/json")
        try {
            val code = conn.responseCode
            if (code != 200) throw IllegalStateException("HTTP $code من $host")
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val arr = JSONArray(body)
            val out = ArrayList<Candle>(arr.length())
            for (i in 0 until arr.length()) {
                val row = arr.getJSONArray(i)
                out.add(
                    Candle(
                        time = row.getLong(0),
                        open = row.getString(1).toDouble(),
                        high = row.getString(2).toDouble(),
                        low = row.getString(3).toDouble(),
                        close = row.getString(4).toDouble(),
                        volume = row.getString(5).toDouble()
                    )
                )
            }
            if (out.size < 30) throw IllegalStateException("شموع غير كافية لـ $symbol")
            return out
        } finally {
            conn.disconnect()
        }
    }
}

object Engine {

    fun returns(candles: List<Candle>): List<Pair<Long, Double>> {
        val out = ArrayList<Pair<Long, Double>>()
        for (i in 1 until candles.size) {
            val prev = candles[i - 1].close
            val cur = candles[i].close
            if (prev > 0.0 && cur > 0.0) out.add(candles[i].time to ln(cur / prev))
        }
        return out
    }

    fun stdev(values: List<Double>): Double {
        if (values.size < 2) return 0.0
        val mean = values.average()
        var sum = 0.0
        for (v in values) sum += (v - mean) * (v - mean)
        return sqrt(sum / (values.size - 1))
    }

    // نموذج لوجستي تقديري: زخم آخر 5/15 دقيقة مخفّضًا، مقسومًا على
    // التقلب المتوقع للأفق. ليس سعر سوق Polymarket ولا وعدًا بأي نتيجة.
    fun fairProbability(candles: List<Candle>, horizonMin: Int): Double {
        if (candles.size < 20) return 0.5
        val closes = candles.map { it.close }
        val last = closes.last()
        val back5 = closes[max(0, closes.size - 1 - 5)]
        val back15 = closes[max(0, closes.size - 1 - 15)]
        if (last <= 0.0 || back5 <= 0.0 || back15 <= 0.0) return 0.5
        val momPerMin = 0.6 * (ln(last / back5) / 5.0) + 0.4 * (ln(last / back15) / 15.0)
        val rets = returns(candles).takeLast(60).map { it.second }
        val sigma = max(stdev(rets), 0.0001)
        val expectedMove = momPerMin * horizonMin * 0.5
        val volHorizon = sigma * sqrt(horizonMin.toDouble())
        val z = expectedMove / volHorizon
        val p = 1.0 / (1.0 + exp(-1.2 * z))
        return p.coerceIn(0.05, 0.95)
    }

    fun fairRows(candles: Map<String, List<Candle>>): List<FairRow> {
        return SYMBOLS.mapNotNull { sym ->
            val list = candles[sym] ?: return@mapNotNull null
            if (list.isEmpty()) return@mapNotNull null
            FairRow(
                symbol = sym,
                price = list.last().close,
                p5 = fairProbability(list, 5),
                p15 = fairProbability(list, 15)
            )
        }
    }

    private fun corrBeta(xs: List<Double>, ys: List<Double>): Pair<Double, Double> {
        val n = min(xs.size, ys.size)
        if (n < 20) return 0.0 to 0.0
        val mx = xs.take(n).average()
        val my = ys.take(n).average()
        var cov = 0.0
        var varX = 0.0
        var varY = 0.0
        for (i in 0 until n) {
            val dx = xs[i] - mx
            val dy = ys[i] - my
            cov += dx * dy
            varX += dx * dx
            varY += dy * dy
        }
        if (varX <= 0.0 || varY <= 0.0) return 0.0 to 0.0
        val corr = cov / sqrt(varX * varY)
        val beta = cov / varX
        return corr.coerceIn(-1.0, 1.0) to beta
    }

    // Lead-Lag بشموع دقيقة: التأخر k* بالدقائق (0..3) لأن البيانات
    // العامة المتاحة دقيقة، بخلاف فيديو الثواني. الحافة بعد التكاليف.
    fun analyze(candles: Map<String, List<Candle>>): List<LeadLag> {
        val btc = candles["BTC"] ?: return emptyList()
        if (btc.size < 40) return emptyList()
        val btcRets = returns(btc)
        val impulseBp = (btcRets.lastOrNull()?.second ?: 0.0) * 10000.0
        val out = ArrayList<LeadLag>()
        for (sym in SYMBOLS) {
            if (sym == "BTC") continue
            val list = candles[sym] ?: continue
            if (list.size < 40) continue
            val altRets = returns(list)
            val altByTime = altRets.toMap()
            var bestCorr = -2.0
            var bestBeta = 0.0
            var bestLag = 0
            for (lag in 0..3) {
                val xs = ArrayList<Double>()
                val ys = ArrayList<Double>()
                for ((time, btcRet) in btcRets) {
                    val altRet = altByTime[time + lag * 60000L]
                    if (altRet != null) {
                        xs.add(btcRet)
                        ys.add(altRet)
                    }
                }
                val (corr, beta) = corrBeta(xs, ys)
                if (corr > bestCorr) {
                    bestCorr = corr
                    bestBeta = beta
                    bestLag = lag
                }
            }
            if (bestCorr < -1.0) bestCorr = 0.0
            val movedBp = (altRets.lastOrNull()?.second ?: 0.0) * 10000.0
            val expectedBp = bestBeta * impulseBp
            val direction = when {
                impulseBp > 0.0 -> 1
                impulseBp < 0.0 -> -1
                else -> 0
            }
            val edgeBp = if (direction == 0) {
                -ROUND_TRIP_COST_BP
            } else {
                sign(impulseBp) * (expectedBp - movedBp) - ROUND_TRIP_COST_BP
            }
            val volBp = stdev(altRets.takeLast(60).map { it.second }) * 10000.0
            out.add(
                LeadLag(
                    symbol = sym,
                    price = list.last().close,
                    corr = bestCorr,
                    beta = bestBeta,
                    lagMin = bestLag,
                    impulseBp = impulseBp,
                    movedBp = movedBp,
                    expectedBp = expectedBp,
                    edgeBp = edgeBp,
                    direction = direction,
                    volBp = volBp,
                    fair5 = fairProbability(list, 5),
                    fair15 = fairProbability(list, 15)
                )
            )
        }
        return out.sortedByDescending { it.edgeBp }
    }

    fun stopPctFor(volBp: Double): Double {
        return (2.0 * volBp / 10000.0).coerceIn(0.002, 0.01)
    }

    fun notionalFor(equity: Double, riskPct: Double, stopPct: Double): Double {
        if (equity <= 0.0 || stopPct <= 0.0) return 0.0
        val byRisk = equity * (riskPct / 100.0) / stopPct
        return min(byRisk, equity * 0.25) // بلا رافعة: سقف 25% للمركز
    }

    // اختبار رجعي بنفس القواعد والتكاليف. الإشارة عند إغلاق شمعة i
    // والدخول عند إغلاق i+1 لتقليل انحياز النظر للأمام، والخروج
    // بوقف/هدف/وقف زمني 15 دقيقة على إغلاقات الشموع التالية.
    fun backtest(
        candles: Map<String, List<Candle>>,
        corrThreshold: Double,
        edgeThresholdBp: Double,
        riskPct: Double
    ): BacktestResult {
        val sizes = SYMBOLS.mapNotNull { candles[it]?.size }
        val n = sizes.minOrNull() ?: 0
        if (n < 90) {
            return BacktestResult(
                trades = 0, wins = 0, winRate = 0.0, netPnl = 0.0,
                finalEquity = 1000.0, expectancy = 0.0, maxDrawdownPct = 0.0,
                candlesUsed = n, note = "بيانات غير كافية للاختبار الرجعي (يلزم 90 شمعة على الأقل)."
            )
        }
        var equity = 1000.0
        var peak = equity
        var maxDd = 0.0
        val pnls = ArrayList<Double>()
        val open = ArrayList<SimPosition>()

        fun closeSim(pos: SimPosition, rawPrice: Double) {
            val exitExec = rawPrice * (1.0 - pos.direction * SLIP_RATE)
            val gross = pos.direction * (exitExec - pos.entryPrice) * pos.qty
            val exitFee = exitExec * pos.qty * FEE_RATE
            val net = gross - pos.entryFee - exitFee
            equity += gross - exitFee
            pnls.add(net)
        }

        for (i in 70 until n - 1) {
            // إغلاق المراكز المستحقة عند إغلاق الشمعة i
            val iterator = open.iterator()
            while (iterator.hasNext()) {
                val pos = iterator.next()
                if (i <= pos.entryIndex) continue
                val price = candles[pos.symbol]?.getOrNull(i)?.close ?: continue
                val hitStop = (pos.direction > 0 && price <= pos.stopPrice) ||
                    (pos.direction < 0 && price >= pos.stopPrice)
                val hitTake = (pos.direction > 0 && price >= pos.takePrice) ||
                    (pos.direction < 0 && price <= pos.takePrice)
                if (hitStop || hitTake || i >= pos.expiryIndex) {
                    closeSim(pos, price)
                    iterator.remove()
                }
            }
            if (equity > peak) peak = equity
            if (peak > 0.0) maxDd = max(maxDd, (peak - equity) / peak * 100.0)

            if (open.size >= 3) continue
            val sliced = HashMap<String, List<Candle>>()
            for (sym in SYMBOLS) {
                val list = candles[sym] ?: continue
                sliced[sym] = list.take(i + 1)
            }
            val signals = analyze(sliced)
            val candidate = signals.firstOrNull { sig ->
                sig.direction != 0 &&
                    abs(sig.impulseBp) >= 4.0 &&
                    sig.corr >= corrThreshold &&
                    sig.edgeBp >= edgeThresholdBp &&
                    sig.volBp <= 80.0 &&
                    open.none { it.symbol == sig.symbol } &&
                    ((sig.direction > 0 && sig.fair5 >= 0.51) ||
                        (sig.direction < 0 && sig.fair5 <= 0.49))
            } ?: continue
            val entryRaw = candles[candidate.symbol]?.getOrNull(i + 1)?.close ?: continue
            val stopPct = stopPctFor(candidate.volBp)
            val notional = notionalFor(equity, riskPct, stopPct)
            if (notional < 10.0) continue
            val entryExec = entryRaw * (1.0 + candidate.direction * SLIP_RATE)
            val entryFee = notional * FEE_RATE
            equity -= entryFee
            open.add(
                SimPosition(
                    symbol = candidate.symbol,
                    direction = candidate.direction,
                    entryPrice = entryExec,
                    qty = notional / entryExec,
                    notional = notional,
                    entryFee = entryFee,
                    entryIndex = i + 1,
                    expiryIndex = i + 16,
                    stopPrice = entryExec * (1.0 - candidate.direction * stopPct),
                    takePrice = entryExec * (1.0 + candidate.direction * stopPct * 1.5)
                )
            )
        }
        for (pos in open) {
            val price = candles[pos.symbol]?.lastOrNull()?.close ?: pos.entryPrice
            closeSim(pos, price)
        }
        if (equity > peak) peak = equity
        if (peak > 0.0) maxDd = max(maxDd, (peak - equity) / peak * 100.0)
        val wins = pnls.count { it > 0.0 }
        return BacktestResult(
            trades = pnls.size,
            wins = wins,
            winRate = if (pnls.isEmpty()) 0.0 else wins * 100.0 / pnls.size,
            netPnl = pnls.sum(),
            finalEquity = equity,
            expectancy = if (pnls.isEmpty()) 0.0 else pnls.average(),
            maxDrawdownPct = maxDd,
            candlesUsed = n,
            note = "على آخر $n شمعة دقيقة محمّلة، بنفس العتبات والتكاليف الحالية. " +
                "نتيجة تاريخية قصيرة لا تثبت ربحية مستقبلية."
        )
    }
}
