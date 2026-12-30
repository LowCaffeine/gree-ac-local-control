package dev.accontrol.ui

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.accontrol.data.Hotspot
import dev.accontrol.setup.SetupState

@Composable
fun SetupScreen(
    hotspots: List<Hotspot>,
    nameFor: (Hotspot) -> String?,
    searching: Boolean,
    hasPermission: Boolean,
    permissions: Array<String>,
    state: SetupState,
    initialSsid: String,
    onPermissionResult: () -> Unit,
    onSearch: () -> Unit,
    onConnect: (hotspot: String, ssid: String, password: String) -> Unit,
    onBack: () -> Unit,
    onOpenAc: (String) -> Unit,
    onReset: () -> Unit,
) {
    var picked by rememberSaveable { mutableStateOf<String?>(null) }
    var manual by rememberSaveable { mutableStateOf("") }
    var ssid by rememberSaveable { mutableStateOf(initialSsid) }
    var password by rememberSaveable { mutableStateOf("") }
    var showPw by rememberSaveable { mutableStateOf(false) }

    /** The picked AC dropped out of the list; never swap in another one, it could be a neighbour's. */
    var lostPick by rememberSaveable { mutableStateOf<String?>(null) }
    /** Android won't show the permission question any more; only its settings can change it. */
    var blocked by rememberSaveable { mutableStateOf(false) }
    val activity = LocalContext.current as? Activity

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        blocked = result[Manifest.permission.ACCESS_FINE_LOCATION] == false &&
            activity?.shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION) == false
        onPermissionResult()
    }
    LaunchedEffect(hasPermission) { if (hasPermission) onSearch() }
    LaunchedEffect(hotspots) {
        val current = picked
        if (current == null) {
            if (lostPick == null) picked = hotspots.firstOrNull()?.ssid
        } else if (hotspots.none { it.ssid == current }) {
            lostPick = current
            picked = null
        }
    }

    val busy = state is SetupState.Working
    val target = picked?.takeIf { manual.isBlank() } ?: manual.trim().ifEmpty { null }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SquareIconButton(AcIcons.Back, "Back", onBack)
            Spacer(Modifier.width(12.dp))
            Text("Add an AC", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Pal.Text)
        }

        when (state) {
            is SetupState.Done -> {
                ResultPanel(
                    good = true,
                    title = "${state.name} is on your Wi‑Fi",
                    body = "It now appears on the Home screen. Tap its name there to rename it.",
                )
                PrimaryButton("Open ${state.name}", true, { onOpenAc(state.mac) })
                return@Column
            }
            else -> Unit
        }

        Step(1, "Put the AC in pairing mode") {
            Text(
                buildAnnotatedString {
                    append("With the AC off, hold ")
                    withStyle(SpanStyle(color = Pal.Soft, fontWeight = FontWeight.Bold)) { append("MODE + WiFi") }
                    append(" on the remote until it beeps.")
                },
                fontSize = 13.sp, color = Pal.Muted, lineHeight = 19.sp,
            )
        }

        Step(2, "Pick the AC") {
            Text("Strongest signal is usually the one you're next to.", fontSize = 13.sp, color = Pal.Muted)
            Spacer(Modifier.height(12.dp))
            if (!hasPermission) {
                InfoBox("To list nearby AC hotspots, Android needs location access set to Precise.")
                Spacer(Modifier.height(8.dp))
                if (blocked) SmallButton("Open app settings") {
                    activity?.let {
                        it.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", it.packageName, null)))
                    }
                } else SmallButton("Allow Wi‑Fi scan") { launcher.launch(permissions) }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (lostPick != null && picked == null) InfoBox("$lostPick is no longer in the list. Pick the AC again.")
                    hotspots.forEach { h ->
                        HotspotRow(h, nameFor(h), selected = manual.isBlank() && picked == h.ssid) { picked = h.ssid; manual = ""; lostPick = null }
                    }
                    if (hotspots.isEmpty() && !searching) {
                        InfoBox("No AC hotspots found. Check the AC beeped, and that Location is on, then search again.")
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SmallButton(if (searching) "Searching…" else "Search again", enabled = !searching, onClick = onSearch)
                        if (searching) {
                            Spacer(Modifier.width(10.dp))
                            CircularProgressIndicator(Modifier.size(18.dp), color = Pal.Cool, strokeWidth = 2.dp)
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Text("Or type the hotspot name", fontSize = 12.sp, color = Pal.Muted, modifier = Modifier.padding(bottom = 6.dp))
            TextField(
                value = manual, onValueChange = { manual = it }, singleLine = true,
                placeholder = { Text("e.g. a1b2c3d4") },
                colors = darkFieldColors(), modifier = Modifier.fillMaxWidth().fieldFrame(),
            )
        }

        Step(3, "Your home Wi‑Fi") {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Column {
                    Text("Network (2.4 GHz)", fontSize = 12.sp, color = Pal.Muted, modifier = Modifier.padding(bottom = 6.dp))
                    TextField(
                        value = ssid, onValueChange = { ssid = it }, singleLine = true,
                        colors = darkFieldColors(), modifier = Modifier.fillMaxWidth().fieldFrame(),
                    )
                    if (ssid.contains("5g", ignoreCase = true)) {
                        Text(
                            "ACs only join 2.4 GHz networks. Use the 2.4 GHz name if this is the 5 GHz one.",
                            fontSize = 12.sp, color = Pal.Warn, modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                }
                Column {
                    Text("Password", fontSize = 12.sp, color = Pal.Muted, modifier = Modifier.padding(bottom = 6.dp))
                    TextField(
                        value = password, onValueChange = { password = it }, singleLine = true,
                        visualTransformation = if (showPw) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                        trailingIcon = {
                            Text(
                                if (showPw) "Hide" else "Show", fontSize = 13.sp, color = Pal.Cool,
                                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { showPw = !showPw }.padding(10.dp),
                            )
                        },
                        colors = darkFieldColors(), modifier = Modifier.fillMaxWidth().fieldFrame(),
                    )
                }
            }
        }

        when (state) {
            is SetupState.Working -> ProgressPanel(state)
            is SetupState.Failed -> ResultPanel(good = false, title = "Didn't work", body = state.message)
            else -> Unit
        }

        Spacer(Modifier.height(4.dp))
        PrimaryButton(
            text = when (state) {
                is SetupState.Working -> "Connecting…"
                is SetupState.Failed -> "Try again"
                else -> "Connect AC"
            },
            enabled = !busy && target != null && ssid.isNotBlank(),
            onClick = {
                if (state is SetupState.Failed) onReset()
                onConnect(target!!, ssid.trim(), password)
            },
        )
        Text(
            "Takes about 30 seconds. Your phone briefly joins the AC's own Wi‑Fi.",
            fontSize = 12.sp, color = Pal.Muted, textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(top = 0.dp),
        )
    }
}

@Composable
private fun Step(n: Int, title: String, content: @Composable () -> Unit) {
    Row(verticalAlignment = Alignment.Top) {
        Box(
            Modifier.size(28.dp).clip(CircleShape).background(Pal.CoolChip),
            contentAlignment = Alignment.Center,
        ) { Text("$n", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Pal.Cool) }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Pal.Text, modifier = Modifier.padding(top = 4.dp, bottom = 3.dp))
            content()
        }
    }
}

