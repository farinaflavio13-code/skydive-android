package com.skydive.assistant.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class AgentConfig(
    val apiKey: String = "",
    val baseUrl: String = DEFAULT_BASE_URL,
    val model: String = DEFAULT_MODEL
) {
    val isConfigured: Boolean
        get() = apiKey.isNotBlank() && baseUrl.isNotBlank() && model.isNotBlank()

    companion object {
        const val DEFAULT_BASE_URL = "https://api.openai.com/v1"
        const val DEFAULT_MODEL = "gpt-4o-mini"
    }
}

/**
 * Stores the user's API key, model and base URL in EncryptedSharedPreferences
 * (AES-256-GCM values, AES-256-SIV keys, master key held by Android Keystore).
 */
class SecureSettings(context: Context) {
    private val prefs: SharedPreferences = createEncryptedPrefs(context.applicationContext)

    private val _config = MutableStateFlow(load())
    val config: StateFlow<AgentConfig> = _config.asStateFlow()

    fun load(): AgentConfig = AgentConfig(
        apiKey = prefs.getString(KEY_API_KEY, "").orEmpty(),
        baseUrl = prefs.getString(KEY_BASE_URL, AgentConfig.DEFAULT_BASE_URL)
            ?.takeIf { it.isNotBlank() } ?: AgentConfig.DEFAULT_BASE_URL,
        model = prefs.getString(KEY_MODEL, AgentConfig.DEFAULT_MODEL)
            ?.takeIf { it.isNotBlank() } ?: AgentConfig.DEFAULT_MODEL
    )

    fun save(apiKey: String, baseUrl: String, model: String) {
        val clean = AgentConfig(
            apiKey = apiKey.trim(),
            baseUrl = baseUrl.trim().trimEnd('/'),
            model = model.trim()
        )
        prefs.edit()
            .putString(KEY_API_KEY, clean.apiKey)
            .putString(KEY_BASE_URL, clean.baseUrl)
            .putString(KEY_MODEL, clean.model)
            .apply()
        _config.value = clean
    }

    private fun createEncryptedPrefs(context: Context): SharedPreferences {
        fun build(): SharedPreferences {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            return EncryptedSharedPreferences.create(
                context,
                FILE_NAME,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        }
        // If the encrypted file is unreadable (for example after a keystore reset), start clean
        // once instead of crashing at launch. The API key can simply be entered again.
        return try {
            build()
        } catch (first: Exception) {
            runCatching { context.deleteSharedPreferences(FILE_NAME) }
            build()
        }
    }

    private companion object {
        const val FILE_NAME = "skydive_secure_settings"
        const val KEY_API_KEY = "api_key"
        const val KEY_BASE_URL = "base_url"
        const val KEY_MODEL = "model"
    }
}
