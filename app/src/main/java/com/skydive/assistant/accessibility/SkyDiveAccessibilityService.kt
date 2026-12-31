package com.skydive.assistant.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.TextUtils
import android.util.DisplayMetrics
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import com.skydive.assistant.control.ToolResult
import com.skydive.assistant.overlay.OverlayEffects
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.put
import java.text.Normalizer
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.math.max
import kotlin.math.min

/**
 * The on-device control engine. It reads the visible Accessibility node tree as text, locates
 * controls by label or coordinates, draws the SkyDive pointer/annotations and performs real
 * gestures and actions on the phone. Password fields are never read or filled.
 */
class SkyDiveAccessibilityService : AccessibilityService() {

    private data class ScreenSize(val width: Int, val height: Int)

    private data class TextTarget(
        val node: AccessibilityNodeInfo,
        val label: String,
        val clickable: AccessibilityNodeInfo?,
        val targetBounds: Rect
    )

    private data class AppEntry(
        val packageName: String,
        val label: String,
        val activityName: String
    )

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // SkyDive reads the tree on demand; no continuous event processing is needed.
    }

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        if (instance === this) instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    // ---------------------------------------------------------------------------------------------
    // Screen snapshot
    // ---------------------------------------------------------------------------------------------

    /** Captures the visible UI as a bounded, token-efficient text snapshot. Call on the main thread. */
    fun captureUiSnapshot(): UiSnapshot {
        val size = readScreenSize()
        val root = activeRoot() ?: return UiSnapshot(
            packageName = "",
            appLabel = "",
            screenWidth = size.width,
            screenHeight = size.height,
            nodes = emptyList()
        )

        val packageName = root.packageName?.toString().orEmpty()
        val nodes = ArrayList<UiNode>(MAX_UI_NODES)
        val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        queue.add(root to 0)
        var visited = 0

        while (queue.isNotEmpty() && nodes.size < MAX_UI_NODES && visited < MAX_SNAPSHOT_VISITED) {
            val (node, depth) = queue.removeFirst()
            visited++
            if (depth > MAX_UI_DEPTH) continue
            val visible = runCatching { node.isVisibleToUser }.getOrDefault(false)
            if (!visible) continue

            val clickable = runCatching { node.isClickable }.getOrDefault(false)
            val longClickable = runCatching { node.isLongClickable }.getOrDefault(false)
            val editable = runCatching { node.isEditable }.getOrDefault(false)
            val scrollable = runCatching { node.isScrollable }.getOrDefault(false)
            val focused = runCatching { node.isFocused }.getOrDefault(false)
            val enabled = runCatching { node.isEnabled }.getOrDefault(true)
            val checked = runCatching { node.isChecked }.getOrDefault(false)
            val checkable = runCatching { node.isCheckable }.getOrDefault(false)
            val password = isPasswordNode(node)

            val rawText = runCatching { node.text?.toString() }.getOrNull()
            val rawDesc = runCatching { node.contentDescription?.toString() }.getOrNull()
            val rawHint = if (editable) runCatching { node.hintText?.toString() }.getOrNull() else null

            val text = if (password) "" else cleanText(rawText)
            val description = cleanText(rawDesc).ifBlank {
                if (editable) cleanText(rawHint) else ""
            }
            val fullId = runCatching { node.viewIdResourceName }.getOrNull()
            val viewId = fullId?.let { if (it.contains(":id/")) it.substringAfter(":id/") else it }
                ?.take(80)
                .orEmpty()
            val className = runCatching { node.className?.toString() }.getOrNull()
                ?.substringAfterLast('.')
                ?.take(40)
                .orEmpty()

            val bounds = Rect()
            runCatching { node.getBoundsInScreen(bounds) }
            val hasBounds = bounds.width() > 0 && bounds.height() > 0
            val interesting = text.isNotBlank() || description.isNotBlank() || clickable ||
                longClickable || editable || scrollable || focused || checkable || checked

            if (interesting && hasBounds) {
                nodes.add(
                    UiNode(
                        index = nodes.size,
                        text = text,
                        description = description,
                        viewId = viewId,
                        className = className,
                        bounds = Rect(bounds),
                        clickable = clickable,
                        longClickable = longClickable,
                        editable = editable,
                        scrollable = scrollable,
                        focused = focused,
                        enabled = enabled,
                        checked = checked,
                        password = password
                    )
                )
            }

            val childCount = runCatching { node.childCount }.getOrDefault(0)
            for (i in 0 until min(childCount, MAX_CHILDREN_PER_NODE)) {
                val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
                queue.add(child to depth + 1)
            }
        }

        return UiSnapshot(
            packageName = packageName,
            appLabel = appLabelFor(packageName),
            screenWidth = size.width,
            screenHeight = size.height,
            nodes = nodes
        )
    }

    // ---------------------------------------------------------------------------------------------
    // App launching
    // ---------------------------------------------------------------------------------------------

    /** Opens an installed launchable app by its visible name, package name or a close match. */
    fun openApp(appName: String): ToolResult {
        val query = appName.trim()
        if (query.isEmpty()) {
            return ToolResult(false, "Nome app mancante.")
        }
        val pm = packageManager
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = queryLauncherActivities(pm, launcherIntent)
        val apps = LinkedHashMap<String, AppEntry>()

        for (ri in resolved) {
            val activityInfo = ri.activityInfo ?: continue
            val pkg = activityInfo.packageName ?: continue
            if (apps.containsKey(pkg)) continue
            val label = runCatching {
                pm.getApplicationLabel(applicationInfo(pm, pkg)).toString()
            }.getOrElse { ri.loadLabel(pm).toString().ifBlank { pkg } }
            apps[pkg] = AppEntry(pkg, label, activityInfo.name)
        }

        val normalizedQuery = normalize(query)
        val best = apps.values
            .map { app -> app to scoreApp(normalizedQuery, normalize(app.label), normalize(app.packageName)) }
            .filter { it.second > 0 }
            .maxByOrNull { it.second }
            ?.first

        if (best == null) {
            val available = apps.values.map { it.label }.distinct().sorted().take(30).joinToString(", ")
            return ToolResult(
                ok = false,
                message = if (available.isBlank()) {
                    "Nessuna app con avvio diretto trovata sul dispositivo."
                } else {
                    "App \"$query\" non trovata. App disponibili: $available."
                }
            )
        }

        return try {
            val intent = pm.getLaunchIntentForPackage(best.packageName)
                ?: Intent.makeMainActivity(ComponentName(best.packageName, best.activityName))
            intent.addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            )
            startActivity(intent)
            ToolResult(
                ok = true,
                message = "App \"${best.label}\" aperta.",
                extra = kotlinx.serialization.json.buildJsonObject {
                    put("package", best.packageName)
                },
                settleMs = 1050L
            )
        } catch (e: Exception) {
            ToolResult(false, "Impossibile aprire \"${best.label}\": ${e.message ?: "errore sconosciuto"}.")
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Click and long press
    // ---------------------------------------------------------------------------------------------

    suspend fun clickByText(text: String): ToolResult = withContext(Dispatchers.Main.immediate) {
        val query = text.trim()
        if (query.isEmpty()) return@withContext ToolResult(false, "Testo da cliccare mancante.")
        val root = activeRoot() ?: return@withContext noActiveWindow()
        val match = findBestTextMatch(root, query)
            ?: return@withContext elementNotFound(query)
        if (!match.node.isEnabled) {
            return@withContext ToolResult(false, "L'elemento \"${match.label}\" non è attivo.")
        }

        val cx = match.targetBounds.exactCenterX()
        val cy = match.targetBounds.exactCenterY()
        OverlayEffects.movePointer(cx, cy)

        var clicked = false
        match.clickable?.let { clickable ->
            clicked = runCatching { clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK) }
                .getOrDefault(false)
        }
        if (!clicked) {
            clicked = dispatchStroke(cx, cy, cx, cy, 55L)
        }
        OverlayEffects.ripple(cx, cy)

        if (clicked) {
            ToolResult(true, "Cliccato su \"${match.label}\".", settleMs = 430L)
        } else {
            ToolResult(false, "Impossibile cliccare su \"${match.label}\".", settleMs = 250L)
        }
    }

    suspend fun clickAt(x: Int, y: Int): ToolResult = withContext(Dispatchers.Main.immediate) {
        val size = readScreenSize()
        if (x !in 0 until size.width || y !in 0 until size.height) {
            return@withContext ToolResult(
                false,
                "Coordinate ($x, $y) fuori dallo schermo ${size.width}x${size.height}."
            )
        }
        OverlayEffects.movePointer(x.toFloat(), y.toFloat())
        val clicked = dispatchStroke(x.toFloat(), y.toFloat(), x.toFloat(), y.toFloat(), 55L)
        OverlayEffects.ripple(x.toFloat(), y.toFloat())
        if (clicked) {
            ToolResult(true, "Cliccato a ($x, $y).", settleMs = 430L)
        } else {
            ToolResult(false, "Impossibile cliccare a ($x, $y).", settleMs = 250L)
        }
    }

    suspend fun longPressByText(text: String, durationMs: Int = 700): ToolResult =
        withContext(Dispatchers.Main.immediate) {
            val query = text.trim()
            if (query.isEmpty()) return@withContext ToolResult(false, "Testo da premere mancante.")
            val root = activeRoot() ?: return@withContext noActiveWindow()
            val match = findBestTextMatch(root, query)
                ?: return@withContext elementNotFound(query)
            if (!match.node.isEnabled) {
                return@withContext ToolResult(false, "L'elemento \"${match.label}\" non è attivo.")
            }
            val cx = match.targetBounds.exactCenterX()
            val cy = match.targetBounds.exactCenterY()
            OverlayEffects.movePointer(cx, cy)
            val hold = durationMs.coerceIn(500, 3000)
            val ok = dispatchStroke(cx, cy, cx, cy, hold.toLong())
            OverlayEffects.ripple(cx, cy)
            if (ok) {
                ToolResult(true, "Pressione lunga su \"${match.label}\".", settleMs = 520L)
            } else {
                ToolResult(false, "Pressione lunga non riuscita su \"${match.label}\".", settleMs = 250L)
            }
        }

    suspend fun longPressAt(x: Int, y: Int, durationMs: Int = 700): ToolResult =
        withContext(Dispatchers.Main.immediate) {
            val size = readScreenSize()
            if (x !in 0 until size.width || y !in 0 until size.height) {
                return@withContext ToolResult(
                    false,
                    "Coordinate ($x, $y) fuori dallo schermo ${size.width}x${size.height}."
                )
            }
            OverlayEffects.movePointer(x.toFloat(), y.toFloat())
            val hold = durationMs.coerceIn(500, 3000)
            val ok = dispatchStroke(x.toFloat(), y.toFloat(), x.toFloat(), y.toFloat(), hold.toLong())
            OverlayEffects.ripple(x.toFloat(), y.toFloat())
            if (ok) {
                ToolResult(true, "Pressione lunga a ($x, $y).", settleMs = 520L)
            } else {
                ToolResult(false, "Pressione lunga non riuscita a ($x, $y).", settleMs = 250L)
            }
        }

    // ---------------------------------------------------------------------------------------------
    // Scroll
    // ---------------------------------------------------------------------------------------------

    /** [direction] is the finger direction on screen: "up" reveals content below. */
    suspend fun scroll(direction: String): ToolResult = withContext(Dispatchers.Main.immediate) {
        val dir = direction.trim().lowercase(Locale.ROOT)
        if (dir !in setOf("up", "down", "left", "right")) {
            return@withContext ToolResult(
                false,
                "Direzione non valida: usa up, down, left o right."
            )
        }
        val size = readScreenSize()
        val root = activeRoot()
        val scrollable = root?.let { findLargestScrollableBounds(it, size) }
        val area = scrollable ?: Rect(
            (size.width * 0.04f).toInt(),
            (size.height * 0.06f).toInt(),
            (size.width * 0.96f).toInt(),
            (size.height * 0.94f).toInt()
        )
        val cx = area.exactCenterX()
        val cy = area.exactCenterY()
        val dx = max(area.width() * 0.30f, 60f)
        val dy = max(area.height() * 0.30f, 60f)

        val sx: Float
        val sy: Float
        val ex: Float
        val ey: Float
        val label: String
        when (dir) {
            "up" -> {
                sx = cx; sy = cy + dy; ex = cx; ey = cy - dy; label = "verso l'alto"
            }
            "down" -> {
                sx = cx; sy = cy - dy; ex = cx; ey = cy + dy; label = "verso il basso"
            }
            "left" -> {
                sx = cx + dx; sy = cy; ex = cx - dx; ey = cy; label = "verso sinistra"
            }
            else -> {
                sx = cx - dx; sy = cy; ex = cx + dx; ey = cy; label = "verso destra"
            }
        }

        OverlayEffects.movePointer(sx, sy)
        val ok = dispatchStroke(sx, sy, ex, ey, 300L)
        OverlayEffects.ripple(sx, sy)
        if (ok) {
            ToolResult(true, "Scorrimento $label eseguito.", settleMs = 560L)
        } else {
            ToolResult(false, "Scorrimento non riuscito.", settleMs = 250L)
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Typing
    // ---------------------------------------------------------------------------------------------

    /** Writes into the focused editable field, or focuses the first visible editable field first. */
    suspend fun typeText(text: String): ToolResult = withContext(Dispatchers.Main.immediate) {
        if (text.isEmpty()) return@withContext ToolResult(false, "Testo da scrivere mancante.")
        val root = activeRoot() ?: return@withContext noActiveWindow()
        var target = findFocusedEditable(root) ?: findFirstEditable(root)
            ?: return@withContext ToolResult(
                false,
                "Nessun campo di testo modificabile visibile nella schermata corrente. Tocca prima il campo."
            )
        if (isPasswordNode(target)) {
            return@withContext ToolResult(
                false,
                "Sicurezza: SkyDive non può scrivere nei campi password."
            )
        }
        if (!target.isEnabled) {
            return@withContext ToolResult(false, "Il campo di testo non è attivo.")
        }

        if (!target.isFocused) {
            val bounds = Rect()
            target.getBoundsInScreen(bounds)
            if (bounds.width() > 0 && bounds.height() > 0) {
                val cx = bounds.exactCenterX()
                val cy = bounds.exactCenterY()
                OverlayEffects.movePointer(cx, cy)
                dispatchStroke(cx, cy, cx, cy, 55L)
                OverlayEffects.ripple(cx, cy)
                delay(240L)
                val refreshedRoot = activeRoot()
                if (refreshedRoot != null) {
                    target = findFocusedEditable(refreshedRoot)
                        ?: findFirstEditable(refreshedRoot)
                        ?: target
                }
                if (isPasswordNode(target)) {
                    return@withContext ToolResult(
                        false,
                        "Sicurezza: SkyDive non può scrivere nei campi password."
                    )
                }
            }
        }

        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        var ok = runCatching { target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args) }
            .getOrDefault(false)
        if (!ok) {
            runCatching { target.performAction(AccessibilityNodeInfo.ACTION_FOCUS) }
            ok = runCatching { target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args) }
                .getOrDefault(false)
        }

        if (ok) {
            ToolResult(true, "Testo scritto nel campo attivo.", settleMs = 480L)
        } else {
            ToolResult(
                false,
                "Impossibile scrivere nel campo di testo. Prova a toccare il campo e riprovare.",
                settleMs = 250L
            )
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Global actions
    // ---------------------------------------------------------------------------------------------

    fun pressBack(): ToolResult = performGlobal(
        action = GLOBAL_ACTION_BACK,
        okMessage = "Tornato indietro.",
        failMessage = "Azione Indietro non riuscita.",
        settleMs = 500L
    )

    fun pressHome(): ToolResult = performGlobal(
        action = GLOBAL_ACTION_HOME,
        okMessage = "Tornato alla schermata Home.",
        failMessage = "Azione Home non riuscita.",
        settleMs = 700L
    )

    fun openNotifications(): ToolResult = performGlobal(
        action = GLOBAL_ACTION_NOTIFICATIONS,
        okMessage = "Pannello delle notifiche aperto.",
        failMessage = "Impossibile aprire le notifiche.",
        settleMs = 650L
    )

    private fun performGlobal(
        action: Int,
        okMessage: String,
        failMessage: String,
        settleMs: Long
    ): ToolResult {
        val ok = runCatching { performGlobalAction(action) }.getOrDefault(false)
        return ToolResult(ok, if (ok) okMessage else failMessage, settleMs = if (ok) settleMs else 200L)
    }

    // ---------------------------------------------------------------------------------------------
    // Internal helpers
    // ---------------------------------------------------------------------------------------------

    private fun activeRoot(): AccessibilityNodeInfo? =
        runCatching { rootInActiveWindow }.getOrNull()

    private fun noActiveWindow(): ToolResult =
        ToolResult(false, "Nessuna schermata attiva leggibile. Riprova tra un istante.", settleMs = 350L)

    private fun elementNotFound(query: String): ToolResult =
        ToolResult(
            false,
            "Nessun elemento con testo \"$query\" trovato nella schermata corrente. " +
                "Controlla l'istantanea current_ui e usa il testo esatto o le coordinate."
        )

    private fun collectVisibleNodes(root: AccessibilityNodeInfo, limit: Int = 800): List<AccessibilityNodeInfo> {
        val result = ArrayList<AccessibilityNodeInfo>(min(limit, 128))
        val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        queue.add(root to 0)
        while (queue.isNotEmpty() && result.size < limit) {
            val (node, depth) = queue.removeFirst()
            if (depth > MAX_SEARCH_DEPTH) continue
            if (!runCatching { node.isVisibleToUser }.getOrDefault(false)) continue
            result.add(node)
            val childCount = runCatching { node.childCount }.getOrDefault(0)
            for (i in 0 until min(childCount, MAX_CHILDREN_PER_NODE)) {
                val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
                queue.add(child to depth + 1)
            }
        }
        return result
    }

    private fun findBestTextMatch(root: AccessibilityNodeInfo, query: String): TextTarget? {
        val q = normalize(query)
        if (q.isEmpty()) return null
        var best: TextTarget? = null
        var bestScore = -1

        for (node in collectVisibleNodes(root)) {
            val labels = ArrayList<String>(3)
            runCatching { node.text?.toString() }.getOrNull()?.let { labels.add(it) }
            runCatching { node.contentDescription?.toString() }.getOrNull()?.let { labels.add(it) }
            if (runCatching { node.isEditable }.getOrDefault(false)) {
                runCatching { node.hintText?.toString() }.getOrNull()?.let { labels.add(it) }
            }

            var nodeScore = -1
            var nodeLabel = ""
            for (raw in labels) {
                val label = collapseWhitespace(raw)
                if (label.isBlank()) continue
                val n = normalize(label)
                val matchScore = when {
                    n == q -> 120
                    q.length >= 2 && n.startsWith(q) -> 92 - min(n.length - q.length, 20)
                    q.length >= 2 && n.contains(q) -> 76 - min(n.length - q.length, 20)
                    else -> 0
                }
                if (matchScore > nodeScore) {
                    nodeScore = matchScore
                    nodeLabel = label
                }
            }
            if (nodeScore <= 0) continue

            val nodeBounds = Rect()
            runCatching { node.getBoundsInScreen(nodeBounds) }
            if (nodeBounds.width() <= 0 || nodeBounds.height() <= 0) continue

            val clickable = findClickableSelfOrAncestor(node)
            val clickableBounds = clickable?.let { c ->
                Rect().also { runCatching { c.getBoundsInScreen(it) } }
                    .takeIf { it.width() > 0 && it.height() > 0 }
            }
            val targetBounds = clickableBounds ?: nodeBounds
            val score = nodeScore + if (clickable != null) 18 else 0
            if (score > bestScore) {
                bestScore = score
                best = TextTarget(
                    node = node,
                    label = nodeLabel.take(80),
                    clickable = clickable,
                    targetBounds = targetBounds
                )
            }
        }
        return best
    }

    /** True if the node or one of its closest ancestors is a password field. */
    private fun isPasswordNode(node: AccessibilityNodeInfo): Boolean {
        var current: AccessibilityNodeInfo? = node
        var depth = 0
        while (current != null && depth < 5) {
            if (runCatching { current!!.isPassword }.getOrDefault(false)) return true
            current = runCatching { current!!.parent }.getOrNull()
            depth++
        }
        return false
    }

    private fun findClickableSelfOrAncestor(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var current: AccessibilityNodeInfo? = node
        var depth = 0
        while (current != null && depth < 8) {
            if (runCatching { current!!.isClickable && current!!.isEnabled }.getOrDefault(false)) {
                return current
            }
            current = runCatching { current!!.parent }.getOrNull()
            depth++
        }
        return null
    }

    private fun findFocusedEditable(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val focused = runCatching { root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }.getOrNull()
        if (focused != null &&
            runCatching { focused.isEditable && focused.isVisibleToUser && focused.isEnabled }.getOrDefault(false)
        ) {
            return focused
        }
        return collectVisibleNodes(root).firstOrNull { node ->
            runCatching { node.isEditable && node.isFocused && node.isVisibleToUser && node.isEnabled }
                .getOrDefault(false)
        }
    }

    private fun findFirstEditable(root: AccessibilityNodeInfo): AccessibilityNodeInfo? =
        collectVisibleNodes(root).firstOrNull { node ->
            val visibleAndEditable = runCatching {
                node.isEditable && node.isVisibleToUser && node.isEnabled
            }.getOrDefault(false)
            if (!visibleAndEditable) return@firstOrNull false
            val bounds = Rect()
            runCatching { node.getBoundsInScreen(bounds) }
            bounds.width() > 0 && bounds.height() > 0
        }

    private fun findLargestScrollableBounds(root: AccessibilityNodeInfo, size: ScreenSize): Rect? {
        var best: Rect? = null
        var bestArea = 0L
        for (node in collectVisibleNodes(root, limit = 500)) {
            if (!runCatching { node.isScrollable && node.isVisibleToUser && node.isEnabled }.getOrDefault(false)) {
                continue
            }
            val rect = Rect()
            runCatching { node.getBoundsInScreen(rect) }
            if (!rect.intersect(0, 0, size.width, size.height)) continue
            if (rect.width() < 80 || rect.height() < 80) continue
            val area = rect.width().toLong() * rect.height().toLong()
            if (area > bestArea) {
                bestArea = area
                best = Rect(rect)
            }
        }
        return best
    }

    private suspend fun dispatchStroke(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        durationMs: Long
    ): Boolean = withContext(Dispatchers.Main.immediate) {
        val path = Path().apply {
            moveTo(startX, startY)
            lineTo(endX, endY)
        }
        val stroke = GestureDescription.StrokeDescription(
            path,
            0L,
            durationMs.coerceIn(20L, 60_000L)
        )
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        withTimeoutOrNull(6_000L) {
            suspendCancellableCoroutine { continuation ->
                val callback = object : AccessibilityService.GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        if (continuation.isActive) continuation.resume(true)
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        if (continuation.isActive) continuation.resume(false)
                    }
                }
                val dispatched = runCatching { dispatchGesture(gesture, callback, null) }
                    .getOrDefault(false)
                if (!dispatched && continuation.isActive) continuation.resume(false)
            }
        } ?: false
    }

    private fun readScreenSize(): ScreenSize {
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.currentWindowMetrics.bounds
            ScreenSize(bounds.width(), bounds.height())
        } else {
            @Suppress("DEPRECATION")
            val dm = DisplayMetrics().also { wm.defaultDisplay.getRealMetrics(it) }
            ScreenSize(dm.widthPixels, dm.heightPixels)
        }
    }

    private fun appLabelFor(packageName: String): String {
        if (packageName.isBlank()) return ""
        return runCatching {
            packageManager.getApplicationLabel(applicationInfo(packageManager, packageName)).toString()
        }.getOrDefault(packageName)
    }

    private fun applicationInfo(pm: PackageManager, packageName: String) =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.getApplicationInfo(packageName, 0)
        }

    private fun queryLauncherActivities(pm: PackageManager, intent: Intent): List<ResolveInfo> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(intent, 0)
        }

    private fun scoreApp(q: String, label: String, pkg: String): Int = when {
        label == q -> 120
        pkg == q -> 110
        q.isNotEmpty() && label.startsWith(q) -> 95 - min(label.length - q.length, 18)
        q.isNotEmpty() && label.contains(q) -> 80 - min(label.length - q.length, 18)
        q.length >= 4 && label.length >= 3 && q.contains(label) -> 70
        q.isNotEmpty() && pkg.contains(q) -> 55
        else -> 0
    }

    private fun cleanText(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        val collapsed = collapseWhitespace(raw)
        return if (collapsed.length > MAX_TEXT_LENGTH) {
            collapsed.take(MAX_TEXT_LENGTH - 1).trimEnd() + "…"
        } else {
            collapsed
        }
    }

    private fun collapseWhitespace(raw: String): String = raw.replace(WHITESPACE_REGEX, " ").trim()

    private fun normalize(raw: String): String =
        Normalizer.normalize(raw.lowercase(Locale.ROOT), Normalizer.Form.NFD)
            .replace(MARKS_REGEX, "")
            .replace(PUNCTUATION_REGEX, " ")
            .replace(WHITESPACE_REGEX, " ")
            .trim()

    companion object {
        @Volatile
        private var instance: SkyDiveAccessibilityService? = null

        fun current(): SkyDiveAccessibilityService? = instance

        /** Checks both the secure setting and AccessibilityManager for the enabled service. */
        fun isEnabled(context: Context): Boolean {
            val expected = ComponentName(context.packageName, SkyDiveAccessibilityService::class.java.name)
            val enabledSetting = runCatching {
                Settings.Secure.getString(
                    context.contentResolver,
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
                )
            }.getOrNull().orEmpty()
            if (enabledSetting.isNotBlank()) {
                val splitter = TextUtils.SimpleStringSplitter(':')
                splitter.setString(enabledSetting)
                for (entry in splitter) {
                    val component = ComponentName.unflattenFromString(entry)
                    if (component == expected) return true
                }
            }
            val manager = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
            return manager?.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
                ?.any { info ->
                    val serviceInfo = info.resolveInfo?.serviceInfo
                    serviceInfo != null &&
                        ComponentName(serviceInfo.packageName, serviceInfo.name) == expected
                } == true
        }

        private const val MAX_UI_NODES = 120
        private const val MAX_SNAPSHOT_VISITED = 600
        private const val MAX_SEARCH_DEPTH = 45
        private const val MAX_UI_DEPTH = 45
        private const val MAX_CHILDREN_PER_NODE = 60
        private const val MAX_TEXT_LENGTH = 140
        private val WHITESPACE_REGEX = Regex("\\s+")
        private val MARKS_REGEX = Regex("\\p{M}+")
        private val PUNCTUATION_REGEX = Regex("[\\p{Punct}]")
    }
}
