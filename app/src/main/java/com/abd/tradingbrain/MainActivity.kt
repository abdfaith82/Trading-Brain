package com.abd.tradingbrain

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.max

private val BgColor = Color(0xFF0B1220)
private val CardColor = Color(0xFF16213A)
private val AccentColor = Color(0xFF2DD4BF)
private val AmberColor = Color(0xFFF59E0B)
private val RedColor = Color(0xFFEF4444)
private val GreenColor = Color(0xFF22C55E)
private val TextColor = Color(0xFFE5EDF7)
private val MutedColor = Color(0xFF93A4BC)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            TradingBrainApp()
        }
    }
}

@Composable
fun TradingBrainApp() {
    val ctx = LocalContext.current
    val state = remember { BrainStore.get(ctx.applicationContext) }
    val scope = rememberCoroutineScope()
    var confirmReset by remember { mutableStateOf(false) }
    var showSections by remember { mutableStateOf(false) }
    var showArena by remember { mutableStateOf(false) }
    // شاشة سجل كاملة: (النوع، البدء من النهاية؟) — null يعني مغلقة.
    var logView by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    // قاعدة الرجوع: السجل الكامل أولًا، ثم الأقسام للوحة، والخروج
    // فقط من جذر اللوحة بضغطة مزدوجة (داخل MissionControl).
    BackHandler(enabled = logView != null) { logView = null }
    // الحلبة تعود لما تحتها (لوحة أو أقسام)؛ الخروج فقط من جذر اللوحة.
    BackHandler(enabled = showArena && logView == null) { showArena = false }
    BackHandler(enabled = showSections && logView == null && !showArena) { showSections = false }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    LaunchedEffect(Unit) {
        if (state.backgroundEnabled && !state.serviceRunning) {
            try {
                startBrainService(ctx)
            } catch (e: Exception) {
                // يبقى المفتاح مفعّلًا؛ المحاولة التالية عند فتح التطبيق.
            }
        }
        while (true) {
            state.refresh()
            delay(30000L)
        }
    }

    // أسعار حية bid/ask بين الدقائق: 5 ثوانٍ، أو 15 في وضع البيانات الخفيفة.
    LaunchedEffect(state.lightData) {
        while (true) {
            state.refreshTicks()
            delay(if (state.lightData) 15000L else 5000L)
        }
    }

    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = AccentColor,
            background = BgColor,
            surface = CardColor,
            onBackground = TextColor,
            onSurface = TextColor
        )
    ) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
            Surface(modifier = Modifier.fillMaxSize(), color = BgColor) {
                val openLog = logView
                if (showArena && openLog == null) {
                    ArenaScreen(state = state, onBack = { showArena = false })
                } else if (openLog != null) {
                    FullLogScreen(
                        state = state,
                        kind = openLog.first,
                        startAtEnd = openLog.second,
                        onBack = { logView = null }
                    )
                } else if (!showSections) {
                    MissionControl(
                        state = state,
                        onOpenSections = { showSections = true },
                        onRefresh = { scope.launch { state.refresh() } },
                        onOpenLog = { logView = Pair("audit", true) },
                        onOpenArena = { showArena = true },
                        onOpenOrders = { logView = Pair("orders", true) }
                    )
                } else Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OutlinedButton(onClick = { showSections = false }) {
                        Text(text = "← عودة إلى لوحة القيادة")
                    }
                    Text(
                        text = "عقل التداول — Trading Brain",
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold,
                        color = TextColor
                    )
                    Text(
                        text = "مختبر تداول ورقي شفاف إحصائيًا: يقيس ويشرح كل قرار ويعرض عدم اليقين — Lead-Lag واتجاه 15د ظل تعليمي، زخم أسبوعي تجريبي بالحلبة",
                        fontSize = 13.sp,
                        color = MutedColor
                    )

                    Card(
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF3A2A10)),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "شارة دائمة: ورقي — لا أموال حقيقية. لا تنفيذ حقيقي، لا مفاتيح منصات، " +
                                "لا حفظ أموال، لا توصيات شخصية، ولا أرباح مضمونة. هذا مختبر قياس وشرح، " +
                                "لا بوت ربح. مع تفعيل الخلفية يستمر القياس والشاشة مطفأة.",
                            fontSize = 13.sp,
                            color = Color(0xFFFDE68A),
                            modifier = Modifier.padding(12.dp)
                        )
                    }

                    SectionCard(title = "الحالة والرصيد الورقي") {
                        Text(text = state.status, fontSize = 13.sp, color = MutedColor)
                        Text(
                            text = "آخر تحديث: ${fmtTime(state.lastUpdate)}" +
                                if (state.loading) " — جارٍ التحديث…" else "",
                            fontSize = 12.sp,
                            color = MutedColor
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            StatBox(
                                label = "الرصيد الورقي",
                                value = fmtMoney(state.equity()),
                                modifier = Modifier.weight(1f)
                            )
                            StatBox(
                                label = "غير محقق",
                                value = fmtMoney(state.unrealized()),
                                modifier = Modifier.weight(1f)
                            )
                            StatBox(
                                label = "مراكز مفتوحة",
                                value = "${state.positions.size} / 3",
                                modifier = Modifier.weight(1f)
                            )
                        }
                        if (state.killSwitch) {
                            Text(
                                text = "زر الإيقاف الفوري مفعّل — لا صفقات جديدة.",
                                fontSize = 13.sp,
                                color = RedColor,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        if (state.dailyHalted) {
                            Text(
                                text = "حد الخسارة اليومي 2% أوقف التداول لهذا اليوم.",
                                fontSize = 13.sp,
                                color = AmberColor,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = { scope.launch { state.refresh() } },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(text = "تحديث الآن")
                            }
                            if (state.killSwitch) {
                                Button(
                                    onClick = { state.resumeAfterKill() },
                                    colors = ButtonDefaults.buttonColors(containerColor = GreenColor),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(text = "استئناف التداول")
                                }
                            } else {
                                Button(
                                    onClick = { state.killNow() },
                                    colors = ButtonDefaults.buttonColors(containerColor = RedColor),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(text = "إيقاف فوري وإغلاق الكل")
                                }
                            }
                        }
                    }

                    BackgroundSection(
                        state = state,
                        onRequestNotificationPermission = {
                            if (Build.VERSION.SDK_INT >= 33 &&
                                ContextCompat.checkSelfPermission(
                                    ctx, Manifest.permission.POST_NOTIFICATIONS
                                ) != PackageManager.PERMISSION_GRANTED
                            ) {
                                notificationPermissionLauncher.launch(
                                    Manifest.permission.POST_NOTIFICATIONS
                                )
                            }
                        }
                    )

                    SectionCard(title = "🏟️ الحلبة — Arena") {
                        Text(
                            text = "جدول صدارة حي لخمسة منافسين ورقيين من 1000$: اتجاه 15د ظل " +
                                "تعليمي، Lead-Lag افتراضي داخل الحلبة فقط، سلة العملات السبع، " +
                                "زخم أسبوعي بطيء تجريبي، ونقد — بفترات ثقة ووسوم سلوك وحالة بقاء.",
                            fontSize = 13.sp,
                            color = MutedColor
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Button(
                            onClick = { showArena = true },
                            colors = ButtonDefaults.buttonColors(containerColor = AmberColor),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "افتح الحلبة 🏟️",
                                color = Color(0xFF1A1205),
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    SectionCard(title = "منحنى الرصيد الورقي") {
                        EquityCurve(points = state.equityHistory)
                        Text(
                            text = "يبدأ من 1000$ ويُحدَّث مع كل تحديث وإغلاق، بعد الرسوم والانزلاق.",
                            fontSize = 12.sp,
                            color = MutedColor
                        )
                    }

                    PricesSection(state = state)
                    LeadLagSection(state = state)
                    TrendSection(state = state)
                    FairSection(state = state)
                    AgentsSection(state = state)
                    PositionsSection(state = state)
                    SettingsSection(state = state)
                    StatsSection(state = state)
                    ConfidenceSection(state = state)
                    BreakersSection(state = state)
                    RejectionSection(state = state)
                    AgentResultsSection(state = state)
                    OrdersSection(
                        state = state,
                        onOpenLog = { atEnd -> logView = Pair("orders", atEnd) }
                    )

                    SectionCard(title = "الاختبار الرجعي (Backtest)") {
                        Text(
                            text = "يجلب تاريخ 3 أيام (ترقيم صفحات) ويشغّل المحركين منفصلين " +
                                "بنفس العتبات والتكاليف، منفصلًا تمامًا عن التداول الورقي الحي.",
                            fontSize = 13.sp,
                            color = MutedColor
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Button(
                            onClick = { scope.launch { state.runBacktest() } },
                            enabled = !state.backtestRunning,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(text = if (state.backtestRunning) "جارٍ الاختبار…" else "تشغيل الاختبار الرجعي")
                        }
                        val result = state.backtestResult
                        if (result != null) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = "صفقات: ${result.trades} — فوز: ${result.wins} " +
                                    "(${fmtNum(result.winRate, 1)}%) — صافي: ${fmtMoney(result.netPnl)}",
                                fontSize = 14.sp,
                                color = TextColor
                            )
                            Text(
                                text = "رصيد نهائي افتراضي: ${fmtMoney(result.finalEquity)} — " +
                                    "عائد متوقع/صفقة: ${fmtMoney(result.expectancy)} — " +
                                    "أقصى تراجع: ${fmtNum(result.maxDrawdownPct, 2)}%",
                                fontSize = 13.sp,
                                color = MutedColor
                            )
                            Text(text = result.note, fontSize = 12.sp, color = AmberColor)
                        }
                        val trendResult = state.trendBacktestResult
                        if (trendResult != null) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = "اتجاه 15د تجريبي — صفقات: ${trendResult.trades} — " +
                                    "فوز: ${trendResult.wins} (${fmtNum(trendResult.winRate, 1)}%) — " +
                                    "صافي: ${fmtMoney(trendResult.netPnl)}",
                                fontSize = 14.sp,
                                color = TextColor
                            )
                            Text(
                                text = "عائد متوقع/صفقة: ${fmtMoney(trendResult.expectancy)} — " +
                                    "أقصى تراجع: ${fmtNum(trendResult.maxDrawdownPct, 2)}%",
                                fontSize = 13.sp,
                                color = MutedColor
                            )
                            Text(text = trendResult.note, fontSize = 12.sp, color = AmberColor)
                        }
                    }

                    LongBacktestSection(state = state, scope = scope)
                    ExperimentsSection(
                        state = state,
                        onOpenLog = { atEnd -> logView = Pair("experiments", atEnd) }
                    )
                    AuditSection(
                        state = state,
                        onOpenLog = { atEnd -> logView = Pair("audit", atEnd) }
                    )
                    DisclosuresSection()

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                val intent = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_SUBJECT, "تصدير مختبر عقل التداول")
                                    putExtra(Intent.EXTRA_TEXT, state.exportText())
                                }
                                ctx.startActivity(Intent.createChooser(intent, "مشاركة التصدير النصي"))
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(text = "تصدير نصي شامل")
                        }
                        OutlinedButton(
                            onClick = {
                                if (confirmReset) {
                                    state.resetPaper()
                                    confirmReset = false
                                } else {
                                    confirmReset = true
                                }
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(text = if (confirmReset) "تأكيد إعادة التعيين؟" else "إعادة تعيين 1000$")
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                val intent = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/csv"
                                    putExtra(Intent.EXTRA_SUBJECT, "صفقات عقل التداول CSV")
                                    putExtra(Intent.EXTRA_TEXT, state.exportCsv())
                                }
                                ctx.startActivity(Intent.createChooser(intent, "مشاركة CSV"))
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(text = "تصدير CSV")
                        }
                        OutlinedButton(
                            onClick = {
                                val intent = Intent(Intent.ACTION_SEND).apply {
                                    type = "application/json"
                                    putExtra(Intent.EXTRA_SUBJECT, "تصدير عقل التداول JSON")
                                    putExtra(Intent.EXTRA_TEXT, state.exportJson())
                                }
                                ctx.startActivity(Intent.createChooser(intent, "مشاركة JSON"))
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(text = "تصدير JSON")
                        }
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                }
            }
        }
    }
}

