package com.a36.privacydisplay.data

enum class PrivacyMode(val id: String) {
    FILTER("filter"),
    CURTAIN("curtain"),
    MAXIMUM("maximum");

    companion object {
        fun fromId(id: String?): PrivacyMode =
            entries.firstOrNull { it.id == id } ?: FILTER
    }
}

enum class PatternType(val id: String) {
    NONE("none"),
    VERTICAL_LOUVERS("vertical"),
    HORIZONTAL_LINES("horizontal"),
    MICRO_GRID("grid");

    companion object {
        fun fromId(id: String?): PatternType =
            entries.firstOrNull { it.id == id } ?: VERTICAL_LOUVERS
    }
}

enum class TintTone(val id: String, val rgb: Int) {
    PURE_BLACK("black", 0x000000),
    SLATE_DARK("slate", 0x0C1018),
    WARM_NIGHT("warm", 0x1A0F06);

    companion object {
        fun fromId(id: String?): TintTone =
            entries.firstOrNull { it.id == id } ?: PURE_BLACK
    }
}

enum class IntruderAction(val id: String) {
    DARKEN("darken"),
    VIBRATE("vibrate"),
    BOTH("both");

    companion object {
        fun fromId(id: String?): IntruderAction =
            entries.firstOrNull { it.id == id } ?: BOTH
    }
}

enum class IntruderSensitivity(val id: String) {
    NORMAL("normal"), // 2+ faces looking toward screen
    HIGH("high");     // any 2+ faces detected in front camera view

    companion object {
        fun fromId(id: String?): IntruderSensitivity =
            entries.firstOrNull { it.id == id } ?: NORMAL
    }
}

data class PrivacyConfig(
    val enabled: Boolean,
    val mode: PrivacyMode,
    val pattern: PatternType,
    val tone: TintTone,
    val opacityPercent: Int,       // 15..78 (safe for Android 12+ touch pass-through)
    val patternDensity: Int,       // 1..5 (1=wide, 5=very dense)
    val curtainHeightPercent: Int, // 14..50 (% of screen height kept clear)
    val curtainDimPercent: Int,    // 55..96 (darkness of top/bottom curtain bands)
    val curtainCenterRatio: Float, // 0.12..0.88
    val autoAppEnabled: Boolean,
    val autoPasswordEnabled: Boolean,
    val notificationShieldEnabled: Boolean,
    val notificationMaskSeconds: Int,
    val pauseOnLockScreen: Boolean,
    val protectedApps: Set<String>,
    // Mandatory ML Kit front-camera anti-peek settings
    val cameraGuardEnabled: Boolean,
    val intruderAction: IntruderAction,
    val intruderSensitivity: IntruderSensitivity,
    val intruderHoldSeconds: Int,
    val showGuardAlertPill: Boolean
)
