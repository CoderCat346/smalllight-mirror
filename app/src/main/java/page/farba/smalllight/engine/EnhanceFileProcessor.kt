package page.farba.smalllight.engine

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.os.Environment
import androidx.exifinterface.media.ExifInterface
import page.farba.smalllight.core.EnhanceSpec
import page.farba.smalllight.core.ErrorCode
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

/**
 * Big Light pipeline for one picked photo (ADR 0013):
 *
 * decode (orientation baked in) → enhance on-device → encode JPEG at high
 * quality → copy EXIF → fsync → rename to `Pictures/Small Light/…`.
 *
 * The source is only read. A failure removes the temp and leaves nothing else
 * behind; the original is never at risk.
 */
class EnhanceFileProcessor(
    private val engine: EnhanceEngine,
    private val outputDir: File = File(
        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
        EnhanceSpec.OUTPUT_DIR_NAME,
    ),
) {
    sealed interface Result {
        data class Enhanced(
            val output: File,
            val sourceBytes: Long,
            val outputBytes: Long,
            val width: Int,
            val height: Int,
        ) : Result

        data class Failed(val code: ErrorCode, val message: String) : Result
        data object Cancelled : Result
    }

    fun process(
        sourceFile: File,
        displayName: String,
        isCancelled: () -> Boolean = { false },
    ): Result {
        val sourceBytes = if (sourceFile.isFile) sourceFile.length() else 0L
        if (!sourceFile.isFile || sourceBytes <= 0L) {
            return Result.Failed(ErrorCode.MissingSource, "Source file is missing or empty")
        }

        val orientation = try {
            ExifInterface(sourceFile.absolutePath).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL,
            )
        } catch (_: Exception) {
            ExifInterface.ORIENTATION_NORMAL
        }

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(sourceFile.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            return Result.Failed(ErrorCode.DecodeFailed, "Not a decodable image")
        }

        val sample = sampleSize(bounds.outWidth, bounds.outHeight, EnhanceSpec.MAX_INPUT_LONG_SIDE)
        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }

        var decodedBitmap: Bitmap? = null
        var orientedBitmap: Bitmap? = null
        var enhancedBitmap: Bitmap? = null
        try {
            val raw = BitmapFactory.decodeFile(sourceFile.absolutePath, options)
                ?: return Result.Failed(ErrorCode.DecodeFailed, "The image did not decode")
            decodedBitmap = raw
            val oriented = applyOrientation(raw, orientation)
            orientedBitmap = oriented
            if (oriented !== raw) {
                raw.recycle()
                decodedBitmap = null
            }

            val outcome = engine.enhance(oriented, isCancelled)
            when (outcome) {
                is EnhanceEngine.Outcome.Cancelled -> return Result.Cancelled
                is EnhanceEngine.Outcome.Failed -> return Result.Failed(outcome.code, outcome.message)
                is EnhanceEngine.Outcome.Enhanced -> {
                    enhancedBitmap = outcome.bitmap
                }
            }
            val resultBitmap = enhancedBitmap ?: return Result.Failed(
                ErrorCode.EncodeFailed,
                "Enhancement produced no image",
            )
            enhancedBitmap = resultBitmap

            if (!outputDir.exists() && !outputDir.mkdirs()) {
                return Result.Failed(ErrorCode.EncodeFailed, "Could not create the output folder")
            }
            val fileName = EnhanceSpec.outputFileName(displayName) { candidate ->
                File(outputDir, candidate).exists()
            }
            val target = File(outputDir, fileName)
            val temp = File(outputDir, ".$fileName.${UUID.randomUUID()}.smalllight.tmp")
            val written = try {
                FileOutputStream(temp).use { output ->
                    val ok = enhancedBitmap.compress(
                        Bitmap.CompressFormat.JPEG,
                        EnhanceSpec.OUTPUT_QUALITY,
                        output,
                    )
                    if (ok) {
                        output.flush()
                        output.fd.sync()
                    }
                    ok
                }
            } catch (e: Exception) {
                temp.delete()
                return Result.Failed(ErrorCode.EncodeFailed, e.message ?: "Could not write the enhanced image")
            }
            if (!written || !temp.isFile || temp.length() <= 0L) {
                temp.delete()
                return Result.Failed(ErrorCode.EncodeFailed, "JPEG encoder returned no data")
            }

            copyExif(sourceFile, temp)
            try {
                AtomicFiles.move(temp, target, replace = false)
            } catch (e: Exception) {
                temp.delete()
                return Result.Failed(ErrorCode.EncodeFailed, e.message ?: "Could not save the enhanced image")
            }

            return Result.Enhanced(
                output = target,
                sourceBytes = sourceBytes,
                outputBytes = target.length(),
                width = enhancedBitmap.width,
                height = enhancedBitmap.height,
            )
        } catch (e: OutOfMemoryError) {
            return Result.Failed(ErrorCode.EncodeFailed, "Out of memory while enhancing")
        } catch (e: Exception) {
            return Result.Failed(ErrorCode.EncodeFailed, e.message ?: "Enhancement failed")
        } finally {
            enhancedBitmap?.recycle()
            if (orientedBitmap != null && orientedBitmap !== decodedBitmap) {
                orientedBitmap.recycle()
            }
            decodedBitmap?.recycle()
        }
    }

    private fun copyExif(source: File, target: File) {
        try {
            val from = ExifInterface(source.absolutePath)
            val to = ExifInterface(target.absolutePath)
            for (tag in EXIF_TAGS) {
                val value = from.getAttribute(tag) ?: continue
                to.setAttribute(tag, value)
            }
            to.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString())
            to.saveAttributes()
        } catch (_: Exception) {
            // Orientation is already baked into the pixels; a metadata copy
            // failure must not throw away the enhanced image.
        }
    }

    private fun sampleSize(rawWidth: Int, rawHeight: Int, maxSide: Int): Int {
        var sample = 1
        val longSide = maxOf(rawWidth, rawHeight)
        while (sample < 8 && longSide / (sample * 2) >= maxSide) {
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

    private companion object {
        val EXIF_TAGS = listOf(
            ExifInterface.TAG_DATETIME_ORIGINAL,
            ExifInterface.TAG_OFFSET_TIME_ORIGINAL,
            ExifInterface.TAG_DATETIME,
            ExifInterface.TAG_DATETIME_DIGITIZED,
            ExifInterface.TAG_MAKE,
            ExifInterface.TAG_MODEL,
            ExifInterface.TAG_LENS_MODEL,
            ExifInterface.TAG_F_NUMBER,
            ExifInterface.TAG_EXPOSURE_TIME,
            ExifInterface.TAG_ISO_SPEED_RATINGS,
            ExifInterface.TAG_FOCAL_LENGTH,
            ExifInterface.TAG_FLASH,
            ExifInterface.TAG_WHITE_BALANCE,
            ExifInterface.TAG_IMAGE_DESCRIPTION,
            ExifInterface.TAG_ARTIST,
            ExifInterface.TAG_COPYRIGHT,
            ExifInterface.TAG_USER_COMMENT,
            ExifInterface.TAG_GPS_LATITUDE,
            ExifInterface.TAG_GPS_LATITUDE_REF,
            ExifInterface.TAG_GPS_LONGITUDE,
            ExifInterface.TAG_GPS_LONGITUDE_REF,
            ExifInterface.TAG_GPS_ALTITUDE,
            ExifInterface.TAG_GPS_ALTITUDE_REF,
            ExifInterface.TAG_GPS_DATESTAMP,
            ExifInterface.TAG_GPS_TIMESTAMP,
        )
    }
}