@Composable
fun SectionCard(title: String, content: @Composable () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = CardColor),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(
                text = title,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                color = AccentColor
            )
            Spacer(modifier = Modifier.height(8.dp))
            content()
        }
    }
}

@Composable
fun StatBox(label: String, value: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .background(Color(0xFF0F1B30), RoundedCornerShape(10.dp))
            .padding(10.dp)
    ) {
        Text(text = label, fontSize = 11.sp, color = MutedColor)
        Text(text = value, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = TextColor)
    }
}

@Composable
fun EquityCurve(points: List<Double>) {
    if (points.size < 2) {
        Text(
            text = "بانتظار نقاط كافية لرسم المنحنى (يتجمع مع التحديثات).",
            fontSize = 13.sp,
            color = MutedColor
        )
        return
    }
    val minValue = points.minOrNull() ?: 1000.0
    val maxValue = points.maxOrNull() ?: 1000.0
    val range = max(1.0, maxValue - minValue)
    val rising = points.last() >= points.first()
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(140.dp)
            .background(Color(0xFF0F1B30), RoundedCornerShape(10.dp))
            .padding(8.dp)
    ) {
        val stepX = if (points.size > 1) size.width / (points.size - 1) else size.width
        var previous: Offset? = null
        for (index in points.indices) {
            val x = stepX * index
            val fraction = ((points[index] - minValue) / range).toFloat()
            val y = size.height - fraction * size.height
            val current = Offset(x, y)
            val prev = previous
            if (prev != null) {
                drawLine(
                    color = if (rising) GreenColor else RedColor,
                    start = prev,
                    end = current,
                    strokeWidth = 3f
                )
            }
            previous = current
        }
    }
    Text(
        text = "الأدنى ${fmtMoney(minValue)} — الأعلى ${fmtMoney(maxValue)} — الحالي ${fmtMoney(points.last())}",
        fontSize = 12.sp,
        color = MutedColor
    )
}

