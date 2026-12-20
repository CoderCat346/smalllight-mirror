package page.farba.smalllight.data

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.core.content.ContextCompat

/**
 * The single place that knows how storage permission works on each Android
 * version (ADR 0004). Everything else asks this object.
 */
object StorageAccess {

    enum class State {
        Granted,
        /** Android 11+: All-files access is granted on a Settings screen, not a dialog. */
        NeedsAllFiles,
        /** Android 8–10: READ/WRITE_EXTERNAL_STORAGE runtime permissions. */
        NeedsLegacyPermissions,
    }

    fun state(context: Context): State {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            if (Environment.isExternalStorageManager()) State.Granted else State.NeedsAllFiles
        } else {
            val read = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_EXTERNAL_STORAGE,
            ) == PackageManager.PERMISSION_GRANTED
            val write = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.WRITE_EXTERNAL_STORAGE,
            ) == PackageManager.PERMISSION_GRANTED
            if (read && write) State.Granted else State.NeedsLegacyPermissions
        }
    }

    fun isGranted(context: Context): Boolean = state(context) == State.Granted

    fun allFilesSettingsIntent(context: Context): Intent =
        Intent(
            Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
            Uri.parse("package:${context.packageName}"),
        )

    @Suppress("DEPRECATION")
    val legacyPermissions: Array<String> = arrayOf(
        Manifest.permission.READ_EXTERNAL_STORAGE,
        Manifest.permission.WRITE_EXTERNAL_STORAGE,
    )
}
