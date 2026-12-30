package com.a36.privacydisplay.service

import android.app.Notification
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.a36.privacydisplay.data.PrivacyPreferences

/**
 * Masks incoming notification pop-ups temporarily when the Notification Shield option is enabled.
 * Never reads or stores notification text.
 */
class PrivacyNotificationListenerService : NotificationListenerService() {

    private lateinit var prefs: PrivacyPreferences

    override fun onCreate() {
        super.onCreate()
        prefs = PrivacyPreferences(this)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        if (sbn.packageName == packageName) return
        if (sbn.isOngoing) return

        val category = sbn.notification?.category
        if (category == Notification.CATEGORY_SERVICE ||
            category == Notification.CATEGORY_PROGRESS
        ) {
            return
        }

        if (!Settings.canDrawOverlays(this)) return
        if (!prefs.notificationShieldEnabled) return

        PrivacyOverlayService.triggerNotificationMask(this)
    }
}
