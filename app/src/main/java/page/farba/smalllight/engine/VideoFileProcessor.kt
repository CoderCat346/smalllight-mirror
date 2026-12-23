package page.farba.smalllight.engine

import android.content.Context
import page.farba.smalllight.core.ErrorCode
import page.farba.smalllight.core.PathPolicy
import page.farba.smalllight.core.Policy
import page.farba.smalllight.core.VideoCodec
import page.farba.smalllight.core.VideoTargets
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs

/**
 * Full per-file video pipeline (ADR 0005, 0017):
 *
 * encode to hidden temp with Media3 → fsync → verify (end-to-end container
 * scan, metadata, frames, savings) → preserve mtime → atomic rename. MP4/M4V
 * outputs keep their path; other containers move to a collision-safe `.mp4`
 * target and the old file is removed only after the new one is in place.
 *
 * The original is never touched until verification succeeds; a failure deletes
 * the temp and leaves the original as it was.
 */
class VideoFileProcessor(
    context: Context,
    private val engine: VideoEngine = VideoEngine(context),
    private val verifier: VideoVerifier = VideoVerifier(),
) {
    interface ReplaceHooks {
        fun beforeReplace(source: File, target: File) {}
        fun afterReplace(source: File, target: File, replaced: Boolean) {}
    }

    private object NoHooks : ReplaceHooks

    sealed interface Result {
        val sourceBytes: Long

        data class Compressed(
            val source: File,
            val target: File,
            override val sourceBytes: Long,
            val outputBytes: Long,
            val outputWidth: Int,
            val outputHeight: Int,
            val durationMs: Long,
            val outputVideoMime: String,
            val audioAction: VideoTargets.AudioAction,
            val deepVerified: Boolean,
            val marker: String,
            val sourceDeleted: Boolean,
            val warning: String?,
        ) : Result

        data class Skipped(
            val code: ErrorCode,
            val message: String,
            override val sourceBytes: Long,
        ) : Result

        data class Failed(
            val code: ErrorCode,
            val message: String,
            override val sourceBytes: Long,
        ) : Result

        /** Thermal/battery guard stopped the encode; the caller pauses and retries. */
        data class Paused(
            override val sourceBytes: Long,
        ) : Result
    }

    companion object {
        fun targetFor(source: File): File {
            val path = VideoTargets.targetPathForVideo(source.absolutePath) { File(it).exists() }
            return File(path)
        }
    }

    suspend fun process(
        source: File,
        target: File,
        policy: Policy,
        declaredMime: String? = null,
        deepVerify: Boolean = false,
        shouldAbort: () -> Boolean = { false },
        hooks: ReplaceHooks = NoHooks,
    ): Result {
        val sourceBytes = if (source.isFile) source.length() else 0L
        if (!source.isFile) {
            return Result.Failed(ErrorCode.MissingSource, "Source video is missing", 0L)
        }
        if (source.parentFile?.absolutePath != target.parentFile?.absolutePath) {
            return Result.Failed(
                ErrorCode.ReplaceFailed,
                "Target must be in the same directory as the source",
                sourceBytes,
            )
        }
        if (!deepVerify && policy.videoCodec == VideoCodec.HEVC) {
            return Result.Failed(
                ErrorCode.VerifyFailed,
                "HEVC outputs must be deep-verified",
                sourceBytes,
            )
        }

        val temp = File(PathPolicy.tempPathFor(source.absolutePath))
        if (temp.exists()) temp.delete()

        when (val encoded = engine.encode(source, temp, policy, declaredMime, shouldAbort)) {
            is VideoEngine.Outcome.Paused -> {
                temp.delete()
                return Result.Paused(sourceBytes)
            }

            is VideoEngine.Outcome.Skipped -> {
                temp.delete()
                return Result.Skipped(encoded.code, encoded.message, sourceBytes)
            }

            is VideoEngine.Outcome.Failed -> {
                temp.delete()
                return Result.Failed(encoded.code, encoded.message, sourceBytes)
            }

            is VideoEngine.Outcome.Encoded -> {
                try {
                    FileOutputStream(temp, true).use { it.fd.sync() }
                } catch (e: Exception) {
                    temp.delete()
                    return Result.Failed(
                        ErrorCode.ReplaceFailed,
                        e.message ?: "Could not flush the encoded video",
                        sourceBytes,
                    )
                }

                val expectedAudio = when (encoded.audioAction) {
                    VideoTargets.AudioAction.None -> null
                    VideoTargets.AudioAction.Copy -> encoded.sourceInfo.audioMime
                    VideoTargets.AudioAction.TranscodeAac -> VideoTargets.AAC_MIME
                }
                val verified = verifier.verify(
                    tempFile = temp,
                    expectations = VideoVerifier.Expectations(
                        sourceBytes = sourceBytes,
                        minSavingsRatio = policy.minSavingsRatio,
                        expectedWidth = encoded.target.width,
                        expectedHeight = encoded.target.height,
                        expectedDurationMs = encoded.sourceInfo.durationMs,
                        expectedVideoMime = encoded.outputVideoMime,
                        expectedAudioMime = expectedAudio,
                        expectedMarker = encoded.marker,
                        expectedCreationMs = encoded.expectedCreationMs,
                        expectedModificationMs = encoded.expectedModificationMs,
                        deepVerify = deepVerify,
                    ),
                )
                if (verified is VideoVerifier.Outcome.Failed) {
                    temp.delete()
                    return Result.Failed(verified.code, verified.message, sourceBytes)
                }

                // Preserve the user-visible file mtime exactly like the image/PDF path.
                val sourceModified = source.lastModified()
                val mtimeSet = temp.setLastModified(sourceModified)
                if (!mtimeSet || abs(temp.lastModified() - sourceModified) > 1_000L) {
                    temp.delete()
                    return Result.Failed(
                        ErrorCode.MetadataFailed,
                        "Could not preserve the video's modified date",
                        sourceBytes,
                    )
                }

                return moveIntoPlace(
                    source = source,
                    target = target,
                    temp = temp,
                    encoded = encoded,
                    sourceBytes = sourceBytes,
                    deepVerify = deepVerify,
                    hooks = hooks,
                )
            }
        }
    }

    private fun moveIntoPlace(
        source: File,
        target: File,
        temp: File,
        encoded: VideoEngine.Outcome.Encoded,
        sourceBytes: Long,
        deepVerify: Boolean,
        hooks: ReplaceHooks,
    ): Result {
        val samePath = target.absolutePath == source.absolutePath
        try {
            if (samePath) {
                notifyBeforeReplace(hooks, source, target)
                AtomicFiles.move(temp, target, replace = true)
                notifyAfterReplace(hooks, source, target, true)
                return Result.Compressed(
                    source = source,
                    target = target,
                    sourceBytes = sourceBytes,
                    outputBytes = tempFileLength(target, encoded.outputBytes),
                    outputWidth = encoded.target.width,
                    outputHeight = encoded.target.height,
                    durationMs = encoded.sourceInfo.durationMs,
                    outputVideoMime = encoded.outputVideoMime,
                    audioAction = encoded.audioAction,
                    deepVerified = deepVerify,
                    marker = encoded.marker,
                    sourceDeleted = true,
                    warning = null,
                )
            }

            if (target.exists()) {
                temp.delete()
                return Result.Failed(
                    ErrorCode.ReplaceFailed,
                    "Target name became occupied during compression",
                    sourceBytes,
                )
            }
            notifyBeforeReplace(hooks, source, target)
            AtomicFiles.move(temp, target, replace = false)
            val deleted = source.delete()
            notifyAfterReplace(hooks, source, target, true)
            return Result.Compressed(
                source = source,
                target = target,
                sourceBytes = sourceBytes,
                outputBytes = tempFileLength(target, encoded.outputBytes),
                outputWidth = encoded.target.width,
                outputHeight = encoded.target.height,
                durationMs = encoded.sourceInfo.durationMs,
                outputVideoMime = encoded.outputVideoMime,
                audioAction = encoded.audioAction,
                deepVerified = deepVerify,
                marker = encoded.marker,
                sourceDeleted = deleted,
                warning = if (deleted) null else "Compressed video is saved, but the original could not be removed",
            )
        } catch (e: Exception) {
            temp.delete()
            notifyAfterReplace(hooks, source, target, false)
            return Result.Failed(
                ErrorCode.ReplaceFailed,
                e.message ?: "Could not move the encoded video into place",
                sourceBytes,
            )
        }
    }

    private fun tempFileLength(target: File, fallback: Long): Long =
        if (target.isFile) target.length() else fallback

    private fun notifyBeforeReplace(hooks: ReplaceHooks, source: File, target: File) {
        try {
            hooks.beforeReplace(source, target)
        } catch (_: Exception) {
            // Best effort; the atomic move is what protects the file.
        }
    }

    private fun notifyAfterReplace(
        hooks: ReplaceHooks,
        source: File,
        target: File,
        replaced: Boolean,
    ) {
        try {
            hooks.afterReplace(source, target, replaced)
        } catch (_: Exception) {
            // The move is already decided.
        }
    }
}
