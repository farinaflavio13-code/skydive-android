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

/** Mirrors Skydive's action speed: slower for watching, faster for power users. */
enum class ActionSpeed(val label: String, val delayFactor: Float, val pointerMs: Long) {
    DELIBERATE("Deliberata", 1.35f, 260L),
    BALANCED("Bilanciata", 1.0f, 170L),
    FAST("Rapida", 0.65f, 95L)
}

data class BehaviorSettings(
    val mode: AgentMode = AgentMode.DRIVE,
    val actionSpeed: ActionSpeed = ActionSpeed.BALANCED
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
            ?: ActionSpeed.BALANCED
    )

    fun setMode(mode: AgentMode) {
        prefs.edit().putString(KEY_MODE, mode.name).apply()
        _settings.value = _settings.value.copy(mode = mode)
    }

    fun setActionSpeed(speed: ActionSpeed) {
        prefs.edit().putString(KEY_SPEED, speed.name).apply()
        _settings.value = _settings.value.copy(actionSpeed = speed)
    }

    private companion object {
        const val KEY_MODE = "mode"
        const val KEY_SPEED = "action_speed"
    }
}
