package page.farba.smalllight.data

import android.content.Context
import page.farba.smalllight.core.VideoCodec

/**
 * Persisted compression choices that affect the output (ADR 0002, 0017).
 *
 * The video codec lives here because the planner preview and the service run
 * must agree on it, and switching it in Advanced changes the policy id and
 * therefore what counts as already handled. Other Advanced controls are still
 * previews until v0.7.
 */
object CompressionSettings {
    private const val PREFS = "smalllight_compression"
    private const val KEY_VIDEO_CODEC = "video_codec"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun videoCodec(context: Context): VideoCodec {
        val stored = prefs(context).getString(KEY_VIDEO_CODEC, VideoCodec.H264.name)
        return VideoCodec.entries.firstOrNull { it.name == stored } ?: VideoCodec.H264
    }

    fun setVideoCodec(context: Context, codec: VideoCodec) {
        prefs(context).edit().putString(KEY_VIDEO_CODEC, codec.name).apply()
    }
}
