package com.abd.tradingbrain

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import java.util.concurrent.atomic.AtomicBoolean

// حالة التطبيق والتداول الورقي. كل التنفيذ هنا محاكاة محلية فقط.
class BrainState(context: Context) {

    private val prefs = context.getSharedPreferences("trading_brain", Context.MODE_PRIVATE)

    var balance by mutableStateOf(1000.0)
    var positions by mutableStateOf<List<Position>>(emptyList())
    var closed by mutableStateOf<List<ClosedTrade>>(emptyList())
    var audit by mutableStateOf<List<AuditEntry>>(emptyList())
    var equityHistory by mutableStateOf<List<Double>>(listOf(1000.0))
    var candles by mutableStateOf<Map<String, List<Candle>>>(emptyMap())
    var signals by mutableStateOf<List<LeadLag>>(emptyList())
    var status by mutableStateOf("بانتظار أول تحديث من مصدر البيانات العام…")
    var lastUpdate by mutableStateOf(0L)
    var loading by mutableStateOf(false)
    var pipelineSummary by mutableStateOf("خط الوكلاء بانتظار أول بيانات.")
    var backtestResult by mutableStateOf<BacktestResult?>(null)
    var backtestRunning by mutableStateOf(false)

    var corrThreshold by mutableStateOf(0.60)
    var edgeThresholdBp by mutableStateOf(5.0)
    var riskPct by mutableStateOf(0.5)
    var autoTrade by mutableStateOf(true)
    var killSwitch by mutableStateOf(false)
    var dailyHalted by mutableStateOf(false)
    var backgroundEnabled by mutableStateOf(false)
    var tradeNotifications by mutableStateOf(true)
    var serviceRunning by mutableStateOf(false)

    // تنبيهات فتح/إغلاق المراكز وحد الخسارة اليومي؛ الخدمة الأمامية تسجّل المستمع.
    var eventListener: ((String, String) -> Unit)? = null

    // قفل يمنع تحديثين متزامنين من الواجهة والخدمة فلا تتكرر الصفقات.
    private val refreshGuard = AtomicBoolean(false)

    private var dayKey: String = todayKey()
    private var dayStartEquity: Double = 1000.0
    private var lastEvaluatedCandleTime: Long = 0L

    init {
        load()
        backgroundEnabled = prefs.getBoolean("background_enabled", false)
        tradeNotifications = prefs.getBoolean("trade_notifications", true)
    }

    fun updateBackgroundEnabled(value: Boolean) {
        backgroundEnabled = value
        prefs.edit().putBoolean("background_enabled", value).apply()
        save()
    }

    fun updateTradeNotifications(value: Boolean) {
        tradeNotifications = value
        prefs.edit().putBoolean("trade_notifications", value).apply()
        save()
    }

    private fun notifyEvent(title: String, text: String) {
        if (tradeNotifications) {
            try {
                eventListener?.invoke(title, text)
            } catch (e: Exception) {
                // فشل إشعار لا يعطّل المحرك.
            }
        }
    }

    private fun todayKey(): String {
        return SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
    }

    fun latestPrice(symbol: String): Double? {
        return candles[symbol]?.lastOrNull()?.close
    }

    fun unrealized(): Double {
        var sum = 0.0
        for (pos in positions) {
            val price = latestPrice(pos.symbol) ?: pos.entryPrice
            sum += pos.direction * (price - pos.entryPrice) * pos.qty
        }
        return sum
    }

    fun equity(): Double = balance + unrealized()

    fun cashAvailable(): Double {
        val reserved = positions.sumOf { it.notional }
        return max(0.0, balance - reserved)
    }

    fun maxDrawdownPct(): Double {
        var peak = Double.NEGATIVE_INFINITY
        var maxDd = 0.0
        for (value in equityHistory) {
            if (value > peak) peak = value
            if (peak > 0.0) maxDd = max(maxDd, (peak - value) / peak * 100.0)
        }
        return maxDd
    }

    fun log(agent: String, text: String) {
        audit = (audit + AuditEntry(System.currentTimeMillis(), agent, text)).takeLast(500)
    }

