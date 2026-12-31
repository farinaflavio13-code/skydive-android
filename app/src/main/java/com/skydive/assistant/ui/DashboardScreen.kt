package com.skydive.assistant.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Accessibility
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.skydive.assistant.data.ActionLogEntry
import com.skydive.assistant.data.AgentConfig
import com.skydive.assistant.data.AgentEngine
import com.skydive.assistant.data.AgentMode
import com.skydive.assistant.data.HistoryEntry
import com.skydive.assistant.ui.theme.SkyBackground
import com.skydive.assistant.ui.theme.SkyCyan
import com.skydive.assistant.ui.theme.SkyGreen
import com.skydive.assistant.ui.theme.SkyIndigo
import com.skydive.assistant.ui.theme.SkyMuted
import com.skydive.assistant.ui.theme.SkyOrange
import com.skydive.assistant.ui.theme.SkyOutline
import com.skydive.assistant.ui.theme.SkySurface
import com.skydive.assistant.ui.theme.SkyTeal
import com.skydive.assistant.ui.theme.SkyText
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun DashboardScreen(
    viewModel: MainViewModel,
    onOpenSettings: () -> Unit
) {
    val config by viewModel.config.collectAsStateWithLifecycle()
    val history by viewModel.history.collectAsStateWithLifecycle()
    val behavior by viewModel.behavior.collectAsStateWithLifecycle()
    val permissions by viewModel.permissions.collectAsStateWithLifecycle()
    val running by viewModel.overlayRunning.collectAsStateWithLifecycle()

    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val showMessage: (String) -> Unit = { message ->
        scope.launch { snackbarHostState.showSnackbar(message) }
    }

    val micLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { viewModel.refreshPermissions() }
    val locationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { viewModel.refreshPermissions() }
    val notificationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { viewModel.refreshPermissions() }

    val openOverlaySettings: () -> Unit = {
        val packageUri = Uri.parse("package:${context.packageName}")
        val openedWithPackage = runCatching {
            context.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, packageUri))
        }.isSuccess
        if (!openedWithPackage) {
            runCatching { context.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)) }
        }
    }
    val openAccessibilitySettings: () -> Unit = {
        runCatching { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
    }

    val toggleOverlay: () -> Unit = {
        if (running) {
            viewModel.stopOverlay()
            showMessage("Overlay SkyDive chiuso.")
        } else {
            when (val result = viewModel.startOverlay()) {
                is StartOverlayResult.Started ->
                    showMessage("SkyDive è in volo: tocca la bolla per parlare.")

                is StartOverlayResult.MissingPermissions ->
                    showMessage("Concedi prima: ${result.labels.joinToString(", ")}.")

                is StartOverlayResult.Error ->
                    showMessage(result.message)
            }
        }
    }

    Scaffold(
        containerColor = SkyBackground,
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 36.dp),
            verticalArrangement = Arrangement.spacedBy(13.dp)
        ) {
            item { DashboardHeader(onOpenSettings) }

            item { ApiStatusCard(config = config, engine = behavior.engine, onOpenSettings = onOpenSettings) }

            item {
                SessionHero(
                    running = running,
                    mode = behavior.mode,
                    onModeChange = viewModel::setMode,
                    onToggle = toggleOverlay
                )
            }

            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = "Accessi al dispositivo",
                            color = SkyText,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "${permissions.requiredGrantedCount}/3 accessi necessari attivi",
                            color = SkyMuted,
                            fontSize = 12.sp
                        )
                    }
                    IconButton(
                        onClick = {
                            viewModel.refreshPermissions()
                            showMessage("Stato dei permessi aggiornato.")
                        }
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "Verifica stato permessi",
                            tint = SkyMuted
                        )
                    }
                }
            }

            item {
                PermissionCard(
                    icon = Icons.Rounded.Mic,
                    title = "Microfono",
                    description = "Ascolta i comandi vocali solo quando tocchi la bolla.",
                    granted = permissions.microphone,
                    required = true,
                    actionLabel = "Consenti",
                    actionAccent = SkyTeal,
                    onAction = { micLauncher.launch(Manifest.permission.RECORD_AUDIO) }
                )
            }

            item {
                PermissionCard(
                    icon = Icons.Rounded.Layers,
                    title = "Overlay sopra altre app",
                    description = "Mostra bolla, HUD, puntatore e indicazioni sopra le altre app.",
                    granted = permissions.overlay,
                    required = true,
                    actionLabel = "Consenti",
                    actionAccent = SkyCyan,
                    onAction = openOverlaySettings
                )
            }

            item {
                PermissionCard(
                    icon = Icons.Rounded.Accessibility,
                    title = "Servizio di Accessibilità",
                    description = "Legge la schermata ed esegue tocchi, scorrimenti, scrittura e apertura app.",
                    granted = permissions.accessibility,
                    required = true,
                    actionLabel = "Apri",
                    actionAccent = SkyOrange,
                    onAction = openAccessibilitySettings
                )
            }

            item {
                PermissionCard(
                    icon = Icons.Rounded.LocationOn,
                    title = "Posizione",
                    description = "Solo per il comando vocale che chiede dove ti trovi (GPS).",
                    granted = permissions.location,
                    required = false,
                    actionLabel = "Consenti",
                    actionAccent = SkyIndigo,
                    onAction = {
                        locationLauncher.launch(
                            arrayOf(
                                Manifest.permission.ACCESS_FINE_LOCATION,
                                Manifest.permission.ACCESS_COARSE_LOCATION
                            )
                        )
                    }
                )
            }

            if (permissions.notificationsRequired) {
                item {
                    PermissionCard(
                        icon = Icons.Rounded.Notifications,
                        title = "Notifiche",
                        description = "Mostra la notifica di sessione con il pulsante per chiudere l'overlay.",
                        granted = permissions.notifications,
                        required = false,
                        actionLabel = "Consenti",
                        actionAccent = SkyMuted,
                        onAction = { notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }
                    )
                }
            }

            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Cronologia",
                        color = SkyText,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                    if (history.isNotEmpty()) {
                        Spacer(Modifier.width(8.dp))
                        StatusPill("${history.size}", SkyCyan)
                    }
                    Spacer(Modifier.weight(1f))
                    if (history.isNotEmpty()) {
                        IconButton(
                            onClick = {
                                viewModel.clearHistory()
                                showMessage("Cronologia cancellata.")
                            }
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteOutline,
                                contentDescription = "Cancella cronologia",
                                tint = SkyMuted
                            )
                        }
                    }
                }
            }

            if (history.isEmpty()) {
                item { EmptyHistoryCard() }
            } else {
                items(history, key = { it.id }) { entry ->
                    HistoryCard(entry)
                }
            }
        }
    }
}