@Composable
private fun HotspotRow(h: Hotspot, name: String?, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    val (signal, icon) = when (h.strength) {
        Hotspot.Strength.Strong -> "Strong signal · nearby" to AcIcons.Wifi3
        Hotspot.Strength.Good -> "Good signal" to AcIcons.Wifi2
        // A weak hotspot you've named is yours, not a neighbour's.
        Hotspot.Strength.Weak -> (if (name != null) "Weak signal" else "Weak signal · may be a neighbour's") to AcIcons.Wifi1
    }
    val line = if (name != null) "${h.ssid} · $signal" else signal
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (selected) Color(0xFF10202F) else Pal.Card)
            .border(if (selected) 1.5.dp else 1.dp, if (selected) Pal.Cool else Pal.Border, shape)
            .clickable(role = Role.RadioButton, onClick = onClick)
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(name ?: h.ssid, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Pal.Text)
            Text(line, fontSize = 12.sp, color = if (selected) Pal.CoolSoft else Pal.Muted, modifier = Modifier.padding(top = 2.dp))
        }
        Icon(icon, null, Modifier.size(22.dp), tint = if (selected) Pal.Cool else Color(0xFF5B6573))
    }
}

@Composable
private fun SmallButton(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(14.dp)).background(Pal.Segment)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) { Text(text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = if (enabled) Pal.Text else Pal.Muted) }
}

@Composable
private fun InfoBox(text: String) {
    Text(
        text, fontSize = 13.sp, color = Pal.Muted, lineHeight = 19.sp,
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Pal.Card)
            .border(1.dp, Pal.Border, RoundedCornerShape(14.dp)).padding(12.dp),
    )
}

@Composable
private fun ProgressPanel(state: SetupState.Working) {
    val shape = RoundedCornerShape(16.dp)
    Row(
        Modifier.fillMaxWidth().clip(shape).background(Color(0xFF10202F)).border(1.dp, Color(0xFF1B3550), shape).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator(Modifier.size(22.dp), color = Pal.Cool, strokeWidth = 2.5.dp)
        Spacer(Modifier.width(12.dp))
        Column {
            Text("Step ${state.step} of 3", fontSize = 12.sp, color = Pal.CoolSoft, fontWeight = FontWeight.SemiBold)
            Text(state.text, fontSize = 13.sp, color = Pal.Text, lineHeight = 19.sp)
        }
    }
}

@Composable
private fun ResultPanel(good: Boolean, title: String, body: String) {
    val shape = RoundedCornerShape(16.dp)
    val accent = if (good) Color(0xFF3DD6C3) else Pal.Warn
    Row(
        Modifier.fillMaxWidth().clip(shape).background(Pal.Card).border(1.dp, accent.copy(alpha = 0.5f), shape).padding(14.dp),
        verticalAlignment = Alignment.Top,
    ) {
        if (good) {
            Icon(AcIcons.Check, null, Modifier.size(22.dp), tint = accent)
            Spacer(Modifier.width(12.dp))
        }
        Column {
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Pal.Text)
            Text(body, fontSize = 13.sp, color = Pal.Muted, lineHeight = 19.sp, modifier = Modifier.padding(top = 2.dp))
        }
    }
}
