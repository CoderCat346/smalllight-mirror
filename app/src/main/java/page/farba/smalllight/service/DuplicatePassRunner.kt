package page.farba.smalllight.service

import page.farba.smalllight.core.DuplicateFinder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import page.farba.smalllight.core.DuplicateGroup
import page.farba.smalllight.core.DuplicateGroupReport
import page.farba.smalllight.core.DuplicateMap
import page.farba.smalllight.core.DuplicateMapEntry
import page.farba.smalllight.core.DuplicateScan
import page.farba.smalllight.core.ErrorCode
import page.farba.smalllight.core.FileFingerprint
import page.farba.smalllight.core.FileOutcomeReport
import page.farba.smalllight.core.MediaCandidate
import page.farba.smalllight.data.DiagnosticsRecorder
import page.farba.smalllight.data.JournalRepository
import page.farba.smalllight.data.LocalFiles
import page.farba.smalllight.data.MediaStoreReconciler
import java.io.File

/**
 * Opt-in exact-duplicate removal pass (ADR 0015).
 *
 * Split from [CompressionService] so the dangerous parts — re-verifying copies
 * immediately before unlink, refusing deletion when the map cannot be written,
 * and stopping further deletions after a map failure — can be driven directly
 * by instrumented tests with real files and injected map writers.
 */