    suspend fun refresh() {
        if (!refreshGuard.compareAndSet(false, true)) return
        loading = true
        try {
            val fetched = coroutineScope {
                SYMBOLS.map { sym ->
                    async(Dispatchers.IO) {
                        try {
                            sym to MarketData.fetchCandles(sym)
                        } catch (e: Exception) {
                            sym to null
                        }
                    }
                }.map { it.await() }
            }
            val ok = fetched.filter { it.second != null }
            if (ok.isEmpty()) {
                status = "فشل الاتصال بمصدر البيانات. البيانات السابقة محفوظة ولم تُمسح. " +
                    "تحقق من الإنترنت ثم اضغط تحديث."
                log("مراقب الاتصال", "فشل جلب البيانات؛ أُبقيت البيانات السابقة كما هي.")
                save()
                return
            }
            val merged = HashMap(candles)
            for ((sym, list) in ok) {
                if (list != null) merged[sym] = list
            }
            candles = merged
            signals = Engine.analyze(merged)
            lastUpdate = System.currentTimeMillis()
            status = if (ok.size == SYMBOLS.size) {
                "متصل — بيانات حية عامة (Binance Vision، واحتياطي Coinbase) بلا مفتاح."
            } else {
                "اتصال جزئي: وصلت ${ok.size} من ${SYMBOLS.size} عملات؛ الباقي من البيانات السابقة."
            }
            rollDayIfNeeded()
            checkExits()
            checkDailyHalt()
            val btcTime = merged["BTC"]?.lastOrNull()?.time ?: 0L
            if (btcTime != 0L && btcTime != lastEvaluatedCandleTime) {
                lastEvaluatedCandleTime = btcTime
                evaluateEntries()
            }
            equityHistory = (equityHistory + equity()).takeLast(1000)
            save()
        } catch (e: Exception) {
            status = "حدث خطأ أثناء التحديث: ${e.message ?: "غير معروف"}. البيانات السابقة محفوظة."
        } finally {
            loading = false
            refreshGuard.set(false)
        }
    }

    private fun rollDayIfNeeded() {
        val today = todayKey()
        if (today != dayKey) {
            dayKey = today
            dayStartEquity = equity()
            dailyHalted = false
            log("مراقب الرصيد", "يوم جديد: رصيد بداية اليوم ${fmtMoney(dayStartEquity)} وحد الخسارة اليومي 2%.")
        }
    }

    private fun checkDailyHalt() {
        if (!dailyHalted && dayStartEquity > 0.0 && equity() <= dayStartEquity * 0.98) {
            dailyHalted = true
            log(
                "مراقب الرصيد",
                "توقف التداول الورقي لهذا اليوم: بلغ التراجع حد الخسارة اليومي 2% " +
                    "(${fmtMoney(equity())} مقابل بداية ${fmtMoney(dayStartEquity)})."
            )
            notifyEvent(
                "توقف التداول الورقي اليوم",
                "بلغ التراجع حد الخسارة اليومي 2% (${fmtMoney(equity())})."
            )
        }
    }

    private fun checkExits() {
        val now = System.currentTimeMillis()
        for (pos in positions.toList()) {
            val price = latestPrice(pos.symbol) ?: continue
            val hitStop = (pos.direction > 0 && price <= pos.stopPrice) ||
                (pos.direction < 0 && price >= pos.stopPrice)
            val hitTake = (pos.direction > 0 && price >= pos.takePrice) ||
                (pos.direction < 0 && price <= pos.takePrice)
            when {
                hitStop -> closePosition(pos, price, "وقف خسارة")
                hitTake -> closePosition(pos, price, "جني ربح")
                now >= pos.expiryTime -> closePosition(pos, price, "وقف زمني 15 دقيقة")
            }
        }
    }

    private fun evaluateEntries() {
        val impulse = signals.firstOrNull()?.impulseBp ?: 0.0
        val scanned = if (abs(impulse) >= 4.0) signals.size else 0
        val corrPassed = signals.count { it.corr >= corrThreshold }
        var refusalReason: String? = null
        var opened = 0

        when {
            killSwitch -> refusalReason = "زر الإيقاف الفوري مفعّل؛ لا صفقات جديدة."
            dailyHalted -> refusalReason = "حد الخسارة اليومي 2% أوقف التداول لهذا اليوم."
            !autoTrade -> refusalReason = "التداول الورقي التلقائي متوقف من الإعدادات؛ الإشارات للعرض فقط."
            positions.size >= 3 -> refusalReason = "الحد الأقصى 3 مراكز مفتوحة ممتلئ."
            abs(impulse) < 4.0 -> refusalReason =
                "نبضة BTC ضعيفة (${fmtNum(impulse, 1)}bp < 4bp)؛ الماسح لم يجد فرصة."
            else -> {
                for (sig in signals) {
                    val reason = refusalFor(sig)
                    if (reason == null) {
                        if (openPosition(sig)) {
                            opened = 1
                            break
                        } else {
                            refusalReason = "تعذر فتح مركز ${sig.symbol}: سيولة ورقية غير كافية."
                            break
                        }
                    } else if (refusalReason == null) {
                        refusalReason = reason
                    }
                }
            }
        }

        pipelineSummary =
            "الماسح: $scanned فرصة مرشحة (نبضة BTC ${fmtNum(impulse, 1)}bp) ← " +
                "فاحص المخاطر: $corrPassed اجتازت عتبة الارتباط ← " +
                "وكيل الرفض: ${if (opened > 0) "سمح بصفقة واحدة" else "رفض الكل"} ← " +
                "المنفّذ الورقي: $opened مركز جديد"
        if (opened == 0) {
            log("وكيل الرفض", refusalReason ?: "لا إشارة اجتازت كل العتبات في هذه الدقيقة.")
        }
    }

