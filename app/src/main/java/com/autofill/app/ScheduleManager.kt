package com.autofill.app

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.notification.NotificationListenerService
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

object ScheduleManager {
    const val ACTION_WAKE_MONITOR = "com.autofill.app.ACTION_WAKE_MONITOR"
    const val ACTION_SLEEP_MONITOR = "com.autofill.app.ACTION_SLEEP_MONITOR"
    const val ACTION_WEEKLY_CHECKIN = "com.autofill.app.ACTION_WEEKLY_CHECKIN"

    private const val REQ_WAKE = 3001
    private const val REQ_SLEEP = 3002
    private const val REQ_CHECKIN = 3003

    fun scheduleAll(context: Context) {
        val prefs = Prefs(context)
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

        // Auto-expire past skip dates
        if (prefs.skippedDateKey.isNotBlank() && prefs.skippedDateKey < Prefs.todayDateKey()) {
            prefs.skippedDateKey = ""
        }

        cancelAlarm(context, am, ACTION_WAKE_MONITOR, REQ_WAKE)
        cancelAlarm(context, am, ACTION_SLEEP_MONITOR, REQ_SLEEP)
        cancelAlarm(context, am, ACTION_WEEKLY_CHECKIN, REQ_CHECKIN)

        if (prefs.masterEnabled && prefs.activeDays.isNotEmpty()) {
            if (isCurrentlyInsideScheduledWindow(prefs)) {
                prefs.isMonitoringActive = true
                requestServiceWake(context)
                val sleepCal = todayAt(prefs.sleepHour, prefs.sleepMinute)
                if (sleepCal.timeInMillis > System.currentTimeMillis()) {
                    setExactAlarm(context, am, sleepCal.timeInMillis, ACTION_SLEEP_MONITOR, REQ_SLEEP)
                }
            } else if (!prefs.isManualWake && !prefs.isDiscoveryActive()) {
                prefs.isMonitoringActive = false
                WhatsAppWatcherService.activeInstance?.goToSleep()
            }

            val nextWake = computeNextWakeCalendar(prefs)
            if (nextWake != null) {
                setExactAlarm(context, am, nextWake.timeInMillis, ACTION_WAKE_MONITOR, REQ_WAKE)
            }
        } else if (!prefs.isManualWake && !prefs.isDiscoveryActive()) {
            prefs.isMonitoringActive = false
            WhatsAppWatcherService.activeInstance?.goToSleep()
        }

        if (prefs.checkInEnabled) {
            val nextCheckIn = computeNextCheckInCalendar(prefs)
            setExactAlarm(context, am, nextCheckIn.timeInMillis, ACTION_WEEKLY_CHECKIN, REQ_CHECKIN)
        }
    }

    fun isCurrentlyInsideScheduledWindow(prefs: Prefs): Boolean {
        if (!prefs.masterEnabled) return false
        val now = Calendar.getInstance()
        val todayDow = now.get(Calendar.DAY_OF_WEEK)
        if (!prefs.activeDays.contains(todayDow)) return false

        val todayKey = Prefs.todayDateKey()
        if (prefs.skippedDateKey == todayKey) return false
        if (prefs.autoSleepAfterSubmit && prefs.lastSubmittedDateKey == todayKey) return false

        val nowMins = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
        val wakeMins = prefs.wakeHour * 60 + prefs.wakeMinute
        val sleepMins = prefs.sleepHour * 60 + prefs.sleepMinute
        return nowMins in wakeMins until sleepMins
    }

    fun computeNextWakeCalendar(prefs: Prefs): Calendar? {
        if (prefs.activeDays.isEmpty()) return null
        val now = Calendar.getInstance()
        val todayKey = Prefs.todayDateKey()

        for (offset in 0..14) {
            val candidate = Calendar.getInstance().apply {
                add(Calendar.DAY_OF_YEAR, offset)
                set(Calendar.HOUR_OF_DAY, prefs.wakeHour)
                set(Calendar.MINUTE, prefs.wakeMinute)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            val dow = candidate.get(Calendar.DAY_OF_WEEK)
            val key = Prefs.dateKeyFor(candidate)
            if (!prefs.activeDays.contains(dow)) continue
            if (key == prefs.skippedDateKey) continue
            if (prefs.autoSleepAfterSubmit && key == todayKey && prefs.lastSubmittedDateKey == todayKey) continue
            if (candidate.timeInMillis <= now.timeInMillis) continue
            return candidate
        }
        return null
    }

    fun computeNextCheckInCalendar(prefs: Prefs): Calendar {
        val now = Calendar.getInstance()
        for (offset in 0..7) {
            val candidate = Calendar.getInstance().apply {
                add(Calendar.DAY_OF_YEAR, offset)
                set(Calendar.HOUR_OF_DAY, prefs.checkInHour)
                set(Calendar.MINUTE, prefs.checkInMinute)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            if (candidate.get(Calendar.DAY_OF_WEEK) == prefs.checkInDay &&
                candidate.timeInMillis > now.timeInMillis
            ) {
                return candidate
            }
        }
        return Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, 7) }
    }

    fun skipUpcomingRun(context: Context): String {
        val prefs = Prefs(context)
        val next = if (isCurrentlyInsideScheduledWindow(prefs)) {
            Calendar.getInstance()
        } else {
            computeNextWakeCalendar(prefs)
        }
        if (next == null) return "No upcoming day scheduled"

        val key = Prefs.dateKeyFor(next)
        prefs.skippedDateKey = key
        if (key == Prefs.todayDateKey()) {
            prefs.isMonitoringActive = false
            WhatsAppWatcherService.activeInstance?.goToSleep()
        }
        scheduleAll(context)
        val formatted = SimpleDateFormat("EEE, dd MMM", Locale.US).format(next.time)
        prefs.appendLog("Skipped run for $formatted")
        return formatted
    }

    fun clearSkip(context: Context): String {
        val prefs = Prefs(context)
        val old = prefs.skippedDateKey
        prefs.skippedDateKey = ""
        scheduleAll(context)
        if (old.isNotBlank()) {
            prefs.appendLog("Undo skip: restored $old")
        }
        return old
    }

    fun getNextWakeDisplay(context: Context): String {
        val prefs = Prefs(context)
        if (!prefs.masterEnabled || prefs.activeDays.isEmpty()) return "Disabled"
        val cal = computeNextWakeCalendar(prefs) ?: return "None"
        return SimpleDateFormat("EEE, dd MMM • hh:mm a", Locale.US).format(cal.time)
    }

    fun requestServiceWake(context: Context) {
        try {
            val cn = ComponentName(context, WhatsAppWatcherService::class.java)
            NotificationListenerService.requestRebind(cn)
        } catch (_: Exception) {
        }
    }

    private fun todayAt(hour: Int, minute: Int): Calendar = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, hour)
        set(Calendar.MINUTE, minute)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }

    private fun setExactAlarm(
        context: Context,
        am: AlarmManager,
        triggerAtMillis: Long,
        action: String,
        reqCode: Int
    ) {
        val pi = PendingIntent.getBroadcast(
            context,
            reqCode,
            Intent(context, AlarmReceiver::class.java).apply { this.action = action },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val canExact = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            am.canScheduleExactAlarms()
        } else {
            true
        }
        if (canExact) {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi)
        } else {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi)
        }
    }

    private fun cancelAlarm(context: Context, am: AlarmManager, action: String, reqCode: Int) {
        val pi = PendingIntent.getBroadcast(
            context,
            reqCode,
            Intent(context, AlarmReceiver::class.java).apply { this.action = action },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        am.cancel(pi)
    }
}
