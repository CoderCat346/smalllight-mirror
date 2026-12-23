package page.farba.smalllight.engine

import android.graphics.Bitmap
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.os.Build
import page.farba.smalllight.core.ErrorCode
import page.farba.smalllight.core.Mp4Files
import page.farba.smalllight.core.VideoTargets
import page.farba.smalllight.core.VideoVerifyPolicy
import java.io.File
import java.nio.ByteBuffer
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

/**
 * Post-encode verification for video (ADR 0005, 0017).
 *
 * Every output is read end-to-end (every sample of every audio/video track
 * through MediaExtractor), must have the expected codec, duration within 1 %,
 * expected displayed dimensions/orientation and audio track, the embedded
 * marker and preserved MP4 timestamps. The first and last frames are decoded
 * with MediaMetadataRetriever; deep verification additionally decodes frames
 * spread through the file. Anything wrong rejects the temp and leaves the
 * original untouched.
 */
class VideoVerifier {

    sealed interface Outcome {
        data object Ok : Outcome
        data class Failed(val code: ErrorCode, val message: String) : Outcome
    }

    data class Expectations(
        val sourceBytes: Long,
        val minSavingsRatio: Double,
        val expectedWidth: Int,
        val expectedHeight: Int,
        val expectedDurationMs: Long,
        val expectedVideoMime: String,
        val expectedAudioMime: String?,
        val expectedMarker: String,
        val expectedCreationMs: Long,
        val expectedModificationMs: Long,
        val deepVerify: Boolean,
    )

    fun verify(
        tempFile: File,
        expectations: Expectations,
    ): Outcome {
        if (!tempFile.isFile) {
            return Outcome.Failed(ErrorCode.VerifyFailed, "Output video is missing")
        }
        val outputBytes = tempFile.length()
        if (outputBytes <= 0L) {
            return Outcome.Failed(ErrorCode.VerifyFailed, "Output video is empty")
        }
        if (!VideoTargets.meetsSavings(
                expectations.sourceBytes,
                outputBytes,
                expectations.minSavingsRatio,
            )
        ) {
            val ratio = if (expectations.sourceBytes > 0L) {
                (expectations.sourceBytes - outputBytes).toDouble() /
                    expectations.sourceBytes.toDouble()
            } else {
                0.0
            }
            return Outcome.Failed(
                ErrorCode.NoSavings,
                String.format(
                    Locale.US,
                    "Only %.1f%% smaller (needs %.0f%%)",
                    ratio * 100,
                    expectations.minSavingsRatio * 100,
                ),
            )
        }

        val info = VideoProbe().probe(tempFile)
            ?: return Outcome.Failed(ErrorCode.VerifyFailed, "Output video could not be opened")
        if (info.videoMime.isBlank()) {
            return Outcome.Failed(ErrorCode.VerifyFailed, "Output has no video track")
        }
        if (!info.videoMime.equals(expectations.expectedVideoMime, ignoreCase = true)) {
            return Outcome.Failed(
                ErrorCode.VerifyFailed,
                "Output video codec is ${info.videoMime}, expected ${expectations.expectedVideoMime}",
            )
        }
        if (info.displayWidth != expectations.expectedWidth ||
            info.displayHeight != expectations.expectedHeight
        ) {
            return Outcome.Failed(
                ErrorCode.VerifyFailed,
                "Output is ${info.displayWidth}x${info.displayHeight}, " +
                    "expected ${expectations.expectedWidth}x${expectations.expectedHeight}",
            )
        }
        if (!VideoTargets.durationWithinOnePercent(
                expectations.expectedDurationMs,
                info.durationMs,
            )
        ) {
            return Outcome.Failed(
                ErrorCode.VerifyFailed,
                "Output duration ${info.durationMs} ms differs from source " +
                    "${expectations.expectedDurationMs} ms by more than 1%",
            )
        }

        val expectedAudio = expectations.expectedAudioMime?.trim()?.lowercase().orEmpty()
        val actualAudio = info.audioMime?.trim()?.lowercase().orEmpty()
        if (expectedAudio.isNotEmpty() && actualAudio != expectedAudio) {
            return Outcome.Failed(
                ErrorCode.MetadataFailed,
                "Output audio is ${actualAudio.ifEmpty { "missing" }}, expected $expectedAudio",
            )
        }
        if (expectedAudio.isEmpty() && actualAudio.isNotEmpty()) {
            return Outcome.Failed(
                ErrorCode.MetadataFailed,
                "Output gained an unexpected audio track ($actualAudio)",
            )
        }

        val marker = Mp4Files.readXmpMarker(tempFile)
        if (marker != expectations.expectedMarker) {
            return Outcome.Failed(
                ErrorCode.MetadataFailed,
                "Embedded compression marker did not survive in the output",
            )
        }

        val timestamps = Mp4Files.readMvhdTimestamps(tempFile)
            ?: return Outcome.Failed(
                ErrorCode.MetadataFailed,
                "Output is missing its MP4 creation timestamps",
            )
        if (!closeEnoughSeconds(timestamps.creationMs, expectations.expectedCreationMs)) {
            return Outcome.Failed(ErrorCode.MetadataFailed, "Creation time was not preserved")
        }
        if (!closeEnoughSeconds(timestamps.modificationMs, expectations.expectedModificationMs)) {
            return Outcome.Failed(ErrorCode.MetadataFailed, "MP4 modification time was not preserved")
        }

        scanAllSamples(tempFile, expectations.expectedDurationMs)?.let { problem ->
            return Outcome.Failed(ErrorCode.VerifyFailed, problem)
        }
        decodeFrames(tempFile, info.durationMs, expectations.deepVerify)?.let { problem ->
            return Outcome.Failed(ErrorCode.VerifyFailed, problem)
        }
        return Outcome.Ok
    }

