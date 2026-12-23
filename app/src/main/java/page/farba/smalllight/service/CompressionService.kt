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
import page.farba.smalllight.core.Decision
import page.farba.smalllight.core.ErrorCode
import page.farba.smalllight.core.FileOutcomeReport
import page.farba.smalllight.core.MediaCandidate
import page.farba.smalllight.core.MediaKind
import page.farba.smalllight.core.Planner
import page.farba.smalllight.core.Policy
import page.farba.smalllight.core.RunFlagsReport
import page.farba.smalllight.core.RunGuards
import page.farba.smalllight.core.RunTotalsReport
import page.farba.smalllight.core.SizeFormat
import page.farba.smalllight.core.VideoCodec
import page.farba.smalllight.core.VideoVerifyPolicy
import page.farba.smalllight.data.DiagnosticsRecorder
import page.farba.smalllight.data.DiagnosticsReporter
import page.farba.smalllight.data.JournalRepository
import page.farba.smalllight.data.MediaStoreReconciler
import page.farba.smalllight.data.MediaStoreScanner
import page.farba.smalllight.data.StorageAccess
import page.farba.smalllight.engine.ImageFileProcessor
import page.farba.smalllight.engine.PdfFileProcessor
import page.farba.smalllight.engine.VideoFileProcessor
import java.io.File