@Composable
fun PricesSection(state: BrainState) {
    SectionCard(title = "الأسعار الحية (USDT)") {
        if (state.candles.isEmpty()) {
            Text(text = "لا أسعار بعد — بانتظار أول تحديث ناجح.", fontSize = 13.sp, color = MutedColor)
            return@SectionCard
        }
        for (sym in SYMBOLS) {
            val list = state.candles[sym] ?: continue
            if (list.isEmpty()) continue
            val price = list.last().close
            val hourAgo = list[max(0, list.size - 61)].close
            val changePct = if (hourAgo > 0.0) (price / hourAgo - 1.0) * 100.0 else 0.0
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = sym,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = TextColor,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = fmtPrice(price),
                    fontSize = 14.sp,
                    color = TextColor,
                    modifier = Modifier.weight(1.4f)
                )
                Text(
                    text = "${if (changePct >= 0.0) "+" else ""}${fmtNum(changePct, 2)}% / ساعة",
                    fontSize = 13.sp,
                    color = if (changePct >= 0.0) GreenColor else RedColor,
                    modifier = Modifier.weight(1.4f)
                )
            }
        }
        Text(
            text = "المصدر: Binance Vision العام بلا مفتاح (واحتياطي Coinbase)، شموع دقيقة. عند فشل الشبكة تبقى آخر أسعار معروضة.",
            fontSize = 11.sp,
            color = MutedColor
        )
    }
}

@Composable
fun LeadLagSection(state: BrainState) {
    SectionCard(title = "Lead-Lag — ظل تعليمي (لا صفقات)") {
        Text(
            text = "موقوف كصفقات في v2.0: تأخره الحقيقي بالثواني، وبياناتنا بالدقائق، " +
                "فلا يجتاز تكاليف 14bp كما أظهرت المعايرة. يبقى مقياس تباعد وجودة بيانات: " +
                "ρ الارتباط، β البيتا، k* التأخر، والحافة بعد التكاليف — للشرح فقط.",
            fontSize = 12.sp,
            color = MutedColor
        )
        Spacer(modifier = Modifier.height(6.dp))
        if (state.signals.isEmpty()) {
            Text(text = "بانتظار بيانات كافية لحساب الارتباط.", fontSize = 13.sp, color = MutedColor)
            return@SectionCard
        }
        Row(modifier = Modifier.fillMaxWidth()) {
            HeaderCell(text = "العملة", modifier = Modifier.weight(1f))
            HeaderCell(text = "ρ", modifier = Modifier.weight(0.8f))
            HeaderCell(text = "β", modifier = Modifier.weight(0.8f))
            HeaderCell(text = "k*", modifier = Modifier.weight(0.6f))
            HeaderCell(text = "حافة bp", modifier = Modifier.weight(1f))
            HeaderCell(text = "اتجاه", modifier = Modifier.weight(1f))
        }
        for (sig in state.signals) {
            val dirText = when {
                sig.direction > 0 -> "شراء"
                sig.direction < 0 -> "بيع ورقي"
                else -> "—"
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 3.dp)
            ) {
                BodyCell(text = sig.symbol, modifier = Modifier.weight(1f), bold = true)
                BodyCell(text = fmtNum(sig.corr, 2), modifier = Modifier.weight(0.8f))
                BodyCell(text = fmtNum(sig.beta, 2), modifier = Modifier.weight(0.8f))
                BodyCell(text = "${sig.lagMin}د", modifier = Modifier.weight(0.6f))
                BodyCell(
                    text = fmtNum(sig.edgeBp, 1),
                    modifier = Modifier.weight(1f),
                    color = if (sig.edgeBp >= state.edgeThresholdBp) GreenColor else MutedColor
                )
                BodyCell(text = dirText, modifier = Modifier.weight(1f))
            }
        }
        val impulse = state.signals.firstOrNull()?.impulseBp ?: 0.0
        Text(
            text = "نبضة BTC الأخيرة: ${fmtNum(impulse, 1)}bp. عتبة الارتباط ${fmtNum(state.corrThreshold, 2)} " +
                "وعتبة الحافة ${fmtNum(state.edgeThresholdBp, 1)}bp من الإعدادات.",
            fontSize = 12.sp,
            color = MutedColor
        )
    }
}

@Composable
fun TrendSection(state: BrainState) {
    SectionCard(title = "محرك اتجاه 15 دقيقة — تجريبي") {
        Text(
            text = "زخم ساعتين (0.3%+) مع EMA20/EMA50 ووقف ATR. يبقى تجريبيًا موسومًا " +
                "بإحصاءات منفصلة وبطاقة ثقة، وغير مثبت الربحية؛ قواطع المخاطر تمنع " +
                "مراكزه عند قدم البيانات أو تعرض العنقود أو التراجع.",
            fontSize = 12.sp,
            color = MutedColor
        )
        Spacer(modifier = Modifier.height(6.dp))
        if (state.trendSignals.isEmpty()) {
            Text(text = "بانتظار شموع 15 دقيقة.", fontSize = 13.sp, color = MutedColor)
            return@SectionCard
        }
        Row(modifier = Modifier.fillMaxWidth()) {
            HeaderCell(text = "العملة", modifier = Modifier.weight(1f))
            HeaderCell(text = "زخم 2س", modifier = Modifier.weight(1f))
            HeaderCell(text = "ATR", modifier = Modifier.weight(0.8f))
            HeaderCell(text = "إشارة", modifier = Modifier.weight(1f))
        }
        for (sig in state.trendSignals) {
            val dirText = when {
                sig.direction > 0 -> "شراء"
                sig.direction < 0 -> "بيع ورقي"
                else -> "انتظار"
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 3.dp)
            ) {
                BodyCell(text = sig.symbol, modifier = Modifier.weight(1f), bold = true)
                BodyCell(
                    text = "${if (sig.rocPct >= 0.0) "+" else ""}${fmtNum(sig.rocPct, 2)}%",
                    modifier = Modifier.weight(1f),
                    color = if (sig.rocPct >= 0.0) GreenColor else RedColor
                )
                BodyCell(text = "${fmtNum(sig.atrPct, 2)}%", modifier = Modifier.weight(0.8f))
                BodyCell(
                    text = dirText,
                    modifier = Modifier.weight(1f),
                    color = if (sig.direction != 0) AmberColor else MutedColor
                )
            }
        }
    }
}