    private fun refusalFor(sig: LeadLag): String? {
        val staleMs = System.currentTimeMillis() -
            (candles[sig.symbol]?.lastOrNull()?.time ?: 0L)
        return when {
            sig.direction == 0 -> "رفض ${sig.symbol}: لا اتجاه واضح لنبضة BTC."
            positions.any { it.symbol == sig.symbol } ->
                "رفض ${sig.symbol}: يوجد مركز مفتوح عليها أصلًا."
            staleMs > 10 * 60 * 1000L ->
                "رفض ${sig.symbol}: البيانات قديمة أكثر من 10 دقائق."
            sig.corr < corrThreshold ->
                "رفض ${sig.symbol}: الارتباط ρ=${fmtNum(sig.corr, 2)} دون العتبة ${fmtNum(corrThreshold, 2)}؛ العملة لا تتبع BTC بثبات."
            sig.edgeBp < edgeThresholdBp ->
                "رفض ${sig.symbol}: الحافة بعد التكاليف ${fmtNum(sig.edgeBp, 1)}bp دون العتبة ${fmtNum(edgeThresholdBp, 1)}bp."
            sig.volBp > 80.0 ->
                "رفض ${sig.symbol}: تقلب مفرط (${fmtNum(sig.volBp, 0)}bp/دقيقة)؛ فاحص المخاطر أوقفها."
            sig.direction > 0 && sig.fair5 < 0.51 ->
                "رفض ${sig.symbol}: الاحتمال العادل للصعود ${fmtNum(sig.fair5 * 100, 0)}% لا يؤيد الشراء."
            sig.direction < 0 && sig.fair5 > 0.49 ->
                "رفض ${sig.symbol}: الاحتمال العادل للصعود ${fmtNum(sig.fair5 * 100, 0)}% لا يؤيد البيع."
            else -> null
        }
    }

    private fun openPosition(sig: LeadLag): Boolean {
        val eq = equity()
        val stopPct = Engine.stopPctFor(sig.volBp)
        val notional = Engine.notionalFor(eq, riskPct.coerceIn(0.1, 2.0), stopPct)
        if (notional < 10.0 || notional > cashAvailable()) return false
        val entryExec = sig.price * (1.0 + sig.direction * SLIP_RATE)
        val entryFee = notional * FEE_RATE
        balance -= entryFee
        val now = System.currentTimeMillis()
        val dirText = if (sig.direction > 0) "شراء" else "بيع ورقي"
        val reason = "$dirText ${sig.symbol}: نبضة BTC ${fmtNum(sig.impulseBp, 1)}bp، " +
            "ρ=${fmtNum(sig.corr, 2)}، β=${fmtNum(sig.beta, 2)}، تأخر ${sig.lagMin}د، " +
            "حافة ${fmtNum(sig.edgeBp, 1)}bp بعد التكاليف، احتمال عادل ${fmtNum(sig.fair5 * 100, 0)}%، " +
            "حجم ${fmtMoney(notional)} بمخاطرة ${fmtNum(riskPct, 2)}% ووقف ${fmtNum(stopPct * 100, 2)}%."
        positions = positions + Position(
            symbol = sig.symbol,
            direction = sig.direction,
            entryPrice = entryExec,
            qty = notional / entryExec,
            notional = notional,
            entryFee = entryFee,
            entryTime = now,
            expiryTime = now + 15 * 60 * 1000L,
            stopPrice = entryExec * (1.0 - sig.direction * stopPct),
            takePrice = entryExec * (1.0 + sig.direction * stopPct * 1.5),
            reason = reason
        )
        log("المنفّذ الورقي", "فتح مركز — $reason")
        notifyEvent("فتح مركز ورقي $dirText ${sig.symbol}", reason)
        save()
        return true
    }

