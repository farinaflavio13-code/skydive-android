package com.skydive.assistant.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID

@Serializable
data class ActionLogEntry(
    val step: Int,
    val tool: String,
    val input: String,
    val ok: Boolean,
    val message: String
)

@Serializable
data class HistoryEntry(
    val id: String,
    val timestamp: Long,
    val command: String,
    val response: String,
    val success: Boolean,
    val mode: String = "Drive",
    val actions: List<ActionLogEntry> = emptyList()
)

class HistoryRepository(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences("skydive_history", Context.MODE_PRIVATE)
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val _entries = MutableStateFlow(load())
    val entries: StateFlow<List<HistoryEntry>> = _entries.asStateFlow()

    @Synchronized
    fun add(
        command: String,
        response: String,
        success: Boolean,
        mode: String,
        actions: List<ActionLogEntry>
    ): HistoryEntry {
        val entry = HistoryEntry(
            id = UUID.randomUUID().toString(),
            timestamp = System.currentTimeMillis(),
            command = command,
            response = response,
            success = success,
            mode = mode,
            actions = actions.toList()
        )
        val updated = (listOf(entry) + _entries.value).take(MAX_ENTRIES)
        _entries.value = updated
        persist(updated)
        return entry
    }

    @Synchronized
    fun clear() {
        _entries.value = emptyList()
        prefs.edit().remove(KEY_HISTORY).apply()
    }

    private fun load(): List<HistoryEntry> {
        val raw = prefs.getString(KEY_HISTORY, null) ?: return emptyList()
        return runCatching { json.decodeFromString<List<HistoryEntry>>(raw) }
            .getOrDefault(emptyList())
            .take(MAX_ENTRIES)
    }

    private fun persist(entries: List<HistoryEntry>) {
        runCatching { prefs.edit().putString(KEY_HISTORY, json.encodeToString(entries)).apply() }
    }

    private companion object {
        const val KEY_HISTORY = "history_v1"
        const val MAX_ENTRIES = 50
    }
}
