package com.abd.tradingbrain

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt
import kotlin.random.Random

// عقل التداول v2.0 — مختبر تداول ورقي شفاف إحصائيًا.
// بطاقة ثقة، سجل تجارب، واختبار رجعي طويل Walk-forward.
// لا حافة تُدّعى ما دامت فترة الثقة تشمل الصفر.

data class ExperimentEntry(
    val time: Long,
    val kind: String,
    val detail: String
)

data class ConfidenceCard(
    val engine: String,
    val trades: Int,
    val winRatePct: Double,
    val winLowPct: Double,
    val winHighPct: Double,
    val expectancy: Double,
    val expLow: Double,
    val expHigh: Double,
    val verdict: String
)

object Stats {

    // فترة ثقة 95% لنسبة الفوز بطريقة Wilson (أصدق للعينات الصغيرة).
    fun wilsonInterval(wins: Int, n: Int): Pair<Double, Double> {
        if (n <= 0) return 0.0 to 100.0
        val z = 1.96
        val p = wins.toDouble() / n
        val denom = 1.0 + z * z / n
        val center = (p + z * z / (2.0 * n)) / denom
        val margin = z * sqrt(p * (1.0 - p) / n + z * z / (4.0 * n * n)) / denom
        return max(0.0, (center - margin) * 100.0) to min(100.0, (center + margin) * 100.0)
    }

    // فترة ثقة 95% للعائد المتوقع بإعادة معاينة Bootstrap حتمية البذرة،
    // حتى يعيد أي شخص الحساب فيحصل على الرقم نفسه.
    fun bootstrapMeanInterval(values: List<Double>, resamples: Int = 2000): Pair<Double, Double> {
        if (values.isEmpty()) return 0.0 to 0.0
        if (values.size == 1) return values[0] to values[0]
        val rng = Random(42)
        val means = DoubleArray(resamples)
        for (r in 0 until resamples) {
            var sum = 0.0
            repeat(values.size) { sum += values[rng.nextInt(values.size)] }
            means[r] = sum / values.size
        }
        means.sort()
        val low = means[(resamples * 0.025).toInt().coerceIn(0, resamples - 1)]
        val high = means[(resamples * 0.975).toInt().coerceIn(0, resamples - 1)]
        return low to high
    }

    fun confidenceCard(engine: String, trades: List<ClosedTrade>): ConfidenceCard {
        val pnls = trades.map { it.netPnl }
        val wins = pnls.count { it > 0.0 }
        val n = pnls.size
        val winRate = if (n == 0) 0.0 else wins * 100.0 / n
        val (winLow, winHigh) = wilsonInterval(wins, n)
        val expectancy = if (n == 0) 0.0 else pnls.average()
        val (expLow, expHigh) = bootstrapMeanInterval(pnls)
        val verdict = when {
            n < 30 ->
                "لا حافة مثبتة — العينة صغيرة ($n < 30 صفقة)؛ الرقم الحالي ضجيج لا دليل."
            expLow <= 0.0 ->
                "لا حافة مثبتة — فترة ثقة العائد المتوقع تشمل الصفر أو دونه."
            else ->
                "إشارة أولية موجبة خارج الصفر إحصائيًا، وتحتاج تأكيدًا خارج العينة " +
                    "وبتكاليف مضاعفة قبل أي ثقة. ليست وعدًا بربح."
        }
        return ConfidenceCard(
            engine = engine,
            trades = n,
            winRatePct = winRate,
            winLowPct = winLow,
            winHighPct = winHigh,
            expectancy = expectancy,
            expLow = expLow,
            expHigh = expHigh,
            verdict = verdict
        )
    }
}

// ===== اختبار رجعي طويل: اتجاه يومي Walk-forward =====
// هذا اختبار بحثي على شموع يومية لسنوات، وليس محرك 15 دقيقة الحي.
// الغرض قياس منهجية الاتجاه البطيء بصدق، لا ادعاء أداء المحرك الحي.

