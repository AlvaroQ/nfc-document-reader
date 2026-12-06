package io.github.alvaroq.nfcdocumentreader.app

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * "Stamps": paper and ink by day, a night version with ink-navy around paper
 * cards. Colours from the chosen proposal; system fonts only.
 */
@Immutable
class Ink(
    val app: Color,
    val text: Color,
    val textMute: Color,
    val paper: Color,
    val paper2: Color,
    val ink: Color,
    val inkMute: Color,
    val rule: Color,
    val pass: Color,
    val passBg: Color,
    val fail: Color,
    val failBg: Color,
    val na: Color,
    val warn: Color,
    val warnBg: Color,
    val gold: Color,
    val goldHi: Color,
    val onGold: Color,
    val button: Color,
    val onButton: Color,
    /** The edge of a paper card and of a station ahead: visible on the page colour in both themes. */
    val cardEdge: Color,
)

private val Day = Ink(
    app = Color(0xFFF2EBDA), text = Color(0xFF1D2B4B), textMute = Color(0xFF5A5344),
    paper = Color(0xFFFCF9F0), paper2 = Color(0xFFEFE6D0), ink = Color(0xFF1D2B4B), inkMute = Color(0xFF5A5344),
    rule = Color(0xFFCBBF9F), pass = Color(0xFF17624A), passBg = Color(0xFFDFEDE2), fail = Color(0xFFA5231B),
    failBg = Color(0xFFF6DCD7), na = Color(0xFF6B5E46), warn = Color(0xFF8A4B00), warnBg = Color(0xFFF4E2C2),
    gold = Color(0xFFC28F26), goldHi = Color(0xFFE2B650), onGold = Color(0xFF2B1F04),
    button = Color(0xFF1D2B4B), onButton = Color(0xFFFCF9F0), cardEdge = Color(0xFF9C8E6C),
)

private val Night = Ink(
    app = Color(0xFF101A36), text = Color(0xFFEDE5D0), textMute = Color(0xFFA8B1CB),
    paper = Color(0xFFE8DFC6), paper2 = Color(0xFFD8CEB1), ink = Color(0xFF18233F), inkMute = Color(0xFF4B4435),
    rule = Color(0xFFB3A888), pass = Color(0xFF14583F), passBg = Color(0xFFCFE3D4), fail = Color(0xFF9A1C15),
    failBg = Color(0xFFEBCBC5), na = Color(0xFF5C503A), warn = Color(0xFF7A4200), warnBg = Color(0xFFEBD6AE),
    gold = Color(0xFFD9A53A), goldHi = Color(0xFFF0C766), onGold = Color(0xFF241A03),
    button = Color(0xFFE8C060), onButton = Color(0xFF18233F), cardEdge = Color(0xFFB3A888),
)

val LocalInk = staticCompositionLocalOf { Day }

/** Headings in the system serif, the rest in the system sans, codes in monospace. */
val Serif = FontFamily.Serif
val Mono = FontFamily.Monospace

@Composable
fun StampsTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val ink = if (dark) Night else Day
    val scheme = if (dark) {
        darkColorScheme(
            primary = ink.button, onPrimary = ink.onButton, background = ink.app, onBackground = ink.text,
            surface = ink.app, onSurface = ink.text, error = ink.fail, outline = ink.rule,
        )
    } else {
        lightColorScheme(
            primary = ink.button, onPrimary = ink.onButton, background = ink.app, onBackground = ink.text,
            surface = ink.app, onSurface = ink.text, error = ink.fail, outline = ink.rule,
        )
    }
    val base = Typography()
    val typography = base.copy(
        headlineLarge = TextStyle(fontFamily = Serif, fontWeight = FontWeight.Bold, fontSize = 34.sp, lineHeight = 40.sp),
        headlineSmall = TextStyle(fontFamily = Serif, fontWeight = FontWeight.Bold, fontSize = 24.sp, lineHeight = 30.sp),
        titleMedium = TextStyle(fontFamily = Serif, fontWeight = FontWeight.Bold, fontSize = 18.sp, lineHeight = 24.sp),
        labelSmall = base.labelSmall.copy(fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp),
    )
    CompositionLocalProvider(LocalInk provides ink) {
        MaterialTheme(colorScheme = scheme, typography = typography, content = content)
    }
}
