package com.autofill.app

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

data class FormProfile(
    val fullName: String,
    val collegeName: String,
    val satAvailability: String,
    val sunAvailability: String,
    val background: String,
    val studyingYear: String,
    val rooms: Set<String>,
    val otherRoom: String,
    val contactNumber: String,
    val comments: String
)

class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("autofill_prefs", Context.MODE_PRIVATE)

    companion object {
        const val DEFAULT_KEYWORDS = "VOLUNTEERS FOR THIS WEEKEND, availability form"

        val ALL_ROOMS = listOf(
            "Kids Zone", "Bubbles", "Animals", "Illusion", "Dark room",
            "Senses", "Sound", "Escape rooms", "EM", "Static", "Light"
        )
        val AVAILABILITY_OPTIONS = listOf(
            "Full Day", "1st Half Only", "2nd Half Only", "Not Available"
        )
        val BACKGROUND_OPTIONS = listOf(
            "Science", "Non-science", "Observer"
        )
        val DAY_NAMES = listOf(
            "Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday"
        )

        fun todayDateKey(): String =
            SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

        fun dateKeyFor(cal: Calendar): String =
            SimpleDateFormat("yyyy-MM-dd", Locale.US).format(cal.time)
    }

    var masterEnabled: Boolean
        get() = sp.getBoolean("master_enabled", true)
        set(v) = sp.edit().putBoolean("master_enabled", v).apply()

    var targetGroups: String
        get() = sp.getString("target_groups", "Curiouscity Volunteers") ?: "Curiouscity Volunteers"
        set(v) = sp.edit().putString("target_groups", v.trim()).apply()

    var keywordFilter: String
        get() = sp.getString("keyword_filter", DEFAULT_KEYWORDS) ?: DEFAULT_KEYWORDS
        set(v) = sp.edit().putString("keyword_filter", v.trim()).apply()

    var activeDays: Set<Int>
        get() = (sp.getStringSet("active_days", setOf(Calendar.WEDNESDAY.toString()))
            ?: setOf(Calendar.WEDNESDAY.toString()))
            .mapNotNull { it.toIntOrNull() }.toSet()
        set(v) = sp.edit().putStringSet("active_days", v.map { it.toString() }.toSet()).apply()

    var wakeHour: Int
        get() = sp.getInt("wake_hour", 5)
        set(v) = sp.edit().putInt("wake_hour", v).apply()

    var wakeMinute: Int
        get() = sp.getInt("wake_minute", 0)
        set(v) = sp.edit().putInt("wake_minute", v).apply()

    var sleepHour: Int
        get() = sp.getInt("sleep_hour", 23)
        set(v) = sp.edit().putInt("sleep_hour", v).apply()

    var sleepMinute: Int
        get() = sp.getInt("sleep_minute", 0)
        set(v) = sp.edit().putInt("sleep_minute", v).apply()

    var autoSleepAfterSubmit: Boolean
        get() = sp.getBoolean("auto_sleep_after_submit", true)
        set(v) = sp.edit().putBoolean("auto_sleep_after_submit", v).apply()

    var notifyOnWake: Boolean
        get() = sp.getBoolean("notify_on_wake", true)
        set(v) = sp.edit().putBoolean("notify_on_wake", v).apply()

    var checkInEnabled: Boolean
        get() = sp.getBoolean("checkin_enabled", true)
        set(v) = sp.edit().putBoolean("checkin_enabled", v).apply()

    var checkInDay: Int
        get() = sp.getInt("checkin_day", Calendar.SUNDAY)
        set(v) = sp.edit().putInt("checkin_day", v).apply()

    var checkInHour: Int
        get() = sp.getInt("checkin_hour", 22)
        set(v) = sp.edit().putInt("checkin_hour", v).apply()

    var checkInMinute: Int
        get() = sp.getInt("checkin_minute", 0)
        set(v) = sp.edit().putInt("checkin_minute", v).apply()

    // Runtime & verification flags
    var isMonitoringActive: Boolean
        get() = sp.getBoolean("is_monitoring_active", false)
        set(v) = sp.edit().putBoolean("is_monitoring_active", v).apply()

    var isManualWake: Boolean
        get() = sp.getBoolean("is_manual_wake", false)
        set(v) = sp.edit().putBoolean("is_manual_wake", v).apply()

    var discoveryUntilMs: Long
        get() = sp.getLong("discovery_until_ms", 0L)
        set(v) = sp.edit().putLong("discovery_until_ms", v).apply()

    var skippedDateKey: String
        get() = sp.getString("skipped_date_key", "") ?: ""
        set(v) = sp.edit().putString("skipped_date_key", v).apply()

    var lastSubmittedDateKey: String
        get() = sp.getString("last_submitted_date_key", "") ?: ""
        set(v) = sp.edit().putString("last_submitted_date_key", v).apply()

    var postSubmitSleepAtMs: Long
        get() = sp.getLong("post_submit_sleep_at_ms", 0L)
        set(v) = sp.edit().putLong("post_submit_sleep_at_ms", v).apply()

    var wakeGraceUntilMs: Long
        get() = sp.getLong("wake_grace_until_ms", 0L)
        set(v) = sp.edit().putLong("wake_grace_until_ms", v).apply()

    var wakeAlertPending: Boolean
        get() = sp.getBoolean("wake_alert_pending", false)
        set(v) = sp.edit().putBoolean("wake_alert_pending", v).apply()

    fun isDiscoveryActive(): Boolean = System.currentTimeMillis() < discoveryUntilMs

    fun updateWeekendAvailability(sat: String, sun: String) {
        sp.edit()
            .putString("p_sat", sat)
            .putString("p_sun", sun)
            .apply()
    }

    fun saveProfile(p: FormProfile) {
        sp.edit()
            .putString("p_name", p.fullName.trim())
            .putString("p_college", p.collegeName.trim())
            .putString("p_sat", p.satAvailability)
            .putString("p_sun", p.sunAvailability)
            .putString("p_bg", p.background)
            .putString("p_year", p.studyingYear.trim())
            .putStringSet("p_rooms", p.rooms.toSet())
            .putString("p_other_room", p.otherRoom.trim())
            .putString("p_contact", p.contactNumber.trim())
            .putString("p_comments", p.comments.trim())
            .apply()
    }

    fun loadProfile(): FormProfile = FormProfile(
        fullName = sp.getString("p_name", "") ?: "",
        collegeName = sp.getString("p_college", "Azim Premji University") ?: "",
        satAvailability = sp.getString("p_sat", "Full Day") ?: "Full Day",
        sunAvailability = sp.getString("p_sun", "Full Day") ?: "Full Day",
        background = sp.getString("p_bg", "Science") ?: "Science",
        studyingYear = sp.getString("p_year", "1st Year") ?: "1st Year",
        rooms = (sp.getStringSet("p_rooms", emptySet()) ?: emptySet()).toSet(),
        otherRoom = sp.getString("p_other_room", "") ?: "",
        contactNumber = sp.getString("p_contact", "") ?: "",
        comments = sp.getString("p_comments", "") ?: ""
    )

    fun isUrlProcessed(url: String): Boolean {
        val set = sp.getStringSet("processed_urls", emptySet()) ?: emptySet()
        return set.contains(url.trim())
    }

    fun markUrlProcessed(url: String) {
        val current = (sp.getStringSet("processed_urls", emptySet()) ?: emptySet()).toMutableSet()
        current.add(url.trim())
        sp.edit().putStringSet("processed_urls", current).apply()
    }

    fun addDiscoveredChat(chatName: String) {
        val clean = chatName.trim()
        if (clean.isEmpty()) return
        val current = (sp.getStringSet("discovered_chats", emptySet()) ?: emptySet()).toMutableSet()
        current.add(clean)
        sp.edit().putStringSet("discovered_chats", current).apply()
    }

    fun getDiscoveredChats(): List<String> =
        (sp.getStringSet("discovered_chats", emptySet()) ?: emptySet()).sorted()

    fun appendLog(msg: String) {
        val ts = SimpleDateFormat("dd MMM HH:mm:ss", Locale.US).format(Date())
        val line = "[$ts]$msg"
        val existing = sp.getString("logs", "") ?: ""
        val lines = (listOf(line) + existing.lines().filter { it.isNotBlank() }).take(35)
        sp.edit().putString("logs", lines.joinToString("\n")).apply()
    }

    fun getLogs(): String = sp.getString("logs", "No activity yet.") ?: "No activity yet."
}
