package com.abd.tradingbrain

import android.app.Activity
import android.widget.Toast

// لوحة قيادة واحدة «Mission Control» (v2.7: إصلاح قصّ/تداخل البطاقات؛ v2.4 ملء الشاشة).
// مستوحاة من لغة تخطيط فيديوهات لوحات البوتات: شاشة واحدة كثيفة حية،
// لكن كل رقم هنا من حالة التطبيق الفعلية، وشارة «ورقي — محاكاة» دائمة،
// ولا قصة أداء ولا وعد ربح. اللوحة بمقاس viewport الفعلي تمامًا
// عند 100% (v2.2 كانت 780x1580dp تُقصّ لحدود الشاشة ثم تُصغّر
// بالتحويل مرة ثانية فظهرت صندوقًا صغيرًا فارغًا)، وتُقرص بإصبعين
// للتكبير حتى ~4x وتُسحب للتنقل، ونقرة مزدوجة تكبير/إعادة.

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

private val McBg = Color(0xFF050B16)
private val McCard = Color(0xFF0B1729)
private val McCardAlt = Color(0xFF0E1E36)
private val McBorder = Color(0xFF1D4E6B)
private val McCyan = Color(0xFF38BDF8)
private val McTeal = Color(0xFF2DD4BF)
private val McGreen = Color(0xFF22C55E)
private val McRed = Color(0xFFF87171)
private val McAmber = Color(0xFFFBBF24)
private val McText = Color(0xFFE6F1FB)
private val McMuted = Color(0xFF8FA8C4)

private data class AgentNode(
    val name: String,
    val short: String,
    val detail: String,
    val active: Boolean,
    val color: Color
)

@Composable
fun MissionControl(
    state: BrainState,
    onOpenSections: () -> Unit,
    onRefresh: () -> Unit,
    onOpenLog: () -> Unit = {},
    onOpenArena: () -> Unit = {},
    onOpenOrders: () -> Unit = {}
) {
    var detail by remember { mutableStateOf<Pair<String, String>?>(null) }
    var exitArmedAt by remember { mutableStateOf(0L) }
    val ctx = LocalContext.current
    // قاعدة الرجوع: إغلاق التفصيل أولًا، وخروج فقط من الجذر بضغطة مزدوجة.
    BackHandler {
        if (detail != null) {
            detail = null
        } else {
            val now = System.currentTimeMillis()
            if (now - exitArmedAt < 2000L) {
                (ctx as? Activity)?.finish()
            } else {
                exitArmedAt = now
                Toast.makeText(ctx, "اضغط مرة أخرى للخروج", Toast.LENGTH_SHORT).show()
            }
        }
    }

    val reduceMotion = state.reduceMotion
    val transition = rememberInfiniteTransition(label = "mc")
    val spin by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 12000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "spin"
    )
    val pulse by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse"
    )
    val angle = if (reduceMotion) 0f else spin
    val pulseValue = if (reduceMotion) 0.5f else pulse

    var flash by remember { mutableStateOf(0f) }
    LaunchedEffect(state.lastUpdate) {
        if (state.lastUpdate > 0L && !reduceMotion) {
            flash = 1f
            delay(450L)
            flash = 0f
        }
    }
    val flashAlpha by animateFloatAsState(
        targetValue = flash,
        animationSpec = tween(durationMillis = 400),
        label = "flash"
    )

    // حالة التكبير على مستوى الشاشة: أزرارها أسفل اللوحة لا فوقها (v2.7).
    var zoom by remember { mutableStateOf(1f) }
    var offsetX by remember { mutableStateOf(0f) }
    var offsetY by remember { mutableStateOf(0f) }
    var viewWpx by remember { mutableStateOf(1f) }
    var viewHpx by remember { mutableStateOf(1f) }
    fun clampOffsets(z: Float, ox: Float, oy: Float): Pair<Float, Float> {
        val minX = viewWpx - viewWpx * z
        val minY = viewHpx - viewHpx * z
        return Pair(ox.coerceIn(minX, 0f), oy.coerceIn(minY, 0f))
    }
    fun zoomAround(newZoomRaw: Float, cx: Float, cy: Float) {
        val newZoom = newZoomRaw.coerceIn(1f, 4f)
        val ratio = newZoom / zoom
        val nx = cx - (cx - offsetX) * ratio
        val ny = cy - (cy - offsetY) * ratio
        zoom = newZoom
        val c = clampOffsets(newZoom, nx, ny)
        offsetX = c.first
        offsetY = c.second
    }
    var sessionSec by remember { mutableStateOf(0L) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000L)
            sessionSec += 1L
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(McBg)
    ) {
        // منطقة اللوحة: viewport فعلي، واللوحة تملؤه تمامًا عند 100%.
        BoxWithConstraints(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            val density = LocalDensity.current
            val viewW = with(density) { maxWidth.toPx() }
            val viewH = with(density) { maxHeight.toPx() }
            LaunchedEffect(viewW, viewH) {
                viewWpx = viewW
                viewHpx = viewH
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(10.dp))
                    .border(
                        width = 2.dp,
                        color = McCyan.copy(alpha = 0.25f + 0.65f * flashAlpha),
                        shape = RoundedCornerShape(10.dp)
                    )
                    .pointerInput(viewW, viewH) {
                        detectTransformGestures { centroid, pan, gestureZoom, _ ->
                            val newZoom = (zoom * gestureZoom).coerceIn(1f, 4f)
                            val ratio = newZoom / zoom
                            val nx = centroid.x - (centroid.x - offsetX) * ratio + pan.x
                            val ny = centroid.y - (centroid.y - offsetY) * ratio + pan.y
                            zoom = newZoom
                            val c = clampOffsets(newZoom, nx, ny)
                            offsetX = c.first
                            offsetY = c.second
                        }
                    }
                    .pointerInput(viewW, viewH) {
                        detectTapGestures(
                            onDoubleTap = { tap ->
                                if (zoom > 1.05f) {
                                    zoom = 1f
                                    offsetX = 0f
                                    offsetY = 0f
                                } else {
                                    zoomAround(2.5f, tap.x, tap.y)
                                }
                            }
                        )
                    }
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = zoom
                            scaleY = zoom
                            translationX = offsetX
                            translationY = offsetY
                            transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0f)
                        }
                        .background(McBg)
                ) {
                    BoardContent(
                        state = state,
                        angle = angle,
                        pulseValue = pulseValue,
                        sessionSec = sessionSec,
                        onDetail = { title, body -> detail = Pair(title, body) },
                        onOpenLog = onOpenLog
                    )
                }
            }

            val currentDetail = detail
            if (currentDetail != null) {
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(10.dp)
                        .background(McCardAlt, RoundedCornerShape(16.dp))
                        .border(1.dp, McCyan, RoundedCornerShape(16.dp))
                        .padding(14.dp)
                ) {
                    Text(
                        text = currentDetail.first,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = McCyan
                    )
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(text = currentDetail.second, fontSize = 14.sp, color = McText)
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(onClick = { detail = null }) {
                        Text(text = "إغلاق")
                    }
                }
            }
        }

        // شريط تحكم أسفل اللوحة: خمسة أزرار متساوية العرض بنص واضح (v2.7:
        // قبلها كانت أزرار ذاتية العرض تسحق زرّي الحلبة/الأقسام لدائرتين).
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 5.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Button(
                onClick = onOpenArena,
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFF59E0B)),
                contentPadding = PaddingValues(horizontal = 2.dp, vertical = 0.dp),
                modifier = Modifier.weight(1f).height(36.dp)
            ) {
                Text("🏟️ الحلبة", color = Color(0xFF1A1205), fontWeight = FontWeight.Bold,
                    fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Button(
                onClick = onOpenSections,
                colors = ButtonDefaults.buttonColors(containerColor = McTeal),
                contentPadding = PaddingValues(horizontal = 2.dp, vertical = 0.dp),
                modifier = Modifier.weight(1f).height(36.dp)
            ) {
                Text("الأقسام", color = Color(0xFF04211C), fontWeight = FontWeight.Bold,
                    fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            ZoomButton(text = "تحديث", modifier = Modifier.weight(1f)) { onRefresh() }
            ZoomButton(
                text = if (state.lightData) "بيانات خفيفة" else "بيانات حية",
                modifier = Modifier.weight(1f)
            ) { state.updateLightData(!state.lightData) }
            ZoomButton(
                text = if (reduceMotion) "حركة مخففة" else "حركة كاملة",
                modifier = Modifier.weight(1f)
            ) { state.updateReduceMotion(!reduceMotion) }
        }
        // صف التكبير والإرشاد أسفل اللوحة — لا شيء يطفو فوق المحتوى.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 5.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "اقرص للتكبير • اسحب • نقرة مزدوجة • المس عقدة",
                fontSize = 9.sp,
                lineHeight = 11.sp,
                color = McMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = "${fmtNum(zoom.toDouble() * 100.0, 0)}%",
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                color = McCyan,
                maxLines = 1
            )
            ZoomButton(text = "+", modifier = Modifier.width(40.dp)) {
                zoomAround(zoom * 1.4f, viewWpx / 2f, viewHpx / 2f)
            }
            ZoomButton(text = "−", modifier = Modifier.width(40.dp)) {
                zoomAround(zoom / 1.4f, viewWpx / 2f, viewHpx / 2f)
            }
            ZoomButton(text = "الأوامر", modifier = Modifier.width(56.dp)) { onOpenOrders() }
            ZoomButton(text = "إعادة", modifier = Modifier.width(56.dp)) {
                zoom = 1f
                offsetX = 0f
                offsetY = 0f
            }
        }
    }
}

