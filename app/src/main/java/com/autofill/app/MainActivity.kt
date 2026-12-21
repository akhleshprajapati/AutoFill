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
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.textfield.TextInputEditText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Calendar
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var prefs: Prefs
    private val roomChips = mutableMapOf<String, Chip>()
    private var isBindingUi = false

    // Shell & Tabs
    private lateinit var tvHeaderSubtitle: TextView
    private lateinit var mainScrollView: ScrollView
    private lateinit var bottomNav: BottomNavigationView
    private lateinit var tabHome: LinearLayout
    private lateinit var tabProfile: LinearLayout
    private lateinit var tabSettings: LinearLayout

    // Home Tab
    private lateinit var cardPermWarning: MaterialCardView
    private lateinit var tvPermWarningText: TextView
    private lateinit var cardProfileWarning: MaterialCardView
    private lateinit var cardHeroStatus: MaterialCardView
    private lateinit var tvStatusBadge: TextView
    private lateinit var tvStatusDetails: TextView
    private lateinit var btnSkipToggle: MaterialButton
    private lateinit var cgHomeSat: ChipGroup
    private lateinit var cgHomeSun: ChipGroup
    private lateinit var tvLogs: TextView

    // Profile Tab
    private lateinit var etFullName: TextInputEditText
    private lateinit var etCollegeName: TextInputEditText
    private lateinit var cgBackground: ChipGroup
    private lateinit var etYear: TextInputEditText
    private lateinit var etContact: TextInputEditText
    private lateinit var etComments: TextInputEditText
    private lateinit var cgRooms: ChipGroup
    private lateinit var etOtherRoom: TextInputEditText

    // Settings Tab
    private lateinit var etTargetGroups: TextInputEditText
    private lateinit var etKeywordFilter: TextInputEditText
    private lateinit var swMasterEnabled: MaterialSwitch
    private lateinit var swAutoSleepAfterSubmit: MaterialSwitch
    private lateinit var swNotifyOnWake: MaterialSwitch
    private lateinit var btnWakeTime: MaterialButton
    private lateinit var btnSleepTime: MaterialButton
    private lateinit var swCheckInEnabled: MaterialSwitch
    private lateinit var spCheckInDay: Spinner
    private lateinit var btnCheckInTime: MaterialButton
    private lateinit var tvPermStatus: TextView
    private lateinit var btnToggleAdvanced: MaterialButton
    private lateinit var advancedContainer: MaterialCardView
    private lateinit var btnToggleWakeNow: MaterialButton
    private lateinit var etTestUrl: TextInputEditText
    private lateinit var dayChips: Map<Int, Chip>

    private val satChipToValue by lazy {
        mapOf(
            R.id.chipSatFull to "Full Day",
            R.id.chipSatFirst to "1st Half Only",
            R.id.chipSatSecond to "2nd Half Only",
            R.id.chipSatOff to "Not Available"
        )
    }

    private val sunChipToValue by lazy {
        mapOf(
            R.id.chipSunFull to "Full Day",
            R.id.chipSunFirst to "1st Half Only",
            R.id.chipSunSecond to "2nd Half Only",
            R.id.chipSunOff to "Not Available"
        )
    }

    private val bgChipToValue by lazy {
        mapOf(
            R.id.chipBgScience to "Science",
            R.id.chipBgNonScience to "Non-science",
            R.id.chipBgObserver to "Observer"
        )
    }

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
        refreshStatusAndPerms()
    }

    override fun onResume() {
        super.onResume()
        ScheduleManager.scheduleAll(this)
        refreshStatusAndPerms()
    }

    override fun onPause() {
        super.onPause()
        autoSaveEdits()
    }

    private fun bindViews() {
        tvHeaderSubtitle = findViewById(R.id.tvHeaderSubtitle)
        mainScrollView = findViewById(R.id.mainScrollView)
        bottomNav = findViewById(R.id.bottomNav)
        tabHome = findViewById(R.id.tabHome)
        tabProfile = findViewById(R.id.tabProfile)
        tabSettings = findViewById(R.id.tabSettings)

        cardPermWarning = findViewById(R.id.cardPermWarning)
        tvPermWarningText = findViewById(R.id.tvPermWarningText)
        cardProfileWarning = findViewById(R.id.cardProfileWarning)
        cardHeroStatus = findViewById(R.id.cardHeroStatus)
        tvStatusBadge = findViewById(R.id.tvStatusBadge)
        tvStatusDetails = findViewById(R.id.tvStatusDetails)
        btnSkipToggle = findViewById(R.id.btnSkipToggle)
        cgHomeSat = findViewById(R.id.cgHomeSat)
        cgHomeSun = findViewById(R.id.cgHomeSun)
        tvLogs = findViewById(R.id.tvLogs)

        etFullName = findViewById(R.id.etFullName)
        etCollegeName = findViewById(R.id.etCollegeName)
        cgBackground = findViewById(R.id.cgBackground)
        etYear = findViewById(R.id.etYear)
        etContact = findViewById(R.id.etContact)
        etComments = findViewById(R.id.etComments)
        cgRooms = findViewById(R.id.cgRooms)
        etOtherRoom = findViewById(R.id.etOtherRoom)

        etTargetGroups = findViewById(R.id.etTargetGroups)
        etKeywordFilter = findViewById(R.id.etKeywordFilter)
        swMasterEnabled = findViewById(R.id.swMasterEnabled)
        swAutoSleepAfterSubmit = findViewById(R.id.swAutoSleepAfterSubmit)
        swNotifyOnWake = findViewById(R.id.swNotifyOnWake)
        btnWakeTime = findViewById(R.id.btnWakeTime)
        btnSleepTime = findViewById(R.id.btnSleepTime)
        swCheckInEnabled = findViewById(R.id.swCheckInEnabled)
        spCheckInDay = findViewById(R.id.spCheckInDay)
        btnCheckInTime = findViewById(R.id.btnCheckInTime)
        tvPermStatus = findViewById(R.id.tvPermStatus)
        btnToggleAdvanced = findViewById(R.id.btnToggleAdvanced)
        advancedContainer = findViewById(R.id.advancedContainer)
        btnToggleWakeNow = findViewById(R.id.btnToggleWakeNow)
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
        spCheckInDay.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            Prefs.DAY_NAMES
        )

        cgRooms.removeAllViews()
        roomChips.clear()
        for (room in Prefs.ALL_ROOMS) {
            val chip = layoutInflater.inflate(R.layout.item_room_chip, cgRooms, false) as Chip
            chip.id = View.generateViewId()
            chip.text = room
            chip.setOnCheckedChangeListener { _, _ ->
                if (!isBindingUi) {
                    saveProfileFromUi()
                    refreshStatusAndPerms()
                }
            }
            roomChips[room] = chip
            cgRooms.addView(chip)
        }
    }

    private fun loadStateToUi() {
        isBindingUi = true

        etTargetGroups.setText(prefs.targetGroups)
        etKeywordFilter.setText(prefs.keywordFilter)
        swMasterEnabled.isChecked = prefs.masterEnabled
        swAutoSleepAfterSubmit.isChecked = prefs.autoSleepAfterSubmit
        swNotifyOnWake.isChecked = prefs.notifyOnWake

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

        val satId = satChipToValue.entries.firstOrNull { it.value == p.satAvailability }?.key ?: R.id.chipSatFull
        val sunId = sunChipToValue.entries.firstOrNull { it.value == p.sunAvailability }?.key ?: R.id.chipSunFull
        val bgId = bgChipToValue.entries.firstOrNull { it.value == p.background }?.key ?: R.id.chipBgScience
        cgHomeSat.check(satId)
        cgHomeSun.check(sunId)
        cgBackground.check(bgId)

        etYear.setText(p.studyingYear)
        etContact.setText(p.contactNumber)
        etComments.setText(p.comments)
        etOtherRoom.setText(p.otherRoom)

        roomChips.forEach { (name, chip) -> chip.isChecked = p.rooms.contains(name) }

        isBindingUi = false
    }

    private fun getSelectedSatValue(): String =
        satChipToValue[cgHomeSat.checkedChipId] ?: "Full Day"

    private fun getSelectedSunValue(): String =
        sunChipToValue[cgHomeSun.checkedChipId] ?: "Full Day"

    private fun getSelectedBgValue(): String =
        bgChipToValue[cgBackground.checkedChipId] ?: "Science"

    private fun autoSaveEdits() {
        if (isBindingUi) return
        saveProfileFromUi()
        prefs.targetGroups = etTargetGroups.text?.toString().orEmpty()
        prefs.keywordFilter = etKeywordFilter.text?.toString().orEmpty()
    }

    private fun setupListeners() {
        // Bottom Navigation
        bottomNav.setOnItemSelectedListener { item ->
            autoSaveEdits()

            tabHome.visibility = if (item.itemId == R.id.nav_home) View.VISIBLE else View.GONE
            tabProfile.visibility = if (item.itemId == R.id.nav_profile) View.VISIBLE else View.GONE
            tabSettings.visibility = if (item.itemId == R.id.nav_settings) View.VISIBLE else View.GONE

            tvHeaderSubtitle.text = when (item.itemId) {
                R.id.nav_profile -> "Saved answers used when submitting"
                R.id.nav_settings -> "Group target, schedule & testing"
                else -> "Zero-touch WhatsApp form submitter"
            }

            mainScrollView.scrollTo(0, 0)
            refreshStatusAndPerms()
            true
        }

        // Home shortcuts
        findViewById<MaterialButton>(R.id.btnFixPermsQuick).setOnClickListener {
            bottomNav.selectedItemId = R.id.nav_settings
        }

        findViewById<MaterialButton>(R.id.btnFinishProfileQuick).setOnClickListener {
            bottomNav.selectedItemId = R.id.nav_profile
        }

        findViewById<MaterialButton>(R.id.btnClearLogs).setOnClickListener {
            getSharedPreferences("autofill_prefs", Context.MODE_PRIVATE)
                .edit()
                .remove("logs")
                .apply()
            refreshStatusAndPerms()
        }

        // Home: Skip / Undo Skip toggle
        btnSkipToggle.setOnClickListener {
            if (prefs.skippedDateKey.isNotBlank()) {
                val restored = ScheduleManager.clearSkip(this@MainActivity)
                Toast.makeText(this@MainActivity, "Skip removed ($restored restored)", Toast.LENGTH_SHORT).show()
            } else {
                val skipped = ScheduleManager.skipUpcomingRun(this@MainActivity)
                Toast.makeText(this@MainActivity, "Skipped: $skipped", Toast.LENGTH_LONG).show()
            }
            refreshStatusAndPerms()
        }

        // Home: 1-tap Sat & Sun chips
        cgHomeSat.setOnCheckedStateChangeListener { _, checkedIds ->
            if (isBindingUi || checkedIds.isEmpty()) return@setOnCheckedStateChangeListener
            prefs.updateWeekendAvailability(getSelectedSatValue(), getSelectedSunValue())
            refreshStatusAndPerms()
        }

        cgHomeSun.setOnCheckedStateChangeListener { _, checkedIds ->
            if (isBindingUi || checkedIds.isEmpty()) return@setOnCheckedStateChangeListener
            prefs.updateWeekendAvailability(getSelectedSatValue(), getSelectedSunValue())
            refreshStatusAndPerms()
        }

        // Profile: Background chip auto-save + Save button
        cgBackground.setOnCheckedStateChangeListener { _, checkedIds ->
            if (isBindingUi || checkedIds.isEmpty()) return@setOnCheckedStateChangeListener
            saveProfileFromUi()
        }

        findViewById<MaterialButton>(R.id.btnSaveProfile).setOnClickListener {
            saveProfileFromUi()
            Toast.makeText(this@MainActivity, "Profile saved!", Toast.LENGTH_SHORT).show()
            refreshStatusAndPerms()
        }

        // Settings: Target group & keywords
        findViewById<MaterialButton>(R.id.btnSaveTarget).setOnClickListener {
            prefs.targetGroups = etTargetGroups.text?.toString().orEmpty()
            prefs.keywordFilter = etKeywordFilter.text?.toString().orEmpty()
            val msg = if (prefs.targetGroups.isBlank()) {
                "Warning: Target group is empty (watching paused until set)"
            } else {
                "Target saved: ${prefs.targetGroups}"
            }
            Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
            refreshStatusAndPerms()
        }

        // Settings: Schedule controls
        swMasterEnabled.setOnCheckedChangeListener { _, checked ->
            if (isBindingUi) return@setOnCheckedChangeListener
            prefs.masterEnabled = checked
            ScheduleManager.scheduleAll(this@MainActivity)
            refreshStatusAndPerms()
        }

        swAutoSleepAfterSubmit.setOnCheckedChangeListener { _, checked ->
            if (isBindingUi) return@setOnCheckedChangeListener
            prefs.autoSleepAfterSubmit = checked
            ScheduleManager.scheduleAll(this@MainActivity)
            refreshStatusAndPerms()
        }

        swNotifyOnWake.setOnCheckedChangeListener { _, checked ->
            if (isBindingUi) return@setOnCheckedChangeListener
            prefs.notifyOnWake = checked
        }

        dayChips.values.forEach { chip ->
            chip.setOnCheckedChangeListener { _, _ ->
                if (isBindingUi) return@setOnCheckedChangeListener
                prefs.activeDays = dayChips.filterValues { it.isChecked }.keys
                ScheduleManager.scheduleAll(this@MainActivity)
                refreshStatusAndPerms()
            }
        }

        btnWakeTime.setOnClickListener {
            TimePickerDialog(this@MainActivity, { _, h, m ->
                prefs.wakeHour = h
                prefs.wakeMinute = m
                btnWakeTime.text = "Wake: ${formatTime(h, m)}"
                ScheduleManager.scheduleAll(this@MainActivity)
                refreshStatusAndPerms()
            }, prefs.wakeHour, prefs.wakeMinute, false).show()
        }

        btnSleepTime.setOnClickListener {
            TimePickerDialog(this@MainActivity, { _, h, m ->
                prefs.sleepHour = h
                prefs.sleepMinute = m
                btnSleepTime.text = "Sleep: ${formatTime(h, m)}"
                ScheduleManager.scheduleAll(this@MainActivity)
                refreshStatusAndPerms()
            }, prefs.sleepHour, prefs.sleepMinute, false).show()
        }

        // Settings: Weekly Check-In reminder
        swCheckInEnabled.setOnCheckedChangeListener { _, checked ->
            if (isBindingUi) return@setOnCheckedChangeListener
            prefs.checkInEnabled = checked
            ScheduleManager.scheduleAll(this@MainActivity)
        }

        spCheckInDay.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                if (isBindingUi) return
                prefs.checkInDay = pos + 1
                ScheduleManager.scheduleAll(this@MainActivity)
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        btnCheckInTime.setOnClickListener {
            TimePickerDialog(this@MainActivity, { _, h, m ->
                prefs.checkInHour = h
                prefs.checkInMinute = m
                btnCheckInTime.text = formatTime(h, m)
                ScheduleManager.scheduleAll(this@MainActivity)
            }, prefs.checkInHour, prefs.checkInMinute, false).show()
        }

        findViewById<MaterialButton>(R.id.btnTestCheckIn).setOnClickListener {
            autoSaveEdits()
            NotificationHelper.showCheckInNotification(this@MainActivity)
            Toast.makeText(this@MainActivity, "Test reminder sent!", Toast.LENGTH_SHORT).show()
        }

        // Settings: Permissions buttons
        findViewById<MaterialButton>(R.id.btnNotifAccess).setOnClickListener {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }

        findViewById<MaterialButton>(R.id.btnExactAlarm).setOnClickListener {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM))
            } else {
                Toast.makeText(this@MainActivity, "Exact alarms already enabled on this Android version", Toast.LENGTH_SHORT).show()
            }
        }

        findViewById<MaterialButton>(R.id.btnBattery).setOnClickListener {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }

        // Settings: Collapsible Advanced Tools
        btnToggleAdvanced.setOnClickListener {
            val showing = advancedContainer.visibility == View.VISIBLE
            advancedContainer.visibility = if (showing) View.GONE else View.VISIBLE
            btnToggleAdvanced.text = if (showing) {
                "Show Test & Advanced Tools ▾"
            } else {
                "Hide Test & Advanced Tools ▴"
            }
        }

        btnToggleWakeNow.setOnClickListener {
            autoSaveEdits()
            val isAwakeOrDiscovering =
                prefs.isManualWake || prefs.isMonitoringActive || prefs.isDiscoveryActive()
            if (isAwakeOrDiscovering) {
                prefs.isManualWake = false
                prefs.isMonitoringActive = false
                prefs.discoveryUntilMs = 0L
                prefs.wakeGraceUntilMs = 0L
                prefs.postSubmitSleepAtMs = 0L
                prefs.wakeAlertPending = false
                ScheduleManager.cancelWakeVerification(this@MainActivity)
                WhatsAppWatcherService.activeInstance?.goToSleep()
                prefs.appendLog("Manually put to sleep")
                ScheduleManager.scheduleAll(this@MainActivity)
                Toast.makeText(this@MainActivity, "Put to sleep", Toast.LENGTH_SHORT).show()
            } else {
                prefs.discoveryUntilMs = 0L
                prefs.isManualWake = true
                ScheduleManager.requestServiceWake(this@MainActivity)
                prefs.appendLog("Manually woken up -> watching now")
                Toast.makeText(this@MainActivity, "Awake — watching ${prefs.targetGroups}", Toast.LENGTH_SHORT).show()
            }
            refreshStatusAndPerms()
        }

        findViewById<MaterialButton>(R.id.btnRestoreDefaults).setOnClickListener {
            prefs.targetGroups = "Curiouscity Volunteers"
            prefs.keywordFilter = Prefs.DEFAULT_KEYWORDS
            prefs.masterEnabled = true
            prefs.activeDays = setOf(Calendar.WEDNESDAY)
            prefs.wakeHour = 5
            prefs.wakeMinute = 0
            prefs.sleepHour = 23
            prefs.sleepMinute = 0
            prefs.autoSleepAfterSubmit = true
            prefs.notifyOnWake = true
            prefs.isManualWake = false
            prefs.isMonitoringActive = false
            prefs.discoveryUntilMs = 0L
            prefs.wakeGraceUntilMs = 0L
            prefs.postSubmitSleepAtMs = 0L
            prefs.skippedDateKey = ""
            ScheduleManager.cancelWakeVerification(this@MainActivity)
            WhatsAppWatcherService.activeInstance?.goToSleep()
            loadStateToUi()
            ScheduleManager.scheduleAll(this@MainActivity)
            prefs.appendLog("Restored Curiouscity Wed 5:00 AM defaults")
            refreshStatusAndPerms()
            Toast.makeText(this@MainActivity, "Restored Curiouscity Wed 5:00 AM defaults!", Toast.LENGTH_LONG).show()
        }

        findViewById<MaterialButton>(R.id.btnListenChats).setOnClickListener {
            prefs.discoveryUntilMs = System.currentTimeMillis() + 120_000L
            ScheduleManager.requestServiceWake(this@MainActivity)
            prefs.appendLog("Chat discovery active for 2 minutes")
            Toast.makeText(
                this@MainActivity,
                "Listening for 2 min. Once a WhatsApp message arrives, tap Pick Recent Chat.",
                Toast.LENGTH_LONG
            ).show()
            refreshStatusAndPerms()
        }

        findViewById<MaterialButton>(R.id.btnPickChat).setOnClickListener {
            val chats = prefs.getDiscoveredChats()
            if (chats.isEmpty()) {
                Toast.makeText(this@MainActivity, "No chats captured yet. Tap Listen 2 Min first.", Toast.LENGTH_LONG).show()
            } else {
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("Select WhatsApp Group / Chat")
                    .setItems(chats.toTypedArray()) { _, which ->
                        etTargetGroups.setText(chats[which])
                        prefs.targetGroups = chats[which]
                        prefs.discoveryUntilMs = 0L
                        refreshStatusAndPerms()
                        Toast.makeText(this@MainActivity, "Target set to ${chats[which]}", Toast.LENGTH_SHORT).show()
                    }
                    .show()
            }
        }

        findViewById<MaterialButton>(R.id.btnDryRunTest).setOnClickListener {
            autoSaveEdits()
            val url = etTestUrl.text?.toString()?.trim().orEmpty()
            if (url.isBlank()) {
                Toast.makeText(this@MainActivity, "Paste a Google Form link first", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            Toast.makeText(this@MainActivity, "Fetching & parsing form...", Toast.LENGTH_SHORT).show()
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

    private fun saveProfileFromUi() {
        val selectedRooms = roomChips.filterValues { it.isChecked }.keys
        prefs.saveProfile(
            FormProfile(
                fullName = etFullName.text?.toString().orEmpty(),
                collegeName = etCollegeName.text?.toString().orEmpty(),
                satAvailability = getSelectedSatValue(),
                sunAvailability = getSelectedSunValue(),
                background = getSelectedBgValue(),
                studyingYear = etYear.text?.toString().orEmpty(),
                rooms = selectedRooms,
                otherRoom = etOtherRoom.text?.toString().orEmpty(),
                contactNumber = etContact.text?.toString().orEmpty(),
                comments = etComments.text?.toString().orEmpty()
            )
        )
    }

    private fun refreshStatusAndPerms() {
        val isDiscovering = prefs.isDiscoveryActive()
        val isAwake = prefs.isManualWake || prefs.isMonitoringActive || ScheduleManager.isCurrentlyInsideScheduledWindow(prefs)
        val isBound = WhatsAppWatcherService.activeInstance != null

        when {
            isDiscovering -> {
                tvStatusBadge.text = "● DISCOVERING CHATS (2 MIN)"
                val col = ContextCompat.getColor(this, R.color.amber_warn)
                tvStatusBadge.setTextColor(col)
                cardHeroStatus.strokeColor = col
                btnToggleWakeNow.text = "Stop & Sleep Now"
            }
            isAwake && isBound -> {
                tvStatusBadge.text = "● ACTIVE — WATCHING WHATSAPP"
                val col = ContextCompat.getColor(this, R.color.emerald_accent)
                tvStatusBadge.setTextColor(col)
                cardHeroStatus.strokeColor = col
                btnToggleWakeNow.text = "Sleep Now"
            }
            isAwake && !isBound -> {
                tvStatusBadge.text = "● WAKING UP — BINDING LISTENER..."
                val col = ContextCompat.getColor(this, R.color.amber_warn)
                tvStatusBadge.setTextColor(col)
                cardHeroStatus.strokeColor = col
                btnToggleWakeNow.text = "Sleep Now"
                ScheduleManager.requestServiceWake(this)
            }
            !prefs.masterEnabled -> {
                tvStatusBadge.text = "● PAUSED (SCHEDULE OFF)"
                val col = ContextCompat.getColor(this, R.color.text_secondary)
                tvStatusBadge.setTextColor(col)
                cardHeroStatus.strokeColor = ContextCompat.getColor(this, R.color.card_stroke)
                btnToggleWakeNow.text = "Wake Now (Manual Test)"
            }
            else -> {
                tvStatusBadge.text = "● ARMED & SLEEPING"
                val col = ContextCompat.getColor(this, R.color.violet_primary)
                tvStatusBadge.setTextColor(col)
                cardHeroStatus.strokeColor = col
                btnToggleWakeNow.text = "Wake Now (Manual Test)"
            }
        }

        val p = prefs.loadProfile()
        val roomCount = p.rooms.size + if (p.otherRoom.isNotBlank()) 1 else 0
        val targetDisplay = prefs.targetGroups.ifBlank { "(Not set!)" }
        val skippedInfo = if (prefs.skippedDateKey.isNotBlank()) {
            "\nSkipped: ${prefs.skippedDateKey}"
        } else {
            ""
        }

        val graceMinsLeft = ((prefs.postSubmitSleepAtMs - System.currentTimeMillis()) / 60_000L).coerceAtLeast(0L)
        val graceInfo = if (prefs.autoSleepAfterSubmit &&
            prefs.lastSubmittedDateKey == Prefs.todayDateKey() &&
            prefs.postSubmitSleepAtMs > System.currentTimeMillis()
        ) {
            "\nRepost watch: ${graceMinsLeft + 1} min left before sleep"
        } else {
            ""
        }

        tvStatusDetails.text = buildString {
            append("Group: $targetDisplay")
            append("\nNext wake: ${ScheduleManager.getNextWakeDisplay(this@MainActivity)}")
            append("\nSaved: ${p.satAvailability} Sat • ${p.sunAvailability} Sun • $roomCount room(s)")
            append(graceInfo)
            append(skippedInfo)
        }

        cardProfileWarning.visibility =
            if (p.fullName.isBlank() || p.contactNumber.isBlank()) View.VISIBLE else View.GONE

        if (prefs.skippedDateKey.isNotBlank()) {
            btnSkipToggle.text = "Undo Skip (${prefs.skippedDateKey})"
        } else {
            btnSkipToggle.text = "Skip Upcoming Run"
        }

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

        val missing = mutableListOf<String>()
        if (!hasNotifAccess) missing.add("Notification Access")
        if (!hasExactAlarm) missing.add("Exact Alarms")
        if (!hasPostNotif) missing.add("Notifications")

        if (missing.isNotEmpty()) {
            cardPermWarning.visibility = View.VISIBLE
            tvPermWarningText.text = "Missing: ${missing.joinToString(", ")}"
        } else {
            cardPermWarning.visibility = View.GONE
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
