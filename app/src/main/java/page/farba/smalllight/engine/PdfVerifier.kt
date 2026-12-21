package page.farba.smalllight.engine

import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import page.farba.smalllight.core.ErrorCode
import java.io.File

/**
 * Post-write verification for PDFs (ADR 0012): the temp must open in Android's
 * renderer with the same page count as the source, render sampled pages
 * without throwing, and be at least `minSavingsRatio` smaller than the source.
 *
 * PdfRenderer is independent of PDFBox, so a file only PDFBox can read is
 * caught here before the original is replaced.
 */
class PdfVerifier {

    sealed interface Outcome {
        data object Ok : Outcome
        data class Failed(val code: ErrorCode, val message: String) : Outcome
    }

    fun verify(
        sourceBytes: Long,
        tempFile: File,
        expectedPages: Int,
        minSavingsRatio: Double,
    ): Outcome {
        if (!tempFile.isFile) {
            return Outcome.Failed(ErrorCode.VerifyFailed, "Output PDF is missing")
        }
        val outputBytes = tempFile.length()
        if (outputBytes <= 0L) {
            return Outcome.Failed(ErrorCode.VerifyFailed, "Output PDF is empty")
        }
        if (sourceBytes > 0L) {
            val ratio = (sourceBytes - outputBytes).toDouble() / sourceBytes.toDouble()
            if (ratio < minSavingsRatio) {
                return Outcome.Failed(
                    ErrorCode.NoSavings,
                    "Only ${"%.1f".format(ratio * 100)}% smaller (needs ${"%.0f".format(minSavingsRatio * 100)}%)",
                )
            }
        }

        var descriptor: ParcelFileDescriptor? = null
        var renderer: PdfRenderer? = null
        try {
            descriptor = ParcelFileDescriptor.open(tempFile, ParcelFileDescriptor.MODE_READ_ONLY)
            renderer = PdfRenderer(descriptor)
            if (renderer.pageCount != expectedPages) {
                return Outcome.Failed(
                    ErrorCode.VerifyFailed,
                    "Output has ${renderer.pageCount} pages, expected $expectedPages",
                )
            }
            for (index in samplePages(renderer.pageCount)) {
                val page = renderer.openPage(index)
                try {
                    val width = (page.width / VERIFY_SCALE).coerceAtLeast(1)
                    val height = (page.height / VERIFY_SCALE).coerceAtLeast(1)
                    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                    try {
                        bitmap.eraseColor(android.graphics.Color.WHITE)
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    } finally {
                        bitmap.recycle()
                    }
                } finally {
                    page.close()
                }
            }
            return Outcome.Ok
        } catch (e: Exception) {
            return Outcome.Failed(ErrorCode.VerifyFailed, e.message ?: "Output PDF did not render")
        } catch (e: OutOfMemoryError) {
            return Outcome.Failed(ErrorCode.VerifyFailed, "Out of memory rendering the output PDF")
        } finally {
            try {
                renderer?.close()
            } catch (_: Exception) {
                // Closing a verification renderer is best effort.
            }
            try {
                descriptor?.close()
            } catch (_: Exception) {
                // Already closed with the renderer.
            }
        }
    }

    /** First, last, and up to two in the middle: cheap coverage of the whole document. */
    private fun samplePages(pageCount: Int): List<Int> {
        if (pageCount <= 4) return (0 until pageCount).toList()
        return listOf(0, pageCount / 3, (pageCount * 2) / 3, pageCount - 1).distinct()
    }

    private companion object {
        const val VERIFY_SCALE = 8
    }
}
