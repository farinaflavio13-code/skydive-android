package com.skydive.assistant.schedule

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.skydive.assistant.R
import com.skydive.assistant.accessibility.SkyDiveAccessibilityService
import com.skydive.assistant.appContainer
import com.skydive.assistant.overlay.FloatingMicService
import com.skydive.assistant.ui.MainActivity

/** Runs a scheduled task when its alarm fires. */
class ScheduledTaskReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_RUN_TASK) return
        val id = intent.getStringExtra(EXTRA_TASK_ID)
        val command = intent.getStringExtra(EXTRA_COMMAND)?.trim().orEmpty()
        val app = context.applicationContext
        runCatching {
            val store = app.appContainer.scheduledTaskStore
            if (id != null) store.remove(id)
        }
        if (command.isEmpty()) return

        val canRun = runCatching {
            Settings.canDrawOverlays(app) && SkyDiveAccessibilityService.isEnabled(app)
        }.getOrDefault(false)
        if (canRun) {
            runCatching { FloatingMicService.startTask(app, command) }
                .onFailure { notifyBlocked(app, command) }
        } else {
            notifyBlocked(app, command)
        }
    }

    private fun notifyBlocked(context: Context, command: String) {
        runCatching {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_TASKS,
                    "Task programmati",
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply { description = "Avvisi sui task programmati di SkyDive." }
            )
            val openIntent = PendingIntent.getActivity(
                context,
                2,
                Intent(context, MainActivity::class.java).addFlags(
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                ),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val notification = NotificationCompat.Builder(context, CHANNEL_TASKS)
                .setSmallIcon(R.drawable.ic_stat_skydive)
                .setContentTitle("Task programmato non eseguito")
                .setContentText("Servono Overlay e Accessibilità per \"${command.take(60)}\".")
                .setStyle(
                    NotificationCompat.BigTextStyle().bigText(
                        "Servono i permessi Overlay sopra altre app e Servizio di Accessibilità " +
                            "per eseguire: \"${command.take(120)}\"."
                    )
                )
                .setContentIntent(openIntent)
                .setAutoCancel(true)
                .build()
            if (Build.VERSION.SDK_INT < 33 ||
                NotificationManagerCompat.from(context).areNotificationsEnabled()
            ) {
                NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
            }
        }
    }

    companion object {
        const val ACTION_RUN_TASK = "com.skydive.assistant.action.RUN_SCHEDULED_TASK"
        const val EXTRA_TASK_ID = "task_id"
        const val EXTRA_COMMAND = "task_command"
        private const val CHANNEL_TASKS = "skydive_tasks"
        private const val NOTIFICATION_ID = 4108
    }
}
