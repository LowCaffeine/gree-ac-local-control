package dev.accontrol.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.accontrol.data.AcUi
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

@Composable
fun DetailScreen(
    d: AcUi,
    onBack: () -> Unit,
    onRename: () -> Unit,
    onPower: () -> Unit,
    onTemp: (Int) -> Unit,
    onStep: (Int) -> Unit,
    onMode: (Int) -> Unit,
    onFan: (Int) -> Unit,
    advancedOpen: Boolean,
    onToggleAdvanced: () -> Unit,
    onSwing: (field: String, value: Int) -> Unit,
    onToggle: (field: String) -> Unit,
) {
    val mode = AcMode.of(d.mod)
    val s = mode.style
    val on = d.pow == 1
    val enabled = d.online
    val statusLine = buildString {
        d.temSen?.let { append("Room $it° · ") }
        append(
            when {
                d.online -> "Online"
                d.connecting -> "Connecting…"
                d.key == null -> "Not paired"
                else -> "Offline"
            }
        )
    }

    val scroll = rememberScrollState()
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(scroll)
            .padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // Top bar
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            SquareIconButton(AcIcons.Back, "Back", onBack)
            Column(
                Modifier
                    .weight(1f)
                    .padding(horizontal = 8.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(onClickLabel = "Rename", role = Role.Button, onClick = onRename)
                    .padding(vertical = 2.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(d.name, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = Pal.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(statusLine, fontSize = 12.sp, color = Pal.Muted, modifier = Modifier.padding(top = 2.dp))
            }
            PowerButton(
                on = on && enabled, style = s, size = 44.dp,
                description = if (on) "Turn off" else "Turn on",
                enabled = enabled, onClick = onPower,
            )
        }

        if (!enabled && !d.connecting) {
            Text(
                if (d.key == null) "This AC answered a search but hasn't paired yet. Retrying in the background."
                else "Can't reach this AC right now. Showing the last known settings.",
                fontSize = 13.sp, color = Pal.Warn, textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        Column(Modifier.alpha(if (enabled) 1f else 0.5f), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            TempDial(
                temp = d.setTem,
                style = s,
                active = on,
                label = if (on) mode.verb else "OFF · SET TO",
                room = d.temSen,
                enabled = enabled,
                pageScrolls = { scroll.canScrollForward || scroll.canScrollBackward },
                onSet = onTemp,
                modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 6.dp),
            )

            Row(
                Modifier.fillMaxWidth().offset(y = (-8).dp),
                horizontalArrangement = Arrangement.spacedBy(28.dp, Alignment.CenterHorizontally),
            ) {
                StepButton("−", "Lower temperature", enabled && d.setTem > 16) { onStep(-1) }
                StepButton("+", "Raise temperature", enabled && d.setTem < 30) { onStep(+1) }
            }

            Column {
                SectionLabel("MODE")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AcMode.entries.forEach { m ->
                        ModeTile(m, selected = m == mode, enabled = enabled, modifier = Modifier.weight(1f)) { onMode(m.code) }
                    }
                }
            }

            Column {
                SectionLabel("FAN SPEED")
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(Pal.Card)
                        .border(1.dp, Pal.Border, RoundedCornerShape(16.dp))
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    (0..5).forEach { sp ->
                        val sel = d.wdSpd == sp
                        val bg by animateColorAsState(if (sel) Pal.Segment else Color.Transparent, label = "fan")
                        Box(
                            Modifier
                                .weight(1f)
                                .height(44.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(bg)
                                .clickable(enabled = enabled, role = Role.RadioButton) { onFan(sp) }
                                .semantics { contentDescription = if (sp == 0) "Fan auto" else "Fan speed $sp" },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                if (sp == 0) "Auto" else "$sp",
                                fontSize = 13.sp,
                                fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (sel) Pal.Text else Pal.Muted,
                            )
                        }
                    }
                }
            }
        }

        AdvancedSection(
            d = d,
            open = advancedOpen,
            enabled = enabled,
            onToggleOpen = onToggleAdvanced,
            onSwing = onSwing,
            onToggle = onToggle,
        )
    }
}

@Composable
private fun StepButton(label: String, description: String, enabled: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(22.dp)
    Box(
        Modifier
            .size(64.dp)
            .clip(shape)
            .background(Pal.Card)
            .border(1.dp, Pal.BorderStrong, shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = numberStyle(30.sp, color = if (enabled) Pal.Text else Pal.Muted))
    }
}

