package page.farba.smalllight.engine

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.os.Build
import androidx.exifinterface.media.ExifInterface
import page.farba.smalllight.core.CompressionMarker
import page.farba.smalllight.core.ErrorCode
import page.farba.smalllight.core.ImageEncoding
import page.farba.smalllight.core.ImageTargetDecision
import page.farba.smalllight.core.ImageTargets
import page.farba.smalllight.core.Policy
import page.farba.smalllight.core.SkipReason
import java.io.File
import java.io.FileOutputStream

/**
 * Encodes one image to a WebP temp file using platform codecs (ADR 0002):
 * decode bounds → subsample decode → apply EXIF orientation → scale to the
 * policy target → WebP → fsync.
 *
 * It does not verify, copy metadata or rename — those are separate steps so
 * each can fail independently and the original stays untouched until the end
 * of the pipeline (ADR 0005).
 */
class ImageEngine {

    sealed interface Outcome {
        data class Encoded(
            val encoding: ImageEncoding,
            val sourceBytes: Long,
            val outputBytes: Long,
            val marker: String,
        ) : Outcome

        data class Skipped(val code: ErrorCode, val message: String) : Outcome
        data class Failed(val code: ErrorCode, val message: String) : Outcome
    }

    fun encode(
        source: File,
        tempFile: File,
        policy: Policy,
        declaredMime: String? = null,
    ): Outcome {
        if (!source.isFile || source.length() <= 0L) {
            return Outcome.Failed(ErrorCode.MissingSource, "Source file is missing or empty")
        }
        if (tempFile.exists()) tempFile.delete()

        val sourceBytes = source.length()

        // Idempotency layer 2: an embedded marker from this exact policy
        // means the file was already produced by us (ADR 0003).
        val existingMarker = readMarker(source)
        if (existingMarker != null && CompressionMarker.matchesPolicy(existingMarker, policy.policyId)) {
            return Outcome.Skipped(ErrorCode.AlreadyCompressed, "Already compressed with this policy")
        }

        val exif: ExifInterface? = try {
            ExifInterface(source.absolutePath)
        } catch (_: Exception) {
            null
        }

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        try {
            BitmapFactory.decodeFile(source.absolutePath, bounds)
        } catch (e: OutOfMemoryError) {
            return Outcome.Failed(ErrorCode.DecodeFailed, "Out of memory reading image header")
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            return Outcome.Failed(ErrorCode.DecodeFailed, "Not a decodable image")
        }

        val actualMime = bounds.outMimeType?.takeIf { it.isNotBlank() }
            ?: declaredMime?.takeIf { it.isNotBlank() }
            ?: ""
        val orientation = exif?.getAttributeInt(
            ExifInterface.TAG_ORIENTATION,
            ExifInterface.ORIENTATION_NORMAL,
        ) ?: ExifInterface.ORIENTATION_NORMAL
        val swapsSides = orientation == ExifInterface.ORIENTATION_ROTATE_90 ||
            orientation == ExifInterface.ORIENTATION_ROTATE_270 ||
            orientation == ExifInterface.ORIENTATION_TRANSPOSE ||
            orientation == ExifInterface.ORIENTATION_TRANSVERSE
        val orientedWidth = if (swapsSides) bounds.outHeight else bounds.outWidth
        val orientedHeight = if (swapsSides) bounds.outWidth else bounds.outHeight

        val target = ImageTargets.plan(orientedWidth, orientedHeight, actualMime, policy)
        val encoding = when (target) {
            is ImageTargetDecision.Skip -> {
                val code = if (target.reason == SkipReason.UnsupportedFormat) {
                    ErrorCode.UnsupportedFormat
                } else {
                    ErrorCode.DecodeFailed
                }
                return Outcome.Skipped(code, "Unsupported image (${target.reason})")
            }

            is ImageTargetDecision.Encode -> target.encoding
        }

        val neededRawWidth = if (swapsSides) encoding.height else encoding.width
        val neededRawHeight = if (swapsSides) encoding.width else encoding.height
        val sample = sampleSize(bounds.outWidth, bounds.outHeight, neededRawWidth, neededRawHeight)
        val decodeOptions = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }

        var working: Bitmap? = null
        try {
            working = BitmapFactory.decodeFile(source.absolutePath, decodeOptions)
                ?: return Outcome.Failed(ErrorCode.DecodeFailed, "Decoder returned no pixels")

            val oriented = applyOrientation(working, orientation)
            if (oriented !== working) {
                working.recycle()
                working = oriented
            }

            if (working.width != encoding.width || working.height != encoding.height) {
                val scaled = Bitmap.createScaledBitmap(working, encoding.width, encoding.height, true)
                if (scaled !== working) {
                    working.recycle()
                    working = scaled
                }
            }

            val format = compressFormat(encoding.lossless)
                ?: return Outcome.Failed(ErrorCode.UnsupportedFormat, "Lossless WebP needs Android 11+")

            tempFile.parentFile?.let { if (!it.exists()) it.mkdirs() }
            val bitmapToEncode: Bitmap = working
            val compressed = FileOutputStream(tempFile).use { output ->
                val ok = bitmapToEncode.compress(format, encoding.quality, output)
                if (ok) {
                    output.flush()
                    output.fd.sync()
                }
                ok
            }
            if (!compressed || !tempFile.isFile || tempFile.length() <= 0L) {
                tempFile.delete()
                return Outcome.Failed(ErrorCode.EncodeFailed, "WebP encoder returned no data")
            }
            val marker = CompressionMarker.encode(sourceBytes, policy.policyId)
            return Outcome.Encoded(
                encoding = encoding,
                sourceBytes = sourceBytes,
                outputBytes = tempFile.length(),
                marker = marker,
            )
        } catch (e: OutOfMemoryError) {
            tempFile.delete()
            return Outcome.Failed(ErrorCode.EncodeFailed, "Out of memory while encoding")
        } catch (e: Exception) {
            tempFile.delete()
            return Outcome.Failed(ErrorCode.EncodeFailed, e.message ?: "Encode failed")
        } finally {
            working?.recycle()
        }
    }

    private fun readMarker(file: File): String? {
        val exif = try {
            ExifInterface(file.absolutePath)
        } catch (_: Exception) {
            return null
        }
        val fromXmp = CompressionMarker.extractFromXmp(exif.getAttribute(ExifInterface.TAG_XMP))
        if (fromXmp != null) return fromXmp
        val userComment = exif.getAttribute(ExifInterface.TAG_USER_COMMENT)
        return CompressionMarker.parse(userComment)?.let {
            CompressionMarker.encode(it.originalBytes, it.policyId)
        }
    }

    private fun sampleSize(rawWidth: Int, rawHeight: Int, neededWidth: Int, neededHeight: Int): Int {
        var sample = 1
        while (sample < 64 &&
            rawWidth / (sample * 2) >= neededWidth &&
            rawHeight / (sample * 2) >= neededHeight
        ) {
            sample *= 2
        }
        return sample
    }

    private fun applyOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
        if (orientation == ExifInterface.ORIENTATION_NORMAL ||
            orientation == ExifInterface.ORIENTATION_UNDEFINED
        ) {
            return bitmap
        }
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> {
                matrix.setRotate(180f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.setRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.setRotate(-90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(-90f)
            else -> return bitmap
        }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }

    private fun compressFormat(lossless: Boolean): Bitmap.CompressFormat? {
        if (lossless) {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Bitmap.CompressFormat.WEBP_LOSSLESS
            } else {
                null
            }
        }
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Bitmap.CompressFormat.WEBP_LOSSY
        } else {
            @Suppress("DEPRECATION")
            Bitmap.CompressFormat.WEBP
        }
    }
}