@Composable
fun FairSection(state: BrainState) {
    SectionCard(title = "محرك الاحتمال العادل — تقدير لا سعر سوق") {
        Text(
            text = "نموذج لوجستي: زخم 5/15 دقيقة مخفّضًا مقسومًا على التقلب المتوقع. " +
                "الحافة مقابل مرجع 50%. هذا ليس سعر Polymarket ولا توقع مضمون.",
            fontSize = 12.sp,
            color = MutedColor
        )
        Spacer(modifier = Modifier.height(6.dp))
        val rows = Engine.fairRows(state.candles)
        if (rows.isEmpty()) {
            Text(text = "بانتظار البيانات.", fontSize = 13.sp, color = MutedColor)
            return@SectionCard
        }
        Row(modifier = Modifier.fillMaxWidth()) {
            HeaderCell(text = "العملة", modifier = Modifier.weight(1f))
            HeaderCell(text = "صعود 5د", modifier = Modifier.weight(1f))
            HeaderCell(text = "صعود 15د", modifier = Modifier.weight(1f))
            HeaderCell(text = "حافة 5د", modifier = Modifier.weight(1f))
        }
        for (row in rows) {
            val edgePp = (row.p5 - 0.5) * 100.0
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 3.dp)
            ) {
                BodyCell(text = row.symbol, modifier = Modifier.weight(1f), bold = true)
                BodyCell(text = "${fmtNum(row.p5 * 100.0, 0)}%", modifier = Modifier.weight(1f))
                BodyCell(text = "${fmtNum(row.p15 * 100.0, 0)}%", modifier = Modifier.weight(1f))
                BodyCell(
                    text = "${if (edgePp >= 0.0) "+" else ""}${fmtNum(edgePp, 1)}pp",
                    modifier = Modifier.weight(1f),
                    color = if (abs(edgePp) >= 3.0) AmberColor else MutedColor
                )
            }
        }
    }
}

@Composable
fun AgentsSection(state: BrainState) {
    SectionCard(title = "خط الوكلاء") {
        Text(text = state.pipelineSummary, fontSize = 13.sp, color = TextColor)
        Spacer(modifier = Modifier.height(8.dp))
        AgentRow(name = "1) الماسح", desc = "يرصد نبضة BTC والفرص المرشحة، لا يتداول أبدًا.")
        AgentRow(name = "2) فاحص المخاطر", desc = "ارتباط، تقلب مفرط، بيانات قديمة، حد المراكز.")
        AgentRow(name = "3) وكيل الرفض", desc = "يرفض أي صفقة دون عتبات الحافة والارتباط والاحتمال العادل، مع سبب مكتوب.")
        AgentRow(name = "4) محدّد الحجم", desc = "مخاطرة ${fmtNum(state.riskPct, 2)}% للصفقة، سقف مركز 25%، بلا رافعة.")
        AgentRow(name = "5) المنفّذ الورقي", desc = "يفتح/يغلق محاكاة فقط، برسوم 0.05% وانزلاق 0.02% لكل جهة.")
        AgentRow(name = "6) المسجّل", desc = "يكتب سبب كل دخول وخروج ورفض في سجل التدقيق.")
        AgentRow(name = "7) مراقب الرصيد", desc = "حد خسارة يومي 2% وزر إيقاف فوري يغلق الكل.")
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = "عدّادات الرفض (Lead-Lag): فحوص ${state.checksCount} — نبضة ضعيفة " +
                "${state.rejectImpulse}، ارتباط ${state.rejectCorr}، حافة ${state.rejectEdge}، " +
                "أخرى ${state.rejectOther}.",
            fontSize = 13.sp,
            color = TextColor
        )
        Text(text = state.nearestSignal, fontSize = 12.sp, color = AmberColor)
    }
}

@Composable
fun AgentRow(name: String, desc: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
    ) {
        Text(
            text = name,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            color = AccentColor,
            modifier = Modifier.weight(1.1f)
        )
        Text(
            text = desc,
            fontSize = 12.sp,
            color = MutedColor,
            modifier = Modifier.weight(2.2f)
        )
    }
}

@Composable
fun PositionsSection(state: BrainState) {
    SectionCard(title = "المراكز الورقية المفتوحة") {
        if (state.positions.isEmpty()) {
            Text(
                text = "لا مراكز مفتوحة. وكيل الرفض يمنع الصفقات الضعيفة بدل ملء الشاشة بالحركة.",
                fontSize = 13.sp,
                color = MutedColor
            )
            return@SectionCard
        }
        for (pos in state.positions) {
            val price = state.latestPrice(pos.symbol) ?: pos.entryPrice
            val pnl = pos.direction * (price - pos.entryPrice) * pos.qty
            val dirText = if (pos.direction > 0) "شراء" else "بيع ورقي"
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF0F1B30), RoundedCornerShape(10.dp))
                    .padding(10.dp)
            ) {
                Text(
                    text = "$dirText ${pos.symbol} (${pos.engine}) — حجم ${fmtMoney(pos.notional)} — " +
                        "ربح/خسارة غير محقق ${fmtMoney(pnl)}",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (pnl >= 0.0) GreenColor else RedColor
                )
                Text(
                    text = "دخول ${fmtPrice(pos.entryPrice)} — حالي ${fmtPrice(price)} — " +
                        "وقف ${fmtPrice(pos.stopPrice)} — هدف ${fmtPrice(pos.takePrice)} — " +
                        "انتهاء زمني ${fmtTime(pos.expiryTime)}",
                    fontSize = 12.sp,
                    color = MutedColor
                )
                Text(text = pos.reason, fontSize = 12.sp, color = MutedColor)
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedButton(onClick = { state.closeManually(pos) }) {
                    Text(text = "إغلاق يدوي الآن")
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}

@Composable
fun SettingsSection(state: BrainState) {
    SectionCard(title = "الإعدادات") {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "التداول الورقي التلقائي",
                fontSize = 14.sp,
                color = TextColor,
                modifier = Modifier.weight(1f)
            )
            Switch(
                checked = state.autoTrade,
                onCheckedChange = { value ->
                    state.autoTrade = value
                    state.noteToggleChange()
                }
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "دخول اتجاه 15د (مطفأ = ظل تعليمي)",
                fontSize = 14.sp,
                color = TextColor,
                modifier = Modifier.weight(1f)
            )
            Switch(
                checked = state.trendEnabled,
                onCheckedChange = { value -> state.updateTrendEnabled(value) }
            )
        }
        Text(
            text = if (state.trendEnabled) {
                "⚠️ اتجاه 15د مفعّل يدويًا رغم 78 صفقة بلا حافة؛ مقطع تجربة جديد موثق."
            } else {
                "اتجاه 15د ظل تعليمي — أُوقف بعد 78 صفقة بلا حافة (فوز 33.3%، " +
                    "عائد متوقع -\$0.52). إشاراته تستمر بلا دخول: ${state.trendShadowNearest} " +
                    "إعادة تفعيله تبدأ مقطع تجربة جديدًا وتُسجل بسجل التجارب."
            },
            fontSize = 12.sp,
            color = MutedColor
        )
        Text(
            text = "عتبة الارتباط ρ: ${fmtNum(state.corrThreshold, 2)}",
            fontSize = 13.sp,
            color = TextColor
        )
        Slider(
            value = state.corrThreshold.toFloat(),
            onValueChange = { state.corrThreshold = it.toDouble() },
            onValueChangeFinished = { state.updateSettings() },
            valueRange = 0.30f..0.90f
        )
        Text(
            text = "عتبة الحافة بعد التكاليف: ${fmtNum(state.edgeThresholdBp, 1)}bp",
            fontSize = 13.sp,
            color = TextColor
        )
        Slider(
            value = state.edgeThresholdBp.toFloat(),
            onValueChange = { state.edgeThresholdBp = it.toDouble() },
            onValueChangeFinished = { state.updateSettings() },
            valueRange = -20f..30f
        )
        Text(
            text = "المخاطرة للصفقة: ${fmtNum(state.riskPct, 2)}% (حد أقصى صارم 2%)",
            fontSize = 13.sp,
            color = TextColor
        )
        Slider(
            value = state.riskPct.toFloat(),
            onValueChange = { state.riskPct = it.toDouble() },
            onValueChangeFinished = { state.updateSettings() },
            valueRange = 0.1f..2.0f
        )
        Text(
            text = "عتبات v1.2 معايرة على 28 يومًا (ρ=0.60، حافة 10bp). خفضها زاد الخسارة في المعايرة.",
            fontSize = 12.sp,
            color = MutedColor
        )
    }
}

