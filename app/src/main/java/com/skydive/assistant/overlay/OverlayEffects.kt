package com.skydive.assistant.overlay

/** A visual hint drawn over the screen: a highlight at (x, y) with an optional label. */
data class InkAnnotation(
    val x: Float,
    val y: Float,
    val label: String = ""
)

/**
 * Bridge between the accessibility/agent layer and the floating overlay service.
 * The service registers itself while the overlay is on screen.
 */
interface OverlayHandler {
    suspend fun movePointer(x: Float, y: Float)
    fun ripple(x: Float, y: Float)
    fun showAnnotations(annotations: List<InkAnnotation>)
    fun clearAnnotations()
    fun clearTransientEffects()
    fun updateCaption(caption: String)
    suspend fun confirmAction(prompt: String): Boolean
}

object OverlayEffects {
    @Volatile
    var handler: OverlayHandler? = null

    suspend fun movePointer(x: Float, y: Float) {
        handler?.movePointer(x, y)
    }

    fun ripple(x: Float, y: Float) {
        handler?.ripple(x, y)
    }

    fun showAnnotations(annotations: List<InkAnnotation>) {
        handler?.showAnnotations(annotations)
    }

    fun clearAnnotations() {
        handler?.clearAnnotations()
    }

    fun clearTransientEffects() {
        handler?.clearTransientEffects()
    }

    fun updateCaption(caption: String) {
        handler?.updateCaption(caption)
    }

    /** Returns false if there is no HUD (or the user cancels / the confirmation times out). */
    suspend fun confirmAction(prompt: String): Boolean =
        handler?.confirmAction(prompt) ?: false
}