@Composable
private fun DashboardHeader(onOpenSettings: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(46.dp)
                .clip(RoundedCornerShape(15.dp))
                .background(Brush.linearGradient(listOf(SkyTeal, SkyCyan))),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.Mic,
                contentDescription = null,
                tint = Color(0xFF042F2E),
                modifier = Modifier.size(25.dp)
            )
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 12.dp)
        ) {
            Text(
                text = "SkyDive",
                color = SkyText,
                fontSize = 26.sp,
                fontWeight = FontWeight.ExtraBold,
                lineHeight = 29.sp
            )
            Text(
                text = "Agente AI vocale per Android",
                color = SkyMuted,
                fontSize = 12.5.sp
            )
        }
        Surface(
            shape = CircleShape,
            color = SkySurface,
            border = BorderStroke(1.dp, SkyOutline.copy(alpha = 0.6f))
        ) {
            IconButton(onClick = onOpenSettings) {
                Icon(
                    imageVector = Icons.Rounded.Settings,
                    contentDescription = "Apri impostazioni",
                    tint = SkyText
                )
            }
        }
    }
}

@Composable
private fun ApiStatusCard(
    config: AgentConfig,
    engine: AgentEngine,
    onOpenSettings: () -> Unit
) {
    val local = engine == AgentEngine.LOCAL
    val configured = local || config.isConfigured
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = if (configured) SkySurface else Color(0xFF23180F),
        border = BorderStroke(
            1.dp,
            if (configured) SkyOutline.copy(alpha = 0.55f) else SkyOrange.copy(alpha = 0.4f)
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background((if (configured) SkyTeal else SkyOrange).copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Layers,
                    contentDescription = null,
                    tint = if (configured) SkyTeal else SkyOrange,
                    modifier = Modifier.size(20.dp)
                )
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 11.dp)
            ) {
                Text(
                    text = when {
                        local -> "Motore locale selezionato"
                        configured -> "Motore AI pronto"
                        else -> "Configura il motore AI"
                    },
                    color = SkyText,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = when {
                        local -> "EmbeddingGemma 2 sul telefono · nessuna API Key · download ~157 MB al primo uso"
                        configured -> "${config.model} · API Key cifrata sul dispositivo"
                        else -> "Aggiungi la tua API Key OpenAI o compatibile, oppure passa al motore locale."
                    },
                    color = SkyMuted,
                    fontSize = 12.sp,
                    lineHeight = 16.5.sp
                )
            }
            if (configured) {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = "Motore AI configurato",
                    tint = SkyTeal,
                    modifier = Modifier.size(22.dp)
                )
            } else {
                TextButton(
                    onClick = onOpenSettings,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = "Configura",
                        color = SkyOrange,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp
                    )
                }
            }
        }
    }
}

