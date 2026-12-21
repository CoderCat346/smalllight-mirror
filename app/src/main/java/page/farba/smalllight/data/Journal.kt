package page.farba.smalllight.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import page.farba.smalllight.core.ErrorCode
import page.farba.smalllight.core.FileFingerprint
import page.farba.smalllight.core.MediaCandidate
import page.farba.smalllight.core.PathPolicy
import page.farba.smalllight.core.Policy
import java.io.File

/**
 * One row per file the engine has touched (ADR 0003).
 *
 * The key is `volume:path` of the file's current path. On an extension change
 * the row migrates from the old path to the new one. `status` is one of
 * `encoding`, `done`, `skipped` or `failed`; `errorCode` carries the engine
 * code as a wire string.
 */
@Entity(
    tableName = "journal",
    indices = [
        Index("status"),
        Index("sizeAfter"),
        Index("policyId"),
    ],
)
data class JournalEntity(
    @PrimaryKey val key: String,
    val volume: String,
    val path: String,
    val originalPath: String?,
    val targetPath: String?,
    val fingerprint: String?,
    val sizeBefore: Long,
    val sizeAfter: Long?,
    val mtimeBefore: Long,
    val mtimeAfter: Long?,
    val policyId: String,
    val status: String,
    val errorCode: String?,
    val errorMessage: String?,
    val updatedAt: Long,
)

@Dao
interface JournalDao {

    @Query("SELECT * FROM journal WHERE key = :key LIMIT 1")
    suspend fun get(key: String): JournalEntity?

    @Query("SELECT * FROM journal WHERE status = 'done' AND sizeAfter = :size AND policyId = :policyId LIMIT 64")
    suspend fun doneWithSize(size: Long, policyId: String): List<JournalEntity>

    @Query("SELECT * FROM journal WHERE status = 'encoding'")
    suspend fun interrupted(): List<JournalEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(row: JournalEntity)

    @Query("DELETE FROM journal WHERE key = :key")
    suspend fun deleteKey(key: String)

    @Query("DELETE FROM journal WHERE key = :key OR path = :path OR targetPath = :path")
    suspend fun deleteForPath(key: String, path: String): Int

    @Transaction
    suspend fun moveRow(oldKey: String, newRow: JournalEntity) {
        deleteKey(oldKey)
        upsert(newRow)
    }

    @Query("SELECT COUNT(*) FROM journal WHERE status = 'done'")
    suspend fun doneCount(): Int

    @Query("SELECT * FROM journal WHERE policyId = :policyId AND status IN ('done', 'skipped')")
    suspend fun handledForPolicy(policyId: String): List<JournalEntity>
}

@Database(entities = [JournalEntity::class], version = 1, exportSchema = false)
abstract class JournalDatabase : RoomDatabase() {
    abstract fun journalDao(): JournalDao

    companion object {
        @Volatile
        private var instance: JournalDatabase? = null

        fun get(context: Context): JournalDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    JournalDatabase::class.java,
                    "smalllight-journal.db",
                ).build().also { instance = it }
            }
        }
    }
}

/**
 * Journal rules: fast path by path+size+mtime, identity path by content
 * fingerprint for moved outputs, and crash recovery for rows stuck in
 * `encoding` (ADR 0003, 0005).
 */
class JournalRepository(context: Context) {

    private val dao = JournalDatabase.get(context).journalDao()

    sealed interface Handled {
        data object AlreadyDone : Handled
        data class Skipped(val code: ErrorCode, val message: String?) : Handled
    }

    data class SweepResult(val cleanedTempFiles: Int, val completedMoves: Int)

    fun key(volume: String, path: String): String = "$volume:$path"

    suspend fun findHandled(
        candidate: MediaCandidate,
        policy: Policy,
        file: File = File(candidate.path),
        checkIdentity: Boolean = true,
    ): Handled? = withContext(Dispatchers.IO) {
        val row = dao.get(key(candidate.volume, candidate.path))
        val currentMtime = file.lastModified() / 1000L
        if (row != null && row.policyId == policy.policyId) {
            when (row.status) {
                STATUS_DONE -> if (row.sizeAfter == file.length() && row.mtimeAfter == currentMtime) {
                    return@withContext Handled.AlreadyDone
                }

                STATUS_SKIPPED -> if (row.sizeBefore == file.length() && row.mtimeBefore == currentMtime) {
                    val code = ErrorCode.fromWire(row.errorCode) ?: ErrorCode.NoSavings
                    return@withContext Handled.Skipped(code, row.errorMessage)
                }
            }
        }

        // Identity path: a known output of this same policy at another path
        // (file was moved or renamed outside the app). Only files whose size
        // matches a recorded output are hashed, so the common scan stays cheap.
        if (checkIdentity) {
            val candidates = dao.doneWithSize(file.length(), policy.policyId)
            if (candidates.isNotEmpty()) {
                val fingerprint = FileFingerprint.compute(file)
                val match = candidates.firstOrNull {
                    it.key != key(candidate.volume, candidate.path) && it.fingerprint == fingerprint
                }
                if (match != null) return@withContext Handled.AlreadyDone
            }
        }
        null
    }

