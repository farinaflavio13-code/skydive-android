package com.skydive.assistant.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** A voice command that SkyDive will run automatically at a later time. */
@Serializable
data class ScheduledTask(
    val id: String,
    val command: String,
    val triggerAt: Long,
    val createdAt: Long = System.currentTimeMillis()
)

class ScheduledTaskStore(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences("skydive_scheduled_tasks", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    private val _tasks = MutableStateFlow(load())
    val tasks: StateFlow<List<ScheduledTask>> = _tasks.asStateFlow()

    private fun load(): List<ScheduledTask> {
        val raw = prefs.getString(KEY_TASKS, null) ?: return emptyList()
        return runCatching { json.decodeFromString<List<ScheduledTask>>(raw) }
            .getOrDefault(emptyList())
            .sortedBy { it.triggerAt }
    }

    private fun persist(list: List<ScheduledTask>) {
        val sorted = list.sortedBy { it.triggerAt }
        _tasks.value = sorted
        runCatching { prefs.edit().putString(KEY_TASKS, json.encodeToString(sorted)).apply() }
    }

    fun add(task: ScheduledTask) {
        persist(_tasks.value.filterNot { it.id == task.id } + task)
    }

    fun remove(id: String) {
        persist(_tasks.value.filterNot { it.id == id })
    }

    private companion object {
        const val KEY_TASKS = "tasks"
    }
}
