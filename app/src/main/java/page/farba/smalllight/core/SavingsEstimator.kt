package page.farba.smalllight.core

import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Predicts what a file would weigh after compression, without compressing it.
 *
 * These are *estimates for the preview*, deliberately simple and monotonic:
 * more quality or more pixels must never predict a smaller file. They are
 * calibrated against published codec behaviour, not measured output yet; once
 * the engines exist, the fixtures in `tests/fixtures` are the calibration set
 * and any change here must keep the estimator tests meaningful.
 */
class SavingsEstimator {

    fun estimate(candidate: MediaCandidate, policy: Policy): Decision {
        if (candidate.sizeBytes < policy.minFileBytes) {
            return Decision.Skip(SkipReason.TooSmall)
        }
        return when (candidate.kind) {
            MediaKind.Image -> estimateImage(candidate, policy)
            MediaKind.Video -> estimateVideo(candidate, policy)
            MediaKind.Pdf -> estimatePdf(candidate, policy)
        }
    }

    /**
     * PDFs can only shrink where embedded raster images dominate (ADR 0012).
     * The preview cannot cheaply know that split, so it predicts a flat
     * reduction by mode — deliberately below what scans usually reach — and
     * the run reports the measured result. Text-only PDFs come back as
     * `no_savings` rather than a fake win.
     */
    private fun estimatePdf(candidate: MediaCandidate, policy: Policy): Decision {
        if (candidate.mimeType.lowercase() != PDF_MIME) {
            return Decision.Skip(SkipReason.UnsupportedFormat)
        }
        val predictedReduction = when (policy.mode) {
            CompressionMode.SpaceSaver -> PDF_REDUCTION_SPACE
            CompressionMode.SuperSaver -> PDF_REDUCTION_SUPER
        }
        val after = (candidate.sizeBytes * (1.0 - predictedReduction)).toLong()
        return decide(candidate.sizeBytes, after, policy)
    }

    private fun estimateImage(candidate: MediaCandidate, policy: Policy): Decision {
        if (!ImageTargets.isSupportedMime(candidate.mimeType, policy)) {
            return Decision.Skip(SkipReason.UnsupportedFormat)
        }
        if (candidate.width <= 0 || candidate.height <= 0) {
            return Decision.Skip(SkipReason.UnknownDimensions)
        }
        val target = ImageTargets.plan(candidate.width, candidate.height, candidate.mimeType, policy)
        return when (target) {
            is ImageTargetDecision.Skip -> Decision.Skip(target.reason)
            is ImageTargetDecision.Encode -> {
                val encoding = target.encoding
                val after = estimateImageBytes(
                    encoding.width,
                    encoding.height,
                    encoding.quality,
                    lossless = encoding.lossless,
                )
                decide(candidate.sizeBytes, after, policy)
            }
        }
    }

    /**
     * Approximate WebP size for an image of [width] x [height] at quality
     * 50–100. Lossy sizes are exponential in quality: every 10 points costs
     * roughly 65 % more bytes, which matches the shape of WebP's rate/quality
     * curve. Lossless output is predicted at a flat, deliberately
     * conservative bits-per-pixel instead of the lossy curve.
     */
    fun estimateImageBytes(
        width: Int,
        height: Int,
        quality: Int,
        lossless: Boolean = false,
    ): Long {
        val pixels = width.toDouble() * height.toDouble()
        val bitsPerPixel = if (lossless) {
            LOSSLESS_BITS_PER_PIXEL
        } else {
            0.20 * exp(0.052 * (quality - 50))
        }
        return (pixels * bitsPerPixel / 8.0).toLong() + 2_048L
    }

    private fun estimateVideo(candidate: MediaCandidate, policy: Policy): Decision {
        val mime = candidate.mimeType.lowercase()
        if (mime !in SUPPORTED_VIDEO_MIMES) {
            return Decision.Skip(SkipReason.UnsupportedFormat)
        }
        if (candidate.width <= 0 || candidate.height <= 0) {
            return Decision.Skip(SkipReason.UnknownDimensions)
        }
        if (candidate.durationMs <= 0L) {
            return Decision.Skip(SkipReason.UnknownDuration)
        }

        val durationSec = candidate.durationMs / 1000.0
        val (outWidth, outHeight) = targetVideoSize(candidate.width, candidate.height, policy.maxVideoLongSide)

        // Audio is passed through when the output container allows it; budget
        // AAC 128 kbps as the conservative case. Container overhead is tiny.
        val videoBitsPerSecond = outWidth.toDouble() * outHeight * policy.assumedFps * policy.effectiveVideoBitsPerPixel
        val after = (
            videoBitsPerSecond * durationSec / 8.0 +
                policy.audioBytesPerSecond * durationSec +
                8_192.0
            ).toLong()

        return decide(candidate.sizeBytes, after, policy)
    }

    /** Longest side capped at [maxLongSide], never upscaling, dimensions kept even (rounding down). */
    fun targetVideoSize(width: Int, height: Int, maxLongSide: Int): Pair<Int, Int> {
        val longSide = max(width, height)
        val scale = min(1.0, maxLongSide.toDouble() / longSide)
        fun even(value: Int): Int = (value.coerceAtLeast(2) / 2) * 2
        return even((width * scale).roundToInt()) to even((height * scale).roundToInt())
    }

    private fun decide(sourceBytes: Long, afterBytes: Long, policy: Policy): Decision {
        val saved = sourceBytes - afterBytes
        if (saved <= 0L || saved.toDouble() / sourceBytes.toDouble() < policy.minSavingsRatio) {
            return Decision.Skip(SkipReason.AlreadyEfficient)
        }
        return Decision.Compress(estimatedBytesAfter = afterBytes)
    }

    private companion object {
        const val LOSSLESS_BITS_PER_PIXEL = 1.2
        const val PDF_MIME = "application/pdf"
        const val PDF_REDUCTION_SPACE = 0.15
        const val PDF_REDUCTION_SUPER = 0.30

        val SUPPORTED_VIDEO_MIMES = setOf(
            "video/mp4",
            "video/quicktime",
            "video/webm",
            "video/x-matroska",
            "video/3gpp",
            "video/3gpp2",
        )
    }
}
