package com.skydive.assistant.agent

import android.content.Context
import com.skydive.assistant.accessibility.SkyDiveAccessibilityService
import com.skydive.assistant.accessibility.UiSnapshot
import com.skydive.assistant.appContainer
import com.skydive.assistant.control.DeviceController
import com.skydive.assistant.control.ToolResult
import com.skydive.assistant.data.ActionLogEntry
import com.skydive.assistant.data.AgentConfig
import com.skydive.assistant.data.AgentEngine
import com.skydive.assistant.data.AgentMode
import com.skydive.assistant.data.ActionSpeed
import com.skydive.assistant.data.ThinkingMode
import com.skydive.assistant.data.HistoryRepository
import com.skydive.assistant.data.ScheduledTask
import com.skydive.assistant.data.SecureSettings
import com.skydive.assistant.schedule.ScheduledTaskScheduler
import com.skydive.assistant.decision.LocalAgentRunner
import com.skydive.assistant.decision.LocalDecisionEngine
import com.skydive.assistant.decision.LocalDecisionException
import com.skydive.assistant.overlay.InkAnnotation
import com.skydive.assistant.overlay.OverlayEffects
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * SkyDive's agent loop. One voice command becomes a bounded sequence of:
 * read the UI snapshot -> ask the LLM with function calling -> execute one real action ->
 * verify the new UI snapshot -> repeat -> speak and store the final answer.
 */
