package com.skydive.assistant.accessibility

import android.graphics.Rect
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * A text-only snapshot of the visible screen, produced from the Accessibility node tree.
 * Password fields never expose their content: the text is redacted and only the [UiNode.password]
 * flag is kept so the agent can refuse to type into them.
 */
data class UiNode(
    val index: Int,
    val text: String,
    val description: String,
    val viewId: String,
    val className: String,
    val bounds: Rect,
    val clickable: Boolean,
    val longClickable: Boolean,
    val editable: Boolean,
    val scrollable: Boolean,
    val focused: Boolean,
    val enabled: Boolean,
    val checked: Boolean,
    val password: Boolean
)

data class UiSnapshot(
    val packageName: String,
    val appLabel: String,
    val screenWidth: Int,
    val screenHeight: Int,
    val nodes: List<UiNode>
) {
    fun toJson(): JsonObject = buildJsonObject {
        put("app", appLabel.ifBlank { packageName })
        put("package", packageName)
        put("screen", buildJsonArray {
            add(screenWidth)
            add(screenHeight)
        })
        put("nodes", JsonArray(nodes.map { it.toJson() }))
    }

    private fun UiNode.toJson(): JsonObject = buildJsonObject {
        put("i", index)
        if (text.isNotBlank()) put("text", text)
        if (description.isNotBlank()) put("desc", description)
        if (viewId.isNotBlank()) put("id", viewId)
        if (className.isNotBlank()) put("cls", className)
        put("bounds", buildJsonArray {
            add(bounds.left)
            add(bounds.top)
            add(bounds.right)
            add(bounds.bottom)
        })
        if (clickable) put("click", true)
        if (longClickable) put("long", true)
        if (editable) put("edit", true)
        if (scrollable) put("scroll", true)
        if (focused) put("focused", true)
        if (!enabled) put("disabled", true)
        if (checked) put("checked", true)
        if (password) put("password", true)
    }
}
