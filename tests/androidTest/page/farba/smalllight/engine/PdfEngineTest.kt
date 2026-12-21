package page.farba.smalllight.engine

import android.content.Context
import android.graphics.pdf.PdfRenderer
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.cos.COSInteger
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.common.PDStream
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.text.PDFTextStripper
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import page.farba.smalllight.TestFixtures
import page.farba.smalllight.core.CompressionMode
import page.farba.smalllight.core.ErrorCode
import page.farba.smalllight.core.Policy
import java.io.File

@RunWith(AndroidJUnit4::class)
class PdfEngineTest {

    private lateinit var context: Context
    private lateinit var workspace: File

    private fun spacePolicy() = Policy.forMode(CompressionMode.SpaceSaver, Build.VERSION.SDK_INT)

    @Before
    fun setUp() {
        context = TestFixtures.targetContext()
        workspace = TestFixtures.newWorkspace("pdf")
        PDFBoxResourceLoader.init(context.applicationContext)
    }

    @After
    fun tearDown() {
        TestFixtures.deleteRecursively(workspace)
    }

    @Test
    fun scannedPdfShrinksButKeepsPagesAndTextAndOpensInPdfRenderer() {
        val source = File(workspace, "scan-2p.pdf")
        val jpegBytes = TestFixtures.copyAsset("photo-wide.jpg", workspace, "wide-for-pdf.jpg").readBytes()
        buildImageAndTextPdf(source, jpegBytes, "Hello Small Light")
        val beforeBytes = source.length()
        val beforeHash = TestFixtures.sha256(source)

        val result = PdfFileProcessor(context).process(source, spacePolicy())

        assertTrue("Expected Compressed but was $result", result is PdfFileProcessor.Result.Compressed)
        result as PdfFileProcessor.Result.Compressed
        assertEquals(2, result.pages)
        assertEquals(1, result.imagesReplaced)
        assertTrue("PDF must shrink by at least the policy ratio", result.outputBytes < beforeBytes * 0.9)
        assertTrue("Source path keeps the replacement", source.isFile)
        assertTrue(source.length() < beforeBytes)
        assertTrue(beforeHash != TestFixtures.sha256(source))
        assertFalse(
            "Temp file must be gone after replace",
            File(page.farba.smalllight.core.PathPolicy.tempPathFor(source.absolutePath)).exists(),
        )

        PDDocument.load(source).use { document ->
            assertEquals(2, document.numberOfPages)
            val text = PDFTextStripper().getText(document)
            assertTrue("Text must still extract, was: $text", text.contains("Hello Small Light"))
        }

        ParcelFileDescriptor.open(source, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
            val renderer = PdfRenderer(descriptor)
            try {
                assertEquals(2, renderer.pageCount)
                val page = renderer.openPage(0)
                try {
                    val bitmap = android.graphics.Bitmap.createBitmap(
                        (page.width / 8).coerceAtLeast(1),
                        (page.height / 8).coerceAtLeast(1),
                        android.graphics.Bitmap.Config.ARGB_8888,
                    )
                    try {
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    } finally {
                        bitmap.recycle()
                    }
                } finally {
                    page.close()
                }
            } finally {
                renderer.close()
            }
        }
    }

    @Test
    fun encryptedPdfIsSkippedWithoutTouchingTheSource() {
        val source = File(workspace, "encrypted.pdf")
        buildEncryptedPdf(source)
        val beforeHash = TestFixtures.sha256(source)
        val temp = File(workspace, ".encrypted.pdf.smalllight.tmp")

        val result = PdfFileProcessor(context).process(source, spacePolicy())

        assertTrue("Encrypted PDF must be skipped, was $result", result is PdfFileProcessor.Result.Skipped)
        assertEquals(ErrorCode.UnsupportedFormat, (result as PdfFileProcessor.Result.Skipped).code)
        assertTrue(source.isFile)
        assertEquals(beforeHash, TestFixtures.sha256(source))
        assertFalse(temp.exists())
    }

    @Test
    fun jpeg2000ImageIsSkippedAndSourceIsLeftByteIdentical() {
        val source = File(workspace, "jpx.pdf")
        buildJpeg2000Pdf(source)
        val beforeHash = TestFixtures.sha256(source)
        val temp = File(workspace, ".jpx.pdf.smalllight.tmp")

        val result = PdfFileProcessor(context).process(source, spacePolicy())

        assertTrue("JPEG 2000 only PDF must be skipped, was $result", result is PdfFileProcessor.Result.Skipped)
        assertEquals(ErrorCode.NoSavings, (result as PdfFileProcessor.Result.Skipped).code)
        assertTrue(source.isFile)
        assertEquals(beforeHash, TestFixtures.sha256(source))
        assertFalse(temp.exists())
    }

