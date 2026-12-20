package dev.accontrol.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** The design's stroke icons, drawn from the same SVG paths (no icon library needed). */
object AcIcons {
    private fun circle(cx: Float, cy: Float, r: Float) =
        "M${cx - r} ${cy}a$r $r 0 1 0 ${2 * r} 0a$r $r 0 1 0 ${-2 * r} 0"

    private fun icon(name: String, stroke: Float, vararg paths: String): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
            paths.forEach {
                addPath(
                    pathData = addPathNodes(it),
                    fill = null,
                    stroke = SolidColor(Color.White),
                    strokeLineWidth = stroke,
                    strokeLineCap = StrokeCap.Round,
                    strokeLineJoin = StrokeJoin.Round,
                )
            }
        }.build()

    val Refresh by lazy { icon("refresh", 2f, "M21 12a9 9 0 1 1-2.6-6.4", "M21 4v5h-5") }
    val Plus by lazy { icon("plus", 2.4f, "M12 5v14M5 12h14") }
    val Power by lazy { icon("power", 2.4f, "M12 3v8", "M6.4 6.6a8 8 0 1 0 11.2 0") }
    val Back by lazy { icon("back", 2.2f, "M15 5l-7 7 7 7") }
    val Check by lazy { icon("check", 2.4f, "M5 12.5l4.5 4.5L19 7.5") }
    val Sun by lazy {
        icon("sun", 2f, circle(12f, 12f, 4f),
            "M12 2v2M12 20v2M4.9 4.9l1.4 1.4M17.7 17.7l1.4 1.4M2 12h2M20 12h2M4.9 19.1l1.4-1.4M17.7 6.3l1.4-1.4")
    }
    val Snow by lazy { icon("snow", 2f, "M12 2v20M4 6l16 12M20 6L4 18") }
    val Drop by lazy { icon("drop", 2f, "M12 3s6 6.5 6 11a6 6 0 0 1-12 0c0-4.5 6-11 6-11z") }
    val Wind by lazy { icon("wind", 2f, "M3 8h11a3 3 0 1 0-3-3", "M3 16h15a3 3 0 1 1-3 3", "M3 12h7") }
    val Auto by lazy { icon("auto", 2f, "M4 17l5-10 3 6 2-3 4 7") }
    val Wifi3 by lazy {
        icon("wifi3", 2f, "M2 8.5a15 15 0 0 1 20 0", "M5 12.5a10 10 0 0 1 14 0", "M8.5 16a5 5 0 0 1 7 0", circle(12f, 19.5f, 0.5f))
    }
    val Wifi2 by lazy { icon("wifi2", 2f, "M5 12.5a10 10 0 0 1 14 0", "M8.5 16a5 5 0 0 1 7 0", circle(12f, 19.5f, 0.5f)) }
    // v2: Advanced settings
    val Sliders by lazy {
        icon("sliders", 2f, "M4 6h10M18 6h2M4 12h4M12 12h8M4 18h12",
            circle(16f, 6f, 2f), circle(10f, 12f, 2f), circle(18f, 18f, 2f))
    }
    val ChevronDown by lazy { icon("chevdown", 2.2f, "M6 9l6 6 6-6") }
    val ChevronUp by lazy { icon("chevup", 2.2f, "M6 15l6-6 6 6") }
    val Bolt by lazy { icon("bolt", 2f, "M13 2L4 14h7l-1 8 9-12h-7l1-8z") }
    val Speaker by lazy { icon("speaker", 2f, "M11 5L6 9H3v6h3l5 4V5z", "M16 9.5a4 4 0 0 1 0 5") }
    val Moon by lazy { icon("moon", 2f, "M20 14.5A8 8 0 1 1 9.5 4a6.5 6.5 0 0 0 10.5 10.5z") }
    val Bulb by lazy {
        icon("bulb", 2f, "M9 18h6M10 21h4",
            "M12 3a6 6 0 0 0-3.5 10.9c.6.5 1 1.2 1 2.1h5c0-.9.4-1.6 1-2.1A6 6 0 0 0 12 3z")
    }
    val Burst by lazy {
        icon("burst", 2f, "M12 3v4M12 17v4M3 12h4M17 12h4M6 6l2.5 2.5M15.5 15.5L18 18M18 6l-2.5 2.5M8.5 15.5L6 18")
    }
    val Breeze by lazy { icon("breeze", 2f, "M3 9h11a3 3 0 1 0-3-3", "M3 15h15a3 3 0 1 1-3 3") }
    val FanBlades by lazy {
        icon("fanblades", 2f, circle(12f, 12f, 2f),
            "M12 10c0-4 1-7 4-7s3 4-4 7zM14 12c4 0 7 1 7 4s-4 3-7-4zM12 14c0 4-1 7-4 7s-3-4 4-7zM10 12c-4 0-7-1-7-4s4-3 7 4z")
    }

    val Grip by lazy { icon("grip", 2.2f, "M5 9h14M5 15h14") }

    val Wifi1 by lazy { icon("wifi1", 2f, "M8.5 16a5 5 0 0 1 7 0", circle(12f, 19.5f, 0.5f)) }
}
