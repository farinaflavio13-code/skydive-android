package com.skydive.assistant.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Drive = SkyDive acts on the phone. Guide = SkyDive only explains and draws on screen. */
enum class AgentMode(val label: String) {
    DRIVE("Drive"),
    GUIDE("Guida")
}

/** API = OpenAI-compatible cloud endpoint with an API key. LOCAL = on-device decision model, no key. */
enum class AgentEngine(val label: String) {
    API("API"),
    LOCAL("Locale")
}

/** AUTO = the phone's speech recognition (more accurate); LOCAL = Vosk model on the device (offline). */
enum class VoiceBackend(val label: String) {
    AUTO("Automatico"),
    LOCAL("Locale")
}

/** Mirrors Skydive's action speed: slower for watching, faster for power users. */
enum class ActionSpeed(val label: String, val delayFactor: Float, val pointerMs: Long) {
    DELIBERATE("Deliberata", 1.35f, 260L),
    BALANCED("Bilanciata", 1.0f, 170L),
    FAST("Rapida", 0.65f, 95L)
}

data class BehaviorSettings(
    val mode: AgentMode = AgentMode.DRIVE,
    val actionSpeed: ActionSpeed = ActionSpeed.BALANCED,
    val engine: AgentEngine = AgentEngine.API,
    val voiceBackend: VoiceBackend = VoiceBackend.AUTO
)

class AppPreferences(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences("skydive_behavior", Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(load())
    val settings: StateFlow<BehaviorSettings> = _settings.asStateFlow()

    fun load(): BehaviorSettings = BehaviorSettings(
        mode = prefs.getString(KEY_MODE, null)
            ?.let { name -> AgentMode.entries.firstOrNull { it.name == name } }
            ?: AgentMode.DRIVE,
        actionSpeed = prefs.getString(KEY_SPEED, null)
            ?.let { name -> ActionSpeed.entries.firstOrNull { it.name == name } }
            ?: ActionSpeed.BALANCED,
        engine = prefs.getString(KEY_ENGINE, null)
            ?.let { name -> AgentEngine.entries.firstOrNull { it.name == name } }
            ?: AgentEngine.API,
        voiceBackend = prefs.getString(KEY_VOICE, null)
            ?.let { name -> VoiceBackend.entries.firstOrNull { it.name == name } }
            ?: VoiceBackend.AUTO
    )

    fun setMode(mode: AgentMode) {
        prefs.edit().putString(KEY_MODE, mode.name).apply()
        _settings.value = _settings.value.copy(mode = mode)
    }

    fun setActionSpeed(speed: ActionSpeed) {
        prefs.edit().putString(KEY_SPEED, speed.name).apply()
        _settings.value = _settings.value.copy(actionSpeed = speed)
    }

    fun setEngine(engine: AgentEngine) {
        prefs.edit().putString(KEY_ENGINE, engine.name).apply()
        _settings.value = _settings.value.copy(engine = engine)
    }

    fun setVoiceBackend(backend: VoiceBackend) {
        prefs.edit().putString(KEY_VOICE, backend.name).apply()
        _settings.value = _settings.value.copy(voiceBackend = backend)
    }

    private companion object {
        const val KEY_MODE = "mode"
        const val KEY_SPEED = "action_speed"
        const val KEY_ENGINE = "engine"
        const val KEY_VOICE = "voice_backend"
    }
}
