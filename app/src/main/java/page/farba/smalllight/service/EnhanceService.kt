package page.farba.smalllight.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import page.farba.smalllight.MainActivity
import page.farba.smalllight.R
import page.farba.smalllight.core.BigLightOutputReport
import page.farba.smalllight.core.FileOutcomeReport
import page.farba.smalllight.core.RunGuards
import page.farba.smalllight.core.RunTotalsReport
import page.farba.smalllight.core.SizeFormat
import page.farba.smalllight.data.DiagnosticsRecorder
import page.farba.smalllight.data.DiagnosticsReporter
import page.farba.smalllight.data.StorageAccess
import page.farba.smalllight.engine.EnhanceEngine
import page.farba.smalllight.engine.EnhanceFileProcessor
import java.io.File
import java.io.IOException
import java.util.UUID

/**
 * Foreground `dataSync` service for a Big Light run (ADR 0013).
 *
 * Reads only the URIs the user picked, enhances one at a time and writes new
 * files under `Pictures/Small Light/`. Originals are never modified and there
 * is no journal to recover: a killed run leaves only a cache copy that is
 * ignored. Cancel stops between files; thermal and battery guards pause before
 * the next file.
 */
class EnhanceService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var runJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL -> {
                EnhanceRunManager.requestCancel()
                updateNotification()
                return START_NOT_STICKY
            }

            ACTION_START -> {
                val uris = intent.getStringArrayListExtra(EXTRA_URIS)
                val names = intent.getStringArrayListExtra(EXTRA_NAMES)
                if (uris == null || names == null || uris.isEmpty() || uris.size != names.size) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                if (runJob?.isActive == true) return START_NOT_STICKY
                val items = uris.indices.map { i -> EnhanceItem(uris[i], names[i]) }
                EnhanceRunManager.ensureRunning(items.size)
                startForeground(
                    NOTIFICATION_ID,
                    buildNotification(EnhanceRunManager.state.value),
                )
                runJob = scope.launch { execute(items) }
            }

            else -> stopSelf()
        }
        return START_NOT_STICKY
    }

    private suspend fun execute(items: List<EnhanceItem>) {
        val counters = Counters(items.size)
        val diagnosticsId = DiagnosticsRecorder.startRun(kind = RUN_KIND)
        counters.diagnosticsId = diagnosticsId
        DiagnosticsRecorder.addEvent(diagnosticsId, "run_started", "items=${items.size}")
        var errorMessage: String? = null
        try {
            try {
                errorMessage = runWork(items, counters)
            } catch (e: CancellationException) {
                DiagnosticsRecorder.addEvent(diagnosticsId, "run_cancelled", "coroutine cancelled")
                DiagnosticsRecorder.finishRun(
                    diagnosticsId,
                    counters.toReportTotals(),
                    cancelled = true,
                    errorMessage = null,
                )
                throw e
            } catch (e: SecurityException) {
                errorMessage = getString(R.string.error_storage_access)
                DiagnosticsRecorder.recordRunException(diagnosticsId, "big_light_run", e)
            } catch (e: Exception) {
                errorMessage = e.message ?: getString(R.string.error_unexpected)
                DiagnosticsRecorder.recordRunException(diagnosticsId, "big_light_run", e)
            }
            val wasCancelled = counters.cancelled || EnhanceRunManager.isCancelRequested
            DiagnosticsRecorder.addEvent(
                diagnosticsId,
                "run_finished",
                "cancelled=$wasCancelled enhanced=${counters.enhanced} " +
                    "failed=${counters.failed} outputBytes=${counters.outputBytes}",
            )
            DiagnosticsRecorder.finishRun(
                diagnosticsId,
                counters.toReportTotals(),
                cancelled = wasCancelled,
                errorMessage = errorMessage,
            )
            EnhanceRunManager.finish(
                total = counters.total,
                enhanced = counters.enhanced,
                failed = counters.failed,
                cancelled = wasCancelled,
                errorMessage = errorMessage,
            )
            DiagnosticsReporter.autoSaveIfEnabled(this)
            postCompletionNotification(counters, wasCancelled, errorMessage)
        } finally {
            stopForegroundCompat()
            stopSelf()
        }
    }

    private suspend fun runWork(items: List<EnhanceItem>, c: Counters): String? {
        if (!StorageAccess.isGranted(this)) {
            return getString(R.string.error_storage_access)
        }
        val processor = EnhanceFileProcessor(EnhanceEngine(applicationContext))
        for (item in items) {
            if (EnhanceRunManager.isCancelRequested) {
                c.cancelled = true
                break
            }
            val paused = waitWhilePaused(c)
            if (!paused) {
                c.cancelled = true
                break
            }
            c.currentName = item.displayName
            publish(c)

            val cache = try {
                copyToCache(item)
            } catch (e: IOException) {
                DiagnosticsRecorder.recordFile(
                    c.diagnosticsId,
                    FileOutcomeReport(
                        path = item.uri,
                        displayName = item.displayName,
                        kind = "big_light_source",
                        outcome = "failed",
                        sourceBytes = 0L,
                        errorCode = "decode_failed",
                        errorMessage = e.message ?: "Could not read picked file",
                    ),
                )
                null
            }
            if (cache == null) {
                c.failed++
                c.processed++
                publish(c)
                continue
            }

            val result = try {
                processor.process(cache, item.displayName) { EnhanceRunManager.isCancelRequested }
            } finally {
                cache.delete()
            }

            when (result) {
                is EnhanceFileProcessor.Result.Enhanced -> {
                    EnhanceRunManager.addOutput(
                        EnhancedOutput(
                            sourceName = item.displayName,
                            outputPath = result.output.absolutePath,
                            sourceBytes = result.sourceBytes,
                            outputBytes = result.outputBytes,
                        ),
                    )
                    DiagnosticsRecorder.recordBigLightOutput(
                        c.diagnosticsId,
                        BigLightOutputReport(
                            sourceName = item.displayName,
                            outputPath = result.output.absolutePath,
                            sourceBytes = result.sourceBytes,
                            outputBytes = result.outputBytes,
                        ),
                    )
                    DiagnosticsRecorder.recordFile(
                        c.diagnosticsId,
                        FileOutcomeReport(
                            path = result.output.absolutePath,
                            displayName = item.displayName,
                            kind = "big_light",
                            outcome = "enhanced",
                            sourceBytes = result.sourceBytes,
                            outputBytes = result.outputBytes,
                            verification = "jpeg_encoded",
                        ),
                    )
                    try {
                        MediaScannerConnection.scanFile(
                            this,
                            arrayOf(result.output.absolutePath),
                            arrayOf("image/jpeg"),
                            null,
                        )
                    } catch (_: Exception) {
                        // The file is saved; MediaStore can catch up on the next scan.
                    }
                    c.enhanced++
                    c.outputBytes += result.outputBytes
                }

                is EnhanceFileProcessor.Result.Failed -> {
                    DiagnosticsRecorder.recordFile(
                        c.diagnosticsId,
                        FileOutcomeReport(
                            path = item.uri,
                            displayName = item.displayName,
                            kind = "big_light_source",
                            outcome = "failed",
                            sourceBytes = 0L,
                            errorCode = result.code.wire,
                            errorMessage = result.message,
                        ),
                    )
                    c.failed++
                }

                EnhanceFileProcessor.Result.Cancelled -> {
                    c.cancelled = true
                    DiagnosticsRecorder.addEvent(c.diagnosticsId, "cancelled", "between tiles")
                    break
                }
            }
            c.processed++
            publish(c)
        }
        return null
    }

    /**
     * Returns false when cancelled, true when it may work. Thermal and battery
     * pauses clear on their own, exactly like a compression run (ADR 0011).
     */
    private suspend fun waitWhilePaused(c: Counters): Boolean {
        while (true) {
            if (EnhanceRunManager.isCancelRequested) {
                if (c.paused != null) {
                    c.paused = null
                    DiagnosticsRecorder.addEvent(c.diagnosticsId, "resumed", "cancel requested")
                    publish(c)
                }
                return false
            }
            val reason = currentPauseReason()
            if (reason == null) {
                if (c.paused != null) {
                    c.paused = null
                    DiagnosticsRecorder.addEvent(c.diagnosticsId, "resumed", null)
                    publish(c)
                }
                return true
            }
            if (c.paused != reason) {
                c.paused = reason
                DiagnosticsRecorder.addEvent(c.diagnosticsId, "paused", reason.name)
                publish(c)
            }
            delay(PAUSE_POLL_MS)
        }
    }

    private fun currentPauseReason(): RunGuards.PauseReason? {
        val thermal = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                (getSystemService(Context.POWER_SERVICE) as? PowerManager)?.currentThermalStatus
                    ?: RunGuards.THERMAL_NONE
            } catch (_: Exception) {
                RunGuards.THERMAL_NONE
            }
        } else {
            RunGuards.THERMAL_NONE
        }
        var batteryPercent = -1
        var charging = true
        try {
            val intent = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            if (intent != null) {
                val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
                if (level >= 0 && scale > 0) batteryPercent = (level * 100) / scale
                val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
                charging = plugged != 0 ||
                    status == BatteryManager.BATTERY_STATUS_CHARGING ||
                    status == BatteryManager.BATTERY_STATUS_FULL
            }
        } catch (_: Exception) {
            batteryPercent = -1
            charging = true
        }
        return RunGuards.pauseReason(
            thermalStatus = thermal,
            batteryPercent = batteryPercent,
            charging = charging,
            userPaused = false,
        )
    }

    private fun copyToCache(item: EnhanceItem): File {
        val dir = File(cacheDir, "enhance-input")
        if (!dir.exists() && !dir.mkdirs()) throw IOException("Could not create scratch storage")
        val file = File(dir, "in-${UUID.randomUUID()}")
        val uri = Uri.parse(item.uri)
        val stream = contentResolver.openInputStream(uri)
            ?: throw IOException("Could not open the picked file")
        try {
            stream.use { input ->
                file.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        total += read
                        if (total > MAX_INPUT_BYTES) {
                            throw IOException("Picked file is too large for Big Light")
                        }
                        output.write(buffer, 0, read)
                    }
                    output.fd.sync()
                }
            }
        } catch (e: Exception) {
            file.delete()
            throw if (e is IOException) e else IOException(e.message ?: "Could not read the picked file")
        }
        return file
    }

    private fun publish(c: Counters) {
        EnhanceRunManager.publish(
            EnhanceProgress(
                total = c.total,
                processed = c.processed,
                enhanced = c.enhanced,
                failed = c.failed,
                currentName = c.currentName,
                paused = c.paused,
            ),
        )
        updateNotification()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java) ?: return
            if (manager.getNotificationChannel(CHANNEL_ID) != null) return
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.enhance_notif_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = getString(R.string.enhance_notif_channel_desc)
                setShowBadge(false)
            }
            manager.createNotificationChannel(channel)
        }
    }

    private fun updateNotification() {
        val state = EnhanceRunManager.state.value
        if (state !is EnhanceState.Running) return
        try {
            NotificationManagerCompat.from(this).notify(
                NOTIFICATION_ID,
                buildNotification(state),
            )
        } catch (_: SecurityException) {
            // POST_NOTIFICATIONS refused: the service still runs.
        }
    }

    private fun buildNotification(state: EnhanceState): Notification {
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setContentIntent(contentIntent())
        when (state) {
            is EnhanceState.Running -> {
                val p = state.progress
                val title = when (p.paused) {
                    RunGuards.PauseReason.Thermal -> getString(R.string.notif_paused_thermal)
                    RunGuards.PauseReason.LowBattery -> getString(R.string.notif_paused_battery)
                    else -> getString(R.string.enhance_notif_running)
                }
                builder.setContentTitle(title)
                builder.setContentText(
                    getString(R.string.enhance_notif_progress, p.processed, p.total, p.enhanced),
                )
                if (p.total > 0) {
                    builder.setProgress(p.total, p.processed.coerceIn(0, p.total), false)
                } else {
                    builder.setProgress(0, 0, true)
                }
                builder.addAction(
                    R.drawable.ic_notification,
                    getString(R.string.action_cancel),
                    actionIntent(ACTION_CANCEL, REQUEST_CANCEL),
                )
            }

            else -> Unit
        }
        return builder.build()
    }

    private fun postCompletionNotification(
        c: Counters,
        cancelled: Boolean,
        errorMessage: String?,
    ) {
        val title = when {
            errorMessage != null -> getString(R.string.enhance_notif_stopped_title)
            cancelled -> getString(R.string.enhance_notif_stopped_title)
            else -> getString(R.string.enhance_notif_done_title, c.enhanced)
        }
        val text = when {
            errorMessage != null -> errorMessage
            cancelled -> getString(R.string.enhance_notif_stopped_text, c.enhanced)
            else -> getString(
                R.string.enhance_notif_done_text,
                SizeFormat.format(c.outputBytes),
                c.failed,
            )
        }
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setAutoCancel(true)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(contentIntent())
            .build()
        try {
            NotificationManagerCompat.from(this).notify(FINAL_NOTIFICATION_ID, notification)
        } catch (_: SecurityException) {
            // The in-app result screen still shows the outcome.
        }
    }

    private fun contentIntent(): PendingIntent {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            this,
            REQUEST_OPEN,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun actionIntent(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(this, EnhanceService::class.java).setAction(action)
        return PendingIntent.getService(
            this,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun stopForegroundCompat() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
    }

    override fun onDestroy() {
        val state = EnhanceRunManager.state.value
        if (state is EnhanceState.Running) {
            EnhanceRunManager.finish(
                total = state.progress.total,
                enhanced = state.progress.enhanced,
                failed = state.progress.failed,
                cancelled = true,
                errorMessage = getString(R.string.error_stopped),
            )
        }
        runJob?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    private class Counters(val total: Int) {
        var diagnosticsId: String = ""
        var processed = 0
        var enhanced = 0
        var failed = 0
        var outputBytes = 0L
        var currentName: String? = null
        var paused: RunGuards.PauseReason? = null
        var cancelled = false

        fun toReportTotals(): RunTotalsReport = RunTotalsReport(
            total = total,
            processed = processed,
            enhanced = enhanced,
            failed = failed,
            outputBytes = outputBytes,
        )
    }

    companion object {
        private const val CHANNEL_ID = "enhance"
        private const val NOTIFICATION_ID = 2001
        private const val FINAL_NOTIFICATION_ID = 2002
        private const val PAUSE_POLL_MS = 1_500L
        private const val MAX_INPUT_BYTES = 200L * 1024L * 1024L

        private const val ACTION_START = "page.farba.smalllight.action.START_ENHANCE"
        private const val ACTION_CANCEL = "page.farba.smalllight.action.CANCEL_ENHANCE"
        private const val EXTRA_URIS = "uris"
        private const val EXTRA_NAMES = "names"
        private const val RUN_KIND = "big_light"

        private const val REQUEST_OPEN = 11
        private const val REQUEST_CANCEL = 12

        fun start(context: Context, items: List<EnhanceItem>) {
            val intent = Intent(context, EnhanceService::class.java).apply {
                action = ACTION_START
                putStringArrayListExtra(EXTRA_URIS, ArrayList(items.map { it.uri }))
                putStringArrayListExtra(EXTRA_NAMES, ArrayList(items.map { it.displayName }))
            }
            ContextCompat.startForegroundService(context, intent)
        }
    }
}