@Composable
private fun ZoomButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.height(34.dp),
        contentPadding = PaddingValues(horizontal = 2.dp, vertical = 0.dp),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = McCard.copy(alpha = 0.92f),
            contentColor = McText
        )
    ) {
        Text(
            text = text, fontWeight = FontWeight.Bold, fontSize = 11.sp,
            maxLines = 1, overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun McCardBox(
    title: String,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    var mod = modifier
        .background(McCard, RoundedCornerShape(14.dp))
        .border(1.dp, McBorder, RoundedCornerShape(14.dp))
        .padding(6.dp)
    if (onClick != null) {
        mod = mod.clickable { onClick() }
    }
    Column(modifier = mod) {
        Text(
            text = title,
            fontSize = 12.sp,
            lineHeight = 14.sp,
            fontWeight = FontWeight.Bold,
            color = McCyan,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.height(2.dp))
        content()
    }
}

@Composable
private fun BoardContent(
    state: BrainState,
    angle: Float,
    pulseValue: Float,
    sessionSec: Long,
    onDetail: (String, String) -> Unit,
    onOpenLog: () -> Unit = {}
) {
    // تخطيط متجاوب بأوزان: مجموع الأقسام = ارتفاع viewport بالضبط،
    // فكل بطاقة داخل الحدود عند 100% بلا فراغ وبلا قصّ.
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
    val compact = maxHeight < 640.dp
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(5.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        TopBar(state = state, pulseValue = pulseValue, sessionSec = sessionSec, modifier = Modifier.weight(0.06f))
        OpsTape(state = state, modifier = Modifier.weight(0.09f), compact = compact)
        Row(
            modifier = Modifier
                .weight(0.22f)
                .fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            HeroBalance(
                state = state, sessionSec = sessionSec, compact = compact,
                modifier = Modifier.weight(1.15f).fillMaxHeight()
            )
            Column(
                modifier = Modifier.weight(1f).fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                SpectrumCard(state = state, modifier = Modifier.weight(1f).fillMaxWidth(), compact = compact)
                MomentumCard(state = state, modifier = Modifier.weight(1.15f).fillMaxWidth(), compact = compact)
            }
        }
        Row(
            modifier = Modifier
                .weight(0.26f)
                .fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            AgentWheel(
                state = state,
                angle = angle,
                pulseValue = pulseValue,
                onDetail = onDetail,
                modifier = Modifier.weight(1.1f).fillMaxHeight()
            )
            ChecksCard(state = state, modifier = Modifier.weight(1f).fillMaxHeight())
        }
        Row(
            modifier = Modifier
                .weight(0.14f)
                .fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            RadarCard(
                state = state, angle = angle, pulseValue = pulseValue, compact = compact,
                modifier = Modifier.weight(1f).fillMaxHeight()
            )
            PositionsCard(
                state = state, onDetail = onDetail, compact = compact,
                modifier = Modifier.weight(1.2f).fillMaxHeight()
            )
        }
        Row(
            modifier = Modifier
                .weight(0.11f)
                .fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            BookCard(state = state, modifier = Modifier.weight(1f).fillMaxHeight())
            LiveCandleCard(state = state, modifier = Modifier.weight(1.2f).fillMaxHeight())
        }
        Row(
            modifier = Modifier
                .weight(0.12f)
                .fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            ConfidenceMini(state = state, modifier = Modifier.weight(1f).fillMaxHeight(), compact = compact)
            LogStrip(state = state, modifier = Modifier.weight(1.2f).fillMaxHeight(), onOpenLog = onOpenLog, compact = compact)
        }
    }
    }
}

@Composable
private fun TopBar(state: BrainState, pulseValue: Float, sessionSec: Long = 0L, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(McCard, RoundedCornerShape(12.dp))
            .border(1.dp, McBorder, RoundedCornerShape(12.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.Center
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = "● عقل التداول",
                fontSize = 12.sp, lineHeight = 14.sp, fontWeight = FontWeight.Bold,
                color = McText, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = if (state.serviceRunning) "الخلفية: تعمل" else "الخلفية: متوقفة",
                fontSize = 10.sp, lineHeight = 12.sp, fontFamily = FontFamily.Monospace,
                color = if (state.serviceRunning) McGreen else McAmber, maxLines = 1
            )
            Text(
                text = "ورقي — محاكاة",
                fontSize = 11.sp, lineHeight = 13.sp, fontWeight = FontWeight.Bold,
                color = Color(0xFF1A1206), maxLines = 1,
                modifier = Modifier
                    .background(McAmber.copy(alpha = 0.75f + 0.25f * pulseValue), RoundedCornerShape(8.dp))
                    .padding(horizontal = 8.dp, vertical = 2.dp)
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = state.status,
                fontSize = 9.sp, lineHeight = 11.sp, color = McMuted,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = "⏱${sessionSec / 3600L}:${fmtNum(((sessionSec % 3600L) / 60L).toDouble(), 0).padStart(2, '0')}:${fmtNum((sessionSec % 60L).toDouble(), 0).padStart(2, '0')} • " +
                    "جلب ${state.fetchLatencyMs}ms • مسح ${state.funnelScanned} • " +
                    "v2.9 • ${fmtTime(state.lastUpdate)}",
                fontSize = 9.sp, lineHeight = 11.sp, fontFamily = FontFamily.Monospace,
                color = McMuted, maxLines = 1
            )
        }
    }
}