/**
 * Foreground `dataSync` service that runs a compression pass over photos,
 * PDFs and videos (ADR 0011, 0012, 0017).
 *
 * It scans, plans, then walks the work one file at a time: pause/cancel are
 * honoured between files and a running video encode is cancelled cleanly by
 * the video engine's guard watchdog so the same file is retried after a
 * thermal or battery pause. Every file goes through the journal, the safe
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
                val removeDuplicates = intent.getBooleanExtra(EXTRA_REMOVE_DUPLICATES, false)
                val writeMap = intent.getBooleanExtra(EXTRA_WRITE_DUPLICATE_MAP, false)
                val requestedCodec = intent.getStringExtra(EXTRA_VIDEO_CODEC)
                val videoCodec = VideoCodec.entries.firstOrNull { it.name == requestedCodec }
                    ?: VideoCodec.H264
                val options = CompressionOptions(
                    removeDuplicates = removeDuplicates,
                    writeDuplicateMap = removeDuplicates && writeMap,
                    videoCodec = videoCodec,
                )
                CompressionRunManager.ensureStarting(mode, options)
                startForeground(NOTIFICATION_ID, buildNotification(CompressionRunManager.state.value))
                runJob = scope.launch { execute(mode, options) }
            }

            else -> stopSelf()
        }
        return START_NOT_STICKY
    }

    private suspend fun execute(mode: CompressionMode, options: CompressionOptions) {
        val counters = RunCounters(mode, options)
        val diagnosticsId = DiagnosticsRecorder.startRun(
            kind = RUN_KIND,
            mode = mode,
            flags = RunFlagsReport(options.removeDuplicates, options.writeDuplicateMap),
        )
        counters.diagnosticsId = diagnosticsId
        DiagnosticsRecorder.addEvent(
            diagnosticsId,
            "run_started",
            "mode=${mode.name} videoCodec=${options.videoCodec.name} " +
                "removeDuplicates=${options.removeDuplicates} " +
                "writeDuplicateMap=${options.writeDuplicateMap}",
        )
        var errorMessage: String? = null
        try {
            try {
                errorMessage = runWork(counters)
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
                DiagnosticsRecorder.recordRunException(diagnosticsId, "compression_run", e)
            } catch (e: Exception) {
                errorMessage = e.message ?: getString(R.string.error_unexpected)
                DiagnosticsRecorder.recordRunException(diagnosticsId, "compression_run", e)
            }

            val wasCancelled = counters.cancelled || CompressionRunManager.isCancelRequested
            DiagnosticsRecorder.addEvent(
                diagnosticsId,
                "run_finished",
                "cancelled=$wasCancelled compressed=${counters.compressed} " +
                    "skipped=${counters.skipped} failed=${counters.failed} " +
                    "bytesSaved=${counters.bytesSaved} duplicatesRemoved=${counters.duplicatesRemoved} " +
                    "duplicateBytesFreed=${counters.duplicateBytesFreed}",
            )
            DiagnosticsRecorder.finishRun(
                diagnosticsId,
                counters.toReportTotals(),
                cancelled = wasCancelled,
                errorMessage = errorMessage,
            )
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
                duplicatesRemoved = counters.duplicatesRemoved,
                duplicateBytesFreed = counters.duplicateBytesFreed,
                duplicateMapPath = counters.duplicateMapPath,
            )
            if (!wasCancelled || errorMessage == null) {
                DiagnosticsReporter.autoSaveIfEnabled(this)
            }
            postCompletionNotification(counters, wasCancelled, errorMessage)
        } finally {
            stopForegroundCompat()
            stopSelf()
        }
    }

    private suspend fun runWork(c: RunCounters): String? {
        val policy = Policy.forMode(c.mode, Build.VERSION.SDK_INT)
            .copy(videoCodec = c.options.videoCodec)
        val scanner = MediaStoreScanner(this)
        val journal = JournalRepository(this)
        val reconciler = MediaStoreReconciler(this)
        val processor = ImageFileProcessor()
        val pdfProcessor = PdfFileProcessor(applicationContext)
        val videoProcessor = VideoFileProcessor(applicationContext)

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
        DiagnosticsRecorder.recordPlan(plan, c.mode)

        // ADR 0015: opt-in exact-duplicate cleanup runs before compression so
        // deleted copies never become compression work.
        var removedPaths = emptySet<String>()
        if (c.options.removeDuplicates) {
            val runner = DuplicatePassRunner(
                options = c.options,
                journal = journal,
                reconciler = reconciler,
                isCancelled = { CompressionRunManager.isCancelRequested },
                waitWhilePaused = { waitWhilePaused(c) },
                observer = object : DuplicatePassRunner.Observer {
                    override fun onTotal(total: Int) {
                        c.total = total
                        publish(c)
                    }

                    override fun onCurrentName(name: String) {
                        c.currentName = name
                    }

                    override fun onProcessed() {
                        c.processed++
                        publish(c)
                    }

                    override fun onWarning(message: String) {
                        c.warnings++
                        c.lastWarning = message
                    }

                    override fun onMapPath(path: String) {
                        c.duplicateMapPath = path
                    }

                    override fun onDuplicateRemoved(duplicate: MediaCandidate) {
                        c.duplicatesRemoved++
                        c.duplicateBytesFreed += duplicate.sizeBytes
                    }

                    override fun onCancelled() {
                        c.cancelled = true
                    }
                },
                diagnosticsId = c.diagnosticsId,
            )
            removedPaths = runner.run(scan.candidates).removedPaths
            if (c.cancelled) return null
        }

        // Photos, PDFs and videos are compressed in planner order (videos last
        // because they generate the most heat; ADR 0011, 0012, 0017).
        val orderedWork = plan.executionOrder()
        val work = orderedWork.filter { it.candidate.path !in removedPaths }
        c.total = c.processed + work.size
        DiagnosticsRecorder.addEvent(
            c.diagnosticsId,
            "compression_started",
            "files=${work.size} skippedRemoved=${orderedWork.size - work.size}",
        )
        publish(c)

        var videoOrdinal = 0
        for (item in work) {
            if (CompressionRunManager.isCancelRequested) {
                c.cancelled = true
                break
            }
            val candidate = item.candidate
            val estimatedAfter = (item.decision as? Decision.Compress)?.estimatedBytesAfter
            c.currentName = candidate.displayName
            if (!waitWhilePaused(c)) {
                c.cancelled = true
                break
            }

            val source = File(candidate.path)
            if (journal.findHandled(candidate, policy, source) != null) {
                DiagnosticsRecorder.recordFile(
                    c.diagnosticsId,
                    FileOutcomeReport(
                        path = candidate.path,
                        displayName = candidate.displayName,
                        kind = candidate.kind.name,
                        outcome = "skipped",
                        sourceBytes = candidate.sizeBytes,
                        estimatedBytesAfter = estimatedAfter,
                        errorCode = "already_handled",
                        errorMessage = "Already handled under this policy",
                    ),
                )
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
                DiagnosticsRecorder.recordFile(
                    c.diagnosticsId,
                    FileOutcomeReport(
                        path = candidate.path,
                        displayName = candidate.displayName,
                        kind = candidate.kind.name,
                        outcome = "skipped",
                        sourceBytes = candidate.sizeBytes,
                        estimatedBytesAfter = estimatedAfter,
                        errorCode = ErrorCode.MissingSource.wire,
                        errorMessage = "File is no longer there",
                    ),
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
                DiagnosticsRecorder.recordFile(
                    c.diagnosticsId,
                    FileOutcomeReport(
                        path = candidate.path,
                        displayName = candidate.displayName,
                        kind = candidate.kind.name,
                        outcome = "skipped",
                        sourceBytes = candidate.sizeBytes,
                        estimatedBytesAfter = estimatedAfter,
                        errorCode = ErrorCode.SourceChanged.wire,
                        errorMessage = "File changed after the scan",
                    ),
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
                    val pdfResult = pdfProcessor.process(source, policy, hooks)
                    if (pdfResult !is PdfFileProcessor.Result.Compressed) {
                        reconciler.markPendingDocument(candidate.volume, candidate.id, false)
                    }
                    when (val result = pdfResult) {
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
                            DiagnosticsRecorder.recordFile(
                                c.diagnosticsId,
                                FileOutcomeReport(
                                    path = candidate.path,
                                    displayName = candidate.displayName,
                                    kind = candidate.kind.name,
                                    outcome = "compressed",
                                    sourceBytes = result.sourceBytes,
                                    outputBytes = result.outputBytes,
                                    estimatedBytesAfter = estimatedAfter,
                                    verification = "pdf_renderer_verified",
                                    mediaStoreWarning = reconciled.warning,
                                ),
                            )
                        }

                        is PdfFileProcessor.Result.Skipped -> {
                            journal.recordSkipped(candidate, policy, result.code, result.message)
                            c.skipped++
                            DiagnosticsRecorder.recordFile(
                                c.diagnosticsId,
                                FileOutcomeReport(
                                    path = candidate.path,
                                    displayName = candidate.displayName,
                                    kind = candidate.kind.name,
                                    outcome = "skipped",
                                    sourceBytes = result.sourceBytes,
                                    estimatedBytesAfter = estimatedAfter,
                                    errorCode = result.code.wire,
                                    errorMessage = result.message,
                                ),
                            )
                        }

                        is PdfFileProcessor.Result.Failed -> {
                            journal.recordFailed(candidate, policy, result.code, result.message)
                            c.failed++
                            if (c.lastWarning == null) c.lastWarning = result.message
                            DiagnosticsRecorder.recordFile(
                                c.diagnosticsId,
                                FileOutcomeReport(
                                    path = candidate.path,
                                    displayName = candidate.displayName,
                                    kind = candidate.kind.name,
                                    outcome = "failed",
                                    sourceBytes = result.sourceBytes,
                                    estimatedBytesAfter = estimatedAfter,
                                    errorCode = result.code.wire,
                                    errorMessage = result.message,
                                ),
                            )
                        }
                    }
                    c.processed++
                    publish(c)
                    continue
                }

                MediaKind.Video -> {
                    val deepVerify = VideoVerifyPolicy.needsDeepVerification(
                        videoOrdinal,
                        policy.videoCodec,
                    )
                    videoOrdinal++
                    val target = VideoFileProcessor.targetFor(source)
                    val samePath = target.absolutePath == source.absolutePath
                    val hooks = object : VideoFileProcessor.ReplaceHooks {
                        override fun afterReplace(source: File, target: File, replaced: Boolean) {
                            if (samePath) {
                                reconciler.markPendingVideo(
                                    candidate.volume,
                                    candidate.id,
                                    false,
                                )
                            }
                        }
                    }
                    var outcome: VideoFileProcessor.Result? = null
                    while (outcome == null) {
                        if (CompressionRunManager.isCancelRequested) {
                            c.cancelled = true
                            break
                        }
                        if (!waitWhilePaused(c)) {
                            c.cancelled = true
                            break
                        }
                        journal.beginEncoding(candidate, policy, target.absolutePath)
                        if (samePath) {
                            reconciler.markPendingVideo(candidate.volume, candidate.id, true)
                        }
                        DiagnosticsRecorder.addEvent(
                            c.diagnosticsId,
                            "video_started",
                            "name=${candidate.displayName} codec=${policy.videoCodec.name} " +
                                "deepVerify=$deepVerify",
                        )
                        val result = try {
                            videoProcessor.process(
                                source = source,
                                target = target,
                                policy = policy,
                                declaredMime = candidate.mimeType,
                                deepVerify = deepVerify,
                                shouldAbort = {
                                    CompressionRunManager.isCancelRequested ||
                                        currentPauseReason() != null
                                },
                                hooks = hooks,
                            )
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            if (samePath) {
                                reconciler.markPendingVideo(candidate.volume, candidate.id, false)
                            }
                            throw e
                        }
                        if (samePath && result !is VideoFileProcessor.Result.Compressed) {
                            reconciler.markPendingVideo(candidate.volume, candidate.id, false)
                        }
                        if (result is VideoFileProcessor.Result.Paused) {
                            if (CompressionRunManager.isCancelRequested) {
                                c.cancelled = true
                                break
                            }
                            // Thermal/battery/user pause stopped the encode;
                            // temp is gone and the original is untouched. Mark
                            // the run paused, then wait and retry the same file.
                            val reason = currentPauseReason()
                            if (reason != null) {
                                c.paused = reason
                                DiagnosticsRecorder.addEvent(
                                    c.diagnosticsId,
                                    "paused",
                                    reason.name,
                                )
                                publish(c)
                            }
                            continue
                        }
                        outcome = result
                    }
                    val completed = outcome ?: break
                    when (completed) {
                        is VideoFileProcessor.Result.Compressed -> {
                            journal.recordCompressed(
                                candidate,
                                policy,
                                completed.target.absolutePath,
                                completed.outputBytes,
                            )
                            val reconciled = reconciler.reconcileVideo(
                                volume = candidate.volume,
                                candidateId = candidate.id,
                                sourcePath = candidate.path,
                                targetPath = completed.target.absolutePath,
                                outputBytes = completed.outputBytes,
                                width = completed.outputWidth,
                                height = completed.outputHeight,
                                durationMs = completed.durationMs,
                                modifiedSeconds = completed.target.lastModified() / 1000L,
                            )
                            c.compressed++
                            c.bytesSaved +=
                                (completed.sourceBytes - completed.outputBytes)
                                    .coerceAtLeast(0L)
                            val warning = completed.warning ?: reconciled.warning
                            if (warning != null) {
                                c.warnings++
                                c.lastWarning = warning
                            }
                            val verification = if (completed.deepVerified) {
                                "video_end_to_end_scan+deep_" +
                                    "${VideoVerifyPolicy.DEEP_FRAME_COUNT}_frames"
                            } else {
                                "video_end_to_end_scan"
                            }
                            DiagnosticsRecorder.recordFile(
                                c.diagnosticsId,
                                FileOutcomeReport(
                                    path = candidate.path,
                                    displayName = candidate.displayName,
                                    kind = candidate.kind.name,
                                    outcome = "compressed",
                                    sourceBytes = completed.sourceBytes,
                                    outputBytes = completed.outputBytes,
                                    estimatedBytesAfter = estimatedAfter,
                                    warning = completed.warning,
                                    verification = verification,
                                    mediaStoreWarning = reconciled.warning,
                                ),
                            )
                        }

                        is VideoFileProcessor.Result.Skipped -> {
                            journal.recordSkipped(
                                candidate,
                                policy,
                                completed.code,
                                completed.message,
                            )
                            c.skipped++
                            DiagnosticsRecorder.recordFile(
                                c.diagnosticsId,
                                FileOutcomeReport(
                                    path = candidate.path,
                                    displayName = candidate.displayName,
                                    kind = candidate.kind.name,
                                    outcome = "skipped",
                                    sourceBytes = completed.sourceBytes,
                                    estimatedBytesAfter = estimatedAfter,
                                    errorCode = completed.code.wire,
                                    errorMessage = completed.message,
                                ),
                            )
                        }

                        is VideoFileProcessor.Result.Failed -> {
                            journal.recordFailed(
                                candidate,
                                policy,
                                completed.code,
                                completed.message,
                            )
                            c.failed++
                            if (c.lastWarning == null) c.lastWarning = completed.message
                            DiagnosticsRecorder.recordFile(
                                c.diagnosticsId,
                                FileOutcomeReport(
                                    path = candidate.path,
                                    displayName = candidate.displayName,
                                    kind = candidate.kind.name,
                                    outcome = "failed",
                                    sourceBytes = completed.sourceBytes,
                                    estimatedBytesAfter = estimatedAfter,
                                    errorCode = completed.code.wire,
                                    errorMessage = completed.message,
                                ),
                            )
                        }

                        is VideoFileProcessor.Result.Paused -> Unit
                    }
                    c.processed++
                    publish(c)
                    continue
                }

                MediaKind.Image -> Unit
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
            if (samePath && result !is ImageFileProcessor.Result.Compressed) {
                reconciler.markPending(candidate.volume, candidate.id, false)
            }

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
                    DiagnosticsRecorder.recordFile(
                        c.diagnosticsId,
                        FileOutcomeReport(
                            path = candidate.path,
                            displayName = candidate.displayName,
                            kind = candidate.kind.name,
                            outcome = "compressed",
                            sourceBytes = result.sourceBytes,
                            outputBytes = result.outputBytes,
                            estimatedBytesAfter = estimatedAfter,
                            warning = result.warning,
                            verification = "image_decoded_and_size_checked",
                            mediaStoreWarning = reconciled.warning,
                        ),
                    )
                }

                is ImageFileProcessor.Result.Skipped -> {
                    journal.recordSkipped(candidate, policy, result.code, result.message)
                    c.skipped++
                    DiagnosticsRecorder.recordFile(
                        c.diagnosticsId,
                        FileOutcomeReport(
                            path = candidate.path,
                            displayName = candidate.displayName,
                            kind = candidate.kind.name,
                            outcome = "skipped",
                            sourceBytes = result.sourceBytes,
                            estimatedBytesAfter = estimatedAfter,
                            errorCode = result.code.wire,
                            errorMessage = result.message,
                        ),
                    )
                }

                is ImageFileProcessor.Result.Failed -> {
                    journal.recordFailed(candidate, policy, result.code, result.message)
                    c.failed++
                    if (c.lastWarning == null) c.lastWarning = result.message
                    DiagnosticsRecorder.recordFile(
                        c.diagnosticsId,
                        FileOutcomeReport(
                            path = candidate.path,
                            displayName = candidate.displayName,
                            kind = candidate.kind.name,
                            outcome = "failed",
                            sourceBytes = result.sourceBytes,
                            estimatedBytesAfter = estimatedAfter,
                            errorCode = result.code.wire,
                            errorMessage = result.message,
                        ),
                    )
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
                title = getString(
                    R.string.notif_done_title,
                    SizeFormat.format(c.bytesSaved + c.duplicateBytesFreed),
                )
                text = if (c.duplicatesRemoved > 0) {
                    getString(
                        R.string.notif_done_text_duplicates,
                        c.compressed,
                        c.duplicatesRemoved,
                        c.failed,
                    )
                } else {
                    getString(R.string.notif_done_text, c.compressed, c.failed)
                }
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
                duplicatesRemoved = progress?.duplicatesRemoved ?: 0,
                duplicateBytesFreed = progress?.duplicateBytesFreed ?: 0L,
                duplicateMapPath = progress?.duplicateMapPath,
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

    private class RunCounters(
        val mode: CompressionMode,
        val options: CompressionOptions,
    ) {
        var diagnosticsId: String = ""
        var total = 0
        var processed = 0
        var compressed = 0
        var skipped = 0
        var failed = 0
        var bytesSaved = 0L
        var duplicatesRemoved = 0
        var duplicateBytesFreed = 0L
        var duplicateMapPath: String? = null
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
            duplicatesRemoved = duplicatesRemoved,
            duplicateBytesFreed = duplicateBytesFreed,
            duplicateMapPath = duplicateMapPath,
            currentName = currentName,
            paused = paused,
        )

        fun toReportTotals(): RunTotalsReport = RunTotalsReport(
            total = total,
            processed = processed,
            compressed = compressed,
            skipped = skipped,
            failed = failed,
            bytesSaved = bytesSaved,
            duplicatesRemoved = duplicatesRemoved,
            duplicateBytesFreed = duplicateBytesFreed,
            warnings = warnings,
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
        private const val EXTRA_REMOVE_DUPLICATES = "remove_duplicates"
        private const val EXTRA_WRITE_DUPLICATE_MAP = "write_duplicate_map"
        private const val EXTRA_VIDEO_CODEC = "video_codec"
        private const val RUN_KIND = "compression"

        private const val REQUEST_OPEN = 1
        private const val REQUEST_PAUSE = 2
        private const val REQUEST_RESUME = 3
        private const val REQUEST_CANCEL = 4

        fun start(
            context: Context,
            mode: CompressionMode,
            options: CompressionOptions = CompressionOptions(),
        ) {
            val intent = Intent(context, CompressionService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_MODE, mode.name)
                putExtra(EXTRA_REMOVE_DUPLICATES, options.removeDuplicates)
                putExtra(EXTRA_WRITE_DUPLICATE_MAP, options.removeDuplicates && options.writeDuplicateMap)
                putExtra(EXTRA_VIDEO_CODEC, options.videoCodec.name)
            }
            ContextCompat.startForegroundService(context, intent)
        }

    }
}