    fun closePosition(pos: Position, rawPrice: Double, reason: String) {
        if (positions.none { it === pos || (it.symbol == pos.symbol && it.entryTime == pos.entryTime) }) return
        val exitExec = rawPrice * (1.0 - pos.direction * SLIP_RATE)
        val gross = pos.direction * (exitExec - pos.entryPrice) * pos.qty
        val exitFee = exitExec * pos.qty * FEE_RATE
        balance += gross - exitFee
        val net = gross - pos.entryFee - exitFee
        positions = positions.filterNot {
            it.symbol == pos.symbol && it.entryTime == pos.entryTime
        }
        closed = (closed + ClosedTrade(
            symbol = pos.symbol,
            direction = pos.direction,
            entryPrice = pos.entryPrice,
            exitPrice = exitExec,
            notional = pos.notional,
            netPnl = net,
            entryTime = pos.entryTime,
            exitTime = System.currentTimeMillis(),
            exitReason = reason
        )).takeLast(500)
        val dirText = if (pos.direction > 0) "شراء" else "بيع ورقي"
        log(
            "المسجّل",
            "أُغلق مركز $dirText ${pos.symbol} بسبب: $reason. " +
                "دخول ${fmtPrice(pos.entryPrice)} ← خروج ${fmtPrice(exitExec)}، " +
                "صافي بعد الرسوم والانزلاق ${fmtMoney(net)}."
        )
        notifyEvent(
            "أُغلق مركز ورقي $dirText ${pos.symbol}",
            "السبب: $reason — صافي بعد التكاليف ${fmtMoney(net)}"
        )
        equityHistory = (equityHistory + equity()).takeLast(1000)
        save()
    }

    fun closeManually(pos: Position) {
        val price = latestPrice(pos.symbol)
        if (price == null) {
            log("المنفّذ الورقي", "تعذر إغلاق ${pos.symbol} يدويًا: لا سعر حديث متاح.")
            save()
            return
        }
        closePosition(pos, price, "إغلاق يدوي")
    }

    fun killNow() {
        killSwitch = true
        val open = positions.toList()
        for (pos in open) {
            val price = latestPrice(pos.symbol) ?: pos.entryPrice
            closePosition(pos, price, "زر الإيقاف الفوري")
        }
        log(
            "زر الإيقاف الفوري",
            "أُوقف التداول الورقي فورًا وأُغلق ${open.size} مركز. لن تُفتح صفقات حتى تستأنف يدويًا."
        )
        save()
    }

    fun resumeAfterKill() {
        killSwitch = false
        log("زر الإيقاف الفوري", "استُؤنف التداول الورقي يدويًا بعد الإيقاف الفوري.")
        save()
    }

    fun resetPaper() {
        balance = 1000.0
        positions = emptyList()
        closed = emptyList()
        equityHistory = listOf(1000.0)
        dailyHalted = false
        killSwitch = false
        dayKey = todayKey()
        dayStartEquity = 1000.0
        lastEvaluatedCandleTime = 0L
        audit = emptyList()
        log("مراقب الرصيد", "أُعيد تعيين الحساب الورقي إلى 1000$ ومسح المراكز والصفقات السابقة.")
        save()
    }

    fun updateSettings() {
        corrThreshold = corrThreshold.coerceIn(0.30, 0.90)
        edgeThresholdBp = edgeThresholdBp.coerceIn(0.0, 30.0)
        riskPct = riskPct.coerceIn(0.1, 2.0)
        save()
    }

    suspend fun runBacktest() {
        if (backtestRunning) return
        if (candles.isEmpty()) {
            backtestResult = BacktestResult(
                trades = 0, wins = 0, winRate = 0.0, netPnl = 0.0,
                finalEquity = 1000.0, expectancy = 0.0, maxDrawdownPct = 0.0,
                candlesUsed = 0, note = "لا بيانات محمّلة بعد. حدّث الأسعار أولًا ثم شغّل الاختبار."
            )
            return
        }
        backtestRunning = true
        try {
            val snapshot = candles
            val corr = corrThreshold
            val edge = edgeThresholdBp
            val risk = riskPct
            backtestResult = withContext(Dispatchers.Default) {
                Engine.backtest(snapshot, corr, edge, risk)
            }
            val result = backtestResult
            if (result != null) {
                log(
                    "الاختبار الرجعي",
                    "انتهى الاختبار على ${result.candlesUsed} شمعة: ${result.trades} صفقة، " +
                        "فوز ${fmtNum(result.winRate, 1)}%، صافي ${fmtMoney(result.netPnl)} بعد التكاليف. " +
                        "نتيجة تاريخية لا تثبت ربحية."
                )
                save()
            }
        } finally {
            backtestRunning = false
        }
    }

