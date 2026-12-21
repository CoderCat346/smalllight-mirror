package page.farba.smalllight.engine

import android.content.Context
import android.graphics.Bitmap
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import page.farba.smalllight.core.ErrorCode
import page.farba.smalllight.core.Policy
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Collections
import java.util.IdentityHashMap
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Recompresses the raster images of a PDF (ADR 0012).
 *
 * Walks page and form resources, decodes each eligible `PDImageXObject`,
 * downsamples it to the policy's long-side cap and re-encodes it as JPEG at the
 * policy quality. Only images that actually get smaller are replaced. The
 * document is then written to [tempFile] as a full rewrite so the old image
 * streams disappear.
 *
 * Deliberately skipped: JPEG 2000, JBIG2/CCITT, CMYK/Separation colour spaces,
 * images with an alpha or stencil mask, and inline images in content streams.
 */
class PdfEngine(private val context: Context) {

    sealed interface Outcome {
        data class Encoded(
            val pages: Int,
            val imagesSeen: Int,
            val imagesReplaced: Int,
            val imageBytesBefore: Long,
            val imageBytesAfter: Long,
        ) : Outcome

        data class Skipped(val code: ErrorCode, val message: String) : Outcome
        data class Failed(val code: ErrorCode, val message: String) : Outcome
    }

    private data class ImageRef(
        val resources: PDResources,
        val name: COSName,
        val stream: COSStream,
        val image: PDImageXObject,
    )

    fun compress(source: File, tempFile: File, policy: Policy): Outcome {
        if (!source.isFile || source.length() <= 0L) {
            return Outcome.Failed(ErrorCode.MissingSource, "Source PDF is missing or empty")
        }
        if (tempFile.exists()) tempFile.delete()

        PDFBoxResourceLoader.init(context.applicationContext)

        val memory = MemoryUsageSetting.setupMixed(MAIN_MEMORY_BYTES).apply {
            setTempDir(scratchDir())
        }

        var document: PDDocument? = null
        try {
            document = PDDocument.load(source, memory)
            if (document.isEncrypted) {
                return Outcome.Skipped(ErrorCode.UnsupportedFormat, "Encrypted PDF")
            }
            val pages = document.numberOfPages
            if (pages <= 0) {
                return Outcome.Skipped(ErrorCode.UnsupportedFormat, "PDF has no pages")
            }

            val refs = collectImageRefs(document)
            val seenStreams = Collections.newSetFromMap(IdentityHashMap<COSStream, Boolean>())
            val replacements = IdentityHashMap<COSStream, PDImageXObject>()
            var before = 0L
            var after = 0L
            var replaced = 0

            for (ref in refs) {
                if (!seenStreams.add(ref.stream)) continue
                val originalBytes = ref.stream.length.coerceAtLeast(0L)
                val result = recompress(document, ref.image, policy, originalBytes)
                if (result != null) {
                    replacements[ref.stream] = result.first
                    before += originalBytes
                    after += result.second
                    replaced++
                }
            }

            if (replaced == 0) {
                return Outcome.Skipped(ErrorCode.NoSavings, "No PDF image was worth recompressing")
            }

            for (ref in refs) {
                val replacement = replacements[ref.stream] ?: continue
                try {
                    ref.resources.put(ref.name, replacement)
                } catch (_: Exception) {
                    // A resource dictionary that refuses the swap keeps its
                    // original image; the rest of the document still benefits.
                }
            }

            tempFile.parentFile?.let { if (!it.exists()) it.mkdirs() }
            document.save(tempFile)
            if (!tempFile.isFile || tempFile.length() <= 0L) {
                tempFile.delete()
                return Outcome.Failed(ErrorCode.EncodeFailed, "PDF writer returned no data")
            }

            return Outcome.Encoded(
                pages = pages,
                imagesSeen = refs.size,
                imagesReplaced = replaced,
                imageBytesBefore = before,
                imageBytesAfter = after,
            )
        } catch (e: OutOfMemoryError) {
            tempFile.delete()
            return Outcome.Failed(ErrorCode.EncodeFailed, "Out of memory while recompressing the PDF")
        } catch (e: Exception) {
            tempFile.delete()
            val message = e.message ?: "Could not recompress the PDF"
            return if (message.contains("password", ignoreCase = true)) {
                Outcome.Skipped(ErrorCode.UnsupportedFormat, "Encrypted PDF")
            } else {
                Outcome.Failed(ErrorCode.DecodeFailed, message)
            }
        } finally {
            try {
                document?.close()
            } catch (_: Exception) {
                // Closing a scratch-backed document is best effort.
            }
        }
    }

