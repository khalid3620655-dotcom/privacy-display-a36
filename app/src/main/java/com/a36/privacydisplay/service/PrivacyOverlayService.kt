package com.a36.privacydisplay.service

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.service.quicksettings.TileService
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.lifecycle.LifecycleService
import com.a36.privacydisplay.R
import com.a36.privacydisplay.data.IntruderAction
import com.a36.privacydisplay.data.PrivacyConfig
import com.a36.privacydisplay.data.PrivacyMode
import com.a36.privacydisplay.data.PrivacyPreferences
import com.a36.privacydisplay.ui.MainActivity
import com.a36.privacydisplay.ui.PrivacyFilterView
import com.a36.privacydisplay.util.PermissionHelper
import kotlin.math.abs

class PrivacyOverlayService : LifecycleService() {

    private lateinit var prefs: PrivacyPreferences
    private lateinit var windowManager: WindowManager
    private lateinit var keyguardManager: KeyguardManager
    private var antiPeekDetector: AntiPeekDetector? = null

    private var overlayView: PrivacyFilterView? = null
    private var curtainHandleView: View? = null
    private var curtainHandleParams: WindowManager.LayoutParams? = null
    private var notificationMaskView: View? = null
    private var intruderAlertPill: View? = null

    private val handler = Handler(Looper.getMainLooper())
    private var temporarilyPaused = false
    private var manualEnabled = false
    private var autoEnabled = false
    private var intruderDarkenActive = false
    private var isScreenLocked = false
    private var lastIntruderVibrateMs = 0L

    private val resumeRunnable = Runnable {
        temporarilyPaused = false
        syncOverlayVisibility()
    }

    private val hideNotifMaskRunnable = Runnable {
        removeNotificationMask()
    }