data class LongBacktestResult(
    val daysUsed: Int,
    val symbolsUsed: Int,
    val windows: Int,
    val trades: Int,
    val winRatePct: Double,
    val expectancy: Double,
    val expLow: Double,
    val expHigh: Double,
    val netPnl: Double,
    val sharpe: Double,
    val sortino: Double,
    val calmar: Double,
    val maxDrawdownPct: Double,
    val benchBtcPct: Double,
    val benchBasketPct: Double,
    val strategyPct: Double,
    val costSensitivity: List<Pair<Double, Double>>,
    val note: String
)

private data class LabOpenPos(
    val symbol: String, val direction: Int, val entry: Double,
    val qty: Double, val entryFee: Double, val entryIdx: Int,
    val stop: Double, val take: Double
)

private data class SimTradePnl(val gross: Double, val cost: Double) {
    fun net(multiplier: Double): Double = gross - cost * multiplier
}

object LongBacktest {

    private fun ema(values: List<Double>, span: Int): List<Double> {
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

    // محاكاة اتجاه يومي على نطاق [from, until): دخول عند إغلاق اليوم
    // التالي للإشارة، وقف 1.5×ATR14، هدف ضعف الوقف، وقف زمني 30 يومًا.
    // تعيد الصفقات (إجمالي وتكلفة منفصلين لحساسية التكاليف) ومنحنى حقوق يومي.
    private fun simulateRange(
        candles: Map<String, List<Candle>>,
        from: Int,
        until: Int,
        rocThrPct: Double,
        riskPct: Double,
        startEquity: Double
    ): Pair<List<SimTradePnl>, List<Double>> {
        val closes = HashMap<String, List<Double>>()
        val emaFast = HashMap<String, List<Double>>()
        val emaSlow = HashMap<String, List<Double>>()
        for (sym in SYMBOLS) {
            val list = candles[sym] ?: continue
            val c = list.map { it.close }
            closes[sym] = c
            emaFast[sym] = ema(c, 20)
            emaSlow[sym] = ema(c, 50)
        }
        var equity = startEquity
        val curve = ArrayList<Double>()
        val pnls = ArrayList<SimTradePnl>()
        val open = ArrayList<LabOpenPos>()
        val n = until
        for (i in from until n) {
            // إغلاق المستحق عند إغلاق اليوم i
            val iterator = open.iterator()
            while (iterator.hasNext()) {
                val pos = iterator.next()
                if (i <= pos.entryIdx) continue
                val price = closes[pos.symbol]?.getOrNull(i) ?: continue
                val hitStop = (pos.direction > 0 && price <= pos.stop) ||
                    (pos.direction < 0 && price >= pos.stop)
                val hitTake = (pos.direction > 0 && price >= pos.take) ||
                    (pos.direction < 0 && price <= pos.take)
                if (hitStop || hitTake || i >= pos.entryIdx + 30) {
                    val exitExec = price * (1.0 - pos.direction * SLIP_RATE)
                    val gross = pos.direction * (exitExec - pos.entry) * pos.qty
                    val exitFee = exitExec * pos.qty * FEE_RATE
                    equity += gross - exitFee
                    pnls.add(SimTradePnl(gross, pos.entryFee + exitFee))
                    iterator.remove()
                }
            }
            curve.add(equity)
            if (i < 60 || i + 1 >= n || open.size >= 3) continue
            // أقوى إشارة اتجاه يومي
            var bestSym: String? = null
            var bestDir = 0
            var bestRoc = 0.0
            for (sym in SYMBOLS) {
                val c = closes[sym] ?: continue
                if (open.any { it.symbol == sym }) continue
                val price = c[i]
                if (price <= 0.0 || c[i - 8] <= 0.0) continue
                val roc = (price / c[i - 8] - 1.0) * 100.0
                val dir = when {
                    (emaFast[sym]?.get(i) ?: 0.0) > (emaSlow[sym]?.get(i) ?: 0.0) &&
                        roc >= rocThrPct -> 1
                    (emaFast[sym]?.get(i) ?: 0.0) < (emaSlow[sym]?.get(i) ?: 0.0) &&
                        roc <= -rocThrPct -> -1
                    else -> 0
                }
                if (dir != 0 && kotlin.math.abs(roc) > kotlin.math.abs(bestRoc)) {
                    bestSym = sym
                    bestDir = dir
                    bestRoc = roc
                }
            }
            val sym = bestSym ?: continue
            val list = candles[sym] ?: continue
            // ATR14 مبسط من مدى اليوم
            var atrSum = 0.0
            for (j in max(0, i - 13)..i) atrSum += list[j].high - list[j].low
            val atr = atrSum / 14.0
            val entryRaw = closes[sym]?.getOrNull(i + 1) ?: continue
            if (entryRaw <= 0.0 || atr <= 0.0) continue
            val stopPct = (1.5 * atr / entryRaw).coerceIn(0.01, 0.15)
            val notional = Engine.notionalFor(equity, riskPct, stopPct)
            if (notional < 10.0) continue
            val entryExec = entryRaw * (1.0 + bestDir * SLIP_RATE)
            val entryFee = notional * FEE_RATE
            equity -= entryFee
            open.add(
                LabOpenPos(
                    symbol = sym,
                    direction = bestDir,
                    entry = entryExec,
                    qty = notional / entryExec,
                    entryFee = entryFee,
                    entryIdx = i + 1,
                    stop = entryExec * (1.0 - bestDir * stopPct),
                    take = entryExec * (1.0 + bestDir * stopPct * 2.0)
                )
            )
        }
        for (pos in open) {
            val price = closes[pos.symbol]?.getOrNull(min(n - 1, (closes[pos.symbol]?.size ?: 1) - 1))
                ?: pos.entry
            val exitExec = price * (1.0 - pos.direction * SLIP_RATE)
            val gross = pos.direction * (exitExec - pos.entry) * pos.qty
            val exitFee = exitExec * pos.qty * FEE_RATE
            equity += gross - exitFee
            pnls.add(SimTradePnl(gross, pos.entryFee + exitFee))
        }
        curve.add(equity)
        return pnls to curve
    }

    fun run(candles: Map<String, List<Candle>>, riskPct: Double): LongBacktestResult {
        val sizes = SYMBOLS.mapNotNull { candles[it]?.size }
        val n = sizes.minOrNull() ?: 0
        val symbolsUsed = sizes.size
        if (n < 400) {
            return LongBacktestResult(
                daysUsed = n, symbolsUsed = symbolsUsed, windows = 0, trades = 0,
                winRatePct = 0.0, expectancy = 0.0, expLow = 0.0, expHigh = 0.0,
                netPnl = 0.0, sharpe = 0.0, sortino = 0.0, calmar = 0.0,
                maxDrawdownPct = 0.0, benchBtcPct = 0.0, benchBasketPct = 0.0,
                strategyPct = 0.0, costSensitivity = emptyList(),
                note = "بيانات يومية غير كافية ($n يوم؛ يلزم 400 على الأقل لاختبار Walk-forward صادق)."
            )
        }
        // Walk-forward: تدريب 180 يومًا لاختيار عتبة الزخم من شبكة صغيرة،
        // ثم Purge/Embargo خمسة أيام، ثم اختبار 90 يومًا، وتتقدم النافذة 90.
        val trainLen = 180
        val embargo = 5
        val testLen = 90
        val grid = listOf(0.0, 1.0, 2.0, 3.0)
        val allPnls = ArrayList<SimTradePnl>()
        val testCurve = ArrayList<Double>()
        var equity = 1000.0
        var windows = 0
        var start = 60
        while (start + trainLen + embargo + testLen <= n) {
            val trainFrom = start
            val trainUntil = start + trainLen
            var bestThr = 1.0
            var bestExp = Double.NEGATIVE_INFINITY
            for (thr in grid) {
                val (trainPnls, _) = simulateRange(candles, trainFrom, trainUntil, thr, riskPct, 1000.0)
                if (trainPnls.size < 5) continue
                val exp = trainPnls.map { it.net(1.0) }.average()
                if (exp > bestExp) {
                    bestExp = exp
                    bestThr = thr
                }
            }
            val testFrom = trainUntil + embargo
            val testUntil = testFrom + testLen
            val (testPnls, curve) = simulateRange(candles, testFrom, testUntil, bestThr, riskPct, equity)
            allPnls.addAll(testPnls)
            // منحنى الاختبار نسبة إلى بداية النافذة لتجميع متصل
            val base = curve.firstOrNull() ?: equity
            for (value in curve) testCurve.add(equity + (value - base))
            equity = testCurve.lastOrNull() ?: equity
            windows++
            start += testLen
        }
        val nets = allPnls.map { it.net(1.0) }
        val wins = nets.count { it > 0.0 }
        val (expLow, expHigh) = Stats.bootstrapMeanInterval(nets)
        // مقاييس من منحنى حقوق نوافذ الاختبار فقط
        val dailyReturns = ArrayList<Double>()
        for (i in 1 until testCurve.size) {
            if (testCurve[i - 1] > 0.0) {
                dailyReturns.add(testCurve[i] / testCurve[i - 1] - 1.0)
            }
        }
        val meanRet = if (dailyReturns.isEmpty()) 0.0 else dailyReturns.average()
        val sd = Engine.stdev(dailyReturns)
        val downside = dailyReturns.filter { it < 0.0 }
        val downsideSd = if (downside.isEmpty()) 0.0 else
            sqrt(downside.sumOf { it * it } / dailyReturns.size)
        val sharpe = if (sd > 0.0) meanRet / sd * sqrt(365.0) else 0.0
        val sortino = if (downsideSd > 0.0) meanRet / downsideSd * sqrt(365.0) else 0.0
        var peak = Double.NEGATIVE_INFINITY
        var maxDd = 0.0
        for (value in testCurve) {
            if (value > peak) peak = value
            if (peak > 0.0) maxDd = max(maxDd, (peak - value) / peak * 100.0)
        }
        val years = max(0.1, testCurve.size / 365.0)
        val totalReturnPct = (equity / 1000.0 - 1.0) * 100.0
        val annReturnPct = ((equity / 1000.0).pow(1.0 / years) - 1.0) * 100.0
        val calmar = if (maxDd > 0.0) annReturnPct / maxDd else 0.0
        // مراجع شراء واحتفاظ على كامل المدى المحمّل
        fun benchPct(sym: String): Double {
            val list = candles[sym] ?: return 0.0
            if (list.size < 2 || list.first().close <= 0.0) return 0.0
            return (list.last().close / list.first().close - 1.0) * 100.0
        }
        val basket = SYMBOLS.map { benchPct(it) }.average()
        val sensitivity = listOf(0.5, 1.0, 2.0, 3.0).map { mult ->
            mult to allPnls.sumOf { it.net(mult) }
        }
        return LongBacktestResult(
            daysUsed = n,
            symbolsUsed = symbolsUsed,
            windows = windows,
            trades = nets.size,
            winRatePct = if (nets.isEmpty()) 0.0 else wins * 100.0 / nets.size,
            expectancy = if (nets.isEmpty()) 0.0 else nets.average(),
            expLow = expLow,
            expHigh = expHigh,
            netPnl = nets.sum(),
            sharpe = sharpe,
            sortino = sortino,
            calmar = calmar,
            maxDrawdownPct = maxDd,
            benchBtcPct = benchPct("BTC"),
            benchBasketPct = basket,
            strategyPct = totalReturnPct,
            costSensitivity = sensitivity,
            note = "اتجاه يومي بحثي (ليس محرك 15د الحي) على $n يوم و$symbolsUsed عملات، " +
                "$windows نافذة Walk-forward (تدريب 180 + حجب 5 + اختبار 90 يومًا)، " +
                "عتبة الزخم تُختار في التدريب فقط. المراجع شراء واحتفاظ على كامل المدى. " +
                "نتيجة تاريخية لا تثبت ربحية مستقبلية، والبيانات من مصدر عام واحد."
        )
    }
}
