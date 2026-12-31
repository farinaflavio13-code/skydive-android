package com.skydive.assistant.ui

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.background
import com.skydive.assistant.data.ActionSpeed
import com.skydive.assistant.data.AgentEngine
import com.skydive.assistant.data.ThinkingMode
import com.skydive.assistant.data.VoiceBackend
import com.skydive.assistant.ui.theme.SkyBackground
import com.skydive.assistant.ui.theme.SkyBlue
import com.skydive.assistant.ui.theme.SkyBlueSoft
import com.skydive.assistant.ui.theme.SkyCyan
import com.skydive.assistant.ui.theme.SkyMuted
import com.skydive.assistant.ui.theme.SkyOrange
import com.skydive.assistant.ui.theme.SkyOutline
import com.skydive.assistant.ui.theme.SkySurface
import com.skydive.assistant.ui.theme.SkyTeal
import com.skydive.assistant.ui.theme.SkyText
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

private val SUGGESTED_MODELS = listOf("gpt-4o-mini", "gpt-4o", "gpt-4.1-mini", "gpt-4.1")

@Composable
fun SettingsScreen(
    viewModel: MainViewModel,
    onBack: () -> Unit
) {
    val config by viewModel.config.collectAsStateWithLifecycle()
    val behavior by viewModel.behavior.collectAsStateWithLifecycle()
    val context = LocalContext.current

    var apiKey by rememberSaveable { mutableStateOf(config.apiKey) }
    var baseUrl by rememberSaveable { mutableStateOf(config.baseUrl) }
    var model by rememberSaveable { mutableStateOf(config.model) }
    var selectedSpeedName by rememberSaveable { mutableStateOf(behavior.actionSpeed.name) }
    var selectedEngineName by rememberSaveable { mutableStateOf(behavior.engine.name) }
    var selectedVoiceName by rememberSaveable { mutableStateOf(behavior.voiceBackend.name) }
    var selectedThinkingName by rememberSaveable { mutableStateOf(behavior.thinkingMode.name) }
    var showKey by rememberSaveable { mutableStateOf(false) }
    var apiKeyError by rememberSaveable { mutableStateOf(false) }
    var baseUrlError by rememberSaveable { mutableStateOf(false) }
    var modelError by rememberSaveable { mutableStateOf(false) }

    val selectedSpeed = ActionSpeed.entries.firstOrNull { it.name == selectedSpeedName }
        ?: ActionSpeed.BALANCED
    val selectedEngine = AgentEngine.entries.firstOrNull { it.name == selectedEngineName }
        ?: AgentEngine.API
    val selectedVoice = VoiceBackend.entries.firstOrNull { it.name == selectedVoiceName }
        ?: VoiceBackend.AUTO
    val selectedThinking = ThinkingMode.entries.firstOrNull { it.name == selectedThinkingName }
        ?: ThinkingMode.OFF

    val saveSettings: () -> Unit = {
        val cleanKey = apiKey.trim()
        val cleanUrl = baseUrl.trim()
        val cleanModel = model.trim()
        if (selectedEngine == AgentEngine.API) {
            apiKeyError = cleanKey.isEmpty()
            modelError = cleanModel.isEmpty()
            baseUrlError = !isValidBaseUrl(cleanUrl)
            if (!apiKeyError && !modelError && !baseUrlError) {
                viewModel.saveConfig(cleanKey, cleanUrl, cleanModel)
                viewModel.setEngine(selectedEngine)
                viewModel.setActionSpeed(selectedSpeed)
                viewModel.setVoiceBackend(selectedVoice)
                viewModel.setThinkingMode(selectedThinking)
                Toast.makeText(context, "Impostazioni salvate", Toast.LENGTH_SHORT).show()
                onBack()
            }
        } else {
            apiKeyError = false
            modelError = false
            baseUrlError = false
            if (cleanKey.isNotEmpty() && cleanModel.isNotEmpty() && isValidBaseUrl(cleanUrl)) {
                viewModel.saveConfig(cleanKey, cleanUrl, cleanModel)
            }
            viewModel.setEngine(selectedEngine)
            viewModel.setActionSpeed(selectedSpeed)
            viewModel.setVoiceBackend(selectedVoice)
            viewModel.setThinkingMode(selectedThinking)
            Toast.makeText(context, "Impostazioni salvate", Toast.LENGTH_SHORT).show()
            onBack()
        }
    }

    Scaffold(containerColor = SkyBackground) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(top = 8.dp, bottom = 36.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    shape = CircleShape,
                    color = SkySurface,
                    border = BorderStroke(1.dp, SkyOutline.copy(alpha = 0.6f))
                ) {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Torna alla dashboard",
                            tint = SkyText
                        )
                    }
                }
                Column(Modifier.padding(start = 12.dp)) {
                    Text(
                        text = "Impostazioni",
                        color = SkyText,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Motore AI, comportamento e sicurezza",
                        color = SkyMuted,
                        fontSize = 12.5.sp
                    )
                }
            }

            SkyCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(RoundedCornerShape(13.dp))
                            .background(SkyTeal.copy(alpha = 0.13f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Lock,
                            contentDescription = null,
                            tint = SkyTeal,
                            modifier = Modifier.size(21.dp)
                        )
                    }
                    Column(Modifier.padding(start = 11.dp)) {
                        Text(
                            text = "Motore AI",
                            color = SkyText,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = if (selectedEngine == AgentEngine.LOCAL) {
                                "Modello decisionale sul telefono, senza API Key"
                            } else {
                                "OpenAI o endpoint compatibile"
                            },
                            color = SkyMuted,
                            fontSize = 12.sp
                        )
                    }
                }

                Spacer(Modifier.height(14.dp))
                Text(
                    text = "Motore",
                    color = SkyText,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AgentEngine.entries.forEach { engine ->
                        SelectableChip(
                            label = engine.label,
                            selected = selectedEngine == engine,
                            onClick = { selectedEngineName = engine.name }
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = engineDescription(selectedEngine),
                    color = SkyMuted,
                    fontSize = 12.sp,
                    lineHeight = 17.sp
                )

                Spacer(Modifier.height(14.dp))
                HorizontalDivider(color = SkyOutline.copy(alpha = 0.5f))
                Spacer(Modifier.height(14.dp))
                Text(
                    text = "Motore API",
                    color = SkyText,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(8.dp))

                OutlinedTextField(
                    value = apiKey,
                    onValueChange = {
                        apiKey = it
                        apiKeyError = false
                    },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("API Key") },
                    placeholder = { Text("sk-…") },
                    singleLine = true,
                    isError = apiKeyError,
                    visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    trailingIcon = {
                        IconButton(onClick = { showKey = !showKey }) {
                            Icon(
                                imageVector = if (showKey) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                contentDescription = if (showKey) "Nascondi API Key" else "Mostra API Key"
                            )
                        }
                    },
                    supportingText = {
                        Text(
                            when {
                                apiKeyError -> "Inserisci una API Key."
                                selectedEngine == AgentEngine.LOCAL ->
                                    "Non serve con il motore Locale. Resta salvata per il motore API."
                                else -> "Salvata cifrata sul dispositivo con Android Keystore."
                            }
                        )
                    },
                    shape = RoundedCornerShape(14.dp),
                    colors = skyFieldColors()
                )

                Spacer(Modifier.height(8.dp))

                OutlinedTextField(
                    value = model,
                    onValueChange = {
                        model = it
                        modelError = false
                    },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Modello") },
                    placeholder = { Text("gpt-4o-mini") },
                    singleLine = true,
                    isError = modelError,
                    supportingText = {
                        Text(
                            if (modelError) "Inserisci un nome di modello."
                            else "Scegli un suggerimento o scrivi il nome esatto del modello."
                        )
                    },
                    shape = RoundedCornerShape(14.dp),
                    colors = skyFieldColors()
                )

                Spacer(Modifier.height(4.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SUGGESTED_MODELS.forEach { suggested ->
                        SelectableChip(
                            label = suggested,
                            selected = model.trim() == suggested,
                            onClick = {
                                model = suggested
                                modelError = false
                            }
                        )
                    }
                }

                Spacer(Modifier.height(14.dp))

                OutlinedTextField(
                    value = baseUrl,
                    onValueChange = {
                        baseUrl = it
                        baseUrlError = false
                    },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("URL base API") },
                    placeholder = { Text("https://api.openai.com/v1") },
                    singleLine = true,
                    isError = baseUrlError,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    supportingText = {
                        Text(
                            if (baseUrlError) "Inserisci un URL valido che inizia con https:// o http://."
                            else "OpenAI: https://api.openai.com/v1 · endpoint locali: http://…"
                        )
                    },
                    shape = RoundedCornerShape(14.dp),
                    colors = skyFieldColors()
                )
            }

            Surface(
                shape = RoundedCornerShape(22.dp),
                color = SkyBlueSoft,
                border = BorderStroke(1.dp, SkyOutline)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Lock,
                        contentDescription = null,
                        tint = SkyBlue,
                        modifier = Modifier.size(18.dp)
                    )
                    Column(Modifier.padding(start = 10.dp)) {
                        Text(
                            text = "Privacy e sicurezza",
                            color = SkyText,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = "La API Key è cifrata sul dispositivo con Android Keystore e viene inviata " +
                                "solo all'endpoint scelto. Con il motore Locale il modello gira sul telefono " +
                                "e nessun dato esce dal dispositivo. Con il riconoscimento vocale Automatico " +
                                "l'audio del microfono viene trascritto dal servizio vocale del telefono " +
                                "(ad esempio Google); scegli Locale (Vosk) per tenere l'audio sul dispositivo. " +
                                "Lo schermo viene letto come testo dell'interfaccia: nessuna immagine o " +
                                "registrazione viene salvata. Usa HTTPS; HTTP in chiaro è accettato solo per " +
                                "endpoint locali.",
                            color = SkyMuted,
                            fontSize = 12.sp,
                            lineHeight = 17.sp
                        )
                    }
                }
            }

            SkyCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(RoundedCornerShape(13.dp))
                            .background(SkyOrange.copy(alpha = 0.13f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.GraphicEq,
                            contentDescription = null,
                            tint = SkyOrange,
                            modifier = Modifier.size(21.dp)
                        )
                    }
                    Column(Modifier.padding(start = 11.dp)) {
                        Text(
                            text = "Comportamento",
                            color = SkyText,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Velocità e protezioni dell'agente",
                            color = SkyMuted,
                            fontSize = 12.sp
                        )
                    }
                }

                Spacer(Modifier.height(14.dp))
                Text(
                    text = "Velocità azioni",
                    color = SkyText,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = "Regola il movimento del puntatore e le pause tra i passaggi.",
                    color = SkyMuted,
                    fontSize = 12.sp,
                    lineHeight = 17.sp
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ActionSpeed.entries.forEach { speed ->
                        SelectableChip(
                            label = speed.label,
                            selected = selectedSpeed == speed,
                            onClick = { selectedSpeedName = speed.name }
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = speedDescription(selectedSpeed),
                    color = SkyMuted,
                    fontSize = 12.sp,
                    lineHeight = 17.sp
                )

                Spacer(Modifier.height(12.dp))
                HorizontalDivider(color = SkyOutline.copy(alpha = 0.5f))
                Spacer(Modifier.height(12.dp))

                Text(
                    text = "Riconoscimento vocale",
                    color = SkyText,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = "Come Skydive ascolta i comandi vocali.",
                    color = SkyMuted,
                    fontSize = 12.sp,
                    lineHeight = 17.sp
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    VoiceBackend.entries.forEach { backend ->
                        SelectableChip(
                            label = voiceBackendLabel(backend),
                            selected = selectedVoice == backend,
                            onClick = { selectedVoiceName = backend.name }
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = voiceDescription(selectedVoice),
                    color = SkyMuted,
                    fontSize = 12.sp,
                    lineHeight = 17.sp
                )

                Spacer(Modifier.height(12.dp))
                HorizontalDivider(color = SkyOutline.copy(alpha = 0.5f))
                Spacer(Modifier.height(12.dp))

                Text(
                    text = "Thinking del modello",
                    color = SkyText,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = "Disabilita il ragionamento del modello per agire subito e rendere SkyDive più reattivo.",
                    color = SkyMuted,
                    fontSize = 12.sp,
                    lineHeight = 17.sp
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ThinkingMode.entries.forEach { mode ->
                        SelectableChip(
                            label = mode.label,
                            selected = selectedThinking == mode,
                            onClick = { selectedThinkingName = mode.name }
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = thinkingDescription(selectedThinking),
                    color = SkyMuted,
                    fontSize = 12.sp,
                    lineHeight = 17.sp
                )

                Spacer(Modifier.height(12.dp))
                HorizontalDivider(color = SkyOutline.copy(alpha = 0.5f))
                Spacer(Modifier.height(12.dp))

                Row(verticalAlignment = Alignment.Top) {
                    Icon(
                        imageVector = Icons.Rounded.Shield,
                        contentDescription = null,
                        tint = SkyOrange,
                        modifier = Modifier.size(18.dp)
                    )
                    Column(Modifier.padding(start = 10.dp)) {
                        Text(
                            text = "Protezioni sempre attive",
                            color = SkyText,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = "SkyDive chiede conferma nell'HUD prima di inviare, pagare, eliminare, " +
                                "chiamare o installare. Non legge e non compila i campi password. " +
                                "In modalità Guida non può modificare il telefono.",
                            color = SkyMuted,
                            fontSize = 12.sp,
                            lineHeight = 17.sp
                        )
                    }
                }
            }

            GradientButton(
                text = "Salva impostazioni",
                icon = Icons.Rounded.Check,
                onClick = saveSettings,
                modifier = Modifier.padding(top = 4.dp)
            )

            Text(
                text = "SkyDive è un clone open source non ufficiale e non è affiliato a OpenAI.",
                color = SkyMuted,
                fontSize = 11.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp)
            )
        }
    }
}

private fun isValidBaseUrl(url: String): Boolean {
    if (url.isBlank()) return false
    if (!url.startsWith("http://") && !url.startsWith("https://")) return false
    return url.toHttpUrlOrNull() != null
}

private fun engineDescription(engine: AgentEngine): String = when (engine) {
    AgentEngine.API -> "OpenAI o endpoint compatibile (es. DeepSeek) con la tua API Key. Capisce domande libere e sceglie i passaggi da solo."
    AgentEngine.LOCAL -> "Modello decisionale Laya (MediaPipe) eseguito sul telefono: nessuna API Key e nessuna rete. Scarica circa 679 MB al primo comando. Apre app, tocca, scrive, scorre e usa torcia, batteria e posizione."
}

private fun voiceBackendLabel(backend: VoiceBackend): String = when (backend) {
    VoiceBackend.AUTO -> "Sistema (consigliato)"
    VoiceBackend.LOCAL -> "Locale (Vosk)"
}

private fun voiceDescription(backend: VoiceBackend): String = when (backend) {
    VoiceBackend.AUTO -> "Usa il riconoscimento vocale del telefono (di solito Google), più preciso con nomi, app e frasi in italiano; su Android 13+ usa il riconoscimento sul dispositivo quando disponibile. Se il telefono non ha un servizio vocale, Skydive passa da solo al modello locale."
    VoiceBackend.LOCAL -> "Vosk sul telefono: funziona sempre, anche senza rete, e nessun audio esce dal dispositivo. Meno preciso del riconoscimento del sistema, soprattutto con i nomi delle app."
}

private fun speedDescription(speed: ActionSpeed): String = when (speed) {
    ActionSpeed.DELIBERATE -> "Deliberata: il puntatore si muove lentamente e le pause sono più lunghe. Ideale per seguire ogni passaggio."
    ActionSpeed.BALANCED -> "Bilanciata: buon compromesso tra velocità e controllo."
    ActionSpeed.FAST -> "Rapida: puntatore e pause più brevi. Ideale quando sai già cosa aspettarti."
}

private fun thinkingDescription(mode: ThinkingMode): String = when (mode) {
    ThinkingMode.ON -> "Con thinking: il modello ragiona prima di agire (più lento, più accurato su comandi complessi)."
    ThinkingMode.OFF -> "Senza thinking: il modello agisce subito, massima reattività su apertura app e movimento cursore."
}
