@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package page.farba.smalllight.engine

import android.content.Context
import android.media.MediaCodecList
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.container.Mp4TimestampData
import androidx.media3.container.XmpData
import androidx.media3.effect.Presentation
import androidx.media3.transformer.AudioEncoderSettings
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.InAppMp4Muxer
import androidx.media3.transformer.TransformationRequest
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import page.farba.smalllight.core.CompressionMarker
import page.farba.smalllight.core.ErrorCode
import page.farba.smalllight.core.Mp4Files
import page.farba.smalllight.core.Policy
import page.farba.smalllight.core.VideoTargets
import java.io.File
import kotlin.coroutines.resume

/**
 * Media3 Transformer over MediaCodec (ADR 0002).
 *
 * Encodes to the caller's hidden temp path only; the original is never
 * touched here. Video is always capped to the policy's dimensions and
 * bitrate, audio is passed through when MP4 can carry the source codec and
 * re-encoded to AAC otherwise, and rotation/timestamps/smalllight marker are
 * written by the muxer before it closes (ADR 0005).
 */
class VideoEngine(private val context: Context) {

    sealed interface Outcome {
        val sourceBytes: Long

        data class Encoded(
            val source: File,
            val tempFile: File,
            val sourceInfo: VideoProbe.Info,
            val target: VideoTargets.Target,
            val audioAction: VideoTargets.AudioAction,
            val outputVideoMime: String,
            val marker: String,
            override val sourceBytes: Long,
            val outputBytes: Long,
            val exportVideoMime: String?,
            val exportAudioMime: String?,
            val fallbackApplied: Boolean,
            val expectedCreationMs: Long,
            val expectedModificationMs: Long,
        ) : Outcome

        data class Skipped(
            val code: ErrorCode,
            val message: String,
            override val sourceBytes: Long,
        ) : Outcome

        data class Failed(
            val code: ErrorCode,
            val message: String,
            override val sourceBytes: Long,
        ) : Outcome

        /** Thermal/battery guard stopped the encode before completion. */
        data class Paused(override val sourceBytes: Long) : Outcome
    }

    private sealed interface TransformerOutcome {
        data class Completed(
            val result: ExportResult,
            val fallbackApplied: Boolean,
        ) : TransformerOutcome

        data class Failed(val exception: ExportException) : TransformerOutcome
        data class StartupFailed(val exception: Throwable) : TransformerOutcome
        data object Paused : TransformerOutcome
    }

