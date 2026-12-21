package page.farba.smalllight.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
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
import kotlinx.coroutines.withContext
import page.farba.smalllight.MainActivity
import page.farba.smalllight.R
import page.farba.smalllight.core.CompressionMode
import page.farba.smalllight.core.ErrorCode
import page.farba.smalllight.core.MediaKind
import page.farba.smalllight.core.Planner
import page.farba.smalllight.core.Policy
import page.farba.smalllight.core.RunGuards
import page.farba.smalllight.core.SizeFormat
import page.farba.smalllight.data.JournalRepository
import page.farba.smalllight.data.MediaStoreReconciler
import page.farba.smalllight.data.MediaStoreScanner
import page.farba.smalllight.data.StorageAccess
import page.farba.smalllight.engine.ImageFileProcessor
import page.farba.smalllight.engine.PdfFileProcessor
import java.io.File

/**
 * Foreground `dataSync` service that runs an image compression pass (ADR 0011).
 *
 * It scans, plans images only, then walks them one at a time: pause/cancel
 * are honoured between files (never mid-write), thermal and battery guards
 * pause automatically, and every file goes through the journal, the safe
 * replace pipeline and MediaStore reconciliation.
 *
 * The run stops when the process dies; the journal's interrupted-row sweep on
 * the next start recovers a half-moved file (ADR 0005).
 */
