package com.autofill.app

import android.Manifest
import android.app.AlarmManager
import android.app.TimePickerDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.materialswitch.MaterialSwitch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Calendar
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var prefs: Prefs
    private val roomCheckboxes = mutableMapOf<String, CheckBox>()

    private lateinit var tvStatusBadge: TextView
    private lateinit var tvStatusDetails: TextView
    private lateinit var tvPermStatus: TextView
    private lateinit var tvLogs: TextView
    private lateinit var btnToggleWakeNow: MaterialButton

    private lateinit var etTargetGroups: EditText
    private lateinit var etKeywordFilter: EditText
    private lateinit var swMasterEnabled: MaterialSwitch
    private lateinit var swAutoSleepAfterSubmit: MaterialSwitch
    private lateinit var btnWakeTime: MaterialButton
    private lateinit var btnSleepTime: MaterialButton

    private lateinit var swCheckInEnabled: MaterialSwitch
    private lateinit var spCheckInDay: Spinner
    private lateinit var btnCheckInTime: MaterialButton

    private lateinit var etFullName: EditText
    private lateinit var etCollegeName: EditText
    private lateinit var spSatAvail: Spinner
    private lateinit var spSunAvail: Spinner
    private lateinit var spBackground: Spinner
    private lateinit var etYear: EditText
    private lateinit var etContact: EditText
    private lateinit var etComments: EditText
    private lateinit var etOtherRoom: EditText
    private lateinit var etTestUrl: EditText

    private lateinit var dayChips: Map<Int, Chip>

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        prefs = Prefs(this)
        NotificationHelper.ensureChannels(this)

        bindViews()
        setupSpinnersAndRooms()
        loadStateToUi()
        setupListeners()
        requestPostNotificationsIfNeeded()
        ScheduleManager.scheduleAll(this)
    }

    override fun onResume() {
        super.onResume()
        refreshStatusAndPerms()
    }

    private fun bindViews() {
        tvStatusBadge = findViewById(R.id.tvStatusBadge)
        tvStatusDetails = findViewById(R.id.tvStatusDetails)
        tvPermStatus = findViewById(R.id.tvPermStatus)
        tvLogs = findViewById(R.id.tvLogs)
        btnToggleWakeNow = findViewById(R.id.btnToggleWakeNow)

        etTargetGroups = findViewById(R.id.etTargetGroups)
        etKeywordFilter = findViewById(R.id.etKeywordFilter)
        swMasterEnabled = findViewById(R.id.swMasterEnabled)
        swAutoSleepAfterSubmit = findViewById(R.id.swAutoSleepAfterSubmit)
        btnWakeTime = findViewById(R.id.btnWakeTime)
        btnSleepTime = findViewById(R.id.btnSleepTime)

        swCheckInEnabled = findViewById(R.id.swCheckInEnabled)
        spCheckInDay = findViewById(R.id.spCheckInDay)
        btnCheckInTime = findViewById(R.id.btnCheckInTime)

        etFullName = findViewById(R.id.etFullName)
        etCollegeName = findViewById(R.id.etCollegeName)
        spSatAvail = findViewById(R.id.spSatAvail)
        spSunAvail = findViewById(R.id.spSunAvail)
        spBackground = findViewById(R.id.spBackground)
        etYear = findViewById(R.id.etYear)
        etContact = findViewById(R.id.etContact)
        etComments = findViewById(R.id.etComments)
        etOtherRoom = findViewById(R.id.etOtherRoom)
        etTestUrl = findViewById(R.id.etTestUrl)

        dayChips = mapOf(
            Calendar.MONDAY to findViewById(R.id.chipMon),
            Calendar.TUESDAY to findViewById(R.id.chipTue),
            Calendar.WEDNESDAY to findViewById(R.id.chipWed),
            Calendar.THURSDAY to findViewById(R.id.chipThu),
            Calendar.FRIDAY to findViewById(R.id.chipFri),
            Calendar.SATURDAY to findViewById(R.id.chipSat),
            Calendar.SUNDAY to findViewById(R.id.chipSun)
        )
    }

    private fun setupSpinnersAndRooms() {
        fun makeAdapter(items: List<String>) =
            ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, items)

        spSatAvail.adapter = makeAdapter(Prefs.AVAILABILITY_OPTIONS)
        spSunAvail.adapter = makeAdapter(Prefs.AVAILABILITY_OPTIONS)
        spBackground.adapter = makeAdapter(Prefs.BACKGROUND_OPTIONS)
        spCheckInDay.adapter = makeAdapter(Prefs.DAY_NAMES)

        val container = findViewById<LinearLayout>(R.id.roomsContainer)
        container.removeAllViews()
        for (room in Prefs.ALL_ROOMS) {
            val cb = CheckBox(this).apply {
                text = room
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_primary))
            }
            roomCheckboxes[room] = cb
            container.addView(cb)
        }
    }

    private fun loadStateToUi() {
        etTargetGroups.setText(prefs.targetGroups)
        etKeywordFilter.setText(prefs.keywordFilter)
        swMasterEnabled.isChecked = prefs.masterEnabled
        swAutoSleepAfterSubmit.isChecked = prefs.autoSleepAfterSubmit

        val active = prefs.activeDays
        dayChips.forEach { (dow, chip) -> chip.isChecked = active.contains(dow) }

        btnWakeTime.text = "Wake: ${formatTime(prefs.wakeHour, prefs.wakeMinute)}"
        btnSleepTime.text = "Sleep: ${formatTime(prefs.sleepHour, prefs.sleepMinute)}"

        swCheckInEnabled.isChecked = prefs.checkInEnabled
        spCheckInDay.setSelection((prefs.checkInDay - 1).coerceIn(0, 6))
        btnCheckInTime.text = formatTime(prefs.checkInHour, prefs.checkInMinute)

        val p = prefs.loadProfile()
        etFullName.setText(p.fullName)
        etCollegeName.setText(p.collegeName)
        spSatAvail.setSelection(Prefs.AVAILABILITY_OPTIONS.indexOf(p.satAvailability).coerceAtLeast(0))
        spSunAvail.setSelection(Prefs.AVAILABILITY_OPTIONS.indexOf(p.sunAvailability).coerceAtLeast(0))
        spBackground.setSelection(Prefs.BACKGROUND_OPTIONS.indexOf(p.background).coerceAtLeast(0))
        etYear.setText(p.studyingYear)
        etContact.setText(p.contactNumber)
        etComments.setText(p.comments)
        etOtherRoom.setText(p.otherRoom)

        roomCheckboxes.forEach { (name, cb) -> cb.isChecked = p.rooms.contains(name) }
    }

    private fun setupListeners() {
        findViewById<MaterialButton>(R.id.btnNotifAccess).setOnClickListener {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }

        findViewById<MaterialButton>(R.id.btnExactAlarm).setOnClickListener {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM))
            } else {
                Toast.makeText(this, "Exact alarms already enabled on this Android version", Toast.LENGTH_SHORT).show()
            }
        }

        findViewById<MaterialButton>(R.id.btnBattery).setOnClickListener {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }

        btnWakeTime.setOnClickListener {
            TimePickerDialog(this, { _, h, m ->
                prefs.wakeHour = h
                prefs.wakeMinute = m
                btnWakeTime.text = "Wake: ${formatTime(h, m)}"
            }, prefs.wakeHour, prefs.wakeMinute, false).show()
        }

        btnSleepTime.setOnClickListener {
            TimePickerDialog(this, { _, h, m ->
                prefs.sleepHour = h
                prefs.sleepMinute = m
                btnSleepTime.text = "Sleep: ${formatTime(h, m)}"
            }, prefs.sleepHour, prefs.sleepMinute, false).show()
        }

        btnCheckInTime.setOnClickListener {
            TimePickerDialog(this, { _, h, m ->
                prefs.checkInHour = h
                prefs.checkInMinute = m
                btnCheckInTime.text = formatTime(h, m)
            }, prefs.checkInHour, prefs.checkInMinute, false).show()
        }

        findViewById<MaterialButton>(R.id.btnTestCheckIn).setOnClickListener {
            saveAllSettings(showToast = false)
            NotificationHelper.showCheckInNotification(this)
            Toast.makeText(this, "Test reminder sent!", Toast.LENGTH_SHORT).show()
        }

        btnToggleWakeNow.setOnClickListener {
            if (prefs.isManualWake || prefs.isMonitoringActive) {
                prefs.isManualWake = false
                prefs.isMonitoringActive = false
                WhatsAppWatcherService.activeInstance?.goToSleep()
                prefs.appendLog("Manually put to sleep")
            } else {
                prefs.isManualWake = true
                ScheduleManager.requestServiceWake(this)
                prefs.appendLog("Manually woken up -> watching now")
            }
            refreshStatusAndPerms()
        }

        findViewById<MaterialButton>(R.id.btnSkipNext).setOnClickListener {
            val skipped = ScheduleManager.skipUpcomingRun(this)
            Toast.makeText(this, "Skipped: $skipped", Toast.LENGTH_LONG).show()
            refreshStatusAndPerms()
        }

        findViewById<MaterialButton>(R.id.btnListenChats).setOnClickListener {
            prefs.discoveryUntilMs = System.currentTimeMillis() + 120_000L
            ScheduleManager.requestServiceWake(this)
            prefs.appendLog("Chat discovery active for 2 minutes")
            Toast.makeText(
                this,
                "Listening for 2 min. Wait for any WhatsApp message, then tap Pick Recent Chat.",
                Toast.LENGTH_LONG
            ).show()
            refreshStatusAndPerms()
        }

        findViewById<MaterialButton>(R.id.btnPickChat).setOnClickListener {
            val chats = prefs.getDiscoveredChats()
            if (chats.isEmpty()) {
                Toast.makeText(this, "No chats captured yet. Tap Listen 2 Min first.", Toast.LENGTH_LONG).show()
            } else {
                AlertDialog.Builder(this)
                    .setTitle("Select WhatsApp Group / Chat")
                    .setItems(chats.toTypedArray()) { _, which ->
                        etTargetGroups.setText(chats[which])
                    }
                    .show()
            }
        }

        findViewById<MaterialButton>(R.id.btnSaveAll).setOnClickListener {
            saveAllSettings(showToast = true)
        }

        findViewById<MaterialButton>(R.id.btnDryRunTest).setOnClickListener {
            saveAllSettings(showToast = false)
            val url = etTestUrl.text.toString().trim()
            if (url.isBlank()) {
                Toast.makeText(this, "Paste a Google Form link first", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            Toast.makeText(this, "Fetching & parsing form...", Toast.LENGTH_SHORT).show()
            CoroutineScope(Dispatchers.IO).launch {
                val res = FormSubmitter.submitForm(url, prefs.loadProfile(), dryRun = true)
                withContext(Dispatchers.Main) {
                    val body = buildString {
                        appendLine(res.message)
                        appendLine()
                        res.mappedPreview.forEach { appendLine("• $it") }
                    }
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle(if (res.success) "Dry Run Passed" else "Dry Run Found Issues")
                        .setMessage(body)
                        .setPositiveButton("OK", null)
                        .show()
                }
            }
        }
    }

    private fun saveAllSettings(showToast: Boolean) {
        prefs.targetGroups = etTargetGroups.text.toString()
        prefs.keywordFilter = etKeywordFilter.text.toString()
        prefs.masterEnabled = swMasterEnabled.isChecked
        prefs.autoSleepAfterSubmit = swAutoSleepAfterSubmit.isChecked
        prefs.activeDays = dayChips.filterValues { it.isChecked }.keys

        prefs.checkInEnabled = swCheckInEnabled.isChecked
        prefs.checkInDay = spCheckInDay.selectedItemPosition + 1

        val selectedRooms = roomCheckboxes.filterValues { it.isChecked }.keys
        prefs.saveProfile(
            FormProfile(
                fullName = etFullName.text.toString(),
                collegeName = etCollegeName.text.toString(),
                satAvailability = spSatAvail.selectedItem.toString(),
                sunAvailability = spSunAvail.selectedItem.toString(),
                background = spBackground.selectedItem.toString(),
                studyingYear = etYear.text.toString(),
                rooms = selectedRooms,
                otherRoom = etOtherRoom.text.toString(),
                contactNumber = etContact.text.toString(),
                comments = etComments.text.toString()
            )
        )

        ScheduleManager.scheduleAll(this)
        refreshStatusAndPerms()
        if (showToast) {
            Toast.makeText(this, "Saved! Next wake: ${ScheduleManager.getNextWakeDisplay(this)}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun refreshStatusAndPerms() {
        val isAwake = prefs.isManualWake || prefs.isMonitoringActive || ScheduleManager.isCurrentlyInsideScheduledWindow(prefs)
        val isDiscovering = prefs.isDiscoveryActive()

        when {
            isDiscovering -> {
                tvStatusBadge.text = "DISCOVERING CHATS (2 MIN)"
                tvStatusBadge.setTextColor(ContextCompat.getColor(this, R.color.amber_warn))
                btnToggleWakeNow.text = "Sleep Now"
            }
            isAwake -> {
                tvStatusBadge.text = "ACTIVE — WATCHING WHATSAPP"
                tvStatusBadge.setTextColor(ContextCompat.getColor(this, R.color.emerald_accent))
                btnToggleWakeNow.text = "Sleep Now"
            }
            else -> {
                tvStatusBadge.text = "SLEEPING (ZERO BATTERY)"
                tvStatusBadge.setTextColor(ContextCompat.getColor(this, R.color.violet_primary))
                btnToggleWakeNow.text = "Wake Now"
            }
        }

        val skippedInfo = if (prefs.skippedDateKey.isNotBlank()) "\nSkipped date: ${prefs.skippedDateKey}" else ""
        tvStatusDetails.text =
            "Target: ${prefs.targetGroups}\nNext wake: ${ScheduleManager.getNextWakeDisplay(this)}$skippedInfo"

        val hasNotifAccess = NotificationManagerCompat.getEnabledListenerPackages(this).contains(packageName)
        val hasExactAlarm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (getSystemService(Context.ALARM_SERVICE) as AlarmManager).canScheduleExactAlarms()
        } else true
        val hasPostNotif = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else true

        tvPermStatus.text = buildString {
            append(if (hasNotifAccess) "✓ Notification Access   " else "✗ Notification Access   ")
            append(if (hasExactAlarm) "✓ Exact Alarms   " else "✗ Exact Alarms   ")
            append(if (hasPostNotif) "✓ Alerts" else "✗ Alerts")
        }

        tvLogs.text = prefs.getLogs()
    }

    private fun requestPostNotificationsIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 501)
            }
        }
    }

    private fun formatTime(hour24: Int, minute: Int): String {
        val amPm = if (hour24 >= 12) "PM" else "AM"
        val h12 = when {
            hour24 == 0 -> 12
            hour24 > 12 -> hour24 - 12
            else -> hour24
        }
        return String.format(Locale.US, "%02d:%02d %s", h12, minute, amPm)
    }
}
