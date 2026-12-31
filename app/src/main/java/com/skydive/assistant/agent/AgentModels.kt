package com.skydive.assistant.agent

import com.skydive.assistant.data.ActionLogEntry

data class LlmToolCall(
    val id: String,
    val name: String,
    val arguments: String
)

data class LlmResponse(
    val content: String,
    val toolCalls: List<LlmToolCall>
)

data class AgentOutcome(
    val success: Boolean,
    val spokenText: String,
    val actions: List<ActionLogEntry>
)

class LlmException(message: String) : Exception(message)