    fun auditText(): String {
        val builder = StringBuilder()
        builder.append("سجل تدقيق عقل التداول — تداول ورقي تعليمي، لا أرباح مضمونة\n")
        builder.append("الرصيد الورقي الحالي: ").append(fmtMoney(equity())).append("\n\n")
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        for (entry in audit) {
            builder.append(fmt.format(Date(entry.time)))
                .append(" [").append(entry.agent).append("] ")
                .append(entry.text).append("\n")
        }
        if (audit.isEmpty()) builder.append("السجل فارغ بعد.\n")
        return builder.toString()
    }

    fun save() {
        try {
            val root = JSONObject()
            root.put("balance", balance)
            root.put("corrThreshold", corrThreshold)
            root.put("edgeThresholdBp", edgeThresholdBp)
            root.put("riskPct", riskPct)
            root.put("autoTrade", autoTrade)
            root.put("killSwitch", killSwitch)
            root.put("dailyHalted", dailyHalted)
            root.put("dayKey", dayKey)
            root.put("dayStartEquity", dayStartEquity)
            root.put("lastEvaluatedCandleTime", lastEvaluatedCandleTime)
            root.put("lastUpdate", lastUpdate)
            root.put("backgroundEnabled", backgroundEnabled)
            root.put("tradeNotifications", tradeNotifications)
            val posArr = JSONArray()
            for (pos in positions) {
                val obj = JSONObject()
                obj.put("symbol", pos.symbol)
                obj.put("direction", pos.direction)
                obj.put("entryPrice", pos.entryPrice)
                obj.put("qty", pos.qty)
                obj.put("notional", pos.notional)
                obj.put("entryFee", pos.entryFee)
                obj.put("entryTime", pos.entryTime)
                obj.put("expiryTime", pos.expiryTime)
                obj.put("stopPrice", pos.stopPrice)
                obj.put("takePrice", pos.takePrice)
                obj.put("reason", pos.reason)
                posArr.put(obj)
            }
            root.put("positions", posArr)
            val closedArr = JSONArray()
            for (trade in closed) {
                val obj = JSONObject()
                obj.put("symbol", trade.symbol)
                obj.put("direction", trade.direction)
                obj.put("entryPrice", trade.entryPrice)
                obj.put("exitPrice", trade.exitPrice)
                obj.put("notional", trade.notional)
                obj.put("netPnl", trade.netPnl)
                obj.put("entryTime", trade.entryTime)
                obj.put("exitTime", trade.exitTime)
                obj.put("exitReason", trade.exitReason)
                closedArr.put(obj)
            }
            root.put("closed", closedArr)
            val auditArr = JSONArray()
            for (entry in audit) {
                val obj = JSONObject()
                obj.put("time", entry.time)
                obj.put("agent", entry.agent)
                obj.put("text", entry.text)
                auditArr.put(obj)
            }
            root.put("audit", auditArr)
            val histArr = JSONArray()
            for (value in equityHistory) histArr.put(value)
            root.put("equityHistory", histArr)
            prefs.edit()
                .putString("state_json", root.toString())
                .putBoolean("background_enabled", backgroundEnabled)
                .putBoolean("trade_notifications", tradeNotifications)
                .apply()
        } catch (e: Exception) {
            // فشل الحفظ لا يجب أن يعطّل التطبيق؛ الحالة تبقى في الذاكرة.
        }
    }

