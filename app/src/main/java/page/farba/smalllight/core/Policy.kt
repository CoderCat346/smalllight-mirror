package page.farba.smalllight.core

enum class VideoCodec {
    H264,
    HEVC,
}

/**
 * All the knobs that decide what the planner is willing to compress and what
 * the estimator predicts. Immutable; `Advanced` will eventually build a
 * custom copy, `Policy.forMode` gives the two product presets plus the
 * capabilities that depend on the Android version.
 */
data class Policy(
    val mode: CompressionMode,
    val imageQuality: Int,
    val maxImageDimension: Int,
    val videoCodec: VideoCodec,
    val maxVideoLongSide: Int,
    /** Target bits per pixel per frame at the capped resolution. */
    val videoBitsPerPixel: Double,
    val assumedFps: Int = 30,
    /** Bytes per second of audio kept alongside the video (AAC 128 kbps). */
    val audioBytesPerSecond: Long = 16_000L,
    /** A file must shrink by at least this fraction to be worth touching. */
    val minSavingsRatio: Double = 0.10,
    val minFileBytes: Long = 512L * 1024L,
    val canDecodeHeic: Boolean = true,
    val canDecodeAvif: Boolean = true,
    val canEncodeLosslessWebp: Boolean = true,
) {
    /**
     * Stable identifier written into the embedded marker (ADR 0003). Any knob
     * that changes the output bytes must appear here so a marker from an
     * older/different policy is never mistaken for the current one.
     */
    val policyId: String
        get() = "${mode.name.lowercase()}:q$imageQuality:d$maxImageDimension:" +
            "${videoCodec.name}:v$maxVideoLongSide:b$videoBitsPerPixel:" +
            "f$assumedFps:a$audioBytesPerSecond:m$minSavingsRatio:s$minFileBytes"

    companion object {
        /**
         * Space saver: what you cannot see at normal viewing distance on a phone.
         * Same 1080p-class video frame, sensible bitrate; images kept large enough
         * to survive pinch-zoom and cropping.
         */
        val spaceSaver = Policy(
            mode = CompressionMode.SpaceSaver,
            imageQuality = 80,
            maxImageDimension = 2560,
            videoCodec = VideoCodec.H264,
            maxVideoLongSide = 1920,
            videoBitsPerPixel = 0.09,
            canDecodeHeic = true,
            canDecodeAvif = true,
            canEncodeLosslessWebp = true,
        )

        /**
         * Super saver: visible quality loss is accepted. 720p-class video at a
         * YouTube-like bitrate, photos capped at a size that still fills a phone
         * screen but softens when zoomed. The UI warns before selecting it.
         */
        val superSaver = Policy(
            mode = CompressionMode.SuperSaver,
            imageQuality = 60,
            maxImageDimension = 1600,
            videoCodec = VideoCodec.H264,
            maxVideoLongSide = 1280,
            videoBitsPerPixel = 0.055,
            canDecodeHeic = true,
            canDecodeAvif = true,
            canEncodeLosslessWebp = true,
        )

        /** HEVC encodes roughly 28 % more efficiently than H.264 at equal quality. */
        const val HEVC_EFFICIENCY_FACTOR = 0.72

        /**
         * Preset for [mode], with capabilities narrowed to what [sdkInt] can
         * decode/encode. Files the device cannot handle are skipped, not failed.
         */
        fun forMode(mode: CompressionMode, sdkInt: Int): Policy {
            val base = when (mode) {
                CompressionMode.SpaceSaver -> spaceSaver
                CompressionMode.SuperSaver -> superSaver
            }
            return base.copy(
                canDecodeHeic = sdkInt >= 28,
                canDecodeAvif = sdkInt >= 31,
                canEncodeLosslessWebp = sdkInt >= 30,
            )
        }

    }
}

/** Helper exposed without the companion receiver for call sites that only have a [Policy]. */
val Policy.effectiveVideoBitsPerPixel: Double
    get() = videoBitsPerPixel * if (videoCodec == VideoCodec.HEVC) Policy.HEVC_EFFICIENCY_FACTOR else 1.0
