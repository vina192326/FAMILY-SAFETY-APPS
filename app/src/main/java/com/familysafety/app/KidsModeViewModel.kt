package com.familysafety.app

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal data class KidsEngineStatus(
    val state: String = "IDLE",
    val lastSyncAt: String? = null,
    val offlineQueuePending: Boolean = false,
    val message: String = "Background updates follow Android scheduling and granted permissions."
)

internal class KidsModeViewModel(app: Application) : AndroidViewModel(app) {
    private val _engineStatus = MutableStateFlow(KidsEngineStatus())
    val engineStatus: StateFlow<KidsEngineStatus> = _engineStatus.asStateFlow()

    fun synchronize() {
        viewModelScope.launch {
            _engineStatus.value = _engineStatus.value.copy(state = "SYNCING", message = "Synchronizing approved data")
            runCatching { DeviceSyncManager(getApplication()).syncOnce() }
                .onSuccess { result ->
                    _engineStatus.value = KidsEngineStatus(
                        state = if (result.queued) "QUEUED" else "CONNECTED",
                        lastSyncAt = result.capturedAt,
                        offlineQueuePending = result.queued,
                        message = if (result.queued) "Saved securely; waiting for a network connection" else "Approved device status synchronized"
                    )
                }
                .onFailure {
                    _engineStatus.value = _engineStatus.value.copy(state = "RETRYING", message = "Sync will retry when Android allows")
                }
        }
    }
}