class DuplicatePassRunner(
    private val options: CompressionOptions,
    private val journal: JournalRepository,
    private val reconciler: MediaStoreReconciler,
    private val findDuplicates: (List<MediaCandidate>, () -> Boolean) -> DuplicateScan = { candidates, canceled ->
        DuplicateFinder().find(candidates, isCancelled = canceled)
    },
    private val documentsDir: File = LocalFiles.documentsRoot(),
    private val writeText: (File, String) -> Unit = LocalFiles::writeTextAtomic,
    private val timestamp: () -> String = { LocalFiles.timestamp() },
    private val isoNow: () -> String = { LocalFiles.isoNow() },
    private val isCancelled: () -> Boolean,
    private val waitWhilePaused: suspend () -> Boolean,
    private val observer: Observer = Observer,
    private val diagnosticsId: String? = null,
) {

    interface Observer {
        fun onTotal(total: Int) {}
        fun onCurrentName(name: String) {}
        fun onProcessed() {}
        fun onWarning(message: String) {}
        fun onMapPath(path: String) {}
        fun onDuplicateRemoved(duplicate: MediaCandidate) {}
        fun onCancelled() {}

        companion object : Observer
    }

    data class Outcome(
        val removedPaths: Set<String>,
        val total: Int,
        val processed: Int,
        val duplicatesRemoved: Int,
        val duplicateBytesFreed: Long,
        val duplicateMapPath: String?,
        val warnings: Int,
        val lastWarning: String?,
        val cancelled: Boolean,
    )

    suspend fun run(candidates: List<MediaCandidate>): Outcome {
        var total = 0
        var processed = 0
        var duplicatesRemoved = 0
        var duplicateBytesFreed = 0L
        var warnings = 0
        var lastWarning: String? = null
        var cancelled = false

        fun warn(message: String) {
            warnings++
            lastWarning = message
            observer.onWarning(message)
        }

        fun event(kind: String, message: String?) {
            diagnosticsId?.let { DiagnosticsRecorder.addEvent(it, kind, message) }
        }

        fun recordFile(file: FileOutcomeReport) {
            diagnosticsId?.let { DiagnosticsRecorder.recordFile(it, file) }
        }

        fun recordException(context: String, error: Throwable) {
            diagnosticsId?.let { DiagnosticsRecorder.recordRunException(it, context, error) }
        }

        event("duplicates_scan_started", "candidates=${candidates.size}")
        val scan = withContext(Dispatchers.IO) {
            findDuplicates(candidates) { isCancelled() }
        }
        if (scan.cancelled) {
            cancelled = true
            observer.onCancelled()
            event("duplicates_cancelled", null)
            return Outcome(emptySet(), total, processed, duplicatesRemoved, duplicateBytesFreed, null, warnings, lastWarning, true)
        }
        event(
            "duplicates_found",
            "groups=${scan.groups.size} copies=${scan.copies} bytes=${scan.bytes}",
        )
        for (group in scan.groups) {
            diagnosticsId?.let {
                DiagnosticsRecorder.recordDuplicateGroup(
                    it,
                    DuplicateGroupReport(
                        hash = group.hash,
                        sizeBytes = group.sizeBytes,
                        keptPath = group.kept.path,
                        duplicatePaths = group.duplicates.map { duplicate -> duplicate.path },
                    ),
                )
            }
        }
        if (scan.groups.isEmpty()) {
            return Outcome(emptySet(), total, processed, duplicatesRemoved, duplicateBytesFreed, null, warnings, lastWarning, false)
        }

        total = scan.copies
        observer.onTotal(total)

        var mapFile: File? = null
        var mapPath: String? = null
        var mapWritable = true
        val mapEntries = ArrayList<DuplicateMapEntry>()
        if (options.writeDuplicateMap) {
            val target = File(
                documentsDir,
                DuplicateMap.fileName(timestamp()),
            )
            try {
                writeText(
                    target,
                    DuplicateMap.render(emptyList(), isoNow()),
                )
                mapFile = target
                mapPath = target.absolutePath
                observer.onMapPath(target.absolutePath)
                diagnosticsId?.let { DiagnosticsRecorder.setDuplicateMapPath(it, target.absolutePath) }
                event("duplicate_map_created", target.absolutePath)
            } catch (e: Exception) {
                mapWritable = false
                warn("Could not write the duplicate map; duplicates were not removed")
                recordException("duplicate_map_preflight", e)
                event("duplicate_map_failed", e.message ?: "Could not create duplicate map")
                return Outcome(
                    emptySet(),
                    total,
                    processed,
                    duplicatesRemoved,
                    duplicateBytesFreed,
                    mapPath,
                    warnings,
                    lastWarning,
                    false,
                )
            }
        }

        val removed = LinkedHashSet<String>()
        var stop = false
        for (group in scan.groups) {
            if (stop) break
            if (isCancelled()) {
                cancelled = true
                observer.onCancelled()
                break
            }
            if (!waitWhilePaused()) {
                cancelled = true
                observer.onCancelled()
                break
            }
            val kept = File(group.kept.path)
            val keptMatches = kept.isFile && kept.length() == group.sizeBytes && try {
                FileFingerprint.computeFull(kept) == group.hash
            } catch (_: Exception) {
                false
            }
            if (!keptMatches) {
                warn("Kept duplicate copy changed; skipped its duplicate group")
                event(
                    "duplicate_group_skipped",
                    "kept copy missing or changed: ${group.kept.path}",
                )
                processed += group.duplicates.size
                repeat(group.duplicates.size) { observer.onProcessed() }
                continue
            }

            // Write the group's planned removals *before* deleting anything, so
            // a crash mid-group still leaves a map that names every path that
            // may have gone. The map is rewritten with the actual result after.
            if (mapFile != null) {
                val pending = mapEntries + DuplicateMapEntry(
                    keptPath = group.kept.path,
                    removedPaths = group.duplicates.map { it.path },
                    sizeBytes = group.sizeBytes,
                    hash = group.hash,
                )
                try {
                    writeText(
                        mapFile,
                        DuplicateMap.render(pending, isoNow()),
                    )
                } catch (e: Exception) {
                    warn("Could not update the duplicate map; stopped removing duplicates")
                    recordException("duplicate_map_update", e)
                    event("duplicate_map_failed", e.message ?: "Could not update duplicate map")
                    stop = true
                    break
                }
            }

            val removedInGroup = ArrayList<String>()
            for (duplicate in group.duplicates) {
                if (isCancelled()) {
                    cancelled = true
                    stop = true
                    observer.onCancelled()
                    break
                }
                if (!waitWhilePaused()) {
                    cancelled = true
                    stop = true
                    observer.onCancelled()
                    break
                }
                observer.onCurrentName(duplicate.displayName)
                val duplicateFile = File(duplicate.path)
                val verification = verifyDuplicate(duplicateFile, duplicate, group)
                if (verification != null) {
                    warn(verification)
                    recordFile(
                        FileOutcomeReport(
                            path = duplicate.path,
                            displayName = duplicate.displayName,
                            kind = duplicate.kind.name,
                            outcome = "duplicate_skipped",
                            sourceBytes = duplicate.sizeBytes,
                            errorCode = ErrorCode.SourceChanged.wire,
                            errorMessage = verification,
                        ),
                    )
                    event(
                        "duplicate_skipped",
                        "${duplicate.path}: $verification",
                    )
                    processed++
                    observer.onProcessed()
                    continue
                }

                val deleted = reconciler.deleteDuplicate(duplicate)
                if (deleted.deleted) {
                    journal.removePath(duplicate.volume, duplicate.path)
                    removed += duplicate.path
                    removedInGroup += duplicate.path
                    duplicatesRemoved++
                    duplicateBytesFreed += duplicate.sizeBytes
                    observer.onDuplicateRemoved(duplicate)
                    if (deleted.warning != null) {
                        warn(deleted.warning)
                    }
                    recordFile(
                        FileOutcomeReport(
                            path = duplicate.path,
                            displayName = duplicate.displayName,
                            kind = duplicate.kind.name,
                            outcome = "duplicate_removed",
                            sourceBytes = duplicate.sizeBytes,
                            outputBytes = 0L,
                            mediaStoreWarning = deleted.warning,
                        ),
                    )
                    event("duplicate_removed", duplicate.path)
                } else {
                    warn(deleted.warning ?: "Could not remove duplicate copy")
                    recordFile(
                        FileOutcomeReport(
                            path = duplicate.path,
                            displayName = duplicate.displayName,
                            kind = duplicate.kind.name,
                            outcome = "duplicate_failed",
                            sourceBytes = duplicate.sizeBytes,
                            errorMessage = deleted.warning ?: "Could not remove duplicate copy",
                        ),
                    )
                    event("duplicate_failed", duplicate.path)
                }
                processed++
                observer.onProcessed()
            }

            if (mapFile != null && mapWritable) {
                if (removedInGroup.isNotEmpty()) {
                    mapEntries += DuplicateMapEntry(
                        keptPath = group.kept.path,
                        removedPaths = removedInGroup,
                        sizeBytes = group.sizeBytes,
                        hash = group.hash,
                    )
                }
                try {
                    // Also rewrites the group's pending entry when nothing was
                    // removed, so the map never claims a surviving file is gone.
                    writeText(
                        mapFile,
                        DuplicateMap.render(mapEntries, isoNow()),
                    )
                    event(
                        "duplicate_map_updated",
                        "removedInGroup=${removedInGroup.size} " +
                            "totalRemoved=${mapEntries.sumOf { it.removedPaths.size }}",
                    )
                } catch (e: Exception) {
                    mapWritable = false
                    warn("Could not update the duplicate map; stopped removing duplicates")
                    recordException("duplicate_map_update", e)
                    event("duplicate_map_failed", e.message ?: "Could not update duplicate map")
                    stop = true
                }
            }
        }
        if (mapFile != null && mapWritable && mapEntries.isNotEmpty()) {
            try {
                writeText(
                    mapFile,
                    DuplicateMap.render(mapEntries, isoNow()),
                )
            } catch (_: Exception) {
                // The last failed attempt already warned; keep what was written.
            }
        }
        return Outcome(
            removedPaths = removed,
            total = total,
            processed = processed,
            duplicatesRemoved = duplicatesRemoved,
            duplicateBytesFreed = duplicateBytesFreed,
            duplicateMapPath = mapPath,
            warnings = warnings,
            lastWarning = lastWarning,
            cancelled = cancelled,
        )
    }

    private fun verifyDuplicate(
        file: File,
        candidate: MediaCandidate,
        group: DuplicateGroup,
    ): String? {
        if (!file.isFile) return "Duplicate is no longer there"
        val actualSize = file.length()
        if (actualSize != candidate.sizeBytes || actualSize != group.sizeBytes) {
            return "Duplicate size changed after the scan"
        }
        val actualMtime = file.lastModified() / 1000L
        if (candidate.dateModifiedSeconds > 0L && actualMtime > 0L &&
            kotlin.math.abs(actualMtime - candidate.dateModifiedSeconds) > 2L
        ) {
            return "Duplicate modified time changed after the scan"
        }
        val hash = try {
            FileFingerprint.computeFull(file)
        } catch (_: Exception) {
            return "Duplicate could not be re-read"
        }
        if (hash != group.hash) return "Duplicate bytes changed after the scan"
        return null
    }
}