@Composable
fun StatsSection(state: BrainState) {
    SectionCard(title = "إحصاءات صادقة بعد التكاليف") {
        val trades = state.closed.size
        val wins = state.closed.count { it.netPnl > 0.0 }
        val net = state.closed.sumOf { it.netPnl }
        val winRate = if (trades == 0) 0.0 else wins * 100.0 / trades
        val expectancy = if (trades == 0) 0.0 else net / trades
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            StatBox(label = "صفقات مغلقة", value = "$trades", modifier = Modifier.weight(1f))
            StatBox(
                label = "نسبة الفوز",
                value = "${fmtNum(winRate, 1)}%",
                modifier = Modifier.weight(1f)
            )
            StatBox(
                label = "صافي الربح/الخسارة",
                value = fmtMoney(net),
                modifier = Modifier.weight(1f)
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            StatBox(
                label = "عائد متوقع/صفقة",
                value = fmtMoney(expectancy),
                modifier = Modifier.weight(1f)
            )
            StatBox(
                label = "أقصى تراجع",
                value = "${fmtNum(state.maxDrawdownPct(), 2)}%",
                modifier = Modifier.weight(1f)
            )
            StatBox(
                label = "سيولة ورقية متاحة",
                value = fmtMoney(state.cashAvailable()),
                modifier = Modifier.weight(1f)
            )
        }
        val leadStats = state.engineStats("Lead-Lag")
        val trendStats = state.engineStats("اتجاه 15د")
        Text(
            text = "Lead-Lag: ${leadStats.first} صفقة، فوز ${fmtNum(leadStats.second, 1)}%، " +
                "عائد متوقع/صفقة ${fmtMoney(leadStats.third)}.",
            fontSize = 13.sp,
            color = TextColor
        )
        Text(
            text = "اتجاه 15د تجريبي: ${trendStats.first} صفقة، فوز ${fmtNum(trendStats.second, 1)}%، " +
                "عائد متوقع/صفقة ${fmtMoney(trendStats.third)}.",
            fontSize = 13.sp,
            color = TextColor
        )
        if (trades < 30) {
            Text(
                text = "تنبيه إحصائي: أقل من 30 صفقة مغلقة لا يثبت أي حافة، مهما بدت النسبة جميلة.",
                fontSize = 12.sp,
                color = AmberColor
            )
        }
    }
}

@Composable
fun AuditSection(state: BrainState, onOpenLog: (Boolean) -> Unit = {}) {
    SectionCard(title = "سجل التدقيق — سبب كل قرار") {
        LogNavButtons(total = state.audit.size, onOpenLog = onOpenLog)
        Spacer(modifier = Modifier.height(6.dp))
        if (state.audit.isEmpty()) {
            Text(text = "السجل فارغ بعد؛ سيظهر أول قرار مع أول تحديث.", fontSize = 13.sp, color = MutedColor)
            return@SectionCard
        }
        for (entry in state.audit.takeLast(60).reversed()) {
            Text(
                text = "${fmtTime(entry.time)} [${entry.agent}] ${entry.text}",
                fontSize = 12.sp,
                color = MutedColor,
                modifier = Modifier.padding(vertical = 2.dp)
            )
        }
    }
}

@Composable
fun HeaderCell(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        fontSize = 12.sp,
        fontWeight = FontWeight.Bold,
        color = MutedColor,
        modifier = modifier
    )
}

@Composable
fun BodyCell(
    text: String,
    modifier: Modifier = Modifier,
    bold: Boolean = false,
    color: Color = TextColor
) {
    Text(
        text = text,
        fontSize = 13.sp,
        fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
        color = color,
        modifier = modifier
    )
}