    /**
     * Every place an image is referenced, including form XObjects nested up to
     * [MAX_FORM_DEPTH] levels. The same image can be referenced from several
     * pages or forms; each reference is kept so all of them get the replacement.
     */
    private fun collectImageRefs(document: PDDocument): List<ImageRef> {
        val refs = ArrayList<ImageRef>()
        val visitedForms = Collections.newSetFromMap(IdentityHashMap<COSStream, Boolean>())
        for (page in document.pages) {
            walkResources(page.resources, 0, visitedForms, refs)
        }
        return refs
    }

    private fun walkResources(
        resources: PDResources?,
        depth: Int,
        visitedForms: MutableSet<COSStream>,
        refs: MutableList<ImageRef>,
    ) {
        if (resources == null || depth > MAX_FORM_DEPTH) return
        val names = try {
            resources.xObjectNames
        } catch (_: Exception) {
            return
        }
        for (name in names) {
            val xObject = try {
                resources.getXObject(name)
            } catch (_: Exception) {
                null
            } ?: continue
            when (xObject) {
                is PDImageXObject -> refs += ImageRef(
                    resources = resources,
                    name = name,
                    stream = xObject.cosObject,
                    image = xObject,
                )

                is PDFormXObject -> {
                    val stream = xObject.cosObject
                    if (visitedForms.add(stream)) {
                        walkResources(xObject.resources, depth + 1, visitedForms, refs)
                    }
                }
            }
        }
    }

    /** Returns the replacement image and its encoded size, or null to keep the original. */
    private fun recompress(
        document: PDDocument,
        image: PDImageXObject,
        policy: Policy,
        originalBytes: Long,
    ): Pair<PDImageXObject, Long>? {
        if (originalBytes < MIN_IMAGE_BYTES) return null
        if (image.isStencil) return null
        if (image.softMask != null) return null
        val components = try {
            image.colorSpace.numberOfComponents
        } catch (_: Exception) {
            return null
        }
        if (components > 3) return null

        val suffix = image.suffix
        if (suffix != "jpg" && suffix != "png") return null

        val width = image.width
        val height = image.height
        if (width <= 0 || height <= 0) return null
        if (width.toLong() * height.toLong() > MAX_IMAGE_PIXELS) return null

        var bitmap: Bitmap? = null
        try {
            bitmap = image.getImage()
            val longSide = max(width, height)
            val scale = min(1.0, policy.maxImageDimension.toDouble() / longSide.toDouble())
            val targetWidth = max(1, (width * scale).roundToInt())
            val targetHeight = max(1, (height * scale).roundToInt())
            if (targetWidth != width || targetHeight != height) {
                val scaled = Bitmap.createScaledBitmap(bitmap, targetWidth, targetHeight, true)
                if (scaled !== bitmap) {
                    bitmap.recycle()
                    bitmap = scaled
                }
            }

            val bytes = ByteArrayOutputStream()
            val encoded = bitmap.compress(Bitmap.CompressFormat.JPEG, policy.imageQuality, bytes)
            if (!encoded) return null
            val newBytes = bytes.toByteArray()
            if (newBytes.isEmpty()) return null
            if (newBytes.size >= (originalBytes * REPLACE_RATIO).toLong()) return null

            val replacement = JPEGFactory.createFromByteArray(document, newBytes)
            return replacement to newBytes.size.toLong()
        } catch (_: OutOfMemoryError) {
            return null
        } catch (_: Exception) {
            return null
        } finally {
            bitmap?.recycle()
        }
    }

    private fun scratchDir(): File {
        val dir = File(context.cacheDir, "pdfbox")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    private companion object {
        const val MAIN_MEMORY_BYTES = 32L * 1024L * 1024L
        const val MAX_FORM_DEPTH = 3
        const val MIN_IMAGE_BYTES = 64L * 1024L
        const val MAX_IMAGE_PIXELS = 40_000_000L

        /** A replacement must save at least 10 % of the image's encoded bytes. */
        const val REPLACE_RATIO = 0.90
    }
}
