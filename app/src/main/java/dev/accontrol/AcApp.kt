package dev.accontrol

import android.app.Application
import dev.accontrol.data.AcRepository
import dev.accontrol.data.UiPrefs
import dev.accontrol.setup.SetupController
import dev.accontrol.wear.WatchBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class AcApp : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val repo by lazy { AcRepository(this, scope) }
    val setup by lazy { SetupController(this, repo, scope) }
    val uiPrefs by lazy { UiPrefs(this, scope) }

    override fun onCreate() {
        super.onCreate()
        // Keep a paired watch in step with changes made here.
        WatchBridge(this, repo, scope).start()
    }
}