@Composable
private fun SessionHero(
    running: Boolean,
    mode: AgentMode,
    onModeChange: (AgentMode) -> Unit,
    onToggle: () -> Unit
) {
    val shape = RoundedCornerShape(28.dp)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(
                Brush.linearGradient(
                    listOf(Color(0xFF0B2B3C), Color(0xFF0B1B2E), Color(0xFF1B1730))
                )
            )
            .border(
                1.dp,
                Brush.linearGradient(listOf(SkyTeal.copy(alpha = 0.55f), SkyOrange.copy(alpha = 0.4f))),
                shape
            )
            .padding(20.dp)
    ) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusPill(
                    text = if (running) "In volo" else "A terra",
                    color = if (running) SkyGreen else SkyTeal
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (running) "Sessione attiva" else "Sessione pronta",
                    color = SkyMuted,
                    fontSize = 12.sp
                )
                Spacer(Modifier.weight(1f))
                Icon(
                    imageVector = Icons.Rounded.GraphicEq,
                    contentDescription = null,
                    tint = if (running) SkyTeal else SkyMuted,
                    modifier = Modifier.size(18.dp)
                )
            }
            Spacer(Modifier.height(12.dp))
            Text(
                text = if (running) "SkyDive è in volo" else "Pronto al decollo",
                color = SkyText,
                fontSize = 26.sp,
                fontWeight = FontWeight.Bold,
                lineHeight = 30.sp
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = if (running) {
                    "Tocca la bolla per parlare o interrompere. Stop nell'HUD ferma il comando. " +
                        "Doppio tocco sulla bolla per chiudere tutto."
                } else {
                    "Parla: SkyDive legge la schermata, esegue i passaggi e ti risponde. " +
                        "In Guida mostra dove toccare senza agire."
                },
                color = SkyMuted,
                fontSize = 13.sp,
                lineHeight = 18.5.sp
            )
            Spacer(Modifier.height(16.dp))
            Text(
                text = "MODALITÀ",
                color = SkyMuted,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.2.sp
            )
            Spacer(Modifier.height(8.dp))
            ModeSelector(mode = mode, onModeChange = onModeChange)
            Spacer(Modifier.height(16.dp))
            GradientButton(
                text = if (running) "Chiudi SkyDive Overlay" else "Avvia SkyDive Overlay",
                icon = if (running) Icons.Rounded.Close else Icons.Rounded.PlayArrow,
                onClick = onToggle,
                colors = if (running) {
                    listOf(Color(0xFF7F1D1D), Color(0xFF9C241E))
                } else {
                    listOf(SkyTeal, SkyCyan)
                },
                contentColor = if (running) Color.White else Color(0xFF042F2E)
            )
            Spacer(Modifier.height(9.dp))
            Text(
                text = "1 tocco: parla o interrompi  ·  doppio tocco: chiudi overlay",
                color = SkyMuted.copy(alpha = 0.85f),
                fontSize = 11.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun EmptyHistoryCard() {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = SkySurface,
        border = BorderStroke(1.dp, SkyOutline.copy(alpha = 0.5f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(SkyCyan.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.History,
                    contentDescription = null,
                    tint = SkyCyan,
                    modifier = Modifier.size(22.dp)
                )
            }
            Column(Modifier.padding(start = 12.dp)) {
                Text(
                    text = "Nessun comando eseguito",
                    color = SkyText,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = "Avvia l'overlay, tocca la bolla e pronuncia un comando. " +
                        "Qui troverai risposta e registro delle azioni.",
                    color = SkyMuted,
                    fontSize = 12.sp,
                    lineHeight = 17.sp
                )
            }
        }
    }
}

