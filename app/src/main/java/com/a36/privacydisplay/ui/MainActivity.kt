package com.a36.privacydisplay.ui

import android.Manifest
import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.a36.privacydisplay.R
import com.a36.privacydisplay.data.IntruderAction
import com.a36.privacydisplay.data.IntruderSensitivity
import com.a36.privacydisplay.data.PatternType
import com.a36.privacydisplay.data.PrivacyMode
import com.a36.privacydisplay.data.PrivacyPreferences
import com.a36.privacydisplay.data.TintTone
import com.a36.privacydisplay.databinding.ActivityMainBinding
import com.a36.privacydisplay.service.AntiPeekDetector
import com.a36.privacydisplay.service.PrivacyOverlayService
import com.a36.privacydisplay.service.PrivacyTileService
import com.a36.privacydisplay.util.PermissionHelper
import com.google.android.material.dialog.MaterialAlertDialogBuilder

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var prefs: PrivacyPreferences
    private var suppressUiEvents = false

    private var testDetector: AntiPeekDetector? = null
    private var isLiveTestingCamera = false
    private var lastTestVibrateMs = 0L

    private val cameraPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        updatePermissionBadges()
        if (granted) {
            if (isLiveTestingCamera) {
                startLiveCameraTest()
            } else {
                prefs.cameraGuardEnabled = true
                syncControlsFromPrefs()
            }
        } else {
            isLiveTestingCamera = false
            Toast.makeText(this, R.string.need_camera_perm, Toast.LENGTH_LONG).show()
            prefs.cameraGuardEnabled = false
            syncControlsFromPrefs()
        }
    }

    private val notifPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        updatePermissionBadges()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        prefs = PrivacyPreferences(this)
        binding.previewFilter.setPreviewMode(true)

        applyInsets()
        setupListeners()
        syncControlsFromPrefs()
        updatePermissionBadges()
    }

    override fun onResume() {
        super.onResume()
        updatePermissionBadges()
        syncControlsFromPrefs()
        PrivacyOverlayService.setGuardListener { faces, intruder ->
            runOnUiThread {
                if (!isLiveTestingCamera) {
                    updateGuardStatusBadge(
                        scanning = PrivacyOverlayService.isCameraGuardActive,
                        faceCount = faces,
                        intruder = intruder
                    )
                }
            }
        }
        if (!isLiveTestingCamera) {
            updateGuardStatusBadge(
                scanning = PrivacyOverlayService.isCameraGuardActive,
                faceCount = PrivacyOverlayService.lastDetectedFaces,
                intruder = PrivacyOverlayService.lastDetectedFaces >= 2
            )
        }
    }

    override fun onPause() {
        PrivacyOverlayService.setGuardListener(null)
        if (isLiveTestingCamera) {
            stopLiveCameraTest()
        }
        super.onPause()
    }

    private fun applyInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(binding.rootScroll) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom + dp(24f).toInt())
            insets
        }
    }

    private fun setupListeners() {
        // Master toggle
        binding.switchMaster.setOnCheckedChangeListener { _, checked ->
            if (suppressUiEvents) return@setOnCheckedChangeListener
            if (checked) {
                if (!PermissionHelper.canDrawOverlays(this)) {
                    suppressUiEvents = true
                    binding.switchMaster.isChecked = false
                    suppressUiEvents = false
                    Toast.makeText(this, R.string.need_overlay_perm, Toast.LENGTH_LONG).show()
                    startActivity(PermissionHelper.overlayPermissionIntent(this))
                    return@setOnCheckedChangeListener
                }
                if (prefs.cameraGuardEnabled && !PermissionHelper.hasCameraPermission(this)) {
                    cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                }
                if (isLiveTestingCamera) stopLiveCameraTest()
                if (!PermissionHelper.hasNotificationPermission(this) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
                PrivacyOverlayService.startAction(this, PrivacyOverlayService.ACTION_START)
                binding.tvMasterDesc.text = getString(R.string.master_desc_on)
            } else {
                PrivacyOverlayService.startAction(this, PrivacyOverlayService.ACTION_STOP)
                binding.tvMasterDesc.text = getString(R.string.master_desc_off)
            }
        }

        // Camera guard switch (mandatory ML Kit feature)
        binding.switchCameraGuard.setOnCheckedChangeListener { _, checked ->
            if (suppressUiEvents) return@setOnCheckedChangeListener
            if (checked && !PermissionHelper.hasCameraPermission(this)) {
                prefs.cameraGuardEnabled = true
                cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                return@setOnCheckedChangeListener
            }
            prefs.cameraGuardEnabled = checked
            if (!checked && isLiveTestingCamera) {
                stopLiveCameraTest()
            }
            if (!checked) {
                updateGuardStatusBadge(scanning = false, faceCount = 0, intruder = false)
            }
        }

        // Live test button for ML Kit face detection right inside the app
        binding.btnTestCameraGuard.setOnClickListener {
            if (isLiveTestingCamera) {
                stopLiveCameraTest()
            } else {
                if (PrivacyOverlayService.isCameraGuardActive) {
                    // Temporarily pause overlay service while testing live inside the app
                    PrivacyOverlayService.startAction(this, PrivacyOverlayService.ACTION_STOP)
                    suppressUiEvents = true
                    binding.switchMaster.isChecked = false
                    binding.tvMasterDesc.text = getString(R.string.master_desc_off)
                    suppressUiEvents = false
                }
                if (!PermissionHelper.hasCameraPermission(this)) {
                    isLiveTestingCamera = true
                    cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                } else {
                    startLiveCameraTest()
                }
            }
        }

        // Intruder Action Chips
        binding.chipGroupIntruderAction.setOnCheckedStateChangeListener { _, checkedIds ->
            if (suppressUiEvents) return@setOnCheckedStateChangeListener
            val id = checkedIds.firstOrNull() ?: return@setOnCheckedStateChangeListener
            prefs.intruderAction = when (id) {
                R.id.chipActionDarken -> IntruderAction.DARKEN
                R.id.chipActionVibrate -> IntruderAction.VIBRATE
                else -> IntruderAction.BOTH
            }
        }

        // Sensitivity Chips
        binding.chipGroupSensitivity.setOnCheckedStateChangeListener { _, checkedIds ->
            if (suppressUiEvents) return@setOnCheckedStateChangeListener
            val id = checkedIds.firstOrNull() ?: return@setOnCheckedStateChangeListener
            prefs.intruderSensitivity = when (id) {
                R.id.chipSensHigh -> IntruderSensitivity.HIGH
                else -> IntruderSensitivity.NORMAL
            }
        }

        // Hold duration slider
        binding.sliderGuardHold.addOnChangeListener { _, value, fromUser ->
            val sec = value.toInt()
            binding.tvGuardHoldValue.text = getString(R.string.guard_hold_value, sec)
            if (fromUser) prefs.intruderHoldSeconds = sec
        }

        binding.switchGuardPill.setOnCheckedChangeListener { _, checked ->
            if (!suppressUiEvents) prefs.showGuardAlertPill = checked
        }

        // Mode chips
        binding.chipGroupMode.setOnCheckedStateChangeListener { _, checkedIds ->
            if (suppressUiEvents) return@setOnCheckedStateChangeListener
            val id = checkedIds.firstOrNull() ?: return@setOnCheckedStateChangeListener
            prefs.mode = when (id) {
                R.id.chipModeCurtain -> PrivacyMode.CURTAIN
                R.id.chipModeMaximum -> PrivacyMode.MAXIMUM
                else -> PrivacyMode.FILTER
            }
            updateModeDependentUi(prefs.mode)
            refreshPreview()
        }

        // Filter sliders
        binding.sliderOpacity.addOnChangeListener { _, value, fromUser ->
            val pct = value.toInt()
            binding.tvOpacityValue.text = getString(R.string.opacity_value, pct)
            if (fromUser) {
                prefs.opacityPercent = pct
                refreshPreview()
            }
        }

        binding.sliderDensity.addOnChangeListener { _, value, fromUser ->
            val d = value.toInt()
            binding.tvDensityValue.text = getString(R.string.density_value, d)
            if (fromUser) {
                prefs.patternDensity = d
                refreshPreview()
            }
        }

        // Pattern chips
        binding.chipGroupPattern.setOnCheckedStateChangeListener { _, checkedIds ->
            if (suppressUiEvents) return@setOnCheckedStateChangeListener
            val id = checkedIds.firstOrNull() ?: return@setOnCheckedStateChangeListener
            prefs.pattern = when (id) {
                R.id.chipPatternHorizontal -> PatternType.HORIZONTAL_LINES
                R.id.chipPatternGrid -> PatternType.MICRO_GRID
                R.id.chipPatternNone -> PatternType.NONE
                else -> PatternType.VERTICAL_LOUVERS
            }
            binding.sliderDensity.isEnabled = prefs.pattern != PatternType.NONE
            refreshPreview()
        }

        // Curtain sliders
        binding.sliderCurtainHeight.addOnChangeListener { _, value, fromUser ->
            val pct = value.toInt()
            binding.tvCurtainHeightValue.text = getString(R.string.opacity_value, pct)
            if (fromUser) {
                prefs.curtainHeightPercent = pct
                refreshPreview()
            }
        }

        binding.sliderCurtainDim.addOnChangeListener { _, value, fromUser ->
            val pct = value.toInt()
            binding.tvCurtainDimValue.text = getString(R.string.opacity_value, pct)
            if (fromUser) {
                prefs.curtainDimPercent = pct
                refreshPreview()
            }
        }

        // Tone chips
        binding.chipGroupTone.setOnCheckedStateChangeListener { _, checkedIds ->
            if (suppressUiEvents) return@setOnCheckedStateChangeListener
            val id = checkedIds.firstOrNull() ?: return@setOnCheckedStateChangeListener
            prefs.tone = when (id) {
                R.id.chipToneSlate -> TintTone.SLATE_DARK
                R.id.chipToneWarm -> TintTone.WARM_NIGHT
                else -> TintTone.PURE_BLACK
            }
            refreshPreview()
        }

        // Auto conditions
        binding.switchAutoApps.setOnCheckedChangeListener { _, checked ->
            if (!suppressUiEvents) prefs.autoAppEnabled = checked
        }
        binding.btnChooseApps.setOnClickListener {
            startActivity(Intent(this, AppPickerActivity::class.java))
        }
        binding.switchAutoPassword.setOnCheckedChangeListener { _, checked ->
            if (!suppressUiEvents) prefs.autoPasswordEnabled = checked
        }
        binding.switchNotifShield.setOnCheckedChangeListener { _, checked ->
            if (!suppressUiEvents) {
                prefs.notificationShieldEnabled = checked
                if (checked && !PermissionHelper.isNotificationListenerEnabled(this)) {
                    startActivity(PermissionHelper.notificationListenerSettingsIntent())
                }
            }
        }
        binding.switchPauseLock.setOnCheckedChangeListener { _, checked ->
            if (!suppressUiEvents) prefs.pauseOnLockScreen = checked
        }

        // Permissions rows
        binding.rowPermOverlay.setOnClickListener {
            startActivity(PermissionHelper.overlayPermissionIntent(this))
        }
        binding.rowPermCamera.setOnClickListener {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
        binding.rowPermNotif.setOnClickListener {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                !PermissionHelper.hasNotificationPermission(this)
            ) {
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                startActivity(PermissionHelper.appNotificationSettingsIntent(this))
            }
        }
        binding.rowPermAccessibility.setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.perm_accessibility)
                .setMessage(R.string.accessibility_disclosure)
                .setPositiveButton(R.string.dialog_ok) { _, _ ->
                    startActivity(PermissionHelper.accessibilitySettingsIntent())
                }
                .setNegativeButton(R.string.dialog_cancel, null)
                .show()
        }
        binding.rowPermNotifListener.setOnClickListener {
            startActivity(PermissionHelper.notificationListenerSettingsIntent())
        }
        binding.rowPermBattery.setOnClickListener {
            runCatching {
                startActivity(PermissionHelper.batteryOptimizationIntent(this))
            }
        }

        binding.btnAddQuickTile.setOnClickListener { requestAddQuickPanelTile() }
    }

    private fun startLiveCameraTest() {
        isLiveTestingCamera = true
        binding.btnTestCameraGuard.text = getString(R.string.guard_test_stop)
        updateGuardStatusBadge(scanning = true, faceCount = 0, intruder = false)

        testDetector = AntiPeekDetector(
            context = this,
            sensitivityProvider = { prefs.intruderSensitivity },
            onResult = { result ->
                updateGuardStatusBadge(
                    scanning = true,
                    faceCount = result.totalFaces,
                    intruder = result.intruderDetected
                )
                // Mirror the intruder darken + vibrate reaction live on preview
                val baseCfg = prefs.loadConfig()
                if (result.intruderDetected) {
                    if (baseCfg.intruderAction != IntruderAction.VIBRATE) {
                        binding.previewFilter.updateConfig(
                            baseCfg.copy(
                                mode = PrivacyMode.MAXIMUM,
                                opacityPercent = PrivacyPreferences.MAX_SAFE_OPACITY,
                                patternDensity = 5
                            )
                        )
                    }
                    if (baseCfg.intruderAction != IntruderAction.DARKEN) {
                        val now = System.currentTimeMillis()
                        if (now - lastTestVibrateMs > 2_500L) {
                            lastTestVibrateMs = now
                            vibrateAlert()
                        }
                    }
                } else {
                    binding.previewFilter.updateConfig(baseCfg)
                }
            },
            onError = { err ->
                Toast.makeText(this, getString(R.string.camera_error_toast, err), Toast.LENGTH_LONG).show()
                stopLiveCameraTest()
            }
        )
        testDetector?.start(this)
    }

    private fun stopLiveCameraTest() {
        isLiveTestingCamera = false
        testDetector?.stop()
        testDetector = null
        binding.btnTestCameraGuard.text = getString(R.string.guard_test_start)
        updateGuardStatusBadge(scanning = false, faceCount = 0, intruder = false)
        refreshPreview()
    }

    private fun updateGuardStatusBadge(scanning: Boolean, faceCount: Int, intruder: Boolean) {
        when {
            !scanning -> {
                binding.tvGuardStatus.text = getString(R.string.guard_status_idle)
                binding.tvGuardStatus.setBackgroundResource(R.drawable.bg_status_warn)
                binding.tvGuardStatus.setTextColor(ContextCompat.getColor(this, R.color.status_warn_fg))
            }
            intruder || faceCount >= 2 -> {
                binding.tvGuardStatus.text = getString(R.string.guard_status_intruder, faceCount)
                binding.tvGuardStatus.setBackgroundResource(R.drawable.bg_status_danger)
                binding.tvGuardStatus.setTextColor(0xFFFCA5A5.toInt())
            }
            faceCount == 1 -> {
                binding.tvGuardStatus.text = getString(R.string.guard_status_scanning_one)
                binding.tvGuardStatus.setBackgroundResource(R.drawable.bg_status_ok)
                binding.tvGuardStatus.setTextColor(ContextCompat.getColor(this, R.color.status_ok_fg))
            }
            else -> {
                binding.tvGuardStatus.text = getString(R.string.guard_status_scanning_zero)
                binding.tvGuardStatus.setBackgroundResource(R.drawable.bg_badge_blue)
                binding.tvGuardStatus.setTextColor(ContextCompat.getColor(this, R.color.oneui_blue_bright))
            }
        }
    }

    private fun syncControlsFromPrefs() {
        val cfg = prefs.loadConfig()
        suppressUiEvents = true

        val activeNow = PrivacyOverlayService.isRunning && cfg.enabled
        binding.switchMaster.isChecked = activeNow
        binding.tvMasterDesc.text = getString(
            if (activeNow) R.string.master_desc_on else R.string.master_desc_off
        )

        binding.switchCameraGuard.isChecked = cfg.cameraGuardEnabled
        binding.chipGroupIntruderAction.check(
            when (cfg.intruderAction) {
                IntruderAction.DARKEN -> R.id.chipActionDarken
                IntruderAction.VIBRATE -> R.id.chipActionVibrate
                IntruderAction.BOTH -> R.id.chipActionBoth
            }
        )
        binding.chipGroupSensitivity.check(
            when (cfg.intruderSensitivity) {
                IntruderSensitivity.HIGH -> R.id.chipSensHigh
                IntruderSensitivity.NORMAL -> R.id.chipSensNormal
            }
        )
        binding.sliderGuardHold.value = cfg.intruderHoldSeconds.toFloat()
        binding.tvGuardHoldValue.text = getString(R.string.guard_hold_value, cfg.intruderHoldSeconds)
        binding.switchGuardPill.isChecked = cfg.showGuardAlertPill

        binding.chipGroupMode.check(
            when (cfg.mode) {
                PrivacyMode.CURTAIN -> R.id.chipModeCurtain
                PrivacyMode.MAXIMUM -> R.id.chipModeMaximum
                PrivacyMode.FILTER -> R.id.chipModeFilter
            }
        )

        binding.sliderOpacity.value = cfg.opacityPercent.toFloat()
        binding.tvOpacityValue.text = getString(R.string.opacity_value, cfg.opacityPercent)

        binding.sliderDensity.value = cfg.patternDensity.toFloat()
        binding.tvDensityValue.text = getString(R.string.density_value, cfg.patternDensity)
        binding.sliderDensity.isEnabled = cfg.pattern != PatternType.NONE

        binding.chipGroupPattern.check(
            when (cfg.pattern) {
                PatternType.HORIZONTAL_LINES -> R.id.chipPatternHorizontal
                PatternType.MICRO_GRID -> R.id.chipPatternGrid
                PatternType.NONE -> R.id.chipPatternNone
                PatternType.VERTICAL_LOUVERS -> R.id.chipPatternVertical
            }
        )

        binding.sliderCurtainHeight.value = cfg.curtainHeightPercent.toFloat()
        binding.tvCurtainHeightValue.text = getString(R.string.opacity_value, cfg.curtainHeightPercent)

        binding.sliderCurtainDim.value = cfg.curtainDimPercent.toFloat()
        binding.tvCurtainDimValue.text = getString(R.string.opacity_value, cfg.curtainDimPercent)

        binding.chipGroupTone.check(
            when (cfg.tone) {
                TintTone.SLATE_DARK -> R.id.chipToneSlate
                TintTone.WARM_NIGHT -> R.id.chipToneWarm
                TintTone.PURE_BLACK -> R.id.chipToneBlack
            }
        )

        binding.switchAutoApps.isChecked = cfg.autoAppEnabled
        binding.tvSelectedAppsSummary.text = if (cfg.protectedApps.isEmpty()) {
            getString(R.string.cond_apps_count_zero)
        } else {
            getString(R.string.cond_apps_count, cfg.protectedApps.size)
        }
        binding.switchAutoPassword.isChecked = cfg.autoPasswordEnabled
        binding.switchNotifShield.isChecked = cfg.notificationShieldEnabled
        binding.switchPauseLock.isChecked = cfg.pauseOnLockScreen

        suppressUiEvents = false
        updateModeDependentUi(cfg.mode)
        refreshPreview()
    }

    private fun updateModeDependentUi(mode: PrivacyMode) {
        when (mode) {
            PrivacyMode.CURTAIN -> {
                binding.containerFilterControls.visibility = View.GONE
                binding.containerCurtainControls.visibility = View.VISIBLE
                binding.tvPreviewHint.text = getString(R.string.preview_hint_curtain)
            }
            PrivacyMode.MAXIMUM -> {
                binding.containerFilterControls.visibility = View.VISIBLE
                binding.containerCurtainControls.visibility = View.GONE
                binding.tvPreviewHint.text = getString(R.string.preview_hint_maximum)
            }
            PrivacyMode.FILTER -> {
                binding.containerFilterControls.visibility = View.VISIBLE
                binding.containerCurtainControls.visibility = View.GONE
                binding.tvPreviewHint.text = getString(R.string.preview_hint_filter)
            }
        }
    }

    private fun refreshPreview() {
        binding.previewFilter.updateConfig(prefs.loadConfig())
    }

    private fun updatePermissionBadges() {
        setBadge(binding.badgePermOverlay, PermissionHelper.canDrawOverlays(this))
        setBadge(binding.badgePermCamera, PermissionHelper.hasCameraPermission(this))
        setBadge(binding.badgePermNotif, PermissionHelper.hasNotificationPermission(this))
        setBadge(binding.badgePermAccessibility, PermissionHelper.isAccessibilityEnabled(this))
        setBadge(binding.badgePermNotifListener, PermissionHelper.isNotificationListenerEnabled(this))
        setBadge(binding.badgePermBattery, PermissionHelper.isIgnoringBatteryOptimizations(this))
    }

    private fun setBadge(badge: TextView, granted: Boolean) {
        if (granted) {
            badge.text = getString(R.string.perm_granted)
            badge.setBackgroundResource(R.drawable.bg_status_ok)
            badge.setTextColor(ContextCompat.getColor(this, R.color.status_ok_fg))
        } else {
            badge.text = getString(R.string.perm_grant)
            badge.setBackgroundResource(R.drawable.bg_status_warn)
            badge.setTextColor(ContextCompat.getColor(this, R.color.status_warn_fg))
        }
    }

    private fun requestAddQuickPanelTile() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val sbm = getSystemService(StatusBarManager::class.java)
            sbm.requestAddTileService(
                ComponentName(this, PrivacyTileService::class.java),
                getString(R.string.tile_label),
                Icon.createWithResource(this, R.drawable.ic_privacy_tile),
                ContextCompat.getMainExecutor(this)
            ) { result ->
                val msg = when (result) {
                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED -> R.string.add_tile_added
                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED -> R.string.add_tile_exists
                    else -> R.string.add_tile_manual
                }
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            }
        } else {
            Toast.makeText(this, R.string.add_tile_manual, Toast.LENGTH_LONG).show()
        }
    }

    private fun vibrateAlert() {
        runCatching {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (getSystemService(VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(VIBRATOR_SERVICE) as Vibrator
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(
                    VibrationEffect.createWaveform(
                        longArrayOf(0L, 95L, 75L, 140L),
                        intArrayOf(0, 220, 0, 255),
                        -1
                    )
                )
            }
        }
    }

    private fun dp(value: Float): Float = value * resources.displayMetrics.density
}
