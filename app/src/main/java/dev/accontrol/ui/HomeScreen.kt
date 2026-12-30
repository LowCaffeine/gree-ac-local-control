package dev.accontrol.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.toMutableStateList
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import dev.accontrol.data.AcUi
import dev.accontrol.data.Hotspot
import kotlin.math.abs

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    devices: List<AcUi>,
    scanning: Boolean,
    scannedOnce: Boolean,
    nearby: List<Hotspot>,
    nameFor: (Hotspot) -> String?,
    footer: String,
    footerHint: String?,
    onFooterClick: (() -> Unit)?,
    reorder: Boolean,
    onReorderStart: () -> Unit,
    onReorderDone: (List<String>) -> Unit,
    onRemove: (AcUi) -> Unit,
    onRefresh: () -> Unit,
    onAdd: () -> Unit,
    onOpen: (String) -> Unit,
    onPower: (AcUi) -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val spacingPx = with(LocalDensity.current) { 18.dp.toPx() }

    // Working order while rearranging; saved when ✓ (or back) is pressed.
    val order = rememberSaveable(saver = listSaver<SnapshotStateList<String>, String>({ it.toList() }, { it.toMutableStateList() })) {
        mutableStateListOf()
    }
    val listState = rememberLazyListState()
    val fits = !listState.canScrollForward && !listState.canScrollBackward
    var dragKey by remember { mutableStateOf<String?>(null) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    var fingerTravel by remember { mutableFloatStateOf(0f) } // since the card was picked up
    val bounds = remember { mutableStateMapOf<String, Rect>() }
    var container by remember { mutableStateOf<LayoutCoordinates?>(null) }

    val shown: List<AcUi> =
        if (reorder) order.mapNotNull { m -> devices.firstOrNull { it.mac == m } } + devices.filter { it.mac !in order }
        else devices

    fun finish() {
        dragKey = null
        dragOffset = 0f
        onReorderDone(shown.map { it.mac })
    }
    BackHandler(enabled = reorder) { finish() }
    LaunchedEffect(devices) {
        // Removed cards must not stay in the order, or their neighbours couldn't swap.
        if (reorder) order.retainAll(devices.map { it.mac }.toSet())
        if (reorder && devices.isEmpty()) finish()
    }

    val reorderNow by rememberUpdatedState(reorder)
    val startReorder by rememberUpdatedState(onReorderStart)
    val currentDevices by rememberUpdatedState(devices)

    val online = devices.count { it.online }
    val running = devices.count { it.running }
    val summary = when {
        reorder && fits -> "Hold and drag to rearrange · tap ✓ when done"
        reorder -> "Drag a card by its handle · tap ✓ when done"
        devices.isEmpty() && (scanning || !scannedOnce) -> "Searching your Wi‑Fi…"
        devices.isEmpty() -> "No ACs found yet"
        else -> "$online of ${devices.size} AC${if (devices.size == 1) "" else "s"} online · $running running"
    }

    /** Swaps the dragged card with a neighbour once it's more than halfway over it. */
    fun swapIfPassed(key: String) {
        val i = order.indexOf(key)
        if (i < 0 || dragOffset == 0f) return
        val to = if (dragOffset > 0) i + 1 else i - 1
        val h = bounds[order.getOrNull(to) ?: return]?.height ?: return
        if (abs(dragOffset) <= h / 2) return
        // Keep the list where it is, even when the first visible card is the one that moves.
        listState.requestScrollToItem(listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset)
        order.add(to, order.removeAt(i))
        dragOffset += if (to > i) -(h + spacingPx) else h + spacingPx
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }

    // Scroll along while a card is held near the top or bottom edge.
    val handlePx = with(LocalDensity.current) { 96.dp.toPx() } // side padding + card padding + handle
    val edgePx = with(LocalDensity.current) { 48.dp.toPx() }
    LaunchedEffect(dragKey) {
        val key = dragKey ?: return@LaunchedEffect
        while (true) {
            withFrameNanos { }
            val card = bounds[key] ?: continue
            val height = container?.size?.height ?: continue
            val speed = when {
                fingerTravel > 0 && card.bottom + dragOffset > height - edgePx -> edgePx / 5
                fingerTravel < 0 && card.top + dragOffset < edgePx -> -edgePx / 5
                else -> continue
            }
            val moved = listState.scrollBy(speed)
            if (moved != 0f) { dragOffset += moved; swapIfPassed(key) }
        }
    }

    PullToRefreshBox(isRefreshing = scanning, onRefresh = { if (!reorder) onRefresh() }, modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier
                .fillMaxSize()
                .onGloballyPositioned { container = it }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val key = bounds.entries.firstOrNull { it.value.contains(down.position) }?.key
                            ?: return@awaitEachGesture
                        // With more cards than fit, only the handle moves a card; elsewhere a swipe scrolls.
                        val scrolls = reorderNow && (listState.canScrollForward || listState.canScrollBackward) &&
                            down.position.x < size.width - handlePx
                        if (scrolls) {
                            val s = awaitTouchSlopOrCancellation(down.id) { c, _ -> c.consume() } ?: return@awaitEachGesture
                            drag(s.id) { c ->
                                listState.dispatchRawDelta(-c.positionChange().y)
                                c.consume()
                            }
                            return@awaitEachGesture
                        }
                        val start = if (reorderNow) {
                            awaitTouchSlopOrCancellation(down.id) { c, _ -> c.consume() }
                        } else {
                            awaitLongPressOrCancellation(down.id)
                        } ?: return@awaitEachGesture
                        if (!reorderNow) {
                            order.clear()
                            order.addAll(currentDevices.map { it.mac })
                            startReorder()
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        } else {
                            // ACs found since rearranging started can be moved too.
                            currentDevices.forEach { if (it.mac !in order) order.add(it.mac) }
                        }
                        dragKey = key
                        dragOffset = 0f
                        fingerTravel = 0f
                        drag(start.id) { c ->
                            dragOffset += c.positionChange().y
                            fingerTravel += c.positionChange().y
                            c.consume()
                            swapIfPassed(key)
                        }
                        dragKey = null
                        dragOffset = 0f
                    }
                },
            state = listState,
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 28.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
            userScrollEnabled = !reorder,
        ) {
            item(key = "header") {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (reorder) "Arrange" else "Home",
                            fontSize = 28.sp, fontWeight = FontWeight.Bold, color = Pal.Text, letterSpacing = (-0.5).sp,
                        )
                        Text(summary, fontSize = 14.sp, color = Pal.Muted, modifier = Modifier.padding(top = 4.dp))
                    }
                    if (!reorder) {
                        SquareIconButton(
                            AcIcons.Refresh, "Search for ACs", onRefresh,
                            iconModifier = if (scanning) Modifier.rotate(spinAngle()) else Modifier,
                        )
                        Spacer(Modifier.width(8.dp))
                    }
                    Crossfade(reorder, label = "plusTick") { r ->
                        if (r) SquareIconButton(AcIcons.Check, "Done rearranging", { finish() }, filled = true)
                        else SquareIconButton(AcIcons.Plus, "Add an AC", onAdd, filled = true)
                    }
                }
            }

            items(shown, key = { it.mac }) { d ->
                val dragging = dragKey == d.mac
                DisposableEffect(d.mac) { onDispose { bounds.remove(d.mac) } }
                AcCard(
                    d = d,
                    reorder = reorder,
                    onOpen = { onOpen(d.mac) },
                    onPower = { onPower(d) },
                    onRemove = { onRemove(d) },
                    modifier = Modifier
                        .animateItem(
                            fadeInSpec = null,
                            fadeOutSpec = null,
                            placementSpec = if (dragging) null else spring(stiffness = 600f, visibilityThreshold = IntOffset(1, 1)),
                        )
                        .onGloballyPositioned { c ->
                            container?.let { bounds[d.mac] = it.localBoundingBoxOf(c, clipBounds = false) }
                        }
                        .zIndex(if (dragging) 1f else 0f)
                        .graphicsLayer {
                            translationY = if (dragging) dragOffset else 0f
                            val s = if (dragging) 1.03f else 1f
                            scaleX = s
                            scaleY = s
                            shadowElevation = if (dragging) 18.dp.toPx() else 0f
                            shape = RoundedCornerShape(22.dp)
                        },
                )
            }

            if (devices.isEmpty() && scannedOnce && !scanning) {
                item(key = "empty") { EmptyCard(onRefresh) }
            }

            if (nearby.isNotEmpty() && !reorder) {
                item(key = "nearby") { NearbyCard(nearby, nameFor, onAdd) }
            }

            item(key = "footer") {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .then(if (onFooterClick != null) Modifier.clickable(role = Role.Button, onClick = onFooterClick) else Modifier)
                        .padding(vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(footer, fontSize = 12.sp, color = Pal.Muted, textAlign = TextAlign.Center)
                    if (footerHint != null) {
                        Text(footerHint, fontSize = 12.sp, color = Pal.Cool, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 2.dp))
                    }
                }
            }
        }
    }
}