@Composable
fun BackgroundSection(state: BrainState, onRequestNotificationPermission: () -> Unit) {
    val ctx = LocalContext.current
    val powerManager = remember {
        ctx.getSystemService(android.content.Context.POWER_SERVICE) as PowerManager
    }
    var batteryExempt by remember {
        mutableStateOf(powerManager.isIgnoringBatteryOptimizations(ctx.packageName))
    }
    SectionCard(title = "التشغيل في الخلفية") {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "التشغيل في الخلفية",
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                color = TextColor,
                modifier = Modifier.weight(1f)
            )
            Switch(
                checked = state.backgroundEnabled,
                onCheckedChange = { value ->
                    state.updateBackgroundEnabled(value)
                    if (value) {
                        onRequestNotificationPermission()
                        try {
                            startBrainService(ctx)
                        } catch (e: Exception) {
                            state.log(
                                "الخدمة الأمامية",
                                "تعذر بدء الخدمة الآن؛ ستُحاول مجددًا عند فتح التطبيق."
                            )
                            state.save()
                        }
                    } else {
                        stopBrainService(ctx)
                    }
                }
            )
        }
        Text(
            text = if (state.serviceRunning) {
                "الحالة: الخدمة تعمل الآن — تحديث كل ~60 ثانية في الخلفية، " +
                    "وإغلاق المراكز عند الوقف أو الهدف أو الوقف الزمني حتى والشاشة مطفأة."
            } else if (state.backgroundEnabled) {
                "الحالة: المفتاح مفعّل لكن الخدمة ليست عاملة الآن؛ " +
                    "قد يكون النظام أوقفها — افتح التطبيق أو أعد تفعيل المفتاح."
            } else {
                "الحالة: متوقفة — التحديث والتداول الورقي يعملان أثناء فتح التطبيق فقط."
            },
            fontSize = 13.sp,
            color = if (state.serviceRunning) GreenColor else MutedColor
        )
        Text(
            text = "يظهر إشعار ثابت بالرصيد والمراكز وآخر تحديث، وفيه زر إيقاف. " +
                "بعد إعادة تشغيل الهاتف تحاول الخدمة العودة تلقائيًا إن كان المفتاح مفعّلًا؛ " +
                "بعض الهواتف تمنع ذلك، وعندها يكفي فتح التطبيق مرة واحدة.",
            fontSize = 12.sp,
            color = MutedColor
        )
        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "إشعارات فتح/إغلاق المراكز",
                fontSize = 14.sp,
                color = TextColor,
                modifier = Modifier.weight(1f)
            )
            Switch(
                checked = state.tradeNotifications,
                onCheckedChange = { value -> state.updateTradeNotifications(value) }
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        if (batteryExempt) {
            Text(
                text = "استثناء تحسين البطارية مفعّل لهذا التطبيق — جيد لاستمرار الخلفية.",
                fontSize = 13.sp,
                color = GreenColor
            )
        } else {
            Text(
                text = "على بعض الهواتف يقتل تحسين البطارية الخدمة بعد إطفاء الشاشة. " +
                    "استثنِ التطبيق منه ليستمر العمل في الخلفية بثبات.",
                fontSize = 12.sp,
                color = AmberColor
            )
            Spacer(modifier = Modifier.height(6.dp))
            OutlinedButton(
                onClick = {
                    try {
                        val intent = Intent(
                            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                            Uri.parse("package:" + ctx.packageName)
                        )
                        ctx.startActivity(intent)
                    } catch (e: Exception) {
                        try {
                            val fallback = Intent(
                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.parse("package:" + ctx.packageName)
                            )
                            ctx.startActivity(fallback)
                        } catch (e2: Exception) {
                            // لا صفحة إعدادات متاحة؛ يبقى الشرح ظاهرًا.
                        }
                    }
                    batteryExempt =
                        powerManager.isIgnoringBatteryOptimizations(ctx.packageName)
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(text = "استثناء التطبيق من تحسين البطارية")
            }
        }
        Text(
            text = "الثمن بصراحة: استهلاك بطارية وبيانات إضافي بسيط (جلب أسعار كل دقيقة)، " +
                "وبعض شركات الهواتف قد توقف الخدمة رغم ذلك.",
            fontSize = 11.sp,
            color = MutedColor
        )
    }
}


@Composable
fun ConfidenceSection(state: BrainState) {
    SectionCard(title = "بطاقة الثقة الإحصائية — الحكم الصريح") {
        Text(
            text = "نسبة الفوز بفترة Wilson 95%، والعائد المتوقع بفترة Bootstrap 95% " +
                "(2000 إعادة معاينة، بذرة ثابتة قابلة لإعادة الحساب).",
            fontSize = 12.sp,
            color = MutedColor
        )
        Spacer(modifier = Modifier.height(6.dp))
        for (card in state.confidenceCards()) {
            Text(
                text = "${card.engine}: ${card.trades} صفقة — فوز ${fmtNum(card.winRatePct, 1)}% " +
                    "[${fmtNum(card.winLowPct, 1)}، ${fmtNum(card.winHighPct, 1)}]",
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                color = TextColor
            )
            Text(
                text = "عائد متوقع/صفقة ${fmtMoney(card.expectancy)} " +
                    "[${fmtMoney(card.expLow)}، ${fmtMoney(card.expHigh)}]",
                fontSize = 13.sp,
                color = MutedColor
            )
            Text(text = card.verdict, fontSize = 13.sp, color = AmberColor)
            Spacer(modifier = Modifier.height(8.dp))
        }
        Text(
            text = "Kelly معطّل (صفر) ما دامت فترة ثقة الحافة تشمل الصفر؛ " +
                "الحجم الحالي بقاعدة مخاطرة ثابتة صغيرة، لا بمعادلة Kelly.",
            fontSize = 12.sp,
            color = MutedColor
        )
    }
}

@Composable
fun BreakersSection(state: BrainState) {
    SectionCard(title = "قواطع المخاطر") {
        val block = state.entryBlockReason()
        Text(
            text = if (block == null) {
                "لا قاطع مفعّل الآن — المراكز التجريبية مسموحة ضمن الحدود."
            } else {
                "قاطع مفعّل: $block"
            },
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            color = if (block == null) GreenColor else RedColor
        )
        Spacer(modifier = Modifier.height(6.dp))
        AgentRow(
            name = "قاطع البيانات",
            desc = "قدم الشموع أو نقص العملات أو فجواتها يوقف المراكز الجديدة مع شرح."
        )
        AgentRow(
            name = "قاطع العنقود/بيتا",
            desc = "التعرض الحالي بوزن بيتا ${fmtNum(state.betaExposurePct(), 0)}% من الرصيد؛ الحد 50%."
        )
        AgentRow(
            name = "سلم التراجع",
            desc = "التراجع من القمة ${fmtNum(state.drawdownFromPeakPct(), 1)}%؛ عند 5% تُنصّف " +
                "المخاطرة (الحالية الفعلية ${fmtNum(state.effectiveRiskPct(), 2)}%) وعند 10% تتوقف المراكز الجديدة."
        )
        AgentRow(
            name = "حدود ثابتة",
            desc = "مخاطرة 0.5% افتراضيًا وبحد أقصى 2%، خسارة يومية 2%، بلا رافعة، إيقاف فوري."
        )
    }
}

