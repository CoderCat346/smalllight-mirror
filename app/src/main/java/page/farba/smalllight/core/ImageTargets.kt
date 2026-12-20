package page.farba.smalllight.core

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** What the image engine should produce for one source file. */
data class ImageEncoding(
    val width: Int,
    val height: Int,
    val quality: Int,
    val lossless: Boolean,
    val outputMimeType: String = "image/webp",
)

sealed interface ImageTargetDecision {
    data class Encode(val encoding: ImageEncoding) : ImageTargetDecision
    data class Skip(val reason: SkipReason) : ImageTargetDecision
}

/**
 * Pure rules for deciding whether an image can be re-encoded here and at what
 * size/quality. Shared by the estimator (preview) and the engine (actual work)
 * so the preview cannot promise a codec the device cannot encode.
 */
object ImageTargets {

    private val LOSSY_CAPABLE_MIMES = setOf(
        "image/jpeg",
        "image/jpg",
        "image/webp",
    )

    private val HEIC_MIMES = setOf("image/heic", "image/heif")
    private val AVIF_MIMES = setOf("image/avif")
    const val OUTPUT_EXTENSION = "webp"

    fun isSupportedMime(mime: String, policy: Policy): Boolean {
        val normalized = mime.lowercase()
        return when {
            normalized in LOSSY_CAPABLE_MIMES -> true
            normalized == "image/png" -> policy.canEncodeLosslessWebp
            normalized in HEIC_MIMES -> policy.canDecodeHeic
            normalized in AVIF_MIMES -> policy.canDecodeAvif
            else -> false
        }
    }

    fun plan(
        sourceWidth: Int,
        sourceHeight: Int,
        sourceMime: String,
        policy: Policy,
    ): ImageTargetDecision {
        if (!isSupportedMime(sourceMime, policy)) {
            return ImageTargetDecision.Skip(SkipReason.UnsupportedFormat)
        }
        if (sourceWidth <= 0 || sourceHeight <= 0) {
            return ImageTargetDecision.Skip(SkipReason.UnknownDimensions)
       }
        val longSide = max(sourceWidth, sourceHeight)
        val scale = min(1.0, policy.maxImageDimension.toDouble() / longSide.toDouble())
        val width = (sourceWidth * scale).roundToInt().coerceAtLeast(1)
        val height = (sourceHeight * scale).roundToInt().coerceAtLeast(1)
        val lossless = sourceMime.lowercase() == "image/png"
        val quality = if (lossless) 100 else policy.imageQuality
        return ImageTargetDecision.Encode(
            ImageEncoding(
                width = width,
                height = height,
                quality = quality,
                lossless = lossless,
            ),
        )
    }

    /** `photo.JPG` → `photo.webp`; already `.webp` (any case) stays with a canonical lowercase extension. */
    fun outputName(displayName: String): String {
        val dot = displayName.lastIndexOf('.')
        val base = if (dot > 0) displayName.substring(0, dot) else displayName
        return "$base.$OUTPUT_EXTENSION"
    }
}
