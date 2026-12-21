package com.autofill.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat

object NotificationHelper {
    const val CHANNEL_ALERTS = "autofill_alerts"
    const val CHANNEL_CHECKIN = "autofill_checkin"
    const val CHANNEL_STATUS = "autofill_status"

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

            val alertCh = NotificationChannel(
                CHANNEL_ALERTS,
                "Submission Alerts",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Instant alerts when your volunteer form is submitted or needs attention"
            }

            val checkInCh = NotificationChannel(
                CHANNEL_CHECKIN,
                "Weekly Review Reminders",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Pre-schedule reminder to edit answers or skip a week"
            }

            val statusCh = NotificationChannel(
                CHANNEL_STATUS,
                "Wake-Up Status",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Quiet confirmation when scheduled monitoring is verified awake"
            }

            nm.createNotificationChannel(alertCh)
            nm.createNotificationChannel(checkInCh)
            nm.createNotificationChannel(statusCh)
        }
    }

    fun showSubmittedNotification(context: Context, title: String, details: String) {
        ensureChannels(context)
        val openIntent = PendingIntent.getActivity(
            context, 100,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notif = NotificationCompat.Builder(context, CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_stat_autofill)
            .setContentTitle(title)
            .setContentText(details)
            .setStyle(NotificationCompat.BigTextStyle().bigText(details))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(openIntent)
            .build()

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(1001, notif)
    }

    fun showFailureNotification(context: Context, reason: String, formUrl: String) {
        ensureChannels(context)
        val browserIntent = PendingIntent.getActivity(
            context, 101,
            Intent(Intent.ACTION_VIEW, Uri.parse(formUrl)),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val hint = if (formUrl.contains("usp=pp_url")) {
            "Tap to open your PRE-FILLED form immediately."
        } else {
            "Tap to open the form immediately."
        }
        val notif = NotificationCompat.Builder(context, CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_stat_autofill)
            .setContentTitle("Auto Fill Needed Manual Action")
            .setContentText(reason)
            .setStyle(NotificationCompat.BigTextStyle().bigText("$reason\n\n$hint"))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(browserIntent)
            .build()

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(1002, notif)
    }

    fun showWakeUpNotification(context: Context) {
        ensureChannels(context)
        val prefs = Prefs(context)
        val p = prefs.loadProfile()
        val openIntent = PendingIntent.getActivity(
            context, 102,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val body = "Listener verified active for ${prefs.targetGroups} (Sat: ${p.satAvailability} • Sun: ${p.sunAvailability})"
        val notif = NotificationCompat.Builder(context, CHANNEL_STATUS)
            .setSmallIcon(R.drawable.ic_stat_autofill)
            .setContentTitle("Auto Fill Is Awake (Verified)")
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setAutoCancel(true)
            .setContentIntent(openIntent)
            .build()

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(1003, notif)
    }

    fun showWakeFailedNotification(context: Context) {
        ensureChannels(context)
        val openIntent = PendingIntent.getActivity(
            context, 103,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val body = "Android delayed binding the WhatsApp listener after wake-up. Tap to open Auto Fill and verify Notification Access / Wake Now."
        val notif = NotificationCompat.Builder(context, CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_stat_autofill)
            .setContentTitle("Auto Fill Wake Check Failed")
            .setContentText("Tap to verify WhatsApp listener is active.")
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(openIntent)
            .build()

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(1004, notif)
    }

    fun showCheckInNotification(context: Context) {
        ensureChannels(context)
        val prefs = Prefs(context)
        val p = prefs.loadProfile()
        val nextWake = ScheduleManager.getNextWakeDisplay(context)
        val summary = "Sat: ${p.satAvailability} • Sun: ${p.sunAvailability} • Rooms: ${p.rooms.size}\nNext wake:$nextWake\nWant to change anything before auto-fill runs?"

        val editIntent = PendingIntent.getActivity(
            context, 201,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val skipIntent = PendingIntent.getBroadcast(
            context, 202,
            Intent(context, CheckInActionReceiver::class.java).apply {
                action = CheckInActionReceiver.ACTION_SKIP_WEEK
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val okIntent = PendingIntent.getBroadcast(
            context, 203,
            Intent(context, CheckInActionReceiver::class.java).apply {
                action = CheckInActionReceiver.ACTION_DISMISS
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notif = NotificationCompat.Builder(context, CHANNEL_CHECKIN)
            .setSmallIcon(R.drawable.ic_stat_autofill)
            .setContentTitle("Upcoming Auto Fill Check")
            .setContentText("Sat: ${p.satAvailability} • Sun: ${p.sunAvailability}")
            .setStyle(NotificationCompat.BigTextStyle().bigText(summary))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(editIntent)
            .addAction(0, "Edit Details", editIntent)
            .addAction(0, "Skip This Week", skipIntent)
            .addAction(0, "All Good", okIntent)
            .build()

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(2001, notif)
    }
}
