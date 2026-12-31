package com.skydive.assistant.voice

/**
 * Common interface for the speech recognition engines used by the overlay:
 * [SystemVoiceEngine] (the phone's speech service, usually more accurate) and
 * [LocalVoiceEngine] (Vosk model on the device, works offline).
 */
interface VoiceEngine {

    interface Listener {
        /** Download progress 0..100, or null while the model is being loaded/prepared. */
        fun onPrepareProgress(percent: Int?)
        fun onPrepared()
        fun onPrepareError(message: String)
        fun onPartialResult(text: String)
        /** Loudness for the bubble animation, in the same 0..12 range of the old RMS callbacks. */
        fun onLevel(level: Float)
        fun onFinalResult(text: String)
        fun onNoSpeech()
        fun onListenError(message: String)
    }

    var listener: Listener?

    val isReady: Boolean
    val lastPrepareProgress: Int?
    val isModelInstalled: Boolean

    /** Downloads (when missing) and loads the model. Safe to call again after a failure. */
    fun prepare()

    /** Starts one recording + recognition session. Returns false when the engine cannot start. */
    fun startListening(): Boolean

    /** Stops the session at once and drops every pending callback. */
    fun cancelListening()

    fun shutdown()
}
