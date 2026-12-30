package dev.accontrol

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color as AColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import dev.accontrol.data.ControlPath
import dev.accontrol.data.suggestedSsid
import dev.accontrol.setup.SetupState
import dev.accontrol.ui.AcTheme
import dev.accontrol.ui.DetailScreen
import dev.accontrol.ui.HomeScreen
import dev.accontrol.ui.Pal
import dev.accontrol.ui.RemoveDialog
import dev.accontrol.ui.RenameDialog
import dev.accontrol.ui.SetupScreen
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AColor.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        val app = application as AcApp
        app.uiPrefs // start loading UI prefs early

        // Poll only while the app is on screen.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) { app.repo.runWhileVisible() }
        }

        setContent { AcTheme { Root(app) } }
    }
}

@Composable
private fun Root(app: AcApp) {
    val repo = app.repo
    val setup = app.setup
    val devices by repo.devices.collectAsStateWithLifecycle()
    val scanning by repo.scanning.collectAsStateWithLifecycle()
    val scannedOnce by repo.scannedOnce.collectAsStateWithLifecycle()
    val nearby by repo.nearby.collectAsStateWithLifecycle()
    val setupState by setup.state.collectAsStateWithLifecycle()
    val hotspots by setup.hotspots.collectAsStateWithLifecycle()
    val searching by setup.searching.collectAsStateWithLifecycle()
    val advancedOpen by app.uiPrefs.advancedOpen.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    // "home", "ac:<mac>", "setup"
    var screen by rememberSaveable { mutableStateOf("home") }
    var renaming by rememberSaveable { mutableStateOf<String?>(null) }
    var removing by rememberSaveable { mutableStateOf<String?>(null) }
    var permTick by remember { mutableIntStateOf(0) }
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(Unit) { repo.messages.collect { snackbar.showSnackbar(it) } }

    fun go(to: String) {
        if (screen == "setup" && setupState !is SetupState.Working) setup.reset()
        screen = to
    }
    BackHandler(enabled = screen != "home") { go("home") }

    var reorder by rememberSaveable { mutableStateOf(false) }

    // Footer: "Local control · <Wi-Fi name>".
    val ctx = LocalContext.current
    val wifiName by repo.net.wifiName.collectAsStateWithLifecycle()
    val onWifi by repo.net.onWifi.collectAsStateWithLifecycle()
    val hasLocation = remember(permTick) {
        ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    }
    // Permissions may have been changed in the phone's settings meanwhile.
    LifecycleResumeEffect(Unit) {
        permTick++
        repo.net.watchWifi() // the name can only be read while the app is on screen
        onPauseOrDispose { }
    }
    LaunchedEffect(screen) { repo.setupOpen = screen == "setup" }
    val path: ControlPath = if (onWifi) ControlPath.Local(
        wifiName, reachable = !scannedOnce || devices.isEmpty() || devices.any { it.online || it.connecting },
    ) else ControlPath.NoWifi
    val nameHidden = path is ControlPath.Local && path.network == null && !hasLocation
    val locationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        permTick++
        repo.net.watchWifi()
    }

    Box(Modifier.fillMaxSize().background(Pal.Bg).windowInsetsPadding(WindowInsets.safeDrawing)) {
        AnimatedContent(
            targetState = screen,
            transitionSpec = {
                val forward = initialState == "home"
                (slideInHorizontally { if (forward) it / 5 else -it / 5 } + fadeIn()) togetherWith
                    (slideOutHorizontally { if (forward) -it / 5 else it / 5 } + fadeOut())
            },
            label = "nav",
        ) { s ->
            when {
                s == "home" -> HomeScreen(
                    devices = devices,
                    scanning = scanning,
                    scannedOnce = scannedOnce,
                    nearby = nearby,
                    nameFor = repo::hotspotName,
                    footer = path.label,
                    // Android treats Wi-Fi names as location data, so it needs location access to show it.
                    footerHint = if (nameHidden) "Tap to show the network name" else null,
                    onFooterClick = if (nameHidden) {
                        {
                            locationLauncher.launch(
                                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
                            )
                        }
                    } else null,
                    reorder = reorder,
                    onReorderStart = { reorder = true },
                    onReorderDone = { macs -> repo.reorder(macs); reorder = false },
                    onRemove = { d -> removing = d.mac },
                    onRefresh = repo::refresh,
                    onAdd = { go("setup") },
                    onOpen = { go("ac:$it") },
                    onPower = { d -> repo.togglePower(d.mac) },
                )
                s.startsWith("ac:") -> {
                    val mac = s.removePrefix("ac:")
                    val d = devices.firstOrNull { it.mac == mac }
                    if (d == null) {
                        LaunchedEffect(Unit) { go("home") }
                    } else {
                        DetailScreen(
                            d = d,
                            onBack = { go("home") },
                            onRename = { renaming = mac },
                            onPower = { repo.togglePower(mac) },
                            onTemp = { repo.setTemp(mac, it) },
                            onStep = { repo.stepTemp(mac, it) },
                            onMode = { repo.setMode(mac, it) },
                            onFan = { repo.setFan(mac, it) },
                            advancedOpen = advancedOpen,
                            onToggleAdvanced = { app.uiPrefs.setAdvancedOpen(!advancedOpen) },
                            onSwing = { field, v -> repo.setSwing(mac, field, v) },
                            onToggle = { field -> repo.toggle(mac, field) },
                        )
                    }
                }
                s == "setup" -> {
                    SetupScreen(
                        hotspots = hotspots,
                        nameFor = repo::hotspotName,
                        searching = searching,
                        hasPermission = remember(permTick) { repo.hotspots.hasPermission() },
                        permissions = repo.hotspots.requiredPermissions(),
                        state = setupState,
                        initialSsid = remember { suggestedSsid(wifiName, repo.homeSsid, repo.lastWifiName) },
                        onPermissionResult = {
                            permTick++
                            repo.net.watchWifi()
                            scope.launch { repo.refreshNearby() }
                        },
                        onSearch = setup::refreshHotspots,
                        onConnect = setup::start,
                        onBack = { go("home") },
                        onOpenAc = { mac -> setup.reset(); screen = "ac:$mac" },
                        onReset = setup::reset,
                    )
                }
            }
        }

        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(16.dp)) { data ->
            Snackbar(data, shape = RoundedCornerShape(14.dp), containerColor = Pal.Card, contentColor = Pal.Text)
        }
    }

    removing?.let { mac ->
        val d = devices.firstOrNull { it.mac == mac }
        if (d == null) removing = null
        else RemoveDialog(d.name, onDismiss = { removing = null }, onRemove = { repo.remove(mac); removing = null })
    }

    renaming?.let { mac ->
        val d = devices.firstOrNull { it.mac == mac }
        if (d == null) renaming = null
        else RenameDialog(
            current = d.name,
            onDismiss = { renaming = null },
            onSave = { repo.rename(mac, it); renaming = null },
        )
    }
}
