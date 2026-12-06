package io.github.alvaroq.nfcdocumentreader.app

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.alvaroq.nfcdocumentreader.CheckStatus
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/*
 * The ink of the result: a stamp per check and the seal of authenticity.
 * Three looks that differ by shape, never by colour alone: passed is a
 * double-bordered stamp with a tick, not checked an empty dashed outline,
 * failed a struck-through VOID mark.
 */

/** One check as a stamp that lands after [delayMillis]. */
@Composable
fun InkStamp(stamp: Stamp, delayMillis: Int, modifier: Modifier = Modifier) {
    val ink = LocalInk.current
    val landed = remember(stamp) { Animatable(if (delayMillis < 0) 1f else 0f) }
    LaunchedEffect(stamp) {
        if (delayMillis >= 0) {
            delay(delayMillis.toLong())
            landed.animateTo(1f, spring(dampingRatio = 0.45f, stiffness = Spring.StiffnessMediumLow))
        }
    }
    val colour = when (stamp.status) {
        CheckStatus.PASSED -> ink.pass
        CheckStatus.FAILED -> ink.fail
        CheckStatus.NOT_AVAILABLE -> ink.na
    }
    val tilt = when (stamp.name) {
        "Data" -> -4f
        "Signature" -> 3f
        "Issuer" -> -2f
        else -> 4f
    }
    Column(
        modifier.semantics { contentDescription = "${stamp.title}: ${stamp.word}, ${stamp.why}" },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(stamp.name.uppercase(), style = androidx.compose.material3.MaterialTheme.typography.labelSmall, color = ink.inkMute)
        Box(
            Modifier.padding(top = 4.dp).fillMaxWidth().height(58.dp)
                .scale(1.6f - 0.6f * landed.value).alpha(landed.value.coerceIn(0f, 1f)).rotate(tilt),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.fillMaxSize().padding(2.dp)) { drawStampFrame(stamp.status, colour) }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                StatusGlyph(stamp.status, colour, Modifier.size(14.dp))
                Text(
                    when (stamp.status) {
                        CheckStatus.PASSED -> "PASSED"
                        CheckStatus.FAILED -> "FAILED"
                        CheckStatus.NOT_AVAILABLE -> "NOT CHECKED"
                    },
                    color = colour, fontWeight = FontWeight.Black, fontSize = 12.sp, letterSpacing = 1.sp,
                )
            }
        }
        Text(
            stamp.why.replaceFirstChar { it.uppercase() },
            color = ink.inkMute, fontSize = 11.sp, lineHeight = 14.sp, textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}

private fun DrawScope.drawStampFrame(status: CheckStatus, colour: Color) {
    val r = CornerRadius(8.dp.toPx())
    val w = 2.dp.toPx()
    when (status) {
        CheckStatus.PASSED -> {
            drawRoundRect(colour.copy(alpha = 0.08f), cornerRadius = r)
            drawRoundRect(colour, cornerRadius = r, style = Stroke(w))
            val g = 4.dp.toPx()
            drawRoundRect(colour, Offset(g, g), Size(size.width - 2 * g, size.height - 2 * g), CornerRadius(5.dp.toPx()), style = Stroke(w / 2))
            speckles(colour)
        }
        CheckStatus.NOT_AVAILABLE ->
            drawRoundRect(colour, cornerRadius = r, style = Stroke(w, pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 7f))))
        CheckStatus.FAILED -> {
            drawRoundRect(colour.copy(alpha = 0.10f), cornerRadius = r)
            drawRoundRect(colour, cornerRadius = r, style = Stroke(w * 1.4f))
            drawLine(colour, Offset(6.dp.toPx(), size.height - 6.dp.toPx()), Offset(size.width - 6.dp.toPx(), 6.dp.toPx()), w * 1.6f, StrokeCap.Round)
            speckles(colour)
        }
    }
}

/** A few dropped ink dots: the vector stand-in for a rough ink edge. Fixed positions, no randomness. */
private fun DrawScope.speckles(colour: Color) {
    val dots = listOf(0.08f to 0.12f, 0.93f to 0.2f, 0.85f to 0.9f, 0.15f to 0.86f, 0.5f to 0.04f)
    dots.forEach { (x, y) -> drawCircle(colour.copy(alpha = 0.55f), 1.4.dp.toPx(), Offset(size.width * x, size.height * y)) }
}

