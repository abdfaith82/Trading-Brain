package com.abd.tradingbrain

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlin.math.max

// الحلبة v2.6: مقارنة ورقية شفافة بين أربعة منافسين من نفس رأس مال
// البداية 1000$ ونفس لحظة البدء ونفس البيانات الحية. لغة العرض مستوحاة
// من لوحات «معركة النماذج» التسويقية، لكن الأرقام هنا فعلية من محركاتنا
// وبفترات ثقة وحجم عينة، بلا رافعة ولا متوسط نزول ولا ادعاء ربح.

data class ArenaPosition(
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
    val slipBp: Double = 0.0,
    val borrowAccrued: Double = 0.0,
    val lastBorrowMs: Long = 0L
)

data class ArenaTrade(
    val symbol: String,
    val direction: Int,
    val netPnl: Double,
    val notional: Double,
    val entryTime: Long,
    val exitTime: Long,
    val exitReason: String,
    val feesTotal: Double = 0.0,
    val borrowTotal: Double = 0.0,
    val slipBp: Double = 0.0
)

// صف واحد في جدول صدارة الحلبة، يُحسب حيًا من BrainState.
data class ArenaRow(
    val id: String,
    val name: String,
    val desc: String,
    val equity: Double,
    val returnPct: Double,
    val trades: Int,
    val wins: Int,
    val hasWinRate: Boolean,
    val winRatePct: Double,
    val winLowPct: Double,
    val winHighPct: Double,
    val peak: Double,
    val givebackPct: Double,
    val maxDrawdownPct: Double,
    val feesPaid: Double,
    val status: String, // نشط / موقوف بقاطع / مصفّى
    val statusReason: String,
    val tags: List<String>,
    val history: List<Double>,
    val openText: String,
    val lastTradesText: String,
    val tradesLabel: String = "صفقات مغلقة",
    val closedPnl: Double = 0.0,
    val bestTrade: Double = 0.0,
    val worstTrade: Double = 0.0
)

fun arenaColor(id: String): Color = when (id) {
    "trend" -> Color(0xFF22C55E)
    "leadlag" -> Color(0xFFF97316)
    "basket" -> Color(0xFF38BDF8)
    "weekly" -> Color(0xFFA78BFA)
    else -> Color(0xFFE5EDF7)
}