@Composable
private fun HistoryCard(entry: HistoryEntry) {
    var expanded by rememberSaveable(entry.id) { mutableStateOf(false) }
    val accent = if (entry.success) SkyTeal else SkyOrange

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = SkySurface,
        border = BorderStroke(1.dp, SkyOutline.copy(alpha = 0.55f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .clickable { expanded = !expanded }
                .padding(14.dp)
        ) {
            Row(verticalAlignment = Alignment.Top) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(accent.copy(alpha = 0.13f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (entry.success) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(19.dp)
                    )
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 11.dp)
                ) {
                    Text(
                        text = "“${entry.command}”",
                        color = SkyText,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        lineHeight = 19.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        StatusPill(entry.mode.ifBlank { "Drive" }, SkyCyan)
                        StatusPill(if (entry.success) "Completato" else "Non riuscito", accent)
                        Text(
                            text = formatTimestamp(entry.timestamp),
                            color = SkyMuted,
                            fontSize = 11.sp,
                            maxLines = 1,
                            textAlign = TextAlign.End,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                Icon(
                    imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = if (expanded) "Nascondi dettagli" else "Mostra dettagli",
                    tint = SkyMuted,
                    modifier = Modifier.size(22.dp)
                )
            }

            AnimatedVisibility(visible = expanded) {
                Column(Modifier.padding(top = 12.dp)) {
                    HorizontalDivider(color = SkyOutline.copy(alpha = 0.5f))
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "RISPOSTA",
                        color = SkyMuted,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = entry.response.ifBlank { "Nessuna risposta." },
                        color = SkyText.copy(alpha = 0.9f),
                        fontSize = 13.5.sp,
                        lineHeight = 19.sp
                    )
                    if (entry.actions.isNotEmpty()) {
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = "AZIONI (${entry.actions.size})",
                            color = SkyMuted,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.sp
                        )
                        Spacer(Modifier.height(6.dp))
                        entry.actions.forEachIndexed { index, action ->
                            ActionLogRow(index = index, action = action)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ActionLogRow(index: Int, action: ActionLogEntry) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.Top
    ) {
        Box(
            modifier = Modifier
                .size(22.dp)
                .clip(CircleShape)
                .background(SkyTeal.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "${index + 1}",
                color = SkyTeal,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold
            )
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(start = 8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = toolDisplayName(action.tool),
                    color = SkyText,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.width(6.dp))
                StatusPill(if (action.ok) "ok" else "errore", if (action.ok) SkyTeal else SkyOrange)
            }
            if (action.input.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "Input: ${action.input}",
                    color = SkyMuted,
                    fontSize = 11.5.sp,
                    lineHeight = 15.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.height(2.dp))
            Text(
                text = action.message,
                color = SkyText.copy(alpha = 0.86f),
                fontSize = 12.5.sp,
                lineHeight = 17.sp
            )
        }
    }
}

private fun toolDisplayName(tool: String): String = when (tool) {
    "open_app" -> "Apri app"
    "click" -> "Tocco"
    "long_press" -> "Pressione lunga"
    "scroll" -> "Scorrimento"
    "type_text" -> "Scrittura"
    "press_back" -> "Indietro"
    "press_home" -> "Home"
    "open_notifications" -> "Notifiche"
    "set_flashlight" -> "Torcia"
    "get_battery" -> "Batteria"
    "get_location" -> "Posizione"
    "annotate_screen" -> "Indicazione"
    "clear_annotations" -> "Pulizia indicazioni"
    else -> tool
}

private fun formatTimestamp(timestamp: Long): String = runCatching {
    SimpleDateFormat("d MMM, HH:mm", Locale.ITALIAN).format(Date(timestamp))
}.getOrDefault("")
