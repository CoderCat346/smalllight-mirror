package page.farba.smalllight.engine

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import page.farba.smalllight.core.ErrorCode
import page.farba.smalllight.core.ImageEncoding
import java.io.File

/**
 * Post-encode verification (ADR 0005): the temp file must decode fully, have
 * exactly the planned dimensions, and be at least `minSavingsRatio` smaller
 * than the source. A failure here deletes the temp and leaves the original.
 */
class ImageVerifier {

    sealed interface Outcome {
        data object Ok : Outcome
        data class Failed(val code: ErrorCode, val message: String) : Outcome
    }

    fun verify(
        sourceBytes: Long,
        tempFile: File,
        encoding: ImageEncoding,
        minSavingsRatio: Double,
    ): Outcome {
        if (!tempFile.isFile) {
            return Outcome.Failed(ErrorCode.VerifyFailed, "Encoded file is missing")
        }
        val outputBytes = tempFile.length()
        if (outputBytes <= 0L) {
            return Outcome.Failed(ErrorCode.VerifyFailed, "Encoded file is empty")
        }
        if (sourceBytes > 0L) {
            val savingsRatio = (sourceBytes - outputBytes).toDouble() / sourceBytes.toDouble()
            if (savingsRatio < minSavingsRatio) {
                return Outcome.Failed(
                    ErrorCode.NoSavings,
                    "Only ${"%.1f".format(savingsRatio * 100)}% smaller (needs ${"%.0f".format(minSavingsRatio * 100)}%)",
                )
            }
        }

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        try {
            BitmapFactory.decodeFile(tempFile.absolutePath, bounds)
        } catch (e: OutOfMemoryError) {
            return Outcome.Failed(ErrorCode.VerifyFailed, "Out of memory reading output header")
        }
        if (bounds.outWidth != encoding.width || bounds.outHeight != encoding.height) {
            return Outcome.Failed(
                ErrorCode.VerifyFailed,
                "Output is ${bounds.outWidth}x${bounds.outHeight}, expected ${encoding.width}x${encoding.height}",
            )
        }

        var decoded: Bitmap? = null
        try {
            decoded = BitmapFactory.decodeFile(tempFile.absolutePath)
                ?: return Outcome.Failed(ErrorCode.VerifyFailed, "Output did not decode")
            if (decoded.width != encoding.width || decoded.height != encoding.height) {
                return Outcome.Failed(ErrorCode.VerifyFailed, "Decoded dimensions differ from header")
            }
            return Outcome.Ok
        } catch (e: OutOfMemoryError) {
            return Outcome.Failed(ErrorCode.VerifyFailed, "Out of memory decoding output")
        } catch (e: Exception) {
            return Outcome.Failed(ErrorCode.VerifyFailed, e.message ?: "Output failed to decode")
        } finally {
            decoded?.recycle()
        }
    }
}