/** Angle of the refresh icon; only composed (and so only animating) during a search. */
@Composable
private fun spinAngle(): Float {
    val angle by rememberInfiniteTransition(label = "spin").animateFloat(
        0f, 360f, infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Restart), label = "a"
    )
    return angle
}

@Composable
private fun AcCard(d: AcUi, reorder: Boolean, onOpen: () -> Unit, onPower: () -> Unit, onRemove: () -> Unit, modifier: Modifier) {
    val mode = AcMode.of(d.mod)
    val s = mode.style
    val running = d.running
    val shape = RoundedCornerShape(22.dp)
    val bg by animateColorAsState(if (running) s.card else Pal.Card, label = "cbg")
    val border by animateColorAsState(
        when { reorder -> Pal.BorderStrong; running -> s.cardBorder; else -> Pal.Border }, label = "cbd",
    )
    val muted = if (running) s.cardMuted else Pal.Muted

    Column(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(bg)
            .border(1.dp, border, shape)
            .clickable(enabled = !reorder, onClickLabel = "Open", onClick = onOpen)
            .semantics { if (reorder) contentDescription = "${d.name}, drag to move" }
            .padding(18.dp)
    ) {
        Row(verticalAlignment = Alignment.Top) {
            if (reorder) {
                Box(
                    Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onRemove)
                        .semantics { contentDescription = "Remove ${d.name}" },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(Modifier.size(28.dp).background(Pal.Danger, CircleShape), contentAlignment = Alignment.Center) {
                        Box(Modifier.size(12.dp, 2.5.dp).background(Color.White, RoundedCornerShape(2.dp)))
                    }
                }
                Spacer(Modifier.width(8.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(d.name, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Pal.Text, maxLines = 1)
                Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    when {
                        running -> {
                            Icon(mode.icon, null, Modifier.size(14.dp), tint = s.soft)
                            Spacer(Modifier.width(6.dp))
                            Text("${mode.running} · ${fanLabel(d.wdSpd)}", fontSize = 13.sp, color = s.soft)
                        }
                        d.connecting -> Text("Connecting…", fontSize = 13.sp, color = Pal.Muted)
                        d.key == null -> Text("Not paired · retrying", fontSize = 13.sp, color = Pal.Warn)
                        !d.online -> Text("Offline", fontSize = 13.sp, color = Pal.Muted)
                        else -> Text("Off · last set to ${mode.label}", fontSize = 13.sp, color = Pal.Muted)
                    }
                }
            }
            if (reorder) {
                Box(
                    Modifier.size(48.dp).clip(CircleShape).background(Pal.OffButton),
                    contentAlignment = Alignment.Center,
                ) { Icon(AcIcons.Grip, null, Modifier.size(22.dp), tint = Pal.Soft) }
            } else {
                PowerButton(
                    on = d.pow == 1 && d.online, style = s, size = 48.dp,
                    description = if (d.pow == 1) "Turn off ${d.name}" else "Turn on ${d.name}",
                    enabled = d.online, onClick = onPower,
                )
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(top = 18.dp).alpha(if (d.online || d.connecting) 1f else 0.5f),
            verticalAlignment = Alignment.Bottom,
        ) {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.Top) {
                Text(
                    if (d.hasStatus) "${d.setTem}" else "--",
                    style = numberStyle(56.sp, color = if (running) Pal.Text else Pal.Muted),
                )
                Text(
                    "°C", fontSize = 22.sp, color = muted,
                    modifier = Modifier.padding(start = 2.dp, top = 2.dp),
                )
            }
            // Room temperature only when the AC reports a real (non-zero) value.
            if (d.temSen != null) Column(horizontalAlignment = Alignment.End) {
                Text("Room", fontSize = 13.sp, color = muted)
                Text(
                    "${d.temSen}°",
                    fontSize = 20.sp, fontWeight = FontWeight.Medium,
                    color = if (running) Pal.Text else Pal.Soft,
                )
            }
        }
    }
}

