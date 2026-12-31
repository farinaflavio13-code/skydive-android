package com.skydive.assistant

import android.app.Application
import android.content.Context
import com.skydive.assistant.data.AppPreferences
import com.skydive.assistant.data.HistoryRepository
import com.skydive.assistant.data.ScheduledTaskStore
import com.skydive.assistant.data.SecureSettings

class AppContainer(context: Context) {
    val secureSettings = SecureSettings(context)
    val historyRepository = HistoryRepository(context)
    val appPreferences = AppPreferences(context)
    val scheduledTaskStore = ScheduledTaskStore(context)
}

class SkyDiveApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}

val Context.appContainer: AppContainer
    get() = (applicationContext as SkyDiveApp).container
