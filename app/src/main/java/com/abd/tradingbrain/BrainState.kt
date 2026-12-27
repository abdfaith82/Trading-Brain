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
import kotlin.math.min
import java.util.concurrent.atomic.AtomicBoolean

// عتبات معايرة v1.2 (28 يومًا، انظر analysis/calibration_results.json).
const val CALIBRATED_CORR = 0.60
const val CALIBRATED_EDGE_BP = 10.0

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
    var trendBacktestResult by mutableStateOf<BacktestResult?>(null)
    var backtestRunning by mutableStateOf(false)
    var trendSignals by mutableStateOf<List<TrendSignal>>(emptyList())
    var trendEnabled by mutableStateOf(true)
    var checksCount by mutableStateOf(0)
    var rejectImpulse by mutableStateOf(0)
    var rejectCorr by mutableStateOf(0)
    var rejectEdge by mutableStateOf(0)
    var rejectOther by mutableStateOf(0)
    var nearestSignal by mutableStateOf("لا إشارة قريبة بعد.")
    var experiments by mutableStateOf<List<ExperimentEntry>>(emptyList())
    var longBacktestResult by mutableStateOf<LongBacktestResult?>(null)
    var longBacktestRunning by mutableStateOf(false)
    var dataBreaker by mutableStateOf("")
    var peakEquity by mutableStateOf(1000.0)

    var corrThreshold by mutableStateOf(CALIBRATED_CORR)
    var edgeThresholdBp by mutableStateOf(CALIBRATED_EDGE_BP)
    var riskPct by mutableStateOf(0.5)
    var autoTrade by mutableStateOf(true)
    var killSwitch by mutableStateOf(false)
    var dailyHalted by mutableStateOf(false)
    var backgroundEnabled by mutableStateOf(false)
    var tradeNotifications by mutableStateOf(true)
    var serviceRunning by mutableStateOf(false)
    // تخفيف حركة لوحة القيادة (v2.2، عرض فقط): يوقف المؤثرات الثقيلة.
    var reduceMotion by mutableStateOf(false)
    // واقعية v2.3: ticks حية bid/ask، دفتر مصغر، أحداث عرض حية منفصلة
    // عن سجل التدقيق، أوامر بشكل حقيقي، ومقطع تجربة جديد.
    var ticks by mutableStateOf<Map<String, Tick>>(emptyMap())
    var prevTickMid by mutableStateOf<Map<String, Double>>(emptyMap())
    var tickSource by mutableStateOf("")
    var depthBids by mutableStateOf<List<DepthLevel>>(emptyList())
    var depthAsks by mutableStateOf<List<DepthLevel>>(emptyList())
    var depthSymbol by mutableStateOf("")
    var liveEvents by mutableStateOf<List<LiveEvent>>(emptyList())
    var orders by mutableStateOf<List<OrderRecord>>(emptyList())
    var ordersSent by mutableStateOf(0)
    var ordersFilled by mutableStateOf(0)
    var ordersRejected by mutableStateOf(0)
    var agentPulseMs by mutableStateOf<Map<String, Long>>(emptyMap())
    var lightData by mutableStateOf(false)
    var segmentStartMs by mutableStateOf(0L)
    // الحلبة v2.6: أربعة منافسين ورقيين من 1000$ بنفس لحظة البدء.
    // اتجاه 15د مرآة الحساب الرئيسي مُطبّعة، Lead-Lag محفظة افتراضية
    // منفصلة داخل الحلبة فقط، سلة سبع عملات، ونقد. لا خلط عينات.
    var arenaStartMs by mutableStateOf(0L)
    var arenaBaseEquity by mutableStateOf(0.0)
    var arenaBasketQty by mutableStateOf<Map<String, Double>>(emptyMap())
    var arenaBasketFees by mutableStateOf(0.0)
    var arenaLlBalance by mutableStateOf(1000.0)
    var arenaLlPositions by mutableStateOf<List<ArenaPosition>>(emptyList())
    var arenaLlClosed by mutableStateOf<List<ArenaTrade>>(emptyList())
    var arenaLlLiquidated by mutableStateOf(false)
    var arenaLlSignalsPassed by mutableStateOf(0)
    var arenaLlBlocked by mutableStateOf(0)
    var arenaEvents by mutableStateOf<List<String>>(emptyList())
    var arenaHistTrend by mutableStateOf<List<Double>>(listOf(1000.0))
    var arenaHistLl by mutableStateOf<List<Double>>(listOf(1000.0))
    var arenaHistBasket by mutableStateOf<List<Double>>(listOf(1000.0))
    var arenaHistCash by mutableStateOf<List<Double>>(listOf(1000.0))
    // منافس الحلبة الخامس v2.8: زخم أسبوعي بطيء ورقي من 1000$.
    // معايير مسجلة مسبقًا من بحث المرحلة الثانية (زخم 1-4 أسابيع،
    // إعادة موازنة أسبوعية، رابحون فقط/نقد، تكاليف عند الموازنة فقط).
    var arenaWmStartedMs by mutableStateOf(0L)
    var arenaWmCash by mutableStateOf(1000.0)
    var arenaWmQty by mutableStateOf<Map<String, Double>>(emptyMap())
    var arenaWmFees by mutableStateOf(0.0)
    var arenaWmHist by mutableStateOf<List<Double>>(listOf(1000.0))
    var arenaWmLastRebalanceMs by mutableStateOf(0L)
    var arenaWmRebalances by mutableStateOf(0)
    var arenaWmWeeklyReturns by mutableStateOf<List<Double>>(emptyList())
    var arenaWmLastRebalanceEquity by mutableStateOf(1000.0)
    var arenaWmSignalText by mutableStateOf("بانتظار أول شموع يومية كاملة (31+ يومًا لكل عملة).")
    var arenaWmWeightsText by mutableStateOf("نقد 100% حتى أول موازنة.")
    var arenaWmStopped by mutableStateOf(false)
    var arenaWmStopReason by mutableStateOf("")
    private var lastWmFetchAttemptMs: Long = 0L
    // ظل اتجاه 15د v2.8: إشارات وعدادات وأقرب إشارة بلا دخول رئيسي.
    // سجل الرفض والقمع v2.9 (عرض وقياس فقط): فحص→مرشح→مجتاز→منفذ/مرفوض
    // بأعداد حقيقية من المحركات الحالية، وأسباب مصنفة برموز عربية.
    // لا أثر لهذه العدادات على أي قرار تداول أو عتبة أو قاطع.
    var funnelScanned by mutableStateOf(0)
    var funnelCandidates by mutableStateOf(0)
    var funnelPassed by mutableStateOf(0)
    var funnelExecuted by mutableStateOf(0)
    var rejectCluster by mutableStateOf(0)
    var rejectDaily by mutableStateOf(0)
    var rejectStale by mutableStateOf(0)
    var rejectLiquidity by mutableStateOf(0)
    var rejectShadow by mutableStateOf(0)
    var ordersSkipped by mutableStateOf(0)
    var fetchLatencyMs by mutableStateOf(0L)
    var lastRejectExamples by mutableStateOf<List<String>>(emptyList())
    var trendShadowChecks by mutableStateOf(0)
    var trendShadowNearest by mutableStateOf("لا مرشح اتجاه الآن.")
    var activeSegment by mutableStateOf(SEGMENT_V23)
    private var tickCount: Int = 0
    private var orderSeq: Long = 0L

    // تنبيهات فتح/إغلاق المراكز وحد الخسارة اليومي؛ الخدمة الأمامية تسجّل المستمع.
    var eventListener: ((String, String) -> Unit)? = null

    // قفل يمنع تحديثين متزامنين من الواجهة والخدمة فلا تتكرر الصفقات.
    private val refreshGuard = AtomicBoolean(false)

    private var dayKey: String = todayKey()
    private var dayStartEquity: Double = 1000.0
    private var lastEvaluatedCandleTime: Long = 0L
    private var lastTrendCandleTime: Long = 0L
    private var lastTrendFetchMs: Long = 0L
    private var trendCandles: Map<String, List<Candle>> = emptyMap()
    private var settingsSnapshot: String = ""
    private var gapBlockEntries: Boolean = false

    // تجميع أسطر السجل المتكررة (v2.1، عرض فقط): فحوص ظل Lead-Lag
    // ورفض القواطع المتكرر لنفس السبب يُلخّص كل ساعة على الأكثر بدل
    // سطر كل دقيقة يغرق سجل التدقيق. لا أثر له على أي قرار تداول.
    private var shadowChecksSinceLog: Int = 0
    private var lastShadowSummaryMs: Long = 0L
    private var breakerKey: String = ""
    private var breakerAgent: String = ""
    private var breakerFirstLogMs: Long = 0L
    private var breakerRepeatCount: Int = 0
    private var breakerMaxPct: Double = 0.0
    // تجميع فشل جلب البيانات (v2.4): أول فشل فورًا ثم ملخص ساعي،
    // بدل سطر كل ~90 ثانية يفيض السجل عند انقطاع طويل.
    private var fetchFailCount: Int = 0
    private var fetchFailFirstMs: Long = 0L

    init {
        load()
        backgroundEnabled = prefs.getBoolean("background_enabled", false)
        tradeNotifications = prefs.getBoolean("trade_notifications", true)
        reduceMotion = prefs.getBoolean("reduce_motion", false)
        lightData = prefs.getBoolean("light_data", false)
        // ترحيل v1.2 مرة واحدة: عتبات معايرة على 28 يومًا بدل عتبات v1.1
        // التي أثبت سجل عبد والمعايرة أنها لا تفتح أي صفقة عمليًا.
        // الرصيد والمراكز والسجل لا تُمس.
        if (!prefs.getBoolean("v12_migrated", false)) {
            corrThreshold = CALIBRATED_CORR
            edgeThresholdBp = CALIBRATED_EDGE_BP
            prefs.edit().putBoolean("v12_migrated", true).apply()
            log(
                "المعايرة v1.2",
                "حُدّثت العتبات بناءً على معايرة 28 يومًا: ارتباط ρ≥${fmtNum(CALIBRATED_CORR, 2)} " +
                    "وحافة ≥${fmtNum(CALIBRATED_EDGE_BP, 1)}bp، وأُصلح تقييم الشمعة غير المكتملة، " +
                    "وأُضيف محرك اتجاه 15 دقيقة تجريبي بإحصاءات منفصلة."
            )
            save()
        }
        // ترحيل v2.0 مرة واحدة: إعادة تموضع لمختبر ورقي شفاف، وLead-Lag
        // للظل التعليمي فقط. الرصيد والمراكز المفتوحة والسجل لا تُمس،
        // والمراكز القديمة تُدار حتى إغلاقها الطبيعي.
        if (!prefs.getBoolean("v20_migrated", false)) {
            prefs.edit().putBoolean("v20_migrated", true).apply()
            log(
                "مختبر v2.0",
                "أصبح التطبيق مختبر تداول ورقي شفافًا إحصائيًا. أُوقف Lead-Lag كصفقات " +
                    "(ظل تعليمي: إشارات وعدادات فقط) لأن المعايرة والبحث أظهرا أن تأخره " +
                    "بالدقائق لا يجتاز التكاليف. محرك اتجاه 15د يبقى تجريبيًا موسومًا. " +
                    "أُضيفت بطاقة ثقة وسجل تجارب وقواطع مخاطر واختبار سنوات Walk-forward."
            )
            recordExperiment("ترحيل v2.0", "Lead-Lag إلى الظل؛ بطاقة ثقة وسجل تجارب وقواطع واختبار طويل.")
            save()
        }
        // ترحيل v2.1 مرة واحدة: تجميع أسطر السجل المتكررة فقط.
        // لا تغيير في منطق التداول أو العتبات أو الأحجام أو القواطع،
        // والرصيد والمراكز والسجل القديم وسجل التجارب لا تُمس.
        if (!prefs.getBoolean("v21_migrated", false)) {
            prefs.edit().putBoolean("v21_migrated", true).apply()
            recordExperiment("ترحيل v2.1", "تجميع أسطر السجل المتكررة — لا تغيير تداول.")
            log(
                "مختبر v2.1",
                "إصلاح سجل فقط: فحوص Lead-Lag الظل ورفض القواطع المتكرر " +
                    "تُلخّص كل ساعة على الأكثر بدل سطر كل دقيقة، مع ملخص يومي. " +
                    "لا تغيير في التداول أو العتبات أو القواطع."
            )
            save()
        }
        // ترحيل v2.2 مرة واحدة: لوحة قيادة واحدة قابلة للتكبير.
        // واجهة فقط — لا تغيير في التداول أو العتبات أو القواطع أو الأحجام،
        // والرصيد والمراكز والسجلات لا تُمس.
        if (!prefs.getBoolean("v22_migrated", false)) {
            prefs.edit().putBoolean("v22_migrated", true).apply()
            recordExperiment("ترحيل v2.2", "لوحة قيادة واحدة قابلة للتكبير — واجهة فقط، لا تغيير تداول.")
            log(
                "مختبر v2.2",
                "الشاشة الرئيسية أصبحت لوحة قيادة واحدة حية قابلة للتكبير بالقرص " +
                    "والسحب، بعجلة وكلاء ورادار وفحوص فعلية. واجهة فقط: " +
                    "لا تغيير في التداول أو العتبات أو القواطع."
            )
            save()
        }
        // ترحيل v2.3 مرة واحدة: تنفيذ واقعي (bid/ask، انزلاق متغير،
        // رسم taker، اقتراض مكشوف، هامش محجوز، أوامر جزئية/مرفوضة)
        // وشاشة عمليات حية. مقطع تجربة جديد: الإحصاءات تُفصل حسب المقطع،
        // والمراكز القديمة تُدار حتى الإغلاق بقواعد الخروج الجديدة.
        if (!prefs.getBoolean("v23_migrated", false)) {
            prefs.edit().putBoolean("v23_migrated", true).apply()
            segmentStartMs = System.currentTimeMillis()
            recordExperiment(
                "مقطع v2.3 واقعي",
                "تنفيذ عند bid/ask حي + انزلاق حسب التقلب والحجم + رسم taker 0.10% " +
                    "+ اقتراض مكشوف 0.03%/يوم + هامش محجوز + تنفيذ جزئي/رفض موثق. " +
                    "إحصاءات هذا المقطع منفصلة عن السابق."
            )
            log(
                "مختبر v2.3",
                "أصبح التنفيذ الورقي أقرب للسوق: شراء عند ask وبيع عند bid من " +
                    "بيانات حية، انزلاق متغير، رسم taker 0.10%، اقتراض للبيع المكشوف، " +
                    "هامش محجوز يظهر متاح/محجوز، وأوامر بحالات وتنفيذ جزئي. " +
                    "ما زال ورقيًا بالكامل ولا حافة مثبتة."
            )
            save()
        }
        // ترحيل v2.4 مرة واحدة: إصلاح لوحة القيادة الفارغة (ملء الشاشة
        // الفعلي عند 100% وحركة ظاهرة) وتجميع أسطر فشل جلب البيانات.
        // واجهة وسجل فقط — لا تغيير تداول، والبيانات لا تُمس.
        if (!prefs.getBoolean("v24_migrated", false)) {
            prefs.edit().putBoolean("v24_migrated", true).apply()
            recordExperiment("ترحيل v2.4", "إصلاح ملء شاشة لوحة القيادة والحركة + تجميع فشل الجلب — لا تغيير تداول.")
            log(
                "مختبر v2.4",
                "أُصلحت لوحة القيادة: كانت لوحة ثابتة 780x1580 تُقصّ لحدود " +
                    "الشاشة ثم تُصغّر فظهرت صندوقًا صغيرًا فارغًا؛ الآن بمقاس " +
                    "الشاشة الفعلي عند 100% وكل البطاقات والحركة ظاهرة، " +
                    "والتكبير بالقرص فوقها. أسطر فشل جلب البيانات المتكررة " +
                    "تُلخّص كل ساعة. لا تغيير في التداول أو العتبات."
            )
            save()
        }
        // ترحيل v2.5 مرة واحدة: أزرار بداية/نهاية السجل بضغطة واحدة.
        // واجهة فقط — لا تغيير تداول، والبيانات لا تُمس.
        if (!prefs.getBoolean("v25_migrated", false)) {
            prefs.edit().putBoolean("v25_migrated", true).apply()
            recordExperiment("ترحيل v2.5", "أزرار بداية/نهاية السجل بضغطة واحدة — واجهة فقط، لا تغيير تداول.")
            log(
                "مختبر v2.5",
                "أصبح للسجل الكامل زران ثابتان: ⏫ بداية السجل و⏬ نهاية " +
                    "السجل، كل واحد بضغطة واحدة، ولمس شريط السجل في اللوحة " +
                    "يفتح السجل الكامل. لا تغيير في التداول أو العتبات."
            )
            save()
        }
        // ترحيل v2.6 مرة واحدة: وضع الحلبة Arena. مقارنة ورقية فقط —
        // لا تغيير في منطق/عتبات/قواطع الحساب الرئيسي، والبيانات لا تُمس.
        // الحلبة نفسها تبدأ عند أول بيانات حية كاملة بعد التثبيت.
        if (!prefs.getBoolean("v26_migrated", false)) {
            prefs.edit().putBoolean("v26_migrated", true).apply()
            recordExperiment(
                "ترحيل v2.6",
                "وضع الحلبة Arena: اتجاه 15د فعلي مُطبّع + Lead-Lag افتراضي داخل " +
                    "الحلبة فقط + سلة سبع عملات + نقد، كلهم من 1000$ — لا تغيير تداول رئيسي."
            )
            log(
                "حلبة v2.6",
                "أُضيف وضع الحلبة: جدول صدارة حي لأربعة منافسين ورقيين من 1000$ " +
                    "بنفس البيانات — اتجاه 15د الفعلي، Lead-Lag بمحفظة افتراضية " +
                    "داخل الحلبة فقط (لا يفتح صفقات بحسابك الرئيسي)، سلة العملات " +
                    "السبع، ونقد. تبدأ عند أول بيانات كاملة. لا رافعة ولا وعد ربح."
            )
            save()
        }
        // ترحيل v2.7 مرة واحدة: إصلاح قصّ/تداخل بيانات لوحة القيادة.
        // واجهة فقط — لا تغيير تداول/عتبات/قواطع/حلبة، والبيانات لا تُمس.
        if (!prefs.getBoolean("v27_migrated", false)) {
            prefs.edit().putBoolean("v27_migrated", true).apply()
            recordExperiment("ترحيل v2.7", "إصلاح قصّ وتداخل بطاقات لوحة القيادة — واجهة فقط، لا تغيير تداول.")
            log(
                "لوحة v2.7",
                "أُصلحت البيانات المخفية والمقصوصة في لوحة القيادة: أزرار التكبير " +
                    "والأقسام والحلبة لم تعد تطفو فوق المحتوى أو تُسحق، عجلة الوكلاء " +
                    "عقدها حول المركز بأسماء مقروءة، وكل بطاقة محتواها كامل داخل " +
                    "حدودها عند 100%. لا تغيير في التداول أو الحلبة."
            )
            save()
        }
        // ترحيل v2.8 مرة واحدة «الأفضل علميًا»: بعد 78 صفقة اتجاه 15د
        // بفوز 33.3% وعائد متوقع -$0.52 (يحتاج 40.8% للتعادل) أُوقف دخول
        // الاتجاه في الحساب الرئيسي وصار ظلًا تعليميًا؛ المراكز المفتوحة
        // تُدار حتى إغلاقها الطبيعي ولا تُحذف، والعتبات لا تتغير. أُضيف
        // منافس حلبة خامس زخم أسبوعي بطيء بمعايير مسجلة مسبقًا.
        // مقطع تجربة جديد منفصل العينة.
        if (!prefs.getBoolean("v28_migrated", false)) {
            prefs.edit().putBoolean("v28_migrated", true).apply()
            trendEnabled = false
            activeSegment = SEGMENT_V28
            segmentStartMs = System.currentTimeMillis()
            recordExperiment(
                "ترحيل v2.8 — الأفضل علميًا",
                "أُوقف دخول اتجاه 15د في الحساب الرئيسي وصار ظلًا تعليميًا بعد 78 صفقة " +
                    "بفوز 33.3% وعائد متوقع -\$0.52 و51 وقفًا مقابل 26 هدفًا (يحتاج فوز " +
                    "40.8% للتعادل)؛ المراكز المفتوحة تُدار حتى الإغلاق، لا تغيير عتبات. " +
                    "أُضيف منافس حلبة خامس: زخم أسبوعي بطيء ورقي من 1000\$ بمعايير مسجلة " +
                    "مسبقًا ومعايير إيقاف معلنة. مقطع تجربة جديد منفصل العينة، لا حافة مدّعاة."
            )
            log(
                "مختبر v2.8",
                "القرار الأفضل علميًا بعد تحليل الخسارة: اتجاه 15د ظل تعليمي — أُوقف " +
                    "بعد 78 صفقة بلا حافة (فوز 33.3%، عائد متوقع -\$0.52). إشاراته وعداداته " +
                    "وأقرب إشارة تستمر، والمراكز المفتوحة تُدار لوقف/هدف/انتهاء، وإعادة " +
                    "تفعيله يدوية من الإعدادات وتبدأ مقطعًا جديدًا موثقًا. منافس الحلبة " +
                    "الجديد زخم أسبوعي بطيء تجريبي بلا حافة مثبتة."
            )
            save()
        }
        // ترحيل v2.9 مرة واحدة: سجل رفض مصنف وقمع فحص وبطاقات نتائج
        // وسجل أوامر يشمل المتخطى/الفاشل وشريط حالة دائم. عرض وقياس فقط —
        // لا تغيير منطق تداول/عتبات/قواطع/حلبة/زخم أسبوعي، والبيانات لا تُمس.
        if (!prefs.getBoolean("v29_migrated", false)) {
            prefs.edit().putBoolean("v29_migrated", true).apply()
            recordExperiment(
                "ترحيل v2.9",
                "سجل رفض مصنف بأسباب عربية وقمع فحص→مرشح→مجتاز→منفذ/مرفوض، " +
                    "بطاقة نتيجة لكل وكيل/منافس، سجل أوامر يشمل المتخطى/الفاشل/الجزئي، " +
                    "وشريط حالة دائم بساعة جلسة وكمون جلب وعداد إشارات — عرض وقياس فقط، " +
                    "لا تغيير تداول، واتجاه وLead-Lag يبقيان ظلًا بالحساب الرئيسي."
            )
            log(
                "مختبر v2.9",
                "أُضيف سجل الرفض: كل إشارة ممسوحة تُصنف سبب رفضها برمز عربي " +
                    "(نبضة ضعيفة، ارتباط ضعيف، حافة سالبة، قاطع عنقود، حد يومي، " +
                    "بيانات قديمة، سيولة/تنفيذ جزئي، ظل تعليمي) مع قمع أعداد حقيقي " +
                    "وبطاقة نتيجة لكل وكيل وسجل أوامر يشمل المتخطى والفاشل. " +
                    "قياس وعرض فقط، لا تغيير في التداول."
            )
            save()
        }
        settingsSnapshot = settingsText()
    }

    // حدث عرض حي لشريط العمليات (منفصل عن سجل التدقيق المجمع v2.1).
    fun emitLive(agent: String, text: String, kind: String) {
        val now = System.currentTimeMillis()
        liveEvents = (liveEvents + LiveEvent(now, agent, text, kind)).takeLast(40)
        val pulseKey = when {
            agent.startsWith("قاطع") || agent.startsWith("قواطع") -> "المخاطرة والقواطع"
            else -> agent
        }
        agentPulseMs = agentPulseMs + (pulseKey to now)
    }

    fun focusSymbol(): String {
        positions.firstOrNull()?.let { return it.symbol }
        trendSignals.maxByOrNull { abs(it.rocPct) }?.let { return it.symbol }
        return "BTC"
    }

    fun updateLightData(value: Boolean) {
        lightData = value
        prefs.edit().putBoolean("light_data", value).apply()
        emitLive("البيانات", if (value) "وضع بيانات خفيفة: ticks كل 15 ثانية" else "وضع بيانات حية: ticks كل 5 ثوانٍ", "info")
    }

    // جلب bid/ask حي؛ عند الفشل يبقى آخر tick موسومًا بوقته ولا يُمسح.
    suspend fun refreshTicks() {
        try {
            val fetched = withContext(Dispatchers.IO) { MarketData.fetchBookTickers() }
            if (fetched.isNotEmpty()) {
                prevTickMid = ticks.mapValues { it.value.mid }
                val merged = HashMap(ticks)
                merged.putAll(fetched)
                ticks = merged
                tickSource = fetched.values.firstOrNull()?.source ?: tickSource
                tickCount += 1
                // دفتر العملة المركزة: كل tick في الوضع الحي، وكل ثالث في الخفيف.
                if (!lightData || tickCount % 3 == 0) {
                    val focus = focusSymbol()
                    try {
                        val depth = withContext(Dispatchers.IO) { MarketData.fetchDepth(focus) }
                        depthBids = depth.first
                        depthAsks = depth.second
                        depthSymbol = focus
                    } catch (e: Exception) {
                        // يبقى الدفتر السابق معروضًا كما هو.
                    }
                }
                accrueBorrow()
                checkExitsLive()
                arenaAccrueBorrow()
                arenaCheckExitsLive()
            }
        } catch (e: Exception) {
            // لا مسح: آخر أسعار حية تبقى مع وقتها في الواجهة.
        }
    }

    // اقتراض البيع المكشوف: 0.03%/يوم من الحجم، يخصم تدريجيًا ويوثق عند الإغلاق.
    private fun accrueBorrow() {
        val now = System.currentTimeMillis()
        var changed = false
        val updated = positions.map { pos ->
            if (pos.direction >= 0) pos
            else {
                val from = if (pos.lastBorrowMs > 0L) pos.lastBorrowMs else pos.entryTime
                val elapsedDays = (now - from).coerceAtLeast(0L) / 86_400_000.0
                val charge = pos.notional * BORROW_DAILY_RATE * elapsedDays
                if (charge > 0.0) {
                    balance -= charge
                    changed = true
                    pos.copy(borrowAccrued = pos.borrowAccrued + charge, lastBorrowMs = now)
                } else pos
            }
        }
        if (changed) {
            positions = updated
            save()
        }
    }

    fun marginReserved(): Double =
        positions.sumOf { if (it.marginReserved > 0.0) it.marginReserved else it.notional }

    fun recordExperiment(kind: String, detail: String) {
        experiments = (experiments + ExperimentEntry(System.currentTimeMillis(), kind, detail))
            .takeLast(200)
    }

    private fun settingsText(): String {
        return "ρ=${fmtNum(corrThreshold, 2)}، حافة=${fmtNum(edgeThresholdBp, 1)}bp، " +
            "مخاطرة=${fmtNum(riskPct, 2)}%، تلقائي=$autoTrade، اتجاه15د=$trendEnabled"
    }

    fun confidenceCards(): List<ConfidenceCard> {
        // مقطع v2.3 الواقعي منفصل عن الكلي حتى لا تختلط العينات.
        val seg = closed.filter { it.segment == SEGMENT_V23 }
        return listOf(
            Stats.confidenceCard(
                "مقطع v2.8 — ظل الاتجاه + زخم أسبوعي",
                closed.filter { it.segment == SEGMENT_V28 }
            ),
            Stats.confidenceCard("اتجاه 15د — مقطع v2.3 واقعي", seg.filter { it.engine == "اتجاه 15د" }),
            Stats.confidenceCard("اتجاه 15د تجريبي — الكلي", closed.filter { it.engine == "اتجاه 15د" }),
            Stats.confidenceCard("Lead-Lag (ظل) — الكلي", closed.filter { it.engine == "Lead-Lag" })
        )
    }

    // تعرض العنقود المترابط بوزن بيتا مقابل BTC، لا عدد مراكز فقط.
    fun betaExposurePct(): Double {
        val eq = equity()
        if (eq <= 0.0) return 0.0
        var exposure = 0.0
        for (pos in positions) {
            val beta = if (pos.symbol == "BTC") 1.0
            else signals.firstOrNull { it.symbol == pos.symbol }?.beta ?: 1.0
            exposure += kotlin.math.abs(pos.direction * pos.notional * beta)
        }
        return exposure / eq * 100.0
    }

    fun drawdownFromPeakPct(): Double {
        if (peakEquity <= 0.0) return 0.0
        return max(0.0, (peakEquity - equity()) / peakEquity * 100.0)
    }

    // سلم تراجع: عند 5% تُنصّف المخاطرة، وعند 10% تتوقف المراكز الجديدة.
    fun effectiveRiskPct(): Double {
        val dd = drawdownFromPeakPct()
        return if (dd >= 5.0) riskPct.coerceIn(0.1, 2.0) / 2.0
        else riskPct.coerceIn(0.1, 2.0)
    }

    fun entryBlockReason(): String? {
        val dd = drawdownFromPeakPct()
        return when {
            dataBreaker.isNotEmpty() -> dataBreaker
            gapBlockEntries -> "انقطاع حديث في التشغيل/البيانات؛ لا صفقات بأثر رجعي هذا التحديث."
            dd >= 10.0 -> "قاطع التراجع: تراجع ${fmtNum(dd, 1)}% من القمة (≥10%)؛ لا مراكز جديدة."
            betaExposurePct() >= 50.0 ->
                "قاطع العنقود: التعرض بوزن بيتا ${fmtNum(betaExposurePct(), 0)}% من الرصيد (حد 50%)."
            else -> null
        }
    }

    fun updateBackgroundEnabled(value: Boolean) {
        backgroundEnabled = value
        prefs.edit().putBoolean("background_enabled", value).apply()
        save()
    }

    fun updateReduceMotion(value: Boolean) {
        reduceMotion = value
        prefs.edit().putBoolean("reduce_motion", value).apply()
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
        return ticks[symbol]?.mid ?: candles[symbol]?.lastOrNull()?.close
    }

    // سعر الخروج الواقعي: بيع الطويل عند bid وشراء المكشوف عند ask.
    fun exitQuote(symbol: String, direction: Int): Double? {
        val tick = ticks[symbol] ?: return candles[symbol]?.lastOrNull()?.close
        return if (direction > 0) tick.bid else tick.ask
    }

    fun unrealized(): Double {
        var sum = 0.0
        for (pos in positions) {
            val price = exitQuote(pos.symbol, pos.direction) ?: pos.entryPrice
            sum += pos.direction * (price - pos.entryPrice) * pos.qty
        }
        return sum
    }

    fun equity(): Double = balance + unrealized()

    fun cashAvailable(): Double {
        return max(0.0, balance - marginReserved())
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

    // تصنيف رفض v2.9: رمز عربي ثابت + عدّاد + آخر أمثلة. قياس فقط.
    fun noteReject(code: String, example: String) {
        when (code) {
            "نبضة ضعيفة" -> rejectImpulse += 1
            "ارتباط ضعيف" -> rejectCorr += 1
            "حافة سالبة" -> rejectEdge += 1
            "قاطع عنقود" -> rejectCluster += 1
            "حد يومي" -> rejectDaily += 1
            "بيانات قديمة" -> rejectStale += 1
            "سيولة/تنفيذ جزئي" -> rejectLiquidity += 1
            "ظل تعليمي" -> rejectShadow += 1
            else -> rejectOther += 1
        }
        lastRejectExamples = (lastRejectExamples +
            "${fmtTime(System.currentTimeMillis())} [$code] $example").takeLast(12)
    }

    fun rejectTotal(): Int = rejectImpulse + rejectCorr + rejectEdge + rejectCluster +
        rejectDaily + rejectStale + rejectLiquidity + rejectShadow + rejectOther

    fun funnelText(): String {
        val b = StringBuilder()
        b.append("سجل الرفض والقمع — قياس حقيقي من المحركات، لا ادعاء\n")
        b.append("قمع: إشارات ممسوحة ${funnelScanned} ← مرشحون ${funnelCandidates} " +
            "← اجتازوا العتبات ${funnelPassed} ← منفذون ${funnelExecuted} / " +
            "مرفوضون ${rejectTotal()}\n")
        b.append("أسباب الرفض: نبضة ضعيفة ${rejectImpulse}، ارتباط ضعيف ${rejectCorr}، " +
            "حافة سالبة ${rejectEdge}، قاطع عنقود ${rejectCluster}، حد يومي ${rejectDaily}، " +
            "بيانات قديمة ${rejectStale}، سيولة/تنفيذ جزئي ${rejectLiquidity}، " +
            "ظل تعليمي ${rejectShadow}، أخرى ${rejectOther}\n")
        if (lastRejectExamples.isNotEmpty()) {
            b.append("آخر أمثلة رفض:\n")
            for (ex in lastRejectExamples.takeLast(8)) b.append(ex).append("\n")
        }
        return b.toString()
    }

    // بطاقة نتيجة لكل وكيل/منافس من الصفقات المغلقة الفعلية.
    fun agentResultCards(): List<AgentResult> {
        fun card(name: String, pnls: List<Double>, fees: Double): AgentResult {
            val wins = pnls.count { it > 0.0 }
            val (low, high) = Stats.wilsonInterval(wins, pnls.size)
            return AgentResult(
                name = name, trades = pnls.size, wins = wins,
                losses = pnls.size - wins, closedPnl = pnls.sum(),
                best = pnls.maxOrNull() ?: 0.0, worst = pnls.minOrNull() ?: 0.0,
                fees = fees, winLowPct = low, winHighPct = high
            )
        }
        val trend = closed.filter { it.engine == "اتجاه 15د" }
        val llMain = closed.filter { it.engine != "اتجاه 15د" }
        return listOf(
            card("اتجاه 15د — حسابك الرئيسي (ظل منذ v2.8)",
                trend.map { it.netPnl }, trend.sumOf { it.feesTotal + it.borrowTotal }),
            card("Lead-Lag — حسابك الرئيسي (ظل تعليمي)",
                llMain.map { it.netPnl }, llMain.sumOf { it.feesTotal + it.borrowTotal }),
            card("Lead-Lag — افتراضي بالحلبة فقط",
                arenaLlClosed.map { it.netPnl },
                arenaLlClosed.sumOf { it.feesTotal + it.borrowTotal }),
            card("زخم أسبوعي بطيء — أسابيع مكتملة (عائد%×10\$)",
                arenaWmWeeklyReturns.map { it * 10.0 }, arenaWmFees),
            card("سلة العملات السبع — احتفاظ (ربح غير مغلق)",
                emptyList(), arenaBasketFees),
            card("نقد بلا تداول", emptyList(), 0.0)
        )
    }

    fun ordersText(): String {
        val b = StringBuilder()
        b.append("سجل الأوامر — منفذ/جزئي/مرفوض/متخطى مع السبب\n")
        b.append("مرسلة ${ordersSent}، منفذة/جزئية ${ordersFilled}، " +
            "مرفوضة ${ordersRejected}، متخطاة ${ordersSkipped}\n")
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        for (o in orders) {
            b.append(fmt.format(Date(o.sentMs))).append(" #").append(o.id)
                .append(" ").append(o.side).append(" ").append(o.symbol)
                .append(" [").append(o.status).append("] مطلوب ")
                .append(fmtMoney(o.requestedNotional)).append(" منفذ ")
                .append(fmtMoney(o.filledNotional)).append(" — ").append(o.note).append("\n")
        }
        if (orders.isEmpty()) b.append("لا أوامر مسجلة بعد.\n")
        return b.toString()
    }

    // أمر متخطى موثق: مرشح اجتاز أو كاد لكن قاطعًا/ظلًا منعه قبل الإرسال.
    fun recordSkippedOrder(symbol: String, side: String, note: String) {
        orderSeq += 1
        val now = System.currentTimeMillis()
        recordOrder(OrderRecord(orderSeq, symbol, side, "متخطى", 0.0, 0.0,
            latestPrice(symbol) ?: 0.0, 0.0, 0.0, 0.0, 0.0, now, now, note))
    }

    // ملخص فحوص ظل Lead-Lag: سطر واحد كل ساعة على الأكثر (v2.1).
    private fun noteShadowCheck() {
        val now = System.currentTimeMillis()
        shadowChecksSinceLog += 1
        if (lastShadowSummaryMs == 0L) {
            lastShadowSummaryMs = now
            shadowChecksSinceLog = 0
            log(
                "وكيل الرفض",
                "Lead-Lag ظل تعليمي: يُراقب ويُشرح ولا يفتح صفقات، لأن تأخر " +
                    "الدقائق لا يجتاز تكاليف 14bp كما أظهرت المعايرة والبحث. " +
                    "منذ v2.1 تُلخّص فحوص الظل كل ساعة بدل سطر كل دقيقة."
            )
            return
        }
        if (now - lastShadowSummaryMs >= 60 * 60_000L) {
            log(
                "وكيل الرفض",
                "Lead-Lag ظل: $shadowChecksSinceLog فحصًا منذ آخر ملخص، لا صفقات " +
                    "(تعليمي). $nearestSignal"
            )
            shadowChecksSinceLog = 0
            lastShadowSummaryMs = now
            flushBreakerSummary()
        }
    }

    // رفض قاطع متكرر لنفس السبب: الأول فورًا، والتكرارات ملخص ساعي
    // مع العدد وأعلى تعرض شوهد. سبب مختلف يُسجل فورًا (v2.1).
    private fun logBreaker(agent: String, text: String) {
        emitLive(agent, text, "breaker")
        val now = System.currentTimeMillis()
        // رفض العنقود يُجمّع عبر العملات والصيغتين (منع/رفض مركز) كمفتاح واحد.
        val key = if (text.contains("التعرض بوزن بيتا")) "cluster"
        else agent + "|" + text.replace(Regex("[0-9]+(\\.[0-9]+)?"), "#")
        val pct = Regex("([0-9]+(\\.[0-9]+)?)%").find(text)
            ?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0
        if (key != breakerKey) {
            flushBreakerSummary()
            breakerKey = key
            breakerAgent = agent
            breakerFirstLogMs = now
            breakerRepeatCount = 0
            breakerMaxPct = pct
            log(agent, text)
            return
        }
        breakerRepeatCount += 1
        if (pct > breakerMaxPct) breakerMaxPct = pct
        if (now - breakerFirstLogMs >= 60 * 60_000L) {
            flushBreakerSummary()
            breakerFirstLogMs = now
        }
    }

    private fun flushBreakerSummary() {
        if (breakerRepeatCount <= 0) return
        val exposure = if (breakerMaxPct > 0.0)
            "، أعلى تعرض بوزن بيتا شوهد ${fmtNum(breakerMaxPct, 0)}% (حد 50%)" else ""
        log(
            breakerAgent.ifEmpty { "قواطع المخاطر" },
            "ملخص رفض متكرر: تكرر الرفض نفسه $breakerRepeatCount مرة إضافية " +
                "منذ آخر سطر$exposure. لا مراكز جديدة فُتحت خلالها من هذا السبب."
        )
        breakerRepeatCount = 0
        breakerMaxPct = 0.0
    }

    // فشل جلب البيانات: الأول فورًا، والتكرارات ملخص ساعي بالعدد،
    // وعند عودة الاتصال سطر استرداد واحد بالعدد الكلي (v2.4).
    private fun logFetchFailure() {
        val now = System.currentTimeMillis()
        if (fetchFailCount == 0) {
            fetchFailFirstMs = now
            fetchFailCount = 1
            log("مراقب الاتصال", "فشل جلب البيانات؛ أُبقيت البيانات السابقة كما هي.")
            return
        }
        fetchFailCount += 1
        if (now - fetchFailFirstMs >= 60 * 60_000L) {
            log(
                "مراقب الاتصال",
                "ملخص فشل جلب: $fetchFailCount محاولة فاشلة منذ آخر سطر؛ " +
                    "البيانات السابقة محفوظة ولم تُمسح."
            )
            fetchFailCount = 0
            fetchFailFirstMs = 0L
        }
    }

    private fun noteFetchRecovered() {
        if (fetchFailCount > 1) {
            log(
                "مراقب الاتصال",
                "عاد الاتصال بعد $fetchFailCount محاولة جلب فاشلة؛ البيانات محدثة الآن."
            )
        }
        fetchFailCount = 0
        fetchFailFirstMs = 0L
    }


    // ===== الحلبة v2.6 =====
    // تبدأ عند أول تحديث ببيانات كاملة للعملات السبع حتى يتساوى الجميع
    // في لحظة البدء ورأس المال. تعمل داخل refresh/refreshTicks نفسيهما،
    // أي بالخلفية مع خدمة التطبيق، وتُحفظ مع بقية الحالة.
    private fun arenaEvent(text: String) {
        arenaEvents = (arenaEvents + "${fmtTime(System.currentTimeMillis())} $text").takeLast(30)
        emitLive("الحلبة", text, "info")
    }

    private fun resetArenaFields() {
        arenaStartMs = 0L
        arenaBaseEquity = 0.0
        arenaBasketQty = emptyMap()
        arenaBasketFees = 0.0
        arenaLlBalance = 1000.0
        arenaLlPositions = emptyList()
        arenaLlClosed = emptyList()
        arenaLlLiquidated = false
        arenaLlSignalsPassed = 0
        arenaLlBlocked = 0
        arenaEvents = emptyList()
        arenaHistTrend = listOf(1000.0)
        arenaHistLl = listOf(1000.0)
        arenaHistBasket = listOf(1000.0)
        arenaHistCash = listOf(1000.0)
        arenaWmStartedMs = 0L
        arenaWmCash = 1000.0
        arenaWmQty = emptyMap()
        arenaWmFees = 0.0
        arenaWmHist = listOf(1000.0)
        arenaWmLastRebalanceMs = 0L
        arenaWmRebalances = 0
        arenaWmWeeklyReturns = emptyList()
        arenaWmLastRebalanceEquity = 1000.0
        arenaWmSignalText = "بانتظار أول شموع يومية كاملة (31+ يومًا لكل عملة)."
        arenaWmWeightsText = "نقد 100% حتى أول موازنة."
        arenaWmStopped = false
        arenaWmStopReason = ""
        lastWmFetchAttemptMs = 0L
    }

    // إعادة بدء الحلبة وحدها من زرها؛ الحساب الرئيسي لا يُمس أبدًا.
    fun restartArena() {
        resetArenaFields()
        recordExperiment("إعادة بدء الحلبة", "حلبة جديدة من 1000$ لكل منافس عند أول بيانات كاملة؛ الحساب الرئيسي لم يُمس.")
        log("الحلبة", "أُعيد بدء الحلبة يدويًا؛ تبدأ من جديد عند أول بيانات كاملة، والحساب الرئيسي لم يُمس.")
        save()
    }

    private fun arenaInitIfReady() {
        if (arenaStartMs > 0L) return
        val prices = HashMap<String, Double>()
        for (sym in SYMBOLS) {
            val price = ticks[sym]?.ask ?: candles[sym]?.lastOrNull()?.close
            if (price == null || price <= 0.0) return
            prices[sym] = price
        }
        if (equity() <= 0.0) return
        arenaStartMs = System.currentTimeMillis()
        arenaBaseEquity = equity()
        val leg = 1000.0 / SYMBOLS.size
        arenaBasketQty = prices.mapValues { (_, ask) -> leg * (1.0 - TAKER_FEE_RATE) / ask }
        arenaBasketFees = 1000.0 * TAKER_FEE_RATE
        arenaHistTrend = listOf(1000.0)
        arenaHistLl = listOf(1000.0)
        arenaHistBasket = listOf(arenaBasketEquity())
        arenaHistCash = listOf(1000.0)
        arenaHistWmReset()
        arenaEvent("بدأت الحلبة: خمسة منافسين من 1000$ على نفس البيانات الحية")
        log(
            "الحلبة",
            "بدأت الحلبة من 1000$ لكل منافس: اتجاه 15د فعلي مُطبّع من رصيد رئيسي " +
                "${fmtMoney(arenaBaseEquity)}، Lead-Lag افتراضي داخل الحلبة فقط، " +
                "سلة سبع عملات متساوية عند ask مع رسم taker، ونقد."
        )
    }

    fun arenaTrendEquity(): Double =
        if (arenaBaseEquity > 0.0) 1000.0 * equity() / arenaBaseEquity else 1000.0

    fun arenaBasketEquity(): Double {
        if (arenaBasketQty.isEmpty()) return 1000.0
        var sum = 0.0
        for ((sym, qty) in arenaBasketQty) {
            val price = exitQuote(sym, 1) ?: continue
            sum += qty * price
        }
        return sum
    }

    fun arenaLlEquity(): Double {
        var sum = arenaLlBalance
        for (pos in arenaLlPositions) {
            val price = exitQuote(pos.symbol, pos.direction) ?: pos.entryPrice
            sum += pos.direction * (price - pos.entryPrice) * pos.qty
        }
        return sum
    }

    private fun arenaStep(newMinuteCandle: Boolean) {
        arenaInitIfReady()
        if (arenaStartMs == 0L) return
        arenaAccrueBorrow()
        arenaCheckExits()
        if (newMinuteCandle) arenaEvaluateLlEntries()
        if (!arenaLlLiquidated && arenaLlEquity() <= 0.0) {
            for (pos in arenaLlPositions.toList()) {
                val price = exitQuote(pos.symbol, pos.direction) ?: pos.entryPrice
                arenaClosePosition(pos, price, "تصفية الحلبة")
            }
            arenaLlLiquidated = true
            arenaEvent("صُفّي Lead-Lag الافتراضي في الحلبة (رصيد صفر أو أقل)")
            log("الحلبة", "صُفّي منافس Lead-Lag الافتراضي داخل الحلبة؛ لا دخول جديد له. الحساب الرئيسي لم يتأثر.")
        }
        arenaHistTrend = (arenaHistTrend + arenaTrendEquity()).takeLast(1440)
        arenaHistLl = (arenaHistLl + max(0.0, arenaLlEquity())).takeLast(1440)
        arenaHistBasket = (arenaHistBasket + arenaBasketEquity()).takeLast(1440)
        arenaHistCash = (arenaHistCash + 1000.0).takeLast(1440)
        arenaHistWmAppend()
        arenaWmDrawdownKillCheck()
    }

    private fun arenaHistWmReset() {
        if (arenaWmStartedMs == 0L) arenaWmHist = listOf(1000.0)
    }

    private fun arenaHistWmAppend() {
        arenaWmHist = (arenaWmHist + arenaWmEquity()).takeLast(1440)
    }

    fun arenaWmEquity(): Double {
        if (arenaWmStartedMs == 0L) return 1000.0
        var sum = arenaWmCash
        for ((sym, qty) in arenaWmQty) {
            val price = exitQuote(sym, 1) ?: continue
            sum += qty * price
        }
        return sum
    }

    // معيار إيقاف مسجل مسبقًا: أقصى تراجع 15% من القمة يوقف الزخم
    // الأسبوعي ويحوّله نقدًا بتكاليف واقعية، ولا عودة تلقائية.
    private fun arenaWmDrawdownKillCheck() {
        if (arenaWmStartedMs == 0L || arenaWmStopped) return
        val eq = arenaWmEquity()
        val (_, _, dd) = arenaPeakAndDrawdown(arenaWmHist, eq)
        if (dd >= 15.0) {
            arenaWmSellAll("أقصى تراجع ${fmtNum(dd, 1)}% بلغ حد الإيقاف المسجل 15%")
        }
    }

    private fun arenaWmSellAll(reason: String) {
        var fees = 0.0
        val newQty = HashMap(arenaWmQty)
        for ((sym, qty) in arenaWmQty) {
            if (qty <= 0.0) continue
            val bid = ticks[sym]?.bid ?: exitQuote(sym, 1) ?: continue
            val exec = bid * (1.0 - 5.0 / 10000.0)
            val gross = qty * exec
            val fee = gross * TAKER_FEE_RATE
            arenaWmCash += gross - fee
            fees += fee + qty * bid * 5.0 / 10000.0
            newQty[sym] = 0.0
        }
        arenaWmQty = newQty.filterValues { it > 0.0 }
        arenaWmFees += fees
        arenaWmStopped = true
        arenaWmStopReason = reason
        arenaWmWeightsText = "نقد 100% — موقوف بمعيار إيقاف مسجل مسبقًا."
        arenaEvent("أُوقف الزخم الأسبوعي: $reason — حُوّل نقدًا")
        log(
            "حلبة زخم أسبوعي",
            "أُوقف منافس الزخم الأسبوعي بمعيار إيقاف مسجل مسبقًا: $reason. " +
                "بِيعت المراكز عند bid مع انزلاق 5bp ورسم taker 0.10%، " +
                "والرصيد الآن ${fmtMoney(arenaWmEquity())}. لا عودة تلقائية؛ " +
                "إعادة بدء الحلبة وحدها تعيده. الحساب الرئيسي لم يتأثر."
        )
        save()
    }

    // زخم أسبوعي بطيء v2.8 — معايير مسجلة مسبقًا قبل أي نتيجة:
    // شموع يومية مغلقة، تأهيل: عائد 28 يومًا >0 وعائد 14 يومًا >0
    // والسعر فوق متوسط 30 يومًا (فلتر اتجاه شهري). أوزان متساوية
    // للمؤهلين بسقف 40% للعملة والباقي نقد؛ لا مؤهل = نقد كامل.
    // إعادة موازنة كل 7 أيام فقط، بتكاليف رسم taker 0.10% + انزلاق
    // 5bp على الجزء المتداول فقط. إيقاف: تراجع 15%، أو بعد 12 أسبوعًا
    // مكتملًا حد فترة ثقة متوسط العائد الأسبوعي الأعلى تحت الصفر.
    suspend fun arenaWeeklyStep() {
        if (arenaStartMs == 0L || arenaWmStopped) return
        val now = System.currentTimeMillis()
        val due = arenaWmStartedMs == 0L ||
            now - arenaWmLastRebalanceMs >= 7L * 86_400_000L
        if (!due) return
        if (now - lastWmFetchAttemptMs < 3_600_000L) return
        lastWmFetchAttemptMs = now
        val fetched = try {
            coroutineScope {
                SYMBOLS.map { sym ->
                    async(Dispatchers.IO) {
                        try {
                            sym to MarketData.fetchCandlesInterval(sym, "1d", 60)
                        } catch (e: Exception) {
                            sym to null
                        }
                    }
                }.map { it.await() }
            }
        } catch (e: Exception) {
            return
        }
        val daily = HashMap<String, List<Candle>>()
        for ((sym, list) in fetched) {
            if (list == null || list.size < 31) {
                arenaWmSignalText =
                    "بيانات يومية غير كاملة بعد ($sym)؛ يبقى نقدًا ويعيد المحاولة بعد ساعة."
                return
            }
            daily[sym] = list
        }
        if (arenaWmStartedMs == 0L) {
            arenaWmStartedMs = now
            arenaWmCash = 1000.0
            arenaWmQty = emptyMap()
            arenaWmHist = listOf(1000.0)
            arenaWmLastRebalanceEquity = 1000.0
            arenaEvent("بدأ الزخم الأسبوعي من 1000$ عند أول شموع يومية كاملة")
            log(
                "حلبة زخم أسبوعي",
                "بدأ منافس الزخم الأسبوعي البطيء من 1000\$ عند أول شموع يومية كاملة " +
                    "(31+ يومًا لكل عملة، Binance Vision واحتياطي Coinbase بلا مفتاح). " +
                    "تجريبي بلا حافة مثبتة، ومعاييره وإيقافه معلنة في الحلبة."
            )
        } else {
            val eqNow = arenaWmEquity()
            if (arenaWmLastRebalanceEquity > 0.0) {
                val weekRet = (eqNow / arenaWmLastRebalanceEquity - 1.0) * 100.0
                arenaWmWeeklyReturns = (arenaWmWeeklyReturns + weekRet).takeLast(260)
            }
            arenaWmLastRebalanceEquity = eqNow
            if (arenaWmWeeklyReturns.size >= 12) {
                val n = arenaWmWeeklyReturns.size
                val mean = arenaWmWeeklyReturns.average()
                var varSum = 0.0
                for (r in arenaWmWeeklyReturns) varSum += (r - mean) * (r - mean)
                val sd = kotlin.math.sqrt(varSum / max(1, n - 1))
                val upper = mean + 1.96 * sd / kotlin.math.sqrt(n.toDouble())
                if (upper < 0.0) {
                    arenaWmSellAll(
                        "بعد $n أسبوعًا حد فترة ثقة متوسط العائد الأسبوعي الأعلى " +
                            "${fmtNum(upper, 2)}% تحت الصفر"
                    )
                    return
                }
            }
        }
        val qualified = ArrayList<String>()
        val signalParts = ArrayList<String>()
        for (sym in SYMBOLS) {
            val closes = daily[sym]!!.map { it.close }
            val last = closes.last()
            val ret14 = (last / closes[closes.size - 15] - 1.0) * 100.0
            val ret28 = (last / closes[closes.size - 29] - 1.0) * 100.0
            val sma30 = closes.takeLast(30).average()
            val ok = ret28 > 0.0 && ret14 > 0.0 && last > sma30
            if (ok) qualified.add(sym)
            signalParts.add(
                "$sym زخم28 ${fmtNum(ret28, 1)}%/14 ${fmtNum(ret14, 1)}%" +
                    if (ok) " ✓" else ""
            )
        }
        arenaWmSignalText = signalParts.joinToString("، ")
        val weight = if (qualified.isEmpty()) 0.0
        else min(0.40, 1.0 / qualified.size)
        val eq = arenaWmEquity()
        var fees = 0.0
        val newQty = HashMap(arenaWmQty)
        // البيع أولًا لتمويل الشراء، ثم الشراء عند ask.
        for (sym in SYMBOLS) {
            val qty = newQty[sym] ?: 0.0
            if (qty <= 0.0) continue
            val bid = ticks[sym]?.bid ?: exitQuote(sym, 1) ?: continue
            val target = if (sym in qualified) eq * weight else 0.0
            val currentValue = qty * bid
            if (currentValue - target > 1.0) {
                val sellQty = min(qty, (currentValue - target) / bid)
                val exec = bid * (1.0 - 5.0 / 10000.0)
                val gross = sellQty * exec
                val fee = gross * TAKER_FEE_RATE
                arenaWmCash += gross - fee
                fees += fee + sellQty * bid * 5.0 / 10000.0
                newQty[sym] = qty - sellQty
            }
        }
        for (sym in qualified) {
            val ask = ticks[sym]?.ask ?: candles[sym]?.lastOrNull()?.close ?: continue
            val bid = ticks[sym]?.bid ?: ask
            val currentValue = (newQty[sym] ?: 0.0) * bid
            val delta = eq * weight - currentValue
            if (delta > 1.0) {
                val spend = min(delta, max(0.0, arenaWmCash))
                if (spend <= 1.0) continue
                val exec = ask * (1.0 + 5.0 / 10000.0)
                val fee = spend * TAKER_FEE_RATE
                val addQty = (spend - fee) / exec
                arenaWmCash -= spend
                fees += fee + spend * 5.0 / 10000.0
                newQty[sym] = (newQty[sym] ?: 0.0) + addQty
            }
        }
        arenaWmQty = newQty.filterValues { it > 0.0 }
        arenaWmFees += fees
        arenaWmRebalances += 1
        arenaWmLastRebalanceMs = now
        arenaWmLastRebalanceEquity = arenaWmEquity()
        arenaWmWeightsText = if (qualified.isEmpty()) {
            "نقد 100% — لا عملة اجتازت زخم 28/14 يومًا وفلتر متوسط 30 يومًا."
        } else {
            qualified.joinToString("، ") { "$it ${fmtNum(weight * 100, 0)}%" } +
                "، نقد ${fmtNum((1.0 - weight * qualified.size) * 100, 0)}%"
        }
        arenaEvent("موازنة زخم أسبوعي #${arenaWmRebalances}: ${arenaWmWeightsText}")
        log(
            "حلبة زخم أسبوعي",
            "إعادة موازنة أسبوعية #${arenaWmRebalances} بمعايير مسجلة مسبقًا: " +
                "$arenaWmSignalText. الأوزان: $arenaWmWeightsText. تكاليف الموازنة " +
                "${fmtMoney(fees)} (رسم taker 0.10% + انزلاق 5bp على المتداول فقط)، " +
                "الرصيد ${fmtMoney(arenaWmEquity())}. تجريبي بلا حافة مثبتة؛ " +
                "الموازنة التالية بعد 7 أيام. الحساب الرئيسي لم يتأثر."
        )
        save()
    }

    private fun arenaAccrueBorrow() {
        val now = System.currentTimeMillis()
        var changed = false
        val updated = arenaLlPositions.map { pos ->
            if (pos.direction >= 0) pos
            else {
                val from = if (pos.lastBorrowMs > 0L) pos.lastBorrowMs else pos.entryTime
                val elapsedDays = (now - from).coerceAtLeast(0L) / 86_400_000.0
                val charge = pos.notional * BORROW_DAILY_RATE * elapsedDays
                if (charge > 0.0) {
                    arenaLlBalance -= charge
                    changed = true
                    pos.copy(borrowAccrued = pos.borrowAccrued + charge, lastBorrowMs = now)
                } else pos
            }
        }
        if (changed) arenaLlPositions = updated
    }

    private fun arenaCheckExits() {
        val now = System.currentTimeMillis()
        for (pos in arenaLlPositions.toList()) {
            val candle = candles[pos.symbol]?.lastOrNull()
            val quote = exitQuote(pos.symbol, pos.direction)
            if (candle == null && quote == null) continue
            val high = candle?.high ?: quote!!
            val low = candle?.low ?: quote!!
            val open = candle?.open ?: quote!!
            val hitStop = if (pos.direction > 0) low <= pos.stopPrice else high >= pos.stopPrice
            val hitTake = if (pos.direction > 0) high >= pos.takePrice else low <= pos.takePrice
            when {
                hitStop -> {
                    val gap = if (pos.direction > 0) open < pos.stopPrice else open > pos.stopPrice
                    arenaClosePosition(pos, if (gap) open else pos.stopPrice,
                        if (gap) "وقف خسارة (فجوة سعرية)" else "وقف خسارة")
                }
                hitTake -> arenaClosePosition(pos, pos.takePrice, "جني ربح")
                now >= pos.expiryTime -> arenaClosePosition(pos, quote ?: pos.entryPrice, "وقف زمني")
            }
        }
    }

    // خروج حي بين الدقائق لمراكز Lead-Lag الافتراضية عند bid/ask.
    private fun arenaCheckExitsLive() {
        if (arenaStartMs == 0L) return
        for (pos in arenaLlPositions.toList()) {
            val tick = ticks[pos.symbol] ?: continue
            val quote = if (pos.direction > 0) tick.bid else tick.ask
            val hitStop = if (pos.direction > 0) quote <= pos.stopPrice else quote >= pos.stopPrice
            val hitTake = if (pos.direction > 0) quote >= pos.takePrice else quote <= pos.takePrice
            when {
                hitStop -> arenaClosePosition(pos, pos.stopPrice, "وقف خسارة")
                hitTake -> arenaClosePosition(pos, pos.takePrice, "جني ربح")
            }
        }
    }

    private fun arenaClosePosition(pos: ArenaPosition, rawPrice: Double, reason: String) {
        val current = arenaLlPositions.firstOrNull {
            it.symbol == pos.symbol && it.entryTime == pos.entryTime
        } ?: return
        arenaLlPositions = arenaLlPositions.filterNot {
            it.symbol == current.symbol && it.entryTime == current.entryTime
        }
        val tick = ticks[current.symbol]
        val bid = tick?.bid ?: rawPrice * 0.9999
        val ask = tick?.ask ?: rawPrice * 1.0001
        val mid = tick?.mid ?: rawPrice
        val spreadBp = if (mid > 0.0) (ask - bid) / mid * 10000.0 else 0.0
        val slipBp = (1.5 + spreadBp * 0.5).coerceIn(1.0, 40.0)
        val isStop = reason.contains("وقف خسارة")
        val base = if (current.direction > 0) {
            if (isStop) min(bid, rawPrice) else bid
        } else {
            if (isStop) max(ask, rawPrice) else ask
        }
        val exitExec = roundPrice(base * (1.0 - current.direction * slipBp / 10000.0))
        val gross = current.direction * (exitExec - current.entryPrice) * current.qty
        val exitFee = exitExec * current.qty * TAKER_FEE_RATE
        arenaLlBalance += gross - exitFee
        val net = gross - current.entryFee - exitFee - current.borrowAccrued
        arenaLlClosed = (arenaLlClosed + ArenaTrade(
            symbol = current.symbol, direction = current.direction, netPnl = net,
            notional = current.notional, entryTime = current.entryTime,
            exitTime = System.currentTimeMillis(), exitReason = reason,
            feesTotal = current.entryFee + exitFee,
            borrowTotal = current.borrowAccrued, slipBp = slipBp
        )).takeLast(500)
        val dirText = if (current.direction > 0) "شراء" else "بيع مكشوف"
        arenaEvent("Lead-Lag افتراضي: أُغلق $dirText ${current.symbol} ($reason) صافي ${fmtMoney(net)}")
        log(
            "حلبة Lead-Lag",
            "أُغلق مركز افتراضي $dirText ${current.symbol} داخل الحلبة فقط بسبب: $reason. " +
                "دخول ${fmtPrice(current.entryPrice)} ← خروج ${fmtPrice(exitExec)}، " +
                "رسوم ${fmtMoney(current.entryFee + exitFee)}، صافي ${fmtMoney(net)}. " +
                "الحساب الرئيسي لم يتأثر."
        )
        save()
    }

    // دخول Lead-Lag الافتراضي: نفس عتبات الظل (نبضة/ارتباط/حافة/تقلب/
    // احتمال عادل) لكن التنفيذ ورقي داخل محفظة الحلبة المنفصلة فقط،
    // بتنفيذ واقعي v2.3. زر الإيقاف الفوري وقاطع البيانات يوقفانه.
    private fun arenaEvaluateLlEntries() {
        if (arenaLlLiquidated || killSwitch) return
        if (dataBreaker.isNotEmpty() || gapBlockEntries) return
        val impulse = signals.firstOrNull()?.impulseBp ?: 0.0
        if (abs(impulse) < 4.0) return
        if (arenaLlPositions.size >= 3) return
        for (sig in signals) {
            val passes = sig.direction != 0 &&
                arenaLlPositions.none { it.symbol == sig.symbol } &&
                sig.corr >= corrThreshold &&
                sig.edgeBp >= edgeThresholdBp &&
                sig.volBp <= 80.0 &&
                !(sig.direction > 0 && sig.fair5 < 0.51) &&
                !(sig.direction < 0 && sig.fair5 > 0.49)
            if (!passes) continue
            arenaLlSignalsPassed += 1
            if (arenaOpenLlPosition(sig)) return
            arenaLlBlocked += 1
            return
        }
    }

    private fun arenaOpenLlPosition(sig: LeadLag): Boolean {
        val eq = arenaLlEquity()
        if (eq <= 0.0) return false
        val stopPct = Engine.stopPctFor(sig.volBp)
        var notional = Engine.notionalFor(eq, riskPct.coerceIn(0.1, 2.0), stopPct)
        if (notional < MIN_NOTIONAL) return false
        val candle = candles[sig.symbol]?.lastOrNull()
        val quoteVol = if (candle != null) candle.volume * candle.close else 0.0
        if (quoteVol > 0.0) notional = min(notional, quoteVol * 0.005)
        if (notional < MIN_NOTIONAL) return false
        val reserved = arenaLlPositions.sumOf {
            if (it.direction > 0) it.notional else it.notional * 0.5
        }
        val margin = if (sig.direction > 0) notional else notional * 0.5
        if (margin > max(0.0, arenaLlBalance - reserved)) return false
        val tick = ticks[sig.symbol]
        val refPrice = tick?.mid ?: sig.price
        if (refPrice <= 0.0) return false
        val bid = tick?.bid ?: refPrice * 0.9999
        val ask = tick?.ask ?: refPrice * 1.0001
        val slipBp = slipBpFor(sig.symbol, notional, sig.volBp / 100.0)
        val rawExec = if (sig.direction > 0) ask * (1.0 + slipBp / 10000.0)
        else bid * (1.0 - slipBp / 10000.0)
        val execPrice = roundPrice(rawExec)
        val qty = roundQty(notional / execPrice, execPrice)
        if (qty <= 0.0) return false
        val filled = qty * execPrice
        val fee = filled * TAKER_FEE_RATE
        arenaLlBalance -= fee
        val now = System.currentTimeMillis()
        arenaLlPositions = arenaLlPositions + ArenaPosition(
            symbol = sig.symbol, direction = sig.direction,
            entryPrice = execPrice, qty = qty, notional = filled,
            entryFee = fee, entryTime = now,
            expiryTime = now + 15 * 60_000L,
            stopPrice = roundPrice(execPrice * (1.0 - sig.direction * stopPct)),
            takePrice = roundPrice(execPrice * (1.0 + sig.direction * stopPct * 1.5)),
            slipBp = slipBp, lastBorrowMs = now
        )
        val dirText = if (sig.direction > 0) "شراء" else "بيع مكشوف"
        arenaEvent("Lead-Lag افتراضي: فُتح $dirText ${sig.symbol} ${fmtMoney(filled)} @ ${fmtPrice(execPrice)}")
        log(
            "حلبة Lead-Lag",
            "فُتح مركز افتراضي $dirText ${sig.symbol} داخل الحلبة فقط: نبضة BTC " +
                "${fmtNum(sig.impulseBp, 1)}bp، ρ=${fmtNum(sig.corr, 2)}، حافة " +
                "${fmtNum(sig.edgeBp, 1)}bp، حجم ${fmtMoney(filled)} عند ${fmtPrice(execPrice)} " +
                "(انزلاق ${fmtNum(slipBp, 1)}bp، رسم ${fmtMoney(fee)})، وقف " +
                "${fmtNum(stopPct * 100, 2)}% وهدف 1.5× الوقف وانتهاء 15 دقيقة. " +
                "الحساب الرئيسي لم يتأثر."
        )
        save()
        return true
    }

    private fun arenaPeakAndDrawdown(history: List<Double>, current: Double): Triple<Double, Double, Double> {
        var peak = 1000.0
        var maxDd = 0.0
        for (value in history + current) {
            if (value > peak) peak = value
            if (peak > 0.0) maxDd = max(maxDd, (peak - value) / peak * 100.0)
        }
        val giveback = if (peak > 0.0) max(0.0, (peak - current) / peak * 100.0) else 0.0
        return Triple(peak, giveback, maxDd)
    }

    fun arenaStandings(): List<ArenaRow> {
        val trendEq = arenaTrendEquity()
        val llEq = max(0.0, arenaLlEquity())
        val basketEq = arenaBasketEquity()
        val trendTrades = closed.filter {
            it.engine == "اتجاه 15د" && arenaStartMs > 0L && it.exitTime >= arenaStartMs
        }
        val trendWins = trendTrades.count { it.netPnl > 0.0 }
        val (trendLow, trendHigh) = Stats.wilsonInterval(trendWins, trendTrades.size)
        val llWins = arenaLlClosed.count { it.netPnl > 0.0 }
        val (llLow, llHigh) = Stats.wilsonInterval(llWins, arenaLlClosed.size)
        val (trendPeak, trendGive, trendDd) = arenaPeakAndDrawdown(arenaHistTrend, trendEq)
        val (llPeak, llGive, llDd) = arenaPeakAndDrawdown(arenaHistLl, llEq)
        val (basketPeak, basketGive, basketDd) = arenaPeakAndDrawdown(arenaHistBasket, basketEq)
        val wmEq = arenaWmEquity()
        val wmWins = arenaWmWeeklyReturns.count { it > 0.0 }
        val (wmLow, wmHigh) = Stats.wilsonInterval(wmWins, arenaWmWeeklyReturns.size)
        val (wmPeak, wmGive, wmDd) = arenaPeakAndDrawdown(arenaWmHist, wmEq)

        val breakerBlocks = audit.count {
            arenaStartMs > 0L && it.time >= arenaStartMs &&
                (it.text.contains("قاطع العنقود") || it.text.contains("مُنع مركز"))
        }
        val dailyHaltSeen = dailyHalted || audit.any {
            arenaStartMs > 0L && it.time >= arenaStartMs && it.text.contains("حد الخسارة اليومي 2% أوقف")
        }
        val trendMaxPosPct = if (equity() > 0.0) {
            (positions.maxOfOrNull { it.notional } ?: 0.0) / equity() * 100.0
        } else 0.0
        val llMaxPosPct = if (llEq > 0.0) {
            (arenaLlPositions.maxOfOrNull { it.notional } ?: 0.0) / llEq * 100.0
        } else 0.0
        val basketWeights = arenaBasketQty.mapValues { (sym, qty) ->
            qty * (exitQuote(sym, 1) ?: 0.0)
        }
        val basketTop = basketWeights.maxByOrNull { it.value }
        val basketTopPct = if (basketEq > 0.0 && basketTop != null) {
            basketTop.value / basketEq * 100.0
        } else 0.0

        val trendStatus = when {
            !trendEnabled -> "موقوف بقاطع" to
                "ظل تعليمي — أُوقف بعد 78 صفقة بلا حافة؛ المفتوح يُدار حتى الإغلاق"
            killSwitch -> "موقوف بقاطع" to "زر الإيقاف الفوري مفعّل"
            dailyHalted -> "موقوف بقاطع" to "حد الخسارة اليومي 2%"
            entryBlockReason() != null -> "موقوف بقاطع" to (entryBlockReason() ?: "")
            else -> "نشط" to ""
        }
        val llStatus = when {
            arenaLlLiquidated -> "مصفّى" to "رصيد الحلبة الافتراضي صفر أو أقل"
            killSwitch -> "موقوف بقاطع" to "زر الإيقاف الفوري يوقف دخوله أيضًا"
            dataBreaker.isNotEmpty() -> "موقوف بقاطع" to dataBreaker
            else -> "نشط" to ""
        }

        val rows = listOf(
            ArenaRow(
                id = "trend", name = "اتجاه 15د — حسابك الفعلي",
                desc = if (trendEnabled) "محركك الحالي نفسه، مُطبّعًا لبداية 1000$"
                else "ظل تعليمي — أُوقف بعد 78 صفقة بلا حافة؛ مرآة حسابك مُطبّعة",
                equity = trendEq, returnPct = (trendEq - 1000.0) / 10.0,
                trades = trendTrades.size, wins = trendWins, hasWinRate = true,
                winRatePct = if (trendTrades.isEmpty()) 0.0
                else trendWins * 100.0 / trendTrades.size,
                winLowPct = trendLow, winHighPct = trendHigh,
                peak = trendPeak, givebackPct = trendGive, maxDrawdownPct = trendDd,
                feesPaid = trendTrades.sumOf { it.feesTotal + it.borrowTotal } +
                    positions.sumOf { it.entryFee },
                status = trendStatus.first, statusReason = trendStatus.second,
                tags = listOfNotNull(
                    "أكبر مركز الآن ${fmtNum(trendMaxPosPct, 1)}% من الرصيد",
                    if (breakerBlocks > 0) "منع قاطع ×$breakerBlocks منذ بدء الحلبة" else null,
                    if (dailyHaltSeen) "فعّل الإيقاف اليومي" else null,
                    "بلا رافعة، وقف ATR وهدف ضعف الوقف"
                ),
                history = arenaHistTrend,
                openText = if (positions.isEmpty()) "مراكز مفتوحة: لا شيء"
                else "مراكز مفتوحة: " + positions.joinToString("، ") {
                    "${if (it.direction > 0) "شراء" else "بيع مكشوف"} ${it.symbol} ${fmtMoney(it.notional)}"
                },
                lastTradesText = if (trendTrades.isEmpty()) ""
                else "آخر صفقات: " + trendTrades.takeLast(3).reversed().joinToString("، ") {
                    "${it.symbol} ${fmtMoney(it.netPnl)} (${it.exitReason})"
                },
                closedPnl = trendTrades.sumOf { it.netPnl },
                bestTrade = trendTrades.maxOfOrNull { it.netPnl } ?: 0.0,
                worstTrade = trendTrades.minOfOrNull { it.netPnl } ?: 0.0
            ),
            ArenaRow(
                id = "leadlag", name = "Lead-Lag — افتراضي بالحلبة",
                desc = "محفظة منفصلة داخل الحلبة فقط، لا تمس حسابك الرئيسي",
                equity = llEq, returnPct = (llEq - 1000.0) / 10.0,
                trades = arenaLlClosed.size, wins = llWins, hasWinRate = true,
                winRatePct = if (arenaLlClosed.isEmpty()) 0.0
                else llWins * 100.0 / arenaLlClosed.size,
                winLowPct = llLow, winHighPct = llHigh,
                peak = llPeak, givebackPct = llGive, maxDrawdownPct = llDd,
                feesPaid = arenaLlClosed.sumOf { it.feesTotal + it.borrowTotal } +
                    arenaLlPositions.sumOf { it.entryFee + it.borrowAccrued },
                status = llStatus.first, statusReason = llStatus.second,
                tags = listOfNotNull(
                    "إشارات اجتازت العتبات ×$arenaLlSignalsPassed",
                    if (arenaLlBlocked > 0) "تعذر تنفيذ ×$arenaLlBlocked (حجم/هامش/سيولة)" else null,
                    "أكبر مركز الآن ${fmtNum(llMaxPosPct, 1)}% من رصيده",
                    "تكاليف واقعية قد تتجاوز 14bp المفترضة بالحافة"
                ),
                history = arenaHistLl,
                openText = if (arenaLlPositions.isEmpty()) "مراكز افتراضية مفتوحة: لا شيء"
                else "مراكز افتراضية مفتوحة: " + arenaLlPositions.joinToString("، ") {
                    "${if (it.direction > 0) "شراء" else "بيع مكشوف"} ${it.symbol} ${fmtMoney(it.notional)}"
                },
                lastTradesText = if (arenaLlClosed.isEmpty()) ""
                else "آخر صفقات افتراضية: " + arenaLlClosed.takeLast(3).reversed().joinToString("، ") {
                    "${it.symbol} ${fmtMoney(it.netPnl)} (${it.exitReason})"
                },
                closedPnl = arenaLlClosed.sumOf { it.netPnl },
                bestTrade = arenaLlClosed.maxOfOrNull { it.netPnl } ?: 0.0,
                worstTrade = arenaLlClosed.minOfOrNull { it.netPnl } ?: 0.0
            ),
            ArenaRow(
                id = "basket", name = "سلة العملات السبع",
                desc = "شراء متساوٍ عند البدء واحتفاظ، بلا إعادة موازنة",
                equity = basketEq, returnPct = (basketEq - 1000.0) / 10.0,
                trades = 0, wins = 0, hasWinRate = false,
                winRatePct = 0.0, winLowPct = 0.0, winHighPct = 100.0,
                peak = basketPeak, givebackPct = basketGive, maxDrawdownPct = basketDd,
                feesPaid = arenaBasketFees,
                status = "نشط", statusReason = "",
                tags = listOfNotNull(
                    if (basketTop != null) "أكبر وزن الآن ${basketTop.key} ${fmtNum(basketTopPct, 1)}%" else null,
                    "7 أرجل متساوية عند البدء، قيمة بسعر bid"
                ),
                history = arenaHistBasket,
                openText = "محتفظ بـ: " + SYMBOLS.joinToString("، "),
                lastTradesText = ""
            ),
            ArenaRow(
                id = "weekly", name = "زخم أسبوعي بطيء — تجريبي",
                desc = "زخم 28/14 يومًا + فلتر متوسط 30 يومًا، موازنة أسبوعية، بلا حافة مثبتة",
                equity = wmEq, returnPct = (wmEq - 1000.0) / 10.0,
                trades = arenaWmWeeklyReturns.size, wins = wmWins,
                hasWinRate = arenaWmWeeklyReturns.isNotEmpty(),
                winRatePct = if (arenaWmWeeklyReturns.isEmpty()) 0.0
                else wmWins * 100.0 / arenaWmWeeklyReturns.size,
                winLowPct = wmLow, winHighPct = wmHigh,
                peak = wmPeak, givebackPct = wmGive, maxDrawdownPct = wmDd,
                feesPaid = arenaWmFees,
                status = if (arenaWmStopped) "موقوف بقاطع" else "نشط",
                statusReason = when {
                    arenaWmStopped -> arenaWmStopReason
                    arenaWmStartedMs == 0L -> "بانتظار أول شموع يومية كاملة"
                    else -> "موازنات ${arenaWmRebalances}، التالية بعد 7 أيام من آخر موازنة"
                },
                tags = listOf(
                    "معايير مسجلة مسبقًا: رابحون فقط بسقف 40% والباقي نقد",
                    "إيقاف مسجل: تراجع 15% أو فترة ثقة سالبة بعد 12 أسبوعًا",
                    arenaWmSignalText
                ),
                history = arenaWmHist,
                openText = "الأوزان الآن: $arenaWmWeightsText",
                lastTradesText = if (arenaWmWeeklyReturns.isEmpty()) {
                    "لا أسبوع مكتمل بعد — الحكم بعد عينة أسابيع لا أيام."
                } else {
                    "عوائد الأسابيع المكتملة: " +
                        arenaWmWeeklyReturns.takeLast(4).reversed()
                            .joinToString("، ") { fmtNum(it, 2) + "%" }
                },
                tradesLabel = "أسابيع مكتملة",
                closedPnl = arenaWmWeeklyReturns.sum() * 10.0,
                bestTrade = (arenaWmWeeklyReturns.maxOrNull() ?: 0.0) * 10.0,
                worstTrade = (arenaWmWeeklyReturns.minOrNull() ?: 0.0) * 10.0
            ),
            ArenaRow(
                id = "cash", name = "نقد بلا تداول",
                desc = "مرجع الأمان: لا مخاطرة ولا عائد",
                equity = 1000.0, returnPct = 0.0,
                trades = 0, wins = 0, hasWinRate = false,
                winRatePct = 0.0, winLowPct = 0.0, winHighPct = 100.0,
                peak = 1000.0, givebackPct = 0.0, maxDrawdownPct = 0.0,
                feesPaid = 0.0,
                status = "نشط", statusReason = "خامل عمدًا",
                tags = listOf("يخسر فقط أمام التضخم وتكلفة الفرصة"),
                history = arenaHistCash,
                openText = "مراكز مفتوحة: لا شيء أبدًا",
                lastTradesText = ""
            )
        )
        return rows.sortedByDescending { it.equity }
    }

    fun arenaText(): String {
        val builder = StringBuilder()
        builder.append("الحلبة Arena — خمسة منافسين ورقيين من 1000$ بنفس لحظة البدء\n")
        if (arenaStartMs == 0L) {
            builder.append("لم تبدأ بعد (بانتظار أول بيانات كاملة).\n")
            return builder.toString()
        }
        for ((index, row) in arenaStandings().withIndex()) {
            builder.append("#").append(index + 1).append(" ").append(row.name)
                .append(": ").append(fmtMoney(row.equity))
                .append(" (").append(fmtNum(row.returnPct, 2)).append("%)، ").append(row.tradesLabel).append(" ")
                .append(row.trades).append("، فوز ").append(fmtNum(row.winRatePct, 1))
                .append("% ويلسون [").append(fmtNum(row.winLowPct, 1)).append("، ")
                .append(fmtNum(row.winHighPct, 1)).append("]، أعلى رصيد ")
                .append(fmtMoney(row.peak)).append("، تراجع من القمة ")
                .append(fmtNum(row.givebackPct, 2)).append("%، أقصى تراجع ")
                .append(fmtNum(row.maxDrawdownPct, 2)).append("%، رسوم ")
                .append(fmtMoney(row.feesPaid)).append("، الحالة ").append(row.status)
                .append("\n")
        }
        return builder.toString()
    }

    // ملخص يوم واحد من الصفقات المغلقة فيه (v2.1، عرض فقط).
    private fun daySummaryText(day: String): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val todays = closed.filter { fmt.format(Date(it.exitTime)) == day }
        val net = todays.sumOf { it.netPnl }
        return "صفقات مغلقة ${todays.size}، صافيها ${fmtMoney(net)}"
    }

    suspend fun refresh() {
        if (!refreshGuard.compareAndSet(false, true)) return
        loading = true
        val fetchStartMs = System.currentTimeMillis()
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
                logFetchFailure()
                save()
                return
            }
            fetchLatencyMs = System.currentTimeMillis() - fetchStartMs
            noteFetchRecovered()
            val merged = HashMap(candles)
            for ((sym, list) in ok) {
                if (list != null) merged[sym] = list
            }
            candles = merged
            signals = Engine.analyze(merged)
            val nowMs = System.currentTimeMillis()
            gapBlockEntries = lastUpdate > 0L && nowMs - lastUpdate > 5 * 60_000L
            if (gapBlockEntries) {
                log(
                    "قاطع البيانات",
                    "فجوة تشغيل/بيانات أطول من 5 دقائق؛ لن تُفتح صفقات بأثر رجعي " +
                        "في هذا التحديث، والمراكز المفتوحة تُدار فقط."
                )
            }
            // قاطع بيانات: قدم آخر شمعة BTC أو نقص العملات أو فجوة شموع.
            val btcList = merged["BTC"]
            val btcAgeMin = if (btcList.isNullOrEmpty()) Long.MAX_VALUE
            else (nowMs - (btcList.last().time + 60_000L)) / 60_000L
            var gapFound = false
            if (!btcList.isNullOrEmpty() && btcList.size >= 3) {
                val tail = btcList.takeLast(5)
                for (i in 1 until tail.size) {
                    if (tail[i].time - tail[i - 1].time > 120_000L) gapFound = true
                }
            }
            dataBreaker = when {
                ok.size < SYMBOLS.size ->
                    "قاطع البيانات: وصلت ${ok.size} من ${SYMBOLS.size} عملات؛ لا مراكز جديدة حتى تكتمل البيانات."
                btcAgeMin > 5L ->
                    "قاطع البيانات: آخر شمعة BTC مغلقة عمرها $btcAgeMin دقيقة؛ لا مراكز جديدة."
                gapFound ->
                    "قاطع البيانات: فجوة في شموع BTC الأخيرة؛ لا مراكز جديدة هذا التحديث."
                else -> ""
            }
            lastUpdate = nowMs
            if (equity() > peakEquity) peakEquity = equity()
            status = if (ok.size == SYMBOLS.size) {
                "متصل — بيانات حية عامة (Binance Vision، واحتياطي Coinbase) بلا مفتاح."
            } else {
                "اتصال جزئي: وصلت ${ok.size} من ${SYMBOLS.size} عملات؛ الباقي من البيانات السابقة."
            }
            refreshTicks()
            rollDayIfNeeded()
            checkExits()
            checkDailyHalt()
            val btcTime = merged["BTC"]?.lastOrNull()?.time ?: 0L
            val newMinuteCandle = btcTime != 0L && btcTime != lastEvaluatedCandleTime
            if (newMinuteCandle) {
                lastEvaluatedCandleTime = btcTime
                evaluateEntries()
            }
            refreshTrendIfStale()
            val trendTime = trendSignals.firstOrNull()?.candleTime ?: 0L
            if (trendTime != 0L && trendTime != lastTrendCandleTime) {
                lastTrendCandleTime = trendTime
                evaluateTrendEntries()
            }
            arenaStep(newMinuteCandle)
            arenaWeeklyStep()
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
            flushBreakerSummary()
            log(
                "ملخص يومي",
                "ملخص $dayKey: رصيد بداية اليوم ${fmtMoney(dayStartEquity)}، " +
                    "الرصيد الآن ${fmtMoney(equity())}، ${daySummaryText(dayKey)}" +
                    if (dailyHalted) "، وفعّل حد الخسارة اليومي 2%." else "."
            )
            dayKey = today
            dayStartEquity = equity()
            dailyHalted = false
            log("مراقب الرصيد", "يوم جديد: رصيد بداية اليوم ${fmtMoney(dayStartEquity)} وحد الخسارة اليومي 2%.")
        }
    }

    private fun checkDailyHalt() {
        if (!dailyHalted && dayStartEquity > 0.0 && equity() <= dayStartEquity * 0.98) {
            dailyHalted = true
            flushBreakerSummary()
            log(
                "مراقب الرصيد",
                "توقف التداول الورقي لهذا اليوم: بلغ التراجع حد الخسارة اليومي 2% " +
                    "(${fmtMoney(equity())} مقابل بداية ${fmtMoney(dayStartEquity)})."
            )
            log(
                "ملخص يومي",
                "ملخص $dayKey حتى الإيقاف: بداية ${fmtMoney(dayStartEquity)}، " +
                    "الآن ${fmtMoney(equity())}، ${daySummaryText(dayKey)}، " +
                    "وفعّل حد الخسارة اليومي 2%."
            )
            emitLive("مراقب الرصيد", "حد الخسارة اليومي 2% أوقف التداول اليوم", "breaker")
            notifyEvent(
                "توقف التداول الورقي اليوم",
                "بلغ التراجع حد الخسارة اليومي 2% (${fmtMoney(equity())})."
            )
        }
    }

    // خروج داخل الشمعة: أعلى/أدنى آخر شمعة دقيقة، وعند لمس الوقف والهدف
    // معًا يُفترض الوقف أولًا (محافظ)، وعند فجوة سعرية التنفيذ عند الفتح الأسوأ.
    private fun checkExits() {
        val now = System.currentTimeMillis()
        for (pos in positions.toList()) {
            val candle = candles[pos.symbol]?.lastOrNull()
            val quote = exitQuote(pos.symbol, pos.direction)
            if (candle == null && quote == null) continue
            val high = candle?.high ?: quote!!
            val low = candle?.low ?: quote!!
            val open = candle?.open ?: quote!!
            val hitStop = if (pos.direction > 0) low <= pos.stopPrice else high >= pos.stopPrice
            val hitTake = if (pos.direction > 0) high >= pos.takePrice else low <= pos.takePrice
            when {
                hitStop -> {
                    val gap = if (pos.direction > 0) open < pos.stopPrice else open > pos.stopPrice
                    closePosition(pos, if (gap) open else pos.stopPrice,
                        if (gap) "وقف خسارة (فجوة سعرية)" else "وقف خسارة")
                }
                hitTake -> closePosition(pos, pos.takePrice, "جني ربح")
                now >= pos.expiryTime -> closePosition(pos, quote ?: pos.entryPrice, "وقف زمني")
            }
        }
    }

    // خروج حي بين الدقائق عند bid/ask الفعلي.
    private fun checkExitsLive() {
        for (pos in positions.toList()) {
            val tick = ticks[pos.symbol] ?: continue
            val quote = if (pos.direction > 0) tick.bid else tick.ask
            val hitStop = if (pos.direction > 0) quote <= pos.stopPrice else quote >= pos.stopPrice
            val hitTake = if (pos.direction > 0) quote >= pos.takePrice else quote <= pos.takePrice
            when {
                hitStop -> closePosition(pos, pos.stopPrice, "وقف خسارة")
                hitTake -> closePosition(pos, pos.takePrice, "جني ربح")
            }
        }
    }

    // انزلاق متغير: أساس + تقلب + أثر حجم الأمر في سيولة الشمعة.
    private fun slipBpFor(symbol: String, notional: Double, atrPct: Double): Double {
        val candle = candles[symbol]?.lastOrNull()
        val quoteVol = if (candle != null) candle.volume * candle.close else 0.0
        val impactBp = if (quoteVol > 0.0) min(15.0, notional / quoteVol * 10000.0 * 0.25) else 5.0
        return (1.5 + atrPct * 8.0 + impactBp).coerceIn(1.0, 40.0)
    }

    private fun roundPrice(price: Double): Double {
        val tick = when {
            price >= 1000.0 -> 0.01
            price >= 10.0 -> 0.001
            price >= 1.0 -> 0.0001
            else -> 0.00001
        }
        return kotlin.math.round(price / tick) * tick
    }

    private fun roundQty(qty: Double, price: Double): Double {
        val step = when {
            price >= 1000.0 -> 0.00001
            price >= 10.0 -> 0.0001
            else -> 0.001
        }
        return kotlin.math.floor(qty / step) * step
    }

    private fun recordOrder(order: OrderRecord) {
        orders = (orders + order).takeLast(200)
        when (order.status) {
            "متخطى" -> ordersSkipped += 1
            "مرفوض", "منتهٍ" -> { ordersSent += 1; ordersRejected += 1 }
            else -> { ordersSent += 1; ordersFilled += 1 }
        }
    }

    // تنفيذ فتح واقعي: أمر بحالة وتأخير محاكى، عند ask/bid، انزلاق متغير،
    // رسم taker، تنفيذ جزئي بسقف سيولة، هامش محجوز، ورفض موثق.
    private fun executeOpen(
        engine: String, symbol: String, direction: Int, notionalReq: Double,
        stopPct: Double, takeMult: Double, expiryMin: Long, reason: String, atrPct: Double
    ): Boolean {
        val sentMs = System.currentTimeMillis()
        val latencyMs = 180L + (sentMs % 420L)
        orderSeq += 1
        val orderId = orderSeq
        val side = if (direction > 0) "شراء" else "بيع مكشوف"
        val tick = ticks[symbol]
        val refPrice = tick?.mid ?: latestPrice(symbol) ?: 0.0
        fun reject(note: String): Boolean {
            recordOrder(OrderRecord(orderId, symbol, side, "مرفوض", notionalReq, 0.0,
                refPrice, 0.0, tick?.spreadBp ?: 0.0, 0.0, 0.0, sentMs, sentMs + latencyMs, note))
            noteReject(
                if (note.contains("سيولة") || note.contains("هامش") ||
                    note.contains("الحد الأدنى") || note.contains("الكمية")
                ) "سيولة/تنفيذ جزئي" else if (note.contains("لا سعر")) "بيانات قديمة" else "أخرى",
                "أمر $side $symbol مرفوض: $note"
            )
            emitLive("المنفّذ الورقي", "أمر $side $symbol مرفوض: $note", "reject")
            log("المنفّذ الورقي", "رُفض أمر $side $symbol (${fmtMoney(notionalReq)}): $note")
            save()
            return false
        }
        if (refPrice <= 0.0) return reject("لا سعر حي متاح")
        if (notionalReq < MIN_NOTIONAL) return reject("دون الحد الأدنى ${fmtMoney(MIN_NOTIONAL)}")
        // سقف سيولة: لا أكثر من 0.5% من قيمة آخر شمعة دقيقة؛ الباقي يُلغى.
        val candle = candles[symbol]?.lastOrNull()
        val quoteVol = if (candle != null) candle.volume * candle.close else 0.0
        val liquidityCap = if (quoteVol > 0.0) quoteVol * 0.005 else notionalReq
        var filled = min(notionalReq, liquidityCap)
        val partial = filled < notionalReq - 0.01
        if (filled < MIN_NOTIONAL) return reject("سيولة الشمعة لا تكفي للحد الأدنى")
        val margin = if (direction > 0) filled else filled * 0.5
        if (margin > cashAvailable()) {
            return reject("هامش مطلوب ${fmtMoney(margin)} فوق المتاح ${fmtMoney(cashAvailable())}")
        }
        val bid = tick?.bid ?: refPrice * 0.9999
        val ask = tick?.ask ?: refPrice * 1.0001
        val spreadBp = if (refPrice > 0.0) (ask - bid) / refPrice * 10000.0 else 0.0
        val slipBp = slipBpFor(symbol, filled, atrPct)
        val rawExec = if (direction > 0) ask * (1.0 + slipBp / 10000.0)
        else bid * (1.0 - slipBp / 10000.0)
        val execPrice = roundPrice(rawExec)
        val qty = roundQty(filled / execPrice, execPrice)
        if (qty <= 0.0) return reject("الكمية بعد التقريب صفر")
        filled = qty * execPrice
        val fee = filled * TAKER_FEE_RATE
        balance -= fee
        val now = sentMs + latencyMs
        val fullReason = reason + " تنفيذ واقعي: مرجعي ${fmtPrice(refPrice)}، bid ${fmtPrice(bid)}، " +
            "ask ${fmtPrice(ask)}، سبريد ${fmtNum(spreadBp, 1)}bp، انزلاق ${fmtNum(slipBp, 1)}bp، " +
            "رسم taker ${fmtMoney(fee)}، تأخير محاكى ${latencyMs}ms" +
            if (partial) "، تنفيذ جزئي ${fmtMoney(filled)} من ${fmtMoney(notionalReq)} والباقي أُلغي لسيولة الشمعة." else "."
        positions = positions + Position(
            engine = engine, symbol = symbol, direction = direction,
            entryPrice = execPrice, qty = qty, notional = filled, entryFee = fee,
            entryTime = now, expiryTime = now + expiryMin * 60_000L,
            stopPrice = roundPrice(execPrice * (1.0 - direction * stopPct)),
            takePrice = roundPrice(execPrice * (1.0 + direction * stopPct * takeMult)),
            reason = fullReason, segment = activeSegment, refPrice = refPrice,
            bid = bid, ask = ask, spreadBp = spreadBp, slipBp = slipBp,
            marginReserved = if (direction > 0) filled else filled * 0.5,
            lastBorrowMs = now
        )
        funnelExecuted += 1
        if (partial) noteReject("سيولة/تنفيذ جزئي",
            "أمر $side $symbol جزئي ${fmtMoney(filled)} من ${fmtMoney(notionalReq)}: سقف سيولة الشمعة")
        recordOrder(OrderRecord(orderId, symbol, side, if (partial) "جزئي" else "مُنفذ",
            notionalReq, filled, refPrice, execPrice, spreadBp, slipBp, fee,
            sentMs, now, if (partial) "الباقي أُلغي: سقف سيولة 0.5% من الشمعة" else "تنفيذ كامل عند ${if (direction > 0) "ask" else "bid"}"))
        emitLive("المنفّذ الورقي",
            "أمر $side $symbol ${if (partial) "جزئي" else "مُنفذ"} ${fmtMoney(filled)} @ ${fmtPrice(execPrice)} سبريد ${fmtNum(spreadBp, 1)}bp", "fill")
        log("المنفّذ الورقي", "فتح مركز — $fullReason")
        notifyEvent("فتح مركز ورقي $side $symbol ($engine)", fullReason)
        save()
        return true
    }

    // Lead-Lag في v2.0 ظل تعليمي فقط: تُحسب الإشارات والعدادات وأقرب
    // إشارة ويُشرح الرفض، لكن لا تُفتح أي صفقة منه أبدًا.
    private fun evaluateEntries() {
        val impulse = signals.firstOrNull()?.impulseBp ?: 0.0
        val scanned = if (abs(impulse) >= 4.0) signals.size else 0
        val corrPassed = signals.count { it.corr >= corrThreshold }
        var refusalReason: String? = null
        var opened = 0

        when {
            true -> refusalReason =
                "Lead-Lag ظل تعليمي في v2.0: يُراقب ويُشرح ولا يفتح صفقات، " +
                    "لأن تأخر الدقائق لا يجتاز تكاليف 14bp كما أظهرت المعايرة والبحث."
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

        funnelScanned += signals.size
        funnelCandidates += scanned
        funnelPassed += signals.count { refusalFor(it) == null }
        pipelineSummary =
            "الماسح: $scanned فرصة مرشحة (نبضة BTC ${fmtNum(impulse, 1)}bp) ← " +
                "فاحص المخاطر: $corrPassed اجتازت عتبة الارتباط ← " +
                "وكيل الرفض: ظل تعليمي، لا صفقات Lead-Lag ← " +
                "المنفّذ الورقي: 0 من Lead-Lag (ظل)"
        checksCount += 1
        emitLive("الماسح", "فحص دقيقة: نبضة BTC ${fmtNum(impulse, 1)}bp، مرشحون $scanned، ارتباط اجتاز $corrPassed", "scan")
        val best = signals.maxByOrNull { it.edgeBp }
        if (best != null) {
            nearestSignal = "أقرب إشارة الآن: ${best.symbol} حافة ${fmtNum(best.edgeBp, 1)}bp " +
                "(العتبة ${fmtNum(edgeThresholdBp, 1)})، ارتباط ρ=${fmtNum(best.corr, 2)} " +
                "(العتبة ${fmtNum(corrThreshold, 2)})، نبضة BTC ${fmtNum(impulse, 1)}bp."
        }
        if (opened == 0) {
            val reasonText = refusalReason ?: "لا إشارة اجتازت كل العتبات في هذه الدقيقة."
            val bestSig = signals.maxByOrNull { it.edgeBp }
            when {
                abs(impulse) < 4.0 -> noteReject("نبضة ضعيفة", reasonText)
                bestSig != null && bestSig.corr < corrThreshold ->
                    noteReject("ارتباط ضعيف", reasonText)
                bestSig != null && bestSig.edgeBp < edgeThresholdBp ->
                    noteReject("حافة سالبة", reasonText)
                else -> noteReject("ظل تعليمي", reasonText)
            }
            // v2.1: سطر الظل المتكرر يُجمّع ساعيًا؛ أي سبب آخر يُسجل كما هو.
            emitLive("وكيل الرفض", reasonText, "reject")
            if (reasonText.startsWith("Lead-Lag ظل")) {
                noteShadowCheck()
            } else {
                log("وكيل الرفض", reasonText)
            }
        }
    }

    private suspend fun refreshTrendIfStale() {
        val now = System.currentTimeMillis()
        if (trendCandles.isNotEmpty() && now - lastTrendFetchMs < 5 * 60_000L) return
        try {
            val fetched = coroutineScope {
                SYMBOLS.map { sym ->
                    async(Dispatchers.IO) {
                        try {
                            sym to MarketData.fetchCandlesInterval(sym, "15m", 200)
                        } catch (e: Exception) {
                            sym to null
                        }
                    }
                }.map { it.await() }
            }
            val ok = fetched.filter { it.second != null }
            if (ok.isNotEmpty()) {
                val mergedTrend = HashMap(trendCandles)
                for ((sym, list) in ok) {
                    if (list != null) mergedTrend[sym] = list
                }
                trendCandles = mergedTrend
                trendSignals = Engine.analyzeTrend(mergedTrend)
                lastTrendFetchMs = now
            }
        } catch (e: Exception) {
            // فشل جلب الاتجاه لا يعطّل محرك الدقيقة؛ تبقى الإشارات السابقة.
        }
    }

    // إعادة تفعيل/إيقاف اتجاه 15د يدويًا: كل تغيير يبدأ مقطع تجربة
    // جديدًا موثقًا بسجل التجارب، ولا يغيّر أي عتبة.
    fun updateTrendEnabled(value: Boolean) {
        if (value == trendEnabled) return
        trendEnabled = value
        activeSegment = if (value) "مقطع إعادة تفعيل اتجاه 15د " +
            SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        else SEGMENT_V28
        segmentStartMs = System.currentTimeMillis()
        recordExperiment(
            if (value) "إعادة تفعيل اتجاه 15د" else "إيقاف اتجاه 15د ظلًا",
            if (value) {
                "أعاد Abd تفعيل دخول اتجاه 15د يدويًا رغم سجل 78 صفقة بلا حافة؛ " +
                    "مقطع تجربة جديد منفصل العينة، العتبات كما هي."
            } else {
                "أوقف Abd دخول اتجاه 15د يدويًا وصار ظلًا تعليميًا؛ " +
                    "المراكز المفتوحة تُدار حتى الإغلاق."
            }
        )
        log(
            "اتجاه 15د",
            if (value) "أُعيد تفعيل دخول اتجاه 15د يدويًا — مقطع تجربة جديد موثق، بلا حافة مثبتة."
            else "أُوقف دخول اتجاه 15د يدويًا — ظل تعليمي، والمفتوح يُدار حتى الإغلاق."
        )
        settingsSnapshot = settingsText()
        save()
    }

    private fun evaluateTrendEntries() {
        if (!trendEnabled) {
            // ظل تعليمي v2.8: الإشارات والعدادات وأقرب إشارة تستمر،
            // ولا دخول في الحساب الرئيسي أبدًا ما دام المفتاح مطفأ.
            trendShadowChecks += 1
            val candidate = trendSignals.firstOrNull { it.direction != 0 }
            if (candidate != null) {
                funnelScanned += 1
                funnelCandidates += 1
                noteReject("ظل تعليمي",
                    "مرشح اتجاه ${candidate.symbol} زخم ${fmtNum(candidate.rocPct, 2)}% لم يُنفذ (ظل)")
                recordSkippedOrder(candidate.symbol,
                    if (candidate.direction > 0) "شراء" else "بيع مكشوف",
                    "متخطى: اتجاه 15د ظل تعليمي منذ v2.8")
            }
            trendShadowNearest = if (candidate == null) {
                "لا مرشح اتجاه الآن (فحوص ظل: $trendShadowChecks)."
            } else {
                "أقرب مرشح ظل: ${candidate.symbol} " +
                    "${if (candidate.direction > 0) "شراء" else "بيع"} زخم ساعتين " +
                    "${fmtNum(candidate.rocPct, 2)}% — لن يُنفذ (ظل). فحوص ظل: $trendShadowChecks."
            }
            return
        }
        if (killSwitch || dailyHalted || !autoTrade) {
            if (dailyHalted) noteReject("حد يومي", "مرشح اتجاه مُنع: حد الخسارة اليومي 2%")
            return
        }
        val block = entryBlockReason()
        if (block != null) {
            noteReject(
                if (block.contains("العنقود")) "قاطع عنقود"
                else if (block.contains("بيانات") || block.contains("انقطاع")) "بيانات قديمة"
                else "أخرى",
                "مُنع مركز اتجاه جديد: $block"
            )
            trendSignals.firstOrNull { it.direction != 0 }?.let { cand ->
                recordSkippedOrder(cand.symbol,
                    if (cand.direction > 0) "شراء" else "بيع مكشوف",
                    "متخطى بقاطع: $block")
            }
            logBreaker("قواطع المخاطر", "مُنع مركز اتجاه جديد: $block")
            return
        }
        if (positions.size >= 3) return
        val candidate = trendSignals.firstOrNull { sig ->
            sig.direction != 0 && positions.none { it.symbol == sig.symbol }
        } ?: return
        emitLive("اتجاه 15د تجريبي",
            "مرشح ${candidate.symbol} زخم ${fmtNum(candidate.rocPct, 2)}% — يُرسل للمنفّذ الواقعي", "order")
        openTrendPosition(candidate)
    }

    private fun openTrendPosition(sig: TrendSignal): Boolean {
        val eq = equity()
        val notional = Engine.notionalFor(eq, effectiveRiskPct(), sig.stopPct)
        if (notional < MIN_NOTIONAL) return false
        val candBeta = if (sig.symbol == "BTC") 1.0
        else signals.firstOrNull { it.symbol == sig.symbol }?.beta ?: 1.0
        val projected = betaExposurePct() +
            kotlin.math.abs(notional * candBeta) / max(1.0, eq) * 100.0
        if (projected > 50.0) {
            noteReject("قاطع عنقود",
                "رُفض مركز ${sig.symbol}: تعرض بوزن بيتا ${fmtNum(projected, 0)}% (حد 50%)")
            recordSkippedOrder(sig.symbol, if (sig.direction > 0) "شراء" else "بيع مكشوف",
                "متخطى: قاطع عنقود، تعرض بوزن بيتا ${fmtNum(projected, 0)}% (حد 50%)")
            logBreaker(
                "قاطع العنقود",
                "رُفض مركز ${sig.symbol}: التعرض بوزن بيتا سيصبح ${fmtNum(projected, 0)}% (حد 50%)."
            )
            return false
        }
        val dirText = if (sig.direction > 0) "شراء" else "بيع مكشوف"
        val reason = "محرك اتجاه تجريبي 15د — $dirText ${sig.symbol}: زخم ساعتين " +
            "${fmtNum(sig.rocPct, 2)}%، EMA20 ${if (sig.direction > 0) "فوق" else "تحت"} EMA50، " +
            "ATR ${fmtNum(sig.atrPct, 2)}%، حجم مطلوب ${fmtMoney(notional)} بمخاطرة " +
            "${fmtNum(effectiveRiskPct(), 2)}% ووقف ${fmtNum(sig.stopPct * 100, 2)}% وهدف ضعف الوقف."
        return executeOpen(
            engine = "اتجاه 15د", symbol = sig.symbol, direction = sig.direction,
            notionalReq = notional, stopPct = sig.stopPct,
            takeMult = Engine.TREND_TAKE_MULT,
            expiryMin = Engine.TREND_EXPIRY_MIN.toLong(), reason = reason,
            atrPct = sig.atrPct
        )
    }

    fun engineStats(engine: String): Triple<Int, Double, Double> {
        val trades = closed.filter { it.engine == engine }
        val wins = trades.count { it.netPnl > 0.0 }
        val net = trades.sumOf { it.netPnl }
        val winRate = if (trades.isEmpty()) 0.0 else wins * 100.0 / trades.size
        val expectancy = if (trades.isEmpty()) 0.0 else net / trades.size
        return Triple(trades.size, winRate, expectancy)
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
        accrueBorrow()
        val current = positions.firstOrNull {
            it.symbol == pos.symbol && it.entryTime == pos.entryTime
        } ?: pos
        val sentMs = System.currentTimeMillis()
        val latencyMs = 180L + (sentMs % 420L)
        orderSeq += 1
        val tick = ticks[current.symbol]
        val bid = tick?.bid ?: rawPrice * 0.9999
        val ask = tick?.ask ?: rawPrice * 1.0001
        val mid = tick?.mid ?: rawPrice
        val spreadBp = if (mid > 0.0) (ask - bid) / mid * 10000.0 else 0.0
        val slipBp = (1.5 + spreadBp * 0.5).coerceIn(1.0, 40.0)
        val isStop = reason.contains("وقف خسارة")
        // عند الوقف/الفجوة التنفيذ بالسعر الأسوأ بين السوق والمحفّز.
        val base = if (current.direction > 0) {
            if (isStop) min(bid, rawPrice) else bid
        } else {
            if (isStop) max(ask, rawPrice) else ask
        }
        val exitExec = roundPrice(base * (1.0 - current.direction * slipBp / 10000.0))
        val gross = current.direction * (exitExec - current.entryPrice) * current.qty
        val exitFee = exitExec * current.qty * TAKER_FEE_RATE
        balance += gross - exitFee
        val borrow = current.borrowAccrued
        val net = gross - current.entryFee - exitFee - borrow
        positions = positions.filterNot {
            it.symbol == current.symbol && it.entryTime == current.entryTime
        }
        closed = (closed + ClosedTrade(
            engine = current.engine, symbol = current.symbol, direction = current.direction,
            entryPrice = current.entryPrice, exitPrice = exitExec, notional = current.notional,
            netPnl = net, entryTime = current.entryTime, exitTime = sentMs + latencyMs,
            exitReason = reason, segment = current.segment,
            entrySpreadBp = current.spreadBp, entrySlipBp = current.slipBp,
            exitSpreadBp = spreadBp, exitSlipBp = slipBp,
            feesTotal = current.entryFee + exitFee, borrowTotal = borrow
        )).takeLast(500)
        val dirText = if (current.direction > 0) "شراء" else "بيع مكشوف"
        recordOrder(OrderRecord(orderSeq, current.symbol, "إغلاق $dirText", "مُنفذ",
            current.notional, exitExec * current.qty, rawPrice, exitExec,
            spreadBp, slipBp, exitFee, sentMs, sentMs + latencyMs, reason))
        emitLive("المسجّل",
            "أُغلق $dirText ${current.symbol} ($reason) صافي ${fmtMoney(net)}", "close")
        log(
            "المسجّل",
            "أُغلق مركز $dirText ${current.symbol} (${current.engine}، ${current.segment}) بسبب: $reason. " +
                "دخول ${fmtPrice(current.entryPrice)} ← خروج ${fmtPrice(exitExec)} " +
                "(bid ${fmtPrice(bid)}، ask ${fmtPrice(ask)}، سبريد خروج ${fmtNum(spreadBp, 1)}bp، " +
                "انزلاق ${fmtNum(slipBp, 1)}bp، رسوم كلية ${fmtMoney(current.entryFee + exitFee)}" +
                if (borrow > 0.0) "، اقتراض مكشوف ${fmtMoney(borrow)}" else "" +
                ")، صافي ${fmtMoney(net)}."
        )
        notifyEvent(
            "أُغلق مركز ورقي $dirText ${current.symbol}",
            "السبب: $reason — صافي بعد التكاليف ${fmtMoney(net)}"
        )
        equityHistory = (equityHistory + equity()).takeLast(1000)
        save()
    }

    fun closeManually(pos: Position) {
        val price = ticks[pos.symbol]?.mid ?: latestPrice(pos.symbol)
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
            val price = ticks[pos.symbol]?.mid ?: latestPrice(pos.symbol) ?: pos.entryPrice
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
        checksCount = 0
        rejectImpulse = 0
        rejectCorr = 0
        rejectEdge = 0
        rejectOther = 0
        funnelScanned = 0; funnelCandidates = 0; funnelPassed = 0; funnelExecuted = 0
        rejectCluster = 0; rejectDaily = 0; rejectStale = 0
        rejectLiquidity = 0; rejectShadow = 0; ordersSkipped = 0
        lastRejectExamples = emptyList()
        nearestSignal = "لا إشارة قريبة بعد."
        dayKey = todayKey()
        dayStartEquity = 1000.0
        peakEquity = 1000.0
        dataBreaker = ""
        shadowChecksSinceLog = 0
        lastShadowSummaryMs = 0L
        breakerKey = ""
        breakerAgent = ""
        breakerFirstLogMs = 0L
        breakerRepeatCount = 0
        breakerMaxPct = 0.0
        fetchFailCount = 0
        fetchFailFirstMs = 0L
        lastEvaluatedCandleTime = 0L
        orders = emptyList()
        ordersSent = 0
        ordersFilled = 0
        ordersRejected = 0
        liveEvents = emptyList()
        segmentStartMs = System.currentTimeMillis()
        resetArenaFields()
        audit = emptyList()
        recordExperiment("إعادة تعيين", "حساب ورقي جديد 1000$؛ سجل التجارب محفوظ عمدًا.")
        log("مراقب الرصيد", "أُعيد تعيين الحساب الورقي إلى 1000$ ومسح المراكز والصفقات السابقة.")
        save()
    }

    fun updateSettings() {
        corrThreshold = corrThreshold.coerceIn(0.30, 0.90)
        edgeThresholdBp = edgeThresholdBp.coerceIn(-20.0, 30.0)
        riskPct = riskPct.coerceIn(0.1, 2.0)
        val nowText = settingsText()
        if (settingsSnapshot.isNotEmpty() && nowText != settingsSnapshot) {
            recordExperiment("تغيير إعدادات", "من [$settingsSnapshot] إلى [$nowText].")
            log("سجل التجارب", "تغيّرت الإعدادات: $nowText")
        }
        settingsSnapshot = nowText
        save()
    }

    fun noteToggleChange() {
        val nowText = settingsText()
        if (settingsSnapshot.isNotEmpty() && nowText != settingsSnapshot) {
            recordExperiment("تغيير إعدادات", "من [$settingsSnapshot] إلى [$nowText].")
        }
        settingsSnapshot = nowText
        save()
    }

    suspend fun runBacktest() {
        if (backtestRunning) return
        backtestRunning = true
        try {
            val corr = corrThreshold
            val edge = edgeThresholdBp
            val risk = riskPct
            // تاريخ 3 أيام بترقيم صفحات؛ عند الفشل نرجع للشموع المحمّلة.
            var history: Map<String, List<Candle>> = candles
            var historyNote = "على الشموع المحمّلة فقط (تعذر جلب تاريخ أطول)."
            try {
                val fetched = withContext(Dispatchers.IO) {
                    val map = HashMap<String, List<Candle>>()
                    for (sym in SYMBOLS) {
                        map[sym] = MarketData.fetchHistory(sym, 3)
                        Thread.sleep(250L)
                    }
                    map
                }
                if (fetched.values.all { it.size >= 1000 }) {
                    history = fetched
                    historyNote = "على تاريخ 3 أيام محمّل الآن (${fetched["BTC"]?.size ?: 0} شمعة دقيقة)."
                }
            } catch (e: Exception) {
                // يبقى الاحتياطي: الشموع المحمّلة.
            }
            if (history.isEmpty()) {
                backtestResult = BacktestResult(
                    trades = 0, wins = 0, winRate = 0.0, netPnl = 0.0,
                    finalEquity = 1000.0, expectancy = 0.0, maxDrawdownPct = 0.0,
                    candlesUsed = 0, note = "لا بيانات بعد. حدّث الأسعار أولًا ثم شغّل الاختبار."
                )
                return
            }
            val snapshot = history
            val results = withContext(Dispatchers.Default) {
                Engine.backtest(snapshot, corr, edge, risk) to
                    Engine.backtestTrend(snapshot, risk)
            }
            backtestResult = results.first
            trendBacktestResult = results.second
            log(
                "الاختبار الرجعي",
                "Lead-Lag $historyNote ${results.first.trades} صفقة، " +
                    "فوز ${fmtNum(results.first.winRate, 1)}%، صافي ${fmtMoney(results.first.netPnl)}، " +
                    "عائد متوقع/صفقة ${fmtMoney(results.first.expectancy)}. " +
                    "اتجاه 15د تجريبي: ${results.second.trades} صفقة، " +
                    "فوز ${fmtNum(results.second.winRate, 1)}%، صافي ${fmtMoney(results.second.netPnl)}، " +
                    "عائد متوقع/صفقة ${fmtMoney(results.second.expectancy)}. " +
                    "نتائج تاريخية لا تثبت ربحية."
            )
            save()
        } finally {
            backtestRunning = false
        }
    }

    suspend fun runLongBacktest() {
        if (longBacktestRunning) return
        longBacktestRunning = true
        try {
            val risk = riskPct
            val fetched = withContext(Dispatchers.IO) {
                val map = HashMap<String, List<Candle>>()
                for (sym in SYMBOLS) {
                    try {
                        map[sym] = MarketData.fetchDailyHistory(sym)
                    } catch (e: Exception) {
                        // عملة ناقصة تُذكر في النتيجة عبر symbolsUsed.
                    }
                    Thread.sleep(300L) // مهذب ضد حد وزن Binance
                }
                map
            }
            if (fetched.isEmpty()) {
                log("الاختبار الطويل", "تعذر جلب الشموع اليومية من المصدرين؛ لا نتيجة مخترعة.")
                save()
                return
            }
            val result = withContext(Dispatchers.Default) {
                LongBacktest.run(fetched, risk)
            }
            longBacktestResult = result
            recordExperiment(
                "اختبار طويل Walk-forward",
                "${result.daysUsed} يوم، ${result.windows} نافذة، ${result.trades} صفقة اختبار، " +
                    "عائد متوقع ${fmtMoney(result.expectancy)} " +
                    "[${fmtMoney(result.expLow)}، ${fmtMoney(result.expHigh)}]."
            )
            log(
                "الاختبار الطويل",
                "اتجاه يومي بحثي Walk-forward: ${result.trades} صفقة، صافي ${fmtMoney(result.netPnl)}، " +
                    "Sharpe ${fmtNum(result.sharpe, 2)}، أقصى تراجع ${fmtNum(result.maxDrawdownPct, 1)}%، " +
                    "مرجع BTC ${fmtNum(result.benchBtcPct, 1)}% وسلة ${fmtNum(result.benchBasketPct, 1)}%. " +
                    "تاريخي لا يثبت ربحية."
            )
            save()
        } finally {
            longBacktestRunning = false
        }
    }

    fun confidenceText(): String {
        val builder = StringBuilder()
        builder.append("بطاقة الثقة الإحصائية — مختبر ورقي، لا حافة مدّعاة\n")
        for (card in confidenceCards()) {
            builder.append(card.engine).append(": ").append(card.trades).append(" صفقة، فوز ")
                .append(fmtNum(card.winRatePct, 1)).append("% [")
                .append(fmtNum(card.winLowPct, 1)).append("، ")
                .append(fmtNum(card.winHighPct, 1)).append("] Wilson، عائد متوقع ")
                .append(fmtMoney(card.expectancy)).append(" [")
                .append(fmtMoney(card.expLow)).append("، ")
                .append(fmtMoney(card.expHigh)).append("] Bootstrap. ")
                .append(card.verdict).append("\n")
        }
        builder.append("Kelly معطّل (صفر) ما دامت فترة ثقة الحافة تشمل الصفر.\n")
        return builder.toString()
    }

    fun experimentsText(): String {
        val builder = StringBuilder()
        builder.append("سجل التجارب — كل تغيير إعدادات أو اختبار بتاريخه\n")
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        for (entry in experiments) {
            builder.append(fmt.format(Date(entry.time))).append(" [")
                .append(entry.kind).append("] ").append(entry.detail).append("\n")
        }
        if (experiments.isEmpty()) builder.append("لا تجارب مسجلة بعد.\n")
        return builder.toString()
    }

    fun exportText(): String {
        return confidenceText() + "\n" + funnelText() + "\n" + ordersText() + "\n" +
            arenaText() + "\n" + experimentsText() + "\n" + auditText()
    }

    fun exportCsv(): String {
        val builder = StringBuilder()
        builder.append("engine,segment,symbol,direction,entry_price,exit_price,notional,net_pnl,entry_spread_bp,entry_slip_bp,exit_spread_bp,exit_slip_bp,fees_total,borrow_total,entry_time,exit_time,exit_reason\n")
        for (trade in closed) {
            builder.append(trade.engine).append(",").append(trade.segment).append(",")
                .append(trade.symbol).append(",")
                .append(trade.direction).append(",").append(trade.entryPrice).append(",")
                .append(trade.exitPrice).append(",").append(trade.notional).append(",")
                .append(trade.netPnl).append(",").append(trade.entrySpreadBp).append(",")
                .append(trade.entrySlipBp).append(",").append(trade.exitSpreadBp).append(",")
                .append(trade.exitSlipBp).append(",").append(trade.feesTotal).append(",")
                .append(trade.borrowTotal).append(",").append(trade.entryTime).append(",")
                .append(trade.exitTime).append(",")
                .append(trade.exitReason.replace(",", " ")).append("\n")
        }
        return builder.toString()
    }

    fun exportJson(): String {
        val root = JSONObject()
        root.put("app", "Trading Brain v2.9 rejection log + funnel + order log paper lab")
        root.put("exportedAt", System.currentTimeMillis())
        root.put("equity", equity())
        root.put("betaExposurePct", betaExposurePct())
        root.put("drawdownFromPeakPct", drawdownFromPeakPct())
        root.put("segment", activeSegment)
        root.put("segmentStartMs", segmentStartMs)
        root.put("cashAvailable", cashAvailable())
        root.put("marginReserved", marginReserved())
        root.put("ordersSent", ordersSent)
        root.put("ordersFilled", ordersFilled)
        root.put("ordersRejected", ordersRejected)
        root.put("ordersSkipped", ordersSkipped)
        root.put("fetchLatencyMs", fetchLatencyMs)
        val funnel = JSONObject()
        funnel.put("scanned", funnelScanned); funnel.put("candidates", funnelCandidates)
        funnel.put("passed", funnelPassed); funnel.put("executed", funnelExecuted)
        funnel.put("rejected", rejectTotal())
        funnel.put("rejectImpulse", rejectImpulse); funnel.put("rejectCorr", rejectCorr)
        funnel.put("rejectEdge", rejectEdge); funnel.put("rejectCluster", rejectCluster)
        funnel.put("rejectDaily", rejectDaily); funnel.put("rejectStale", rejectStale)
        funnel.put("rejectLiquidity", rejectLiquidity); funnel.put("rejectShadow", rejectShadow)
        funnel.put("rejectOther", rejectOther)
        root.put("funnel", funnel)
        val cards = JSONArray()
        for (card in confidenceCards()) {
            val obj = JSONObject()
            obj.put("engine", card.engine)
            obj.put("trades", card.trades)
            obj.put("winRatePct", card.winRatePct)
            obj.put("winCi95", JSONArray().put(card.winLowPct).put(card.winHighPct))
            obj.put("expectancy", card.expectancy)
            obj.put("expectancyCi95", JSONArray().put(card.expLow).put(card.expHigh))
            obj.put("verdict", card.verdict)
            cards.put(obj)
        }
        root.put("confidence", cards)
        val arenaArr = JSONArray()
        for (row in arenaStandings()) {
            val obj = JSONObject()
            obj.put("id", row.id)
            obj.put("name", row.name)
            obj.put("equity", row.equity)
            obj.put("returnPct", row.returnPct)
            obj.put("trades", row.trades)
            obj.put("winRatePct", row.winRatePct)
            obj.put("winCi95", JSONArray().put(row.winLowPct).put(row.winHighPct))
            obj.put("peak", row.peak)
            obj.put("givebackPct", row.givebackPct)
            obj.put("maxDrawdownPct", row.maxDrawdownPct)
            obj.put("feesPaid", row.feesPaid)
            obj.put("status", row.status)
            arenaArr.put(obj)
        }
        root.put("arenaStartMs", arenaStartMs)
        root.put("arena", arenaArr)
        val exps = JSONArray()
        for (entry in experiments) {
            val obj = JSONObject()
            obj.put("time", entry.time)
            obj.put("kind", entry.kind)
            obj.put("detail", entry.detail)
            exps.put(obj)
        }
        root.put("experiments", exps)
        val auditArr = JSONArray()
        for (entry in audit) {
            val obj = JSONObject()
            obj.put("time", entry.time)
            obj.put("agent", entry.agent)
            obj.put("text", entry.text)
            auditArr.put(obj)
        }
        root.put("audit", auditArr)
        return root.toString(2)
    }

    fun auditText(): String {
        val builder = StringBuilder()
        builder.append("سجل تدقيق عقل التداول — مختبر تداول ورقي شفاف إحصائيًا، لا أرباح مضمونة\n")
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
            root.put("trendEnabled", trendEnabled)
            root.put("checksCount", checksCount)
            root.put("rejectImpulse", rejectImpulse)
            root.put("rejectCorr", rejectCorr)
            root.put("rejectEdge", rejectEdge)
            root.put("rejectOther", rejectOther)
            root.put("funnelScanned", funnelScanned)
            root.put("funnelCandidates", funnelCandidates)
            root.put("funnelPassed", funnelPassed)
            root.put("funnelExecuted", funnelExecuted)
            root.put("rejectCluster", rejectCluster)
            root.put("rejectDaily", rejectDaily)
            root.put("rejectStale", rejectStale)
            root.put("rejectLiquidity", rejectLiquidity)
            root.put("rejectShadow", rejectShadow)
            root.put("ordersSkipped", ordersSkipped)
            root.put("fetchLatencyMs", fetchLatencyMs)
            val rejExArr = JSONArray()
            for (ex in lastRejectExamples) rejExArr.put(ex)
            root.put("lastRejectExamples", rejExArr)
            root.put("nearestSignal", nearestSignal)
            root.put("lastTrendCandleTime", lastTrendCandleTime)
            root.put("peakEquity", peakEquity)
            root.put("shadowChecksSinceLog", shadowChecksSinceLog)
            root.put("lastShadowSummaryMs", lastShadowSummaryMs)
            root.put("breakerKey", breakerKey)
            root.put("breakerAgent", breakerAgent)
            root.put("breakerFirstLogMs", breakerFirstLogMs)
            root.put("breakerRepeatCount", breakerRepeatCount)
            root.put("breakerMaxPct", breakerMaxPct)
            root.put("fetchFailCount", fetchFailCount)
            root.put("fetchFailFirstMs", fetchFailFirstMs)
            root.put("segmentStartMs", segmentStartMs)
            root.put("ordersSent", ordersSent)
            root.put("ordersFilled", ordersFilled)
            root.put("ordersRejected", ordersRejected)
            root.put("orderSeq", orderSeq)
            val ordArr = JSONArray()
            for (order in orders) {
                val obj = JSONObject()
                obj.put("id", order.id); obj.put("symbol", order.symbol)
                obj.put("side", order.side); obj.put("status", order.status)
                obj.put("requestedNotional", order.requestedNotional)
                obj.put("filledNotional", order.filledNotional)
                obj.put("refPrice", order.refPrice); obj.put("execPrice", order.execPrice)
                obj.put("spreadBp", order.spreadBp); obj.put("slipBp", order.slipBp)
                obj.put("fee", order.fee); obj.put("sentMs", order.sentMs)
                obj.put("filledMs", order.filledMs); obj.put("note", order.note)
                ordArr.put(obj)
            }
            root.put("orders", ordArr)
            val expArr = JSONArray()
            for (entry in experiments) {
                val obj = JSONObject()
                obj.put("time", entry.time)
                obj.put("kind", entry.kind)
                obj.put("detail", entry.detail)
                expArr.put(obj)
            }
            root.put("experiments", expArr)
            val posArr = JSONArray()
            for (pos in positions) {
                val obj = JSONObject()
                obj.put("engine", pos.engine)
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
                obj.put("segment", pos.segment); obj.put("refPrice", pos.refPrice)
                obj.put("bid", pos.bid); obj.put("ask", pos.ask)
                obj.put("spreadBp", pos.spreadBp); obj.put("slipBp", pos.slipBp)
                obj.put("marginReserved", pos.marginReserved)
                obj.put("borrowAccrued", pos.borrowAccrued)
                obj.put("lastBorrowMs", pos.lastBorrowMs)
                posArr.put(obj)
            }
            root.put("positions", posArr)
            val closedArr = JSONArray()
            for (trade in closed) {
                val obj = JSONObject()
                obj.put("engine", trade.engine)
                obj.put("symbol", trade.symbol)
                obj.put("direction", trade.direction)
                obj.put("entryPrice", trade.entryPrice)
                obj.put("exitPrice", trade.exitPrice)
                obj.put("notional", trade.notional)
                obj.put("netPnl", trade.netPnl)
                obj.put("entryTime", trade.entryTime)
                obj.put("exitTime", trade.exitTime)
                obj.put("exitReason", trade.exitReason)
                obj.put("segment", trade.segment)
                obj.put("entrySpreadBp", trade.entrySpreadBp)
                obj.put("entrySlipBp", trade.entrySlipBp)
                obj.put("exitSpreadBp", trade.exitSpreadBp)
                obj.put("exitSlipBp", trade.exitSlipBp)
                obj.put("feesTotal", trade.feesTotal)
                obj.put("borrowTotal", trade.borrowTotal)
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
            root.put("arenaStartMs", arenaStartMs)
            root.put("arenaBaseEquity", arenaBaseEquity)
            root.put("arenaBasketFees", arenaBasketFees)
            val basketObj = JSONObject()
            for ((sym, qty) in arenaBasketQty) basketObj.put(sym, qty)
            root.put("arenaBasketQty", basketObj)
            root.put("arenaLlBalance", arenaLlBalance)
            root.put("arenaLlLiquidated", arenaLlLiquidated)
            root.put("arenaLlSignalsPassed", arenaLlSignalsPassed)
            root.put("arenaLlBlocked", arenaLlBlocked)
            val arenaPosArr = JSONArray()
            for (pos in arenaLlPositions) {
                val obj = JSONObject()
                obj.put("symbol", pos.symbol); obj.put("direction", pos.direction)
                obj.put("entryPrice", pos.entryPrice); obj.put("qty", pos.qty)
                obj.put("notional", pos.notional); obj.put("entryFee", pos.entryFee)
                obj.put("entryTime", pos.entryTime); obj.put("expiryTime", pos.expiryTime)
                obj.put("stopPrice", pos.stopPrice); obj.put("takePrice", pos.takePrice)
                obj.put("slipBp", pos.slipBp); obj.put("borrowAccrued", pos.borrowAccrued)
                obj.put("lastBorrowMs", pos.lastBorrowMs)
                arenaPosArr.put(obj)
            }
            root.put("arenaLlPositions", arenaPosArr)
            val arenaClosedArr = JSONArray()
            for (trade in arenaLlClosed) {
                val obj = JSONObject()
                obj.put("symbol", trade.symbol); obj.put("direction", trade.direction)
                obj.put("netPnl", trade.netPnl); obj.put("notional", trade.notional)
                obj.put("entryTime", trade.entryTime); obj.put("exitTime", trade.exitTime)
                obj.put("exitReason", trade.exitReason); obj.put("feesTotal", trade.feesTotal)
                obj.put("borrowTotal", trade.borrowTotal); obj.put("slipBp", trade.slipBp)
                arenaClosedArr.put(obj)
            }
            root.put("arenaLlClosed", arenaClosedArr)
            val arenaEventsArr = JSONArray()
            for (event in arenaEvents) arenaEventsArr.put(event)
            root.put("arenaEvents", arenaEventsArr)
            fun histJson(list: List<Double>): JSONArray {
                val arr = JSONArray()
                for (value in list) arr.put(value)
                return arr
            }
            root.put("arenaHistTrend", histJson(arenaHistTrend))
            root.put("arenaHistLl", histJson(arenaHistLl))
            root.put("arenaHistBasket", histJson(arenaHistBasket))
            root.put("arenaHistCash", histJson(arenaHistCash))
            root.put("activeSegment", activeSegment)
            root.put("trendShadowChecks", trendShadowChecks)
            root.put("arenaWmStartedMs", arenaWmStartedMs)
            root.put("arenaWmCash", arenaWmCash)
            val wmQtyObj = JSONObject()
            for ((sym, qty) in arenaWmQty) wmQtyObj.put(sym, qty)
            root.put("arenaWmQty", wmQtyObj)
            root.put("arenaWmFees", arenaWmFees)
            root.put("arenaWmHist", histJson(arenaWmHist))
            root.put("arenaWmLastRebalanceMs", arenaWmLastRebalanceMs)
            root.put("arenaWmRebalances", arenaWmRebalances)
            root.put("arenaWmWeeklyReturns", histJson(arenaWmWeeklyReturns))
            root.put("arenaWmLastRebalanceEquity", arenaWmLastRebalanceEquity)
            root.put("arenaWmSignalText", arenaWmSignalText)
            root.put("arenaWmWeightsText", arenaWmWeightsText)
            root.put("arenaWmStopped", arenaWmStopped)
            root.put("arenaWmStopReason", arenaWmStopReason)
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
            corrThreshold = root.optDouble("corrThreshold", CALIBRATED_CORR).coerceIn(0.30, 0.90)
            edgeThresholdBp = root.optDouble("edgeThresholdBp", CALIBRATED_EDGE_BP).coerceIn(-20.0, 30.0)
            riskPct = root.optDouble("riskPct", 0.5).coerceIn(0.1, 2.0)
            autoTrade = root.optBoolean("autoTrade", true)
            killSwitch = root.optBoolean("killSwitch", false)
            dailyHalted = root.optBoolean("dailyHalted", false)
            dayKey = root.optString("dayKey", todayKey())
            dayStartEquity = root.optDouble("dayStartEquity", 1000.0)
            lastEvaluatedCandleTime = root.optLong("lastEvaluatedCandleTime", 0L)
            lastUpdate = root.optLong("lastUpdate", 0L)
            trendEnabled = root.optBoolean("trendEnabled", true)
            checksCount = root.optInt("checksCount", 0)
            rejectImpulse = root.optInt("rejectImpulse", 0)
            rejectCorr = root.optInt("rejectCorr", 0)
            rejectEdge = root.optInt("rejectEdge", 0)
            rejectOther = root.optInt("rejectOther", 0)
            funnelScanned = root.optInt("funnelScanned", 0)
            funnelCandidates = root.optInt("funnelCandidates", 0)
            funnelPassed = root.optInt("funnelPassed", 0)
            funnelExecuted = root.optInt("funnelExecuted", 0)
            rejectCluster = root.optInt("rejectCluster", 0)
            rejectDaily = root.optInt("rejectDaily", 0)
            rejectStale = root.optInt("rejectStale", 0)
            rejectLiquidity = root.optInt("rejectLiquidity", 0)
            rejectShadow = root.optInt("rejectShadow", 0)
            ordersSkipped = root.optInt("ordersSkipped", 0)
            fetchLatencyMs = root.optLong("fetchLatencyMs", 0L)
            val rejExLoad = root.optJSONArray("lastRejectExamples") ?: JSONArray()
            lastRejectExamples = (0 until rejExLoad.length()).map { rejExLoad.optString(it, "") }
            nearestSignal = root.optString("nearestSignal", "لا إشارة قريبة بعد.")
            lastTrendCandleTime = root.optLong("lastTrendCandleTime", 0L)
            peakEquity = root.optDouble("peakEquity", 1000.0)
            shadowChecksSinceLog = root.optInt("shadowChecksSinceLog", 0)
            lastShadowSummaryMs = root.optLong("lastShadowSummaryMs", 0L)
            breakerKey = root.optString("breakerKey", "")
            breakerAgent = root.optString("breakerAgent", "")
            breakerFirstLogMs = root.optLong("breakerFirstLogMs", 0L)
            breakerRepeatCount = root.optInt("breakerRepeatCount", 0)
            breakerMaxPct = root.optDouble("breakerMaxPct", 0.0)
            fetchFailCount = root.optInt("fetchFailCount", 0)
            fetchFailFirstMs = root.optLong("fetchFailFirstMs", 0L)
            segmentStartMs = root.optLong("segmentStartMs", 0L)
            ordersSent = root.optInt("ordersSent", 0)
            ordersFilled = root.optInt("ordersFilled", 0)
            ordersRejected = root.optInt("ordersRejected", 0)
            orderSeq = root.optLong("orderSeq", 0L)
            val ordArr = root.optJSONArray("orders") ?: JSONArray()
            val loadedOrders = ArrayList<OrderRecord>()
            for (i in 0 until ordArr.length()) {
                val obj = ordArr.getJSONObject(i)
                loadedOrders.add(OrderRecord(
                    id = obj.optLong("id", 0L), symbol = obj.optString("symbol", ""),
                    side = obj.optString("side", ""), status = obj.optString("status", ""),
                    requestedNotional = obj.optDouble("requestedNotional", 0.0),
                    filledNotional = obj.optDouble("filledNotional", 0.0),
                    refPrice = obj.optDouble("refPrice", 0.0),
                    execPrice = obj.optDouble("execPrice", 0.0),
                    spreadBp = obj.optDouble("spreadBp", 0.0),
                    slipBp = obj.optDouble("slipBp", 0.0),
                    fee = obj.optDouble("fee", 0.0),
                    sentMs = obj.optLong("sentMs", 0L),
                    filledMs = obj.optLong("filledMs", 0L),
                    note = obj.optString("note", "")
                ))
            }
            orders = loadedOrders
            val expArr = root.optJSONArray("experiments") ?: JSONArray()
            val loadedExperiments = ArrayList<ExperimentEntry>()
            for (i in 0 until expArr.length()) {
                val obj = expArr.getJSONObject(i)
                loadedExperiments.add(
                    ExperimentEntry(
                        time = obj.optLong("time", 0L),
                        kind = obj.optString("kind", ""),
                        detail = obj.optString("detail", "")
                    )
                )
            }
            experiments = loadedExperiments
            val posArr = root.optJSONArray("positions") ?: JSONArray()
            val loadedPositions = ArrayList<Position>()
            for (i in 0 until posArr.length()) {
                val obj = posArr.getJSONObject(i)
                loadedPositions.add(
                    Position(
                        engine = obj.optString("engine", "Lead-Lag"),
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
                        reason = obj.optString("reason", ""),
                        segment = obj.optString("segment", "قبل v2.3"),
                        refPrice = obj.optDouble("refPrice", 0.0),
                        bid = obj.optDouble("bid", 0.0),
                        ask = obj.optDouble("ask", 0.0),
                        spreadBp = obj.optDouble("spreadBp", 0.0),
                        slipBp = obj.optDouble("slipBp", 0.0),
                        marginReserved = obj.optDouble("marginReserved", 0.0),
                        borrowAccrued = obj.optDouble("borrowAccrued", 0.0),
                        lastBorrowMs = obj.optLong("lastBorrowMs", 0L)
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
                        engine = obj.optString("engine", "Lead-Lag"),
                        symbol = obj.getString("symbol"),
                        direction = obj.getInt("direction"),
                        entryPrice = obj.getDouble("entryPrice"),
                        exitPrice = obj.getDouble("exitPrice"),
                        notional = obj.getDouble("notional"),
                        netPnl = obj.getDouble("netPnl"),
                        entryTime = obj.getLong("entryTime"),
                        exitTime = obj.getLong("exitTime"),
                        exitReason = obj.optString("exitReason", ""),
                        segment = obj.optString("segment", "قبل v2.3"),
                        entrySpreadBp = obj.optDouble("entrySpreadBp", 0.0),
                        entrySlipBp = obj.optDouble("entrySlipBp", 0.0),
                        exitSpreadBp = obj.optDouble("exitSpreadBp", 0.0),
                        exitSlipBp = obj.optDouble("exitSlipBp", 0.0),
                        feesTotal = obj.optDouble("feesTotal", 0.0),
                        borrowTotal = obj.optDouble("borrowTotal", 0.0)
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
            arenaStartMs = root.optLong("arenaStartMs", 0L)
            arenaBaseEquity = root.optDouble("arenaBaseEquity", 0.0)
            arenaBasketFees = root.optDouble("arenaBasketFees", 0.0)
            val basketObj = root.optJSONObject("arenaBasketQty")
            if (basketObj != null) {
                val loadedBasket = HashMap<String, Double>()
                val keys = basketObj.keys()
                while (keys.hasNext()) {
                    val sym = keys.next()
                    loadedBasket[sym] = basketObj.optDouble(sym, 0.0)
                }
                arenaBasketQty = loadedBasket
            }
            arenaLlBalance = root.optDouble("arenaLlBalance", 1000.0)
            arenaLlLiquidated = root.optBoolean("arenaLlLiquidated", false)
            arenaLlSignalsPassed = root.optInt("arenaLlSignalsPassed", 0)
            arenaLlBlocked = root.optInt("arenaLlBlocked", 0)
            val arenaPosArr = root.optJSONArray("arenaLlPositions") ?: JSONArray()
            val loadedArenaPos = ArrayList<ArenaPosition>()
            for (i in 0 until arenaPosArr.length()) {
                val obj = arenaPosArr.getJSONObject(i)
                loadedArenaPos.add(ArenaPosition(
                    symbol = obj.optString("symbol", ""),
                    direction = obj.optInt("direction", 1),
                    entryPrice = obj.optDouble("entryPrice", 0.0),
                    qty = obj.optDouble("qty", 0.0),
                    notional = obj.optDouble("notional", 0.0),
                    entryFee = obj.optDouble("entryFee", 0.0),
                    entryTime = obj.optLong("entryTime", 0L),
                    expiryTime = obj.optLong("expiryTime", 0L),
                    stopPrice = obj.optDouble("stopPrice", 0.0),
                    takePrice = obj.optDouble("takePrice", 0.0),
                    slipBp = obj.optDouble("slipBp", 0.0),
                    borrowAccrued = obj.optDouble("borrowAccrued", 0.0),
                    lastBorrowMs = obj.optLong("lastBorrowMs", 0L)
                ))
            }
            arenaLlPositions = loadedArenaPos
            val arenaClosedArr = root.optJSONArray("arenaLlClosed") ?: JSONArray()
            val loadedArenaClosed = ArrayList<ArenaTrade>()
            for (i in 0 until arenaClosedArr.length()) {
                val obj = arenaClosedArr.getJSONObject(i)
                loadedArenaClosed.add(ArenaTrade(
                    symbol = obj.optString("symbol", ""),
                    direction = obj.optInt("direction", 1),
                    netPnl = obj.optDouble("netPnl", 0.0),
                    notional = obj.optDouble("notional", 0.0),
                    entryTime = obj.optLong("entryTime", 0L),
                    exitTime = obj.optLong("exitTime", 0L),
                    exitReason = obj.optString("exitReason", ""),
                    feesTotal = obj.optDouble("feesTotal", 0.0),
                    borrowTotal = obj.optDouble("borrowTotal", 0.0),
                    slipBp = obj.optDouble("slipBp", 0.0)
                ))
            }
            arenaLlClosed = loadedArenaClosed
            val arenaEventsArr = root.optJSONArray("arenaEvents") ?: JSONArray()
            val loadedArenaEvents = ArrayList<String>()
            for (i in 0 until arenaEventsArr.length()) {
                loadedArenaEvents.add(arenaEventsArr.optString(i, ""))
            }
            arenaEvents = loadedArenaEvents
            fun loadHist(key: String): List<Double> {
                val arr = root.optJSONArray(key) ?: return listOf(1000.0)
                val list = ArrayList<Double>()
                for (i in 0 until arr.length()) list.add(arr.optDouble(i, 1000.0))
                return if (list.isEmpty()) listOf(1000.0) else list
            }
            arenaHistTrend = loadHist("arenaHistTrend")
            arenaHistLl = loadHist("arenaHistLl")
            arenaHistBasket = loadHist("arenaHistBasket")
            arenaHistCash = loadHist("arenaHistCash")
            activeSegment = root.optString("activeSegment", SEGMENT_V23)
            trendShadowChecks = root.optInt("trendShadowChecks", 0)
            arenaWmStartedMs = root.optLong("arenaWmStartedMs", 0L)
            arenaWmCash = root.optDouble("arenaWmCash", 1000.0)
            val wmQtyObj = root.optJSONObject("arenaWmQty")
            if (wmQtyObj != null) {
                val loadedWmQty = HashMap<String, Double>()
                val wmKeys = wmQtyObj.keys()
                while (wmKeys.hasNext()) {
                    val sym = wmKeys.next()
                    loadedWmQty[sym] = wmQtyObj.optDouble(sym, 0.0)
                }
                arenaWmQty = loadedWmQty
            }
            arenaWmFees = root.optDouble("arenaWmFees", 0.0)
            arenaWmHist = loadHist("arenaWmHist")
            arenaWmLastRebalanceMs = root.optLong("arenaWmLastRebalanceMs", 0L)
            arenaWmRebalances = root.optInt("arenaWmRebalances", 0)
            val wmRetArr = root.optJSONArray("arenaWmWeeklyReturns")
            if (wmRetArr != null) {
                val loadedWmRet = ArrayList<Double>()
                for (i in 0 until wmRetArr.length()) loadedWmRet.add(wmRetArr.optDouble(i, 0.0))
                arenaWmWeeklyReturns = loadedWmRet
            }
            arenaWmLastRebalanceEquity = root.optDouble("arenaWmLastRebalanceEquity", 1000.0)
            arenaWmSignalText = root.optString(
                "arenaWmSignalText", "بانتظار أول شموع يومية كاملة (31+ يومًا لكل عملة)."
            )
            arenaWmWeightsText = root.optString("arenaWmWeightsText", "نقد 100% حتى أول موازنة.")
            arenaWmStopped = root.optBoolean("arenaWmStopped", false)
            arenaWmStopReason = root.optString("arenaWmStopReason", "")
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