/** Tick, cross or dash: the status shape that goes with the word. */
@Composable
fun StatusGlyph(status: CheckStatus, colour: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = 2.2.dp.toPx()
        when (status) {
            CheckStatus.PASSED -> {
                val p = Path().apply {
                    moveTo(size.width * 0.15f, size.height * 0.55f)
                    lineTo(size.width * 0.42f, size.height * 0.8f)
                    lineTo(size.width * 0.88f, size.height * 0.22f)
                }
                drawPath(p, colour, style = Stroke(w, cap = StrokeCap.Round))
            }
            CheckStatus.FAILED -> {
                drawLine(colour, Offset(size.width * 0.2f, size.height * 0.2f), Offset(size.width * 0.8f, size.height * 0.8f), w, StrokeCap.Round)
                drawLine(colour, Offset(size.width * 0.8f, size.height * 0.2f), Offset(size.width * 0.2f, size.height * 0.8f), w, StrokeCap.Round)
            }
            CheckStatus.NOT_AVAILABLE ->
                drawLine(colour, Offset(size.width * 0.2f, size.height * 0.5f), Offset(size.width * 0.8f, size.height * 0.5f), w, StrokeCap.Round)
        }
    }
}

/**
 * The verdict mark at the top of a result: the scalloped gold seal when the
 * document is authentic, a dashed ring when it is partial, a red VOID when a
 * check failed. Only the seal is celebrated.
 */
@Composable
fun VerdictMark(verdict: Verdict, modifier: Modifier = Modifier, delayMillis: Int = 0) {
    val ink = LocalInk.current
    val landed = remember(verdict) { Animatable(if (delayMillis < 0) 1f else 0f) }
    LaunchedEffect(verdict) {
        if (delayMillis >= 0) {
            delay(delayMillis.toLong())
            landed.animateTo(1f, spring(dampingRatio = if (verdict == Verdict.AUTHENTIC) 0.4f else 0.8f, stiffness = Spring.StiffnessLow))
        }
    }
    Box(modifier.size(56.dp).scale(1.5f - 0.5f * landed.value).alpha(landed.value.coerceIn(0f, 1f)), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val c = center
            val rad = size.minDimension / 2
            when (verdict) {
                Verdict.AUTHENTIC -> {
                    val p = Path()
                    val n = 24
                    for (i in 0..n * 2) {
                        val a = (i.toFloat() / (n * 2)) * 2 * PI
                        val rr = if (i % 2 == 0) rad else rad * 0.9f
                        val x = c.x + rr * cos(a).toFloat()
                        val y = c.y + rr * sin(a).toFloat()
                        if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
                    }
                    p.close()
                    drawPath(p, ink.gold)
                    drawCircle(ink.goldHi, rad * 0.72f, c)
                    drawCircle(ink.onGold, rad * 0.72f, c, style = Stroke(1.5.dp.toPx()))
                    val t = Path().apply {
                        moveTo(c.x - rad * 0.32f, c.y + rad * 0.02f)
                        lineTo(c.x - rad * 0.08f, c.y + rad * 0.26f)
                        lineTo(c.x + rad * 0.36f, c.y - rad * 0.24f)
                    }
                    drawPath(t, ink.onGold, style = Stroke(4.dp.toPx(), cap = StrokeCap.Round))
                }
                Verdict.PARTIAL -> {
                    drawCircle(ink.na, rad * 0.92f, c, style = Stroke(2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))))
                    drawLine(ink.na, Offset(c.x - rad * 0.3f, c.y), Offset(c.x + rad * 0.3f, c.y), 3.dp.toPx(), StrokeCap.Round)
                }
                Verdict.VERIFICATION_FAILED -> {
                    drawCircle(ink.failBg, rad * 0.92f, c)
                    drawCircle(ink.fail, rad * 0.92f, c, style = Stroke(3.dp.toPx()))
                    drawLine(ink.fail, Offset(c.x - rad * 0.6f, c.y + rad * 0.6f), Offset(c.x + rad * 0.6f, c.y - rad * 0.6f), 3.dp.toPx(), StrokeCap.Round)
                }
            }
        }
        if (verdict == Verdict.VERIFICATION_FAILED) {
            Text("VOID", color = ink.fail, fontWeight = FontWeight.Black, fontSize = 13.sp, modifier = Modifier.rotate(-14f))
        }
    }
}

/** A thin perforated rule, as on a ticket. */
@Composable
fun Perforation(modifier: Modifier = Modifier) {
    val ink = LocalInk.current
    Canvas(modifier.fillMaxWidth().height(2.dp)) {
        drawLine(ink.rule, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), 2.dp.toPx(), StrokeCap.Round, PathEffect.dashPathEffect(floatArrayOf(2f, 9f)))
    }
}

/** Grows the weight of a station dot when it becomes current. */
@Composable
fun stationScale(current: Boolean): Float =
    animateFloatAsState(if (current) 1f else 0.78f, spring(dampingRatio = 0.5f, stiffness = Spring.StiffnessMedium), label = "station").value

/** A gentle pulse for the long wait: 1 to 1.06 and back. */
@Composable
fun pulse(active: Boolean): Float {
    val a = remember { Animatable(1f) }
    LaunchedEffect(active) {
        if (!active) {
            a.snapTo(1f)
            return@LaunchedEffect
        }
        while (true) {
            a.animateTo(1.06f, tween(900))
            a.animateTo(1f, tween(900))
        }
    }
    return a.value
}

