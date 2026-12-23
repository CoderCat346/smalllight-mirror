package page.farba.smalllight.core

/**
 * Sampling rules for video verification (ADR 0005, 0017). Every output is
 * scanned end-to-end and has its first/last frame decoded; a deterministic
 * sample of videos per run also gets deep verification (N frames spread
 * through the file), and HEVC outputs are always deep-verified because
 * hardware HEVC encoders vary the most between vendors.
 */
object VideoVerifyPolicy {

    /** Frames decoded across the file during deep verification (including ends). */
    const val DEEP_FRAME_COUNT = 5

    /** Every Nth video in a run is deep-verified, starting with the first. */
    const val DEEP_SAMPLE_INTERVAL = 5

    /** True when this video should get the expensive spread-frame decode. */
    fun needsDeepVerification(videoOrdinal: Int, codec: VideoCodec): Boolean {
        if (codec == VideoCodec.HEVC) return true
        val index = videoOrdinal.coerceAtLeast(0)
        return index % DEEP_SAMPLE_INTERVAL == 0
    }

    /**
     * Fractional positions through the file to decode. Basic verification
     * checks the first and last frames; deep verification adds evenly spaced
     * frames in between.
     */
    fun frameFractions(deep: Boolean): List<Double> {
        if (!deep) return listOf(0.0, 1.0)
        return (0 until DEEP_FRAME_COUNT).map { index ->
            index.toDouble() / (DEEP_FRAME_COUNT - 1).toDouble()
        }
    }
}
