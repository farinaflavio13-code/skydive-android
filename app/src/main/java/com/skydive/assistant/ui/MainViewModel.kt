package com.skydive.assistant.ui

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import com.skydive.assistant.accessibility.SkyDiveAccessibilityService
import com.skydive.assistant.appContainer
import com.skydive.assistant.data.ActionSpeed
import com.skydive.assistant.data.AgentConfig
import com.skydive.assistant.data.AgentEngine
import com.skydive.assistant.data.AgentMode
import com.skydive.assistant.data.BehaviorSettings
import com.skydive.assistant.data.HistoryEntry
import com.skydive.assistant.data.ScheduledTask
import com.skydive.assistant.data.ThinkingMode
import com.skydive.assistant.data.VoiceBackend
import com.skydive.assistant.overlay.FloatingMicService
import com.skydive.assistant.schedule.ScheduledTaskScheduler
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class PermissionSnapshot(
    val microphone: Boolean = false,
    val overlay: Boolean = false,
    val accessibility: Boolean = false,
    val location: Boolean = false,
    val notifications: Boolean = false,
    val notificationsRequired: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
) {
    val requiredGrantedCount: Int
        get() = listOf(microphone, overlay, accessibility).count { it }

    val missingRequired: List<String>
        get() = buildList {
            if (!microphone) add("Microfono")
            if (!overlay) add("Overlay sopra altre app")
            if (!accessibility) add("Servizio di Accessibilità")
        }

    val allRequiredGranted: Boolean
        get() = microphone && overlay && accessibility
}

sealed interface StartOverlayResult {
    data object Started : StartOverlayResult
    data class MissingPermissions(val labels: List<String>) : StartOverlayResult
    data class Error(val message: String) : StartOverlayResult
}

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val container = application.appContainer

    val config: StateFlow<AgentConfig> = container.secureSettings.config
    val history: StateFlow<List<HistoryEntry>> = container.historyRepository.entries
    val behavior: StateFlow<BehaviorSettings> = container.appPreferences.settings
    val overlayRunning: StateFlow<Boolean> = FloatingMicService.running
    val scheduledTasks: StateFlow<List<ScheduledTask>> = container.scheduledTaskStore.tasks

    private val _permissions = MutableStateFlow(readPermissions())
    val permissions: StateFlow<PermissionSnapshot> = _permissions.asStateFlow()

    fun refreshPermissions() {
        _permissions.value = readPermissions()
    }

    fun setMode(mode: AgentMode) {
        container.appPreferences.setMode(mode)
    }

    fun saveConfig(apiKey: String, baseUrl: String, model: String) {
        container.secureSettings.save(apiKey, baseUrl, model)
    }

    fun setActionSpeed(speed: ActionSpeed) {
        container.appPreferences.setActionSpeed(speed)
    }

    fun setEngine(engine: AgentEngine) {
        container.appPreferences.setEngine(engine)
    }

    fun setVoiceBackend(backend: VoiceBackend) {
        container.appPreferences.setVoiceBackend(backend)
    }

    fun setThinkingMode(mode: ThinkingMode) {
        container.appPreferences.setThinkingMode(mode)
    }

    fun clearHistory() {
        container.historyRepository.clear()
    }

    fun cancelScheduledTask(id: String) {
        val store = container.scheduledTaskStore
        val task = store.tasks.value.firstOrNull { it.id == id } ?: return
        ScheduledTaskScheduler.cancel(getApplication(), task)
        store.remove(id)
    }

    fun startOverlay(): StartOverlayResult {
        val snapshot = readPermissions()
        _permissions.value = snapshot
        if (!snapshot.allRequiredGranted) {
            return StartOverlayResult.MissingPermissions(snapshot.missingRequired)
        }
        return try {
            FloatingMicService.start(getApplication())
            StartOverlayResult.Started
        } catch (e: Exception) {
            StartOverlayResult.Error(e.message ?: "Impossibile avviare il servizio overlay.")
        }
    }

    fun stopOverlay() {
        FloatingMicService.stop(getApplication())
    }

    private fun readPermissions(): PermissionSnapshot {
        val app = getApplication<Application>()
        val mic = ContextCompat.checkSelfPermission(app, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        val fineLocation = ContextCompat.checkSelfPermission(app, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        val coarseLocation = ContextCompat.checkSelfPermission(app, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        val notificationsRequired = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
        val notifications = !notificationsRequired ||
            ContextCompat.checkSelfPermission(app, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        return PermissionSnapshot(
            microphone = mic,
            overlay = runCatching { Settings.canDrawOverlays(app) }.getOrDefault(false),
            accessibility = SkyDiveAccessibilityService.isEnabled(app),
            location = fineLocation || coarseLocation,
            notifications = notifications,
            notificationsRequired = notificationsRequired
        )
    }
}