    /**
     * Fast, batch version for previews: only the path+size+mtime fast path,
     * no content hashing. Used to keep already-handled outputs out of the next
     * plan and out of the run's work list without making every scan hash files.
     */
    suspend fun handledPaths(
        policy: Policy,
        candidates: List<MediaCandidate>,
    ): Set<String> = withContext(Dispatchers.IO) {
        if (candidates.isEmpty()) return@withContext emptySet()
        val rows = dao.handledForPolicy(policy.policyId)
        if (rows.isEmpty()) return@withContext emptySet()
        val byKey = rows.associateBy { it.key }
        val out = HashSet<String>()
        for (candidate in candidates) {
            val row = byKey[key(candidate.volume, candidate.path)] ?: continue
            if (row.policyId != policy.policyId) continue
            val file = File(candidate.path)
            if (!file.isFile) continue
            val currentSize = file.length()
            val currentMtime = file.lastModified() / 1000L
            val match = when (row.status) {
                STATUS_DONE -> row.sizeAfter == currentSize && row.mtimeAfter == currentMtime
                STATUS_SKIPPED -> row.sizeBefore == currentSize && row.mtimeBefore == currentMtime
                else -> false
            }
            if (match) out += candidate.path
        }
        out
    }

    suspend fun beginEncoding(
        candidate: MediaCandidate,
        policy: Policy,
        targetPath: String,
    ) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val previous = dao.get(key(candidate.volume, candidate.path))
        val sourceMtime = mtimeSeconds(candidate)
        dao.upsert(
            JournalEntity(
                key = key(candidate.volume, candidate.path),
                volume = candidate.volume,
                path = candidate.path,
                originalPath = if (targetPath != candidate.path) candidate.path else previous?.originalPath,
                targetPath = if (targetPath != candidate.path) targetPath else null,
                fingerprint = null,
                sizeBefore = candidate.sizeBytes,
                sizeAfter = null,
                mtimeBefore = sourceMtime,
                mtimeAfter = null,
                policyId = policy.policyId,
                status = STATUS_ENCODING,
                errorCode = null,
                errorMessage = null,
                updatedAt = now,
            ),
        )
    }

    suspend fun recordCompressed(
        candidate: MediaCandidate,
        policy: Policy,
        targetPath: String,
        outputBytes: Long,
    ) = withContext(Dispatchers.IO) {
        val targetFile = File(targetPath)
        val oldKey = key(candidate.volume, candidate.path)
        val previous = dao.get(oldKey)
        val newKey = key(candidate.volume, targetPath)
        val fingerprint = try {
            // Hashing a large PDF would cost more than the journal saves; the
            // path fast path still protects it (ADR 0012).
            if (targetFile.length() <= MAX_FINGERPRINT_BYTES) {
                FileFingerprint.compute(targetFile)
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
        val modifiedSeconds = targetFile.lastModified() / 1000L
        val row = JournalEntity(
            key = newKey,
            volume = candidate.volume,
            path = targetPath,
            originalPath = if (targetPath != candidate.path) candidate.path else previous?.originalPath,
            targetPath = null,
            fingerprint = fingerprint,
            sizeBefore = candidate.sizeBytes,
            sizeAfter = outputBytes,
            mtimeBefore = candidate.dateModifiedSeconds,
            mtimeAfter = modifiedSeconds,
            policyId = policy.policyId,
            status = STATUS_DONE,
            errorCode = null,
            errorMessage = null,
            updatedAt = System.currentTimeMillis(),
        )
        if (newKey == oldKey) dao.upsert(row) else dao.moveRow(oldKey, row)
    }

    /** A file carrying our marker for this policy: treat as already done. */
    suspend fun recordAlreadyDone(
        candidate: MediaCandidate,
        policy: Policy,
        currentBytes: Long,
        currentMtimeSeconds: Long,
        fingerprint: String?,
    ) = withContext(Dispatchers.IO) {
        val k = key(candidate.volume, candidate.path)
        val previous = dao.get(k)
        dao.upsert(
            JournalEntity(
                key = k,
                volume = candidate.volume,
                path = candidate.path,
                originalPath = previous?.originalPath,
                targetPath = null,
                fingerprint = fingerprint,
                sizeBefore = previous?.sizeBefore ?: currentBytes,
                sizeAfter = currentBytes,
                mtimeBefore = previous?.mtimeBefore ?: currentMtimeSeconds,
                mtimeAfter = currentMtimeSeconds,
                policyId = policy.policyId,
                status = STATUS_DONE,
                errorCode = null,
                errorMessage = null,
                updatedAt = System.currentTimeMillis(),
            ),
        )
    }

    suspend fun recordSkipped(
        candidate: MediaCandidate,
        policy: Policy,
        code: ErrorCode,
        message: String?,
    ) = withContext(Dispatchers.IO) {
        val k = key(candidate.volume, candidate.path)
        dao.upsert(
            JournalEntity(
                key = k,
                volume = candidate.volume,
                path = candidate.path,
                originalPath = dao.get(k)?.originalPath,
                targetPath = null,
                fingerprint = null,
                sizeBefore = candidate.sizeBytes,
                sizeAfter = null,
                mtimeBefore = mtimeSeconds(candidate),
                mtimeAfter = null,
                policyId = policy.policyId,
                status = STATUS_SKIPPED,
                errorCode = code.wire,
                errorMessage = message,
                updatedAt = System.currentTimeMillis(),
            ),
        )
    }

    suspend fun recordFailed(
        candidate: MediaCandidate,
        policy: Policy,
        code: ErrorCode,
        message: String?,
    ) = withContext(Dispatchers.IO) {
        val k = key(candidate.volume, candidate.path)
        dao.upsert(
            JournalEntity(
                key = k,
                volume = candidate.volume,
                path = candidate.path,
                originalPath = dao.get(k)?.originalPath,
                targetPath = null,
                fingerprint = null,
                sizeBefore = candidate.sizeBytes,
                sizeAfter = null,
                mtimeBefore = mtimeSeconds(candidate),
                mtimeAfter = null,
                policyId = policy.policyId,
                status = STATUS_FAILED,
                errorCode = code.wire,
                errorMessage = message,
                updatedAt = System.currentTimeMillis(),
            ),
        )
    }

    /**
     * Clean up after a process death mid-file (ADR 0005). A row left in
     * `encoding` can mean:
     * - temp exists, original exists: delete temp, drop the row so the next
     *   run retries cleanly;
     * - the move already reached a new target path: remove the stale temp,
     *   delete the old original if it is still there, and migrate the row to
     *   the target as done;
     * - the same-path move already happened: drop the row and let the marker
     *   confirm it on the next run.
     */
    suspend fun sweepInterrupted(): SweepResult = withContext(Dispatchers.IO) {
        var cleaned = 0
        var completed = 0
        for (row in dao.interrupted()) {
            val source = File(row.path)
            val temp = File(PathPolicy.tempPathFor(row.path))
            if (temp.exists() && temp.delete()) cleaned++

            val target = row.targetPath?.takeIf { it != row.path }?.let { File(it) }
            when {
                target != null && target.isFile -> {
                    if (source.exists() && source.absolutePath != target.absolutePath) {
                        source.delete()
                    }
                    val newKey = key(row.volume, target.absolutePath)
                    dao.moveRow(
                        oldKey = row.key,
                        newRow = row.copy(
                            key = newKey,
                            path = target.absolutePath,
                            targetPath = null,
                            sizeAfter = target.length(),
                            mtimeAfter = target.lastModified() / 1000L,
                            fingerprint = try {
                                FileFingerprint.compute(target)
                            } catch (_: Exception) {
                                null
                            },
                            status = STATUS_DONE,
                            errorCode = null,
                            errorMessage = null,
                            updatedAt = System.currentTimeMillis(),
                        ),
                    )
                    completed++
                }

                else -> dao.deleteKey(row.key)
            }
        }
        SweepResult(cleaned, completed)
    }

    /**
     * Drop journal state that pointed at a duplicate copy removed by the
     * opt-in duplicate pass (ADR 0015). Rows for surviving files are kept.
     */
    suspend fun removePath(volume: String, path: String) = withContext(Dispatchers.IO) {
        dao.deleteForPath(key(volume, path), path)
    }

    private fun mtimeSeconds(candidate: MediaCandidate): Long {
        val file = File(candidate.path)
        return if (file.isFile) file.lastModified() / 1000L else candidate.dateModifiedSeconds
    }

    private companion object {
        const val MAX_FINGERPRINT_BYTES = 64L * 1024L * 1024L
        const val STATUS_ENCODING = "encoding"
        const val STATUS_DONE = "done"
        const val STATUS_SKIPPED = "skipped"
        const val STATUS_FAILED = "failed"
    }
}