    suspend fun encode(
        source: File,
        tempFile: File,
        policy: Policy,
        declaredMime: String?,
        shouldAbort: () -> Boolean = { false },
    ): Outcome {
        val sourceBytes = if (source.isFile) source.length() else 0L
        if (!source.isFile) {
            return Outcome.Failed(ErrorCode.MissingSource, "Source video is missing", 0L)
        }
        if (sourceBytes <= 0L) {
            return Outcome.Skipped(ErrorCode.NoSavings, "Source video is empty", sourceBytes)
        }
        val normalizedDeclared = declaredMime?.trim()?.lowercase().orEmpty()
        if (normalizedDeclared.isNotEmpty() &&
            normalizedDeclared !in VideoTargets.SUPPORTED_INPUT_MIMES
        ) {
            return Outcome.Skipped(
                ErrorCode.UnsupportedFormat,
                "This video container is not compressed yet",
                sourceBytes,
            )
        }

        val existingMarker = Mp4Files.readXmpMarker(source)
        if (existingMarker != null && CompressionMarker.matchesPolicy(existingMarker, policy.policyId)) {
            return Outcome.Skipped(
                ErrorCode.AlreadyCompressed,
                "Already compressed with this policy",
                sourceBytes,
            )
        }

        val info = withContext(Dispatchers.IO) {
            VideoProbe().probe(source)
        } ?: return Outcome.Failed(ErrorCode.DecodeFailed, "Could not read this video", sourceBytes)
        if (info.videoMime.isBlank()) {
            return Outcome.Skipped(ErrorCode.UnsupportedFormat, "No video track was found", sourceBytes)
        }
        if (!hasDecoder(info.videoMime)) {
            return Outcome.Skipped(
                ErrorCode.UnsupportedFormat,
                "This video codec cannot be decoded on this phone",
                sourceBytes,
            )
        }
        val outputVideoMime = VideoTargets.outputVideoMime(policy.videoCodec)
        if (!hasEncoder(outputVideoMime)) {
            val label = if (policy.videoCodec.name == "HEVC") "HEVC" else "H.264"
            return Outcome.Skipped(
                ErrorCode.UnsupportedFormat,
                "$label encoding is not available on this phone",
                sourceBytes,
            )
        }
        val audioAction = VideoTargets.audioAction(info.audioMime)
        if (audioAction == VideoTargets.AudioAction.TranscodeAac &&
            !hasEncoder(VideoTargets.AAC_MIME)
        ) {
            return Outcome.Skipped(
                ErrorCode.UnsupportedFormat,
                "AAC audio encoding is not available on this phone",
                sourceBytes,
            )
        }

        val target = VideoTargets.plan(
            displayWidth = info.displayWidth,
            displayHeight = info.displayHeight,
            policy = policy,
            sourceFps = info.frameRate,
        )
        val marker = CompressionMarker.encode(sourceBytes, policy.policyId)
        val sourceTimestamps = withContext(Dispatchers.IO) { Mp4Files.readMvhdTimestamps(source) }
        val creationMs = sourceTimestamps?.creationMs ?: source.lastModified()
        val modificationMs = sourceTimestamps?.modificationMs ?: source.lastModified()

        if (shouldAbort()) {
            return Outcome.Paused(sourceBytes)
        }
        if (tempFile.exists()) tempFile.delete()
        val outcome = try {
            withContext(Dispatchers.Main.immediate) {
                runTransformer(
                    source = source,
                    tempFile = tempFile,
                    target = target,
                    audioAction = audioAction,
                    outputVideoMime = outputVideoMime,
                    marker = marker,
                    creationMs = creationMs,
                    modificationMs = modificationMs,
                    hasAudio = info.hasAudio,
                    shouldAbort = shouldAbort,
                )
            }
        } catch (e: CancellationException) {
            tempFile.delete()
            throw e
        }
        return when (outcome) {
            is TransformerOutcome.Completed -> {
                if (!tempFile.isFile || tempFile.length() <= 0L) {
                    tempFile.delete()
                    Outcome.Failed(ErrorCode.EncodeFailed, "Encoder produced no output", sourceBytes)
                } else {
                    Outcome.Encoded(
                        source = source,
                        tempFile = tempFile,
                        sourceInfo = info,
                        target = target,
                        audioAction = audioAction,
                        outputVideoMime = outputVideoMime,
                        marker = marker,
                        sourceBytes = sourceBytes,
                        outputBytes = tempFile.length(),
                        exportVideoMime = outcome.result.videoMimeType,
                        exportAudioMime = outcome.result.audioMimeType,
                        fallbackApplied = outcome.fallbackApplied,
                        expectedCreationMs = creationMs,
                        expectedModificationMs = modificationMs,
                    )
                }
            }

            is TransformerOutcome.Paused -> {
                tempFile.delete()
                Outcome.Paused(sourceBytes)
            }

            is TransformerOutcome.Failed -> {
                tempFile.delete()
                mapFailure(outcome.exception, sourceBytes)
            }

            is TransformerOutcome.StartupFailed -> {
                tempFile.delete()
                Outcome.Failed(
                    ErrorCode.EncodeFailed,
                    outcome.exception.message ?: "Could not start the video encoder",
                    sourceBytes,
                )
            }
        }
    }

    private suspend fun runTransformer(
        source: File,
        tempFile: File,
        target: VideoTargets.Target,
        audioAction: VideoTargets.AudioAction,
        outputVideoMime: String,
        marker: String,
        creationMs: Long,
        modificationMs: Long,
        hasAudio: Boolean,
        shouldAbort: () -> Boolean,
    ): TransformerOutcome {
        return suspendCancellableCoroutine { continuation ->
            var fallbackApplied = false
            var watchdog: Job? = null
            val metadataProvider = InAppMp4Muxer.MetadataProvider { entries ->
                val iterator = entries.iterator()
                while (iterator.hasNext()) {
                    val entry = iterator.next()
                    if (entry is Mp4TimestampData || entry is XmpData) {
                        iterator.remove()
                    }
                }
                entries.add(
                    Mp4TimestampData(
                        Mp4TimestampData.unixTimeToMp4TimeSeconds(creationMs),
                        Mp4TimestampData.unixTimeToMp4TimeSeconds(modificationMs),
                    ),
                )
                entries.add(
                    XmpData(CompressionMarker.xmpPacket(marker).toByteArray(Charsets.UTF_8)),
                )
            }

            val encoderBuilder = DefaultEncoderFactory.Builder(context)
                .setEnableFormatFallback(false)
                .setRequestedVideoEncoderSettings(
                    VideoEncoderSettings.Builder()
                        .setBitrate(target.bitrate)
                        .build(),
                )
            if (audioAction == VideoTargets.AudioAction.TranscodeAac) {
                encoderBuilder.setRequestedAudioEncoderSettings(
                    AudioEncoderSettings.Builder()
                        .setBitrate(VideoTargets.AUDIO_BITRATE)
                        .build(),
                )
            }
            val builder = Transformer.Builder(context)
                .setLooper(Looper.getMainLooper())
                .setVideoMimeType(outputVideoMime)
                .setEncoderFactory(encoderBuilder.build())
                .setMuxerFactory(
                    InAppMp4Muxer.Factory(metadataProvider)
                        .setAttemptStreamableOutputEnabled(false),
                )
            if (audioAction == VideoTargets.AudioAction.TranscodeAac) {
                builder.setAudioMimeType(VideoTargets.AAC_MIME)
            }

            val listener = object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    watchdog?.cancel()
                    if (continuation.isActive) {
                        continuation.resume(
                            TransformerOutcome.Completed(exportResult, fallbackApplied),
                        )
                    }
                }

                override fun onError(
                    composition: Composition,
                    exportResult: ExportResult,
                    exportException: ExportException,
                ) {
                    watchdog?.cancel()
                    if (continuation.isActive) continuation.resume(TransformerOutcome.Failed(exportException))
                }

                override fun onFallbackApplied(
                    composition: Composition,
                    originalTransformationRequest: TransformationRequest,
                    fallbackTransformationRequest: TransformationRequest,
                ) {
                    fallbackApplied = true
                }
            }
            builder.addListener(listener)