class CompressionService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var runJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PAUSE -> {
                CompressionRunManager.requestPause()
                return START_NOT_STICKY
            }

            ACTION_RESUME -> {
                CompressionRunManager.requestResume()
                return START_NOT_STICKY
            }

            ACTION_CANCEL -> {
                CompressionRunManager.requestCancel()
                updateNotification()
                return START_NOT_STICKY
            }

            ACTION_START -> {
                val requested = intent.getStringExtra(EXTRA_MODE)
                val mode = CompressionMode.entries.firstOrNull { it.name == requested }
                if (mode == null) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                if (runJob?.isActive == true) return START_NOT_STICKY
                CompressionRunManager.ensureStarting(mode)
                startForeground(NOTIFICATION_ID, buildNotification(CompressionRunManager.state.value))
                runJob = scope.launch { execute(mode) }
            }

            else -> stopSelf()
        }
        return START_NOT_STICKY
    }

    private suspend fun execute(mode: CompressionMode) {
        val counters = RunCounters(mode)
        var errorMessage: String? = null
        try {
            try {
                errorMessage = runWork(counters)
            } catch (e: CancellationException) {
                throw e
            } catch (_: SecurityException) {
                errorMessage = getString(R.string.error_storage_access)
            } catch (e: Exception) {
                errorMessage = e.message ?: getString(R.string.error_unexpected)
            }

            val wasCancelled = counters.cancelled || CompressionRunManager.isCancelRequested
            CompressionRunManager.finish(
                mode = mode,
                total = counters.total,
                compressed = counters.compressed,
                skipped = counters.skipped,
                failed = counters.failed,
                bytesSaved = counters.bytesSaved,
                cancelled = wasCancelled,
                warnings = counters.warnings,
                lastWarning = counters.lastWarning,
                errorMessage = errorMessage,
            )
            postCompletionNotification(counters, wasCancelled, errorMessage)
        } finally {
            stopForegroundCompat()
            stopSelf()
        }
    }

    private suspend fun runWork(c: RunCounters): String? {
        val policy = Policy.forMode(c.mode, Build.VERSION.SDK_INT)
        val scanner = MediaStoreScanner(this)
        val journal = JournalRepository(this)
        val reconciler = MediaStoreReconciler(this)
        val processor = ImageFileProcessor()
        val pdfProcessor = PdfFileProcessor(applicationContext)

        // Recover any file a previous process death left mid-move (ADR 0005).
        journal.sweepInterrupted()

        if (!StorageAccess.isGranted(this)) {
            return getString(R.string.error_storage_access)
        }
        if (CompressionRunManager.isCancelRequested) {
            c.cancelled = true
            return null
        }

        val scan = scanner.scan()
        val handled = journal.handledPaths(policy, scan.candidates)
        val plan = withContext(Dispatchers.Default) {
            Planner().plan(scan.candidates, policy, handledPaths = handled)
        }
        // Photos and PDFs are compressed; videos are still planned in the
        // preview but left untouched until the video engine lands (ADR 0011, 0012).
        val work = plan.executionOrder().filter {
            it.candidate.kind == MediaKind.Image || it.candidate.kind == MediaKind.Pdf
        }
        c.total = work.size
        publish(c)

        for (item in work) {
            if (CompressionRunManager.isCancelRequested) {
                c.cancelled = true
                break
            }
            val candidate = item.candidate
            c.currentName = candidate.displayName
            if (!waitWhilePaused(c)) {
                c.cancelled = true
                break
            }

            val source = File(candidate.path)
            if (journal.findHandled(candidate, policy, source) != null) {
                c.skipped++
                c.processed++
                publish(c)
                continue
            }
            if (!source.isFile) {
                journal.recordSkipped(
                    candidate,
                    policy,
                    ErrorCode.MissingSource,
                    "File is no longer there",
                )
                c.skipped++
                c.processed++
                publish(c)
                continue
            }
            val actualSize = source.length()
            val actualMtime = source.lastModified() / 1000L
            val mtimeChanged = candidate.dateModifiedSeconds > 0L && actualMtime > 0L &&
                kotlin.math.abs(actualMtime - candidate.dateModifiedSeconds) > MTIME_TOLERANCE_SECONDS
            if (actualSize != candidate.sizeBytes || mtimeChanged) {
                journal.recordSkipped(
                    candidate,
                    policy,
                    ErrorCode.SourceChanged,
                    "File changed after the scan",
                )
                c.skipped++
                c.processed++
                publish(c)
                continue
            }

            when (candidate.kind) {
                MediaKind.Pdf -> {
                    journal.beginEncoding(candidate, policy, source.absolutePath)
                    reconciler.markPendingDocument(candidate.volume, candidate.id, true)
                    val hooks = object : PdfFileProcessor.ReplaceHooks {
                        override fun afterReplace(source: File, target: File, replaced: Boolean) {
                            reconciler.markPendingDocument(candidate.volume, candidate.id, false)
                        }
                    }
                    when (val result = pdfProcessor.process(source, policy, hooks)) {
                        is PdfFileProcessor.Result.Compressed -> {
                            journal.recordCompressed(
                                candidate,
                                policy,
                                result.source.absolutePath,
                                result.outputBytes,
                            )
                            val reconciled = reconciler.reconcileDocument(
                                volume = candidate.volume,
                                candidateId = candidate.id,
                                sourcePath = candidate.path,
                                outputBytes = result.outputBytes,
                                modifiedSeconds = result.source.lastModified() / 1000L,
                            )
                            c.compressed++
                            c.bytesSaved += (result.sourceBytes - result.outputBytes).coerceAtLeast(0L)
                            if (reconciled.warning != null) {
                                c.warnings++
                                c.lastWarning = reconciled.warning
                            }
                        }

                        is PdfFileProcessor.Result.Skipped -> {
                            journal.recordSkipped(candidate, policy, result.code, result.message)
                            c.skipped++
                        }

                        is PdfFileProcessor.Result.Failed -> {
                            journal.recordFailed(candidate, policy, result.code, result.message)
                            c.failed++
                            if (c.lastWarning == null) c.lastWarning = result.message
                        }
                    }
                    c.processed++
                    publish(c)
                    continue
                }

                MediaKind.Image -> Unit

                else -> {
                    // Video and anything else is not part of this build's run.
                    c.skipped++
                    c.processed++
                    publish(c)
                    continue
                }
            }

            val target = ImageFileProcessor.targetFor(source)
            val samePath = target.absolutePath == source.absolutePath
            journal.beginEncoding(candidate, policy, target.absolutePath)
            if (samePath) reconciler.markPending(candidate.volume, candidate.id, true)
            val hooks = object : ImageFileProcessor.ReplaceHooks {
                override fun afterReplace(source: File, target: File, replaced: Boolean) {
                    if (samePath) reconciler.markPending(candidate.volume, candidate.id, false)
                }
            }
            val result = processor.process(
                source = source,
                target = target,
                policy = policy,
                declaredMime = candidate.mimeType,
                hooks = hooks,
            )

            when (result) {
                is ImageFileProcessor.Result.Compressed -> {
                    journal.recordCompressed(
                        candidate,
                        policy,
                        result.target.absolutePath,
                        result.outputBytes,
                    )
                    val reconciled = reconciler.reconcile(
                        volume = candidate.volume,
                        candidateId = candidate.id,
                        sourcePath = candidate.path,
                        targetPath = result.target.absolutePath,
                        outputBytes = result.outputBytes,
                        width = result.outputWidth,
                        height = result.outputHeight,
                        modifiedSeconds = result.target.lastModified() / 1000L,
                    )
                    c.compressed++
                    c.bytesSaved += (result.sourceBytes - result.outputBytes).coerceAtLeast(0L)
                    val warning = result.warning ?: reconciled.warning
                    if (warning != null) {
                        c.warnings++
                        c.lastWarning = warning
                    }
                }

                is ImageFileProcessor.Result.Skipped -> {
                    journal.recordSkipped(candidate, policy, result.code, result.message)
                    c.skipped++
                }

                is ImageFileProcessor.Result.Failed -> {
                    journal.recordFailed(candidate, policy, result.code, result.message)
                    c.failed++
                    if (c.lastWarning == null) c.lastWarning = result.message
                }
            }
            c.processed++
            publish(c)
        }
        return null
    }

    /**
     * Waits while the run should not touch another file. Returns false when
     * cancelled while waiting. User pauses follow the button; thermal and
     * low-battery pauses clear only once the phone has cooled / has power.
     */
    private suspend fun waitWhilePaused(c: RunCounters): Boolean {
        while (true) {
            if (CompressionRunManager.isCancelRequested) {
                if (c.paused != null) {
                    c.paused = null
                    publish(c)
                }
                return false
            }
            val reason = currentPauseReason()
            if (reason == null) {
                if (c.paused != null) {
                    c.paused = null
                    publish(c)
                }
                return true
            }
            if (c.paused != reason) {
                c.paused = reason
                publish(c)
            }
            delay(PAUSE_POLL_MS)
        }
    }

    private fun currentPauseReason(): RunGuards.PauseReason? {
        val conditions = deviceConditions()
        return RunGuards.pauseReason(
            thermalStatus = conditions.thermalStatus,
            batteryPercent = conditions.batteryPercent,
            charging = conditions.charging,
            userPaused = CompressionRunManager.isUserPaused,
        )
    }

    private fun deviceConditions(): DeviceConditions {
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
            // Unknown battery means don't block the run on it.
            batteryPercent = -1
            charging = true
        }
        return DeviceConditions(thermal, batteryPercent, charging)
    }

    private fun publish(c: RunCounters) {
        CompressionRunManager.publish(c.toProgress())
        updateNotification()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java) ?: return
            if (manager.getNotificationChannel(CHANNEL_ID) != null) return
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notif_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = getString(R.string.notif_channel_desc)
                setShowBadge(false)
            }
            manager.createNotificationChannel(channel)
        }
    }

    private fun updateNotification() {
        val state = CompressionRunManager.state.value
        if (state !is RunState.Starting && state !is RunState.Running) return
        try {
            NotificationManagerCompat.from(this).notify(NOTIFICATION_ID, buildNotification(state))
        } catch (_: SecurityException) {
            // POST_NOTIFICATIONS refused: the service still runs.
        }
    }

    private fun buildNotification(state: RunState): Notification {
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setContentIntent(contentIntent())

        when (state) {
            is RunState.Starting -> {
                builder
                    .setContentTitle(getString(R.string.notif_preparing))
                    .setContentText(getString(R.string.notif_preparing_body))
                    .setProgress(0, 0, true)
            }

            is RunState.Running -> {
                val p = state.progress
                val paused = p.paused
                val title = when (paused) {
                    RunGuards.PauseReason.Thermal -> getString(R.string.notif_paused_thermal)
                    RunGuards.PauseReason.LowBattery -> getString(R.string.notif_paused_battery)
                    RunGuards.PauseReason.User -> getString(R.string.notif_paused_user)
                    null -> getString(R.string.notif_compressing)
                }
                builder.setContentTitle(title)
                if (paused != null) {
                    builder.setContentText(
                        getString(
                            R.string.notif_progress_paused,
                            p.processed,
                            p.total,
                            SizeFormat.format(p.bytesSaved),
                        ),
                    )
                } else {
                    builder.setContentText(
                        getString(
                            R.string.notif_progress,
                            p.processed,
                            p.total,
                            SizeFormat.format(p.bytesSaved),
                        ),
                    )
                }
                if (p.total > 0) {
                    builder.setProgress(p.total, p.processed.coerceIn(0, p.total), false)
                } else {
                    builder.setProgress(0, 0, true)
                }
                when (paused) {
                    null -> builder.addAction(
                        R.drawable.ic_notification,
                        getString(R.string.action_pause),
                        actionIntent(ACTION_PAUSE, REQUEST_PAUSE),
                    )

                    RunGuards.PauseReason.User -> builder.addAction(
                        R.drawable.ic_notification,
                        getString(R.string.action_resume),
                        actionIntent(ACTION_RESUME, REQUEST_RESUME),
                    )

                    // Thermal and battery pauses resume by themselves; only
                    // cancel is offered so the phone can cool down.
                    RunGuards.PauseReason.Thermal, RunGuards.PauseReason.LowBattery -> Unit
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
        c: RunCounters,
        cancelled: Boolean,
        errorMessage: String?,
    ) {
        val title: String
        val text: String
        when {
            errorMessage != null -> {
                title = getString(R.string.notif_stopped_title)
                text = errorMessage
            }

            cancelled -> {
                title = getString(R.string.notif_stopped_title)
                text = getString(
                    R.string.notif_stopped_text,
                    c.compressed,
                    SizeFormat.format(c.bytesSaved),
                )
            }

            else -> {
                title = getString(R.string.notif_done_title, SizeFormat.format(c.bytesSaved))
                text = getString(R.string.notif_done_text, c.compressed, c.failed)
            }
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
            // The in-app summary still shows the result.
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
        val intent = Intent(this, CompressionService::class.java).setAction(action)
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
        val state = CompressionRunManager.state.value
        if (state is RunState.Starting || state is RunState.Running) {
            val progress = (state as? RunState.Running)?.progress
            val mode = progress?.mode ?: (state as? RunState.Starting)?.mode ?: CompressionMode.SpaceSaver
            CompressionRunManager.finish(
                mode = mode,
                total = progress?.total ?: 0,
                compressed = progress?.compressed ?: 0,
                skipped = progress?.skipped ?: 0,
                failed = progress?.failed ?: 0,
                bytesSaved = progress?.bytesSaved ?: 0L,
                cancelled = true,
                warnings = 0,
                lastWarning = null,
                errorMessage = getString(R.string.error_stopped),
            )
        }
        runJob?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    private data class DeviceConditions(
        val thermalStatus: Int,
        val batteryPercent: Int,
        val charging: Boolean,
    )

    private class RunCounters(val mode: CompressionMode) {
        var total = 0
        var processed = 0
        var compressed = 0
        var skipped = 0
        var failed = 0
        var bytesSaved = 0L
        var currentName: String? = null
        var paused: RunGuards.PauseReason? = null
        var warnings = 0
        var lastWarning: String? = null
        var cancelled = false

        fun toProgress(): RunProgress = RunProgress(
            mode = mode,
            total = total,
            processed = processed,
            compressed = compressed,
            skipped = skipped,
            failed = failed,
            bytesSaved = bytesSaved,
            currentName = currentName,
            paused = paused,
        )
    }

    companion object {
        private const val CHANNEL_ID = "compression"
        private const val NOTIFICATION_ID = 1001
        private const val FINAL_NOTIFICATION_ID = 1002
        private const val PAUSE_POLL_MS = 1_500L

        /** MediaStore and the file system may round a timestamp by a second or two. */
        private const val MTIME_TOLERANCE_SECONDS = 2L

        private const val ACTION_START = "page.farba.smalllight.action.START_COMPRESSION"
        private const val ACTION_PAUSE = "page.farba.smalllight.action.PAUSE_COMPRESSION"
        private const val ACTION_RESUME = "page.farba.smalllight.action.RESUME_COMPRESSION"
        private const val ACTION_CANCEL = "page.farba.smalllight.action.CANCEL_COMPRESSION"
        private const val EXTRA_MODE = "mode"

        private const val REQUEST_OPEN = 1
        private const val REQUEST_PAUSE = 2
        private const val REQUEST_RESUME = 3
        private const val REQUEST_CANCEL = 4

        fun start(context: Context, mode: CompressionMode) {
            val intent = Intent(context, CompressionService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_MODE, mode.name)
            }
            ContextCompat.startForegroundService(context, intent)
        }

    }
}
