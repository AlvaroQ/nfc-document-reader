package io.github.alvaroq.nfcdocumentreader.app

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.alvaroq.nfcdocumentreader.CheckStatus

/**
 * The itinerary: six stations, the ones behind ticked, the current one gold
 * and larger, the ones ahead numbered. [stalled] marks the current station
 * in the alarm colour (the read stopped there).
 */
@Composable
fun RouteBar(current: Station, modifier: Modifier = Modifier, stalled: Boolean = false, compact: Boolean = false) {
    val ink = LocalInk.current
    val dot = if (compact) 22.dp else 30.dp
    Row(
        modifier.fillMaxWidth().semantics { contentDescription = "Station ${current.ordinal + 1} of 6, ${current.label}" },
        verticalAlignment = Alignment.Top,
    ) {
        Station.entries.forEach { station ->
            val done = station.ordinal < current.ordinal
            val now = station == current
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.fillMaxWidth().height(dot), contentAlignment = Alignment.Center) {
                    // The connectors run from cell edge to the dot's edge, never across a dot:
                    // the left half belongs to the way in, the right half to the way out.
                    Canvas(Modifier.fillMaxWidth().height(2.dp)) {
                        val y = size.height / 2
                        val gap = dot.toPx() / 2 + 4.dp.toPx()
                        val cx = size.width / 2
                        fun segment(from: Float, to: Float, reached: Boolean) {
                            if (to - from < 2f) return
                            drawLine(
                                if (reached) ink.text else ink.cardEdge, Offset(from, y), Offset(to, y), 2.dp.toPx(), StrokeCap.Round,
                                if (reached) null else PathEffect.dashPathEffect(floatArrayOf(3f, 6f)),
                            )
                        }
                        if (station.ordinal > 0) segment(0f, cx - gap, station.ordinal <= current.ordinal)
                        if (station.ordinal < Station.entries.size - 1) segment(cx + gap, size.width, station.ordinal < current.ordinal)
                    }
                    val fill by animateColorAsState(
                        when {
                            now && stalled -> ink.fail
                            now -> ink.gold
                            done -> ink.text
                            else -> ink.app
                        },
                        label = "station",
                    )
                    Box(
                        Modifier.size(dot).scale(stationScale(now)).background(fill, CircleShape)
                            .border(2.dp, if (done || now) fill else ink.cardEdge, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        when {
                            done -> StatusGlyph(CheckStatus.PASSED, ink.app, Modifier.size(dot * 0.5f))
                            now && stalled -> StatusGlyph(CheckStatus.FAILED, Color.White, Modifier.size(dot * 0.45f))
                            else -> Text(
                                "${station.ordinal + 1}",
                                color = if (now) ink.onGold else ink.textMute, fontWeight = FontWeight.Bold,
                                fontSize = if (compact) 11.sp else 13.sp,
                            )
                        }
                    }
                }
                if (!compact || now) {
                    Text(
                        station.label,
                        color = if (now) ink.text else ink.textMute,
                        fontWeight = if (now) FontWeight.Bold else FontWeight.Normal,
                        fontSize = 10.sp, maxLines = 1, softWrap = false, modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
        }
    }
}

private operator fun androidx.compose.ui.unit.Dp.times(f: Float) = androidx.compose.ui.unit.Dp(value * f)

/** The large picture of a station, drawn as line art in ink. */
@Composable
fun StationGlyph(station: Station, modifier: Modifier = Modifier) {
    val ink = LocalInk.current
    Canvas(modifier) {
        val s = size.minDimension
        val o = Offset((size.width - s) / 2, (size.height - s) / 2)
        val w = s * 0.045f
        val stroke = Stroke(w, cap = StrokeCap.Round)
        fun p(x: Float, y: Float) = Offset(o.x + s * x, o.y + s * y)
        fun rect(x: Float, y: Float, rw: Float, rh: Float, r: Float = 0.06f) =
            drawRoundRect(ink.ink, p(x, y), Size(s * rw, s * rh), CornerRadius(s * r), style = stroke)
        when (station) {
            Station.KEY -> {
                drawCircle(ink.ink, s * 0.16f, p(0.32f, 0.5f), style = stroke)
                drawLine(ink.ink, p(0.48f, 0.5f), p(0.85f, 0.5f), w, StrokeCap.Round)
                drawLine(ink.ink, p(0.72f, 0.5f), p(0.72f, 0.64f), w, StrokeCap.Round)
                drawLine(ink.ink, p(0.82f, 0.5f), p(0.82f, 0.6f), w, StrokeCap.Round)
            }
            Station.DOCUMENT -> {
                rect(0.3f, 0.12f, 0.4f, 0.76f, 0.08f)
                drawCircle(ink.ink, s * 0.04f, p(0.5f, 0.78f), style = stroke)
                for (i in 1..3) {
                    drawArc(ink.gold, 215f, 110f, false, p(0.5f - 0.07f * i, 0.36f - 0.07f * i), Size(s * 0.14f * i, s * 0.14f * i), style = stroke)
                }
            }
            Station.OPEN -> {
                rect(0.26f, 0.44f, 0.48f, 0.4f)
                drawArc(ink.ink, 180f, 160f, false, p(0.34f, 0.16f), Size(s * 0.32f, s * 0.4f), style = stroke)
                drawCircle(ink.gold, s * 0.05f, p(0.5f, 0.6f))
                drawLine(ink.gold, p(0.5f, 0.62f), p(0.5f, 0.72f), w, StrokeCap.Round)
            }
            Station.DATA -> {
                rect(0.24f, 0.12f, 0.52f, 0.76f)
                listOf(0.3f, 0.42f, 0.54f, 0.66f).forEachIndexed { i, y ->
                    drawLine(if (i == 0) ink.gold else ink.ink, p(0.34f, y), p(if (i == 3) 0.54f else 0.66f, y), w, StrokeCap.Round)
                }
            }
            Station.PHOTO -> {
                rect(0.24f, 0.12f, 0.52f, 0.76f)
                drawCircle(ink.ink, s * 0.1f, p(0.5f, 0.38f), style = stroke)
                drawArc(ink.ink, 180f, 180f, false, p(0.32f, 0.54f), Size(s * 0.36f, s * 0.36f), style = stroke)
            }
            Station.VERIFY -> {
                val dash = Stroke(w, cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(s * 0.05f, s * 0.04f)))
                listOf(0.2f to 0.2f, 0.54f to 0.2f, 0.2f to 0.54f, 0.54f to 0.54f).forEach { (x, y) ->
                    drawRoundRect(ink.gold, p(x, y), Size(s * 0.26f, s * 0.26f), CornerRadius(s * 0.04f), style = dash)
                }
            }
        }
    }
}

/** The abstract holder silhouette shown when no photo was decoded. */
@Composable
fun Silhouette(modifier: Modifier = Modifier) {
    val ink = LocalInk.current
    Canvas(modifier.background(ink.paper2)) {
        val s = size.minDimension
        drawCircle(ink.inkMute.copy(alpha = 0.5f), s * 0.2f, Offset(size.width / 2, size.height * 0.4f))
        val body = Path().apply {
            moveTo(size.width * 0.15f, size.height)
            quadraticTo(size.width / 2, size.height * 0.5f, size.width * 0.85f, size.height)
            close()
        }
        drawPath(body, ink.inkMute.copy(alpha = 0.5f))
    }
}

/** A small caps label such as "STATION 2 OF 6 · DOCUMENT". */
@Composable
fun Eyebrow(text: String, modifier: Modifier = Modifier, colour: Color = LocalInk.current.textMute) {
    Text(text.uppercase(), style = MaterialTheme.typography.labelSmall, color = colour, modifier = modifier)
}