@Composable
private fun HeroBalance(state: BrainState, sessionSec: Long, modifier: Modifier = Modifier, compact: Boolean = false) {
    val equity = state.equity()
    val animated by animateFloatAsState(
        targetValue = equity.toFloat(),
        animationSpec = tween(durationMillis = 700),
        label = "equity"
    )
    val net = equity - 1000.0
    val wins = state.closed.count { it.netPnl > 0.0 }
    val losses = state.closed.count { it.netPnl <= 0.0 }
    val mm = sessionSec / 60L
    val ss = sessionSec % 60L
    McCardBox(title = "الرصيد الورقي", modifier = modifier) {
        Text(
            text = fmtMoney(animated.toDouble()),
            fontSize = 25.sp,
            lineHeight = 27.sp,
            maxLines = 1,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace,
            color = if (net >= 0.0) McGreen else McRed
        )
        Text(
            text = "من 1000$ • صافي ${if (net >= 0.0) "+" else ""}${fmtMoney(net)} • " +
                "غير محقق ${fmtMoney(state.unrealized())}",
            fontSize = 10.sp, lineHeight = 12.sp, maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            fontFamily = FontFamily.Monospace,
            color = McText
        )
        Text(
            text = "مغلقة: ${state.closed.size} (فوز $wins / خسارة $losses) • " +
                "مفتوحة: ${state.positions.size}/3 • جلسة ${mm}:${fmtNum(ss.toDouble(), 0).padStart(2, '0')}",
            fontSize = 10.sp, lineHeight = 12.sp, maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            color = McMuted
        )
        if (!compact) Text(
            text = "متاح ${fmtMoney(state.cashAvailable())} • هامش محجوز ${fmtMoney(state.marginReserved())}" +
                if (state.tickSource.isNotEmpty()) " • أسعار حية: ${state.tickSource}" else "",
            fontSize = 9.sp, lineHeight = 11.sp, maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            fontFamily = FontFamily.Monospace,
            color = McCyan
        )
        if (state.killSwitch) {
            Text(text = "⛔ إيقاف فوري مفعّل", fontSize = 10.sp, lineHeight = 12.sp, maxLines = 1, color = McRed, fontWeight = FontWeight.Bold)
        }
        if (state.dailyHalted) {
            Text(text = "⛔ حد الخسارة اليومي 2% أوقف التداول اليوم", fontSize = 10.sp, lineHeight = 12.sp, maxLines = 1, color = McAmber, fontWeight = FontWeight.Bold)
        }
        Spacer(modifier = Modifier.height(2.dp))
        EquitySpark(points = state.equityHistory)
    }
}

@Composable
private fun ColumnScope.EquitySpark(points: List<Double>) {
    if (points.size < 2) {
        Text(text = "منحنى الرصيد يتجمع مع التحديثات…", fontSize = 10.sp, color = McMuted)
        return
    }
    val minValue = points.minOrNull() ?: 1000.0
    val maxValue = points.maxOrNull() ?: 1000.0
    val range = max(1.0, maxValue - minValue)
    val rising = points.last() >= points.first()
    val lineColor = if (rising) McGreen else McRed
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .weight(1f)
            .background(Color(0xFF071222), RoundedCornerShape(10.dp))
            .padding(8.dp)
    ) {
        val stepX = size.width / (points.size - 1)
        var previous: Offset? = null
        for (index in points.indices) {
            val x = stepX * index
            val fraction = ((points[index] - minValue) / range).toFloat()
            val y = size.height - fraction * size.height
            val current = Offset(x, y)
            val prev = previous
            if (prev != null) {
                drawLine(color = lineColor, start = prev, end = current, strokeWidth = 4f, cap = StrokeCap.Round)
                drawLine(
                    color = lineColor.copy(alpha = 0.18f),
                    start = Offset(prev.x, size.height),
                    end = Offset(current.x, size.height),
                    strokeWidth = 4f
                )
            }
            previous = current
        }
        val last = previous
        if (last != null) {
            drawCircle(color = lineColor, radius = 7f, center = last)
            drawCircle(color = Color.White, radius = 3f, center = last)
        }
    }
    Text(
        text = "أدنى ${fmtMoney(minValue)} • أعلى ${fmtMoney(maxValue)}",
        fontSize = 9.sp, lineHeight = 11.sp, maxLines = 1,
        fontFamily = FontFamily.Monospace,
        color = McMuted
    )
}

private fun hourChangePct(state: BrainState, symbol: String): Double? {
    val list = state.candles[symbol] ?: return null
    if (list.size < 2) return null
    val price = state.ticks[symbol]?.mid ?: list.last().close
    val ago = list[max(0, list.size - 61)].close
    if (ago <= 0.0) return null
    return (price / ago - 1.0) * 100.0
}

