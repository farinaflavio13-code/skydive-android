package com.skydive.assistant.control

import kotlinx.serialization.json.JsonObject

/** Result of one agent tool. [settleMs] is a hint for how long to wait before the next UI snapshot. */
data class ToolResult(
    val ok: Boolean,
    val message: String,
    val extra: JsonObject? = null,
    val settleMs: Long = 0L
)
