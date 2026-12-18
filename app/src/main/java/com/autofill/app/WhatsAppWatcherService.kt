package com.autofill.app

import android.app.Notification
import android.content.Context
import android.os.PowerManager
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import kotlin.random.Random

class WhatsAppWatcherService : NotificationListenerService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    companion object {
        @Volatile
        var activeInstance: WhatsAppWatcherService? = null

        private val inFlightUrls = ConcurrentHashMap.newKeySet<String>()
        private val FORM_REGEX = Regex(
            """https?://(?:forms\.gle/[A-Za-z0-9_-]+|docs\.google\.com/forms/[^\s]+)"""
        )
        private val WHATSAPP_PACKAGES = setOf("com.whatsapp", "com.whatsapp.w4b")
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        activeInstance = this
        val prefs = Prefs(this)

        val shouldStayAwake =
            prefs.isDiscoveryActive() ||
                prefs.isManualWake ||
                prefs.isMonitoringActive ||
                ScheduleManager.isCurrentlyInsideScheduledWindow(prefs)

        if (!shouldStayAwake) {
            goToSleep()
        }
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        if (activeInstance == this) activeInstance = null
    }

    override fun onDestroy() {
        super.onDestroy()
        if (activeInstance == this) activeInstance = null
        scope.cancel()
    }

    fun goToSleep() {
        try {
            requestUnbind()
        } catch (_: Exception) {
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        if (!WHATSAPP_PACKAGES.contains(sbn.packageName)) return
        if ((sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return

        val extras = sbn.notification.extras ?: return
        val convTitle = extras.getCharSequence("android.conversationTitle")?.toString() ?: ""
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: ""
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
        val text = bigText ?: extras.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: ""

        val chatHeader = if (convTitle.isNotBlank()) convTitle else title.substringBefore(":").trim()
        val prefs = Prefs(this)

        if (prefs.isDiscoveryActive() && chatHeader.isNotBlank()) {
            prefs.addDiscoveredChat(chatHeader)
            return
        }

        val allowedToSubmit =
            prefs.isManualWake ||
                prefs.isMonitoringActive ||
                ScheduleManager.isCurrentlyInsideScheduledWindow(prefs)

        if (!allowedToSubmit) {
            goToSleep()
            return
        }

        val targets = prefs.targetGroups
            .split(",")
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        val combinedHeader = "$convTitle $title"
        val matchesGroup = targets.isEmpty() || targets.any {
            combinedHeader.contains(it, ignoreCase = true)
        }
        if (!matchesGroup) return

        val keyword = prefs.keywordFilter.trim()
        if (keyword.isNotEmpty() && !text.contains(keyword, ignoreCase = true)) return

        val url = FORM_REGEX.find(text)?.value ?: return
        if (prefs.isUrlProcessed(url)) return
        if (!inFlightUrls.add(url)) return

        prefs.appendLog("Detected form link in $chatHeader: $url")

        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        val wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AutoFill::SubmitLock")
        wakeLock.acquire(60_000L)

        scope.launch {
            try {
                val delaySec = Random.nextInt(12, 26)
                prefs.appendLog("Waiting ${delaySec}s human delay before submitting...")
                delay(delaySec * 1000L)

                val profile = prefs.loadProfile()
                val result = FormSubmitter.submitForm(url, profile, dryRun = false)

                if (result.success) {
                    prefs.markUrlProcessed(url)
                    prefs.lastSubmittedDateKey = Prefs.todayDateKey()
                    prefs.appendLog("SUCCESS: Submitted form ($url)")

                    NotificationHelper.showSubmittedNotification(
                        this@WhatsAppWatcherService,
                        "Auto Fill: Form Submitted!",
                        "Submitted for $chatHeader (${profile.satAvailability} Sat / ${profile.sunAvailability} Sun) after ${delaySec}s."
                    )

                    if (prefs.autoSleepAfterSubmit) {
                        prefs.isMonitoringActive = false
                        prefs.isManualWake = false
                        ScheduleManager.scheduleAll(this@WhatsAppWatcherService)
                        prefs.appendLog("Auto-sleeping until next scheduled day.")
                        goToSleep()
                    }
                } else {
                    inFlightUrls.remove(url)
                    prefs.appendLog("FAILED: ${result.message}")
                    NotificationHelper.showFailureNotification(
                        this@WhatsAppWatcherService,
                        result.message,
                        url
                    )
                }
            } finally {
                if (wakeLock.isHeld) wakeLock.release()
            }
        }
    }
}