@Composable
fun LongBacktestSection(state: BrainState, scope: kotlinx.coroutines.CoroutineScope) {
    SectionCard(title = "اختبار سنوات Walk-forward — بحثي") {
        Text(
            text = "شموع يومية طويلة (حتى 1000 يوم ≈ 2.7 سنة من Binance Vision، والمدى الفعلي " +
                "يُعرض كما حُمّل) لاتجاه يومي بحثي — ليس محرك 15د الحي. تدريب 180 يومًا " +
                "لاختيار عتبة الزخم، حجب Purge/Embargo خمسة أيام، اختبار 90 يومًا، " +
                "حساسية تكاليف ×0.5 إلى ×3، ومرجعا شراء واحتفاظ BTC وسلة.",
            fontSize = 12.sp,
            color = MutedColor
        )
        Spacer(modifier = Modifier.height(8.dp))
        Button(
            onClick = { scope.launch { state.runLongBacktest() } },
            enabled = !state.longBacktestRunning,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = if (state.longBacktestRunning) {
                    "جارٍ جلب السنوات والاختبار…"
                } else {
                    "تشغيل اختبار السنوات"
                }
            )
        }
        val result = state.longBacktestResult
        if (result != null) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "${result.daysUsed} يوم، ${result.symbolsUsed} عملات، ${result.windows} نافذة — " +
                    "صفقات اختبار ${result.trades}، فوز ${fmtNum(result.winRatePct, 1)}%، " +
                    "صافي ${fmtMoney(result.netPnl)} (${fmtNum(result.strategyPct, 1)}%)",
                fontSize = 14.sp,
                color = TextColor
            )
            Text(
                text = "عائد متوقع/صفقة ${fmtMoney(result.expectancy)} " +
                    "[${fmtMoney(result.expLow)}، ${fmtMoney(result.expHigh)}] Bootstrap 95%",
                fontSize = 13.sp,
                color = MutedColor
            )
            Text(
                text = "Sharpe ${fmtNum(result.sharpe, 2)} — Sortino ${fmtNum(result.sortino, 2)} — " +
                    "Calmar ${fmtNum(result.calmar, 2)} — أقصى تراجع ${fmtNum(result.maxDrawdownPct, 1)}%",
                fontSize = 13.sp,
                color = MutedColor
            )
            Text(
                text = "مرجع شراء واحتفاظ: BTC ${fmtNum(result.benchBtcPct, 1)}% — " +
                    "سلة متساوية ${fmtNum(result.benchBasketPct, 1)}% (كامل المدى المحمّل)",
                fontSize = 13.sp,
                color = MutedColor
            )
            for ((mult, net) in result.costSensitivity) {
                Text(
                    text = "حساسية التكاليف ×${fmtNum(mult, 1)}: صافي ${fmtMoney(net)}",
                    fontSize = 12.sp,
                    color = if (net >= 0.0) GreenColor else RedColor
                )
            }
            Text(text = result.note, fontSize = 12.sp, color = AmberColor)
        }
    }
}

@Composable
fun ExperimentsSection(state: BrainState, onOpenLog: (Boolean) -> Unit = {}) {
    SectionCard(title = "سجل التجارب") {
        LogNavButtons(total = state.experiments.size, onOpenLog = onOpenLog)
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "كل تغيير إعدادات أو عتبات أو اختبار يُسجل هنا بتاريخه، " +
                "حتى لا تُخفى المحاولات الفاشلة ولا تُعاد كتابة التاريخ.",
            fontSize = 12.sp,
            color = MutedColor
        )
        Spacer(modifier = Modifier.height(6.dp))
        if (state.experiments.isEmpty()) {
            Text(text = "لا تجارب مسجلة بعد.", fontSize = 13.sp, color = MutedColor)
            return@SectionCard
        }
        for (entry in state.experiments.takeLast(40).reversed()) {
            Text(
                text = "${fmtTime(entry.time)} [${entry.kind}] ${entry.detail}",
                fontSize = 12.sp,
                color = MutedColor,
                modifier = Modifier.padding(vertical = 2.dp)
            )
        }
    }
}

@Composable
fun DisclosuresSection() {
    SectionCard(title = "حول / إفصاحات وخصوصية") {
        Text(
            text = "ما هذا؟ مختبر تداول ورقي تعليمي شفاف إحصائيًا. كل المراكز محاكاة محلية " +
                "على هاتفك بأسعار عامة حية؛ لا تُرسل أوامر لأي منصة.",
            fontSize = 13.sp,
            color = TextColor
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "ما ليس هذا؟ ليس منصة تداول ولا محفظة ولا وسيطًا. لا يحفظ أموالًا أو عملات، " +
                "لا يطلب مفاتيح API ولا كلمات مرور منصات، لا يدير أموال الغير، " +
                "ولا يقدم توصيات شخصية أو إشارات رابحة. لا رافعة ولا نسخ صفقات.",
            fontSize = 13.sp,
            color = TextColor
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "المخاطر: الأداء الورقي لا يتنبأ بالأداء الحقيقي. التداول الحقيقي بالعملات " +
                "الرقمية عالي المخاطر وقد تخسر كل رأس مالك. لا محرك في هذا التطبيق " +
                "مثبت الحافة ما دامت بطاقة الثقة تقول ذلك صراحة.",
            fontSize = 13.sp,
            color = AmberColor
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "الخصوصية: لا حساب ولا تسجيل دخول. لا يجمع التطبيق بيانات شخصية ولا يرسلها " +
                "لأي خادم تابع لنا؛ يتصل فقط بمصادر أسعار عامة (Binance Vision وCoinbase) " +
                "لجلب شموع، وتبقى حالتك وسجلاتك على جهازك حتى تشاركها أنت بنفسك. " +
                "لا إعلانات ولا أدوات تتبع في هذه النسخة.",
            fontSize = 13.sp,
            color = TextColor
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "البيانات: أسعار عامة قد تتأخر أو تنقطع؛ قواطع البيانات توقف المراكز " +
                "الجديدة عند قدمها. الاحتمال العادل تقدير نموذجي داخلي، ليس سعر سوق.",
            fontSize = 12.sp,
            color = MutedColor
        )
    }
}

// سجل الرفض والقمع v2.9: أعداد حقيقية وأسباب مصنفة برموز عربية.
@Composable
fun RejectionSection(state: BrainState) {
    SectionCard(title = "🚫 سجل الرفض — قمع الفحص") {
        Text(
            text = "قمع: إشارات ممسوحة ${state.funnelScanned} ← مرشحون " +
                "${state.funnelCandidates} ← اجتازوا العتبات ${state.funnelPassed} ← " +
                "منفذون ${state.funnelExecuted} / مرفوضون ${state.rejectTotal()}",
            fontSize = 13.sp, color = TextColor, fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(6.dp))
        val reasons = listOf(
            "نبضة ضعيفة" to state.rejectImpulse,
            "ارتباط ضعيف" to state.rejectCorr,
            "حافة سالبة" to state.rejectEdge,
            "قاطع عنقود" to state.rejectCluster,
            "حد يومي" to state.rejectDaily,
            "بيانات قديمة" to state.rejectStale,
            "سيولة/تنفيذ جزئي" to state.rejectLiquidity,
            "ظل تعليمي" to state.rejectShadow,
            "أخرى" to state.rejectOther
        )
        for (pair in reasons.chunked(3)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                for ((name, count) in pair) {
                    StatBox(label = name, value = "$count", modifier = Modifier.weight(1f))
                }
                repeat(3 - pair.size) { Spacer(modifier = Modifier.weight(1f)) }
            }
            Spacer(modifier = Modifier.height(6.dp))
        }
        Text(
            text = "آخر أمثلة رفض:",
            fontSize = 12.sp, color = MutedColor, fontWeight = FontWeight.Bold
        )
        if (state.lastRejectExamples.isEmpty()) {
            Text(
                text = "لا أمثلة بعد — يبدأ التصنيف مع أول فحص بعد v2.9، " +
                    "والعدادات القديمة (نبضة/ارتباط/حافة) محفوظة من قبل.",
                fontSize = 12.sp, color = MutedColor
            )
        } else {
            for (ex in state.lastRejectExamples.takeLast(8).reversed()) {
                Text(text = ex, fontSize = 12.sp, color = MutedColor)
            }
        }
        Text(
            text = "الرفض هنا نجاح قياس لا فشل: كل إشارة ضعيفة تُرفض بسبب مكتوب " +
                "بدل أن تتحول لصفقة خاسرة. اتجاه وLead-Lag ظل بالحساب الرئيسي.",
            fontSize = 12.sp, color = AmberColor
        )
    }
}

