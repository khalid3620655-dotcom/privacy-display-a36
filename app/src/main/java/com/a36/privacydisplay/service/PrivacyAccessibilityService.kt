package com.a36.privacydisplay.service

import android.accessibilityservice.AccessibilityService
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import com.a36.privacydisplay.data.PrivacyPreferences

/**
 * Listens only to foreground package switches and password-field focus flags.
 * Window content retrieval is disabled in accessibility_service_config.xml.
 */
class PrivacyAccessibilityService : AccessibilityService() {

    private lateinit var prefs: PrivacyPreferences
    private var lastAppPackage: String? = null
    private var lastAutoActive: Boolean = false
    private var passwordFocused: Boolean = false

    private val ignoredPackages = setOf(
        "android",
        "com.android.systemui",
        "com.samsung.android.honeyboard",
        "com.google.android.inputmethod.latin",
        "com.samsung.android.app.spage"
    )

    override fun onServiceConnected() {
        super.onServiceConnected()
        prefs = PrivacyPreferences(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || !Settings.canDrawOverlays(this)) return
        val pkg = event.packageName?.toString() ?: return

        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                if (pkg == packageName || pkg in ignoredPackages) {
                    // Don't flicker when keyboard or notification shade opens
                    if (pkg == packageName && lastAutoActive) {
                        lastAutoActive = false
                        passwordFocused = false
                        PrivacyOverlayService.setAutoActive(this, false)
                    }
                    return
                }
                if (pkg != lastAppPackage) {
                    lastAppPackage = pkg
                    passwordFocused = false
                    evaluateAutoState()
                }
            }

            AccessibilityEvent.TYPE_VIEW_FOCUSED -> {
                if (pkg == packageName) return
                val isPwd = event.isPassword
                if (isPwd != passwordFocused) {
                    passwordFocused = isPwd
                    evaluateAutoState()
                }
            }
        }
    }

    private fun evaluateAutoState() {
        val currentPkg = lastAppPackage
        val matchApp = prefs.autoAppEnabled &&
            currentPkg != null &&
            currentPkg in prefs.protectedApps
        val matchPwd = prefs.autoPasswordEnabled && passwordFocused
        val shouldAutoActivate = matchApp || matchPwd

        if (shouldAutoActivate != lastAutoActive) {
            lastAutoActive = shouldAutoActivate
            PrivacyOverlayService.setAutoActive(this, shouldAutoActivate)
        }
    }

    override fun onInterrupt() {
        if (lastAutoActive) {
            lastAutoActive = false
            PrivacyOverlayService.setAutoActive(this, false)
        }
    }

    override fun onDestroy() {
        if (lastAutoActive) {
            lastAutoActive = false
            PrivacyOverlayService.setAutoActive(this, false)
        }
        super.onDestroy()
    }
}
