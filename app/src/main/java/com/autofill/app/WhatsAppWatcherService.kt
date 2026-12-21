package com.autofill.app

import android.app.Notification
import android.content.Context
import android.os.PowerManager
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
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
        private const val MAX_GET_ATTEMPTS = 3
        private const val REPOST_GRACE_MS = 45L * 60_000L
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
            return
        }

        ScheduleManager.cancelWakeVerification(this)
        if (prefs.wakeAlertPending) {
            prefs.wakeAlertPending = false
            prefs.appendLog("Listener bound & verified awake")
            NotificationHelper.showWakeUpNotification(this)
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

        // Never match all chats if target group is accidentally left blank
        if (targets.isEmpty()) return

        val combinedHeader = "$convTitle $title"
        val matchesGroup = targets.any { combinedHeader.contains(it, ignoreCase = true) }
        if (!matchesGroup) return

        val candidateMessages = extractAllMessages(sbn)
        if (candidateMessages.isEmpty()) return

        val keywords = prefs.keywordFilter
            .split(",")
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        val matchedUrl = findMatchingUrl(candidateMessages, keywords) ?: return

        if (prefs.isUrlProcessed(matchedUrl)) return
        if (!inFlightUrls.add(matchedUrl)) return

        prefs.appendLog("Detected form link in $chatHeader: $matchedUrl")

        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        val wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AutoFill::SubmitLock")
        wakeLock.acquire(110_000L)

        scope.launch {
            try {
                val delaySec = Random.nextInt(12, 26)
                prefs.appendLog("Waiting ${delaySec}s human delay before submitting...")
                delay(delaySec * 1000L)

                val profile = prefs.loadProfile()
                var lastResult = SubmitResult(false, "Unknown error")

                for (attempt in 1..MAX_GET_ATTEMPTS) {
                    if (attempt > 1) {
                        prefs.appendLog("Retry $attempt/$MAX_GET_ATTEMPTS in 5s...")
                        delay(5_000L)
                    }
                    lastResult = FormSubmitter.submitForm(matchedUrl, profile, dryRun = false)
                    if (lastResult.success || !lastResult.retryable) {
                        break
                    }
                    prefs.appendLog("Attempt $attempt failed (${lastResult.message})")
                }

                if (lastResult.success) {
                    prefs.markUrlProcessed(matchedUrl)
                    prefs.lastSubmittedDateKey = Prefs.todayDateKey()
                    prefs.appendLog("SUCCESS: Submitted form ($matchedUrl)")

                    val isScheduledRun = ScheduleManager.isScheduledDayToday(prefs) && !prefs.isManualWake

                    val extraMsg = if (prefs.autoSleepAfterSubmit && isScheduledRun) {
                        " Watching 45 min more for any corrected repost."
                    } else {
                        ""
                    }

                    NotificationHelper.showSubmittedNotification(
                        this@WhatsAppWatcherService,
                        "Auto Fill: Form Submitted!",
                        "Submitted for $chatHeader (${profile.satAvailability} Sat / ${profile.sunAvailability} Sun) after ${delaySec}s.$extraMsg"
                    )

                    if (prefs.autoSleepAfterSubmit) {
                        if (isScheduledRun) {
                            prefs.postSubmitSleepAtMs = System.currentTimeMillis() + REPOST_GRACE_MS
                            prefs.isMonitoringActive = true
                            prefs.appendLog("Staying awake 45 min for reposts, then auto-sleeping.")
                            ScheduleManager.scheduleAll(this@WhatsAppWatcherService)
                        } else {
                            prefs.isMonitoringActive = false
                            prefs.isManualWake = false
                            prefs.discoveryUntilMs = 0L
                            prefs.postSubmitSleepAtMs = 0L
                            ScheduleManager.scheduleAll(this@WhatsAppWatcherService)
                            prefs.appendLog("Manual test complete -> auto-sleeping.")
                            goToSleep()
                        }
                    }
                } else {
                    prefs.appendLog("FAILED: ${lastResult.message}")
                    NotificationHelper.showFailureNotification(
                        this@WhatsAppWatcherService,
                        lastResult.message,
                        lastResult.fallbackUrl ?: matchedUrl
                    )
                }
            } finally {
                inFlightUrls.remove(matchedUrl)
                if (wakeLock.isHeld) wakeLock.release()
            }
        }
    }

    private fun extractAllMessages(sbn: StatusBarNotification): List<String> {
        val list = linkedSetOf<String>()

        val msgStyle = NotificationCompat.MessagingStyle
            .extractMessagingStyleFromNotification(sbn.notification)
        msgStyle?.messages?.forEach { msg ->
            val txt = msg.text?.toString()?.trim()
            if (!txt.isNullOrEmpty()) list.add(txt)
        }

        val extras = sbn.notification.extras
        extras?.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.forEach { line ->
            val txt = line?.toString()?.trim()
            if (!txt.isNullOrEmpty()) list.add(txt)
        }
        extras?.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim()?.let {
            if (it.isNotEmpty()) list.add(it)
        }
        extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim()?.let {
            if (it.isNotEmpty()) list.add(it)
        }

        return list.toList()
    }

    private fun cleanUrl(raw: String): String =
        raw.trimEnd('.', ',', ';', ')', ']', '}', '*', '_', '~', '"', '\'')

    private fun findMatchingUrl(messages: List<String>, keywords: List<String>): String? {
        fun matchesAnyKeyword(text: String): Boolean =
            keywords.isEmpty() || keywords.any { text.contains(it, ignoreCase = true) }

        for (msg in messages.asReversed()) {
            if (matchesAnyKeyword(msg)) {
                val url = FORM_REGEX.find(msg)?.value
                if (url != null) return cleanUrl(url)
            }
        }
        val joined = messages.joinToString("\n")
        if (matchesAnyKeyword(joined)) {
            val url = FORM_REGEX.find(joined)?.value
            if (url != null) return cleanUrl(url)
        }
        return null
    }
}
