package page.farba.smalllight.core

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure video output rules shared by the estimator, the planner preview, the
 * Media3 pipeline and the verifier. Kept free of Android imports so the caps
 * and container/audio choices can be tested on the JVM (ADR 0002, 0005).
 */
object VideoTargets {

    const val OUTPUT_EXTENSION = "mp4"
    const val OUTPUT_MIME = "video/mp4"
    const val H264_MIME = "video/avc"
    const val HEVC_MIME = "video/hevc"
    const val AAC_MIME = "audio/mp4a-latm"
    const val AUDIO_BITRATE = 128_000
    const val MIN_VIDEO_BITRATE = 150_000
    const val MAX_VIDEO_BITRATE = 80_000_000

    val SUPPORTED_INPUT_MIMES: Set<String> = setOf(
        "video/mp4",
        "video/quicktime",
        "video/webm",
        "video/x-matroska",
        "video/3gpp",
        "video/3gpp2",
    )

    /**
     * Audio codecs an MP4 muxer can carry without re-encoding. Matches
     * Media3's MP4 audio sample support; anything else falls back to AAC.
     */
    val MP4_AUDIO_MIMES: Set<String> = setOf(
        AAC_MIME,
        "audio/3gpp",
        "audio/amr-wb",
        "audio/opus",
        "audio/vorbis",
        "audio/raw",
        "audio/iamf",
    )

    enum class AudioAction {
        None,
        Copy,
        TranscodeAac,
    }

    data class Target(
        /** Display dimensions after rotation, capped and rounded down to even. */
        val width: Int,
        val height: Int,
        val bitrate: Int,
        val frameRate: Int,
    )

    fun outputVideoMime(codec: VideoCodec): String = when (codec) {
        VideoCodec.H264 -> H264_MIME
        VideoCodec.HEVC -> HEVC_MIME
    }

    /**
     * Caps the display long side, never upscales, keeps dimensions even, caps
     * the frame rate and derives a bitrate from pixels × fps × effective bpp.
     */
    fun plan(
        displayWidth: Int,
        displayHeight: Int,
        policy: Policy,
        sourceFps: Float = policy.assumedFps.toFloat(),
    ): Target {
        val safeWidth = displayWidth.coerceAtLeast(2)
        val safeHeight = displayHeight.coerceAtLeast(2)
        val (width, height) = SavingsEstimator().targetVideoSize(
            safeWidth,
            safeHeight,
            policy.maxVideoLongSide,
        )
        val fps = if (sourceFps.isFinite() && sourceFps > 0f) {
            sourceFps.coerceAtLeast(1f)
        } else {
            policy.assumedFps.toFloat()
        }
        val cappedFps = min(policy.assumedFps, fps.roundToInt().coerceAtLeast(1))
        val bits = width.toDouble() * height.toDouble() * cappedFps *
            policy.effectiveVideoBitsPerPixel
        val bitrate = bits.roundToInt().coerceIn(MIN_VIDEO_BITRATE, MAX_VIDEO_BITRATE)
        return Target(width = width, height = height, bitrate = bitrate, frameRate = cappedFps)
    }

    /** Audio is copied when MP4 can carry the source codec; otherwise AAC. */
    fun audioAction(inputAudioMime: String?): AudioAction {
        val mime = inputAudioMime?.trim()?.lowercase().orEmpty()
        if (mime.isEmpty()) return AudioAction.None
        return if (mime in MP4_AUDIO_MIMES) AudioAction.Copy else AudioAction.TranscodeAac
    }

    /**
     * True when the output MP4 container cannot keep the source extension.
     * MP4/M4V already carry the output container and never get renamed
     * (ADR 0005). The extension is the filename contract; a stale MIME type
     * must not hide a container change.
     */
    fun changesContainer(path: String): Boolean {
        val extension = path.substringAfterLast('/').substringAfterLast('.', "").lowercase()
        return extension !in setOf("mp4", "m4v")
    }

    /** Same path for MP4 inputs; a collision-safe `.mp4` target otherwise. */
    fun targetPathForVideo(
        sourcePath: String,
        exists: (String) -> Boolean,
    ): String {
        if (!changesContainer(sourcePath)) return sourcePath
        val desired = PathPolicy.replaceExtension(sourcePath, OUTPUT_EXTENSION)
        if (desired == sourcePath || !exists(desired)) return desired
        val dir = PathPolicy.directoryOf(sourcePath)
        val desiredName = PathPolicy.fileNameOf(desired)
        val base = desiredName.removeSuffix(".$OUTPUT_EXTENSION")
        var n = 1
        while (true) {
            val name = "$base-$n.$OUTPUT_EXTENSION"
            val candidate = if (dir.isEmpty()) name else "$dir/$name"
            if (!exists(candidate)) return candidate
            n++
        }
    }

    /**
     * The new filename shown in the preview when the container changes.
     * [exists] lets the caller mirror the collision-safe suffix the run will
     * choose; leaving it empty shows the plain `.mp4` name.
     */
    fun previewTargetName(
        sourcePath: String,
        exists: (String) -> Boolean = { false },
    ): String {
        if (!changesContainer(sourcePath)) return PathPolicy.fileNameOf(sourcePath)
        return PathPolicy.fileNameOf(targetPathForVideo(sourcePath, exists))
    }

    /** Normalises a rotation hint into 0/90/180/270. */
    fun normalizedRotation(degrees: Int): Int {
        val rounded = ((degrees % 360) + 360) % 360
        return ((rounded + 45) / 90 * 90) % 360
    }

    /** Swaps width/height for quarter turns so comparisons use displayed size. */
    fun displaySize(encodedWidth: Int, encodedHeight: Int, rotationDegrees: Int): Pair<Int, Int> =
        if (normalizedRotation(rotationDegrees) % 180 == 90) {
            encodedHeight to encodedWidth
        } else {
            encodedWidth to encodedHeight
        }

    /** Shrinks by at least the policy fraction; strict greater-than-zero too. */
    fun meetsSavings(sourceBytes: Long, outputBytes: Long, minRatio: Double): Boolean {
        if (sourceBytes <= 0L || outputBytes <= 0L || outputBytes >= sourceBytes) return false
        val saved = sourceBytes - outputBytes
        return saved.toDouble() / sourceBytes.toDouble() >= minRatio
    }

    /** Tolerance for ADR 0005's "duration within 1%" check. */
    fun durationWithinOnePercent(expectedMs: Long, actualMs: Long): Boolean {
        if (expectedMs <= 0L) return true
        if (actualMs <= 0L) return false
        return kotlin.math.abs(expectedMs - actualMs).toDouble() / expectedMs.toDouble() <= 0.01
    }

    /** Keeps verifier's "long side" checks aligned with even rounding. */
    fun maxLongSide(width: Int, height: Int): Int = max(width, height)
}