@Composable
private fun ModeTile(m: AcMode, selected: Boolean, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val s = m.style
    val shape = RoundedCornerShape(16.dp)
    val bg by animateColorAsState(if (selected) s.tile else Pal.Card, label = "tbg")
    val fg by animateColorAsState(if (selected) s.soft else Pal.Muted, label = "tfg")
    Column(
        modifier
            .height(64.dp)
            .clip(shape)
            .background(bg)
            .border(if (selected) 1.5.dp else 1.dp, if (selected) s.color else Pal.Border, shape)
            .clickable(enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .semantics { stateDescription = if (selected) "Selected" else "" },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(m.icon, null, Modifier.size(20.dp), tint = fg)
        Spacer(Modifier.height(4.dp))
        Text(m.label, fontSize = 12.sp, color = fg, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
    }
}

/**
 * 270° arc dial; drag along the ring (or tap it) to set the temperature. When the page can
 * scroll, an up/down swipe that starts on the ring but away from the thumb scrolls the page.
 */
@Composable
private fun TempDial(
    temp: Int,
    style: ModeStyle,
    active: Boolean,
    label: String,
    room: Int?,
    enabled: Boolean,
    pageScrolls: () -> Boolean,
    onSet: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptic = LocalHapticFeedback.current
    val currentTemp by rememberUpdatedState(temp)
    val currentOnSet by rememberUpdatedState(onSet)
    val currentPageScrolls by rememberUpdatedState(pageScrolls)
    val frac by animateFloatAsState((temp - 16) / 14f, label = "frac")
    val arcColor by animateColorAsState(if (active) style.color else Color(0xFF3A424E), label = "arc")

    Box(
        modifier
            .size(290.dp)
            .semantics { contentDescription = "Set temperature $temp degrees" }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                val outer = 124.dp.toPx() * size.width / 290.dp.toPx()
                fun near(p: Offset): Boolean {
                    val dist = hypot(p.x - size.width / 2f, p.y - size.height / 2f)
                    return dist > outer - 44.dp.toPx() && dist < outer + 30.dp.toPx()
                }
                fun onThumb(p: Offset): Boolean {
                    val a = Math.toRadians(135 + 270 * (currentTemp - 16) / 14.0)
                    return hypot(p.x - size.width / 2f - outer * cos(a).toFloat(), p.y - size.height / 2f - outer * sin(a).toFloat()) < 36.dp.toPx()
                }
                /** Sets the temperature for a touch at [p] and returns it. */
                fun apply(p: Offset, last: Int?): Int {
                    val t = dialTemp(p.x - size.width / 2f, p.y - size.height / 2f, last)
                    if (t != (last ?: currentTemp)) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        currentOnSet(t)
                    }
                    return t
                }
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (!near(down.position)) return@awaitEachGesture
                    val grabbed = onThumb(down.position) || !currentPageScrolls()
                    var moved = false
                    val start = awaitTouchSlopOrCancellation(down.id) { change, over ->
                        moved = true
                        if (grabbed || abs(over.x) > abs(over.y)) change.consume() // else the page scrolls
                    }
                    if (start == null) {
                        val up = currentEvent.changes.firstOrNull { it.id == down.id }
                        if (!moved && up?.changedToUp() == true) { up.consume(); apply(up.position, null) }
                        return@awaitEachGesture
                    }
                    var last = apply(start.position, currentTemp)
                    drag(start.id) { change ->
                        change.consume()
                        last = apply(change.position, last)
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val scale = size.width / 290.dp.toPx()
            val r = 124.dp.toPx() * scale
            val stroke = 16.dp.toPx() * scale
            val tl = Offset(center.x - r, center.y - r)
            val sz = Size(r * 2, r * 2)
            drawArc(Pal.Track, 135f, 270f, false, tl, sz, style = Stroke(stroke, cap = StrokeCap.Round))
            val sweep = (270f * frac).coerceAtLeast(0.5f)
            drawArc(arcColor, 135f, sweep, false, tl, sz, style = Stroke(stroke, cap = StrokeCap.Round))
            // thumb
            val a = Math.toRadians((135f + 270f * frac).toDouble())
            val tc = Offset(center.x + r * cos(a).toFloat(), center.y + r * sin(a).toFloat())
            drawCircle(Pal.Text, 10.dp.toPx() * scale, tc)
            drawCircle(arcColor, 5.dp.toPx() * scale, tc)
            drawCircle(Pal.DialInner, 96.dp.toPx() * scale, center)
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                label, fontSize = 13.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.5.sp,
                color = if (active) style.soft else Pal.Muted,
            )
            Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.Top) {
                Text("$temp", style = numberStyle(76.sp))
                Text("°", fontSize = 28.sp, color = Pal.Muted)
            }
            Text(
                room?.let { "Room is $it°" } ?: " ",
                fontSize = 13.sp, color = Pal.Muted, modifier = Modifier.padding(top = 6.dp),
            )
        }
    }
}
