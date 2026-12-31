package com.skydive.assistant.decision

import android.content.Context
import android.util.Log
import com.google.mediapipe.tasks.decision.ChoiceQuestion
import com.google.mediapipe.tasks.decision.ChoiceResult
import com.google.mediapipe.tasks.decision.DecisionMaker
import com.google.mediapipe.tasks.decision.DecisionMakerDelegate
import com.google.mediapipe.tasks.decision.DecisionMakerOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** User-facing failure of the local decision engine. */
class LocalDecisionException(message: String) : Exception(message)

/**
 * On-device decision model. Laya Multilingual (MediaPipe Decision Maker, mmBERT-base, about 679 MB)
 * is executed by MediaPipe Decision Maker on the CPU through a single worker thread. The model file
 * is downloaded once from Hugging Face (resumable) and kept in the app's files folder. No API key
 * and no network are needed while deciding. Heavier than the previous EmbeddingGemma 2 build.
 */
class LocalDecisionEngine(context: Context) {
    private val appContext = context.applicationContext
    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "SkyDiveDecision").apply { isDaemon = true }
    }
    private val dispatcher = executor.asCoroutineDispatcher()
    private val mutex = Mutex()

    @Volatile private var maker: DecisionMaker? = null
    @Volatile private var closed = false

    private val baseDir: File get() = File(appContext.filesDir, "decision")
    private val modelFile: File get() = File(baseDir, MODEL_FILE_NAME)
    private val partFile: File get() = File(baseDir, "$MODEL_FILE_NAME.part")

    val isReady: Boolean get() = maker != null
    val isModelInstalled: Boolean
        get() = modelFile.isFile && modelFile.length() == MODEL_SIZE_BYTES

    /**
     * Downloads the model when missing (progress 0..100) and loads it; [onProgress] receives null
     * while the model is being loaded. Safe to call again after a failure.
     */
    suspend fun prepare(onProgress: suspend (Int?) -> Unit = {}): DecisionMaker {
        if (closed) throw LocalDecisionException(RESTART_MESSAGE)
        maker?.let { return it }
        return mutex.withLock {
            maker?.let { return@withLock it }
            withContext(dispatcher) {
                try {
                    if (!isModelInstalled) {
                        onProgress(0)
                        downloadModel(onProgress)
                    }
                    if (closed) throw LocalDecisionException(RESTART_MESSAGE)
                    onProgress(null)
                    loadModel()
                    maker ?: throw LocalDecisionException(LOAD_ERROR)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: LocalDecisionException) {
                    throw e
                } catch (e: UnknownHostException) {
                    throw LocalDecisionException(
                        "Non riesco a scaricare il modello decisionale locale: manca la connessione. " +
                            "Controlla la rete e riprova."
                    )
                } catch (e: SocketTimeoutException) {
                    throw LocalDecisionException(
                        "Il download del modello decisionale è troppo lento. Riprova tra poco: " +
                            "il download riprende da dove era rimasto."
                    )
                } catch (e: IOException) {
                    throw LocalDecisionException(
                        "Download del modello decisionale interrotto. Controlla la connessione e " +
                            "riprova: il download riprende da dove era rimasto."
                    )
                } catch (e: Exception) {
                    Log.w(TAG, "Decision model preparation failed", e)
                    throw LocalDecisionException(
                        "Impossibile preparare il modello decisionale locale su questo dispositivo."
                    )
                }
            }
        }
    }

    /** Evaluates one choice question with the loaded model. Blocks the worker thread only. */
    suspend fun evaluate(question: ChoiceQuestion, context: String): ChoiceResult {
        if (closed) throw LocalDecisionException(RESTART_MESSAGE)
        val active = prepare()
        return withContext(dispatcher) {
            try {
                active.evaluate(context, question)
            } catch (e: LocalDecisionException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Decision evaluation failed", e)
                throw LocalDecisionException(
                    "Errore del modello decisionale locale: ${e.message ?: "errore sconosciuto"}."
                )
            }
        }
    }

    private suspend fun downloadModel(onProgress: suspend (Int?) -> Unit) {
        if (!baseDir.isDirectory && !baseDir.mkdirs()) {
            throw LocalDecisionException("Non riesco a preparare lo spazio per il modello decisionale locale.")
        }
        var existing = if (partFile.isFile) partFile.length().coerceAtLeast(0L) else 0L
        if (existing >= MODEL_SIZE_BYTES) {
            partFile.delete()
            existing = 0L
        }
        val builder = Request.Builder().url(MODEL_URL)
        if (existing > 0L) builder.header("Range", "bytes=$existing-")
        http.newCall(builder.build()).execute().use { response ->
            if (response.code == 416) {
                partFile.delete()
                throw LocalDecisionException(
                    "Download del modello decisionale da riavviare. Tocca di nuovo la bolla per riprovare."
                )
            }
            if (!response.isSuccessful) {
                throw LocalDecisionException(
                    "Il server del modello decisionale non risponde (HTTP ${response.code}). Riprova più tardi."
                )
            }
            val body = response.body
                ?: throw LocalDecisionException("Risposta vuota dal server del modello decisionale. Riprova più tardi.")
            val append = response.code == 206 && existing > 0L
            val startOffset = if (append) existing else 0L
            val remaining = body.contentLength()
            val rangeTotal = response.header("Content-Range")
                ?.substringAfterLast('/', "")
                ?.toLongOrNull()
            val total = rangeTotal ?: if (remaining >= 0L) startOffset + remaining else MODEL_SIZE_BYTES
            var written = startOffset
            var lastPercent = if (total > 0L) ((written * 100) / total).toInt().coerceIn(0, 100) else -1
            BufferedInputStream(body.byteStream()).use { input ->
                FileOutputStream(partFile, append).use { output ->
                    val buffer = ByteArray(DOWNLOAD_BUFFER_BYTES)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        written += read
                        if (total > 0L) {
                            val percent = ((written * 100) / total).toInt().coerceIn(0, 100)
                            if (percent != lastPercent) {
                                lastPercent = percent
                                onProgress(percent)
                            }
                        }
                    }
                    output.flush()
                }
            }
            if (written != MODEL_SIZE_BYTES) {
                if (written > MODEL_SIZE_BYTES) {
                    partFile.delete()
                    throw LocalDecisionException("Il file del modello decisionale non è valido. Riprova a scaricarlo.")
                }
                throw IOException("Download incompleto")
            }
        }
        if (modelFile.exists()) modelFile.delete()
        if (!partFile.renameTo(modelFile)) {
            throw LocalDecisionException("Non riesco a salvare il modello decisionale locale.")
        }
    }

    private fun loadModel() {
        if (closed) throw LocalDecisionException(RESTART_MESSAGE)
        val options = DecisionMakerOptions.builder()
            .setModelPath(modelFile.absolutePath)
            .setMaxNumTokens(MAX_NUM_TOKENS)
            .setDelegate(DecisionMakerDelegate.CPU)
            .build()
        val loaded = try {
            DecisionMaker.createFromOptions(appContext, options)
        } catch (e: Exception) {
            Log.w(TAG, "Decision model load failed", e)
            throw LocalDecisionException(
                "Impossibile caricare il modello decisionale locale su questo dispositivo."
            )
        }
        if (closed) {
            runCatching { loaded.close() }
            throw LocalDecisionException(RESTART_MESSAGE)
        }
        maker = loaded
        // Warm the fixed intent question so the first command is faster.
        runCatching { loaded.prewarm(LocalDecisionQuestions.intentQuestion()) }
    }

    fun shutdown() {
        closed = true
        val loaded = maker
        maker = null
        runCatching {
            executor.execute {
                if (loaded != null) runCatching { loaded.close() }
            }
        }
        runCatching { executor.shutdown() }
    }

    companion object {
        private const val TAG = "SkyDiveDecision"
        const val MODEL_FILE_NAME = "laya_s512.task"
        const val MODEL_URL =
            "https://huggingface.co/litert-community/MediaPipe-DecisionMaker-Laya/resolve/main/laya_s512.task"
        const val MODEL_SIZE_BYTES = 679_395_348L
        const val MODEL_SIZE_LABEL = "679 MB"
        const val MAX_NUM_TOKENS = 512
        private const val DOWNLOAD_BUFFER_BYTES = 64 * 1024
        private const val RESTART_MESSAGE = "Il motore locale è stato chiuso. Riapri SkyDive e riprova."
        private const val LOAD_ERROR = "Impossibile caricare il modello decisionale locale."
    }
}
