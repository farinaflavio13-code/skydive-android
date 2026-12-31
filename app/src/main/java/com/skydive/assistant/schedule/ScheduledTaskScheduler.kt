package com.skydive.assistant.schedule

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.skydive.assistant.data.ScheduledTask
import com.skydive.assistant.data.ScheduledTaskStore

/** Registers, cancels and restores AlarmManager alarms for SkyDive's scheduled tasks. */
object ScheduledTaskScheduler {

    fun schedule(context: Context, task: ScheduledTask) {
        val app = context.applicationContext
        val alarmManager = app.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pending = pendingIntent(app, task)
        val triggerAt = task.triggerAt.coerceAtLeast(System.currentTimeMillis() + 1_000L)
        val exact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()
        runCatching {
            if (exact) {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pending)
            } else {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pending)
            }
        }.onFailure {
            runCatching { alarmManager.set(AlarmManager.RTC_WAKEUP, triggerAt, pending) }
        }
    }

    fun cancel(context: Context, task: ScheduledTask) {
        val app = context.applicationContext
        val alarmManager = app.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        runCatching { alarmManager.cancel(pendingIntent(app, task)) }
    }

    /** Re-registers pending alarms after a reboot and drops tasks whose time has already passed. */
    fun rescheduleAll(context: Context) {
        val app = context.applicationContext
        val store = ScheduledTaskStore(app)
        val now = System.currentTimeMillis()
        store.tasks.value.forEach { task ->
            if (task.triggerAt > now) {
                schedule(app, task)
            } else {
                store.remove(task.id)
            }
        }
    }

    private fun pendingIntent(context: Context, task: ScheduledTask): PendingIntent {
        val intent = Intent(context, ScheduledTaskReceiver::class.java)
            .setAction(ScheduledTaskReceiver.ACTION_RUN_TASK)
            .putExtra(ScheduledTaskReceiver.EXTRA_TASK_ID, task.id)
            .putExtra(ScheduledTaskReceiver.EXTRA_COMMAND, task.command)
        return PendingIntent.getBroadcast(
            context,
            task.id.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