    private fun load() {
        try {
            val raw = prefs.getString("state_json", null) ?: return
            val root = JSONObject(raw)
            balance = root.optDouble("balance", 1000.0)
            corrThreshold = root.optDouble("corrThreshold", 0.60).coerceIn(0.30, 0.90)
            edgeThresholdBp = root.optDouble("edgeThresholdBp", 5.0).coerceIn(0.0, 30.0)
            riskPct = root.optDouble("riskPct", 0.5).coerceIn(0.1, 2.0)
            autoTrade = root.optBoolean("autoTrade", true)
            killSwitch = root.optBoolean("killSwitch", false)
            dailyHalted = root.optBoolean("dailyHalted", false)
            dayKey = root.optString("dayKey", todayKey())
            dayStartEquity = root.optDouble("dayStartEquity", 1000.0)
            lastEvaluatedCandleTime = root.optLong("lastEvaluatedCandleTime", 0L)
            lastUpdate = root.optLong("lastUpdate", 0L)
            val posArr = root.optJSONArray("positions") ?: JSONArray()
            val loadedPositions = ArrayList<Position>()
            for (i in 0 until posArr.length()) {
                val obj = posArr.getJSONObject(i)
                loadedPositions.add(
                    Position(
                        symbol = obj.getString("symbol"),
                        direction = obj.getInt("direction"),
                        entryPrice = obj.getDouble("entryPrice"),
                        qty = obj.getDouble("qty"),
                        notional = obj.getDouble("notional"),
                        entryFee = obj.getDouble("entryFee"),
                        entryTime = obj.getLong("entryTime"),
                        expiryTime = obj.getLong("expiryTime"),
                        stopPrice = obj.getDouble("stopPrice"),
                        takePrice = obj.getDouble("takePrice"),
                        reason = obj.optString("reason", "")
                    )
                )
            }
            positions = loadedPositions
            val closedArr = root.optJSONArray("closed") ?: JSONArray()
            val loadedClosed = ArrayList<ClosedTrade>()
            for (i in 0 until closedArr.length()) {
                val obj = closedArr.getJSONObject(i)
                loadedClosed.add(
                    ClosedTrade(
                        symbol = obj.getString("symbol"),
                        direction = obj.getInt("direction"),
                        entryPrice = obj.getDouble("entryPrice"),
                        exitPrice = obj.getDouble("exitPrice"),
                        notional = obj.getDouble("notional"),
                        netPnl = obj.getDouble("netPnl"),
                        entryTime = obj.getLong("entryTime"),
                        exitTime = obj.getLong("exitTime"),
                        exitReason = obj.optString("exitReason", "")
                    )
                )
            }
            closed = loadedClosed
            val auditArr = root.optJSONArray("audit") ?: JSONArray()
            val loadedAudit = ArrayList<AuditEntry>()
            for (i in 0 until auditArr.length()) {
                val obj = auditArr.getJSONObject(i)
                loadedAudit.add(
                    AuditEntry(
                        time = obj.getLong("time"),
                        agent = obj.optString("agent", ""),
                        text = obj.optString("text", "")
                    )
                )
            }
            audit = loadedAudit
            val histArr = root.optJSONArray("equityHistory") ?: JSONArray()
            val loadedHistory = ArrayList<Double>()
            for (i in 0 until histArr.length()) loadedHistory.add(histArr.getDouble(i))
            if (loadedHistory.isNotEmpty()) equityHistory = loadedHistory
        } catch (e: Exception) {
            status = "تعذر قراءة الحالة المحفوظة؛ بدأ التطبيق بحساب ورقي جديد 1000$."
        }
    }
}

fun fmtNum(value: Double, decimals: Int): String {
    return String.format(Locale.US, "%,.${decimals}f", value)
}

fun fmtMoney(value: Double): String {
    val signText = if (value < 0.0) "-" else ""
    return signText + "$" + String.format(Locale.US, "%,.2f", abs(value))
}

fun fmtPrice(value: Double): String {
    return when {
        value >= 1000.0 -> String.format(Locale.US, "%,.2f", value)
        value >= 10.0 -> String.format(Locale.US, "%.3f", value)
        value >= 1.0 -> String.format(Locale.US, "%.4f", value)
        else -> String.format(Locale.US, "%.5f", value)
    }
}

fun fmtTime(timeMs: Long): String {
    if (timeMs <= 0L) return "—"
    return SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(timeMs))
}

// نسخة واحدة مشتركة من الحالة بين الواجهة والخدمة الأمامية في نفس العملية،
// حتى لا تعمل نسختان وتتكرر الصفقات أو تتعارض الكتابة على نفس الحفظ.
object BrainStore {
    @Volatile
    private var instance: BrainState? = null

    fun get(context: Context): BrainState {
        val existing = instance
        if (existing != null) return existing
        return synchronized(this) {
            val again = instance
            if (again != null) {
                again
            } else {
                val created = BrainState(context.applicationContext)
                instance = created
                created
            }
        }
    }
}
