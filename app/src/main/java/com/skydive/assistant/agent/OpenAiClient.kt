package com.skydive.assistant.agent

import com.skydive.assistant.data.AgentConfig
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Minimal OpenAI-compatible Chat Completions client with function calling. */
class OpenAiClient {
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(75, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .callTimeout(100, TimeUnit.SECONDS)
        .build()

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    suspend fun chat(
        config: AgentConfig,
        messages: List<JsonObject>,
        tools: JsonArray
    ): LlmResponse {
        val endpoint = buildEndpoint(config.baseUrl)
        val payload = buildJsonObject {
            put("model", config.model)
            put("messages", JsonArray(messages))
            put("tools", tools)
            put("tool_choice", "auto")
        }
        val request = Request.Builder()
            .url(endpoint)
            .header("Authorization", "Bearer ${config.apiKey}")
            .header("Accept", "application/json")
            .header("User-Agent", "SkyDive-Android/1.0")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        val (code, body) = suspendCancellableCoroutine<Pair<Int, String>> { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) {
                        continuation.resumeWithException(LlmException(networkMessage(e)))
                    }
                }

                override fun onResponse(call: Call, response: Response) {
                    val result = response.use { res ->
                        res.code to (res.body?.string().orEmpty())
                    }
                    if (continuation.isActive) continuation.resume(result)
                }
            })
        }

        if (code !in 200..299) {
            throw LlmException(httpErrorMessage(code, body))
        }
        return parseResponse(body)
    }

    private fun buildEndpoint(baseUrl: String): String {
        val cleaned = baseUrl.trim().trimEnd('/')
        if (cleaned.isBlank()) {
            throw LlmException("URL base mancante. Aprilo dalle impostazioni di SkyDive.")
        }
        val full = if (cleaned.endsWith("/chat/completions")) cleaned else "$cleaned/chat/completions"
        if (full.toHttpUrlOrNull() == null) {
            throw LlmException("URL base non valido. Usa un indirizzo che inizia con https:// o http://.")
        }
        return full
    }

    private fun parseResponse(body: String): LlmResponse {
        val root = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull()
            ?: throw LlmException("Risposta non valida dall'API: il corpo non è JSON.")
        val choices = root["choices"] as? JsonArray
            ?: throw LlmException("Risposta API senza campo choices. Controlla che l'URL punti a un'API compatibile OpenAI.")
        val message = (choices.firstOrNull() as? JsonObject)?.get("message") as? JsonObject
            ?: throw LlmException("Il modello non ha restituito alcun messaggio.")
        val content = extractContent(message["content"]).trim()
        val toolCalls = (message["tool_calls"] as? JsonArray)?.mapIndexedNotNull { index, element ->
            val call = element as? JsonObject ?: return@mapIndexedNotNull null
            val function = call["function"] as? JsonObject ?: return@mapIndexedNotNull null
            val name = (function["name"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
                ?: return@mapIndexedNotNull null
            val id = (call["id"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
                ?: "call_$index"
            val args = when (val rawArgs = function["arguments"]) {
                is JsonPrimitive -> rawArgs.contentOrNull ?: "{}"
                is JsonObject -> rawArgs.toString()
                else -> "{}"
            }
            LlmToolCall(id = id, name = name, arguments = args)
        }.orEmpty()

        if (content.isBlank() && toolCalls.isEmpty()) {
            throw LlmException("Il modello ha restituito una risposta vuota.")
        }
        return LlmResponse(content = content, toolCalls = toolCalls)
    }

    private fun extractContent(element: Any?): String {
        val jsonElement = element as? kotlinx.serialization.json.JsonElement ?: return ""
        return when (jsonElement) {
            is JsonNull -> ""
            is JsonPrimitive -> jsonElement.contentOrNull.orEmpty()
            is JsonArray -> jsonElement.joinToString("") { part ->
                when (part) {
                    is JsonPrimitive -> part.contentOrNull.orEmpty()
                    is JsonObject -> extractContent(part["text"])
                    else -> ""
                }
            }
            else -> ""
        }
    }

    private fun httpErrorMessage(code: Int, body: String): String {
        val apiDetail = runCatching {
            val root = json.parseToJsonElement(body) as? JsonObject
            val error = root?.get("error")
            when (error) {
                is JsonObject -> (error["message"] as? JsonPrimitive)?.contentOrNull
                is JsonPrimitive -> error.contentOrNull
                else -> (root?.get("message") as? JsonPrimitive)?.contentOrNull
            }
        }.getOrNull()?.trim()?.take(240)

        val base = when (code) {
            401 -> "API Key non valida o non autorizzata. Controllala nelle impostazioni di SkyDive."
            403 -> "Accesso negato dall'API. Controlla la chiave e i permessi del modello."
            404 -> "Endpoint o modello non trovati. Controlla URL base e nome del modello."
            429 -> "Limite di richieste o credito esaurito dall'API. Riprova più tardi."
            in 500..599 -> "Il servizio AI è momentaneamente non disponibile. Riprova tra poco."
            else -> "Errore API ($code)."
        }
        return if (!apiDetail.isNullOrBlank()) "$base Dettaglio: $apiDetail" else base
    }

    private fun networkMessage(e: IOException): String = when (e) {
        is SocketTimeoutException -> "Il servizio AI non ha risposto in tempo. Controlla la connessione e riprova."
        is UnknownHostException -> "Impossibile raggiungere il servizio AI. Controlla connessione e URL base."
        else -> "Errore di rete: ${e.message ?: "connessione non riuscita"}."
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
