package com.skydive.assistant.overlay

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.Gravity
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.skydive.assistant.R
import com.skydive.assistant.agent.SkyDiveAgent
import com.skydive.assistant.appContainer
import com.skydive.assistant.data.AgentEngine
import com.skydive.assistant.data.AgentMode
import com.skydive.assistant.data.ThinkingMode
import com.skydive.assistant.data.VoiceBackend
import com.skydive.assistant.ui.MainActivity
import com.skydive.assistant.voice.LocalVoiceEngine
import com.skydive.assistant.voice.SystemVoiceEngine
import com.skydive.assistant.voice.VoiceEngine
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.math.min

/**
 * Foreground service that owns every SkyDive overlay: the draggable SkyDive bubble, the top bar
 * with Stop/confirmation, and the touch-through pointer/annotation layer. It also runs the voice
 * loop (phone speech recognition, or the local Vosk model as fallback -> agent -> TextToSpeech).
 */
class FloatingMicService : Service(), OverlayHandler {

    private lateinit var windowManager: WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val agentHolder = lazy {
        SkyDiveAgent(this, appContainer.secureSettings, appContainer.historyRepository)
    }
    private val agent: SkyDiveAgent by agentHolder

    private var guideView: GuideOverlayView? = null
    private var guideParams: WindowManager.LayoutParams? = null
    private var bubbleView: MicBubbleView? = null
    private var bubbleParams: WindowManager.LayoutParams? = null
    private var hudView: HudView? = null
    private var hudParams: WindowManager.LayoutParams? = null

    private var voiceEngine: VoiceEngine? = null
    private var awaitingEngine = false
    private var pendingRecordStart: Runnable? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var ttsFailed = false
    private var pendingSpeech: String? = null
    private var ttsSequence = 0L
    private var currentUtteranceId: String? = null

    private var bubbleState = BubbleState.IDLE
    private var agentJob: Job? = null
    private var singleTapRunnable: Runnable? = null
    private var isDestroyed = false

    private var activeModeLabel = AgentMode.DRIVE.label
    private var lastCaption = INITIAL_CAPTION

    private var confirmContinuation: CancellableContinuation<Boolean>? = null
    private var confirmTimeout: Runnable? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        createNotificationChannel()
        if (!startForegroundCompat()) {
            Toast.makeText(this, "Impossibile avviare il servizio in primo piano.", Toast.LENGTH_LONG).show()
            isDestroyed = true
            stopSelf()
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(
                this,
                "SkyDive ha bisogno del permesso \"Visualizza sopra altre app\".",
                Toast.LENGTH_LONG
            ).show()
            stopSelf()
            return
        }

        activeModeLabel = appContainer.appPreferences.settings.value.mode.label
        var overlayError: Exception? = null
        try {
            addGuideOverlay()
            addBubble()
            addHud()
        } catch (e: Exception) {
            overlayError = e
        }
        if (overlayError != null) {
            Toast.makeText(
                this,
                "Impossibile mostrare l'overlay di SkyDive: ${overlayError.message ?: "errore"}.",
                Toast.LENGTH_LONG
            ).show()
            stopSelf()
            return
        }

