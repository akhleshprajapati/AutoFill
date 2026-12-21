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
                    // 2-minute early-alarm guard prevents self-sleep if OS fires a few seconds early
                    prefs.wakeGraceUntilMs = System.currentTimeMillis() + 120_000L
                    prefs.isMonitoringActive = true
                    prefs.appendLog("Scheduled wake-up triggered -> binding listener...")

                    if (WhatsAppWatcherService.activeInstance != null) {
                        prefs.wakeAlertPending = false
                        ScheduleManager.cancelWakeVerification(context)
                        prefs.appendLog("Listener already bound & verified awake")
                        if (prefs.notifyOnWake) {
                            NotificationHelper.showWakeUpNotification(context)
                        }
                    } else {
                        prefs.wakeAlertPending = prefs.notifyOnWake
                        ScheduleManager.requestServiceWake(context)
                        ScheduleManager.scheduleWakeVerification(context)
                    }
                }
                ScheduleManager.scheduleAll(context)
            }

            ScheduleManager.ACTION_VERIFY_WAKE -> {
                if (prefs.isMonitoringActive && WhatsAppWatcherService.activeInstance == null) {
                    prefs.appendLog("WARNING: Listener not bound after 25s -> retrying rebind")
                    ScheduleManager.requestServiceWake(context)
                    NotificationHelper.showWakeFailedNotification(context)
                } else {
                    prefs.wakeAlertPending = false
                }
            }

            ScheduleManager.ACTION_SLEEP_MONITOR -> {
                prefs.isMonitoringActive = false
                prefs.isManualWake = false
                prefs.discoveryUntilMs = 0L
                prefs.wakeGraceUntilMs = 0L
                prefs.postSubmitSleepAtMs = 0L
                prefs.wakeAlertPending = false
                ScheduleManager.cancelWakeVerification(context)
                prefs.appendLog("Window ended -> going back to sleep")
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
        Prefs(context).appendLog("System event (${intent.action?.substringAfterLast('.')}) -> rescheduling alarms")
        ScheduleManager.scheduleAll(context)
    }
}
