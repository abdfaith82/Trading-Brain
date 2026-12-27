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

// واقعية تنفيذ v2.3 (محاكاة أقرب للسوق، ليست منصة حقيقية):
const val TAKER_FEE_RATE = 0.001 // رسم آخذ سيولة واقعي 0.10% لكل جهة
const val BORROW_DAILY_RATE = 0.0003 // اقتراض بيع مكشوف 0.03% يوميًا من الحجم
const val MIN_NOTIONAL = 10.0 // حد أدنى لقيمة الأمر بالدولار
const val SEGMENT_V23 = "v2.3 واقعي"
const val SEGMENT_V28 = "v2.8 ظل الاتجاه + زخم أسبوعي"

data class Tick(
    val symbol: String,
    val bid: Double,
    val ask: Double,
    val bidQty: Double,
    val askQty: Double,
    val timeMs: Long,
    val source: String
) {
    val mid: Double get() = (bid + ask) / 2.0
    val spreadBp: Double get() = if (mid > 0.0) (ask - bid) / mid * 10000.0 else 0.0
}

data class DepthLevel(val price: Double, val qty: Double)

data class OrderRecord(
    val id: Long,
    val symbol: String,
    val side: String,
    val status: String, // مُرسل/مُنفذ/جزئي/مرفوض/منتهٍ
    val requestedNotional: Double,
    val filledNotional: Double,
    val refPrice: Double,
    val execPrice: Double,
    val spreadBp: Double,
    val slipBp: Double,
    val fee: Double,
    val sentMs: Long,
    val filledMs: Long,
    val note: String
)

// بطاقة نتيجة وكيل/منافس v2.9 من صفقاته المغلقة الفعلية.
data class AgentResult(
    val name: String,
    val trades: Int,
    val wins: Int,
    val losses: Int,
    val closedPnl: Double,
    val best: Double,
    val worst: Double,
    val fees: Double,
    val winLowPct: Double,
    val winHighPct: Double
)

data class LiveEvent(
    val timeMs: Long,
    val agent: String,
    val text: String,
    val kind: String // scan/reject/order/fill/close/breaker/info
)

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
    val engine: String = "Lead-Lag",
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
    val reason: String,
    val segment: String = "قبل v2.3",
    val refPrice: Double = 0.0,
    val bid: Double = 0.0,
    val ask: Double = 0.0,
    val spreadBp: Double = 0.0,
    val slipBp: Double = 0.0,
    val marginReserved: Double = 0.0,
    val borrowAccrued: Double = 0.0,
    val lastBorrowMs: Long = 0L
)

data class ClosedTrade(
    val engine: String = "Lead-Lag",
    val symbol: String,
    val direction: Int,
    val entryPrice: Double,
    val exitPrice: Double,
    val notional: Double,
    val netPnl: Double,
    val entryTime: Long,
    val exitTime: Long,
    val exitReason: String,
    val segment: String = "قبل v2.3",
    val entrySpreadBp: Double = 0.0,
    val entrySlipBp: Double = 0.0,
    val exitSpreadBp: Double = 0.0,
    val exitSlipBp: Double = 0.0,
    val feesTotal: Double = 0.0,
    val borrowTotal: Double = 0.0
)

data class AuditEntry(
    val time: Long,
    val agent: String,
    val text: String
)

