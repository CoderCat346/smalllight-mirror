package page.farba.smalllight.engine

import android.content.Context
import page.farba.smalllight.core.ErrorCode
import page.farba.smalllight.core.PathPolicy
import page.farba.smalllight.core.Policy
import java.io.File
import java.io.FileOutputStream

/**
 * Full per-file PDF pipeline (ADR 0005, 0012):
 *
 * recompress images into a hidden temp → fsync → verify with PdfRenderer →
 * preserve mtime → atomic rename over the original.
 *
 * The source path never changes: a PDF keeps its name, so there is no
 * extension handling and no old-name deletion. A failure deletes the temp and
 * leaves the original untouched.
 */
class PdfFileProcessor(
    context: Context,
    private val engine: PdfEngine = PdfEngine(context),
    private val verifier: PdfVerifier = PdfVerifier(),
) {
    interface ReplaceHooks {
        fun beforeReplace(source: File, target: File) {}
        fun afterReplace(source: File, target: File, replaced: Boolean) {}
    }

    sealed interface Result {
        val sourceBytes: Long

        data class Compressed(
            val source: File,
            val outputBytes: Long,
            override val sourceBytes: Long,
            val pages: Int,
            val imagesReplaced: Int,
        ) : Result

        data class Skipped(
            val code: ErrorCode,
            val message: String,
            override val sourceBytes: Long,
        ) : Result

        data class Failed(
            val code: ErrorCode,
            val message: String,
            override val sourceBytes: Long,
        ) : Result
    }

    fun process(
        source: File,
        policy: Policy,
        hooks: ReplaceHooks? = null,
    ): Result {
        val sourceBytes = if (source.isFile) source.length() else 0L
        if (!source.isFile) {
            return Result.Failed(ErrorCode.MissingSource, "Source PDF is missing", 0L)
        }
        if (sourceBytes <= 0L) {
            return Result.Skipped(ErrorCode.NoSavings, "Source PDF is empty", sourceBytes)
        }

        val temp = File(PathPolicy.tempPathFor(source.absolutePath))
        if (temp.exists()) temp.delete()

        val outcome = engine.compress(source, temp, policy)
        when (outcome) {
            is PdfEngine.Outcome.Skipped -> {
                temp.delete()
                return Result.Skipped(outcome.code, outcome.message, sourceBytes)
            }

            is PdfEngine.Outcome.Failed -> {
                temp.delete()
                return Result.Failed(outcome.code, outcome.message, sourceBytes)
            }

            is PdfEngine.Outcome.Encoded -> {
                try {
                    FileOutputStream(temp, true).use { it.fd.sync() }
                } catch (e: Exception) {
                    temp.delete()
                    return Result.Failed(
                        ErrorCode.ReplaceFailed,
                        e.message ?: "Could not flush the recompressed PDF",
                        sourceBytes,
                    )
                }

                val verified = verifier.verify(
                    sourceBytes = sourceBytes,
                    tempFile = temp,
                    expectedPages = outcome.pages,
                    minSavingsRatio = policy.minSavingsRatio,
                )
                if (verified is PdfVerifier.Outcome.Failed) {
                    temp.delete()
                    return Result.Failed(verified.code, verified.message, sourceBytes)
                }

                temp.setLastModified(source.lastModified())
                return moveIntoPlace(source, temp, outcome, sourceBytes, hooks)
            }
        }
    }

    private fun moveIntoPlace(
        source: File,
        temp: File,
        encoded: PdfEngine.Outcome.Encoded,
        sourceBytes: Long,
        hooks: ReplaceHooks?,
    ): Result {
        val outputBytes = temp.length()
        try {
            notifyBefore(hooks, source)
            AtomicFiles.move(temp, source, replace = true)
            notifyAfter(hooks, source, true)
            return Result.Compressed(
                source = source,
                outputBytes = outputBytes,
                sourceBytes = sourceBytes,
                pages = encoded.pages,
                imagesReplaced = encoded.imagesReplaced,
            )
        } catch (e: Exception) {
            temp.delete()
            notifyAfter(hooks, source, false)
            return Result.Failed(
                ErrorCode.ReplaceFailed,
                e.message ?: "Could not move the recompressed PDF into place",
                sourceBytes,
            )
        }
    }

    private fun notifyBefore(hooks: ReplaceHooks?, source: File) {
        try {
            hooks?.beforeReplace(source, source)
        } catch (_: Exception) {
            // Hooks are best effort (ADR 0011).
        }
    }

    private fun notifyAfter(hooks: ReplaceHooks?, source: File, replaced: Boolean) {
        try {
            hooks?.afterReplace(source, source, replaced)
        } catch (_: Exception) {
            // The file move is already decided.
        }
    }
}
