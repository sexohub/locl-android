package com.example.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import com.example.core.EphemeralCacheManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.atomic.AtomicBoolean

data class VaultAppState(
    val isDarkTheme: Boolean = true,
    val autoWipeOnBackground: Boolean = false,
    val blockScreenshots: Boolean = false,
    val ephemeralCacheBytes: Long = 0L,
    val sessionPurgeSignal: Int = 0,
    val backgroundInterruptSignal: Int = 0
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val _appState = MutableStateFlow(VaultAppState())
    val appState: StateFlow<VaultAppState> = _appState.asStateFlow()

    private val systemPickerActive = AtomicBoolean(false)

    fun toggleTheme() {
        _appState.update { it.copy(isDarkTheme = !it.isDarkTheme) }
    }

    fun toggleAutoWipeOnBackground() {
        _appState.update { it.copy(autoWipeOnBackground = !it.autoWipeOnBackground) }
    }

    fun toggleBlockScreenshots() {
        _appState.update { it.copy(blockScreenshots = !it.blockScreenshots) }
    }

    fun refreshCacheStats() {
        val bytes = EphemeralCacheManager.currentEphemeralBytes(getApplication())
        _appState.update { it.copy(ephemeralCacheBytes = bytes) }
    }

    fun markSystemPickerOpened() {
        systemPickerActive.set(true)
    }

    fun markSystemPickerClosed() {
        systemPickerActive.set(false)
    }

    fun onAppEnteredBackground() {
        // Never run work when user isn't actively using the app (unless system file picker is open)
        if (systemPickerActive.get()) return

        _appState.update { it.copy(backgroundInterruptSignal = it.backgroundInterruptSignal + 1) }

        if (_appState.value.autoWipeOnBackground) {
            purgeAllEphemeralData()
        }
    }

    fun onAppResumed() {
        systemPickerActive.set(false)
        refreshCacheStats()
    }

    fun purgeAllEphemeralData(): Long {
        val freed = EphemeralCacheManager.wipeAll(getApplication())
        _appState.update {
            it.copy(
                ephemeralCacheBytes = 0L,
                sessionPurgeSignal = it.sessionPurgeSignal + 1
            )
        }
        return freed
    }

    override fun onCleared() {
        super.onCleared()
        EphemeralCacheManager.wipeAll(getApplication())
    }
}
