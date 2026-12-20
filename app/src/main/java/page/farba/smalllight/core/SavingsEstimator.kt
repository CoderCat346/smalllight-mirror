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
            MediaKind.Pdf -> Decision.EstimatePending
        }
    }

    private fun estimateImage(candidate: MediaCandidate, policy: Policy): Decision {
        val mime = candidate.mimeType.lowercase()
        val supported = when (mime) {
            "image/jpeg", "image/jpg", "image/webp" -> true
            "image/png" -> policy.canEncodeLosslessWebp
            "image/heic", "image/heif" -> policy.canDecodeHeic
            "image/avif" -> policy.canDecodeAvif
            else -> false
        }
        if (!supported) return Decision.Skip(SkipReason.UnsupportedFormat)

        if (candidate.width <= 0 || candidate.height <= 0) {
            return Decision.Skip(SkipReason.UnknownDimensions)
        }

        val longSide = max(candidate.width, candidate.height)
        val scale = min(1.0, policy.maxImageDimension.toDouble() / longSide)
        val outWidth = (candidate.width * scale).roundToInt().coerceAtLeast(1)
        val outHeight = (candidate.height * scale).roundToInt().coerceAtLeast(1)

        // PNG/WebP sources become lossy WebP like photos; PNG keeps lossless
        // WebP only when the platform can encode it, which is handled above.
        val after = estimateImageBytes(outWidth, outHeight, policy.imageQuality)
        return decide(candidate.sizeBytes, after, policy)
    }

    /**
     * Approximate WebP size for an image of [width] x [height] at quality
     * 50–100. Exponential in quality: every 10 points costs roughly 65 % more
     * bytes, which matches the shape of WebP's rate/quality curve.
     */
    fun estimateImageBytes(width: Int, height: Int, quality: Int): Long {
        val pixels = width.toDouble() * height.toDouble()
        val bitsPerPixel = 0.20 * exp(0.052 * (quality - 50))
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