@Composable
private fun NearbyCard(nearby: List<Hotspot>, nameFor: (Hotspot) -> String?, onAdd: () -> Unit) {
    val dashColor = Pal.Dashed
    val n = nearby.size
    val first = nearby.first()
    val firstName = nameFor(first)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .drawBehind {
                val w = 1.5.dp.toPx()
                drawRoundRect(
                    color = dashColor,
                    topLeft = Offset(w / 2, w / 2),
                    size = Size(size.width - w, size.height - w),
                    cornerRadius = CornerRadius(22.dp.toPx()),
                    style = Stroke(width = w, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx()))),
                )
            }
            .clickable(role = Role.Button, onClick = onAdd)
            .padding(18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(Pal.CoolChip),
            contentAlignment = Alignment.Center,
        ) { Icon(AcIcons.Wifi2, null, Modifier.size(20.dp), tint = Pal.Cool) }
        Spacer(Modifier.width(14.dp))
        Column {
            Text(
                when {
                    n == 1 && firstName != null -> "$firstName is nearby, not connected"
                    n == 1 -> "1 AC nearby, not connected"
                    else -> "$n ACs nearby, not connected"
                },
                fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Pal.Text,
            )
            Text(
                "${nearby.take(2).joinToString(", ") { h -> nameFor(h)?.let { "$it (${h.ssid})" } ?: h.ssid }} · Tap to add it to your Wi‑Fi",
                fontSize = 13.sp, color = Pal.Muted, modifier = Modifier.padding(top = 2.dp), maxLines = 2,
            )
        }
    }
}

@Composable
private fun EmptyCard(onRetry: () -> Unit) {
    val shape = RoundedCornerShape(22.dp)
    Column(
        Modifier.fillMaxWidth().clip(shape).background(Pal.Card).border(1.dp, Pal.Border, shape).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text("No ACs answered", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Pal.Text)
        Text(
            "Make sure your phone is on the same Wi‑Fi as the ACs, then search again. New ACs need to be added to the Wi‑Fi first (tap +).",
            fontSize = 13.sp, color = Pal.Muted, lineHeight = 19.sp,
        )
        Spacer(Modifier.height(6.dp))
        Box(
            Modifier.clip(RoundedCornerShape(14.dp)).background(Pal.Segment)
                .clickable(role = Role.Button, onClick = onRetry).padding(horizontal = 16.dp, vertical = 12.dp)
        ) { Text("Search again", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Pal.Text) }
    }
}