            var transformer: Transformer? = null
            try {
                transformer = builder.build()
            } catch (e: Throwable) {
                if (continuation.isActive) {
                    continuation.resume(TransformerOutcome.StartupFailed(e))
                }
                return@suspendCancellableCoroutine
            }

            continuation.invokeOnCancellation {
                watchdog?.cancel()
                val active = transformer
                if (active != null) postCancel(active)
            }
            if (!continuation.isActive) {
                postCancel(transformer)
                return@suspendCancellableCoroutine
            }

            // Long videos can heat the phone well before the file finishes;
            // poll the caller's thermal/battery guard and cancel the encode
            // cleanly (temp deleted, original untouched) so the run pauses
            // and retries the same file once the phone is ready again.
            watchdog = CoroutineScope(Dispatchers.IO).launch {
                try {
                    while (isActive && continuation.isActive) {
                        delay(ABORT_POLL_MS)
                        if (!continuation.isActive) break
                        val abort = withContext(Dispatchers.Main.immediate) {
                            if (continuation.isActive && shouldAbort()) {
                                val active = transformer
                                if (active != null) {
                                    try {
                                        active.cancel()
                                    } catch (_: Exception) {
                                        // Already finished or released.
                                    }
                                }
                                continuation.resume(TransformerOutcome.Paused)
                                true
                            } else {
                                false
                            }
                        }
                        if (abort) break
                    }
                } catch (_: CancellationException) {
                    // Completed, failed or cancelled; nothing to do.
                }
            }

            try {
                val presentation = Presentation.createForWidthAndHeight(
                    target.width,
                    target.height,
                    Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP,
                )
                val item = EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(source)))
                    .setEffects(Effects(emptyList<AudioProcessor>(), listOf(presentation)))
                    .setFrameRate(target.frameRate)
                    .build()
                val sequence = if (hasAudio) {
                    EditedMediaItemSequence.withAudioAndVideoFrom(listOf(item))
                } else {
                    EditedMediaItemSequence.withVideoFrom(listOf(item))
                }
                val composition = Composition.Builder(sequence).build()
                transformer.start(composition, tempFile.absolutePath)
            } catch (e: Throwable) {
                watchdog?.cancel()
                postCancel(transformer)
                if (continuation.isActive) {
                    continuation.resume(TransformerOutcome.StartupFailed(e))
                }
            }
        }
    }

    private fun postCancel(transformer: Transformer) {
        val cancel = Runnable {
            try {
                transformer.cancel()
            } catch (_: Exception) {
                // Already finished or released.
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            cancel.run()
        } else {
            Handler(Looper.getMainLooper()).post(cancel)
        }
    }

    private fun mapFailure(exception: ExportException, sourceBytes: Long): Outcome {
        val message = exception.message ?: "Video encoding failed"
        return when (exception.errorCode) {
            ExportException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
            ExportException.ERROR_CODE_ENCODING_FORMAT_UNSUPPORTED,
            -> Outcome.Skipped(ErrorCode.UnsupportedFormat, message, sourceBytes)

            ExportException.ERROR_CODE_IO_NO_PERMISSION ->
                Outcome.Failed(ErrorCode.PermissionDenied, message, sourceBytes)

            ExportException.ERROR_CODE_IO_FILE_NOT_FOUND ->
                Outcome.Failed(ErrorCode.MissingSource, message, sourceBytes)

            ExportException.ERROR_CODE_DECODER_INIT_FAILED,
            ExportException.ERROR_CODE_DECODING_FAILED,
            -> Outcome.Failed(ErrorCode.DecodeFailed, message, sourceBytes)

            else -> Outcome.Failed(ErrorCode.EncodeFailed, message, sourceBytes)
        }
    }

    private fun hasDecoder(mime: String): Boolean = hasCodec(mime, encoder = false)

    private fun hasEncoder(mime: String): Boolean = hasCodec(mime, encoder = true)

    private fun hasCodec(mime: String, encoder: Boolean): Boolean {
        return try {
            val list = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            list.any { info ->
                info.isEncoder == encoder &&
                    info.supportedTypes.any { it.equals(mime, ignoreCase = true) }
            }
        } catch (_: Exception) {
            false
        }
    }

    private companion object {
        const val ABORT_POLL_MS = 750L
    }
}
