package dev.accontrol.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp

/** Palette from the design canvas. */
object Pal {
    val Bg = Color(0xFF0E1116)
    val Card = Color(0xFF161A21)
    val Border = Color(0xFF232A34)
    val BorderStrong = Color(0xFF262D38)
    val Dashed = Color(0xFF2E3643)
    val Text = Color(0xFFE8ECF1)
    val Muted = Color(0xFF8A94A3)
    val Soft = Color(0xFFC9D1DB)
    val Track = Color(0xFF1E242D)
    val DialInner = Color(0xFF151920)
    val OffButton = Color(0xFF222833)
    val Segment = Color(0xFF2A313C)
    val Cool = Color(0xFF4FB3FF)
    val CoolSoft = Color(0xFF8CCBFF)
    val CoolChip = Color(0xFF13263A)
    val OnCool = Color(0xFF06121D)
    val Heat = Color(0xFFFF8A3D)
    val Warn = Color(0xFFFFB07A)
    val Danger = Color(0xFFE5484D)
}

/** Colours for one AC mode (Heat and Cool are the design's; the rest follow the same recipe). */
data class ModeStyle(
    val color: Color,
    val soft: Color,
    val on: Color,
    val card: Color,
    val cardBorder: Color,
    val cardMuted: Color,
    val tile: Color,
)

enum class AcMode(val code: Int, val label: String, val verb: String, val style: ModeStyle) {
    Auto(0, "Auto", "AUTO AT", ModeStyle(
        Color(0xFFB79CFF), Color(0xFFD3C4FF), Color(0xFF140A2E),
        Color(0xFF19162A), Color(0xFF33295A), Color(0xFFABA3C6), Color(0xFF211B3A))),
    Cool(1, "Cool", "COOLING TO", ModeStyle(
        Pal.Cool, Pal.CoolSoft, Pal.OnCool,
        Color(0xFF111A24), Color(0xFF1B3550), Color(0xFF93A9BC), Color(0xFF10202F))),
    Dry(2, "Dry", "DRYING AT", ModeStyle(
        Color(0xFF3DD6C3), Color(0xFF8BE8DC), Color(0xFF04201C),
        Color(0xFF0F1D1D), Color(0xFF1A3A37), Color(0xFF93B5B0), Color(0xFF0F2522))),
    Fan(3, "Fan", "FAN ONLY", ModeStyle(
        Color(0xFF9FB0C3), Color(0xFFC3CFDC), Color(0xFF0B1016),
        Color(0xFF151A21), Color(0xFF2A3340), Color(0xFF98A3B0), Color(0xFF1A212B))),
    Heat(4, "Heat", "HEATING TO", ModeStyle(
        Pal.Heat, Color(0xFFFFB07A), Color(0xFF1D0E04),
        Color(0xFF1F1712), Color(0xFF3A2617), Color(0xFFB8A193), Color(0xFF2A1A0F)));

    val icon: ImageVector
        get() = when (this) {
            Auto -> AcIcons.Auto
            Cool -> AcIcons.Snow
            Dry -> AcIcons.Drop
            Fan -> AcIcons.Wind
            Heat -> AcIcons.Sun
        }

    /** "Heating", "Cooling"… for the Home card. */
    val running: String
        get() = when (this) {
            Auto -> "Auto"
            Cool -> "Cooling"
            Dry -> "Drying"
            Fan -> "Fan only"
            Heat -> "Heating"
        }

    companion object {
        fun of(code: Int) = entries.firstOrNull { it.code == code } ?: Cool
    }
}

fun fanLabel(speed: Int) = if (speed == 0) "Fan auto" else "Fan $speed"

/** Tight text style for big numbers (no extra font padding). */
fun numberStyle(size: TextUnit, weight: FontWeight = FontWeight.Light, color: Color = Pal.Text) = TextStyle(
    fontSize = size,
    lineHeight = size,
    fontWeight = weight,
    color = color,
    letterSpacing = (-0.03f * size.value).sp,
    platformStyle = PlatformTextStyle(includeFontPadding = false),
    lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.Both),
)

@Composable
fun AcTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Pal.Cool,
            onPrimary = Pal.OnCool,
            background = Pal.Bg,
            onBackground = Pal.Text,
            surface = Pal.Card,
            onSurface = Pal.Text,
            surfaceVariant = Pal.Card,
            onSurfaceVariant = Pal.Muted,
            outline = Pal.BorderStrong,
            surfaceContainerHigh = Pal.Card,
            surfaceContainerHighest = Pal.Card,
            error = Color(0xFFFF6B6B),
        ),
        content = content,
    )
}