class SkyDiveAgent(
    context: Context,
    private val secureSettings: SecureSettings,
    private val historyRepository: HistoryRepository
) {
    private val appContext = context.applicationContext
    private val deviceController = DeviceController(context)
    private val client = OpenAiClient()
    private val localEngine = LocalDecisionEngine(context)
    private val localRunner = LocalAgentRunner(context, deviceController, localEngine)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    /** Loads the local decision model in the background when it is already installed. */
    fun warmUpLocalIfInstalled() {
        if (localEngine.isReady || !localEngine.isModelInstalled) return
        scope.launch { runCatching { localEngine.prepare() } }
    }

    fun shutdown() {
        scope.cancel()
        localEngine.shutdown()
    }

    suspend fun execute(
        command: String,
        mode: AgentMode,
        speed: ActionSpeed,
        engine: AgentEngine = AgentEngine.API,
        thinkingMode: ThinkingMode = ThinkingMode.ON,
        onStage: (String) -> Unit = {}
    ): AgentOutcome {
        val cleanCommand = command.trim()
        val actions = ArrayList<ActionLogEntry>()
        if (cleanCommand.isEmpty()) {
            return AgentOutcome(false, "Non ho ricevuto nessun comando.", emptyList())
        }

        if (engine == AgentEngine.LOCAL) {
            return try {
                val result = localRunner.run(cleanCommand, mode, speed, actions, onStage)
                saveHistory(cleanCommand, result.message, result.success, mode, actions)
                AgentOutcome(result.success, result.message, actions.toList())
            } catch (ce: CancellationException) {
                withContext(NonCancellable) {
                    saveHistory(cleanCommand, "Esecuzione interrotta.", false, mode, actions)
                }
                throw ce
            } catch (e: Exception) {
                val message = userMessageFor(e)
                withContext(NonCancellable) {
                    saveHistory(cleanCommand, message, false, mode, actions)
                }
                AgentOutcome(false, message, actions.toList())
            }
        }

        val config = secureSettings.load()
        if (!config.isConfigured) {
            val message = "Non hai ancora configurato la API Key. Apri SkyDive e inseriscila nelle impostazioni."
            saveHistory(cleanCommand, message, false, mode, actions)
            return AgentOutcome(false, message, emptyList())
        }

        if (SkyDiveAccessibilityService.current() == null) {
            val message = "Il servizio di Accessibilità non è attivo. Aprilo dalle impostazioni di SkyDive e riattivalo."
            saveHistory(cleanCommand, message, false, mode, actions)
            return AgentOutcome(false, message, emptyList())
        }

        return try {
            val answer = runAgentLoop(cleanCommand, mode, speed, config, thinkingMode, actions, onStage)
            saveHistory(cleanCommand, answer, true, mode, actions)
            AgentOutcome(true, answer, actions.toList())
        } catch (ce: CancellationException) {
            withContext(NonCancellable) {
                saveHistory(cleanCommand, "Esecuzione interrotta.", false, mode, actions)
            }
            throw ce
        } catch (e: Exception) {
            val message = userMessageFor(e)
            withContext(NonCancellable) {
                saveHistory(cleanCommand, message, false, mode, actions)
            }
            AgentOutcome(false, message, actions.toList())
        }
    }

    private suspend fun runAgentLoop(
        command: String,
        mode: AgentMode,
        speed: ActionSpeed,
        config: AgentConfig,
        thinkingMode: ThinkingMode,
        actions: MutableList<ActionLogEntry>,
        onStage: (String) -> Unit
    ): String {
        onStage("Leggo la schermata…")
        val initialUi = captureSnapshot()
            ?: throw LlmException("Il servizio di Accessibilità non è disponibile.")

        val messages = ArrayList<JsonObject>()
        messages += buildJsonObject {
            put("role", "system")
            put("content", ToolDefinitions.systemPrompt(mode, thinkingMode == ThinkingMode.ON))
        }
        messages += buildJsonObject {
            put("role", "user")
            put("content", buildString {
                append("Comando vocale dell'utente: \"")
                append(command)
                append("\"\n\nIstantanea della schermata corrente (current_ui):\n")
                append(initialUi.toJson().toString())
            })
        }

        val tools = ToolDefinitions.toolsForMode(mode)

        // No fixed step limit: the loop runs until the model returns a final answer or the user
        // stops the command from the HUD.
        var step = 0
        while (true) {
            onStage(if (step == 0) "Ragiono sul comando…" else "Passo ${step + 1}…")
            val response = client.chat(config, messages, tools)
            messages += response.toAssistantMessage()

            if (response.toolCalls.isEmpty()) {
                val answer = response.content.trim()
                if (answer.isNotEmpty()) return answer
                throw LlmException("Il modello non ha restituito una risposta.")
            }

            for (call in response.toolCalls) {
                val stepNumber = actions.size + 1
                val result = executeToolSafely(call, mode, stepNumber, actions, onStage)
                val settle = (result.settleMs * speed.delayFactor).toLong().coerceAtLeast(0L)
                if (settle > 0L) delay(settle)

                onStage("Verifico la schermata…")
                val ui = captureSnapshot()
                val toolContent = buildJsonObject {
                    put("ok", result.ok)
                    put("message", result.message)
                    result.extra?.forEach { (key, value) -> put(key, value) }
                    if (ui != null) {
                        put("current_ui", ui.toJson())
                    } else {
                        put("current_ui", JsonNull)
                    }
                }.toString()
                messages += buildJsonObject {
                    put("role", "tool")
                    put("tool_call_id", call.id)
                    put("content", toolContent)
                }
            }
            step += 1
        }
    }

    private suspend fun executeToolSafely(
        call: LlmToolCall,
        mode: AgentMode,
        step: Int,
        actions: MutableList<ActionLogEntry>,
        onStage: (String) -> Unit
    ): ToolResult {
        val args = runCatching {
            json.parseToJsonElement(call.arguments.ifBlank { "{}" }) as? JsonObject
        }.getOrNull()
        if (args == null) {
            val result = ToolResult(false, "Argomenti non validi per ${call.name}.")
            actions += ActionLogEntry(step, call.name, call.arguments.take(160), false, result.message)
            return result
        }

        val inputSummary = summarizeInput(args)
        val safetyPrompt = SafetyPolicy.requiresConfirmation(call.name, args)
        if (safetyPrompt != null) {
            onStage("Attendo la tua conferma…")
            OverlayEffects.updateCaption(safetyPrompt)
            val approved = OverlayEffects.confirmAction(safetyPrompt)
            if (!approved) {
                val result = ToolResult(
                    ok = false,
                    message = "Azione annullata dall'utente o conferma scaduta.",
                    settleMs = 120L
                )
                onStage("Conferma annullata.")
                OverlayEffects.updateCaption("Azione annullata.")
                actions += ActionLogEntry(step, call.name, inputSummary, false, result.message)
                return result
            }
            OverlayEffects.updateCaption("Eseguo ${toolLabel(call.name)}…")
            onStage("Confermato, eseguo…")
        }

        val result = try {
            onStage("Eseguo: ${toolLabel(call.name)}…")
            executeTool(call.name, args, mode)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            ToolResult(
                ok = false,
                message = "Errore durante ${call.name}: ${e.message ?: e.javaClass.simpleName}",
                settleMs = 150L
            )
        }
        val loggedInput = if (call.name == "type_text" &&
            !result.ok &&
            result.message.contains("password", ignoreCase = true)
        ) {
            "{\"text\":\"[testo redatto: campo password]\"}"
        } else {
            inputSummary
        }
        actions += ActionLogEntry(step, call.name, loggedInput, result.ok, result.message)
        return result
    }

    private suspend fun executeTool(name: String, args: JsonObject, mode: AgentMode): ToolResult {
        val service = SkyDiveAccessibilityService.current()
            ?: return ToolResult(false, "Servizio di Accessibilità non attivo.")

        return when (name) {
            "open_app" -> {
                driveOnly(mode)?.let { return it }
                val appName = args.stringArg("app_name")
                    ?: return ToolResult(false, "Parametro app_name mancante.")
                service.openApp(appName)
            }

            "click" -> {
                driveOnly(mode)?.let { return it }
                val text = args.stringArg("text")?.trim()
                val x = args.intArg("x")
                val y = args.intArg("y")
                when {
                    !text.isNullOrBlank() -> service.clickByText(text)
                    x != null && y != null -> service.clickAt(x, y)
                    x != null || y != null -> ToolResult(false, "Servono sia x sia y per cliccare con le coordinate.")
                    else -> ToolResult(false, "Specifica text oppure x e y.")
                }
            }

            "long_press" -> {
                driveOnly(mode)?.let { return it }
                val text = args.stringArg("text")?.trim()
                val x = args.intArg("x")
                val y = args.intArg("y")
                val hold = (args.intArg("duration_ms") ?: 700).coerceIn(500, 3000)
                when {
                    !text.isNullOrBlank() -> service.longPressByText(text, hold)
                    x != null && y != null -> service.longPressAt(x, y, hold)
                    x != null || y != null -> ToolResult(false, "Servono sia x sia y per la pressione lunga.")
                    else -> ToolResult(false, "Specifica text oppure x e y.")
                }
            }

            "scroll" -> {
                driveOnly(mode)?.let { return it }
                val direction = args.stringArg("direction")
                    ?: return ToolResult(false, "Parametro direction mancante (up, down, left, right).")
                service.scroll(direction)
            }

            "type_text" -> {
                driveOnly(mode)?.let { return it }
                val text = args.stringArg("text")
                    ?: return ToolResult(false, "Parametro text mancante.")
                service.typeText(text)
            }

            "press_back" -> {
                driveOnly(mode)?.let { return it }
                service.pressBack()
            }

            "press_home" -> {
                driveOnly(mode)?.let { return it }
                service.pressHome()
            }

            "open_notifications" -> {
                driveOnly(mode)?.let { return it }
                service.openNotifications()
            }

            "set_flashlight" -> {
                driveOnly(mode)?.let { return it }
                val enabled = args.boolArg("enabled")
                    ?: return ToolResult(false, "Parametro enabled mancante (true o false).")
                deviceController.setFlashlight(enabled)
            }

            "get_battery" -> deviceController.batteryStatus()

            "get_location" -> deviceController.currentLocation()

            "annotate_screen" -> {
                val x = args.intArg("x")
                val y = args.intArg("y")
                if (x == null || y == null || x < 0 || y < 0) {
                    return ToolResult(false, "Coordinate x e y non valide per l'indicazione.")
                }
                val label = args.stringArg("label")?.trim()?.take(48).orEmpty()
                OverlayEffects.showAnnotations(listOf(InkAnnotation(x.toFloat(), y.toFloat(), label)))
                ToolResult(
                    ok = true,
                    message = if (label.isBlank()) {
                        "Indicazione mostrata a ($x, $y)."
                    } else {
                        "Indicazione \"$label\" mostrata a ($x, $y)."
                    },
                    settleMs = 120L
                )
            }

            "clear_annotations" -> {
                OverlayEffects.clearAnnotations()
                ToolResult(true, "Indicazioni rimosse dallo schermo.", settleMs = 80L)
            }

            "schedule_task" -> {
                driveOnly(mode)?.let { return it }
                val taskCommand = args.stringArg("command")?.trim()
                    ?: return ToolResult(false, "Parametro command mancante.")
                val delayMinutes = args.intArg("delay_minutes")
                val time = args.stringArg("time")?.trim()
                val now = System.currentTimeMillis()
                val triggerAt: Long? = when {
                    delayMinutes != null && delayMinutes > 0 -> now + delayMinutes * 60_000L
                    !time.isNullOrBlank() -> nextOccurrenceMillis(time, now)
                    else -> return ToolResult(false, "Specifica delay_minutes oppure time (HH:MM).")
                }
                if (triggerAt == null) {
                    return ToolResult(false, "Orario non valido: usa il formato 24 ore HH:MM.")
                }
                val task = ScheduledTask(
                    id = UUID.randomUUID().toString(),
                    command = taskCommand,
                    triggerAt = triggerAt
                )
                appContext.appContainer.scheduledTaskStore.add(task)
                ScheduledTaskScheduler.schedule(appContext, task)
                ToolResult(
                    ok = true,
                    message = "Task programmato: \"$taskCommand\" il ${formatTrigger(triggerAt)}.",
                    settleMs = 100L
                )
            }

            else -> ToolResult(false, "Strumento sconosciuto: $name.")
        }
    }

    private fun driveOnly(mode: AgentMode): ToolResult? =
        if (mode == AgentMode.GUIDE) {
            ToolResult(
                false,
                "Sei in modalità Guida: non posso toccare, scrivere o aprire app. " +
                    "Posso solo rispondere e mostrarti dove toccare."
            )
        } else {
            null
        }

    private suspend fun captureSnapshot(): UiSnapshot? = withContext(Dispatchers.Main.immediate) {
        SkyDiveAccessibilityService.current()?.captureUiSnapshot()
    }

    private fun LlmResponse.toAssistantMessage(): JsonObject = buildJsonObject {
        put("role", "assistant")
        if (content.isNotBlank()) put("content", content) else put("content", JsonNull)
        if (toolCalls.isNotEmpty()) {
            put("tool_calls", buildJsonArray {
                toolCalls.forEach { call ->
                    add(buildJsonObject {
                        put("id", call.id)
                        put("type", "function")
                        put("function", buildJsonObject {
                            put("name", call.name)
                            put("arguments", call.arguments)
                        })
                    })
                }
            })
        }
    }

    private fun JsonObject.stringArg(name: String): String? {
        val primitive = this[name] as? JsonPrimitive ?: return null
        if (primitive is JsonNull) return null
        return primitive.contentOrNull?.takeIf { it.isNotBlank() }
    }

    private fun JsonObject.intArg(name: String): Int? {
        val primitive = this[name] as? JsonPrimitive ?: return null
        if (primitive is JsonNull) return null
        val raw = primitive.contentOrNull ?: return null
        return raw.toIntOrNull() ?: raw.toDoubleOrNull()?.toInt()
    }

    private fun JsonObject.boolArg(name: String): Boolean? {
        val primitive = this[name] as? JsonPrimitive ?: return null
        if (primitive is JsonNull) return null
        return when (primitive.contentOrNull?.lowercase(Locale.ROOT)) {
            "true" -> true
            "false" -> false
            else -> null
        }
    }

    private fun summarizeInput(args: JsonObject): String {
        val raw = args.toString()
        return if (raw.length > 160) raw.take(157) + "…" else raw
    }

    private fun toolLabel(name: String): String = when (name) {
        "open_app" -> "apertura app"
        "click" -> "tocco"
        "long_press" -> "pressione lunga"
        "scroll" -> "scorrimento"
        "type_text" -> "scrittura"
        "press_back" -> "Indietro"
        "press_home" -> "Home"
        "open_notifications" -> "notifiche"
        "set_flashlight" -> "torcia"
        "get_battery" -> "batteria"
        "get_location" -> "posizione"
        "annotate_screen" -> "indicazione"
        "clear_annotations" -> "pulizia indicazioni"
        "schedule_task" -> "programmazione task"
        else -> name
    }

    /** Parses "HH:MM" (24h) and returns the next occurrence today or tomorrow, or null if invalid. */
    private fun nextOccurrenceMillis(time: String, now: Long): Long? {
        val parts = time.trim().split(":")
        if (parts.size != 2) return null
        val hour = parts[0].toIntOrNull() ?: return null
        val minute = parts[1].toIntOrNull() ?: return null
        if (hour !in 0..23 || minute !in 0..59) return null
        val calendar = Calendar.getInstance().apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            if (timeInMillis <= now) add(Calendar.DAY_OF_YEAR, 1)
        }
        return calendar.timeInMillis
    }

    private fun formatTrigger(triggerAt: Long): String = runCatching {
        val now = System.currentTimeMillis()
        val sameDay = runCatching {
            val a = Calendar.getInstance().apply { timeInMillis = now }
            val b = Calendar.getInstance().apply { timeInMillis = triggerAt }
            a.get(Calendar.YEAR) == b.get(Calendar.YEAR) &&
                a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)
        }.getOrDefault(true)
        val pattern = if (sameDay) "'alle' HH:mm" else "d MMM 'alle' HH:mm"
        SimpleDateFormat(pattern, Locale.ITALIAN).format(Date(triggerAt))
    }.getOrDefault("all'orario indicato")

    private fun userMessageFor(e: Exception): String = when (e) {
        is LocalDecisionException -> e.message ?: "Errore del modello decisionale locale."
        is LlmException -> e.message ?: "Errore dal servizio AI."
        is SecurityException -> "Permesso mancante: ${e.message ?: "controlla i permessi di SkyDive."}"
        else -> "Si è verificato un errore: ${e.message ?: e.javaClass.simpleName}"
    }.take(300)

    private fun saveHistory(
        command: String,
        response: String,
        success: Boolean,
        mode: AgentMode,
        actions: List<ActionLogEntry>
    ) {
        historyRepository.add(
            command = command.take(300),
            response = response.take(1200),
            success = success,
            mode = mode.label,
            actions = actions.toList()
        )
    }

}
