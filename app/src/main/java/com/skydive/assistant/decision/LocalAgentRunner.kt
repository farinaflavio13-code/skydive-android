package com.skydive.assistant.decision

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Rect
import android.os.Build
import com.skydive.assistant.accessibility.SkyDiveAccessibilityService
import com.skydive.assistant.accessibility.UiNode
import com.skydive.assistant.accessibility.UiSnapshot
import com.skydive.assistant.agent.SafetyPolicy
import com.skydive.assistant.control.DeviceController
import com.skydive.assistant.control.ToolResult
import com.skydive.assistant.data.ActionLogEntry
import com.skydive.assistant.data.ActionSpeed
import com.skydive.assistant.data.AgentMode
import com.skydive.assistant.overlay.InkAnnotation
import com.skydive.assistant.overlay.OverlayEffects
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs
import kotlin.math.min

/**
 * Executes a voice command with the local decision model, without any API key or network.
 *
 * Flow: the model classifies the command into one action, then the arguments are taken from the
 * command text (app name, text to type, scroll direction) or chosen by the model among the
 * elements visible on screen / the installed apps. Every action is executed through the same
 * accessibility service, device controller, safety confirmation and history used by the API agent.
 * Free-form questions are not supported by a decision model and get a clear Italian message.
 */
class LocalAgentRunner(
    context: Context,
    private val deviceController: DeviceController,
    private val localEngine: LocalDecisionEngine
) {
    private val appContext = context.applicationContext
    private val mainContext = Dispatchers.Main.immediate

    data class Result(val success: Boolean, val message: String)

    private enum class LocalIntent(val key: String) {
        OPEN_APP("apri_app"),
        TAP("tocca"),
        LONG_PRESS("premi_a_lungo"),
        SCROLL("scorri"),
        TYPE("scrivi"),
        BACK("indietro"),
        HOME("home"),
        NOTIFICATIONS("notifiche"),
        TORCH_ON("torcia_on"),
        TORCH_OFF("torcia_off"),
        BATTERY("batteria"),
        LOCATION("posizione"),
        ANSWER("rispondi"),
        NOT_UNDERSTOOD("");

        companion object {
            fun fromKey(key: String): LocalIntent? = entries.firstOrNull { it.key == key }
        }
    }

    private data class ElementCandidate(
        val label: String,
        val description: String,
        val bounds: Rect,
        val interactive: Boolean,
        val top: Int,
        val left: Int
    ) {
        val centerX: Float get() = bounds.exactCenterX()
        val centerY: Float get() = bounds.exactCenterY()
    }

    private data class AppEntry(
        val label: String,
        val packageName: String,
        val hint: String
    ) {
        val description: String
            get() = buildString {
                append("App installata «").append(label).append("».")
                if (hint.isNotBlank()) {
                    append(' ')
                    append(hint.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString() })
                    append('.')
                }
            }
    }

    suspend fun run(
        command: String,
        mode: AgentMode,
        speed: ActionSpeed,
        actions: MutableList<ActionLogEntry>,
        onStage: (String) -> Unit
    ): Result = withContext(Dispatchers.Default) {
        // Support compound commands like "apri chrome e cerca last Christmas": split on "e"
        // and execute each part in sequence with the same local model.
        val parts = command.split(Regex("\\s+e\\s+", RegexOption.IGNORE_CASE))
            .map { it.trim() }
            .filter { it.isNotBlank() }
        if (parts.size > 1) {
            var last = Result(true, "")
            for ((index, part) in parts.withIndex()) {
                if (index > 0) delay(1000L)
                last = runSingle(part, mode, speed, actions, onStage)
                if (!last.success) break
            }
            return@withContext last
        }
        return@withContext runSingle(command, mode, speed, actions, onStage)
    }

    private suspend fun runSingle(
        command: String,
        mode: AgentMode,
        speed: ActionSpeed,
        actions: MutableList<ActionLogEntry>,
        onStage: (String) -> Unit
    ): Result = withContext(Dispatchers.Default) {
        val stage: suspend (String) -> Unit = { text -> withContext(mainContext) { onStage(text) } }
        val service = SkyDiveAccessibilityService.current()
            ?: return@withContext Result(
                false,
                "Il servizio di Accessibilità non è attivo. Aprilo dalle impostazioni di SkyDive e riattivalo."
            )

        try {
            localEngine.prepare { percent ->
                when {
                    percent == null -> stage("Carico il modello decisionale locale…")
                    percent < 100 -> stage("Scarico il modello decisionale… $percent%")
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: LocalDecisionException) {
            return@withContext Result(false, e.message ?: DEFAULT_ENGINE_ERROR)
        }

        val normalized = normalizeText(command)
        if (isCameraShotCommand(normalized)) {
            return@withContext try {
                cameraShotCommand(mode, normalized, speed, actions, stage, service)
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                Result(false, "Errore durante lo scatto: ${e.message ?: e.javaClass.simpleName}.")
            }
        }
        val intent = try {
            resolveIntent(command, normalized, stage)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: LocalDecisionException) {
            return@withContext Result(false, e.message ?: DEFAULT_ENGINE_ERROR)
        }

        try {
            when (intent) {
                LocalIntent.NOT_UNDERSTOOD -> Result(false, NOT_UNDERSTOOD_MESSAGE)
                LocalIntent.ANSWER -> Result(false, ANSWER_MESSAGE)
                LocalIntent.BATTERY -> {
                    stage("Leggo la batteria…")
                    val result = deviceController.batteryStatus()
                    log(actions, "get_battery", "{}", result)
                    Result(result.ok, result.message)
                }

                LocalIntent.LOCATION -> {
                    stage("Cerco la posizione…")
                    val result = deviceController.currentLocation()
                    log(actions, "get_location", "{}", result)
                    Result(result.ok, result.message)
                }

                LocalIntent.TORCH_ON, LocalIntent.TORCH_OFF -> {
                    if (mode == AgentMode.GUIDE) return@withContext Result(false, GUIDE_REFUSAL)
                    val enabled = intent == LocalIntent.TORCH_ON
                    stage(if (enabled) "Accendo la torcia…" else "Spengo la torcia…")
                    val result = deviceController.setFlashlight(enabled)
                    waitSettle(result, speed)
                    log(actions, "set_flashlight", "{\"enabled\":$enabled}", result)
                    Result(result.ok, result.message)
                }

                LocalIntent.BACK -> driveAction(
                    mode, speed, stage, actions, "press_back", "{}", "Torno indietro…"
                ) { service.pressBack() }

                LocalIntent.HOME -> driveAction(
                    mode, speed, stage, actions, "press_home", "{}", "Torno alla Home…"
                ) { service.pressHome() }

                LocalIntent.NOTIFICATIONS -> driveAction(
                    mode, speed, stage, actions, "open_notifications", "{}", "Apro le notifiche…"
                ) { service.openNotifications() }

                LocalIntent.SCROLL -> scrollCommand(command, normalized, mode, speed, actions, stage, service)

                LocalIntent.TYPE -> typeCommand(command, mode, speed, actions, stage, service)

                LocalIntent.OPEN_APP -> openAppCommand(command, mode, speed, actions, stage, service)

                LocalIntent.TAP, LocalIntent.LONG_PRESS -> handleElementCommand(
                    command = command,
                    normalizedCommand = normalized,
                    longPress = intent == LocalIntent.LONG_PRESS,
                    mode = mode,
                    speed = speed,
                    actions = actions,
                    stage = stage,
                    service = service
                )
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: LocalDecisionException) {
            Result(false, e.message ?: DEFAULT_ENGINE_ERROR)
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Intent
    // ---------------------------------------------------------------------------------------------

    private suspend fun resolveIntent(
        command: String,
        normalized: String,
        stage: suspend (String) -> Unit
    ): LocalIntent {
        if (containsPhrase(normalized, "a lungo", "tieni premuto", "tienilo premuto", "premi premuto", "tocco lungo", "long press")) {
            return LocalIntent.LONG_PRESS
        }
        stage("Analizzo il comando…")
        val result = localEngine.evaluate(LocalDecisionQuestions.intentQuestion(), command)
        val selected = LocalIntent.fromKey(result.selectedKey)
        if (selected == LocalIntent.ANSWER) return LocalIntent.ANSWER
        if (selected != null &&
            selected != LocalIntent.NOT_UNDERSTOOD &&
            result.confidence >= LocalDecisionQuestions.INTENT_MIN_CONFIDENCE
        ) {
            return selected
        }
        return keywordIntent(normalized) ?: LocalIntent.NOT_UNDERSTOOD
    }

    private fun keywordIntent(normalized: String): LocalIntent? {
        val tokens = normalized.split(' ').filter { it.isNotBlank() }
        fun has(vararg words: String) = tokens.any { it in words }
        fun hasPrefix(vararg prefixes: String) = tokens.any { token -> prefixes.any { token.startsWith(it) } }
        return when {
            has("torcia", "flash", "torch") ->
                if (has("spegni", "disattiva", "chiudi", "off")) LocalIntent.TORCH_OFF
                else LocalIntent.TORCH_ON

            has("batteria", "ricarica", "carica") || containsPhrase(normalized, "in carica") ->
                LocalIntent.BATTERY

            hasPrefix("notifich") -> LocalIntent.NOTIFICATIONS

            has("posizione", "gps", "coordinate") ||
                containsPhrase(normalized, "dove mi trovo", "dove sono", "che posizione sono") ->
                LocalIntent.LOCATION

            has("indietro") -> LocalIntent.BACK

            has("home") || containsPhrase(normalized, "schermata iniziale", "schermata principale", "menu principale") ->
                LocalIntent.HOME

            hasPrefix("scorr") ||
                containsPhrase(normalized, "in basso", "in giu", "in su", "in alto", "piu in basso", "piu in alto", "piu giu", "piu su") ->
                LocalIntent.SCROLL

            has("apri", "apre", "aprire", "avvia", "avviare", "lancia", "lanciare") ||
                hasPrefix("apri", "avvi", "lanci") -> LocalIntent.OPEN_APP

            hasPrefix("cerc", "scriv") ||
                has("digita", "digitare", "inserisci", "inserire", "compila", "compilare", "immetti", "trascrivi") ->
                LocalIntent.TYPE

            has("tocca", "toccare", "clicca", "cliccare", "premi", "premere", "seleziona", "selezionare", "pigia") ->
                LocalIntent.TAP

            else -> null
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Simple actions
    // ---------------------------------------------------------------------------------------------

    private suspend fun driveAction(
        mode: AgentMode,
        speed: ActionSpeed,
        stage: suspend (String) -> Unit,
        actions: MutableList<ActionLogEntry>,
        tool: String,
        input: String,
        stageText: String,
        block: suspend () -> ToolResult
    ): Result {
        if (mode == AgentMode.GUIDE) return Result(false, GUIDE_REFUSAL)
        stage(stageText)
        val result = block()
        waitSettle(result, speed)
        log(actions, tool, input, result)
        return Result(result.ok, result.message)
    }

    private suspend fun scrollCommand(
        command: String,
        normalized: String,
        mode: AgentMode,
        speed: ActionSpeed,
        actions: MutableList<ActionLogEntry>,
        stage: suspend (String) -> Unit,
        service: SkyDiveAccessibilityService
    ): Result {
        if (mode == AgentMode.GUIDE) return Result(false, GUIDE_REFUSAL)
        val direction: String
        val spoken: String
        when {
            hasToken(normalized, "sinistra") -> {
                direction = "left"; spoken = "verso sinistra"
            }

            hasToken(normalized, "destra") -> {
                direction = "right"; spoken = "verso destra"
            }

            containsPhrase(normalized, "in su", "in alto", "verso l alto", "verso lalto", "verso su", "piu in alto", "piu su") ||
                hasToken(normalized, "sali", "salire") -> {
                direction = "down"; spoken = "verso l'alto"
            }

            else -> {
                direction = "up"; spoken = "verso il basso"
            }
        }
        stage("Scorro la pagina…")
        val result = service.scroll(direction)
        waitSettle(result, speed)
        log(actions, "scroll", "{\"direction\":\"$direction\"}", result)
        return if (result.ok) Result(true, "Scorrimento $spoken eseguito.") else Result(false, result.message)
    }

    private suspend fun typeCommand(
        command: String,
        mode: AgentMode,
        speed: ActionSpeed,
        actions: MutableList<ActionLogEntry>,
        stage: suspend (String) -> Unit,
        service: SkyDiveAccessibilityService
    ): Result {
        if (mode == AgentMode.GUIDE) return Result(false, GUIDE_REFUSAL)
        val text = extractTextToType(command)
            ?: return Result(false, "Cosa devo scrivere? Per esempio: scrivi ciao a mamma.")
        stage("Scrivo il testo…")
        var result = service.typeText(text)
        if (!result.ok && result.message.contains("Nessun campo", ignoreCase = true)) {
            // The screen may still be loading after an app open: wait and retry once.
            delay(1000L)
            result = service.typeText(text)
        }
        waitSettle(result, speed)
        val loggedInput = if (!result.ok && result.message.contains("password", ignoreCase = true)) {
            "{\"text\":\"[testo redatto: campo password]\"}"
        } else {
            buildJsonObject { put("text", text) }.toString()
        }
        log(actions, "type_text", loggedInput, result)
        return if (result.ok) {
            Result(true, "Ho scritto «${text.take(80)}» nel campo attivo.")
        } else {
            Result(false, result.message)
        }
    }

    private fun extractTextToType(command: String): String? {
        var text = command.trim()
        text = text.replace(
            Regex("^(?:per favore|per piacere|ehi|ok|sky)[,\\s]+", RegexOption.IGNORE_CASE),
            ""
        ).trim()
        val patterns = listOf(
            Regex("^(?:scrivi|scrivi pure|digita|inserisci|immetti|compila|trascrivi)[\\s:,-]+(.+)", RegexOption.IGNORE_CASE) to false,
            Regex("^(?:cerca|ricerca)[\\s:,-]+(.+)", RegexOption.IGNORE_CASE) to true
        )
        for ((regex, isSearch) in patterns) {
            val match = regex.find(text) ?: continue
            var value = match.groupValues[1].trim()
            value = value.replace(
                Regex(
                    "\\s+(?:nel|nella|sul|sulla)\\s+(?:campo(?: di testo)?|barra di ricerca|casella di (?:ricerca|testo)|ricerca)(?: di ricerca)?\\s*$",
                    RegexOption.IGNORE_CASE
                ),
                ""
            ).trim()
            value = value.trim(' ', '"', '\'', '«', '»', '“', '”', '‘', '’', ':', ',', ';')
            if (isSearch) value = value.replace(Regex("^(?:il|lo|la|i|gli|le|un|uno|una|l['’])\\s+", RegexOption.IGNORE_CASE), "")
            value = value.trim()
            return value.take(500).takeIf { it.isNotBlank() }
        }
        return null
    }

    // ---------------------------------------------------------------------------------------------
    // Open app
    // ---------------------------------------------------------------------------------------------

    private suspend fun openAppCommand(
        command: String,
        mode: AgentMode,
        speed: ActionSpeed,
        actions: MutableList<ActionLogEntry>,
        stage: suspend (String) -> Unit,
        service: SkyDiveAccessibilityService
    ): Result {
        if (mode == AgentMode.GUIDE) return Result(false, GUIDE_REFUSAL)
        stage("Cerco l'app…")
        val apps = loadLaunchableApps()
        if (apps.isEmpty()) return Result(false, "Nessuna app con avvio diretto trovata sul dispositivo.")
        val query = extractAppQuery(command)
        val normalized = normalizeText(command)
        val spacedCommand = " $normalized "
        val hasOpenVerb = hasOpenVerb(normalized)
        val appTokens = contentTokens(command, APP_STOPWORDS)
        val joins = adjacentJoins(normalized.split(' ').filter { it.isNotBlank() })
        val scored = apps.map { app ->
            val score = appMatchScore(app, appTokens, joins, spacedCommand, fullMatchEnabled = hasOpenVerb)
            app to score
        }.filter { it.second > 0 }
            .sortedWith(compareByDescending<Pair<AppEntry, Int>> { it.second }.thenBy { it.first.label.lowercase(Locale.ROOT) })
            .take(MAX_APP_OPTIONS)

        var chosen: AppEntry? = null
        if (scored.isNotEmpty()) {
            if (hasOpenVerb) {
                val fullMatches = scored.filter { it.second >= FULL_LABEL_MATCH_SCORE }
                chosen = if (fullMatches.isNotEmpty()) {
                    val longest = fullMatches.maxOf { it.first.label.length }
                    val tops = fullMatches.filter { it.first.label.length == longest }
                    if (tops.size == 1) {
                        tops.first().first
                    } else {
                        chooseAppWithModel(tops.map { it.first }, command, stage) ?: tops.first().first
                    }
                } else if (scored.size == 1) {
                    scored.first().first
                } else {
                    chooseAppWithModel(scored.map { it.first }, command, stage) ?: scored.first().first
                }
            } else if (scored.size == 1) {
                chosen = scored.first().first
            } else {
                chosen = chooseAppWithModel(scored.map { it.first }, command, stage) ?: scored.first().first
            }
        } else {
            // No lexical match (for example a name heard differently by the recognizer):
            // let the decision model pick among the most common apps, but only if it is confident.
            val pool = apps.sortedWith(
                compareByDescending<AppEntry> { it.hint.isNotBlank() }
                    .thenBy { it.label.lowercase(Locale.ROOT) }
            ).take(MAX_APP_OPTIONS)
            chosen = chooseAppWithModel(
                pool,
                command,
                stage,
                minConfidence = LocalDecisionQuestions.APP_FALLBACK_CONFIDENCE
            )
        }

        if (chosen == null) {
            return Result(
                false,
                if (query.isNotBlank()) {
                    "Non ho trovato l'app «$query» sul telefono. Prova a dire il nome dell'app come appare sullo schermo."
                } else {
                    "Non ho capito quale app aprire. Prova a dire: apri WhatsApp."
                }
            )
        }

        stage("Apro «${chosen.label}»…")
        val result = service.openApp(chosen.label)
        waitSettle(result, speed)
        log(actions, "open_app", buildJsonObject { put("app_name", chosen.label) }.toString(), result)
        return Result(result.ok, result.message)
    }

    private suspend fun chooseAppWithModel(
        apps: List<AppEntry>,
        command: String,
        stage: suspend (String) -> Unit,
        minConfidence: Float = LocalDecisionQuestions.APP_MIN_CONFIDENCE
    ): AppEntry? {
        if (apps.isEmpty()) return null
        stage("Scelgo l'app…")
        val criteria = LinkedHashMap<String, String>()
        val byKey = HashMap<String, AppEntry>()
        apps.forEachIndexed { index, app ->
            val key = "app_$index"
            criteria[key] = app.description
            byKey[key] = app
        }
        val result = localEngine.evaluate(
            LocalDecisionQuestions.appQuestion(criteria),
            "Comando vocale: «$command»."
        )
        if (result.confidence < minConfidence) return null
        return byKey[result.selectedKey]
    }

    private fun appMatchScore(
        app: AppEntry,
        commandTokens: Set<String>,
        joins: List<String>,
        spacedCommand: String,
        fullMatchEnabled: Boolean
    ): Int {
        val labelNorm = normalizeText(app.label)
        if (labelNorm.isBlank()) return 0
        var score = 0
        val compactLabel = labelNorm.replace(" ", "")
        val fullMatch = fullMatchEnabled && labelNorm.length >= 3 && (
            spacedCommand.contains(" $labelNorm ") ||
                (compactLabel.length >= 3 && compactLabel in joins)
            )
        if (fullMatch) score += FULL_LABEL_MATCH_SCORE
        val labelTokens = labelNorm.split(' ').filter { it.length >= 2 && it !in LABEL_STOPWORDS }
        for (labelToken in labelTokens) {
            if (commandTokens.any { tokenMatches(labelToken, it) }) {
                score += 10
            } else if (commandTokens.any { phoneticMatches(labelToken, it) } ||
                joins.any { phoneticMatches(labelToken, it) }
            ) {
                score += 5
            }
        }
        val hintTokens = normalizeText(app.hint).split(' ')
            .filter { it.length >= 3 && it !in LABEL_STOPWORDS }
            .distinct()
        for (hintToken in hintTokens) {
            if (commandTokens.any { tokenMatches(hintToken, it) }) score += 6
        }
        return score
    }

    private fun extractAppQuery(command: String): String {
        val regex = Regex("\\b(?:apri|aprimi|aprici|aprire|apre|avvia|avviami|avviare|lancia|lanciami|lanciare)\\s+(.+)", RegexOption.IGNORE_CASE)
        var query = regex.find(command)?.groupValues?.get(1)?.trim().orEmpty()
        if (query.isBlank()) return ""
        query = query.trim(' ', '.', ',', '?', '!', '"', '\'', '«', '»')
        query = query.replace(
            Regex("^(?:l['’]?app(?:licazione)?\\s+|la\\s+app\\s+|l['’]?applicazione\\s+|una\\s+app\\s+|un['’]?app\\s+)", RegexOption.IGNORE_CASE),
            ""
        )
        query = query.replace(Regex("^(?:il|lo|la|i|gli|le|un|uno|una|l['’])\\s+", RegexOption.IGNORE_CASE), "")
        return query.trim()
    }

    private fun loadLaunchableApps(): List<AppEntry> {
        val pm = appContext.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(intent, 0)
            }
        }.getOrDefault(emptyList())
        val apps = LinkedHashMap<String, AppEntry>()
        for (info in resolved) {
            val activity = info.activityInfo ?: continue
            val pkg = activity.packageName ?: continue
            if (apps.containsKey(pkg)) continue
            val label = runCatching { info.loadLabel(pm).toString() }.getOrNull()?.trim().orEmpty()
            if (label.isBlank()) continue
            apps[pkg] = AppEntry(label = label, packageName = pkg, hint = appHint(pkg, label))
        }
        return apps.values.toList()
    }

    private fun appHint(packageName: String, label: String): String {
        val pkg = packageName.lowercase(Locale.ROOT)
        KNOWN_APP_HINTS.filter { (prefix, _) -> pkg == prefix || pkg.startsWith("$prefix.") }
            .maxByOrNull { it.first.length }
            ?.let { return it.second }
        val n = " ${normalizeText(label)} "
        fun hasPart(vararg keys: String) = keys.any { n.contains(it) }
        fun hasWord(vararg keys: String) = keys.any { n.contains(" $it ") }
        return when {
            hasPart("fotocamera", "camera", "photocamera") -> "fotocamera, foto e video"
            hasPart("galleria", "gallery") -> "galleria foto e immagini"
            hasPart("music", "musica", "canzoni") -> "musica, canzoni e streaming"
            hasPart("foto", "photo") -> "foto e immagini"
            hasPart("mail", "posta", "email", "gmail") -> "email, posta elettronica"
            hasPart("browser", "internet") -> "browser e navigatore per navigare su Internet"
            hasPart("meteo", "weather") -> "meteo e previsioni"
            hasPart("calcolatrice", "calculator") -> "calcolatrice"
            hasPart("orologio", "sveglia", "clock", "timer") -> "sveglia, orologio e timer"
            hasPart("promemoria", "note") -> "note e promemoria"
            hasPart("contatti", "contacts", "rubrica") -> "contatti e rubrica"
            hasPart("telefono", "phone", "dialer", "chiamate") -> "telefono e chiamate"
            hasPart("messaggi", "messages", "sms") -> "messaggi SMS"
            hasPart("maps", "mappa", "mappe", "navigazione") -> "mappe e navigazione"
            hasPart("banca", "bank", "postepay", "satispay", "pagamenti", "poste", "intesa", "sanpaolo", "unicredit", "fineco", "revolut", "hype", "n26", "mediolanum", "bper") -> "banca, pagamenti e denaro"
            hasPart("trenitalia", "italo", "trenord", "treni") -> "treni e viaggi"
            hasPart("ryanair", "easyjet", "voli", "volo") -> "voli e aerei"
            hasPart("youtube", "video", "netflix", "prime video", "rai", "streaming") || hasWord("tv") -> "video, film e serie TV"
            hasPart("play store", "store") -> "negozio di applicazioni"
            hasPart("salute", "fitness", "fit", "health") -> "salute e fitness"
            hasPart("traduttore", "translate") -> "traduttore e traduzioni"
            hasPart("documenti", "archivio", "file") -> "file e documenti"
            hasPart("assistente", "assistant") -> "assistente vocale"
            hasPart("shopping", "amazon", "ebay") -> "shopping e acquisti"
            else -> ""
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Tap / long press
    // ---------------------------------------------------------------------------------------------

    private suspend fun handleElementCommand(
        command: String,
        normalizedCommand: String,
        longPress: Boolean,
        mode: AgentMode,
        speed: ActionSpeed,
        actions: MutableList<ActionLogEntry>,
        stage: suspend (String) -> Unit,
        service: SkyDiveAccessibilityService
    ): Result {
        stage("Leggo la schermata…")
        val snapshot = withContext(mainContext) { service.captureUiSnapshot() }
        if (snapshot.nodes.isEmpty()) {
            return Result(false, "Non vedo elementi sullo schermo. Apri l'app in cui vuoi agire e riprova.")
        }
        val candidates = buildElementCandidates(snapshot, longPress)
        if (candidates.isEmpty()) {
            return Result(
                false,
                if (longPress) "Non vedo elementi da tenere premuti sullo schermo."
                else "Non vedo elementi toccabili sullo schermo."
            )
        }

        val commandTokens = contentTokens(command, ELEMENT_STOPWORDS)
        val scored = candidates.map { it to elementMatchScore(commandTokens, it.label, normalizedCommand) }
        val bestScore = scored.maxOfOrNull { it.second } ?: 0
        val topMatches = scored.filter { it.second == bestScore && bestScore > 0 }

        val chosen: ElementCandidate = if (topMatches.size == 1) {
            topMatches.first().first
        } else {
            val pool = scored
                .sortedWith(
                    compareByDescending<Pair<ElementCandidate, Int>> { it.second }
                        .thenByDescending { it.first.interactive }
                        .thenBy { it.first.top }
                        .thenBy { it.first.left }
                )
                .take(MAX_ELEMENT_OPTIONS)
                .map { it.first }
                .sortedWith(compareBy<ElementCandidate> { it.top }.thenBy { it.left })
            chooseElementWithModel(command, snapshot, pool, longPress, stage)
                ?: return Result(
                    false,
                    if (longPress) "Non ho capito quale elemento tenere premuto. Prova a dire: tieni premuto il messaggio."
                    else "Non ho capito quale elemento toccare. Prova a dire: tocca Invia."
                )
        }

        return executeElement(chosen, longPress, mode, speed, actions, stage, service)
    }

    private fun buildElementCandidates(snapshot: UiSnapshot, longPress: Boolean): List<ElementCandidate> {
        val byLabel = LinkedHashMap<String, ElementCandidate>()
        for (node in snapshot.nodes) {
            if (!node.enabled || node.password) continue
            val label = collapseSpaces(node.text).ifBlank { collapseSpaces(node.description) }
                .trim()
                .take(MAX_LABEL_CHARS)
            if (label.isBlank()) continue
            val key = normalizeText(label)
            if (key.isBlank()) continue
            val clickable = node.clickable || node.longClickable
            val interactive = clickable || node.editable
            val bounds = node.bounds
            if (bounds.width() < MIN_NODE_WIDTH_PX || bounds.height() < MIN_NODE_HEIGHT_PX) continue
            val cx = bounds.exactCenterX()
            val cy = bounds.exactCenterY()
            if (cx < 0f || cy < 0f || cx >= snapshot.screenWidth || cy >= snapshot.screenHeight) continue
            val typeLabel = when {
                node.editable -> "Campo di testo"
                clickable -> "Pulsante"
                else -> "Testo"
            }
            val alternate = if (node.text.isNotBlank() && node.description.isNotBlank() &&
                normalizeText(node.text) != normalizeText(node.description)
            ) {
                collapseSpaces(node.description).take(60)
            } else {
                ""
            }
            val description = buildString {
                append(typeLabel).append(" «").append(label).append("»")
                if (alternate.isNotBlank()) append(" (").append(alternate).append(")")
            }
            val candidate = ElementCandidate(
                label = label,
                description = description,
                bounds = Rect(bounds),
                interactive = interactive,
                top = bounds.top,
                left = bounds.left
            )
            val existing = byLabel[key]
            if (existing == null || isBetterElement(candidate, existing)) {
                byLabel[key] = candidate
            }
        }
        return byLabel.values.toList()
    }

    private fun isBetterElement(candidate: ElementCandidate, existing: ElementCandidate): Boolean {
        if (candidate.interactive != existing.interactive) return candidate.interactive
        val candidateArea = candidate.bounds.width().toLong() * candidate.bounds.height()
        val existingArea = existing.bounds.width().toLong() * existing.bounds.height()
        return candidateArea < existingArea
    }

    private suspend fun chooseElementWithModel(
        command: String,
        snapshot: UiSnapshot,
        candidates: List<ElementCandidate>,
        longPress: Boolean,
        stage: suspend (String) -> Unit
    ): ElementCandidate? {
        if (candidates.size == 1) return candidates.first()
        stage(if (longPress) "Scelgo l'elemento da premere…" else "Scelgo l'elemento da toccare…")
        val criteria = LinkedHashMap<String, String>()
        val byKey = HashMap<String, ElementCandidate>()
        candidates.forEachIndexed { index, candidate ->
            val key = "el_$index"
            criteria[key] = candidate.description
            byKey[key] = candidate
        }
        val appName = snapshot.appLabel.ifBlank { snapshot.packageName }.ifBlank { "sconosciuta" }
        val result = localEngine.evaluate(
            LocalDecisionQuestions.elementQuestion(criteria, longPress),
            "Comando vocale: «$command». App aperta: $appName."
        )
        if (result.confidence < LocalDecisionQuestions.ELEMENT_MIN_CONFIDENCE) return null
        return byKey[result.selectedKey]
    }

    private suspend fun executeElement(
        chosen: ElementCandidate,
        longPress: Boolean,
        mode: AgentMode,
        speed: ActionSpeed,
        actions: MutableList<ActionLogEntry>,
        stage: suspend (String) -> Unit,
        service: SkyDiveAccessibilityService
    ): Result {
        val label = chosen.label
        if (mode == AgentMode.GUIDE) {
            OverlayEffects.showAnnotations(listOf(InkAnnotation(chosen.centerX, chosen.centerY, label.take(24))))
            return Result(
                true,
                if (longPress) "Ho indicato «$label». Tienilo premuto a lungo."
                else "Ho indicato «$label». Toccalo tu."
            )
        }

        val tool = if (longPress) "long_press" else "click"
        val args = buildJsonObject { put("text", label) }
        val safetyPrompt = SafetyPolicy.requiresConfirmation(tool, args)
        if (safetyPrompt != null) {
            stage("Attendo la tua conferma…")
            OverlayEffects.updateCaption(safetyPrompt)
            val approved = OverlayEffects.confirmAction(safetyPrompt)
            if (!approved) {
                actions += ActionLogEntry(
                    actions.size + 1,
                    tool,
                    args.toString(),
                    false,
                    "Azione annullata dall'utente o conferma scaduta."
                )
                return Result(false, "Azione annullata.")
            }
            OverlayEffects.updateCaption("Eseguo…")
            stage("Confermato, eseguo…")
        }

        stage(if (longPress) "Premo a lungo «$label»…" else "Tocco «$label»…")
        var result = if (longPress) {
            service.longPressByText(label, 700)
        } else {
            service.clickByText(label)
        }
        if (!result.ok && result.message.contains("Nessun elemento", ignoreCase = true)) {
            // The live tree changed since the snapshot (or the label is on a non-accessible child):
            // fall back to the center of the chosen node.
            result = if (longPress) {
                service.longPressAt(chosen.bounds.centerX(), chosen.bounds.centerY(), 700)
            } else {
                service.clickAt(chosen.bounds.centerX(), chosen.bounds.centerY())
            }
        }
        waitSettle(result, speed)
        log(actions, tool, args.toString(), result)
        return Result(result.ok, result.message)
    }

    // ---------------------------------------------------------------------------------------------
    // Camera shutter ("scatta la foto")
    // ---------------------------------------------------------------------------------------------

    private data class ShutterTarget(val label: String, val x: Float, val y: Float)

    private fun isCameraShotCommand(normalized: String): Boolean {
        val tokens = normalized.split(' ').filter { it.isNotBlank() }
        if (tokens.any { it.startsWith("scatt") }) return true
        if (Regex("\\b(?:fai|fare|fammi)\\b(?: [a-z]+){0,2} (?:foto|fotografia|fotografie|selfie|scatto)\\b")
                .containsMatchIn(normalized)
        ) return true
        if (Regex("\\b(?:premi|premere|pigia|tocca|toccare)\\b(?: [a-z]+){0,3} (?:otturatore|scatto)\\b")
                .containsMatchIn(normalized)
        ) return true
        return false
    }

    private suspend fun cameraShotCommand(
        mode: AgentMode,
        normalizedCommand: String,
        speed: ActionSpeed,
        actions: MutableList<ActionLogEntry>,
        stage: suspend (String) -> Unit,
        service: SkyDiveAccessibilityService
    ): Result {
        stage("Cerco la fotocamera…")
        var snapshot = captureSnapshot(service)
        var openedCamera: String? = null
        if (!isCameraApp(snapshot)) {
            if (mode == AgentMode.GUIDE) {
                return Result(
                    false,
                    "Sono in modalità Guida: apri tu la Fotocamera, poi ti indico il pulsante di scatto."
                )
            }
            val camera = findCameraApp()
                ?: return Result(false, "Non trovo l'app Fotocamera su questo telefono.")
            stage("Apro la Fotocamera…")
            val openResult = service.openApp(camera.label)
            log(actions, "open_app", buildJsonObject { put("app_name", camera.label) }.toString(), openResult)
            if (!openResult.ok) return Result(false, openResult.message)
            openedCamera = camera.label
            waitSettle(openResult, speed)
            delay(200L)
            var target: ShutterTarget? = null
            for (attempt in 0 until SHUTTER_ATTEMPTS) {
                if (attempt > 0) delay(300L)
                snapshot = captureSnapshot(service)
                target = findShutterTarget(snapshot)
                if (target != null) break
            }
            if (target == null) {
                return Result(false, "Ho aperto la Fotocamera, ma non trovo il pulsante di scatto.")
            }
            return performShutter(target, mode, speed, actions, stage, service, openedCamera)
        }
        val target = findShutterTarget(snapshot)
            ?: return Result(false, "Non trovo il pulsante di scatto. Prova a dire: tocca scatta foto.")
        return performShutter(target, mode, speed, actions, stage, service, openedCamera)
    }

    private suspend fun performShutter(
        target: ShutterTarget,
        mode: AgentMode,
        speed: ActionSpeed,
        actions: MutableList<ActionLogEntry>,
        stage: suspend (String) -> Unit,
        service: SkyDiveAccessibilityService,
        openedCamera: String?
    ): Result {
        if (mode == AgentMode.GUIDE) {
            OverlayEffects.showAnnotations(listOf(InkAnnotation(target.x, target.y, "Scatto")))
            return Result(true, "Ho indicato il pulsante di scatto. Toccalo tu.")
        }
        stage("Scatto la foto…")
        val x = target.x.toInt()
        val y = target.y.toInt()
        // A real touch gesture (not an accessibility click) works better with custom camera views.
        var result = service.clickAt(x, y)
        if (!result.ok && target.label.isNotBlank()) {
            result = service.clickByText(target.label)
        }
        waitSettle(result, speed)
        val input = if (target.label.isNotBlank()) {
            buildJsonObject { put("text", target.label) }.toString()
        } else {
            buildJsonObject {
                put("x", x)
                put("y", y)
            }.toString()
        }
        log(actions, "click", input, result)
        return if (result.ok) {
            Result(true, if (openedCamera != null) "Fotocamera aperta. Foto scattata." else "Foto scattata.")
        } else {
            Result(false, "Non sono riuscito a scattare la foto.")
        }
    }

    private fun findShutterTarget(snapshot: UiSnapshot): ShutterTarget? {
        labelledShutter(snapshot)?.let { return it }
        if (!isCameraApp(snapshot)) return null
        unlabelledShutter(snapshot)?.let { return it }
        return ShutterTarget("", snapshot.screenWidth / 2f, snapshot.screenHeight * 0.88f)
    }

    private fun labelledShutter(snapshot: UiSnapshot): ShutterTarget? {
        var best: ShutterTarget? = null
        var bestScore = 0
        var bestArea = -1L
        for (node in snapshot.nodes) {
            if (!node.enabled || node.password) continue
            val label = collapseSpaces(node.text).ifBlank { collapseSpaces(node.description) }.trim()
            if (label.isBlank()) continue
            val tokens = normalizeText(label).split(' ').filter { it.isNotBlank() }
            val key = tokens.joinToString(" ")
            val strong = tokens.any { it.startsWith("scatt") } ||
                tokens.any { it in SHUTTER_WORDS } ||
                key.contains("take photo") || key.contains("take picture")
            if (!strong) continue
            if (tokens.any { it in SHUTTER_EXCLUDE_WORDS }) continue
            val bounds = node.bounds
            if (bounds.width() <= 0 || bounds.height() <= 0) continue
            val cx = bounds.exactCenterX()
            val cy = bounds.exactCenterY()
            if (cx < 0f || cy < 0f || cx >= snapshot.screenWidth || cy >= snapshot.screenHeight) continue
            val keywordScore = if (tokens.any { it.startsWith("scatt") || it in SHUTTER_WORDS }) 3 else 2
            val score = keywordScore * 10 + if (node.clickable || node.longClickable) 5 else 0
            val area = bounds.width().toLong() * bounds.height()
            if (best == null || score > bestScore || (score == bestScore && area > bestArea)) {
                best = ShutterTarget(label.take(MAX_LABEL_CHARS), cx, cy)
                bestScore = score
                bestArea = area
            }
        }
        return best
    }

    private fun unlabelledShutter(snapshot: UiSnapshot): ShutterTarget? {
        val screenW = snapshot.screenWidth.toFloat()
        val screenH = snapshot.screenHeight.toFloat()
        if (screenW <= 0f || screenH <= 0f) return null
        var best: UiNode? = null
        var bestArea = -1L
        for (node in snapshot.nodes) {
            if (!node.enabled || node.password) continue
            if (!node.clickable && !node.longClickable) continue
            if (collapseSpaces(node.text).isNotBlank() || collapseSpaces(node.description).isNotBlank()) continue
            val bounds = node.bounds
            val width = bounds.width()
            val height = bounds.height()
            if (width < 60 || height < 60) continue
            if (width > screenW * 0.4f) continue
            val ratio = width.toFloat() / height.toFloat()
            if (ratio < 0.6f || ratio > 1.7f) continue
            val cx = bounds.exactCenterX()
            val cy = bounds.exactCenterY()
            if (cy < screenH * 0.62f) continue
            if (abs(cx - screenW / 2f) > screenW * 0.18f) continue
            val area = width.toLong() * height
            if (area > bestArea) {
                bestArea = area
                best = node
            }
        }
        val node = best ?: return null
        return ShutterTarget("", node.bounds.exactCenterX(), node.bounds.exactCenterY())
    }

    private fun isCameraApp(snapshot: UiSnapshot): Boolean {
        if (snapshot.packageName.isBlank() && snapshot.appLabel.isBlank()) return false
        val pkg = snapshot.packageName.lowercase(Locale.ROOT)
        if (pkg.contains("camera") || pkg.contains("gcam")) return true
        val label = normalizeText(snapshot.appLabel)
        return label.contains("fotocamera") || label.contains("camera")
    }

    private fun findCameraApp(): AppEntry? {
        val candidates = loadLaunchableApps().filter { app ->
            val pkg = app.packageName.lowercase(Locale.ROOT)
            val label = normalizeText(app.label)
            (pkg.contains("camera") || pkg.contains("gcam") || label.contains("fotocamera") || label.contains("camera")) &&
                !pkg.contains("scanner") && !label.contains("scanner")
        }
        if (candidates.isEmpty()) return null
        return candidates.sortedWith(
            compareByDescending<AppEntry> { app ->
                val label = normalizeText(app.label)
                when {
                    label == "fotocamera" || label == "camera" -> 3
                    label.contains("fotocamera") -> 2
                    app.packageName.lowercase(Locale.ROOT).contains("camera") -> 1
                    else -> 0
                }
            }.thenBy { it.label.lowercase(Locale.ROOT) }
        ).first()
    }

    // ---------------------------------------------------------------------------------------------
    // Scoring helpers
    // ---------------------------------------------------------------------------------------------

    private fun elementMatchScore(commandTokens: Set<String>, label: String, normalizedCommand: String): Int {
        val labelNorm = normalizeText(label)
        if (labelNorm.length < 2) return 0
        val labelTokens = labelNorm.split(' ').filter { it.length >= 2 && it !in LABEL_STOPWORDS }
        var score = 0
        if (labelNorm.length >= 3 && normalizedCommand.isNotBlank()) {
            if (" $normalizedCommand ".contains(" $labelNorm ")) score += 100
            val compact = labelNorm.replace(" ", "")
            if (labelTokens.size > 1 && compact.length >= 4 && commandTokens.contains(compact)) score += 100
        }
        for (labelToken in labelTokens) {
            if (commandTokens.any { commandToken -> tokenMatches(labelToken, commandToken) }) score += 1
        }
        return score
    }

    private fun tokenMatches(a: String, b: String): Boolean {
        if (a == b) return true
        val minLen = min(a.length, b.length)
        if (minLen < 4) return false
        var common = 0
        while (common < minLen && a[common] == b[common]) common++
        return common >= 4 && (minLen - common) <= 2
    }

    private fun contentTokens(command: String, stopwords: Set<String>): Set<String> =
        normalizeText(command).split(' ').filter { it.length >= 2 && it !in stopwords }.toSet()

    private fun hasOpenVerb(normalized: String): Boolean =
        normalized.split(' ').any { token ->
            token in OPEN_VERBS || token.startsWith("apri") || token.startsWith("avvi") || token.startsWith("lanci")
        }

    private fun adjacentJoins(tokens: List<String>): List<String> {
        val joins = ArrayList<String>()
        for (i in tokens.indices) {
            if (i + 1 < tokens.size) joins.add(tokens[i] + tokens[i + 1])
            if (i + 2 < tokens.size) joins.add(tokens[i] + tokens[i + 1] + tokens[i + 2])
        }
        return joins
    }

    /** Italian-friendly spelling of a word, used to compare app names heard differently. */
    private fun phoneticKey(raw: String): String {
        var s = normalizeText(raw).replace(" ", "")
        if (s.isEmpty()) return ""
        s = s.replace("ph", "f").replace("th", "t").replace("ch", "k").replace("ck", "k").replace("qu", "ku")
        s = s.replace("x", "ks").replace("y", "i").replace("j", "i").replace("w", "u").replace("h", "")
        s = s.replace("c", "k").replace("q", "k").replace("z", "s")
        return s.replace(Regex("(.)\\1+"), "$1")
    }

    private fun consonantSkeleton(phonetic: String): String = phonetic.filter { it !in "aeiou" }

    private fun levenshtein(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        var previous = IntArray(b.length + 1) { it }
        var current = IntArray(b.length + 1)
        for (i in 1..a.length) {
            current[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                current[j] = minOf(current[j - 1] + 1, previous[j] + 1, previous[j - 1] + cost)
            }
            val swap = previous
            previous = current
            current = swap
        }
        return previous[b.length]
    }

    /**
     * True when a command word sounds like an app-name word (for example "uotsapp" and
     * "whatsapp", "feisbuc" and "facebook"). The thresholds are strict to avoid false matches.
     */
    private fun phoneticMatches(labelToken: String, commandToken: String): Boolean {
        if (labelToken.length < 5 || commandToken.length < 4) return false
        val lp = phoneticKey(labelToken)
        val cp = phoneticKey(commandToken)
        if (lp.isEmpty() || cp.isEmpty()) return false
        val maxLen = maxOf(lp.length, cp.length)
        if (maxLen == 0) return false
        val similarity = 1.0 - levenshtein(lp, cp).toDouble() / maxLen
        if (similarity >= 0.8) return true
        val ls = consonantSkeleton(lp)
        val cs = consonantSkeleton(cp)
        if (ls.isEmpty() || cs.isEmpty()) return false
        val skeletonDistance = levenshtein(ls, cs)
        if (skeletonDistance == 0 && similarity >= 0.65) return true
        if (skeletonDistance == 1 && ls.length >= 4 && cs.length >= 4) return true
        if (skeletonDistance == 1 && (ls.length <= 2 || cs.length <= 2) && similarity >= 0.65) return true
        return false
    }

    private suspend fun captureSnapshot(service: SkyDiveAccessibilityService): UiSnapshot =
        withContext(mainContext) { service.captureUiSnapshot() }

    private fun hasToken(normalized: String, vararg words: String): Boolean =
        normalized.split(' ').any { it in words }

    private fun containsPhrase(normalized: String, vararg phrases: String): Boolean {
        val spaced = " $normalized "
        return phrases.any { spaced.contains(" $it ") }
    }

    private suspend fun waitSettle(result: ToolResult, speed: ActionSpeed) {
        val settle = (result.settleMs * speed.delayFactor).toLong().coerceAtLeast(0L)
        if (settle > 0L) delay(settle)
    }

    private fun log(actions: MutableList<ActionLogEntry>, tool: String, input: String, result: ToolResult) {
        actions += ActionLogEntry(
            step = actions.size + 1,
            tool = tool,
            input = input.take(160),
            ok = result.ok,
            message = result.message
        )
    }

    companion object {
        const val MAX_ELEMENT_OPTIONS = 14
        const val MAX_APP_OPTIONS = 20
        private const val SHUTTER_ATTEMPTS = 6
        private const val MAX_LABEL_CHARS = 80
        private const val MIN_NODE_WIDTH_PX = 24
        private const val MIN_NODE_HEIGHT_PX = 20
        private const val FULL_LABEL_MATCH_SCORE = 1000
        private const val DEFAULT_ENGINE_ERROR = "Errore del modello decisionale locale."

        const val ANSWER_MESSAGE =
            "In modalità locale non posso rispondere a domande libere. Posso aprire app, toccare, " +
                "scrivere, scorrere e usare torcia, batteria e posizione. Per le domande imposta la API Key nelle impostazioni."
        const val NOT_UNDERSTOOD_MESSAGE =
            "Non ho capito il comando. In modalità locale posso aprire app, toccare, scrivere, scorrere " +
                "e usare torcia, batteria e posizione. Per esempio: apri WhatsApp, tocca Invia, accendi la torcia."
        const val GUIDE_REFUSAL =
            "Sono in modalità Guida: posso solo mostrarti dove toccare. Passa a Drive dalla dashboard di SkyDive per farmi eseguire l'azione."

        private val OPEN_VERBS = setOf("apri", "apre", "aprire", "avvia", "avviare", "lancia", "lanciare")

        private val COMMON_STOPWORDS = setOf(
            "il", "lo", "la", "i", "gli", "le", "un", "uno", "una", "l", "d",
            "di", "del", "dello", "della", "dei", "degli", "delle",
            "a", "al", "allo", "alla", "ai", "agli", "alle",
            "da", "dal", "dallo", "dalla", "dai", "dagli", "dalle",
            "in", "nel", "nello", "nella", "nei", "negli", "nelle",
            "con", "su", "sul", "sullo", "sulla", "sui", "sugli", "sulle",
            "per", "tra", "fra", "che", "e", "o", "ed", "ma", "se", "non",
            "mi", "ti", "si", "ci", "vi", "ne", "po", "poco", "piu"
        )

        private val APP_STOPWORDS = COMMON_STOPWORDS + setOf(
            "vorrei", "voglio", "devo", "posso", "fammi", "fare", "fa", "metti", "mettere",
            "apri", "apre", "aprire", "avvia", "avviare", "lancia", "lanciare",
            "applicazione", "programma", "sky", "ehi", "ok", "okay", "grazie",
            "favore", "piacere", "adesso", "subito", "qualcosa", "qualcuno"
        )

        private val ELEMENT_STOPWORDS = COMMON_STOPWORDS + setOf(
            "tocca", "toccare", "clicca", "cliccare", "premi", "premere", "pigia", "pigiare",
            "seleziona", "selezionare", "pulsante", "pulsantino", "bottone", "voce", "voci",
            "testo", "campo", "icona", "tasto", "elemento", "opzione", "link", "app"
        )

        private val SHUTTER_WORDS = setOf("shutter", "capture", "otturatore", "otturatori")
        private val SHUTTER_EXCLUDE_WORDS = setOf(
            "cambia", "switch", "ruota", "flip", "impostazioni", "settings", "timer",
            "modalita", "mode", "video", "galleria", "gallery", "flash", "front", "back", "fronte", "retro"
        )

        private val LABEL_STOPWORDS = setOf(
            "il", "lo", "la", "i", "gli", "le", "un", "uno", "una", "l", "d",
            "di", "del", "dello", "della", "dei", "degli", "delle",
            "a", "al", "allo", "alla", "ai", "agli", "alle",
            "da", "dal", "in", "con", "su", "per", "tra", "fra", "e", "o", "ed"
        )

        private val KNOWN_APP_HINTS: List<Pair<String, String>> = listOf(
            "com.whatsapp.w4b" to "messaggistica e chat per lavoro",
            "com.whatsapp" to "messaggistica e chat",
            "org.telegram.messenger" to "messaggistica e chat",
            "com.facebook.orca" to "messaggistica e chat",
            "com.instagram.android" to "foto, video e social network",
            "com.facebook.katana" to "social network",
            "com.facebook.lite" to "social network",
            "com.zhiliaoapp.musically" to "video brevi e social network",
            "com.ss.android.ugc.trill" to "video brevi e social network",
            "com.google.android.youtube" to "video",
            "com.google.android.youtube.kids" to "video per bambini",
            "com.google.android.gm" to "email, posta elettronica",
            "com.microsoft.office.outlook" to "email, posta elettronica",
            "com.yahoo.mobile.client.android.mail" to "email, posta elettronica",
            "com.google.android.apps.maps" to "mappe, navigazione e indicazioni stradali",
            "com.google.android.apps.photos" to "galleria foto e immagini",
            "com.spotify.music" to "musica, canzoni, playlist e streaming",
            "com.google.android.apps.youtube.music" to "musica, canzoni e streaming",
            "com.deezer.android.app" to "musica, canzoni e streaming",
            "com.google.android.dialer" to "telefono e chiamate",
            "com.android.dialer" to "telefono e chiamate",
            "com.samsung.android.dialer" to "telefono e chiamate",
            "com.android.contacts" to "contatti e rubrica",
            "com.google.android.contacts" to "contatti e rubrica",
            "com.google.android.apps.messaging" to "messaggi SMS e chat",
            "com.android.mms" to "messaggi SMS",
            "com.samsung.android.messaging" to "messaggi SMS",
            "com.google.android.calendar" to "calendario ed eventi",
            "com.samsung.android.calendar" to "calendario ed eventi",
            "com.google.android.deskclock" to "sveglia, orologio e timer",
            "com.android.deskclock" to "sveglia, orologio e timer",
            "com.sec.android.app.clockpackage" to "sveglia, orologio e timer",
            "com.android.chrome" to             "browser e navigatore per navigare su Internet",
            "com.chrome.beta" to             "browser e navigatore per navigare su Internet",
            "org.mozilla.firefox" to             "browser e navigatore per navigare su Internet",
            "com.brave.browser" to             "browser e navigatore per navigare su Internet",
            "com.opera.browser" to             "browser e navigatore per navigare su Internet",
            "com.sec.android.app.sbrowser" to             "browser e navigatore per navigare su Internet",
            "com.android.settings" to "impostazioni del telefono",
            "com.android.vending" to "Play Store, negozio di applicazioni",
            "com.google.android.calculator" to "calcolatrice",
            "com.google.android.keep" to "note e promemoria",
            "com.samsung.android.app.notes" to "note e promemoria",
            "com.google.android.apps.tachyon" to "videochiamate",
            "com.google.android.apps.docs" to "documenti e file",
            "com.google.android.documentsui" to "gestione file e documenti",
            "com.android.documentsui" to "gestione file e documenti",
            "com.google.android.apps.nbu.files" to "gestione file e documenti",
            "com.google.android.apps.wellbeing" to "benessere digitale",
            "com.google.android.apps.safetyhub" to "sicurezza e emergenze",
            "com.netflix.mediaclient" to "film e serie TV",
            "com.amazon.avod.thirdpartyclient" to "film e serie TV",
            "com.google.android.videos" to "film e serie TV",
            "com.discord" to "chat e chiamate",
            "com.snapchat.android" to "foto, video e chat",
            "com.paypal.android.p2pmobile" to "pagamenti e denaro",
            "com.android.camera" to "fotocamera, foto e video",
            "com.android.camera2" to "fotocamera, foto e video",
            "com.google.android.googlecamera" to "fotocamera, foto e video",
            "com.sec.android.app.camera" to "fotocamera, foto e video",
            "com.oneplus.camera" to "fotocamera, foto e video",
            "com.oplus.camera" to "fotocamera, foto e video",
            "com.xiaomi.camera" to "fotocamera, foto e video",
            "com.huawei.camera" to "fotocamera, foto e video",
            "com.google.android.apps.googleassistant" to "assistente vocale Google",
            "com.google.android.googlequicksearchbox" to "ricerca Google"
        )
    }
}

/** Lowercase, accent-free, punctuation-free text used for lexical matching. */
internal fun normalizeText(raw: String): String {
    val decomposed = Normalizer.normalize(raw.lowercase(Locale.ROOT), Normalizer.Form.NFD)
    return decomposed.replace(Regex("\\p{M}+"), "")
        .replace(Regex("[^a-z0-9]+"), " ")
        .trim()
}

internal fun collapseSpaces(raw: String): String = raw.replace(Regex("\\s+"), " ").trim()