@Composable
private fun SpectrumCard(state: BrainState, modifier: Modifier = Modifier, compact: Boolean = false) {
    McCardBox(title = "Spectrum — تغير ساعة", modifier = modifier) {
        val values = SYMBOLS.map { sym -> sym to (hourChangePct(state, sym) ?: 0.0) }
        val maxAbs = max(0.2, values.maxOf { abs(it.second) })
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.Bottom
        ) {
            for ((sym, value) in values) {
                val fraction = (abs(value) / maxAbs).toFloat().coerceIn(0.06f, 1f)
                val animatedFraction by animateFloatAsState(
                    targetValue = fraction,
                    animationSpec = tween(durationMillis = 700),
                    label = "spec-$sym"
                )
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Bottom
                ) {
                    Text(
                        text = "${if (value >= 0.0) "+" else ""}${fmtNum(value, 1)}",
                        fontSize = 9.sp, lineHeight = 11.sp, maxLines = 1,
                        fontFamily = FontFamily.Monospace,
                        color = if (value >= 0.0) McGreen else McRed
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(((if (compact) 10f else 14f) * animatedFraction).dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(if (value >= 0.0) McGreen else McRed)
                    )
                    Text(text = sym, fontSize = 9.sp, lineHeight = 11.sp,
                        fontWeight = FontWeight.Bold, color = McText, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun MomentumCard(state: BrainState, modifier: Modifier = Modifier, compact: Boolean = false) {
    McCardBox(title = "Momentum — زخم ساعتين", modifier = modifier) {
        if (state.trendSignals.isEmpty()) {
            Text(text = "بانتظار شموع 15 دقيقة…", fontSize = 10.sp, color = McMuted)
            return@McCardBox
        }
        fun liveRoc(sig: TrendSignal): Double {
            val tick = state.ticks[sig.symbol] ?: return sig.rocPct
            val list = state.candles[sig.symbol] ?: return sig.rocPct
            if (list.size < 121) return sig.rocPct
            val ago = list[list.size - 121].close
            return if (ago > 0.0) (tick.mid / ago - 1.0) * 100.0 else sig.rocPct
        }
        val maxAbs = max(0.3, state.trendSignals.maxOf { abs(liveRoc(it)) })
        for (sig in state.trendSignals.sortedByDescending { abs(liveRoc(it)) }.take(if (compact) 2 else 3)) {
            val roc = liveRoc(sig)
            val fraction = (abs(roc) / maxAbs).toFloat().coerceIn(0f, 1f)
            val animatedFraction by animateFloatAsState(
                targetValue = fraction,
                animationSpec = tween(durationMillis = 700),
                label = "mom-${sig.symbol}"
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 0.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Text(
                    text = sig.symbol,
                    fontSize = 10.sp, lineHeight = 12.sp, maxLines = 1,
                    fontWeight = FontWeight.Bold,
                    color = McText,
                    modifier = Modifier.width(34.dp)
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(8.dp)
                        .background(Color(0xFF071222), RoundedCornerShape(4.dp))
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(animatedFraction)
                            .height(8.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(if (roc >= 0.0) McTeal else McRed)
                    )
                }
                Text(
                    text = "${if (roc >= 0.0) "+" else ""}${fmtNum(roc, 2)}%",
                    fontSize = 10.sp, lineHeight = 12.sp, maxLines = 1,
                    fontFamily = FontFamily.Monospace,
                    color = if (roc >= 0.0) McGreen else McRed,
                    modifier = Modifier.width(50.dp)
                )
            }
        }
    }
}

@Composable
private fun AgentWheel(
    state: BrainState,
    angle: Float,
    pulseValue: Float,
    onDetail: (String, String) -> Unit,
    modifier: Modifier = Modifier
) {
    val block = state.entryBlockReason()
    val bestEdge = state.signals.maxOfOrNull { it.edgeBp }
    val trendActive = state.trendSignals.any { it.direction != 0 }
    val nodes = listOf(
        AgentNode(
            "الماسح", "مسح",
            "يرصد نبضة BTC والفرص المرشحة ولا يتداول أبدًا. فحوص حتى الآن: ${state.checksCount}. " +
                "أقرب إشارة: ${state.nearestSignal}",
            state.candles.isNotEmpty(), McCyan
        ),
        AgentNode(
            "وكيل الرفض", "رفض",
            "يرفض الصفقات دون العتبات مع سبب مكتوب. رفض: نبضة ضعيفة ${state.rejectImpulse}، " +
                "ارتباط ${state.rejectCorr}، حافة ${state.rejectEdge}، أخرى ${state.rejectOther}.",
            true, McAmber
        ),
        AgentNode(
            "المخاطرة والقواطع", "قواطع",
            if (block == null) "لا قاطع مفعّل الآن. تعرض العنقود بوزن بيتا " +
                "${fmtNum(state.betaExposurePct(), 0)}% (حد 50%)، تراجع من القمة " +
                "${fmtNum(state.drawdownFromPeakPct(), 1)}%."
            else "قاطع مفعّل: $block",
            block == null, if (block == null) McGreen else McRed
        ),
        AgentNode(
            "محدّد الحجم", "حجم",
            "مخاطرة ${fmtNum(state.riskPct, 2)}% للصفقة (فعلية ${fmtNum(state.effectiveRiskPct(), 2)}% " +
                "بعد سلم التراجع)، سقف مركز 25%، بلا رافعة. Kelly صفر ما دامت الحافة غير مثبتة.",
            true, McTeal
        ),
        AgentNode(
            "المنفّذ الورقي", "تنفيذ",
            "محاكاة محلية فقط برسوم 0.05% وانزلاق 0.02% لكل جهة. مراكز مفتوحة: " +
                "${state.positions.size}/3. لا أوامر لأي منصة أبدًا.",
            state.positions.isNotEmpty(), McCyan
        ),
        AgentNode(
            "المسجّل", "سجل",
            "يكتب سبب كل دخول وخروج ورفض. آخر قرار: " +
                (state.audit.lastOrNull()?.let { "[${it.agent}] ${it.text}" } ?: "لا قرارات بعد."),
            state.audit.isNotEmpty(), McMuted
        ),
        AgentNode(
            "مراقب الرصيد", "رصيد",
            "حد خسارة يومي 2% وإيقاف فوري. الرصيد ${fmtMoney(state.equity())}، " +
                "أقصى تراجع ${fmtNum(state.maxDrawdownPct(), 2)}%." +
                if (state.dailyHalted) " الحد اليومي أوقف التداول اليوم." else "",
            !state.dailyHalted && !state.killSwitch,
            if (state.dailyHalted || state.killSwitch) McRed else McGreen
        ),
        AgentNode(
            "اتجاه 15د تجريبي", "اتجاه",
            "زخم ساعتين + EMA20/50 + وقف ATR، موسوم تجريبيًا وغير مثبت. " +
                if (trendActive) "يوجد مرشح اتجاه الآن." else "لا مرشح اتجاه قوي الآن.",
            trendActive, McAmber
        ),
        AgentNode(
            "Lead-Lag ظل", "ظل",
            "مراقب تعليمي فقط لا يفتح صفقات: تأخره بالدقائق لا يجتاز تكاليف 14bp. " +
                "أفضل حافة ظل الآن: ${bestEdge?.let { fmtNum(it, 1) + "bp" } ?: "—"} " +
                "(عتبة ${fmtNum(state.edgeThresholdBp, 1)}bp).",
            false, McMuted
        )
    )
    val net = state.equity() - 1000.0
    McCardBox(title = "عجلة الوكلاء — المس عقدة", modifier = modifier) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            val wheelMin = min(maxWidth.value, maxHeight.value)
            val centerSize = (wheelMin / 2.6f).coerceIn(42f, 54f).dp
            val nodeBase = (wheelMin / 4.4f).coerceIn(26f, 33f)
            Canvas(modifier = Modifier.fillMaxSize()) {
                val center = Offset(size.width / 2f, size.height / 2f)
                val radius = min(size.width, size.height) / 2f - 17.dp.toPx()
                drawCircle(
                    color = McCyan.copy(alpha = 0.10f + 0.12f * pulseValue),
                    radius = 30.dp.toPx() + 4.dp.toPx() * pulseValue,
                    center = center
                )
                drawCircle(color = McBorder, radius = radius, center = center, style = Stroke(width = 2f))
                for (index in nodes.indices) {
                    val theta = (angle + index * 360f / nodes.size) * PI.toFloat() / 180f
                    val nodePos = Offset(
                        center.x + radius * cos(theta),
                        center.y + radius * sin(theta)
                    )
                    val node = nodes[index]
                    val recent = System.currentTimeMillis() -
                        (state.agentPulseMs[node.name] ?: state.agentPulseMs[node.short] ?: 0L) < 8000L
                    drawLine(
                        color = node.color.copy(alpha = if (recent) 1f else if (node.active) 0.75f else 0.30f),
                        start = center,
                        end = nodePos,
                        strokeWidth = if (recent) 6f else if (node.active) 4f else 2f,
                        cap = StrokeCap.Round
                    )
                    if (recent) {
                        val f = pulseValue
                        drawCircle(
                            color = Color.White,
                            radius = 6f,
                            center = Offset(
                                center.x + (nodePos.x - center.x) * f,
                                center.y + (nodePos.y - center.y) * f
                            )
                        )
                    }
                }
            }
            // المركز المتوهج: الصافي والحالة الفعليان
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(centerSize)
                    .clip(CircleShape)
                    .background(McCardAlt)
                    .border(2.dp, if (net >= 0.0) McGreen else McRed, CircleShape)
                    .clickable {
                        onDetail(
                            "مركز اللوحة",
                            "الرصيد الورقي ${fmtMoney(state.equity())}، صافي من 1000$: " +
                                "${if (net >= 0.0) "+" else ""}${fmtMoney(net)}. " +
                                "لا حافة مثبتة لأي محرك حتى تقول بطاقة الثقة غير ذلك."
                        )
                    }
                    .padding(4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Text(
                    text = "${if (net >= 0.0) "+" else ""}${fmtMoney(net)}",
                    fontSize = 11.sp, lineHeight = 13.sp, maxLines = 1,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    color = if (net >= 0.0) McGreen else McRed
                )
                Text(text = "صافي ورقي", fontSize = 8.sp, lineHeight = 10.sp, maxLines = 1, color = McMuted)
            }
            // العقد القابلة للمس فوق الرسم
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val density = LocalDensity.current
                val wPx = with(density) { maxWidth.toPx() }
                val hPx = with(density) { maxHeight.toPx() }
                val radiusPx = min(wPx, hPx) / 2f - with(density) { 17.dp.toPx() }
                for (index in nodes.indices) {
                    val node = nodes[index]
                    val theta = (angle + index * 360f / nodes.size) * PI.toFloat() / 180f
                    val cx = wPx / 2f + radiusPx * cos(theta)
                    val cy = hPx / 2f + radiusPx * sin(theta)
                    val recentNode = System.currentTimeMillis() -
                        (state.agentPulseMs[node.name] ?: 0L) < 8000L
                    val nodeSize = (nodeBase + if (recentNode) 3f else if (node.active) 1f else 0f).dp
                    val halfPx = with(density) { (nodeSize / 2).toPx() }
                    Box(
                        modifier = Modifier
                            .offset { IntOffset((cx - halfPx).roundToInt(), (cy - halfPx).roundToInt()) }
                            .size(nodeSize)
                            .clip(CircleShape)
                            .background(McCardAlt)
                            .border(
                                width = if (node.active) 3.dp else 1.dp,
                                color = node.color.copy(alpha = 0.55f + 0.45f * pulseValue),
                                shape = CircleShape
                            )
                            .clickable { onDetail(node.name, node.detail) },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = node.short,
                            fontSize = 9.sp, lineHeight = 11.sp, maxLines = 1,
                            fontWeight = FontWeight.Bold,
                            color = node.color
                        )
                    }
                }
            }
        }
        Text(
            text = state.pipelineSummary,
            fontSize = 9.sp, lineHeight = 11.sp,
            color = McMuted,
            maxLines = 1, overflow = TextOverflow.Ellipsis
        )
    }
}

private data class CheckRow(val name: String, val value: String, val ok: Boolean)

@Composable
private fun ChecksCard(state: BrainState, modifier: Modifier = Modifier) {
    val ageMin = if (state.lastUpdate > 0L) {
        (System.currentTimeMillis() - state.lastUpdate) / 60000L
    } else {
        Long.MAX_VALUE
    }
    val bestCorr = state.signals.maxOfOrNull { it.corr }
    val bestEdge = state.signals.maxOfOrNull { it.edgeBp }
    val trendBest = state.trendSignals.maxOfOrNull { abs(it.rocPct) }
    val rows = listOf(
        CheckRow(
            "بيانات حديثة",
            if (state.dataBreaker.isNotEmpty()) "قاطع بيانات" else "عمر ${if (ageMin == Long.MAX_VALUE) "—" else "$ageMin د"}",
            state.dataBreaker.isEmpty() && ageMin <= 5L
        ),
        CheckRow(
            "ارتباط ρ (ظل)",
            "${bestCorr?.let { fmtNum(it, 2) } ?: "—"} / ${fmtNum(state.corrThreshold, 2)}",
            (bestCorr ?: 0.0) >= state.corrThreshold
        ),
        CheckRow(
            "حافة (ظل)",
            "${bestEdge?.let { fmtNum(it, 1) } ?: "—"} / ${fmtNum(state.edgeThresholdBp, 1)}bp",
            (bestEdge ?: -999.0) >= state.edgeThresholdBp
        ),
        CheckRow(
            "تعرض العنقود",
            "${fmtNum(state.betaExposurePct(), 0)}% / 50%",
            state.betaExposurePct() < 50.0
        ),
        CheckRow(
            "تراجع من القمة",
            "${fmtNum(state.drawdownFromPeakPct(), 1)}% / 10%",
            state.drawdownFromPeakPct() < 10.0
        ),
        CheckRow(
            "حد يومي 2%",
            if (state.dailyHalted) "أوقف اليوم" else "ضمن الحد",
            !state.dailyHalted
        ),
        CheckRow(
            "حجم ووقف",
            "${fmtNum(state.effectiveRiskPct(), 2)}% • ${state.positions.size}/3",
            state.positions.size < 3 && !state.killSwitch
        ),
        CheckRow(
            "زخم اتجاه 15د",
            "${trendBest?.let { fmtNum(it, 2) + "%" } ?: "—"} / 0.30%",
            (trendBest ?: 0.0) >= 0.30
        )
    )
    McCardBox(title = "فحوص قبل الصفقة — قيم فعلية", modifier = modifier) {
        for (pair in rows.chunked(2)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 1.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                for (row in pair) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .background(Color(0xFF071222), RoundedCornerShape(7.dp))
                            .padding(horizontal = 5.dp, vertical = 3.dp)
                    ) {
                        Text(
                            text = "${if (row.ok) "✓" else "✕"} ${row.name}",
                            fontSize = 9.sp, lineHeight = 11.sp, maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            fontWeight = FontWeight.Bold,
                            color = if (row.ok) McGreen else McRed
                        )
                        Text(
                            text = row.value,
                            fontSize = 9.sp, lineHeight = 11.sp, maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            fontFamily = FontFamily.Monospace, color = McText
                        )
                    }
                }
                if (pair.size == 1) Spacer(modifier = Modifier.weight(1f))
            }
        }
        Text(
            text = "قمع الرفض: ممسوح ${state.funnelScanned} ← مرشح ${state.funnelCandidates} " +
                "← مجتاز ${state.funnelPassed} ← منفذ ${state.funnelExecuted} / مرفوض ${state.rejectTotal()} " +
                "(حافة ${state.rejectEdge}، ارتباط ${state.rejectCorr}، نبضة ${state.rejectImpulse})",
            fontSize = 8.sp, lineHeight = 10.sp, maxLines = 1,
            overflow = TextOverflow.Ellipsis, color = McMuted
        )
    }
}

