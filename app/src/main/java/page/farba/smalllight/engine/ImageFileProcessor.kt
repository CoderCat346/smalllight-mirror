package page.farba.smalllight.engine

import page.farba.smalllight.core.ErrorCode
import page.farba.smalllight.core.ImageEncoding
import page.farba.smalllight.core.PathPolicy
import page.farba.smalllight.core.Policy
import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Full per-file image pipeline (ADR 0005):
 *
 * encode to hidden temp → verify → copy metadata → fsync → atomic rename →
 * delete old file when the extension changed.
 *
 * The original is never touched until verification and metadata copy have
 * succeeded. If the target has a new name (`.jpg` → `.webp`), the temp is
 * atomically moved to the new name first and the old file is deleted after;
 * a crash between the two leaves a valid duplicate, never a lost photo.
 */
class ImageFileProcessor(
    private val engine: ImageEngine = ImageEngine(),
    private val verifier: ImageVerifier = ImageVerifier(),
    private val metadata: ImageMetadata = ImageMetadata(),
) {
    /** Data-layer hooks so MediaStore can mark a row pending around the move. */
    interface ReplaceHooks {
        fun beforeReplace(source: File, target: File) {}
        fun afterReplace(source: File, target: File, replaced: Boolean) {}
    }

    private object NoHooks : ReplaceHooks

    sealed interface Result {
        val sourceBytes: Long

        data class Compressed(
            val source: File,
            val target: File,
            val encoding: ImageEncoding,
            override val sourceBytes: Long,
            val outputBytes: Long,
            val outputWidth: Int,
            val outputHeight: Int,
            val sourceDeleted: Boolean,
            val warning: String?,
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
        target: File,
        policy: Policy,
        declaredMime: String? = null,
        hooks: ReplaceHooks = NoHooks,
    ): Result {
        val sourceBytes = if (source.isFile) source.length() else 0L
        if (!source.isFile) {
            return Result.Failed(ErrorCode.MissingSource, "Source file is missing", 0L)
        }
        if (source.parentFile?.absolutePath != target.parentFile?.absolutePath) {
            return Result.Failed(
                ErrorCode.ReplaceFailed,
                "Target must be in the same directory as the source",
                sourceBytes,
            )
        }

        val temp = File(PathPolicy.tempPathFor(source.absolutePath))
        if (temp.exists()) temp.delete()

        when (val encoded = engine.encode(source, temp, policy, declaredMime)) {
            is ImageEngine.Outcome.Skipped -> {
                temp.delete()
                return Result.Skipped(encoded.code, encoded.message, sourceBytes)
            }

            is ImageEngine.Outcome.Failed -> {
                temp.delete()
                return Result.Failed(encoded.code, encoded.message, sourceBytes)
            }

            is ImageEngine.Outcome.Encoded -> {
                val verified = verifier.verify(
                    sourceBytes = sourceBytes,
                    tempFile = temp,
                    encoding = encoded.encoding,
                    minSavingsRatio = policy.minSavingsRatio,
                )
                if (verified is ImageVerifier.Outcome.Failed) {
                    temp.delete()
                    return Result.Failed(verified.code, verified.message, sourceBytes)
                }

                if (!metadata.copy(source, temp, encoded.marker)) {
                    temp.delete()
                    return Result.Failed(
                        ErrorCode.MetadataFailed,
                        "Could not carry metadata onto the output",
                        sourceBytes,
                    )
                }

                try {
                    FileOutputStream(temp, true).use { it.fd.sync() }
                } catch (e: Exception) {
                    temp.delete()
                    return Result.Failed(
                        ErrorCode.ReplaceFailed,
                        e.message ?: "Could not flush output",
                        sourceBytes,
                    )
                }
                temp.setLastModified(source.lastModified())

                return moveIntoPlace(source, target, temp, encoded, sourceBytes, hooks)
            }
        }
    }

    private fun moveIntoPlace(
        source: File,
        target: File,
        temp: File,
        encoded: ImageEngine.Outcome.Encoded,
        sourceBytes: Long,
        hooks: ReplaceHooks,
    ): Result {
        val samePath = target.absolutePath == source.absolutePath
        try {
            if (samePath) {
                notifyBeforeReplace(hooks, source, target)
                atomicMove(temp, target, replace = true)
                notifyAfterReplace(hooks, source, target, true)
                return Result.Compressed(
                    source = source,
                    target = target,
                    encoding = encoded.encoding,
                    sourceBytes = sourceBytes,
                    outputBytes = encoded.outputBytes,
                    outputWidth = encoded.encoding.width,
                    outputHeight = encoded.encoding.height,
                    sourceDeleted = true,
                    warning = null,
                )
            }

            if (target.exists()) {
                temp.delete()
                return Result.Failed(
                    ErrorCode.ReplaceFailed,
                    "Target name became occupied during compression",
                    sourceBytes,
                )
            }
            notifyBeforeReplace(hooks, source, target)
            atomicMove(temp, target, replace = false)
            val deleted = source.delete()
            notifyAfterReplace(hooks, source, target, true)
            return Result.Compressed(
                source = source,
                target = target,
                encoding = encoded.encoding,
                sourceBytes = sourceBytes,
                outputBytes = encoded.outputBytes,
                outputWidth = encoded.encoding.width,
                outputHeight = encoded.encoding.height,
                sourceDeleted = deleted,
                warning = if (deleted) null else "Compressed file is saved, but the original could not be removed",
            )
        } catch (e: Exception) {
            temp.delete()
            notifyAfterReplace(hooks, source, target, false)
            return Result.Failed(
                ErrorCode.ReplaceFailed,
                e.message ?: "Could not move the encoded file into place",
                sourceBytes,
            )
        }
    }

    /** A failing hook must never undo or block a safe replace. */
    private fun notifyBeforeReplace(hooks: ReplaceHooks, source: File, target: File) {
        try {
            hooks.beforeReplace(source, target)
        } catch (_: Exception) {
            // Best effort: MediaStore pending state is cosmetic, the file move is not.
        }
    }

    private fun notifyAfterReplace(
        hooks: ReplaceHooks,
        source: File,
        target: File,
        replaced: Boolean,
    ) {
        try {
            hooks.afterReplace(source, target, replaced)
        } catch (_: Exception) {
            // Best effort: the engine's result is already decided.
        }
    }

    private fun atomicMove(from: File, to: File, replace: Boolean) {
        val options = if (replace) {
            arrayOf(StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } else {
            arrayOf(StandardCopyOption.ATOMIC_MOVE)
        }
        try {
            Files.move(from.toPath(), to.toPath(), *options)
        } catch (_: AtomicMoveNotSupportedException) {
            val fallback = if (replace) {
                arrayOf(StandardCopyOption.REPLACE_EXISTING)
            } else {
                emptyArray()
            }
            Files.move(from.toPath(), to.toPath(), *fallback)
        }
    }

    companion object {
        /** Resolves the output path for an image, avoiding collisions. */
        fun targetFor(source: File): File {
            val path = PathPolicy.targetPathForImage(source.absolutePath) { File(it).exists() }
            return File(path)
        }
    }
}
