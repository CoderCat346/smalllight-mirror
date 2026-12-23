package page.farba.smalllight.engine

import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import page.farba.smalllight.core.VideoTargets
import java.io.File

/**
 * Reads the few facts the video engine and verifier need from a container
 * using platform extractors only. Keeps dimensions in encoded orientation
 * plus the rotation hint, so display size can be compared consistently.
 */
class VideoProbe {

    data class Info(
        val encodedWidth: Int,
        val encodedHeight: Int,
        val rotationDegrees: Int,
        val displayWidth: Int,
        val displayHeight: Int,
        val durationMs: Long,
        val frameRate: Float,
        val videoMime: String,
        val audioMime: String?,
    ) {
        val hasAudio: Boolean get() = !audioMime.isNullOrBlank()
    }

    fun probe(file: File): Info? {
        if (!file.isFile) return null
        var width = 0
        var height = 0
        var rotation = 0
        var durationUs = 0L
        var frameRate = 0f
        var videoMime = ""
        var audioMime: String? = null
        var hasVideoTrack = false

        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.absolutePath)
            for (i in 0 until extractor.trackCount) {
                val format = try {
                    extractor.getTrackFormat(i)
                } catch (_: Exception) {
                    continue
                }
                val mime = format.stringOrNull(MediaFormat.KEY_MIME)?.lowercase().orEmpty()
                val trackDuration = format.longOrZero(MediaFormat.KEY_DURATION)
                if (trackDuration > durationUs) durationUs = trackDuration
                if (mime.startsWith("video/") && !hasVideoTrack) {
                    hasVideoTrack = true
                    videoMime = mime
                    width = format.intOrZero(MediaFormat.KEY_WIDTH)
                    height = format.intOrZero(MediaFormat.KEY_HEIGHT)
                    frameRate = format.floatOrZero(MediaFormat.KEY_FRAME_RATE)
                    rotation = format.intOrZero(ROTATION_KEY)
                } else if (mime.startsWith("audio/") && audioMime == null) {
                    audioMime = mime
                }
            }
        } catch (_: Exception) {
            return null
        } finally {
            try {
                extractor.release()
            } catch (_: Exception) {
                // Nothing useful to do.
            }
        }
        if (!hasVideoTrack || width <= 0 || height <= 0) return null

        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(file.absolutePath)
            val retrieverRotation = retriever.extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION,
            )?.toIntOrNull()
            if (rotation == 0 && retrieverRotation != null) {
                rotation = retrieverRotation
            }
            val retrieverDuration = retriever.extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_DURATION,
            )?.toLongOrNull()
            if (durationUs <= 0L && retrieverDuration != null && retrieverDuration > 0L) {
                durationUs = retrieverDuration * 1000L
            }
            // Some extractors omit track dimensions but the retriever has them.
            if (width <= 0 || height <= 0) {
                width = retriever.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH,
                )?.toIntOrNull() ?: width
                height = retriever.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT,
                )?.toIntOrNull() ?: height
            }
        } catch (_: Exception) {
            // Extractor data is enough when the retriever refuses this container.
        } finally {
            try {
                retriever.release()
            } catch (_: Exception) {
                // Best effort.
            }
        }

        if (width <= 0 || height <= 0) return null
        val normalizedRotation = VideoTargets.normalizedRotation(rotation)
        val (displayWidth, displayHeight) = VideoTargets.displaySize(
            width,
            height,
            normalizedRotation,
        )
        return Info(
            encodedWidth = width,
            encodedHeight = height,
            rotationDegrees = normalizedRotation,
            displayWidth = displayWidth,
            displayHeight = displayHeight,
            durationMs = durationUs / 1000L,
            frameRate = frameRate,
            videoMime = videoMime,
            audioMime = audioMime,
        )
    }

    private fun MediaFormat.stringOrNull(key: String): String? =
        try {
            if (containsKey(key)) getString(key) else null
        } catch (_: Exception) {
            null
        }

    private fun MediaFormat.intOrZero(key: String): Int =
        try {
            if (containsKey(key)) getInteger(key) else 0
        } catch (_: Exception) {
            try {
                if (containsKey(key)) getFloat(key).toInt() else 0
            } catch (_: Exception) {
                0
            }
        }

    private fun MediaFormat.floatOrZero(key: String): Float {
        return try {
            if (!containsKey(key)) return 0f
            try {
                getFloat(key)
            } catch (_: Exception) {
                try {
                    getInteger(key).toFloat()
                } catch (_: Exception) {
                    getLong(key).toFloat()
                }
            }
        } catch (_: Exception) {
            0f
        }
    }

    private fun MediaFormat.longOrZero(key: String): Long =
        try {
            if (!containsKey(key)) return 0L
            try {
                getLong(key)
            } catch (_: Exception) {
                try {
                    getInteger(key).toLong()
                } catch (_: Exception) {
                    getFloat(key).toLong()
                }
            }
        } catch (_: Exception) {
            0L
        }

    private companion object {
        const val ROTATION_KEY = "rotation-degrees"
    }
}
