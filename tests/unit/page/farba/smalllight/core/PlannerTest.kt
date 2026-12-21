package page.farba.smalllight.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlannerTest {

    private val planner = Planner()
    private val policy = Policy.spaceSaver
    private val mb = 1024L * 1024L

    private fun candidate(
        id: Long,
        kind: MediaKind,
        sizeBytes: Long,
        width: Int = 4032,
        height: Int = 3024,
        durationMs: Long = 0,
        mime: String = when (kind) {
            MediaKind.Image -> "image/jpeg"
            MediaKind.Video -> "video/mp4"
            MediaKind.Pdf -> "application/pdf"
        },
        path: String = "/storage/emulated/0/DCIM/file$id",
    ) = MediaCandidate(
        id = id,
        path = path,
        displayName = "file$id",
        sizeBytes = sizeBytes,
        kind = kind,
        mimeType = mime,
        dateModifiedSeconds = 1_700_000_000,
        width = width,
        height = height,
        durationMs = durationMs,
    )

    @Test
    fun `empty library makes an empty plan`() {
        val plan = planner.plan(emptyList(), policy)

        assertEquals(0, plan.scannedCount)
        assertEquals(0L, plan.scannedBytes)
        assertEquals(0L, plan.estimatedSavingsBytes)
        assertTrue(plan.eligible.isEmpty())
        assertTrue(plan.pending.isEmpty())
        assertTrue(plan.skipped.isEmpty())
    }

    @Test
    fun `plan partitions files and adds up savings`() {
        val candidates = listOf(
            candidate(1, MediaKind.Image, 4 * mb),                          // compress
            candidate(2, MediaKind.Image, 300 * 1024L),                     // too small
            candidate(3, MediaKind.Video, 150 * mb, 3840, 2160, 30_000),     // compress
            candidate(4, MediaKind.Video, 800 * 1024L, 640, 360, 10_000),   // already efficient
            candidate(5, MediaKind.Pdf, 2 * mb),                              // compress (estimated)
            candidate(6, MediaKind.Image, 3 * mb, mime = "image/gif"),       // unsupported
        )

        val plan = planner.plan(candidates, policy)

        assertEquals(6, plan.scannedCount)
        assertEquals(3, plan.eligible.size)
        assertEquals(0, plan.pending.size)
        assertEquals(3, plan.skipped.size)

        assertEquals(1, plan.eligibleCountOf(MediaKind.Image))
        assertEquals(1, plan.eligibleCountOf(MediaKind.Video))
        assertEquals(1, plan.eligibleCountOf(MediaKind.Pdf))
        assertEquals(0, plan.pendingCountOf(MediaKind.Pdf))
        assertEquals(3, plan.scannedCountOf(MediaKind.Image))
        assertEquals(2, plan.scannedCountOf(MediaKind.Video))
        assertEquals(1, plan.scannedCountOf(MediaKind.Pdf))

        val expectedSource = 4 * mb + 150 * mb + 2 * mb
        assertEquals(expectedSource, plan.eligibleSourceBytes)
        assertEquals(
            candidates.sumOf { it.sizeBytes },
            plan.scannedBytes,
        )
        assertEquals(plan.eligibleSourceBytes - plan.estimatedBytesAfter, plan.estimatedSavingsBytes)
        assertTrue(plan.estimatedSavingsBytes > 100 * mb)

        val skipReasons = plan.skipped.map { (it.decision as Decision.Skip).reason }.toSet()
        assertEquals(setOf(SkipReason.TooSmall, SkipReason.AlreadyEfficient, SkipReason.UnsupportedFormat), skipReasons)
    }

    @Test
    fun `skipped files never count towards savings`() {
        val plan = planner.plan(listOf(candidate(1, MediaKind.Image, 300 * 1024L)), policy)

        assertEquals(1, plan.skipped.size)
        assertTrue(plan.eligible.isEmpty())
        assertEquals(0L, plan.estimatedSavingsBytes)
    }

    @Test
    fun `execution order puts images first, then pdfs, then videos, smallest first`() {
        val candidates = listOf(
            candidate(1, MediaKind.Video, 150 * mb, 3840, 2160, 30_000),
            candidate(2, MediaKind.Image, 6 * mb),
            candidate(3, MediaKind.Image, 2 * mb),
            candidate(4, MediaKind.Video, 60 * mb, 1920, 1080, 20_000),
        )

        val order = planner.plan(candidates, policy).executionOrder().map { it.candidate.id }

        assertEquals(listOf(3L, 2L, 4L, 1L), order)
    }

    @Test
    fun `top savings lists the biggest wins first and respects the limit`() {
        val candidates = listOf(
            candidate(1, MediaKind.Image, 4 * mb),
            candidate(2, MediaKind.Video, 150 * mb, 3840, 2160, 30_000),
            candidate(3, MediaKind.Image, 300 * 1024L), // skipped, must not appear
        )

        val plan = planner.plan(candidates, policy)
        val top = plan.topSavings(1)

        assertEquals(1, top.size)
        assertEquals(2L, top.first().candidate.id)
        assertEquals(2, plan.topSavings(10).size)
    }

    @Test
    fun `excluded path prefixes are skipped without being estimated`() {
        val candidates = listOf(
            candidate(1, MediaKind.Image, 4 * mb, path = "/storage/emulated/0/Private/keep/photo.jpg"),
            candidate(2, MediaKind.Image, 4 * mb, path = "/storage/emulated/0/DCIM/photo.jpg"),
        )

        val plan = planner.plan(candidates, policy, excludedPathPrefixes = listOf("/storage/emulated/0/Private/"))

        assertEquals(1, plan.eligible.size)
        assertEquals(2L, plan.eligible.single().candidate.id)
        val excluded = plan.skipped.single()
        assertEquals(1L, excluded.candidate.id)
        assertEquals(Decision.Skip(SkipReason.Excluded), excluded.decision)
    }

    @Test
    fun `handled paths are skipped instead of being offered again`() {
        val kept = candidate(1, MediaKind.Image, 4 * mb, path = "/storage/emulated/0/DCIM/a.jpg")
        val handled = candidate(2, MediaKind.Image, 4 * mb, path = "/storage/emulated/0/DCIM/b.jpg")

        val plan = planner.plan(
            listOf(kept, handled),
            policy,
            handledPaths = setOf(handled.path),
        )

        assertEquals(1, plan.eligible.size)
        assertEquals(1L, plan.eligible.single().candidate.id)
        val skipped = plan.skipped.single()
        assertEquals(2L, skipped.candidate.id)
        assertEquals(Decision.Skip(SkipReason.AlreadyEfficient), skipped.decision)
    }
}
