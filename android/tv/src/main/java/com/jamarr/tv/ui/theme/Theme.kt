package com.jamarr.tv.ui.theme

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.darkColorScheme
import com.jamarr.tv.R

/*
 * Jamarr TV design tokens, from the approved design canvas (web UI's default pink theme).
 * The boards are drawn at the TV's real UI size, 1920×1080 px = 960×540 dp at 320 dpi, so board px ÷ 2 = dp / sp:
 * a 240 px album card is 120.dp, a 20 px card title 10.sp.
 */

@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
private fun inter(weight: FontWeight) = Font(
    R.font.inter, weight = weight,
    variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight)),
)

/** Inter (variable, OFL; licence in tv/INTER-OFL.txt), 400–800. */
val Inter = FontFamily(
    inter(FontWeight.Normal), inter(FontWeight.Medium), inter(FontWeight.SemiBold),
    inter(FontWeight.Bold), inter(FontWeight.ExtraBold),
)

object JColors {
    /** The canvas (web `--bg`, surface-50). */
    val Bg = Color(0xFF0F1119)
    /** Icon strip. */
    val Strip = Color(0xFF11131D)
    /** Panels, menus, the track menu. */
    val Raised = Color(0xFF151826)
    /** Web accent (pink, the default theme). */
    val Accent = Color(0xFFFF006E)
    /** Accent text on dark (web `--accent-hover`). */
    val AccentText = Color(0xFFFF3388)
    val Text = Color(0xFFFFFFFF)
    /** Secondary text, white 70 %. */
    val Muted = Color(0xB3FFFFFF)
    /** Tertiary text, white 50 %. */
    val Subtle = Color(0x80FFFFFF)
    /** Chips, unfocused buttons: white 8 %. */
    val Chip = Color(0x14FFFFFF)
    /** Selected-not-focused list row, active strip item: white 12 %. */
    val Selected = Color(0x1FFFFFFF)
    /** Hairlines: white 10 %. */
    val Border = Color(0x1AFFFFFF)
    /** Progress track: white 20 %. */
    val Track = Color(0x33FFFFFF)
    /** Picture badge: black 72 %. */
    val Badge = Color(0xB8000000)
    /** Focused row / button: solid white with [OnFocus] text. */
    val Focus = Text
    val OnFocus = Bg
    val OnFocusMuted = Color(0xFF4A4D5C)
    /** Pink glow under focused cards. */
    val Glow = Color(0x80FF006E)
    /** Chart movement badges. */
    val Up = Color(0xFF3FE0B0)
    val Down = Color(0xFFFF8A8A)
    val Reentry = Color(0xFF5CE6FF)
    /** "Live" / ListenBrainz-connected dot. */
    val Positive = Color(0xFF00C48C)
}

object JShapes {
    val Art = RoundedCornerShape(5.dp)
    val ArtLarge = RoundedCornerShape(6.dp)
    val Row = RoundedCornerShape(5.dp)
    val Pill = RoundedCornerShape(50)
    val Badge = RoundedCornerShape(2.5.dp)
    val StripItem = RoundedCornerShape(8.dp)
    val Panel = RoundedCornerShape(8.dp)
    val Round = CircleShape
}

object JDimens {
    /** Icon strip: 96 px. */
    val Strip = 48.dp
    /** Content starts 48 px right of the strip and stops 48 px from the right edge. */
    val ContentStart = 24.dp
    val ContentEnd = 24.dp
    val ContentTop = 26.dp
    /** Album card: 240 px square, 28 px apart. */
    val Card = 120.dp
    val CardGap = 14.dp
    /** Artist picture in the Artists grid: 200 px. */
    val ArtistPic = 100.dp
    /** Focus ring 4 px. */
    val Ring = 2.dp
    const val FocusScale = 1.05f
    /** List rows: 64 px. */
    val TrackRow = 32.dp
}

@Immutable
data class JType(
    /** Screen hero titles: 56 px. */
    val hero: TextStyle = TextStyle(fontFamily = Inter, fontWeight = FontWeight.ExtraBold, fontSize = 28.sp, lineHeight = 31.sp, letterSpacing = (-0.5).sp),
    /** Artist name: 72 px. */
    val heroLarge: TextStyle = TextStyle(fontFamily = Inter, fontWeight = FontWeight.ExtraBold, fontSize = 36.sp, lineHeight = 38.sp, letterSpacing = (-0.75).sp),
    /** Screen titles: 40 px. */
    val screenTitle: TextStyle = TextStyle(fontFamily = Inter, fontWeight = FontWeight.ExtraBold, fontSize = 20.sp, lineHeight = 24.sp, letterSpacing = (-0.25).sp),
    /** Row titles: 27 px. */
    val rowTitle: TextStyle = TextStyle(fontFamily = Inter, fontWeight = FontWeight.Bold, fontSize = 13.5.sp, lineHeight = 17.sp),
    /** Card titles, list rows: 20 px. */
    val cardTitle: TextStyle = TextStyle(fontFamily = Inter, fontWeight = FontWeight.SemiBold, fontSize = 10.sp, lineHeight = 13.sp),
    /** Body / meta lines: 19 px. */
    val body: TextStyle = TextStyle(fontFamily = Inter, fontWeight = FontWeight.Normal, fontSize = 9.5.sp, lineHeight = 14.sp),
    /** Card second lines: 17 px. */
    val meta: TextStyle = TextStyle(fontFamily = Inter, fontWeight = FontWeight.Normal, fontSize = 8.5.sp, lineHeight = 11.sp),
    /** Buttons, chips, tabs: 18–20 px semibold. */
    val button: TextStyle = TextStyle(fontFamily = Inter, fontWeight = FontWeight.SemiBold, fontSize = 9.5.sp, lineHeight = 12.sp),
    /** Section labels: 15–16 px bold caps. */
    val label: TextStyle = TextStyle(fontFamily = Inter, fontWeight = FontWeight.Bold, fontSize = 7.5.sp, lineHeight = 10.sp, letterSpacing = 1.sp),
    /** Badges: 14 px bold. */
    val badge: TextStyle = TextStyle(fontFamily = Inter, fontWeight = FontWeight.Bold, fontSize = 7.sp, lineHeight = 9.sp, letterSpacing = 0.25.sp),
)

val LocalJType = staticCompositionLocalOf { JType() }

private val Scheme = darkColorScheme(
    primary = JColors.Accent, onPrimary = JColors.Text,
    background = JColors.Bg, onBackground = JColors.Text,
    surface = JColors.Strip, onSurface = JColors.Text,
    surfaceVariant = JColors.Chip, onSurfaceVariant = JColors.Muted,
    border = JColors.Border, inverseSurface = JColors.Focus, inverseOnSurface = JColors.OnFocus,
)

@Composable
fun JamarrTvTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Scheme) {
        CompositionLocalProvider(LocalJType provides JType(), content = content)
    }
}

object J {
    val type: JType @Composable get() = LocalJType.current
}