    @Test
    fun badOutputIsRejectedByPdfRendererAndWrongPageCountFails() {
        val sourceBytes = 200_000L
        val garbage = File(workspace, "garbage.out").apply {
            writeBytes(ByteArray(20_000) { (it * 31 % 251).toByte() })
        }
        val rejectedGarbage = PdfVerifier().verify(
            sourceBytes = sourceBytes,
            tempFile = garbage,
            expectedPages = 1,
            minSavingsRatio = 0.10,
        )
        assertTrue("Garbage must not verify, was $rejectedGarbage", rejectedGarbage is PdfVerifier.Outcome.Failed)
        assertEquals(ErrorCode.VerifyFailed, (rejectedGarbage as PdfVerifier.Outcome.Failed).code)

        val onePage = File(workspace, "one-page.pdf")
        buildTextOnlyPdf(onePage, listOf("Only page"))
        val rejectedPages = PdfVerifier().verify(
            sourceBytes = sourceBytes,
            tempFile = onePage,
            expectedPages = 2,
            minSavingsRatio = 0.10,
        )
        assertTrue("Wrong page count must fail, was $rejectedPages", rejectedPages is PdfVerifier.Outcome.Failed)
        rejectedPages as PdfVerifier.Outcome.Failed
        assertTrue(
            "Error should mention the page mismatch, was ${rejectedPages.message}",
            rejectedPages.message.contains("pages", ignoreCase = true),
        )
    }

    @Test
    fun corruptPdfFailsDecodeAndLeavesSourceUntouched() {
        val source = TestFixtures.copyAsset("notes.txt", workspace, "broken.pdf")
        val beforeHash = TestFixtures.sha256(source)
        val beforeMtime = source.lastModified()
        val temp = File(workspace, ".broken.pdf.smalllight.tmp")

        val result = PdfFileProcessor(context).process(source, spacePolicy())

        assertTrue("Non-PDF must fail, was $result", result is PdfFileProcessor.Result.Failed)
        assertEquals(ErrorCode.DecodeFailed, (result as PdfFileProcessor.Result.Failed).code)
        assertTrue(source.isFile)
        assertEquals(beforeHash, TestFixtures.sha256(source))
        assertEquals(beforeMtime, source.lastModified())
        assertFalse(temp.exists())
    }

    private fun buildImageAndTextPdf(target: File, jpegBytes: ByteArray, text: String) {
        val document = PDDocument()
        try {
            val imagePage = PDPage()
            document.addPage(imagePage)
            val image = JPEGFactory.createFromByteArray(document, jpegBytes)
            val imageStream = PDPageContentStream(document, imagePage)
            try {
                imageStream.drawImage(image, 36f, 36f, 540f, 405f)
            } finally {
                imageStream.close()
            }

            val textPage = PDPage()
            document.addPage(textPage)
            val textStream = PDPageContentStream(document, textPage)
            try {
                textStream.beginText()
                textStream.setFont(PDType1Font.HELVETICA, 14f)
                textStream.newLineAtOffset(72f, 700f)
                textStream.showText(text)
                textStream.endText()
            } finally {
                textStream.close()
            }
            document.save(target)
        } finally {
            document.close()
        }
    }

    private fun buildTextOnlyPdf(target: File, lines: List<String>) {
        val document = PDDocument()
        try {
            for (line in lines) {
                val page = PDPage()
                document.addPage(page)
                val stream = PDPageContentStream(document, page)
                try {
                    stream.beginText()
                    stream.setFont(PDType1Font.HELVETICA, 12f)
                    stream.newLineAtOffset(72f, 700f)
                    stream.showText(line)
                    stream.endText()
                } finally {
                    stream.close()
                }
            }
            document.save(target)
        } finally {
            document.close()
        }
    }

    private fun buildEncryptedPdf(target: File) {
        val document = PDDocument()
        try {
            val page = PDPage()
            document.addPage(page)
            val stream = PDPageContentStream(document, page)
            try {
                stream.beginText()
                stream.setFont(PDType1Font.HELVETICA, 12f)
                stream.newLineAtOffset(72f, 700f)
                stream.showText("Protected")
                stream.endText()
            } finally {
                stream.close()
            }
            val policy = StandardProtectionPolicy("smalllight-owner", "", AccessPermission())
            policy.setEncryptionKeyLength(128)
            document.protect(policy)
            document.save(target)
        } finally {
            document.close()
        }
    }

    private fun buildJpeg2000Pdf(target: File) {
        val document = PDDocument()
        try {
            val page = PDPage()
            document.addPage(page)
            val resources = PDResources()

            val stream = COSStream()
            stream.createOutputStream().use { output ->
                output.write(ByteArray(130_000) { index -> (index % 251).toByte() })
            }
            stream.setItem(COSName.TYPE, COSName.XOBJECT)
            stream.setItem(COSName.SUBTYPE, COSName.IMAGE)
            stream.setItem(COSName.WIDTH, COSInteger.get(1200))
            stream.setItem(COSName.HEIGHT, COSInteger.get(900))
            stream.setItem(COSName.COLORSPACE, COSName.DEVICERGB)
            stream.setItem(COSName.BITS_PER_COMPONENT, COSInteger.get(8))
            stream.setItem(COSName.FILTER, COSName.JPX_DECODE)

            val image = PDImageXObject(PDStream(stream), resources)
            resources.put(COSName.getPDFName("ImJpx"), image)
            page.resources = resources
            document.save(target)
        } finally {
            document.close()
        }
    }
}
