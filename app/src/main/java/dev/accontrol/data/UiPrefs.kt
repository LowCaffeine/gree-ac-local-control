package dev.accontrol.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

private val Context.uiStore by preferencesDataStore(name = "ui")

/** Small UI preferences kept in DataStore (app-wide, not per AC). */
class UiPrefs(context: Context, private val scope: CoroutineScope) {
    private val store = context.applicationContext.uiStore
    private val ADVANCED_OPEN = booleanPreferencesKey("advanced_open")

    /** Loaded at app start, so it's ready before the AC screen opens. */
    val advancedOpen: StateFlow<Boolean> = store.data
        .map { it[ADVANCED_OPEN] ?: false }
        .stateIn(scope, SharingStarted.Eagerly, false)

    fun setAdvancedOpen(open: Boolean) {
        scope.launch { store.edit { it[ADVANCED_OPEN] = open } }
    }
}
