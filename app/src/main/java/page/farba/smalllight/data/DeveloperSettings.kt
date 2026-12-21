package page.farba.smalllight.data

import android.content.Context

/** Developer-mode switches, persisted locally and off by default (ADR 0016). */
object DeveloperSettings {
    private const val PREFS = "smalllight_developer"
    private const val KEY_DEVELOPER_MODE = "developer_mode"
    private const val KEY_AUTO_SAVE_REPORTS = "auto_save_reports"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun isDeveloperMode(context: Context): Boolean =
        prefs(context).getBoolean(KEY_DEVELOPER_MODE, false)

    fun setDeveloperMode(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_DEVELOPER_MODE, enabled).apply()
    }

    fun isAutoSaveReports(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AUTO_SAVE_REPORTS, false)

    fun setAutoSaveReports(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO_SAVE_REPORTS, enabled).apply()
    }
}
