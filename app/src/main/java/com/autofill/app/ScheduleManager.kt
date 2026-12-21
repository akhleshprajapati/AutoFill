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
    const val ACTION_VERIFY_WAKE = "com.autofill.app.ACTION_VERIFY_WAKE"

    private const val REQ_WAKE = 3001
    private const val REQ_SLEEP = 3002
    private const val REQ_CHECKIN = 3003
    private const val REQ_VERIFY_WAKE = 3004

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

                var effectiveSleepMs = todayAt(prefs.sleepHour, prefs.sleepMinute).timeInMillis
                val nowMs = System.currentTimeMillis()
                if (prefs.autoSleepAfterSubmit &&
                    prefs.lastSubmittedDateKey == Prefs.todayDateKey() &&
                    prefs.postSubmitSleepAtMs > nowMs
                ) {
                    effectiveSleepMs = minOf(effectiveSleepMs, prefs.postSubmitSleepAtMs)
                }

                if (effectiveSleepMs > nowMs) {
                    setExactAlarm(context, am, effectiveSleepMs, ACTION_SLEEP_MONITOR, REQ_SLEEP)
                }
            } else if (!prefs.isManualWake && !prefs.isDiscoveryActive()) {
                prefs.isMonitoringActive = false
                prefs.wakeAlertPending = false
                cancelWakeVerification(context)
                WhatsAppWatcherService.activeInstance?.goToSleep()
            }

            val nextWake = computeNextWakeCalendar(prefs)
            if (nextWake != null) {
                setExactAlarm(context, am, nextWake.timeInMillis, ACTION_WAKE_MONITOR, REQ_WAKE)
            }
        } else if (!prefs.isManualWake && !prefs.isDiscoveryActive()) {
            prefs.isMonitoringActive = false
            prefs.wakeAlertPending = false
            cancelWakeVerification(context)
            WhatsAppWatcherService.activeInstance?.goToSleep()
        }

        if (prefs.checkInEnabled) {
            val nextCheckIn = computeNextCheckInCalendar(prefs)
            setExactAlarm(context, am, nextCheckIn.timeInMillis, ACTION_WEEKLY_CHECKIN, REQ_CHECKIN)
        }
    }

    fun isScheduledDayToday(prefs: Prefs): Boolean {
        if (!prefs.masterEnabled) return false
        val todayDow = Calendar.getInstance().get(Calendar.DAY_OF_WEEK)
        if (!prefs.activeDays.contains(todayDow)) return false
        return prefs.skippedDateKey != Prefs.todayDateKey()
    }

    fun isCurrentlyInsideScheduledWindow(prefs: Prefs): Boolean {
        if (!isScheduledDayToday(prefs)) return false

        val nowMs = System.currentTimeMillis()
        val todayKey = Prefs.todayDateKey()

        // If already submitted today and auto-sleep is on, stay awake only during the 45-min repost grace window
        if (prefs.autoSleepAfterSubmit && prefs.lastSubmittedDateKey == todayKey) {
            return prefs.postSubmitSleepAtMs > 0L && nowMs < prefs.postSubmitSleepAtMs
        }

        // Prevent early-alarm self-kill (e.g., 04:59:58 firing for 05:00:00)
        if (nowMs < prefs.wakeGraceUntilMs) return true

        val wakeMs = todayAt(prefs.wakeHour, prefs.wakeMinute).timeInMillis
        val sleepMs = todayAt(prefs.sleepHour, prefs.sleepMinute).timeInMillis
        return nowMs in wakeMs until sleepMs
    }

    fun computeNextWakeCalendar(prefs: Prefs): Calendar? {
        if (prefs.activeDays.isEmpty()) return null
        val nowMs = System.currentTimeMillis()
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
            if (key == todayKey && nowMs < prefs.wakeGraceUntilMs) continue
            if (prefs.autoSleepAfterSubmit && key == todayKey && prefs.lastSubmittedDateKey == todayKey) continue
            if (candidate.timeInMillis <= nowMs) continue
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

    fun scheduleWakeVerification(context: Context) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        cancelAlarm(context, am, ACTION_VERIFY_WAKE, REQ_VERIFY_WAKE)
        setExactAlarm(
            context,
            am,
            System.currentTimeMillis() + 25_000L,
            ACTION_VERIFY_WAKE,
            REQ_VERIFY_WAKE
        )
    }

    fun cancelWakeVerification(context: Context) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        cancelAlarm(context, am, ACTION_VERIFY_WAKE, REQ_VERIFY_WAKE)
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
            prefs.wakeGraceUntilMs = 0L
            prefs.postSubmitSleepAtMs = 0L
            prefs.wakeAlertPending = false
            cancelWakeVerification(context)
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