    private val clearIntruderRunnable = Runnable {
        intruderDarkenActive = false
        removeIntruderAlertPill()
        syncOverlayVisibility()
        updateNotification()
        notifyGuardListeners(lastDetectedFaces, false)
    }

    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == PrivacyPreferences.KEY_ENABLED) return@OnSharedPreferenceChangeListener
        handler.post {
            val cfg = prefs.loadConfig()
            overlayView?.updateConfig(effectiveOverlayConfig(cfg))
            updateCurtainHandleState(cfg)
            syncCameraGuardState(cfg)
            updateNotification()
            syncOverlayVisibility()
        }
    }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    isScreenLocked = true
                    handler.removeCallbacks(clearIntruderRunnable)
                    intruderDarkenActive = false
                    removeNotificationMask()
                    removeIntruderAlertPill()
                    syncCameraGuardState(prefs.loadConfig())
                    syncOverlayVisibility()
                }
                Intent.ACTION_SCREEN_ON -> {
                    isScreenLocked = keyguardManager.isKeyguardLocked
                    syncCameraGuardState(prefs.loadConfig())
                    syncOverlayVisibility()
                }
                Intent.ACTION_USER_PRESENT -> {
                    isScreenLocked = false
                    syncCameraGuardState(prefs.loadConfig())
                    syncOverlayVisibility()
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        prefs = PrivacyPreferences(this)
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        keyguardManager = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        isScreenLocked = keyguardManager.isKeyguardLocked

        createNotificationChannel()
        prefs.registerListener(prefListener)

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        registerReceiver(screenReceiver, filter)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        val wantCameraNow = shouldRunCameraGuard(prefs.loadConfig())
        startForegroundSafely(includeCamera = wantCameraNow)

        if (!Settings.canDrawOverlays(this)) {
            prefs.isEnabled = false
            isRunning = false
            requestTileUpdate()
            stopSelf()
            return START_NOT_STICKY
        }

        when (intent?.action) {
            ACTION_START, ACTION_MANUAL_ON -> {
                manualEnabled = true
                temporarilyPaused = false
                prefs.isEnabled = true
            }
            ACTION_STOP, ACTION_MANUAL_OFF -> {
                manualEnabled = false
                autoEnabled = false
                intruderDarkenActive = false
                temporarilyPaused = false
                prefs.isEnabled = false
                stopCameraGuard()
                removeAllOverlays()
                isRunning = false
                notifyGuardListeners(0, false)
                requestTileUpdate()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_TOGGLE -> {
                if (manualEnabled || autoEnabled) {
                    manualEnabled = false
                    autoEnabled = false
                    intruderDarkenActive = false
                    temporarilyPaused = false
                    prefs.isEnabled = false
                    stopCameraGuard()
                    removeAllOverlays()
                    isRunning = false
                    notifyGuardListeners(0, false)
                    requestTileUpdate()
                    stopSelf()
                    return START_NOT_STICKY
                } else {
                    manualEnabled = true
                    prefs.isEnabled = true
                }
            }
            ACTION_CYCLE_MODE -> {
                val next = when (prefs.mode) {
                    PrivacyMode.FILTER -> PrivacyMode.CURTAIN
                    PrivacyMode.CURTAIN -> PrivacyMode.MAXIMUM
                    PrivacyMode.MAXIMUM -> PrivacyMode.FILTER
                }
                prefs.mode = next
                if (!manualEnabled && !autoEnabled) {
                    manualEnabled = true
                    prefs.isEnabled = true
                }
                vibrateLight()
            }
            ACTION_SET_AUTO_ACTIVE -> {
                val shouldBeActive = intent.getBooleanExtra(EXTRA_AUTO_ACTIVE, false)
                autoEnabled = shouldBeActive
                if (!shouldBeActive && !manualEnabled && notificationMaskView == null && !intruderDarkenActive) {
                    prefs.isEnabled = false
                    stopCameraGuard()
                    removeAllOverlays()
                    isRunning = false
                    requestTileUpdate()
                    stopSelf()
                    return START_NOT_STICKY
                }
            }
            ACTION_SHOW_NOTIFICATION_MASK -> {
                if (prefs.notificationShieldEnabled && !isScreenLocked) {
                    showNotificationMask(prefs.notificationMaskSeconds)
                }
            }
            ACTION_REFRESH -> {
                if (!manualEnabled && !autoEnabled && prefs.isEnabled) {
                    manualEnabled = true
                }
            }
            else -> {
                manualEnabled = prefs.isEnabled
            }
        }

        isRunning = true
        val cfg = prefs.loadConfig()
        syncCameraGuardState(cfg)
        syncOverlayVisibility()
        updateNotification()
        requestTileUpdate()
        return START_STICKY
    }

    private fun shouldRunCameraGuard(cfg: PrivacyConfig): Boolean {
        val serviceActive = manualEnabled || autoEnabled || prefs.isEnabled
        return serviceActive &&
            cfg.cameraGuardEnabled &&
            PermissionHelper.hasCameraPermission(this) &&
            !isScreenLocked
    }

    private fun startForegroundSafely(includeCamera: Boolean) {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val fgsType = if (includeCamera && PermissionHelper.hasCameraPermission(this)) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE or
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
            } else {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            }
            runCatching {
                startForeground(NOTIFICATION_ID, notification, fgsType)
            }.onFailure {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                )
            }
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun syncCameraGuardState(cfg: PrivacyConfig) {
        if (shouldRunCameraGuard(cfg)) {
            startForegroundSafely(includeCamera = true)
            if (antiPeekDetector == null) {
                antiPeekDetector = AntiPeekDetector(
                    context = this,
                    sensitivityProvider = { prefs.intruderSensitivity },
                    onResult = { result -> handleFaceGuardResult(result) },
                    onError = { isCameraGuardActive = false }
                )
            }
            if (antiPeekDetector?.isRunning() != true) {
                antiPeekDetector?.start(this)
                isCameraGuardActive = true
            }
        } else {
            stopCameraGuard()
        }
    }

    private fun stopCameraGuard() {
        antiPeekDetector?.stop()
        antiPeekDetector = null
        isCameraGuardActive = false
        lastDetectedFaces = 0
        notifyGuardListeners(0, false)
    }

    private fun handleFaceGuardResult(result: FaceGuardResult) {
        lastDetectedFaces = result.totalFaces
        val cfg = prefs.loadConfig()

        if (result.intruderDetected && !isScreenLocked) {
            handler.removeCallbacks(clearIntruderRunnable)
            val wasActive = intruderDarkenActive

            val shouldDarken = cfg.intruderAction == IntruderAction.DARKEN ||
                cfg.intruderAction == IntruderAction.BOTH
            val shouldVibrate = cfg.intruderAction == IntruderAction.VIBRATE ||
                cfg.intruderAction == IntruderAction.BOTH

            if (shouldDarken) {
                intruderDarkenActive = true
                syncOverlayVisibility()
            }

            if (shouldVibrate) {
                val now = System.currentTimeMillis()
                if (!wasActive || now - lastIntruderVibrateMs > 4_000L) {
                    lastIntruderVibrateMs = now
                    vibrateIntruderAlert()
                }
            }

            if (cfg.showGuardAlertPill) {
                showIntruderAlertPill(result.totalFaces)
            }

            if (!wasActive) {
                updateNotification()
            }

            notifyGuardListeners(result.totalFaces, true)
            handler.postDelayed(clearIntruderRunnable, cfg.intruderHoldSeconds * 1000L)
        } else {
            notifyGuardListeners(result.totalFaces, intruderDarkenActive)
        }
    }

    private fun effectiveOverlayConfig(cfg: PrivacyConfig): PrivacyConfig {
        return if (intruderDarkenActive) {
            // Escalate immediately to Maximum Privacy dark shield when a second face peeks
            cfg.copy(
                mode = PrivacyMode.MAXIMUM,
                opacityPercent = PrivacyPreferences.MAX_SAFE_OPACITY,
                patternDensity = 5
            )
        } else {
            cfg
        }
    }

    private fun syncOverlayVisibility() {
        val cfg = prefs.loadConfig()
        val shouldShowMainOverlay = (manualEnabled || autoEnabled || intruderDarkenActive) && !temporarilyPaused
        val hiddenForLock = cfg.pauseOnLockScreen && isScreenLocked

        if (shouldShowMainOverlay && !hiddenForLock) {
            ensureOverlayView(effectiveOverlayConfig(cfg))
            updateCurtainHandleState(cfg)
        } else {
            removeOverlayView()
            removeCurtainHandle()
        }
    }

    private fun ensureOverlayView(cfg: PrivacyConfig) {
        if (overlayView != null) {
            overlayView?.updateConfig(cfg)
            return
        }

        val view = PrivacyFilterView(this).apply {
            setPreviewMode(false)
            updateConfig(cfg)
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            // Android 12+ untrusted touch safety ceiling (keeps dialogs & apps clickable)
            alpha = 0.78f
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        runCatching {
            windowManager.addView(view, params)
            overlayView = view
        }
    }

    private fun removeOverlayView() {
        overlayView?.let {
            runCatching { windowManager.removeView(it) }
            overlayView = null
        }
    }

    private fun updateCurtainHandleState(cfg: PrivacyConfig) {
        val needHandle = !intruderDarkenActive &&
            cfg.mode == PrivacyMode.CURTAIN &&
            (manualEnabled || autoEnabled) &&
            !temporarilyPaused &&
            !(cfg.pauseOnLockScreen && isScreenLocked)

        if (!needHandle) {
            removeCurtainHandle()
            return
        }

        val dm = resources.displayMetrics
        val screenHeight = dm.heightPixels
        val targetY = (screenHeight * cfg.curtainCenterRatio - dp(28f)).toInt()
            .coerceIn(dp(48f).toInt(), (screenHeight - dp(104f)).toInt())

        if (curtainHandleView != null) {
            curtainHandleParams?.let { lp ->
                lp.y = targetY
                runCatching { windowManager.updateViewLayout(curtainHandleView, lp) }
            }
            return
        }

        val handle = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(18f)
                setColor(Color.argb(215, 28, 34, 46))
                setStroke(dp(1.2f).toInt(), Color.argb(180, 92, 162, 255))
            }
            setPadding(dp(4f).toInt(), dp(12f).toInt(), dp(4f).toInt(), dp(12f).toInt())
            contentDescription = getString(R.string.curtain_handle_desc)
            elevation = dp(6f)
        }

        val grip = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(3f)
                setColor(Color.argb(220, 147, 197, 253))
            }
            layoutParams = LinearLayout.LayoutParams(dp(4f).toInt(), dp(28f).toInt())
        }
        handle.addView(grip)

        val params = WindowManager.LayoutParams(
            dp(22f).toInt(),
            dp(56f).toInt(),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = dp(4f).toInt()
            y = targetY
        }

        var initialY = 0
        var initialTouchY = 0f
        var moved = false
        var lastTapTime = 0L

        handle.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialY = params.y
                    initialTouchY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val delta = event.rawY - initialTouchY
                    if (abs(delta) > dp(4f)) moved = true
                    val maxH = resources.displayMetrics.heightPixels
                    val newY = (initialY + delta).toInt()
                        .coerceIn(dp(48f).toInt(), (maxH - dp(104f)).toInt())
                    params.y = newY
                    runCatching { windowManager.updateViewLayout(handle, params) }
                    val ratio = ((newY + dp(28f)) / maxH.toFloat()).coerceIn(0.12f, 0.88f)
                    overlayView?.updateCurtainCenter(ratio)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    val maxH = resources.displayMetrics.heightPixels
                    if (moved) {
                        val ratio = ((params.y + dp(28f)) / maxH.toFloat()).coerceIn(0.12f, 0.88f)
                        prefs.curtainCenterRatio = ratio
                        overlayView?.clearCurtainCenterOverride()
                    } else {
                        val now = System.currentTimeMillis()
                        if (now - lastTapTime < 350L) {
                            temporarilyPaused = true
                            vibrateLight()
                            syncOverlayVisibility()
                            handler.removeCallbacks(resumeRunnable)
                            handler.postDelayed(resumeRunnable, 5_000L)
                        }
                        lastTapTime = now
                    }
                    true
                }
                else -> false
            }
        }

        runCatching {
            windowManager.addView(handle, params)
            curtainHandleView = handle
            curtainHandleParams = params
        }
    }

    private fun removeCurtainHandle() {
        curtainHandleView?.let {
            runCatching { windowManager.removeView(it) }
            curtainHandleView = null
            curtainHandleParams = null
        }
    }

    private fun showIntruderAlertPill(faceCount: Int) {
        if (intruderAlertPill != null) {
            (intruderAlertPill as? LinearLayout)?.findViewWithTag<TextView>("label")?.text =
                getString(R.string.intruder_pill_text, faceCount)
            return
        }

        val pill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(24f)
                setColor(Color.argb(238, 127, 29, 29))
                setStroke(dp(1.2f).toInt(), Color.argb(220, 248, 113, 113))
            }
            setPadding(dp(16f).toInt(), dp(9f).toInt(), dp(16f).toInt(), dp(9f).toInt())
            elevation = dp(12f)
        }

        val label = TextView(this).apply {
            tag = "label"
            text = getString(R.string.intruder_pill_text, faceCount)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
        }
        pill.addView(label)

        pill.setOnClickListener {
            handler.removeCallbacks(clearIntruderRunnable)
            intruderDarkenActive = false
            removeIntruderAlertPill()
            syncOverlayVisibility()
            updateNotification()
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(42f).toInt()
        }

        runCatching {
            windowManager.addView(pill, params)
            intruderAlertPill = pill
        }
    }

    private fun removeIntruderAlertPill() {
        intruderAlertPill?.let {
            runCatching { windowManager.removeView(it) }
            intruderAlertPill = null
        }
    }

    private fun showNotificationMask(seconds: Int) {
        handler.removeCallbacks(hideNotifMaskRunnable)
        if (notificationMaskView != null) {
            handler.postDelayed(hideNotifMaskRunnable, seconds * 1000L)
            return
        }

        val banner = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(24f)
                setColor(Color.argb(245, 8, 10, 14))
                setStroke(dp(1f).toInt(), Color.argb(120, 92, 162, 255))
            }
            setPadding(dp(16f).toInt(), dp(12f).toInt(), dp(16f).toInt(), dp(12f).toInt())
            elevation = dp(10f)
        }

        val label = TextView(this).apply {
            text = getString(R.string.notification_mask_text)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            gravity = Gravity.CENTER
        }
        banner.addView(label)
        banner.setOnClickListener { removeNotificationMask() }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            dp(96f).toInt(),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(28f).toInt()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        runCatching {
            windowManager.addView(banner, params)
            notificationMaskView = banner
            handler.postDelayed(hideNotifMaskRunnable, seconds * 1000L)
        }
    }

    private fun removeNotificationMask() {
        handler.removeCallbacks(hideNotifMaskRunnable)
        notificationMaskView?.let {
            runCatching { windowManager.removeView(it) }
            notificationMaskView = null
        }
        if (!manualEnabled && !autoEnabled && !intruderDarkenActive && isRunning) {
            stopCameraGuard()
            isRunning = false
            requestTileUpdate()
            stopSelf()
        }
    }

    private fun removeAllOverlays() {
        handler.removeCallbacks(resumeRunnable)
        handler.removeCallbacks(hideNotifMaskRunnable)
        handler.removeCallbacks(clearIntruderRunnable)
        removeOverlayView()
        removeCurtainHandle()
        removeIntruderAlertPill()
        notificationMaskView?.let {
            runCatching { windowManager.removeView(it) }
            notificationMaskView = null
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notification_channel_desc)
                setShowBadge(false)
            }
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val cycleIntent = PendingIntent.getService(
            this, 1,
            Intent(this, PrivacyOverlayService::class.java).setAction(ACTION_CYCLE_MODE),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val stopIntent = PendingIntent.getService(
            this, 2,
            Intent(this, PrivacyOverlayService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val modeTitle = when (prefs.mode) {
            PrivacyMode.FILTER -> getString(R.string.mode_filter)
            PrivacyMode.CURTAIN -> getString(R.string.mode_curtain)
            PrivacyMode.MAXIMUM -> getString(R.string.mode_maximum)
        }

        val statusText = when {
            intruderDarkenActive -> getString(R.string.notif_status_intruder)
            temporarilyPaused -> getString(R.string.notif_status_paused)
            isCameraGuardActive -> getString(R.string.notif_status_active_guard, modeTitle)
            autoEnabled && !manualEnabled -> getString(R.string.notif_status_auto, modeTitle)
            else -> getString(R.string.notif_status_active, modeTitle)
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_privacy_tile)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(statusText)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openAppIntent)
            .addAction(0, getString(R.string.action_switch_mode), cycleIntent)
            .addAction(0, getString(R.string.action_turn_off), stopIntent)
            .build()
    }

    private fun updateNotification() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIFICATION_ID, buildNotification())
    }

    private fun requestTileUpdate() {
        runCatching {
            TileService.requestListeningState(
                this,
                ComponentName(this, PrivacyTileService::class.java)
            )
        }
    }

    private fun getVibrator(): Vibrator? = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        }
    }.getOrNull()

    private fun vibrateLight() {
        val vibrator = getVibrator() ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            vibrator.vibrate(VibrationEffect.createOneShot(25L, VibrationEffect.DEFAULT_AMPLITUDE))
        }
    }

    private fun vibrateIntruderAlert() {
        val vibrator = getVibrator() ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            // Distinct double-pulse alert so you feel someone looking immediately
            val timings = longArrayOf(0L, 95L, 75L, 140L)
            val amplitudes = intArrayOf(0, 220, 0, 255)
            vibrator.vibrate(VibrationEffect.createWaveform(timings, amplitudes, -1))
        }
    }

    private fun dp(value: Float): Float = value * resources.displayMetrics.density

    override fun onDestroy() {
        prefs.unregisterListener(prefListener)
        runCatching { unregisterReceiver(screenReceiver) }
        stopCameraGuard()
        removeAllOverlays()
        isRunning = false
        requestTileUpdate()
        super.onDestroy()
    }

    companion object {
        const val CHANNEL_ID = "privacy_display_service_channel"
        const val NOTIFICATION_ID = 3601

        const val ACTION_START = "com.a36.privacydisplay.START"
        const val ACTION_STOP = "com.a36.privacydisplay.STOP"
        const val ACTION_MANUAL_ON = "com.a36.privacydisplay.MANUAL_ON"
        const val ACTION_MANUAL_OFF = "com.a36.privacydisplay.MANUAL_OFF"
        const val ACTION_TOGGLE = "com.a36.privacydisplay.TOGGLE"
        const val ACTION_CYCLE_MODE = "com.a36.privacydisplay.CYCLE_MODE"
        const val ACTION_REFRESH = "com.a36.privacydisplay.REFRESH"
        const val ACTION_SET_AUTO_ACTIVE = "com.a36.privacydisplay.SET_AUTO_ACTIVE"
        const val ACTION_SHOW_NOTIFICATION_MASK = "com.a36.privacydisplay.SHOW_NOTIF_MASK"
        const val EXTRA_AUTO_ACTIVE = "extra_auto_active"

        @Volatile
        var isRunning: Boolean = false
            private set

        @Volatile
        var isCameraGuardActive: Boolean = false
            private set

        @Volatile
        var lastDetectedFaces: Int = 0
            private set

        private var guardListener: ((faceCount: Int, intruderActive: Boolean) -> Unit)? = null

        fun setGuardListener(listener: ((faceCount: Int, intruderActive: Boolean) -> Unit)?) {
            guardListener = listener
        }

        private fun notifyGuardListeners(faceCount: Int, intruderActive: Boolean) {
            guardListener?.invoke(faceCount, intruderActive)
        }

        fun startAction(context: Context, action: String) {
            val intent = Intent(context, PrivacyOverlayService::class.java).apply {
                this.action = action
            }
            if (action == ACTION_STOP || action == ACTION_MANUAL_OFF) {
                if (isRunning) {
                    context.startService(intent)
                }
                return
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun setAutoActive(context: Context, active: Boolean) {
            if (!active && !isRunning) return
            val intent = Intent(context, PrivacyOverlayService::class.java).apply {
                action = ACTION_SET_AUTO_ACTIVE
                putExtra(EXTRA_AUTO_ACTIVE, active)
            }
            if (active) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } else {
                context.startService(intent)
            }
        }

        fun triggerNotificationMask(context: Context) {
            val intent = Intent(context, PrivacyOverlayService::class.java).apply {
                action = ACTION_SHOW_NOTIFICATION_MASK
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }
    }
}