@Composable
private fun RadarCard(
    state: BrainState,
    angle: Float,
    pulseValue: Float,
    modifier: Modifier = Modifier,
    compact: Boolean = false
) {
    McCardBox(title = "Radar — قرب الإشارة", modifier = modifier) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .background(Color(0xFF071222), RoundedCornerShape(10.dp))
        ) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val maxRadius = (min(size.width, size.height) / 2f - 20.dp.toPx()).coerceAtLeast(10f)
            for (ring in 1..3) {
                drawCircle(
                    color = McBorder.copy(alpha = 0.7f),
                    radius = maxRadius * ring / 3f,
                    center = center,
                    style = Stroke(width = 1.5f)
                )
            }
            drawLine(McBorder, Offset(center.x - maxRadius, center.y), Offset(center.x + maxRadius, center.y), 1.5f)
            drawLine(McBorder, Offset(center.x, center.y - maxRadius), Offset(center.x, center.y + maxRadius), 1.5f)
            val sweepTheta = angle * 3f * PI.toFloat() / 180f
            for (trail in 0..10) {
                val t = sweepTheta - trail * 0.045f
                drawLine(
                    color = McTeal.copy(alpha = 0.55f * (1f - trail / 11f)),
                    start = center,
                    end = Offset(center.x + maxRadius * cos(t), center.y + maxRadius * sin(t)),
                    strokeWidth = 5f,
                    cap = StrokeCap.Round
                )
            }
            val paint = android.graphics.Paint().apply {
                color = android.graphics.Color.rgb(230, 241, 251)
                textSize = 9.dp.toPx()
                isAntiAlias = true
                typeface = android.graphics.Typeface.DEFAULT_BOLD
            }
            for (index in SYMBOLS.indices) {
                val sym = SYMBOLS[index]
                val trend = state.trendSignals.firstOrNull { it.symbol == sym }
                val tick = state.ticks[sym]
                val candleList = state.candles[sym]
                val liveRoc = if (tick != null && candleList != null && candleList.size >= 121) {
                    val ago = candleList[candleList.size - 121].close
                    if (ago > 0.0) (tick.mid / ago - 1.0) * 100.0 else trend?.rocPct ?: 0.0
                } else trend?.rocPct ?: 0.0
                val roc = abs(liveRoc)
                // الأقرب للمركز = زخم أقوى وأقرب لعتبة الإشارة
                val proximity = (roc / 0.30).coerceIn(0.0, 1.0)
                val r = maxRadius * (1.0 - 0.78 * proximity).toFloat()
                val theta = (index * 360f / SYMBOLS.size - 90f) * PI.toFloat() / 180f
                val pos = Offset(center.x + r * cos(theta), center.y + r * sin(theta))
                val dotColor = when {
                    trend != null && trend.direction != 0 -> McAmber
                    liveRoc >= 0.0 -> McGreen
                    else -> McRed
                }
                drawCircle(
                    color = dotColor.copy(alpha = 0.30f + 0.35f * pulseValue),
                    radius = 15f + 6f * pulseValue,
                    center = pos
                )
                drawCircle(color = dotColor, radius = 8f, center = pos)
                val labelX = (pos.x + 10f).coerceAtMost(size.width - 30.dp.toPx())
                val labelY = (pos.y + 4.dp.toPx()).coerceIn(10.dp.toPx(), size.height - 2.dp.toPx())
                drawContext.canvas.nativeCanvas.drawText(sym, labelX, labelY, paint)
            }
        }
        if (!compact) Text(
            text = "الأقرب للمركز = زخم أقرب لعتبة 0.30% • أصفر = مرشح الآن",
            fontSize = 8.sp, lineHeight = 10.sp, maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            color = McMuted
        )
    }
}

