package com.skydive.assistant.schedule

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Restores pending scheduled-task alarms after the phone restarts. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED ||
            intent.action == Intent.ACTION_MY_PACKAGE_REPLACED
        ) {
            runCatching { ScheduledTaskScheduler.rescheduleAll(context) }
        }
    }
}