        OverlayEffects.handler = this
        initTts()
        // Use the phone's speech service (usually much more accurate) unless the user chose the
        // local Vosk model in Settings or the phone has no speech recognition service.
        val useSystemVoice = appContainer.appPreferences.settings.value.voiceBackend == VoiceBackend.AUTO &&
            SystemVoiceEngine.isAvailable(this)
        val engine: VoiceEngine = if (useSystemVoice) SystemVoiceEngine(this) else LocalVoiceEngine(this)
        engine.listener = voiceListener
        // Warm up the Vosk model when it is already installed; otherwise download it on first tap.
        if (engine.isModelInstalled) engine.prepare()
        voiceEngine = engine
        if (appContainer.appPreferences.settings.value.engine == AgentEngine.LOCAL) {
            agent.warmUpLocalIfInstalled()
        }
        runningState.value = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                dismissOverlay()
                return START_NOT_STICKY
            }

            ACTION_RUN_TASK -> {
                val command = intent.getStringExtra(EXTRA_SCHEDULED_COMMAND)?.trim().orEmpty()
                if (command.isNotEmpty()) {
                    mainHandler.post {
                        if (!isDestroyed && bubbleState != BubbleState.LISTENING) {
                            startAgent(command)
                        }
                    }
                }
                return START_NOT_STICKY
            }
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val hud = hudView
        val params = hudParams
        if (hud != null && params != null) {
            hud.fitToScreen(newConfig.screenWidthDp * newConfig.densityDpi / 160)
            runCatching { windowManager.updateViewLayout(hud, params) }
        }
        bubbleView?.clampToScreen()
    }

    override fun onDestroy() {
        isDestroyed = true
        runningState.value = false
        if (OverlayEffects.handler === this) {
            OverlayEffects.handler = null
        }
        cancelPendingSingleTap()
        finishConfirmation(false)
        agentJob?.cancel()
        agentJob = null
        if (agentHolder.isInitialized()) agentHolder.value.shutdown()
        awaitingEngine = false
        voiceEngine?.shutdown()
        voiceEngine = null
        pendingSpeech = null
        currentUtteranceId = null
        runCatching { tts?.stop() }
        runCatching { tts?.shutdown() }
        tts = null
        ttsReady = false
        mainHandler.removeCallbacksAndMessages(null)
        scope.cancel()

        guideView?.let { removeWindow(it) }
        hudView?.let { removeWindow(it) }
        bubbleView?.let { removeWindow(it) }
        guideView = null
        hudView = null
        bubbleView = null
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        super.onDestroy()
    }

    // ---------------------------------------------------------------------------------------------
    // Overlay setup
    // ---------------------------------------------------------------------------------------------

    private fun startForegroundCompat(): Boolean {
        val notification = buildNotification("SkyDive è attivo", NOTIFICATION_TEXT)
        val micGranted = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        return try {
            when {
                Build.VERSION.SDK_INT >= 34 -> {
                    var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                    if (micGranted) {
                        type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                    }
                    startForeground(NOTIFICATION_ID, notification, type)
                }

                // The microphone foreground-service type is only known from Android 11 (API 30).
                Build.VERSION.SDK_INT >= 30 && micGranted -> {
                    startForeground(
                        NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                    )
                }

                else -> startForeground(NOTIFICATION_ID, notification)
            }
            true
        } catch (e: Exception) {
            false
        }
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.notification_channel_description)
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(title: String, text: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(
                Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            ),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, FloatingMicService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_skydive)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(R.drawable.ic_stat_skydive, "Chiudi overlay", stopIntent)
            .build()
    }

    @SuppressLint("MissingPermission")
    private fun updateNotification(status: String) {
        runCatching {
            NotificationManagerCompat.from(this).notify(
                NOTIFICATION_ID,
                buildNotification("SkyDive · $status", NOTIFICATION_TEXT)
            )
        }
    }

    private fun addGuideOverlay() {
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = 0
            alpha = 0.8f
            title = "SkyDive Guide Overlay"
        }
        val view = GuideOverlayView(this)
        windowManager.addView(view, params)
        guideView = view
        guideParams = params
    }

    private fun addBubble() {
        val size = dp(72f).toInt()
        val metrics = resources.displayMetrics
        val prefs = getSharedPreferences(PREFS_POSITION, MODE_PRIVATE)
        val defaultX = metrics.widthPixels - size - dp(8f).toInt()
        val defaultY = (metrics.heightPixels * 0.62f).toInt()
        val params = WindowManager.LayoutParams(
            size,
            size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = prefs.getInt(KEY_X, defaultX).coerceIn(0, (metrics.widthPixels - size).coerceAtLeast(0))
            y = prefs.getInt(KEY_Y, defaultY).coerceIn(0, (metrics.heightPixels - size).coerceAtLeast(0))
            title = "SkyDive Bubble"
        }
        val view = MicBubbleView(
            context = this,
            windowManager = windowManager,
            params = params,
            onTap = { scheduleSingleTap() },
            onDoubleTap = {
                cancelPendingSingleTap()
                dismissOverlay()
            },
            onDragEnd = { x, y ->
                prefs.edit().putInt(KEY_X, x).putInt(KEY_Y, y).apply()
            }
        )
        windowManager.addView(view, params)
        bubbleView = view
        bubbleParams = params
    }

    private fun addHud() {
        // Adaptive width: wraps its content (between 220dp and the screen width minus a margin).
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            // Always at the very top of the phone, over the status bar area.
            y = dp(4f).toInt()
            title = "SkyDive HUD"
        }
        val view = HudView(this).apply {
            onStop = { handleStopButton() }
            onMic = { handleSingleTap() }
            onClose = { dismissOverlay() }
            onCancel = { finishConfirmation(false) }
            onConfirm = { finishConfirmation(true) }
        }
        view.fitToScreen(resources.displayMetrics.widthPixels)
        view.showStatus(activeModeLabel, "Pronto", INITIAL_CAPTION, HudView.COLOR_IDLE)
        windowManager.addView(view, params)
        hudView = view
        hudParams = params
        lastCaption = INITIAL_CAPTION
    }

    private fun removeWindow(view: android.view.View) {
        runCatching { windowManager.removeView(view) }
    }

    private fun dp(value: Float): Float = value * resources.displayMetrics.density

    // ---------------------------------------------------------------------------------------------
    // Bubble gestures / HUD Stop
    // ---------------------------------------------------------------------------------------------

    private fun scheduleSingleTap() {
        cancelPendingSingleTap()
        val runnable = Runnable {
            singleTapRunnable = null
            handleSingleTap()
        }
        singleTapRunnable = runnable
        mainHandler.postDelayed(runnable, ViewConfiguration.getDoubleTapTimeout().toLong())
    }

    private fun cancelPendingSingleTap() {
        singleTapRunnable?.let { mainHandler.removeCallbacks(it) }
        singleTapRunnable = null
    }

    private fun handleSingleTap() {
        if (isDestroyed) return
        when (bubbleState) {
            BubbleState.LISTENING -> {
                cancelListening()
                bubbleView?.setRms(0f)
                setBubbleState(BubbleState.IDLE)
                showIdle("Ascolto annullato.")
            }

            BubbleState.THINKING -> {
                finishConfirmation(false)
                agentJob?.cancel()
                agentJob = null
                OverlayEffects.clearTransientEffects()
                setBubbleState(BubbleState.IDLE)
                showIdle("Operazione annullata.")
            }

            BubbleState.IDLE, BubbleState.ERROR, BubbleState.SPEAKING -> startListening()
        }
    }

    private fun handleStopButton() {
        if (isDestroyed) return
        cancelPendingSingleTap()
        finishConfirmation(false)
        agentJob?.cancel()
        agentJob = null
        stopSpeaking()
        cancelListening()
        bubbleView?.setRms(0f)
        OverlayEffects.clearAnnotations()
        OverlayEffects.clearTransientEffects()
        setBubbleState(BubbleState.IDLE)
        showIdle("Pronto. Tocca la bolla per parlare.")
    }

    private fun showIdle(caption: String) {
        lastCaption = caption
        hudView?.showStatus(activeModeLabel, "Pronto", caption, HudView.COLOR_IDLE)
        updateNotification("Pronto")
    }

    private fun dismissOverlay() {
        cancelPendingSingleTap()
        finishConfirmation(false)
        agentJob?.cancel()
        agentJob = null
        stopSpeaking()
        cancelListening()
        if (OverlayEffects.handler === this) {
            OverlayEffects.handler = null
        }
        stopSelf()
    }

    // ---------------------------------------------------------------------------------------------
    // Voice recognition (on-device, Italian)
    // ---------------------------------------------------------------------------------------------

    private fun startListening() {
        cancelPendingSingleTap()
        if (isDestroyed) return
        if (!Settings.canDrawOverlays(this)) {
            announceError("Manca il permesso per mostrare l'overlay. Concedilo dalla dashboard di SkyDive.")
            return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            announceError("Manca il permesso del microfono. Concedilo dalla dashboard di SkyDive.")
            return
        }

        finishConfirmation(false)
        agentJob?.cancel()
        agentJob = null
        val hadSpeech = bubbleState == BubbleState.SPEAKING || bubbleState == BubbleState.ERROR
        stopSpeaking()
        cancelListening()
        bubbleView?.setRms(0f)

        val behavior = appContainer.appPreferences.settings.value
        activeModeLabel = behavior.mode.label
        OverlayEffects.clearAnnotations()
        OverlayEffects.clearTransientEffects()

        val hint = if (behavior.mode == AgentMode.DRIVE) {
            "Parla ora in italiano: eseguirò il comando."
        } else {
            "Parla ora in italiano: ti mostrerò dove toccare."
        }
        lastCaption = hint
        setBubbleState(BubbleState.LISTENING)
        hudView?.showStatus(activeModeLabel, "Ascolto…", hint, HudView.COLOR_LISTENING)
        updateNotification("In ascolto…")

        scheduleRecording(if (hadSpeech) TTS_RELEASE_DELAY_MS else 0L)
    }

    private fun scheduleRecording(delayMs: Long) {
        cancelPendingRecordStart()
        val runnable = Runnable {
            pendingRecordStart = null
            if (isDestroyed || bubbleState != BubbleState.LISTENING) return@Runnable
            beginRecording()
        }
        if (delayMs > 0L) {
            pendingRecordStart = runnable
            mainHandler.postDelayed(runnable, delayMs)
        } else {
            runnable.run()
        }
    }

    private fun cancelPendingRecordStart() {
        pendingRecordStart?.let { mainHandler.removeCallbacks(it) }
        pendingRecordStart = null
    }

    private fun beginRecording() {
        val engine = voiceEngine
        if (engine == null) {
            announceError("Riconoscitore vocale non disponibile. Riavvia SkyDive e riprova.")
            return
        }
        if (engine.isReady) {
            awaitingEngine = false
            lastCaption = "Parla ora…"
            hudView?.showStatus(activeModeLabel, "Ascolto…", lastCaption, HudView.COLOR_LISTENING)
            if (!engine.startListening()) {
                announceError("Errore del microfono. Controlla che non sia usato da un'altra app.")
            }
            return
        }
        awaitingEngine = true
        showPreparing(engine.lastPrepareProgress)
        engine.prepare()
    }

    private fun showPreparing(percent: Int?) {
        val caption = when {
            percent == null -> "Preparo il riconoscitore vocale locale…"
            percent < 100 -> "Scarico il modello vocale… $percent%"
            else -> "Installo il modello vocale…"
        }
        lastCaption = caption
        hudView?.showStatus(activeModeLabel, "Preparo…", caption, HudView.COLOR_THINKING)
    }

    /** Ends the current command without closing the model, so the next tap is ready at once. */
    private fun cancelListening() {
        cancelPendingRecordStart()
        awaitingEngine = false
        voiceEngine?.cancelListening()
    }

    private fun announceError(message: String) {
        cancelListening()
        bubbleView?.setRms(0f)
        speak(message, isError = true)
    }

    private val voiceListener = object : VoiceEngine.Listener {
        override fun onPrepareProgress(percent: Int?) {
            if (bubbleState == BubbleState.LISTENING && awaitingEngine) {
                showPreparing(percent)
            }
        }

        override fun onPrepared() {
            if (isDestroyed) return
            if (bubbleState == BubbleState.LISTENING && awaitingEngine) {
                awaitingEngine = false
                lastCaption = "Parla ora…"
                hudView?.showStatus(activeModeLabel, "Ascolto…", lastCaption, HudView.COLOR_LISTENING)
                updateNotification("In ascolto…")
                if (voiceEngine?.startListening() != true) {
                    announceError("Errore del microfono. Controlla che non sia usato da un'altra app.")
                }
            }
        }

        override fun onPrepareError(message: String) {
            if (bubbleState == BubbleState.LISTENING && awaitingEngine) {
                announceError(message)
            }
        }

        override fun onPartialResult(text: String) {
            if (bubbleState != BubbleState.LISTENING || awaitingEngine) return
            lastCaption = text
            hudView?.showStatus(activeModeLabel, "Ascolto…", text, HudView.COLOR_LISTENING)
        }

        override fun onLevel(level: Float) {
            if (bubbleState == BubbleState.LISTENING) {
                bubbleView?.setRms(level)
            }
        }

        override fun onFinalResult(text: String) {
            if (bubbleState != BubbleState.LISTENING) return
            bubbleView?.setRms(0f)
            startAgent(text)
        }

        override fun onNoSpeech() {
            if (bubbleState == BubbleState.LISTENING) {
                announceError("Non ho sentito nessun comando. Tocca la bolla e riprova.")
            }
        }

        override fun onListenError(message: String) {
            if (bubbleState == BubbleState.LISTENING) {
                announceError(message)
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Agent execution
    // ---------------------------------------------------------------------------------------------

    private fun startAgent(command: String) {
        finishConfirmation(false)
        OverlayEffects.clearAnnotations()
        OverlayEffects.clearTransientEffects()

        val behavior = appContainer.appPreferences.settings.value
        activeModeLabel = behavior.mode.label
        setBubbleState(BubbleState.THINKING)
        lastCaption = "\"$command\""
        hudView?.showStatus(activeModeLabel, "Ragiono…", lastCaption, HudView.COLOR_THINKING)
        updateNotification("Sto pensando…")

        agentJob?.cancel()
        agentJob = scope.launch {
            val outcome = agent.execute(
                command = command,
                mode = behavior.mode,
                speed = behavior.actionSpeed,
                engine = behavior.engine,
                thinkingMode = behavior.thinkingMode,
                onStage = { stage ->
                    if (isActive && bubbleState == BubbleState.THINKING) {
                        hudView?.showStatus(activeModeLabel, stage, null, HudView.COLOR_THINKING)
                        updateNotification(stage)
                    }
                }
            )
            if (!isActive) return@launch
            agentJob = null
            speak(outcome.spokenText, isError = !outcome.success)
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Text to speech
    // ---------------------------------------------------------------------------------------------

    private fun initTts() {
        try {
            val engine = TextToSpeech(this) { status ->
                mainHandler.post {
                    if (isDestroyed) return@post
                    if (status == TextToSpeech.SUCCESS) {
                        val speech = tts
                        if (speech != null) {
                            val locale = Locale.getDefault()
                            val result = runCatching { speech.setLanguage(locale) }
                                .getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)
                            if (result == TextToSpeech.LANG_MISSING_DATA ||
                                result == TextToSpeech.LANG_NOT_SUPPORTED
                            ) {
                                val fallback = if (locale.language == "it") Locale.US else Locale.ITALIAN
                                runCatching { speech.setLanguage(fallback) }
                            }
                            runCatching { speech.setSpeechRate(1.06f) }
                            ttsReady = true
                            val pending = pendingSpeech
                            pendingSpeech = null
                            if (pending != null) speakNow(pending)
                        }
                    } else {
                        ttsReady = false
                        ttsFailed = true
                        pendingSpeech = null
                        if (bubbleState == BubbleState.SPEAKING || bubbleState == BubbleState.ERROR) {
                            onSpeechFinished()
                        }
                    }
                }
            }
            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) = Unit

                override fun onDone(utteranceId: String?) {
                    mainHandler.post {
                        if (utteranceId != null && utteranceId == currentUtteranceId) {
                            onSpeechFinished()
                        }
                    }
                }

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    mainHandler.post {
                        if (utteranceId != null && utteranceId == currentUtteranceId) {
                            onSpeechFinished()
                        }
                    }
                }

                override fun onError(utteranceId: String?, errorCode: Int) {
                    mainHandler.post {
                        if (utteranceId != null && utteranceId == currentUtteranceId) {
                            onSpeechFinished()
                        }
                    }
                }
            })
            tts = engine
        } catch (e: Exception) {
            ttsFailed = true
            tts = null
        }
    }

    private fun speak(text: String, isError: Boolean = false) {
        val clean = sanitizeForSpeech(text).ifBlank { "Fatto." }.take(1500)
        lastCaption = clean
        setBubbleState(if (isError) BubbleState.ERROR else BubbleState.SPEAKING)
        hudView?.showStatus(
            activeModeLabel,
            if (isError) "Errore" else "Rispondo…",
            clean,
            if (isError) HudView.COLOR_ERROR else HudView.COLOR_SPEAKING
        )
        updateNotification(if (isError) "Errore" else "Rispondo…")

        val engine = tts
        when {
            engine != null && ttsReady -> speakNow(clean)
            ttsFailed -> mainHandler.postDelayed({
                if (bubbleState == BubbleState.SPEAKING || bubbleState == BubbleState.ERROR) {
                    onSpeechFinished()
                }
            }, 1600L)

            else -> pendingSpeech = clean
        }
    }

    private fun speakNow(text: String) {
        val engine = tts ?: return
        val utteranceId = "skydive_${++ttsSequence}_${SystemClock.uptimeMillis()}"
        currentUtteranceId = utteranceId
        val result = runCatching {
            engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
        }.getOrDefault(TextToSpeech.ERROR)
        if (result == TextToSpeech.ERROR) {
            mainHandler.post {
                if (currentUtteranceId == utteranceId) onSpeechFinished()
            }
        }
    }

    private fun stopSpeaking() {
        pendingSpeech = null
        currentUtteranceId = null
        runCatching { tts?.stop() }
    }

    private fun onSpeechFinished() {
        currentUtteranceId = null
        if (bubbleState == BubbleState.SPEAKING || bubbleState == BubbleState.ERROR) {
            setBubbleState(BubbleState.IDLE)
            hudView?.showStatus(activeModeLabel, "Pronto", null, HudView.COLOR_IDLE)
            updateNotification("Pronto")
        }
    }

    private fun sanitizeForSpeech(text: String): String =
        text.replace(CODE_BLOCK_REGEX, " ")
            .replace(MD_LINK_REGEX, "$1")
            .replace(MD_CHARS_REGEX, " ")
            .replace(LIST_PREFIX_REGEX, "")
            .replace(WHITESPACE_REGEX, " ")
            .trim()

    // ---------------------------------------------------------------------------------------------
    // OverlayHandler (called by the agent and accessibility engine)
    // ---------------------------------------------------------------------------------------------

    override suspend fun movePointer(x: Float, y: Float) {
        val view = guideView ?: return
        val duration = appContainer.appPreferences.settings.value.actionSpeed.pointerMs
        withContext(Dispatchers.Main.immediate) {
            view.movePointerTo(x, y, duration)
        }
    }

    override fun ripple(x: Float, y: Float) {
        mainHandler.post { if (!isDestroyed) guideView?.showRipple(x, y) }
    }

    override fun showAnnotations(annotations: List<InkAnnotation>) {
        mainHandler.post { if (!isDestroyed) guideView?.addAnnotations(annotations) }
    }

    override fun clearAnnotations() {
        mainHandler.post { if (!isDestroyed) guideView?.clearAnnotations() }
    }

    override fun clearTransientEffects() {
        mainHandler.post { if (!isDestroyed) guideView?.clearTransientEffects() }
    }

    override fun updateCaption(caption: String) {
        val clean = caption.take(300)
        lastCaption = clean
        mainHandler.post {
            if (isDestroyed || confirmContinuation != null) return@post
            hudView?.setCaption(clean)
        }
    }

    override suspend fun confirmAction(prompt: String): Boolean {
        return suspendCancellableCoroutine { continuation ->
            mainHandler.post {
                if (isDestroyed) {
                    if (continuation.isActive) continuation.resume(false)
                    return@post
                }
                finishConfirmation(false)
                confirmContinuation = continuation
                hudView?.showConfirmation(prompt)
                updateNotification("Conferma richiesta")
                val timeout = Runnable { finishConfirmation(false) }
                confirmTimeout = timeout
                mainHandler.postDelayed(timeout, CONFIRM_TIMEOUT_MS)
                continuation.invokeOnCancellation {
                    mainHandler.post {
                        if (confirmContinuation === continuation) {
                            finishConfirmation(false)
                        }
                    }
                }
            }
        }
    }

    private fun finishConfirmation(approved: Boolean) {
        confirmTimeout?.let { mainHandler.removeCallbacks(it) }
        confirmTimeout = null
        val continuation = confirmContinuation ?: return
        confirmContinuation = null
        hudView?.hideConfirmation()
        if (continuation.isActive) continuation.resume(approved)
    }

    private fun setBubbleState(state: BubbleState) {
        bubbleState = state
        bubbleView?.setState(state)
    }

    companion object {
        private const val CHANNEL_ID = "skydive_overlay"
        private const val NOTIFICATION_ID = 4107
        private const val ACTION_START = "com.skydive.assistant.action.START_OVERLAY"
        private const val ACTION_STOP = "com.skydive.assistant.action.STOP_OVERLAY"
        private const val ACTION_RUN_TASK = "com.skydive.assistant.action.RUN_SCHEDULED_TASK"
        private const val EXTRA_SCHEDULED_COMMAND = "task_command"
        private const val PREFS_POSITION = "skydive_overlay_position"
        private const val KEY_X = "bubble_x"
        private const val KEY_Y = "bubble_y"
        private const val NOTIFICATION_TEXT = "Tocca la bolla per parlare. Doppio tocco per chiudere."
        private const val INITIAL_CAPTION = "Chiedi a Skydive: tocca il microfono e parla."
        private const val CONFIRM_TIMEOUT_MS = 10_000L
        private const val TTS_RELEASE_DELAY_MS = 350L

        private val CODE_BLOCK_REGEX = Regex("```[\\s\\S]*?```")
        private val MD_LINK_REGEX = Regex("\\[([^]]+)]\\([^)]*\\)")
        private val MD_CHARS_REGEX = Regex("[*_#`>~|]")
        private val LIST_PREFIX_REGEX = Regex("(?m)^\\s*[-•]\\s+")
        private val WHITESPACE_REGEX = Regex("\\s+")

        private val runningState = MutableStateFlow(false)
        val running: StateFlow<Boolean> = runningState.asStateFlow()

        fun start(context: Context) {
            val intent = Intent(context, FloatingMicService::class.java).setAction(ACTION_START)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, FloatingMicService::class.java))
        }

        /** Starts the overlay and immediately runs a command that was scheduled earlier. */
        fun startTask(context: Context, command: String) {
            val intent = Intent(context, FloatingMicService::class.java)
                .setAction(ACTION_RUN_TASK)
                .putExtra(EXTRA_SCHEDULED_COMMAND, command)
            ContextCompat.startForegroundService(context, intent)
        }
    }
}
