package page.farba.smalllight

import android.content.Context
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.security.MessageDigest

object TestFixtures {

    fun testContext(): Context = InstrumentationRegistry.getInstrumentation().context

    fun targetContext(): Context = InstrumentationRegistry.getInstrumentation().targetContext

    fun copyAsset(assetName: String, directory: File, destinationName: String = assetName): File {
        require(directory.exists() || directory.mkdirs()) { "Could not create $directory" }
        val destination = File(directory, destinationName)
        testContext().assets.open(assetName).use { input ->
            destination.outputStream().use { output -> input.copyTo(output) }
        }
        return destination
    }

    fun newWorkspace(label: String): File {
        val dir = File(targetContext().cacheDir, "sl-test-$label-${System.nanoTime()}")
        dir.mkdirs()
        return dir
    }

    fun deleteRecursively(file: File) {
        if (file.isDirectory) file.listFiles()?.forEach(::deleteRecursively)
        file.delete()
    }

    fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
