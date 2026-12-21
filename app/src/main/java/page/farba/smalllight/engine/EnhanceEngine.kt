package page.farba.smalllight.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import org.tensorflow.lite.Interpreter
import page.farba.smalllight.core.EnhanceSpec
import page.farba.smalllight.core.ErrorCode
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * On-device FEQE enhancement via LiteRT (ADR 0013).
 *
 * The model is same-size and requires each input dimension to be a multiple
 * of 4, so the image is padded by up to 3 px, split into [EnhanceSpec.TILE_SIZE]
 * tiles with context, run tile by tile on CPU, and copied back without the
 * context. Cancellation is checked between tiles.
 */
class EnhanceEngine(private val context: Context) {

    sealed interface Outcome {
        data class Enhanced(val bitmap: Bitmap, val width: Int, val height: Int) : Outcome
        data class Failed(val code: ErrorCode, val message: String) : Outcome
        data object Cancelled : Outcome
    }

    fun enhance(source: Bitmap, isCancelled: () -> Boolean = { false }): Outcome {
        val capped = EnhanceSpec.cappedSize(source.width, source.height)
        var working = source
        var ownWorking = false

        var interpreter: Interpreter? = null
        var padded: Bitmap? = null
        var ownPadded = false
        try {
            if (capped.first != source.width || capped.second != source.height) {
                working = Bitmap.createScaledBitmap(source, capped.first, capped.second, true)
                ownWorking = true
            }

            val (paddedWidth, paddedHeight) = EnhanceSpec.paddedSize(working.width, working.height)
            val padNeeded = paddedWidth != working.width || paddedHeight != working.height
            if (padNeeded) {
                val p = Bitmap.createBitmap(paddedWidth, paddedHeight, Bitmap.Config.ARGB_8888)
                Canvas(p).drawBitmap(working, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG))
                padded = p
                ownPadded = true
            } else {
                padded = working
            }
            val sourcePixels = padded

            val output = Bitmap.createBitmap(paddedWidth, paddedHeight, Bitmap.Config.ARGB_8888)
            try {
                interpreter = Interpreter(
                    loadModelBuffer(),
                    Interpreter.Options().setNumThreads(THREADS),
                )
                val tiles = EnhanceSpec.planTiles(paddedWidth, paddedHeight)
                val scratchPixels = IntArray(MAX_INPUT_SIDE * MAX_INPUT_SIDE)
                for (tile in tiles) {
                    if (isCancelled()) {
                        output.recycle()
                        return Outcome.Cancelled
                    }
                    val inputW = tile.input.width
                    val inputH = tile.input.height
                    val needed = inputW * inputH
                    val tilePixels = if (needed <= scratchPixels.size) {
                        scratchPixels
                    } else {
                        IntArray(needed)
                    }
                    sourcePixels.getPixels(
                        tilePixels,
                        0,
                        inputW,
                        tile.input.left,
                        tile.input.top,
                        inputW,
                        inputH,
                    )

                    val engine = interpreter ?: return Outcome.Failed(
                        ErrorCode.EncodeFailed,
                        "Enhancement model did not start",
                    )
                    engine.resizeInput(0, intArrayOf(1, inputH, inputW, 3))
                    engine.allocateTensors()
                    val outputShape = engine.getOutputTensor(0).shape()
                    val outputCount = outputShape.fold(1) { acc, value -> acc * value }
                    if (outputShape.size != 4 ||
                        outputShape[1] != inputH ||
                        outputShape[2] != inputW ||
                        outputShape[3] != 3
                    ) {
                        output.recycle()
                        return Outcome.Failed(
                            ErrorCode.EncodeFailed,
                            "Model returned an unexpected output shape",
                        )
                    }

                    val inputBuffer = ByteBuffer.allocateDirect(4 * needed * 3)
                        .order(ByteOrder.nativeOrder())
                    val inputFloats = inputBuffer.asFloatBuffer()
                    for (i in 0 until needed) {
                        val px = tilePixels[i]
                        val r = ((px shr 16) and 0xFF) / 255f
                        val g = ((px shr 8) and 0xFF) / 255f
                        val b = (px and 0xFF) / 255f
                        inputFloats.put((r - EnhanceSpec.CHANNEL_MEAN[0]) / EnhanceSpec.CHANNEL_STD[0])
                        inputFloats.put((g - EnhanceSpec.CHANNEL_MEAN[1]) / EnhanceSpec.CHANNEL_STD[1])
                        inputFloats.put((b - EnhanceSpec.CHANNEL_MEAN[2]) / EnhanceSpec.CHANNEL_STD[2])
                    }
                    inputFloats.rewind()
                    inputBuffer.rewind()

                    val outputBuffer = ByteBuffer.allocateDirect(4 * outputCount)
                        .order(ByteOrder.nativeOrder())
                    engine.run(inputBuffer, outputBuffer)
                    outputBuffer.rewind()
                    val outFloats = outputBuffer.asFloatBuffer()

                    val innerW = tile.inner.width
                    val innerH = tile.inner.height
                    val outPixels = IntArray(innerW * innerH)
                    val offsetX = tile.inner.left - tile.input.left
                    val offsetY = tile.inner.top - tile.input.top
                    for (y in 0 until innerH) {
                        val srcRow = (y + offsetY) * inputW
                        for (x in 0 until innerW) {
                            val base = (srcRow + x + offsetX) * 3
                            val rr = denormalize(outFloats.get(base), 0)
                            val gg = denormalize(outFloats.get(base + 1), 1)
                            val bb = denormalize(outFloats.get(base + 2), 2)
                            outPixels[y * innerW + x] =
                                (0xFF shl 24) or (rr shl 16) or (gg shl 8) or bb
                        }
                    }
                    output.setPixels(
                        outPixels,
                        0,
                        innerW,
                        tile.inner.left,
                        tile.inner.top,
                        innerW,
                        innerH,
                    )
                }

                val result = if (paddedWidth != working.width || paddedHeight != working.height) {
                    Bitmap.createBitmap(output, 0, 0, working.width, working.height)
                } else {
                    output
                }
                if (result !== output) output.recycle()
                return Outcome.Enhanced(result, result.width, result.height)
            } catch (e: OutOfMemoryError) {
                output.recycle()
                return Outcome.Failed(ErrorCode.EncodeFailed, "Out of memory while enhancing")
            } catch (e: Exception) {
                output.recycle()
                return Outcome.Failed(ErrorCode.EncodeFailed, e.message ?: "Enhancement failed")
            }
        } catch (e: OutOfMemoryError) {
            return Outcome.Failed(ErrorCode.EncodeFailed, "Out of memory while enhancing")
        } catch (e: Exception) {
            return Outcome.Failed(ErrorCode.EncodeFailed, e.message ?: "Enhancement failed")
        } finally {
            try {
                interpreter?.close()
            } catch (_: Exception) {
                // Model teardown is best effort.
            }
            if (ownPadded) padded?.recycle()
            if (ownWorking) working.recycle()
        }
    }

    private fun denormalize(value: Float, channel: Int): Int {
        val unit = value * EnhanceSpec.CHANNEL_STD[channel] + EnhanceSpec.CHANNEL_MEAN[channel]
        val clamped = min(1f, max(0f, unit))
        return (clamped * 255f).roundToInt().coerceIn(0, 255)
    }

    private fun loadModelBuffer(): ByteBuffer {
        val bytes = context.assets.open(EnhanceSpec.MODEL_ASSET).use { it.readBytes() }
        return ByteBuffer.allocateDirect(bytes.size)
            .order(ByteOrder.nativeOrder())
            .apply {
                put(bytes)
                rewind()
            }
    }

    private companion object {
        const val THREADS = 4
        const val MAX_INPUT_SIDE = EnhanceSpec.TILE_SIZE + 2 * EnhanceSpec.TILE_CONTEXT
    }
}