    /**
     * Walks every sample of every track end-to-end. Returns an error string on
     * the first unreadable sample, an early (truncated) track end, or no video
     * samples at all; null when the whole container scans.
     *
     * `MediaExtractor.getSampleSize()` only exists on API 28+, so older
     * releases use the track's max input size and grow the buffer if the
     * extractor refuses a sample that does not fit.
     */
    private fun scanAllSamples(file: File, expectedDurationMs: Long): String? {
        val trackCount = try {
            val probeExtractor = MediaExtractor()
            try {
                probeExtractor.setDataSource(file.absolutePath)
                probeExtractor.trackCount
            } finally {
                releaseQuietly(probeExtractor)
            }
        } catch (e: Exception) {
            return "Output container could not be opened: ${e.message ?: "unknown error"}"
        }
        if (trackCount <= 0) return "Output container has no tracks"

        var videoSamples = 0
        for (track in 0 until trackCount) {
            val extractor = MediaExtractor()
            try {
                extractor.setDataSource(file.absolutePath)
                val format = try {
                    extractor.getTrackFormat(track)
                } catch (_: Exception) {
                    null
                }
                val mime = try {
                    format?.getString(MediaFormat.KEY_MIME)?.lowercase().orEmpty()
                } catch (_: Exception) {
                    ""
                }
                val trackDurationUs = try {
                    if (format != null && format.containsKey(MediaFormat.KEY_DURATION)) {
                        format.getLong(MediaFormat.KEY_DURATION)
                    } else {
                        0L
                    }
                } catch (_: Exception) {
                    0L
                }
                val maxInputSize = try {
                    if (format != null && format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                        format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE)
                    } else {
                        0
                    }
                } catch (_: Exception) {
                    0
                }
                extractor.selectTrack(track)
                var capacity = max(DEFAULT_SAMPLE_BUFFER, maxInputSize).coerceAtMost(MAX_SAMPLE_BUFFER)
                var buffer = ByteBuffer.allocateDirect(capacity)
                var samples = 0
                var lastSampleTimeUs = -1L
                while (true) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        val size = try {
                            extractor.sampleSize
                        } catch (_: Exception) {
                            -1L
                        }
                        if (size > buffer.capacity() && size <= MAX_SAMPLE_BUFFER) {
                            capacity = max(size.toInt(), capacity)
                            buffer = ByteBuffer.allocateDirect(capacity)
                        }
                    }
                    val sampleTimeUs = try {
                        extractor.sampleTime
                    } catch (_: Exception) {
                        -1L
                    }
                    val read = try {
                        extractor.readSampleData(buffer, 0)
                    } catch (e: Exception) {
                        // A sample larger than the buffer can surface as an
                        // exception on API 26-27; grow and retry a few times.
                        if (capacity < MAX_SAMPLE_BUFFER) {
                            capacity = (capacity * 4).coerceAtMost(MAX_SAMPLE_BUFFER)
                            buffer = ByteBuffer.allocateDirect(capacity)
                            try {
                                extractor.readSampleData(buffer, 0)
                            } catch (retry: Exception) {
                                return "Sample could not be read in track $track: " +
                                    (retry.message ?: e.message ?: "unknown error")
                            }
                        } else {
                            return "Sample could not be read in track $track: " +
                                (e.message ?: "unknown error")
                        }
                    }
                    if (read < 0) break
                    samples++
                    if (sampleTimeUs >= 0L) lastSampleTimeUs = max(lastSampleTimeUs, sampleTimeUs)
                    if (mime.startsWith("video/")) videoSamples++
                    val advanced = try {
                        extractor.advance()
                    } catch (e: Exception) {
                        return "Container scan stopped mid-file in track $track: " +
                            (e.message ?: "unknown error")
                    }
                    if (!advanced) break
                }

