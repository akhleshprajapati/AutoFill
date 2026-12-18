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
        private const val MAX_ATTEMPTS = 3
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

        val candidateMessages = extractAllMessages(sbn)
        if (candidateMessages.isEmpty()) return

        val keyword = prefs.keywordFilter.trim()
        val matchedUrl = findMatchingUrl(candidateMessages, keyword) ?: return

        if (prefs.isUrlProcessed(matchedUrl)) return
        if (!inFlightUrls.add(matchedUrl)) return

        prefs.appendLog("Detected form link in $chatHeader: $matchedUrl")

        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        val wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AutoFill::SubmitLock")
        wakeLock.acquire(100_000L)

        scope.launch {
            try {
                val delaySec = Random.nextInt(12, 26)
                prefs.appendLog("Waiting ${delaySec}s human delay before submitting...")
                delay(delaySec * 1000L)

                val profile = prefs.loadProfile()
                var lastResult = SubmitResult(false, "Unknown error")

                for (attempt in 1..MAX_ATTEMPTS) {
                    if (attempt > 1) {
                        prefs.appendLog("Retry $attempt/$MAX_ATTEMPTS in 5s...")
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

                    NotificationHelper.showSubmittedNotification(
                        this@WhatsAppWatcherService,
                        "Auto Fill: Form Submitted!",
                        "Submitted for $chatHeader (${profile.satAvailability} Sat / ${profile.sunAvailability} Sun) after ${delaySec}s."
                    )

                    if (prefs.autoSleepAfterSubmit) {
                        prefs.isMonitoringActive = false
                        prefs.isManualWake = false
                        prefs.discoveryUntilMs = 0L
                        ScheduleManager.scheduleAll(this@WhatsAppWatcherService)
                        prefs.appendLog("Auto-sleeping until next scheduled day.")
                        goToSleep()
                    }
                } else {
                    inFlightUrls.remove(matchedUrl)
                    prefs.appendLog("FAILED: ${lastResult.message}")
                    NotificationHelper.showFailureNotification(
                        this@WhatsAppWatcherService,
                        lastResult.message,
                        matchedUrl
                    )
                }
            } finally {
                if (wakeLock.isHeld) wakeLock.release()
            }
        }
    }

    private fun extractAllMessages(sbn: StatusBarNotification): List<String> {
        val list = linkedSetOf<String>()

        // 1. Read every stacked message in WhatsApp MessagingStyle notifications
        val msgStyle = NotificationCompat.MessagingStyle
            .extractMessagingStyleFromNotification(sbn.notification)
        msgStyle?.messages?.forEach { msg ->
            val txt = msg.text?.toString()?.trim()
            if (!txt.isNullOrEmpty()) list.add(txt)
        }

        // 2. Fallback to Inbox/BigText/Standard extras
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

    private fun findMatchingUrl(messages: List<String>, keyword: String): String? {
        // Check newest messages first
        for (msg in messages.asReversed()) {
            val matchesKeyword = keyword.isEmpty() || msg.contains(keyword, ignoreCase = true)
            if (matchesKeyword) {
                val url = FORM_REGEX.find(msg)?.value
                if (url != null) return url
            }
        }
        // Secondary pass across combined lines in case WhatsApp split a single message across lines
        val joined = messages.joinToString("\n")
        val matchesKeyword = keyword.isEmpty() || joined.contains(keyword, ignoreCase = true)
        return if (matchesKeyword) FORM_REGEX.find(joined)?.value else null
    }
}
