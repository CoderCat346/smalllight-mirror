package page.farba.smalllight.core

/**
 * Pure pause/resume rules for a compression run (ADR 0011).
 *
 * The phone should never be pushed while it is already hot or about to shut
 * down: the service pauses between files when the thermal status reaches
 * SEVERE or the battery drops under 15 % on battery power, and only resumes
 * on its own once the phone is back to LIGHT or below and has power again.
 *
 * Status values mirror `PowerManager.THERMAL_STATUS_*` so this stays a plain
 * JVM class with no Android dependency.
 */
object RunGuards {

    const val THERMAL_NONE = 0
    const val THERMAL_LIGHT = 1
    const val THERMAL_MODERATE = 2
    const val THERMAL_SEVERE = 3
    const val THERMAL_CRITICAL = 4

    /** Resume only when the phone has cooled back to LIGHT (or NONE). */
    const val THERMAL_RESUME_MAX = THERMAL_LIGHT

    const val BATTERY_PAUSE_PERCENT = 15

    enum class PauseReason {
        User,
        Thermal,
        LowBattery,
    }

    /**
     * Why the run cannot continue right now, or null to keep going. A thermal
     * pause takes precedence over a battery pause so the message explains the
     * more urgent condition.
     */
    fun pauseReason(
        thermalStatus: Int,
        batteryPercent: Int,
        charging: Boolean,
        userPaused: Boolean = false,
    ): PauseReason? = when {
        thermalStatus >= THERMAL_SEVERE -> PauseReason.Thermal
        !charging && batteryPercent in 0 until BATTERY_PAUSE_PERCENT -> PauseReason.LowBattery
        userPaused -> PauseReason.User
        else -> null
    }

    /** True once automatic pauses (thermal, low battery) have cleared. */
    fun canAutoResume(thermalStatus: Int, batteryPercent: Int, charging: Boolean): Boolean =
        thermalStatus <= THERMAL_RESUME_MAX &&
            (charging || batteryPercent < 0 || batteryPercent >= BATTERY_PAUSE_PERCENT)
}