data class TrendSignal(
    val symbol: String,
    val price: Double,
    val direction: Int,
    val rocPct: Double,
    val emaFast: Double,
    val emaSlow: Double,
    val atrPct: Double,
    val stopPct: Double,
    val candleTime: Long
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
        return fetchCandlesInterval(symbol, "1m", limit)
    }

    // شموع مغلقة فقط: آخر شمعة في رد المنصة هي الشمعة الجارية غير المكتملة،
    // وتقييم الإشارة عليها كان عيب v1.1 الجذري (نبضة جزئية تُقيَّم مرة واحدة
    // عند بدء الدقيقة ثم لا يُعاد تقييمها عند إغلاقها).
    private fun closedOnly(candles: List<Candle>, intervalMs: Long): List<Candle> {
        val now = System.currentTimeMillis()
        val closed = candles.filter { it.time + intervalMs <= now }
        return if (closed.size >= 30) closed else candles.dropLast(1)
    }

    fun fetchCandlesInterval(symbol: String, interval: String, limit: Int): List<Candle> {
        val intervalMs = when (interval) {
            "15m" -> 15 * 60_000L
            "1d" -> 86_400_000L
            else -> 60_000L
        }
        try {
            return closedOnly(fetchBinanceVision(symbol, limit, interval), intervalMs)
        } catch (primary: Exception) {
            try {
                return closedOnly(fetchCoinbase(symbol, limit, interval), intervalMs)
            } catch (fallback: Exception) {
                throw IllegalStateException(
                    "فشل المصدران: Binance Vision (${primary.message}) وCoinbase (${fallback.message})"
                )
            }
        }
    }

    // تاريخ أطول للاختبار الرجعي بترقيم صفحات Binance Vision (1000/طلب).
    fun fetchHistory(symbol: String, days: Int = 3): List<Candle> {
        val endMs = System.currentTimeMillis()
        var cur = endMs - days * 86_400_000L
        val out = ArrayList<Candle>()
        while (cur < endMs) {
            val url = URL(
                "https://data-api.binance.vision/api/v3/klines?symbol=${symbol}USDT" +
                    "&interval=1m&startTime=$cur&endTime=$endMs&limit=1000"
            )
            val conn = url.openConnection() as HttpURLConnection
            conn.connectTimeout = 10000
            conn.readTimeout = 10000
            conn.requestMethod = "GET"
            conn.setRequestProperty("User-Agent", "TradingBrain/2.0 (paper trading, educational)")
            conn.setRequestProperty("Accept", "application/json")
            try {
                val code = conn.responseCode
                if (code != 200) throw IllegalStateException("HTTP $code من Binance Vision")
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                val arr = JSONArray(body)
                if (arr.length() == 0) break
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
                cur = out.last().time + 60_000L
                if (arr.length() < 1000) break
                Thread.sleep(200L) // تجنب حد وزن Binance (HTTP 418)
            } finally {
                conn.disconnect()
            }
        }
        val closed = closedOnly(out.distinctBy { it.time }.sortedBy { it.time }, 60_000L)
        if (closed.size < 90) throw IllegalStateException("تاريخ غير كافٍ لـ $symbol")
        return closed
    }

    // شموع يومية طويلة للاختبار الرجعي البحثي: طلب واحد بحد 1000 شمعة
    // (~2.7 سنة) من Binance Vision، واحتياطي Coinbase (حدّه اليومي أقصر).
    // المدى الفعلي المحمّل يُعرض في الواجهة كما هو، بلا ادعاء سنوات أكثر.
    fun fetchDailyHistory(symbol: String): List<Candle> {
        return fetchCandlesInterval(symbol, "1d", 1000)
    }

    private fun fetchCoinbase(symbol: String, limit: Int, interval: String = "1m"): List<Candle> {
        // صيغة Coinbase: [timeSec, low, high, open, close, volume] تنازليًا.
        val granularity = when (interval) {
            "15m" -> 900
            "1d" -> 86400
            else -> 60
        }
        val url = URL("https://api.exchange.coinbase.com/products/$symbol-USD/candles?granularity=$granularity")
        val conn = url.openConnection() as HttpURLConnection
        conn.connectTimeout = 8000
        conn.readTimeout = 8000
        conn.requestMethod = "GET"
        conn.setRequestProperty("User-Agent", "TradingBrain/2.0 (paper trading, educational)")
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

    private fun fetchBinanceVision(symbol: String, limit: Int, interval: String = "1m"): List<Candle> {
        val host = "data-api.binance.vision"
        val url = URL("https://$host/api/v3/klines?symbol=${symbol}USDT&interval=$interval&limit=$limit")
        val conn = url.openConnection() as HttpURLConnection
        conn.connectTimeout = 8000
        conn.readTimeout = 8000
        conn.requestMethod = "GET"
        conn.setRequestProperty("User-Agent", "TradingBrain/2.0 (paper trading, educational)")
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

    private fun getJson(urlText: String): String {
        val conn = URL(urlText).openConnection() as HttpURLConnection
        conn.connectTimeout = 6000
        conn.readTimeout = 6000
        conn.requestMethod = "GET"
        conn.setRequestProperty("User-Agent", "TradingBrain/2.3 (paper trading, educational)")
        conn.setRequestProperty("Accept", "application/json")
        try {
            val code = conn.responseCode
            if (code != 200) throw IllegalStateException("HTTP $code")
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    // bid/ask حي لكل العملات بطلب واحد من Binance Vision،
    // واحتياطي Coinbase ticker لكل عملة عند فشل الأساسي.
    fun fetchBookTickers(): Map<String, Tick> {
        val now = System.currentTimeMillis()
        try {
            val symbolsJson = SYMBOLS.joinToString(",", "%5B", "%5D") { "%22${it}USDT%22" }
            val body = getJson(
                "https://data-api.binance.vision/api/v3/ticker/bookTicker?symbols=$symbolsJson"
            )
            val arr = JSONArray(body)
            val out = HashMap<String, Tick>()
            for (i in 0 until arr.length()) {
                val row = arr.getJSONObject(i)
                val sym = row.getString("symbol").removeSuffix("USDT")
                out[sym] = Tick(
                    symbol = sym,
                    bid = row.getString("bidPrice").toDouble(),
                    ask = row.getString("askPrice").toDouble(),
                    bidQty = row.optString("bidQty", "0").toDoubleOrNull() ?: 0.0,
                    askQty = row.optString("askQty", "0").toDoubleOrNull() ?: 0.0,
                    timeMs = now,
                    source = "Binance Vision"
                )
            }
            if (out.isNotEmpty()) return out
            throw IllegalStateException("bookTicker فارغ")
        } catch (primary: Exception) {
            val out = HashMap<String, Tick>()
            for (sym in SYMBOLS) {
                try {
                    val body = getJson("https://api.exchange.coinbase.com/products/$sym-USD/ticker")
                    val obj = org.json.JSONObject(body)
                    out[sym] = Tick(
                        symbol = sym,
                        bid = obj.getString("bid").toDouble(),
                        ask = obj.getString("ask").toDouble(),
                        bidQty = 0.0,
                        askQty = 0.0,
                        timeMs = now,
                        source = "Coinbase"
                    )
                } catch (e: Exception) {
                    // عملة ناقصة: يبقى آخر tick محفوظًا عند المستدعي.
                }
            }
            if (out.isEmpty()) throw IllegalStateException(
                "فشل bookTicker من المصدرين (${primary.message})"
            )
            return out
        }
    }

    // دفتر أوامر مصغر للعملة المركزة (أفضل 8 مستويات).
    fun fetchDepth(symbol: String): Pair<List<DepthLevel>, List<DepthLevel>> {
        val body = getJson(
            "https://data-api.binance.vision/api/v3/depth?symbol=${symbol}USDT&limit=8"
        )
        val obj = org.json.JSONObject(body)
        fun levels(key: String): List<DepthLevel> {
            val arr = obj.optJSONArray(key) ?: return emptyList()
            val out = ArrayList<DepthLevel>()
            for (i in 0 until arr.length()) {
                val row = arr.getJSONArray(i)
                out.add(DepthLevel(row.getString(0).toDouble(), row.getString(1).toDouble()))
            }
            return out
        }
        return levels("bids") to levels("asks")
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
                sliced[sym] = list.subList(max(0, i - 199), i + 1)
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

    // ===== محرك الاتجاه/الزخم التجريبي (15 دقيقة) =====
    // أضيف في v1.2 بعد معايرة 28 يومًا أظهرت أن Lead-Lag بالدقيقة
    // لا يجتاز التكاليف عمليًا. إحصاءاته منفصلة وموسوم تجريبيًا.
    const val TREND_ROC_BARS = 8
    const val TREND_ROC_THR_PCT = 0.3
    const val TREND_EXPIRY_MIN = 24 * 60
    const val TREND_TAKE_MULT = 2.0

    fun aggregate(candles: List<Candle>, factor: Int): List<Candle> {
        val out = ArrayList<Candle>()
        var i = 0
        while (i + factor <= candles.size) {
            val chunk = candles.subList(i, i + factor)
            out.add(
                Candle(
                    time = chunk.first().time,
                    open = chunk.first().open,
                    high = chunk.maxOf { it.high },
                    low = chunk.minOf { it.low },
                    close = chunk.last().close,
                    volume = chunk.sumOf { it.volume }
                )
            )
            i += factor
        }
        return out
    }

    private fun emaSeries(values: List<Double>, span: Int): List<Double> {
        if (values.isEmpty()) return emptyList()
        val a = 2.0 / (span + 1)
        val out = ArrayList<Double>(values.size)
        var cur = values.first()
        out.add(cur)
        for (i in 1 until values.size) {
            cur = a * values[i] + (1 - a) * cur
            out.add(cur)
        }
        return out
    }

    private fun atrSeries(candles: List<Candle>, window: Int = 14): List<Double> {
        val out = ArrayList<Double>(candles.size)
        for (i in candles.indices) {
            val from = max(0, i - window + 1)
            var sum = 0.0
            var count = 0
            for (j in from..i) {
                val prevClose = if (j > 0) candles[j - 1].close else candles[j].close
                val tr = max(
                    candles[j].high - candles[j].low,
                    max(abs(candles[j].high - prevClose), abs(candles[j].low - prevClose))
                )
                sum += tr
                count++
            }
            out.add(if (count == 0) 0.0 else sum / count)
        }
        return out
    }

    fun analyzeTrend(candles15: Map<String, List<Candle>>): List<TrendSignal> {
        val out = ArrayList<TrendSignal>()
        for (sym in SYMBOLS) {
            val list = candles15[sym] ?: continue
            if (list.size < 70) continue
            val closes = list.map { it.close }
            val emaFast = emaSeries(closes, 20).last()
            val emaSlow = emaSeries(closes, 50).last()
            val atr = atrSeries(list).last()
            val price = closes.last()
            if (price <= 0.0) continue
            val rocPct = (price / closes[closes.size - 1 - TREND_ROC_BARS] - 1.0) * 100.0
            val direction = when {
                emaFast > emaSlow && rocPct >= TREND_ROC_THR_PCT -> 1
                emaFast < emaSlow && rocPct <= -TREND_ROC_THR_PCT -> -1
                else -> 0
            }
            val atrPct = atr / price * 100.0
            val stopPct = (1.5 * atr / price).coerceIn(0.003, 0.03)
            out.add(
                TrendSignal(
                    symbol = sym,
                    price = price,
                    direction = direction,
                    rocPct = rocPct,
                    emaFast = emaFast,
                    emaSlow = emaSlow,
                    atrPct = atrPct,
                    stopPct = stopPct,
                    candleTime = list.last().time
                )
            )
        }
        return out.sortedByDescending { abs(it.rocPct) }
    }

    fun backtestTrend(
        candles1m: Map<String, List<Candle>>,
        riskPct: Double
    ): BacktestResult {
        val aggregated = HashMap<String, List<Candle>>()
        for (sym in SYMBOLS) {
            val list = candles1m[sym] ?: continue
            aggregated[sym] = aggregate(list, 15)
        }
        val sizes = SYMBOLS.mapNotNull { aggregated[it]?.size }
        val n = sizes.minOrNull() ?: 0
        if (n < 90) {
            return BacktestResult(
                trades = 0, wins = 0, winRate = 0.0, netPnl = 0.0,
                finalEquity = 1000.0, expectancy = 0.0, maxDrawdownPct = 0.0,
                candlesUsed = n, note = "بيانات 15 دقيقة غير كافية للاختبار الرجعي."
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
            equity += gross - exitFee
            pnls.add(gross - pos.entryFee - exitFee)
        }

        for (i in 70 until n - 1) {
            val iterator = open.iterator()
            while (iterator.hasNext()) {
                val pos = iterator.next()
                if (i <= pos.entryIndex) continue
                val price = aggregated[pos.symbol]?.getOrNull(i)?.close ?: continue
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
                val list = aggregated[sym] ?: continue
                sliced[sym] = list.subList(max(0, i - 199), i + 1)
            }
            val candidate = analyzeTrend(sliced).firstOrNull { sig ->
                sig.direction != 0 && open.none { it.symbol == sig.symbol }
            } ?: continue
            val entryRaw = aggregated[candidate.symbol]?.getOrNull(i + 1)?.close ?: continue
            val notional = notionalFor(equity, riskPct, candidate.stopPct)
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
                    expiryIndex = i + 1 + TREND_EXPIRY_MIN / 15,
                    stopPrice = entryExec * (1.0 - candidate.direction * candidate.stopPct),
                    takePrice = entryExec *
                        (1.0 + candidate.direction * candidate.stopPct * TREND_TAKE_MULT)
                )
            )
        }
        for (pos in open) {
            val price = aggregated[pos.symbol]?.lastOrNull()?.close ?: pos.entryPrice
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
            note = "محرك اتجاه تجريبي على $n شمعة 15 دقيقة مجمعة من التاريخ المحمّل، " +
                "بنفس التكاليف. نتيجة تاريخية لا تثبت ربحية."
        )
    }
}