// بطاقة نتيجة لكل وكيل/منافس v2.9 من صفقاته المغلقة الفعلية.
@Composable
fun AgentResultsSection(state: BrainState) {
    SectionCard(title = "🏅 بطاقات نتائج الوكلاء والمنافسين") {
        for (card in state.agentResultCards()) {
            Text(
                text = card.name,
                fontSize = 13.sp, color = TextColor, fontWeight = FontWeight.Bold
            )
            Text(
                text = if (card.trades == 0) {
                    "لا صفقات مغلقة بعد — رسوم ${fmtMoney(card.fees)}"
                } else {
                    "صفقات ${card.trades} (فوز ${card.wins} / خسارة ${card.losses}، " +
                        "ويلسون 95%: ${fmtNum(card.winLowPct, 1)}–${fmtNum(card.winHighPct, 1)}%) — " +
                        "ربح مغلق ${fmtMoney(card.closedPnl)} — أفضل ${fmtMoney(card.best)} — " +
                        "أسوأ ${fmtMoney(card.worst)} — رسوم ${fmtMoney(card.fees)}" +
                        if (card.trades < 30) " — عينة صغيرة، ضجيج" else ""
                },
                fontSize = 12.sp, color = MutedColor
            )
            Spacer(modifier = Modifier.height(6.dp))
        }
    }
}

// سجل أوامر v2.9: منفذ/جزئي/مرفوض/متخطى مع السبب، وزران للبداية/النهاية.
@Composable
fun OrdersSection(state: BrainState, onOpenLog: (Boolean) -> Unit = {}) {
    SectionCard(title = "🧾 سجل الأوامر — منفذ ومتخطى وفاشل") {
        Text(
            text = "مرسلة ${state.ordersSent} — منفذة/جزئية ${state.ordersFilled} — " +
                "مرفوضة ${state.ordersRejected} — متخطاة ${state.ordersSkipped} " +
                "(قاطع/ظل قبل الإرسال). آخر ${state.orders.size} أمرًا محفوظة.",
            fontSize = 13.sp, color = TextColor
        )
        Spacer(modifier = Modifier.height(6.dp))
        if (state.orders.isEmpty()) {
            Text(text = "لا أوامر مسجلة بعد.", fontSize = 12.sp, color = MutedColor)
        } else {
            for (o in state.orders.takeLast(6).reversed()) {
                Text(
                    text = "${fmtTime(o.sentMs)} ${o.side} ${o.symbol} [${o.status}] " +
                        "${fmtMoney(o.filledNotional)}/${fmtMoney(o.requestedNotional)} — ${o.note}",
                    fontSize = 12.sp, color = MutedColor
                )
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        LogNavButtons(total = state.orders.size + 1, onOpenLog = onOpenLog)
    }
}

// أزرار تنقّل السجل (v2.5): بداية/نهاية بضغطة واحدة.
@Composable
fun LogNavButtons(total: Int, onOpenLog: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Button(
            onClick = { onOpenLog(false) },
            modifier = Modifier.weight(1f)
        ) { Text(text = "⏫ بداية السجل") }
        Button(
            onClick = { onOpenLog(true) },
            modifier = Modifier.weight(1f)
        ) { Text(text = "⏬ نهاية السجل") }
    }
    Text(
        text = "السجل الكامل: $total سطرًا — الزر ينقلك فورًا بضغطة واحدة.",
        fontSize = 11.sp,
        color = MutedColor
    )
}

// شاشة سجل كاملة بترتيب زمني (الأقدم أولًا): شريط أزرار ثابت أعلى
// الشاشة لا يختفي مع التمرير ولا يغطي النص، ومؤشر موضع سطر/المجموع.
@Composable
fun FullLogScreen(
    state: BrainState,
    kind: String,
    startAtEnd: Boolean,
    onBack: () -> Unit
) {
    val isAudit = kind == "audit"
    val lines: List<String> = when (kind) {
        "audit" -> state.audit.map { entry ->
            "${fmtTime(entry.time)} [${entry.agent}] ${entry.text}"
        }
        "orders" -> listOf(
            "مرسلة ${state.ordersSent}، منفذة/جزئية ${state.ordersFilled}، " +
                "مرفوضة ${state.ordersRejected}، متخطاة ${state.ordersSkipped}"
        ) + state.orders.map { o ->
            "${fmtTime(o.sentMs)} #${o.id} ${o.side} ${o.symbol} [${o.status}] " +
                "مطلوب ${fmtMoney(o.requestedNotional)} منفذ ${fmtMoney(o.filledNotional)} " +
                "@ ${fmtPrice(o.execPrice)} سبريد ${fmtNum(o.spreadBp, 1)}bp " +
                "انزلاق ${fmtNum(o.slipBp, 1)}bp رسم ${fmtMoney(o.fee)} — ${o.note}"
        }
        else -> state.experiments.map { entry ->
            "${fmtTime(entry.time)} [${entry.kind}] ${entry.detail}"
        }
    }
    val listState = rememberLazyListState()
    val logScope = rememberCoroutineScope()
    LaunchedEffect(kind, startAtEnd) {
        if (startAtEnd && lines.isNotEmpty()) {
            listState.scrollToItem(lines.lastIndex)
        } else {
            listState.scrollToItem(0)
        }
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedButton(onClick = onBack) {
                Text(text = "← رجوع")
            }
            Text(
                text = when (kind) {
                    "audit" -> "سجل التدقيق الكامل"
                    "orders" -> "سجل الأوامر الكامل"
                    else -> "سجل التجارب الكامل"
                },
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = TextColor,
                modifier = Modifier.weight(1f)
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = {
                    logScope.launch { listState.scrollToItem(0) }
                },
                modifier = Modifier.weight(1f)
            ) { Text(text = "⏫ بداية السجل") }
            Button(
                onClick = {
                    logScope.launch {
                        if (lines.isNotEmpty()) listState.scrollToItem(lines.lastIndex)
                    }
                },
                modifier = Modifier.weight(1f)
            ) { Text(text = "⏬ نهاية السجل") }
        }
        Text(
            text = if (lines.isEmpty()) {
                "السجل فارغ بعد."
            } else {
                "سطر ${listState.firstVisibleItemIndex + 1} من ${lines.size} — الأقدم أولًا والأحدث في النهاية."
            },
            fontSize = 12.sp,
            color = MutedColor
        )
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            itemsIndexed(lines) { index, line ->
                Text(
                    text = "${index + 1}. $line",
                    fontSize = 12.sp,
                    color = if (index == lines.lastIndex) TextColor else MutedColor,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(CardColor, RoundedCornerShape(8.dp))
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }
        }
    }
}
