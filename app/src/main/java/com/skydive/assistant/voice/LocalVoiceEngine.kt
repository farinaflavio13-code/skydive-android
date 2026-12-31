package com.skydive.assistant.voice

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.vosk.Model
import org.vosk.Recognizer
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * On-device Italian speech recognition. The microphone is streamed straight into Vosk, so no
 * system speech service, no API key and no network are needed while listening. The small Italian
 * model (about 47 MB) is downloaded once from alphacephei.com and kept in the app's files folder.
 */
class LocalVoiceEngine(context: Context) {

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

    private class SetupException(message: String) : Exception(message)

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }
    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    var listener: Listener? = null

    @Volatile private var model: Model? = null
    @Volatile private var preparing = false
    @Volatile private var lastProgress: Int? = null
    @Volatile private var closed = false
    private var prepareJob: Job? = null

    @Volatile private var activeToken = 0L
    @Volatile private var currentRecorder: AudioRecord? = null
    private var sessionThread: Thread? = null
    private var nextToken = 0L

    private val baseDir: File get() = File(appContext.filesDir, "vosk")
    private val modelDir: File get() = File(baseDir, MODEL_NAME)
    private val zipFile: File get() = File(baseDir, "$MODEL_NAME.zip")
    private val partFile: File get() = File(baseDir, "$MODEL_NAME.zip.part")

    val isReady: Boolean get() = model != null
    val lastPrepareProgress: Int? get() = lastProgress
    val isModelInstalled: Boolean
        get() = File(modelDir, ".ready").isFile && isModelFolder(modelDir)

    /** Downloads (when missing) and loads the model. Safe to call again after a failure. */
    fun prepare() {
        if (closed || model != null || preparing) return
        preparing = true
        lastProgress = null
        prepareJob = scope.launch {
            try {
                if (!isModelInstalled) installModel()
                if (closed) return@launch
                postProgress(null)
                val loaded = try {
                    Model(modelDir.absolutePath)
                } catch (e: Exception) {
                    Log.w(TAG, "Model load failed", e)
                    throw SetupException(
                        "Impossibile caricare il modello vocale locale. Tocca di nuovo la bolla per riprovare."
                    )
                }
                if (closed) {
                    runCatching { loaded.close() }
                    return@launch
                }
                model = loaded
                preparing = false
                lastProgress = null
                mainHandler.post { if (!closed) listener?.onPrepared() }
            } catch (ce: CancellationException) {
                preparing = false
                throw ce
            } catch (e: Exception) {
                preparing = false
                lastProgress = null
                Log.w(TAG, "Voice model preparation failed", e)
                if (!closed) {
                    val message = prepareErrorMessage(e)
                    mainHandler.post { if (!closed) listener?.onPrepareError(message) }
                }
            }
        }
    }

    private fun prepareErrorMessage(e: Exception): String = when (e) {
        is SetupException -> e.message ?: DEFAULT_PREPARE_ERROR
        is UnknownHostException ->
            "Non riesco a scaricare il modello vocale: manca la connessione. Controlla la rete e tocca di nuovo la bolla."
        is SocketTimeoutException ->
            "Il download del modello vocale è troppo lento. Tocca di nuovo la bolla per riprendere."
        is IOException ->
            "Download del modello vocale interrotto. Controlla la connessione e tocca di nuovo la bolla per riprendere."
        else -> DEFAULT_PREPARE_ERROR
    }

    private fun installModel() {
        if (!baseDir.isDirectory && !baseDir.mkdirs()) {
            throw SetupException("Non riesco a preparare lo spazio per il modello vocale.")
        }
        if (!zipFile.isFile || zipFile.length() == 0L) {
            downloadZip()
        }
        extractZip()
    }

    private fun downloadZip() {
        val existing = if (partFile.isFile) partFile.length().coerceAtLeast(0L) else 0L
        val builder = Request.Builder().url(MODEL_URL)
        if (existing > 0L) builder.header("Range", "bytes=$existing-")
        http.newCall(builder.build()).execute().use { response ->
            if (response.code == 416) {
                partFile.delete()
                throw SetupException(
                    "Download del modello vocale da riavviare. Tocca di nuovo la bolla per riprovare."
                )
            }
            if (!response.isSuccessful) {
                throw SetupException(
                    "Il server del modello vocale non risponde (HTTP ${response.code}). Tocca di nuovo la bolla per riprovare."
                )
            }
            val body = response.body
                ?: throw SetupException("Risposta vuota dal server del modello vocale. Tocca di nuovo la bolla per riprovare.")
            val append = response.code == 206 && existing > 0L
            val startOffset = if (append) existing else 0L
            val remaining = body.contentLength()
            val rangeTotal = response.header("Content-Range")
                ?.substringAfterLast('/', "")
                ?.toLongOrNull()
            val total = rangeTotal ?: if (remaining >= 0L) startOffset + remaining else -1L
            var written = startOffset
            var lastPercent = if (total > 0L) ((written * 100) / total).toInt().coerceIn(0, 100) else -1
            if (lastPercent >= 0) postProgress(lastPercent)
            BufferedInputStream(body.byteStream()).use { input ->
                FileOutputStream(partFile, append).use { output ->
                    val buffer = ByteArray(DOWNLOAD_BUFFER_BYTES)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        written += read
                        if (total > 0L) {
                            val percent = ((written * 100) / total).toInt().coerceIn(0, 100)
                            if (percent != lastPercent) {
                                lastPercent = percent
                                postProgress(percent)
                            }
                        }
                    }
                    output.flush()
                }
            }
            if (total > 0L && written != total) {
                throw IOException("Download incompleto")
            }
        }
        if (partFile.length() <= 0L) {
            throw SetupException("Download del modello vocale vuoto. Tocca di nuovo la bolla per riprovare.")
        }
        if (zipFile.exists()) zipFile.delete()
        if (!partFile.renameTo(zipFile)) {
            throw SetupException("Non riesco a salvare il modello vocale. Tocca di nuovo la bolla per riprovare.")
        }
        postProgress(100)
    }

    private fun extractZip() {
        val tempDir = File(baseDir, "$MODEL_NAME.tmp")
        tempDir.deleteRecursively()
        if (!tempDir.mkdirs()) {
            throw SetupException("Non riesco a preparare lo spazio per il modello vocale.")
        }
        try {
            ZipInputStream(BufferedInputStream(zipFile.inputStream())).use { zip ->
                val buffer = ByteArray(DOWNLOAD_BUFFER_BYTES)
                val canonicalTemp = tempDir.canonicalPath + File.separator
                var entry = zip.nextEntry
                while (entry != null) {
                    val target = File(tempDir, entry.name)
                    if (!target.canonicalPath.startsWith(canonicalTemp)) {
                        throw SetupException(INVALID_ARCHIVE_MESSAGE)
                    }
                    if (entry.isDirectory) {
                        target.mkdirs()
                    } else {
                        target.parentFile?.mkdirs()
                        BufferedOutputStream(FileOutputStream(target)).use { output ->
                            while (true) {
                                val read = zip.read(buffer)
                                if (read < 0) break
                                output.write(buffer, 0, read)
                            }
                        }
                    }
                    zip.closeEntry()
                    entry = zip.nextEntry
                }
            }
            val nested = File(tempDir, MODEL_NAME)
            val source = when {
                isModelFolder(nested) -> nested
                isModelFolder(tempDir) -> tempDir
                else -> throw SetupException(INVALID_ARCHIVE_MESSAGE)
            }
            if (modelDir.exists()) modelDir.deleteRecursively()
            if (source == tempDir) {
                if (!tempDir.renameTo(modelDir)) {
                    throw SetupException(
                        "Non riesco a installare il modello vocale. Tocca di nuovo la bolla per riprovare."
                    )
                }
            } else {
                if (!source.renameTo(modelDir)) {
                    throw SetupException(
                        "Non riesco a installare il modello vocale. Tocca di nuovo la bolla per riprovare."
                    )
                }
                tempDir.deleteRecursively()
            }
            File(modelDir, ".ready").writeText("ok")
            zipFile.delete()
        } catch (e: Exception) {
            tempDir.deleteRecursively()
            zipFile.delete()
            partFile.delete()
            throw when (e) {
                is SetupException -> e
                else -> {
                    Log.w(TAG, "Model extraction failed", e)
                    SetupException(INVALID_ARCHIVE_MESSAGE)
                }
            }
        }
    }

    private fun isModelFolder(dir: File): Boolean =
        File(dir, "am/final.mdl").isFile && File(dir, "conf/model.conf").isFile

    private fun postProgress(percent: Int?) {
        if (closed) return
        lastProgress = percent
        mainHandler.post { if (!closed) listener?.onPrepareProgress(percent) }
    }

    /** Starts one recording + recognition session. Returns false when the model is not ready. */
    @SuppressLint("MissingPermission")
    fun startListening(): Boolean {
        val loaded = model ?: return false
        if (closed) return false
        if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        stopSession()
        val token = ++nextToken
        activeToken = token
        val thread = Thread({ runSession(loaded, token) }, "SkyDiveVoice")
        sessionThread = thread
        return try {
            thread.start()
            true
        } catch (e: Exception) {
            Log.w(TAG, "Unable to start voice thread", e)
            activeToken = 0L
            sessionThread = null
            false
        }
    }

    /** Stops the session at once and drops every pending callback. */
    fun cancelListening() {
        stopSession()
    }

    private fun stopSession() {
        activeToken = 0L
        val recorder = currentRecorder
        if (recorder != null) {
            runCatching { recorder.stop() }
        }
        val thread = sessionThread
        sessionThread = null
        if (thread != null && thread !== Thread.currentThread()) {
            runCatching { thread.join(STOP_JOIN_TIMEOUT_MS) }
        }
    }

    @SuppressLint("MissingPermission")
    private fun runSession(loadedModel: Model, token: Long) {
        val recognizer = try {
            Recognizer(loadedModel, SAMPLE_RATE.toFloat())
        } catch (e: Exception) {
            Log.w(TAG, "Unable to create recognizer", e)
            postForSession(token) {
                listener?.onListenError("Impossibile avviare il riconoscitore vocale. Tocca la bolla e riprova.")
            }
            return
        }
        val recorder = try {
            createRecorder()
        } catch (e: Exception) {
            Log.w(TAG, "Unable to create AudioRecord", e)
            runCatching { recognizer.close() }
            postForSession(token) {
                listener?.onListenError("Errore del microfono. Controlla che non sia usato da un'altra app.")
            }
            return
        }
        if (token != activeToken) {
            runCatching { recorder.release() }
            runCatching { recognizer.close() }
            return
        }
        currentRecorder = recorder

        var finalText: String? = null
        var noSpeech = false
        var failed = false
        try {
            recorder.startRecording()
            if (recorder.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                throw IOException("Il microfono non parte")
            }
            val buffer = ShortArray(BUFFER_SAMPLES)
            val startedAt = SystemClock.elapsedRealtime()
            var speechHeard = false
            var loudChunks = 0
            var lastPartial = ""
            var lastPartialAt = 0L
            var lastLevelAt = 0L

            while (token == activeToken) {
                val read = recorder.read(buffer, 0, buffer.size)
                if (read < 0) throw IOException("Lettura dal microfono non riuscita")
                if (read == 0) continue
                val now = SystemClock.elapsedRealtime()

                var sum = 0.0
                for (i in 0 until read) {
                    val sample = buffer[i].toInt()
                    sum += (sample * sample).toDouble()
                }
                val rms = sqrt(sum / read)
                if (now - lastLevelAt >= LEVEL_INTERVAL_MS) {
                    lastLevelAt = now
                    val level = rmsToLevel(rms)
                    postForSession(token) { listener?.onLevel(level) }
                }
                if (rms >= SPEECH_RMS_THRESHOLD) {
                    loudChunks++
                    if (loudChunks >= SPEECH_MIN_CHUNKS) speechHeard = true
                } else if (loudChunks > 0) {
                    loudChunks--
                }

                if (recognizer.acceptWaveForm(buffer, read)) {
                    val text = jsonField(recognizer.result, "text")
                    if (text.isNotBlank()) {
                        finalText = text
                        break
                    }
                } else {
                    val partial = jsonField(recognizer.partialResult, "partial")
                    if (partial.isNotBlank()) {
                        speechHeard = true
                        if (partial != lastPartial && now - lastPartialAt >= PARTIAL_INTERVAL_MS) {
                            lastPartial = partial
                            lastPartialAt = now
                            postForSession(token) { listener?.onPartialResult(partial) }
                        }
                    }
                }

                val elapsed = now - startedAt
                if (elapsed >= MAX_RECORDING_MS) {
                    val flushed = jsonField(recognizer.finalResult, "text")
                    if (flushed.isNotBlank()) finalText = flushed else noSpeech = true
                    break
                }
                if (!speechHeard && elapsed >= NO_SPEECH_TIMEOUT_MS) {
                    noSpeech = true
                    break
                }
            }
        } catch (e: Exception) {
            if (token == activeToken) {
                Log.w(TAG, "Voice session failed", e)
                failed = true
            }
        } finally {
            runCatching {
                if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) recorder.stop()
            }
            runCatching { recorder.release() }
            if (currentRecorder === recorder) currentRecorder = null
            runCatching { recognizer.close() }
        }

        if (token != activeToken) return
        val text = finalText
        when {
            failed -> postForSession(token) {
                listener?.onListenError("Errore del microfono. Controlla che non sia usato da un'altra app.")
            }
            text != null -> postForSession(token) { listener?.onFinalResult(text) }
            noSpeech -> postForSession(token) { listener?.onNoSpeech() }
        }
    }

    @SuppressLint("MissingPermission")
    private fun createRecorder(): AudioRecord {
        val minBuffer = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuffer <= 0) throw IOException("Microfono non disponibile")
        val recorder = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            maxOf(minBuffer, BUFFER_SAMPLES * 4)
        )
        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { recorder.release() }
            throw IOException("Microfono non disponibile o già in uso")
        }
        return recorder
    }

    private fun rmsToLevel(rms: Double): Float {
        if (rms <= 1.0) return 0f
        val db = 20.0 * log10(rms / 32768.0)
        return ((db + 42.0) / 4.0).coerceIn(0.0, 12.0).toFloat()
    }

    private fun jsonField(raw: String, key: String): String {
        return try {
            val obj = json.parseToJsonElement(raw) as? JsonObject
            val value = obj?.get(key) as? JsonPrimitive
            value?.contentOrNull?.trim().orEmpty()
        } catch (e: Exception) {
            ""
        }
    }

    private fun postForSession(token: Long, action: () -> Unit) {
        mainHandler.post {
            if (!closed && token == activeToken) {
                action()
            }
        }
    }

    fun shutdown() {
        closed = true
        stopSession()
        prepareJob?.cancel()
        prepareJob = null
        scope.cancel()
        val threadAlive = sessionThread?.isAlive == true
        val loaded = model
        model = null
        if (!threadAlive) runCatching { loaded?.close() }
        mainHandler.removeCallbacksAndMessages(null)
        listener = null
    }

    companion object {
        private const val TAG = "SkyDiveVoice"
        private const val MODEL_NAME = "vosk-model-small-it-0.22"
        private const val MODEL_URL = "https://alphacephei.com/vosk/models/$MODEL_NAME.zip"
        private const val SAMPLE_RATE = 16000
        private const val BUFFER_SAMPLES = 3200
        private const val DOWNLOAD_BUFFER_BYTES = 64 * 1024
        private const val NO_SPEECH_TIMEOUT_MS = 8_000L
        private const val MAX_RECORDING_MS = 20_000L
        private const val LEVEL_INTERVAL_MS = 90L
        private const val PARTIAL_INTERVAL_MS = 250L
        private const val STOP_JOIN_TIMEOUT_MS = 500L
        private const val SPEECH_RMS_THRESHOLD = 900.0
        private const val SPEECH_MIN_CHUNKS = 2
        private const val DEFAULT_PREPARE_ERROR =
            "Impossibile preparare il riconoscitore vocale locale. Tocca di nuovo la bolla per riprovare."
        private const val INVALID_ARCHIVE_MESSAGE =
            "Il file del modello vocale non è valido. Tocca di nuovo la bolla per scaricarlo di nuovo."
    }
}