                val isMediaTrack = mime.startsWith("video/") || mime.startsWith("audio/")
                if (isMediaTrack && samples <= 0) {
                    return "Output track $track has no readable samples"
                }
                val durationUs = when {
                    trackDurationUs > 0L -> trackDurationUs
                    mime.startsWith("video/") && expectedDurationMs > 0L -> expectedDurationMs * 1000L
                    else -> 0L
                }
                if (durationUs > 0L && lastSampleTimeUs >= 0L) {
                    // The last sample ends one frame after its timestamp, so
                    // allow a small tolerance rather than demanding exact end.
                    val toleranceUs = max(MIN_END_TOLERANCE_US, durationUs / 50L)
                    if (lastSampleTimeUs + toleranceUs < durationUs) {
                        return "Output track $track ends early " +
                            "(${lastSampleTimeUs / 1000} ms of ${durationUs / 1000} ms); " +
                            "file may be truncated"
                    }
                }
            } catch (e: Exception) {
                return "Container scan failed: ${e.message ?: "unknown error"}"
            } finally {
                releaseQuietly(extractor)
            }
        }
        if (videoSamples <= 0) return "Output video track has no readable samples"
        return null
    }

    private fun decodeFrames(file: File, durationMs: Long, deep: Boolean): String? {
        val durationUs = max(0L, durationMs * 1000L)
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(file.absolutePath)
            for (fraction in VideoVerifyPolicy.frameFractions(deep)) {
                val timeUs = when {
                    fraction <= 0.0 -> 0L
                    fraction >= 1.0 -> max(0L, durationUs - 1L)
                    else -> (durationUs * fraction).toLong().coerceIn(0L, max(0L, durationUs - 1L))
                }
                val bitmap: Bitmap? = try {
                    retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST)
                } catch (e: Exception) {
                    return "Frame at ${timeUs / 1000} ms could not be decoded: " +
                        (e.message ?: "unknown error")
                } catch (_: OutOfMemoryError) {
                    return "Out of memory decoding a verification frame"
                }
                if (bitmap == null) {
                    return "Frame at ${timeUs / 1000} ms was empty"
                }
                if (bitmap.width <= 0 || bitmap.height <= 0) {
                    bitmap.recycle()
                    return "Frame at ${timeUs / 1000} ms had no pixels"
                }
                bitmap.recycle()
            }
            return null
        } catch (e: Exception) {
            return "Output video frames could not be decoded: ${e.message ?: "unknown error"}"
        } catch (_: OutOfMemoryError) {
            return "Out of memory decoding output video"
        } finally {
            try {
                retriever.release()
            } catch (_: Exception) {
                // Best effort.
            }
        }
    }

    private fun closeEnoughSeconds(actualMs: Long, expectedMs: Long): Boolean {
        if (expectedMs <= 0L) return true
        return abs(actualMs - expectedMs) <= 2_000L
    }

    private fun releaseQuietly(extractor: MediaExtractor) {
        try {
            extractor.release()
        } catch (_: Exception) {
            // Best effort.
        }
    }

    private companion object {
        const val DEFAULT_SAMPLE_BUFFER = 256 * 1024
        const val MAX_SAMPLE_BUFFER = 16 * 1024 * 1024
        const val MIN_END_TOLERANCE_US = 250_000L
    }
}
