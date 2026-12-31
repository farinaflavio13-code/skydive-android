package com.skydive.assistant.voice

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log

/**
 * Speech recognition through the phone's speech service (for example Google), the same engine
 * used by the keyboard and the system assistant. It is much more accurate than the small Vosk
 * model, also with names and Italian sentences. On Android 13+ it prefers the on-device
 * recognizer when the phone offers it.
 */
class SystemVoiceEngine(context: Context) : VoiceEngine {

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())

    override var listener: VoiceEngine.Listener? = null

    private var recognizer: SpeechRecognizer? = null
    private var sessionActive = false
    private var gotSpeech = false
    private var lastPartial = ""
    private var lastPartialAt = 0L
    private var startedAt = 0L
    private var watchdog: Runnable? = null

    override val isReady: Boolean get() = true
    override val lastPrepareProgress: Int? get() = null
    override val isModelInstalled: Boolean get() = true

    override fun prepare() {
        mainHandler.post { listener?.onPrepared() }
    }

    override fun startListening(): Boolean {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { startListening() }
            return true
        }
        destroyRecognizer()
        if (!isAvailable(appContext)) return false
        sessionActive = true
        gotSpeech = false
        lastPartial = ""
        lastPartialAt = 0L
        startedAt = SystemClock.elapsedRealtime()
        val rec = try {
            if (Build.VERSION.SDK_INT >= 33 && runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(appContext) }.getOrDefault(false)) {
                SpeechRecognizer.createOnDeviceSpeechRecognizer(appContext)
            } else {
                SpeechRecognizer.createSpeechRecognizer(appContext)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Unable to create system recognizer", e)
            null
        }
        if (rec == null) {
            sessionActive = false
            return false
        }
        recognizer = rec
        rec.setRecognitionListener(recognitionListener)
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "it-IT")
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "it-IT")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, false)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1800L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1800L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 700L)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, appContext.packageName)
        }
        return try {
            rec.startListening(intent)
            scheduleWatchdog()
            true
        } catch (e: Exception) {
            Log.w(TAG, "Unable to start system recognizer", e)
            destroyRecognizer()
            sessionActive = false
            false
        }
    }

    override fun cancelListening() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { cancelListening() }
            return
        }
        sessionActive = false
        cancelWatchdog()
        destroyRecognizer()
    }

    override fun shutdown() {
        sessionActive = false
        cancelWatchdog()
        destroyRecognizer()
        mainHandler.removeCallbacksAndMessages(null)
        listener = null
    }

    private fun scheduleWatchdog() {
        cancelWatchdog()
        val runnable = object : Runnable {
            override fun run() {
                if (!sessionActive) return
                val elapsed = SystemClock.elapsedRealtime() - startedAt
                when {
                    !gotSpeech && elapsed >= NO_SPEECH_TIMEOUT_MS -> finishWithText(lastPartial, fallbackToNoSpeech = true)
                    elapsed >= MAX_RECORDING_MS -> {
                        val partial = lastPartial
                        finishWithText(partial, fallbackToNoSpeech = true)
                    }

                    else -> mainHandler.postDelayed(this, 250L)
                }
            }
        }
        watchdog = runnable
        mainHandler.postDelayed(runnable, 250L)
    }

    private fun cancelWatchdog() {
        watchdog?.let { mainHandler.removeCallbacks(it) }
        watchdog = null
    }

    private fun destroyRecognizer() {
        val rec = recognizer
        recognizer = null
        if (rec != null) {
            runCatching { rec.setRecognitionListener(null) }
            runCatching { rec.cancel() }
            runCatching { rec.destroy() }
        }
    }

    private fun textFrom(bundle: Bundle?): String {
        val list = bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
        return list?.firstOrNull()?.trim().orEmpty()
    }

    private fun finishWithText(text: String, fallbackToNoSpeech: Boolean) {
        if (!sessionActive) return
        sessionActive = false
        cancelWatchdog()
        destroyRecognizer()
        val clean = text.trim()
        if (clean.isNotBlank()) {
            listener?.onFinalResult(clean)
        } else if (fallbackToNoSpeech) {
            listener?.onNoSpeech()
        }
    }

    private fun errorMessage(error: Int): String = when (error) {
        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
            "Non ho sentito nessun comando. Tocca la bolla e riprova."
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
            "Manca il permesso del microfono. Concedilo dalla dashboard di SkyDive."
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
        SpeechRecognizer.ERROR_SERVER, SpeechRecognizer.ERROR_SERVER_DISCONNECTED ->
            "Il riconoscimento vocale del telefono non risponde. Controlla la rete o scegli il riconoscimento Locale in Impostazioni."
        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ->
            "La lingua italiana non è disponibile per il riconoscimento del telefono. Scegli il riconoscimento Locale in Impostazioni."
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY, SpeechRecognizer.ERROR_TOO_MANY_REQUESTS ->
            "Il riconoscimento vocale è occupato. Tocca la bolla e riprova."
        SpeechRecognizer.ERROR_AUDIO ->
            "Errore del microfono. Controlla che non sia usato da un'altra app."
        SpeechRecognizer.ERROR_CLIENT, SpeechRecognizer.ERROR_CANNOT_CHECK_SUPPORT,
        SpeechRecognizer.ERROR_CANNOT_LISTEN_TO_DOWNLOAD_EVENTS ->
            "Il riconoscimento vocale si è interrotto. Tocca la bolla e riprova."
        else ->
            "Errore del riconoscimento vocale. Tocca la bolla e riprova."
    }

    private val recognitionListener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) = Unit

        override fun onBeginningOfSpeech() {
            gotSpeech = true
        }

        override fun onRmsChanged(rmsdB: Float) {
            if (sessionActive) listener?.onLevel(rmsdB.coerceIn(-2f, 12f))
        }

        override fun onBufferReceived(buffer: ByteArray?) = Unit

        override fun onEndOfSpeech() = Unit

        override fun onError(error: Int) {
            if (!sessionActive) return
            when (error) {
                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> {
                    val partial = lastPartial
                    if (partial.isNotBlank()) {
                        finishWithText(partial, fallbackToNoSpeech = true)
                    } else {
                        sessionActive = false
                        cancelWatchdog()
                        destroyRecognizer()
                        listener?.onNoSpeech()
                    }
                }

                else -> {
                    sessionActive = false
                    cancelWatchdog()
                    destroyRecognizer()
                    listener?.onListenError(errorMessage(error))
                }
            }
        }

        override fun onResults(results: Bundle?) {
            if (!sessionActive) return
            finishWithText(textFrom(results), fallbackToNoSpeech = true)
        }

        override fun onPartialResults(partialResults: Bundle?) {
            if (!sessionActive) return
            val text = textFrom(partialResults)
            if (text.isBlank()) return
            gotSpeech = true
            lastPartial = text
            val now = SystemClock.elapsedRealtime()
            if (now - lastPartialAt >= PARTIAL_INTERVAL_MS) {
                lastPartialAt = now
                listener?.onPartialResult(text)
            }
        }

        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }

    companion object {
        private const val TAG = "SkyDiveSystemVoice"
        private const val PARTIAL_INTERVAL_MS = 120L
        private const val NO_SPEECH_TIMEOUT_MS = 9_000L
        private const val MAX_RECORDING_MS = 22_000L

        /** True when the phone has a speech recognition service. */
        fun isAvailable(context: Context): Boolean =
            runCatching { SpeechRecognizer.isRecognitionAvailable(context) }.getOrDefault(false)
    }
}
