package com.autofill.app

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.widget.Toast

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val prefs = Prefs(context)
        when (intent.action) {
            ScheduleManager.ACTION_WAKE_MONITOR -> {
                if (prefs.masterEnabled && prefs.skippedDateKey != Prefs.todayDateKey()) {
                    prefs.isMonitoringActive = true
                    prefs.appendLog("Scheduled wake-up triggered -> listening for WhatsApp")
                    ScheduleManager.requestServiceWake(context)
                    if (prefs.notifyOnWake) {
                        NotificationHelper.showWakeUpNotification(context)
                    }
                }
                ScheduleManager.scheduleAll(context)
            }

            ScheduleManager.ACTION_SLEEP_MONITOR -> {
                prefs.isMonitoringActive = false
                prefs.isManualWake = false
                prefs.discoveryUntilMs = 0L
                prefs.appendLog("Cutoff time reached -> going back to sleep")
                WhatsAppWatcherService.activeInstance?.goToSleep()
                ScheduleManager.scheduleAll(context)
            }

            ScheduleManager.ACTION_WEEKLY_CHECKIN -> {
                if (prefs.checkInEnabled) {
                    prefs.appendLog("Weekly check-in reminder sent")
                    NotificationHelper.showCheckInNotification(context)
                }
                ScheduleManager.scheduleAll(context)
            }
        }
    }
}

class CheckInActionReceiver : BroadcastReceiver() {
    companion object {
        const val ACTION_SKIP_WEEK = "com.autofill.app.ACTION_SKIP_WEEK"
        const val ACTION_DISMISS = "com.autofill.app.ACTION_DISMISS"
    }

    override fun onReceive(context: Context, intent: Intent) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.cancel(2001)

        if (intent.action == ACTION_SKIP_WEEK) {
            val skipped = ScheduleManager.skipUpcomingRun(context)
            Toast.makeText(context, "Skipped $skipped. Next week stays armed.", Toast.LENGTH_LONG).show()
        }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Prefs(context).appendLog("Device boot/time change -> rescheduling alarms")
        ScheduleManager.scheduleAll(context)
    }
}