@Composable
private fun ArenaSpark(points: List<Double>, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        if (points.size < 2) {
            drawLine(
                color = color,
                start = Offset(0f, size.height / 2f),
                end = Offset(size.width, size.height / 2f),
                strokeWidth = 2f
            )
            return@Canvas
        }
        val minV = points.min()
        val maxV = points.max()
        val range = max(0.01, maxV - minV)
        var prev: Offset? = null
        points.forEachIndexed { i, v ->
            val x = size.width * i.toFloat() / (points.size - 1).toFloat()
            val y = size.height - ((v - minV) / range).toFloat() * (size.height - 4f) - 2f
            val p = Offset(x, y)
            val pp = prev
            if (pp != null) drawLine(color = color, start = pp, end = p, strokeWidth = 2.5f)
            prev = p
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ArenaScreen(state: BrainState, onBack: () -> Unit) {
    var confirmRestart by remember { mutableStateOf(false) }
    var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000L)
            nowMs = System.currentTimeMillis()
        }
    }
    val rows = state.arenaStandings()
    val leaderEquity = rows.maxOfOrNull { it.equity } ?: 1000.0
    val started = state.arenaStartMs > 0L
    val elapsedSec = if (started) max(0L, (nowMs - state.arenaStartMs) / 1000L) else 0L
    val elapsedText = String.format(
        java.util.Locale.US, "%02d:%02d:%02d",
        elapsedSec / 3600L, (elapsedSec % 3600L) / 60L, elapsedSec % 60L
    )

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0B1220))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item(key = "arena-header") {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(onClick = onBack) {
                        Text(text = "← عودة إلى لوحة القيادة")
                    }
                    Box(
                        modifier = Modifier
                            .background(Color(0xFFF59E0B), RoundedCornerShape(8.dp))
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    ) {
                        Text(
                            text = "ورقي — محاكاة",
                            color = Color(0xFF1A1205),
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp
                        )
                    }
                }
                Text(
                    text = "🏟️ الحلبة — Arena",
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFFE5EDF7)
                )
                Text(
                    text = if (started) {
                        "خمسة منافسين ورقيين من 1000$ على نفس البيانات الحية " +
                            "(الزخم الأسبوعي يبدأ عند أول شموع يومية كاملة). " +
                            "⏱️ زمن الحلبة $elapsedText — آخر تحديث ${fmtTime(state.lastUpdate)}."
                    } else {
                        "الحلبة تبدأ تلقائيًا عند أول بيانات حية كاملة للعملات السبع، " +
                            "وكل المنافسين من 1000$ في اللحظة نفسها."
                    },
                    fontSize = 13.sp,
                    color = Color(0xFF93A4BC)
                )
                Text(
                    text = "الترتيب يتحرك وحده مع الرصيد. فوز 100% من صفقات قليلة ضجيج لا حافة: " +
                        "انظر حجم العينة وفترة ثقة ويلسون قبل أي استنتاج.",
                    fontSize = 12.sp,
                    color = Color(0xFFFDE68A)
                )
            }
        }

        itemsIndexed(rows, key = { _, row -> row.id }) { index, row ->
            val color = arenaColor(row.id)
            val barFrac by animateFloatAsState(
                targetValue = if (leaderEquity > 0.0) {
                    (row.equity / leaderEquity).toFloat().coerceIn(0f, 1f)
                } else 0f,
                animationSpec = tween(durationMillis = 600),
                label = "arena-bar-${row.id}"
            )
            Box(
                modifier = Modifier
                    .animateItemPlacement()
                    .fillMaxWidth()
                    .background(Color(0xFF16213A), RoundedCornerShape(14.dp))
                    .border(1.5.dp, color.copy(alpha = 0.75f), RoundedCornerShape(14.dp))
                    .padding(12.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "#${index + 1}",
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace,
                                color = color
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Box(
                                modifier = Modifier
                                    .size(12.dp)
                                    .background(color, RoundedCornerShape(6.dp))
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Column {
                                Text(
                                    text = row.name,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFFE5EDF7)
                                )
                                Text(text = row.desc, fontSize = 11.sp, color = Color(0xFF93A4BC))
                            }
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                text = fmtMoney(row.equity),
                                fontSize = 19.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace,
                                color = Color(0xFFE5EDF7)
                            )
                            Text(
                                text = (if (row.returnPct >= 0.0) "+" else "") +
                                    fmtNum(row.returnPct, 2) + "% من 1000$",
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace,
                                color = if (row.returnPct >= 0.0) Color(0xFF22C55E)
                                else Color(0xFFEF4444)
                            )
                        }
                    }
                    // شريط تقدم مقابل المتصدر
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp)
                            .background(Color(0xFF0B1220), RoundedCornerShape(4.dp))
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(barFrac)
                                .height(8.dp)
                                .background(color, RoundedCornerShape(4.dp))
                        )
                    }
                    ArenaSpark(
                        points = row.history,
                        color = color,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(42.dp)
                    )
                    Text(
                        text = if (row.hasWinRate) {
                            "${row.tradesLabel} ${row.trades} — فوز ${row.wins} " +
                                "(${fmtNum(row.winRatePct, 1)}%، ويلسون 95%: " +
                                "${fmtNum(row.winLowPct, 1)}–${fmtNum(row.winHighPct, 1)}%)" +
                                if (row.trades < 30) " — عينة صغيرة، ضجيج" else ""
                        } else {
                            "لا صفقات مغلقة تُقاس عليها نسبة فوز (مرجع احتفاظ/نقد)."
                        },
                        fontSize = 12.sp,
                        color = Color(0xFFE5EDF7)
                    )
                    Text(
                        text = "بطاقة نتيجة: ربح مغلق ${fmtMoney(row.closedPnl)} — " +
                            "أفضل صفقة ${fmtMoney(row.bestTrade)} — أسوأ صفقة ${fmtMoney(row.worstTrade)} — " +
                            "فوز/خسارة ${row.wins}/${row.trades - row.wins}",
                        fontSize = 12.sp,
                        color = Color(0xFFE5EDF7)
                    )
                    Text(
                        text = "أعلى رصيد ${fmtMoney(row.peak)} — تراجع من القمة " +
                            "${fmtNum(row.givebackPct, 2)}% — أقصى تراجع " +
                            "${fmtNum(row.maxDrawdownPct, 2)}% — رسوم/اقتراض مدفوع " +
                            fmtMoney(row.feesPaid),
                        fontSize = 12.sp,
                        color = Color(0xFF93A4BC)
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val statusColor = when (row.status) {
                            "مصفّى" -> Color(0xFFEF4444)
                            "موقوف بقاطع" -> Color(0xFFF59E0B)
                            else -> Color(0xFF22C55E)
                        }
                        Box(
                            modifier = Modifier
                                .background(statusColor.copy(alpha = 0.18f), RoundedCornerShape(8.dp))
                                .border(1.dp, statusColor, RoundedCornerShape(8.dp))
                                .padding(horizontal = 8.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = "الحالة: ${row.status}",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = statusColor
                            )
                        }
                        if (row.statusReason.isNotEmpty()) {
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(text = row.statusReason, fontSize = 11.sp, color = Color(0xFF93A4BC))
                        }
                    }
                    if (row.tags.isNotEmpty()) {
                        Text(
                            text = "وسوم سلوك: " + row.tags.joinToString(" • "),
                            fontSize = 11.sp,
                            color = Color(0xFFFDE68A)
                        )
                    }
                    Text(text = row.openText, fontSize = 12.sp, color = Color(0xFFE5EDF7))
                    if (row.lastTradesText.isNotEmpty()) {
                        Text(text = row.lastTradesText, fontSize = 11.sp, color = Color(0xFF93A4BC))
                    }
                }
                if (row.status == "مصفّى") {
                    Text(
                        text = "مصفّى LIQUIDATED",
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFFEF4444),
                        modifier = Modifier
                            .align(Alignment.Center)
                            .rotate(-12f)
                            .border(3.dp, Color(0xFFEF4444), RoundedCornerShape(8.dp))
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }
        }

        item(key = "arena-events") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF16213A), RoundedCornerShape(14.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = "أحداث الحلبة الأخيرة",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFFE5EDF7)
                )
                if (state.arenaEvents.isEmpty()) {
                    Text(
                        text = "لا أحداث بعد — أول حدث عند بدء الحلبة أو أول صفقة Lead-Lag افتراضية.",
                        fontSize = 12.sp,
                        color = Color(0xFF93A4BC)
                    )
                } else {
                    for (event in state.arenaEvents.takeLast(10).reversed()) {
                        Text(text = event, fontSize = 12.sp, color = Color(0xFF93A4BC))
                    }
                }
            }
        }

        item(key = "arena-honesty") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "كيف تُحسب الحلبة بصدق: اتجاه 15د هو حسابك الرئيسي الفعلي نفسه، " +
                        "معروضًا مُطبّعًا لبداية 1000$ حتى يتساوى المنافسون (لا حساب ثانٍ). " +
                        "Lead-Lag محفظة افتراضية منفصلة داخل الحلبة فقط تنفذ إشاراته ورقيًا " +
                        "بنفس العتبات وبتنفيذ واقعي (bid/ask + انزلاق + رسم taker 0.10% + " +
                        "اقتراض مكشوف) — لا يفتح أي صفقة في حسابك الرئيسي أبدًا، وتكاليفه " +
                        "الواقعية قد تتجاوز 14bp التي افترضتها معايرة الحافة. السلة شراء " +
                        "متساوٍ للعملات السبع عند البدء بلا إعادة موازنة، وقيمتها بسعر bid. " +
                        "النقد مرجع بلا مخاطرة. الزخم الأسبوعي البطيء تجريبي بلا حافة " +
                        "مثبتة: تأهيل بزخم 28/14 يومًا فوق الصفر والسعر فوق متوسط 30 " +
                        "يومًا، أوزان متساوية بسقف 40% والباقي نقد، موازنة كل 7 أيام " +
                        "بتكاليف على المتداول فقط، وإيقاف مسجل مسبقًا عند تراجع 15% أو " +
                        "فترة ثقة سالبة بعد 12 أسبوعًا مكتملًا. اتجاه 15د ظل تعليمي منذ " +
                        "v2.8 بعد 78 صفقة بلا حافة. لا رافعة، لا متوسط نزول، لا وعد ربح، " +
                        "والحلبة تعمل بالخلفية مع خدمة التطبيق وتُحفظ حالتها. " +
                        "زر الإيقاف الفوري يوقف دخول Lead-Lag الافتراضي أيضًا.",
                    fontSize = 12.sp,
                    color = Color(0xFF93A4BC)
                )
                Button(
                    onClick = {
                        if (confirmRestart) {
                            state.restartArena()
                            confirmRestart = false
                        } else {
                            confirmRestart = true
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (confirmRestart) Color(0xFFEF4444)
                        else Color(0xFF2DD4BF)
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = if (confirmRestart) {
                            "تأكيد إعادة بدء الحلبة من 1000$؟ (حسابك الرئيسي لا يُمس)"
                        } else {
                            "إعادة بدء الحلبة من 1000$"
                        },
                        color = Color(0xFF04211C),
                        fontWeight = FontWeight.Bold
                    )
                }
                Spacer(modifier = Modifier.height(10.dp))
            }
        }
    }
}