@Composable
private fun PositionsCard(
    state: BrainState,
    onDetail: (String, String) -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false
) {
    McCardBox(title = "مراكز ورقية — P&L", modifier = modifier) {
        if (state.positions.isEmpty()) {
            Text(
                text = "لا مراكز مفتوحة — آخر المغلقة:",
                fontSize = 9.sp, lineHeight = 11.sp, maxLines = 1, color = McMuted
            )
            val recent = state.closed.takeLast(3).reversed()
            if (recent.isEmpty()) {
                Text(text = "لا صفقات مغلقة بعد.", fontSize = 10.sp, lineHeight = 12.sp, color = McMuted)
            }
            for (trade in recent) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 2.dp)
                        .clickable {
                            onDetail(
                                "${trade.symbol} — ${trade.engine}",
                                "دخول ${fmtPrice(trade.entryPrice)} ← خروج ${fmtPrice(trade.exitPrice)}، " +
                                    "صافي بعد التكاليف ${fmtMoney(trade.netPnl)}، سبب الإغلاق: ${trade.exitReason}."
                            )
                        },
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${if (trade.direction > 0) "شراء" else "بيع"} ${trade.symbol}",
                        fontSize = 10.sp, lineHeight = 12.sp, maxLines = 1,
                        fontWeight = FontWeight.Bold, color = McText,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = "${if (trade.netPnl >= 0.0) "+" else ""}${fmtMoney(trade.netPnl)}",
                        fontSize = 10.sp, lineHeight = 12.sp, maxLines = 1,
                        fontFamily = FontFamily.Monospace,
                        color = if (trade.netPnl >= 0.0) McGreen else McRed
                    )
                }
            }
        } else {
            for (pos in state.positions.take(if (compact) 2 else 3)) {
                val price = state.exitQuote(pos.symbol, pos.direction) ?: pos.entryPrice
                val pnl = pos.direction * (price - pos.entryPrice) * pos.qty
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 1.dp)
                        .background(Color(0xFF071222), RoundedCornerShape(8.dp))
                        .clickable {
                            onDetail(
                                "${pos.symbol} — ${pos.engine}",
                                "السبب: ${pos.reason} دخول ${fmtPrice(pos.entryPrice)}، حالي ${fmtPrice(price)}، " +
                                    "وقف ${fmtPrice(pos.stopPrice)}، هدف ${fmtPrice(pos.takePrice)}، " +
                                    "هامش محجوز ${fmtMoney(if (pos.marginReserved > 0.0) pos.marginReserved else pos.notional)}، " +
                                    "سبريد دخول ${fmtNum(pos.spreadBp, 1)}bp، انزلاق ${fmtNum(pos.slipBp, 1)}bp" +
                                    if (pos.borrowAccrued > 0.0) "، اقتراض متراكم ${fmtMoney(pos.borrowAccrued)}" else "" +
                                    "، انتهاء زمني ${fmtTime(pos.expiryTime)}. الإغلاق اليدوي من قسم المراكز في الأقسام."
                            )
                        }
                        .padding(horizontal = 7.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${if (pos.direction > 0) "شراء" else "بيع"} ${pos.symbol}",
                        fontSize = 11.sp, lineHeight = 13.sp, maxLines = 1,
                        fontWeight = FontWeight.Bold, color = McText
                    )
                    Text(
                        text = "دخول ${fmtPrice(pos.entryPrice)} • حالي ${fmtPrice(price)}",
                        fontSize = 9.sp, lineHeight = 11.sp, maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        fontFamily = FontFamily.Monospace, color = McMuted,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = "${if (pnl >= 0.0) "+" else ""}${fmtMoney(pnl)}",
                        fontSize = 11.sp, lineHeight = 13.sp, maxLines = 1,
                        fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold,
                        color = if (pnl >= 0.0) McGreen else McRed
                    )
                }
            }
        }
    }
}

