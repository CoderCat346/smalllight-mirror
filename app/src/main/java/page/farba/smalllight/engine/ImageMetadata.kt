package page.farba.smalllight.engine

import androidx.exifinterface.media.ExifInterface
import page.farba.smalllight.core.CompressionMarker
import java.io.File

/**
 * Copies user metadata from the source onto the encoded WebP (ADR 0005):
 * capture time, GPS, camera/lens details, and the embedded marker.
 *
 * Orientation is written as NORMAL because the engine has already rotated the
 * pixels. If the source carries its own XMP packet it is preserved verbatim
 * and the marker is omitted (the journal and policy guards still apply); a
 * source without XMP gets our marker packet instead.
 */
class ImageMetadata {

    fun copy(source: File, target: File, marker: String): Boolean {
        return try {
            val from = ExifInterface(source.absolutePath)
            val to = ExifInterface(target.absolutePath)

            for (tag in COPIED_TAGS) {
                val value = from.getAttribute(tag)
                if (!value.isNullOrEmpty()) {
                    to.setAttribute(tag, value)
                }
            }
            to.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString())

            val sourceXmp = from.getAttribute(ExifInterface.TAG_XMP)
            if (sourceXmp.isNullOrBlank()) {
                to.setAttribute(ExifInterface.TAG_XMP, CompressionMarker.xmpPacket(marker))
            } else {
                to.setAttribute(ExifInterface.TAG_XMP, sourceXmp)
            }
            to.saveAttributes()
            true
        } catch (_: Exception) {
            false
        }
    }

    private companion object {
        val COPIED_TAGS = listOf(
            ExifInterface.TAG_DATETIME,
            ExifInterface.TAG_DATETIME_ORIGINAL,
            ExifInterface.TAG_DATETIME_DIGITIZED,
            ExifInterface.TAG_OFFSET_TIME,
            ExifInterface.TAG_OFFSET_TIME_ORIGINAL,
            ExifInterface.TAG_OFFSET_TIME_DIGITIZED,
            ExifInterface.TAG_SUBSEC_TIME,
            ExifInterface.TAG_SUBSEC_TIME_ORIGINAL,
            ExifInterface.TAG_SUBSEC_TIME_DIGITIZED,
            ExifInterface.TAG_MAKE,
            ExifInterface.TAG_MODEL,
            ExifInterface.TAG_SOFTWARE,
            ExifInterface.TAG_ARTIST,
            ExifInterface.TAG_COPYRIGHT,
            ExifInterface.TAG_IMAGE_DESCRIPTION,
            ExifInterface.TAG_USER_COMMENT,
            ExifInterface.TAG_F_NUMBER,
            ExifInterface.TAG_EXPOSURE_TIME,
            ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY,
            ExifInterface.TAG_FOCAL_LENGTH,
            ExifInterface.TAG_FLASH,
            ExifInterface.TAG_WHITE_BALANCE,
            ExifInterface.TAG_LENS_MAKE,
            ExifInterface.TAG_LENS_MODEL,
            ExifInterface.TAG_EXPOSURE_PROGRAM,
            ExifInterface.TAG_EXPOSURE_BIAS_VALUE,
            ExifInterface.TAG_METERING_MODE,
            ExifInterface.TAG_SCENE_CAPTURE_TYPE,
            ExifInterface.TAG_GPS_LATITUDE,
            ExifInterface.TAG_GPS_LATITUDE_REF,
            ExifInterface.TAG_GPS_LONGITUDE,
            ExifInterface.TAG_GPS_LONGITUDE_REF,
            ExifInterface.TAG_GPS_ALTITUDE,
            ExifInterface.TAG_GPS_ALTITUDE_REF,
            ExifInterface.TAG_GPS_TIMESTAMP,
            ExifInterface.TAG_GPS_DATESTAMP,
            ExifInterface.TAG_GPS_PROCESSING_METHOD,
        )
    }
}
