package dev.accontrol.ui

import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.accontrol.data.AcUi

private data class Extra(val field: String, val title: String, val icon: () -> ImageVector)

private val EXTRAS = listOf(
    Extra("Tur", "Turbo") { AcIcons.Bolt },
    Extra("Quiet", "Quiet") { AcIcons.Speaker },
    Extra("SwhSlp", "Sleep") { AcIcons.Moon },
    Extra("Lig", "Display light") { AcIcons.Bulb },
    Extra("Health", "Ioniser") { AcIcons.Burst },
    Extra("Air", "Fresh air") { AcIcons.Breeze },
)

/** Accent for "on" tiles: the current mode's own colour (palette A, as in v1). */
private fun accentFor(mode: AcMode) = mode.style

@Composable
private fun animationsOff(): Boolean {
    val ctx = LocalContext.current
    return remember {
        runCatching {
            Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        }.getOrDefault(false)
    }
}

@Composable
fun AdvancedSection(
    d: AcUi,
    open: Boolean,
    enabled: Boolean,
    onToggleOpen: () -> Unit,
    onSwing: (field: String, value: Int) -> Unit,
    onToggle: (field: String, on: Boolean) -> Unit,
) {
    val noAnim = animationsOff()
    Column {
        AdvancedHeader(open, onToggleOpen)
        AnimatedVisibility(
            visible = open,
            enter = if (noAnim) EnterTransition.None else expandVertically(tween(250)) + fadeIn(tween(250)),
            exit = if (noAnim) ExitTransition.None else shrinkVertically(tween(250)) + fadeOut(tween(250)),
        ) {
            AdvancedContent(d, enabled, onSwing, onToggle)
        }
    }
}

@Composable
private fun AdvancedHeader(open: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    val bg by animateColorAsState(if (open) Color(0xFF10202F) else Pal.Card, label = "advbg")
    val border by animateColorAsState(if (open) Pal.Cool else Pal.Border, label = "advbd")
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clip(shape)
            .background(bg)
            .border(if (open) 1.5.dp else 1.dp, border, shape)
            .clickable(role = Role.Button, onClickLabel = if (open) "Hide advanced settings" else "Show advanced settings", onClick = onClick)
            .semantics { stateDescription = if (open) "Expanded" else "Collapsed" }
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(AcIcons.Sliders, null, Modifier.size(22.dp), tint = Pal.Cool)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text("Advanced settings", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Pal.Text)
            Text(
                if (open) "Tap to hide" else "Swing, Turbo, Quiet, Sleep, light and more",
                fontSize = 12.sp, color = Pal.Muted,
            )
        }
        Icon(if (open) AcIcons.ChevronUp else AcIcons.ChevronDown, null, Modifier.size(20.dp), tint = Pal.Muted)
    }
}

@Composable
private fun AdvancedContent(
    d: AcUi,
    enabled: Boolean,
    onSwing: (String, Int) -> Unit,
    onToggle: (String, Boolean) -> Unit,
) {
    val mode = AcMode.of(d.mod)
    val accent = accentFor(mode)
    val haptic = LocalHapticFeedback.current
    val extras = EXTRAS.filter { d.supports(it.field) }
    val hasSwing = d.supports("SwUpDn") || d.supports("SwingLfRig")
    val hasXFan = d.supports("Blo")

    Column(Modifier.padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (!hasSwing && extras.isEmpty() && !hasXFan) {
            Text(
                if (d.supported.isEmpty()) "Waiting for the AC's status to see which options it supports…"
                else "This AC doesn't report any advanced options.",
                fontSize = 13.sp, color = Pal.Muted,
            )
            return@Column
        }

        if (hasSwing) Column {
            SectionLabel("SWING")
            if (d.supports("SwUpDn")) {
                SwingPicker("Up / down", d.value("SwUpDn"), enabled) { onSwing("SwUpDn", it) }
            }
            if (d.supports("SwUpDn") && d.supports("SwingLfRig")) Spacer(Modifier.height(10.dp))
            if (d.supports("SwingLfRig")) {
                SwingPicker("Left / right", d.value("SwingLfRig"), enabled) { onSwing("SwingLfRig", it) }
            }
        }

        if (extras.isNotEmpty() || hasXFan) Column {
            SectionLabel("EXTRAS")
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                extras.chunked(2).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { e ->
                            val on = d.value(e.field) > 0
                            ToggleTile(
                                title = e.title, icon = e.icon(), on = on, accent = accent, enabled = enabled,
                                modifier = Modifier.weight(1f).height(64.dp),
                            ) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onToggle(e.field, !on)
                            }
                        }
                        if (row.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
                if (hasXFan) {
                    val available = mode == AcMode.Cool || mode == AcMode.Dry
                    val on = d.value("Blo") > 0
                    ToggleTile(
                        title = "X‑Fan (coil drying)", icon = AcIcons.FanBlades, on = on && available, accent = accent,
                        enabled = enabled && available,
                        unavailableText = if (available) null else "Available in Cool and Dry",
                        modifier = Modifier.fillMaxWidth().height(60.dp),
                    ) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onToggle("Blo", !on)
                    }
                }
            }
        }
    }
}

