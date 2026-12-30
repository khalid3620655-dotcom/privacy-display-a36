package com.a36.privacydisplay.data

import android.content.Context
import android.content.SharedPreferences

class PrivacyPreferences(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun loadConfig(): PrivacyConfig = PrivacyConfig(
        enabled = prefs.getBoolean(KEY_ENABLED, false),
        mode = PrivacyMode.fromId(prefs.getString(KEY_MODE, PrivacyMode.FILTER.id)),
        pattern = PatternType.fromId(prefs.getString(KEY_PATTERN, PatternType.VERTICAL_LOUVERS.id)),
        tone = TintTone.fromId(prefs.getString(KEY_TONE, TintTone.PURE_BLACK.id)),
        opacityPercent = prefs.getInt(KEY_OPACITY, 52).coerceIn(MIN_OPACITY, MAX_SAFE_OPACITY),
        patternDensity = prefs.getInt(KEY_DENSITY, 3).coerceIn(1, 5),
        curtainHeightPercent = prefs.getInt(KEY_CURTAIN_HEIGHT, 24).coerceIn(14, 50),
        curtainDimPercent = prefs.getInt(KEY_CURTAIN_DIM, 88).coerceIn(55, 96),
        curtainCenterRatio = prefs.getFloat(KEY_CURTAIN_CENTER, 0.50f).coerceIn(0.12f, 0.88f),
        autoAppEnabled = prefs.getBoolean(KEY_AUTO_APP, true),
        autoPasswordEnabled = prefs.getBoolean(KEY_AUTO_PASSWORD, true),
        notificationShieldEnabled = prefs.getBoolean(KEY_NOTIF_SHIELD, false),
        notificationMaskSeconds = prefs.getInt(KEY_NOTIF_SECONDS, 4).coerceIn(2, 10),
        pauseOnLockScreen = prefs.getBoolean(KEY_PAUSE_LOCKSCREEN, true),
        protectedApps = prefs.getStringSet(KEY_PROTECTED_APPS, emptySet())?.toSet() ?: emptySet(),
        cameraGuardEnabled = prefs.getBoolean(KEY_CAMERA_GUARD, true),
        intruderAction = IntruderAction.fromId(prefs.getString(KEY_INTRUDER_ACTION, IntruderAction.BOTH.id)),
        intruderSensitivity = IntruderSensitivity.fromId(
            prefs.getString(KEY_INTRUDER_SENSITIVITY, IntruderSensitivity.NORMAL.id)
        ),
        intruderHoldSeconds = prefs.getInt(KEY_INTRUDER_HOLD_SEC, 3).coerceIn(2, 10),
        showGuardAlertPill = prefs.getBoolean(KEY_SHOW_GUARD_PILL, true)
    )

    var isEnabled: Boolean
        get() = prefs.getBoolean(KEY_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_ENABLED, value).apply()

    var mode: PrivacyMode
        get() = PrivacyMode.fromId(prefs.getString(KEY_MODE, PrivacyMode.FILTER.id))
        set(value) = prefs.edit().putString(KEY_MODE, value.id).apply()

    var pattern: PatternType
        get() = PatternType.fromId(prefs.getString(KEY_PATTERN, PatternType.VERTICAL_LOUVERS.id))
        set(value) = prefs.edit().putString(KEY_PATTERN, value.id).apply()

    var tone: TintTone
        get() = TintTone.fromId(prefs.getString(KEY_TONE, TintTone.PURE_BLACK.id))
        set(value) = prefs.edit().putString(KEY_TONE, value.id).apply()

    var opacityPercent: Int
        get() = prefs.getInt(KEY_OPACITY, 52).coerceIn(MIN_OPACITY, MAX_SAFE_OPACITY)
        set(value) = prefs.edit().putInt(KEY_OPACITY, value.coerceIn(MIN_OPACITY, MAX_SAFE_OPACITY)).apply()

    var patternDensity: Int
        get() = prefs.getInt(KEY_DENSITY, 3).coerceIn(1, 5)
        set(value) = prefs.edit().putInt(KEY_DENSITY, value.coerceIn(1, 5)).apply()

    var curtainHeightPercent: Int
        get() = prefs.getInt(KEY_CURTAIN_HEIGHT, 24).coerceIn(14, 50)
        set(value) = prefs.edit().putInt(KEY_CURTAIN_HEIGHT, value.coerceIn(14, 50)).apply()

    var curtainDimPercent: Int
        get() = prefs.getInt(KEY_CURTAIN_DIM, 88).coerceIn(55, 96)
        set(value) = prefs.edit().putInt(KEY_CURTAIN_DIM, value.coerceIn(55, 96)).apply()

    var curtainCenterRatio: Float
        get() = prefs.getFloat(KEY_CURTAIN_CENTER, 0.50f).coerceIn(0.12f, 0.88f)
        set(value) = prefs.edit().putFloat(KEY_CURTAIN_CENTER, value.coerceIn(0.12f, 0.88f)).apply()

    var autoAppEnabled: Boolean
        get() = prefs.getBoolean(KEY_AUTO_APP, true)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_APP, value).apply()

    var autoPasswordEnabled: Boolean
        get() = prefs.getBoolean(KEY_AUTO_PASSWORD, true)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_PASSWORD, value).apply()

    var notificationShieldEnabled: Boolean
        get() = prefs.getBoolean(KEY_NOTIF_SHIELD, false)
        set(value) = prefs.edit().putBoolean(KEY_NOTIF_SHIELD, value).apply()

    var notificationMaskSeconds: Int
        get() = prefs.getInt(KEY_NOTIF_SECONDS, 4).coerceIn(2, 10)
        set(value) = prefs.edit().putInt(KEY_NOTIF_SECONDS, value.coerceIn(2, 10)).apply()

    var pauseOnLockScreen: Boolean
        get() = prefs.getBoolean(KEY_PAUSE_LOCKSCREEN, true)
        set(value) = prefs.edit().putBoolean(KEY_PAUSE_LOCKSCREEN, value).apply()

    var protectedApps: Set<String>
        get() = prefs.getStringSet(KEY_PROTECTED_APPS, emptySet())?.toSet() ?: emptySet()
        set(value) = prefs.edit().putStringSet(KEY_PROTECTED_APPS, HashSet(value)).apply()

    var cameraGuardEnabled: Boolean
        get() = prefs.getBoolean(KEY_CAMERA_GUARD, true)
        set(value) = prefs.edit().putBoolean(KEY_CAMERA_GUARD, value).apply()

    var intruderAction: IntruderAction
        get() = IntruderAction.fromId(prefs.getString(KEY_INTRUDER_ACTION, IntruderAction.BOTH.id))
        set(value) = prefs.edit().putString(KEY_INTRUDER_ACTION, value.id).apply()

    var intruderSensitivity: IntruderSensitivity
        get() = IntruderSensitivity.fromId(
            prefs.getString(KEY_INTRUDER_SENSITIVITY, IntruderSensitivity.NORMAL.id)
        )
        set(value) = prefs.edit().putString(KEY_INTRUDER_SENSITIVITY, value.id).apply()

    var intruderHoldSeconds: Int
        get() = prefs.getInt(KEY_INTRUDER_HOLD_SEC, 3).coerceIn(2, 10)
        set(value) = prefs.edit().putInt(KEY_INTRUDER_HOLD_SEC, value.coerceIn(2, 10)).apply()

    var showGuardAlertPill: Boolean
        get() = prefs.getBoolean(KEY_SHOW_GUARD_PILL, true)
        set(value) = prefs.edit().putBoolean(KEY_SHOW_GUARD_PILL, value).apply()

    fun registerListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        prefs.registerOnSharedPreferenceChangeListener(listener)
    }

    fun unregisterListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        prefs.unregisterOnSharedPreferenceChangeListener(listener)
    }

    companion object {
        const val PREFS_NAME = "a36_privacy_prefs"
        const val MIN_OPACITY = 15
        const val MAX_SAFE_OPACITY = 78

        const val KEY_ENABLED = "enabled"
        const val KEY_MODE = "mode"
        const val KEY_PATTERN = "pattern"
        const val KEY_TONE = "tone"
        const val KEY_OPACITY = "opacity"
        const val KEY_DENSITY = "density"
        const val KEY_CURTAIN_HEIGHT = "curtain_height"
        const val KEY_CURTAIN_DIM = "curtain_dim"
        const val KEY_CURTAIN_CENTER = "curtain_center"
        const val KEY_AUTO_APP = "auto_app"
        const val KEY_AUTO_PASSWORD = "auto_password"
        const val KEY_NOTIF_SHIELD = "notif_shield"
        const val KEY_NOTIF_SECONDS = "notif_seconds"
        const val KEY_PAUSE_LOCKSCREEN = "pause_lockscreen"
        const val KEY_PROTECTED_APPS = "protected_apps"
        const val KEY_CAMERA_GUARD = "camera_guard"
        const val KEY_INTRUDER_ACTION = "intruder_action"
        const val KEY_INTRUDER_SENSITIVITY = "intruder_sensitivity"
        const val KEY_INTRUDER_HOLD_SEC = "intruder_hold_sec"
        const val KEY_SHOW_GUARD_PILL = "show_guard_pill"
    }
}