@Composable
private fun ConfidenceMini(state: BrainState, modifier: Modifier = Modifier, compact: Boolean = false) {
    McCardBox(title = "بطاقة الثقة — الحكم", modifier = modifier) {
        val cards = state.confidenceCards()
        for (card in if (compact) cards.take(2) else cards) {
            val shortName = when {
                card.engine.contains("مقطع") -> "اتجاه v2.3"
                card.engine.contains("الكلي") && card.engine.contains("اتجاه") -> "اتجاه كلي"
                else -> "Lead-Lag ظل"
            }
            Text(
                text = "$shortName: ${card.trades} • فوز ${fmtNum(card.winRatePct, 0)}% • " +
                    "متوقع ${fmtMoney(card.expectancy)} [${fmtMoney(card.expLow)}، ${fmtMoney(card.expHigh)}]",
                fontSize = 9.sp, lineHeight = 10.sp,
                fontFamily = FontFamily.Monospace, color = McText,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
        Text(
            text = cards.firstOrNull()?.verdict ?: "لا حافة مثبتة.",
            fontSize = 9.sp, lineHeight = 10.sp, color = McAmber,
            maxLines = 1, overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun LogStrip(state: BrainState, modifier: Modifier = Modifier, onOpenLog: () -> Unit = {}, compact: Boolean = false) {
    McCardBox(
        title = "سجل القرارات والرفض — المس للكامل ⏫⏬",
        modifier = modifier,
        onClick = onOpenLog
    ) {
        if (state.audit.isEmpty()) {
            Text(text = "بانتظار أول قرار…", fontSize = 10.sp, color = McMuted)
            return@McCardBox
        }
        Text(
            text = state.lastRejectExamples.lastOrNull()
                ?: "لا رفض مصنف بعد — يبدأ العد مع أول فحص v2.9.",
            fontSize = 9.sp, lineHeight = 11.sp, color = McRed,
            maxLines = 1, overflow = TextOverflow.Ellipsis
        )
        for (entry in state.audit.takeLast(if (compact) 1 else 2).reversed()) {
            Text(
                text = "${fmtTime(entry.time)} [${entry.agent}] ${entry.text}",
                fontSize = 9.sp, lineHeight = 11.sp,
                color = McMuted,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(vertical = 0.dp)
            )
        }
    }
}


@Composable
private fun OpsTape(state: BrainState, modifier: Modifier = Modifier, compact: Boolean = false) {
    val kindColor = { kind: String ->
        when (kind) {
            "fill" -> McGreen
            "close" -> McCyan
            "reject", "breaker" -> McRed
            "order" -> McAmber
            else -> McMuted
        }
    }
    McCardBox(title = "عمليات حية — Time & Sales", modifier = modifier) {
        if (state.liveEvents.isEmpty()) {
            Text(text = "بانتظار أول فحص/حدث… الأسعار الحية تصل كل ${if (state.lightData) 15 else 5} ثوانٍ.", fontSize = 9.sp, lineHeight = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = McMuted)
        }
        for (event in state.liveEvents.takeLast(if (compact || state.orders.isNotEmpty()) 1 else 2).reversed()) {
            val ageSec = (System.currentTimeMillis() - event.timeMs) / 1000L
            Text(
                text = "${fmtTime(event.timeMs)} [${event.agent}] ${event.text}",
                fontSize = 9.sp, lineHeight = 11.sp,
                fontFamily = FontFamily.Monospace,
                color = kindColor(event.kind).copy(alpha = if (ageSec < 10L) 1f else 0.65f),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(vertical = 1.dp)
            )
        }
        val lastOrder = state.orders.lastOrNull()
        if (lastOrder != null && !compact) {
            Text(
                text = "آخر أمر: ${lastOrder.side} ${lastOrder.symbol} ${lastOrder.status} " +
                    "${fmtMoney(lastOrder.filledNotional)}/${fmtMoney(lastOrder.requestedNotional)} " +
                    "@ ${fmtPrice(lastOrder.execPrice)} • تأخير ${lastOrder.filledMs - lastOrder.sentMs}ms • ${lastOrder.note}",
                fontSize = 9.sp, lineHeight = 11.sp,
                color = McAmber,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun BookCard(state: BrainState, modifier: Modifier = Modifier) {
    val focus = state.focusSymbol()
    val tick = state.ticks[focus]
    McCardBox(title = "دفتر أوامر — $focus", modifier = modifier) {
        if (tick == null) {
            Text(text = "بانتظار bid/ask حي…", fontSize = 10.sp, color = McMuted)
            return@McCardBox
        }
        val ageSec = (System.currentTimeMillis() - tick.timeMs) / 1000L
        Text(
            text = "bid ${fmtPrice(tick.bid)} • ask ${fmtPrice(tick.ask)} • سبريد ${fmtNum(tick.spreadBp, 1)}bp • عمر ${ageSec}ث (${tick.source})",
            fontSize = 9.sp, lineHeight = 11.sp, maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            fontFamily = FontFamily.Monospace,
            color = McCyan
        )
        val asks = if (state.depthSymbol == focus) state.depthAsks.take(1).reversed() else emptyList()
        val bids = if (state.depthSymbol == focus) state.depthBids.take(1) else emptyList()
        val maxQty = max(0.0001, (asks + bids).maxOfOrNull { it.qty } ?: 0.0001)
        for (level in asks) {
            DepthRow(level, maxQty, McRed)
        }
        if (asks.isEmpty() && bids.isEmpty()) {
            Text(text = "الدفتر المصغر يصل مع أول tick…", fontSize = 9.sp, lineHeight = 11.sp, maxLines = 1, color = McMuted)
        }
        for (level in bids) {
            DepthRow(level, maxQty, McGreen)
        }
    }
}

@Composable
private fun DepthRow(level: DepthLevel, maxQty: Double, color: Color) {
    val fraction = (level.qty / maxQty).toFloat().coerceIn(0.03f, 1f)
    val animated by animateFloatAsState(
        targetValue = fraction,
        animationSpec = tween(durationMillis = 500),
        label = "depth"
    )
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 1.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Text(
            text = fmtPrice(level.price),
            fontSize = 9.sp, lineHeight = 11.sp, maxLines = 1,
            fontFamily = FontFamily.Monospace,
            color = color,
            modifier = Modifier.width(62.dp)
        )
        Box(
            modifier = Modifier.weight(1f).height(8.dp)
                .background(Color(0xFF071222), RoundedCornerShape(3.dp))
        ) {
            Box(
                modifier = Modifier.fillMaxWidth(animated).height(8.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(color.copy(alpha = 0.75f))
            )
        }
        Text(
            text = fmtNum(level.qty, 3),
            fontSize = 9.sp, lineHeight = 11.sp, maxLines = 1,
            fontFamily = FontFamily.Monospace,
            color = McMuted,
            modifier = Modifier.width(50.dp)
        )
    }
}

@Composable
private fun LiveCandleCard(state: BrainState, modifier: Modifier = Modifier) {
    val focus = state.focusSymbol()
    val candles = state.candles[focus]?.takeLast(28) ?: emptyList()
    val tick = state.ticks[focus]
    val pos = state.positions.firstOrNull { it.symbol == focus }
    McCardBox(title = "شمعة حية — $focus", modifier = modifier) {
        if (candles.isEmpty()) {
            Text(text = "بانتظار الشموع…", fontSize = 10.sp, color = McMuted)
            return@McCardBox
        }
        Canvas(
            modifier = Modifier.fillMaxWidth().weight(1f)
                .background(Color(0xFF071222), RoundedCornerShape(10.dp))
                .padding(6.dp)
        ) {
            val forming = tick?.mid
            var lo = candles.minOf { it.low }
            var hi = candles.maxOf { it.high }
            if (forming != null) {
                lo = min(lo, forming)
                hi = max(hi, forming)
            }
            if (pos != null) {
                lo = min(lo, min(pos.stopPrice, pos.takePrice))
                hi = max(hi, max(pos.stopPrice, pos.takePrice))
            }
            val range = max(hi - lo, hi * 0.0005)
            fun yOf(price: Double): Float =
                size.height - ((price - lo) / range).toFloat() * size.height
            val slot = size.width / (candles.size + 1)
            for (index in candles.indices) {
                val candle = candles[index]
                val x = slot * index + slot / 2f
                val up = candle.close >= candle.open
                val color = if (up) McGreen else McRed
                drawLine(color, Offset(x, yOf(candle.high)), Offset(x, yOf(candle.low)), 2f)
                val top = yOf(max(candle.open, candle.close))
                val bottom = yOf(min(candle.open, candle.close))
                drawRect(
                    color = color,
                    topLeft = Offset(x - slot * 0.32f, top),
                    size = androidx.compose.ui.geometry.Size(slot * 0.64f, max(3f, bottom - top))
                )
            }
            if (forming != null) {
                val x = slot * candles.size + slot / 2f
                val lastClose = candles.last().close
                val color = if (forming >= lastClose) McGreen else McRed
                drawLine(
                    color, Offset(x, yOf(max(forming, lastClose))),
                    Offset(x, yOf(min(forming, lastClose))), 5f, cap = StrokeCap.Round
                )
                drawCircle(Color.White, 5f, Offset(x, yOf(forming)))
            }
            val axisPaint = android.graphics.Paint().apply {
                color = android.graphics.Color.rgb(143, 168, 196)
                textSize = 8.dp.toPx()
                isAntiAlias = true
            }
            drawContext.canvas.nativeCanvas.drawText(fmtPrice(hi), 2f, 9.dp.toPx(), axisPaint)
            drawContext.canvas.nativeCanvas.drawText(fmtPrice(lo), 2f, size.height - 2.dp.toPx(), axisPaint)
            if (pos != null) {
                drawLine(McCyan, Offset(0f, yOf(pos.entryPrice)), Offset(size.width, yOf(pos.entryPrice)), 2f)
                drawLine(McRed, Offset(0f, yOf(pos.stopPrice)), Offset(size.width, yOf(pos.stopPrice)), 2f)
                drawLine(McGreen, Offset(0f, yOf(pos.takePrice)), Offset(size.width, yOf(pos.takePrice)), 2f)
            }
        }
        Text(
            text = if (pos != null) {
                "دخول ${fmtPrice(pos.entryPrice)} (سماوي) • وقف ${fmtPrice(pos.stopPrice)} (أحمر) • هدف ${fmtPrice(pos.takePrice)} (أخضر)"
            } else {
                "آخر عمود = السعر الحي الآن ${tick?.let { fmtPrice(it.mid) } ?: "—"} مقابل إغلاق آخر شمعة."
            },
            fontSize = 9.sp, lineHeight = 11.sp, maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            fontFamily = FontFamily.Monospace,
            color = McMuted
        )
    }
}
