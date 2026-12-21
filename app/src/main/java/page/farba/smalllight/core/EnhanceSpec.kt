package page.farba.smalllight.core

/**
 * Pure rules for Big Light (ADR 0013). Nothing here touches Android, so the
 * tiling plan and output naming can be unit-tested without a device.
 */
object EnhanceSpec {

    /** Side of the region copied into the output. */
    const val TILE_SIZE = 512

    /** Extra pixels fed to the model around each tile and then discarded. */
    const val TILE_CONTEXT = 32

    /** Larger inputs are downscaled first so memory and time stay bounded. */
    const val MAX_INPUT_LONG_SIDE = 4096

    /** JPEG quality of the enhanced output: the point is quality, not size. */
    const val OUTPUT_QUALITY = 95

    const val OUTPUT_DIR_NAME = "Small Light"
    const val OUTPUT_SUFFIX = "-big-light"
    const val OUTPUT_EXTENSION = "jpg"

    const val MODEL_ASSET = "models/Sensifai_Enhancement_TFLite.tflite"

    /** FEQE normalisation (ADR 0013): per-channel mean and std in 0..1. */
    val CHANNEL_MEAN = floatArrayOf(0.33007812f, 0.33007812f, 0.33007812f)
    val CHANNEL_STD = floatArrayOf(0.2323942f, 0.22483271f, 0.22995465f)

    data class Rect(val left: Int, val top: Int, val width: Int, val height: Int) {
        val right: Int get() = left + width
        val bottom: Int get() = top + height
    }

    /**
     * [inner] is copied to the output; [input] is the larger window fed to the
     * model (inner expanded by context, clamped to the padded image). Both are
     * guaranteed to be multiples of 4 and inside the image.
     */
    data class Tile(val inner: Rect, val input: Rect)

    /** Scales [width] x [height] so its longest side is at most [MAX_INPUT_LONG_SIDE]; never upscales. */
    fun cappedSize(width: Int, height: Int): Pair<Int, Int> {
        val longSide = maxOf(width, height)
        if (longSide <= MAX_INPUT_LONG_SIDE) return width to height
        val scale = MAX_INPUT_LONG_SIDE.toDouble() / longSide.toDouble()
        return maxOf(1, (width * scale).toInt()) to maxOf(1, (height * scale).toInt())
    }

    /** Pads each side up to the next multiple of 4 (the model's requirement). */
    fun paddedSize(width: Int, height: Int): Pair<Int, Int> {
        fun roundUp(value: Int): Int = ((value + 3) / 4) * 4
        return roundUp(width) to roundUp(height)
    }

    /**
     * Covers a [width] x [height] image whose dimensions are multiples of 4.
     * Tiles do not overlap in their inner regions; each input window is clamped
     * to the image, so edge tiles are smaller and still multiples of 4. The
     * inner regions tile the image exactly once.
     */
    fun planTiles(width: Int, height: Int): List<Tile> {
        require(width > 0 && height > 0) { "Image must not be empty" }
        require(width % 4 == 0 && height % 4 == 0) { "Image dimensions must be multiples of 4" }
        val tiles = ArrayList<Tile>()
        var top = 0
        while (top < height) {
            val innerHeight = minOf(TILE_SIZE, height - top)
            var left = 0
            while (left < width) {
                val innerWidth = minOf(TILE_SIZE, width - left)
                val inner = Rect(left, top, innerWidth, innerHeight)
                val input = Rect(
                    left = maxOf(0, left - TILE_CONTEXT),
                    top = maxOf(0, top - TILE_CONTEXT),
                    width = minOf(width, inner.right + TILE_CONTEXT) -
                        maxOf(0, left - TILE_CONTEXT),
                    height = minOf(height, inner.bottom + TILE_CONTEXT) -
                        maxOf(0, top - TILE_CONTEXT),
                )
                tiles += Tile(inner, input)
                left += TILE_SIZE
            }
            top += TILE_SIZE
        }
        return tiles
    }

    /**
     * File name for the enhanced copy: `<base>-big-light.jpg`, then
     * `<base>-big-light-2.jpg`, `-3`, … until [exists] says the name is free.
     * Never returns [sourceName] itself.
     */
    fun outputFileName(sourceName: String, exists: (String) -> Boolean): String {
        val base = sanitizedBase(sourceName)
        var candidate = "$base$OUTPUT_SUFFIX.$OUTPUT_EXTENSION"
        var n = 2
        while (exists(candidate)) {
            candidate = "$base$OUTPUT_SUFFIX-$n.$OUTPUT_EXTENSION"
            n++
            if (n > 10_000) break
        }
        return candidate
    }

    /** SAF display names can carry separators; keep only the last clean segment. */
    fun sanitizedBase(sourceName: String): String {
        val withoutDirs = sourceName.substringAfterLast('/').substringAfterLast('\\')
        val dot = withoutDirs.lastIndexOf('.')
        val rawBase = if (dot > 0) withoutDirs.substring(0, dot) else withoutDirs
        val cleaned = rawBase.map { ch ->
            if (ch.isLetterOrDigit() || ch == '-' || ch == '_' || ch == ' ') ch else '_'
        }.joinToString("").trim().trim('.')
        return cleaned.ifEmpty { "photo" }.take(80)
    }
}
