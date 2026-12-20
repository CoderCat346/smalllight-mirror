package page.farba.smalllight.core

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * `core/` is the layer that must stay testable without a phone (ADR 0001).
 * If someone imports Android or AndroidX there, the build fails here.
 */
class ArchitectureTest {

    @Test
    fun `core has no android or androidx imports`() {
        val coreDir = File("src/main/java/page/farba/smalllight/core")
        assertTrue("core directory not found at ${coreDir.absolutePath}", coreDir.isDirectory)

        val offenders = coreDir.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .flatMap { file ->
                file.readLines().mapIndexedNotNull { index, line ->
                    val trimmed = line.trim()
                    if (trimmed.startsWith("import android.") || trimmed.startsWith("import androidx.")) {
                        "${file.name}:${index + 1}: $trimmed"
                    } else {
                        null
                    }
                }
            }
            .toList()

        assertTrue("core/ must stay pure Kotlin, found: $offenders", offenders.isEmpty())
    }
}