/** Off · Swing · 1–5 (fixed positions are values 2–6). */
@Composable
private fun SwingPicker(label: String, value: Int, enabled: Boolean, onPick: (Int) -> Unit) {
    // Values 7–11 are partial-swing ranges on some units; show them as "Swing".
    val shown = when (value) { in 0..6 -> value; else -> 1 }
    Text(label, fontSize = 13.sp, color = Pal.Soft, modifier = Modifier.padding(top = 2.dp, bottom = 6.dp))
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Pal.Card)
            .border(1.dp, Pal.Border, RoundedCornerShape(16.dp))
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        val items = listOf("Off" to 0, "Swing" to 1, "1" to 2, "2" to 3, "3" to 4, "4" to 5, "5" to 6)
        items.forEach { (text, v) ->
            val sel = shown == v
            val bg by animateColorAsState(if (sel) Pal.Segment else Color.Transparent, label = "sw$v")
            val w = when (v) { 0 -> 1.1f; 1 -> 1.4f; else -> 1f }
            Box(
                Modifier
                    .weight(w)
                    .height(44.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(bg)
                    .selectable(selected = sel, enabled = enabled, role = Role.RadioButton) { onPick(v) }
                    .semantics {
                        contentDescription = "$label " + when (v) { 0 -> "off"; 1 -> "swing"; else -> "position ${v - 1}" }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text, fontSize = 13.sp, maxLines = 1,
                    fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (sel) Pal.Text else Pal.Muted,
                )
            }
        }
    }
}

@Composable
private fun ToggleTile(
    title: String,
    icon: ImageVector,
    on: Boolean,
    accent: ModeStyle,
    enabled: Boolean,
    modifier: Modifier,
    unavailableText: String? = null,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(16.dp)
    val unavailable = unavailableText != null
    val bg by animateColorAsState(
        when { unavailable -> Color.Transparent; on -> accent.tile; else -> Pal.Card }, label = "tbg",
    )
    val borderColor by animateColorAsState(if (on) accent.color else Pal.Border, label = "tbd")
    val dash = Pal.Dashed
    Row(
        modifier
            .clip(shape)
            .background(bg)
            .then(
                if (unavailable) Modifier.drawBehind {
                    val w = 1.dp.toPx()
                    drawRoundRect(
                        color = dash,
                        topLeft = Offset(w / 2, w / 2),
                        size = Size(size.width - w, size.height - w),
                        cornerRadius = CornerRadius(16.dp.toPx()),
                        style = Stroke(w, pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx()))),
                    )
                } else Modifier.border(if (on) 1.5.dp else 1.dp, borderColor, shape)
            )
            .toggleable(value = on, enabled = enabled, role = Role.Switch, onValueChange = { onClick() })
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            icon, null, Modifier.size(22.dp),
            tint = when { unavailable -> Pal.Muted; on -> accent.soft; else -> Pal.Soft },
        )
        Spacer(Modifier.width(12.dp))
        Column {
            Text(
                title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                color = if (unavailable) Pal.Soft else Pal.Text,
            )
            Text(
                unavailableText ?: if (on) "On" else "Off",
                fontSize = 12.sp,
                color = if (on && !unavailable) accent.soft else Pal.Muted,
            )
        }
    }
}
