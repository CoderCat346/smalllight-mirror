package page.farba.smalllight.core

/**
 * Compact snapshot of the MediaStore rows we care about, sorted by
 * (volume, id).
 *
 * Modelled on quick-search's in-memory file index: parallel primitive arrays
 * instead of a map of objects, cheap to build and cheap to diff. We keep only
 * what change detection needs (volume, id, size, mtime, kind). Full
 * [MediaCandidate] rows stay in the plan, not here.
 *
 * Row ids are only unique within a volume, so the key is (volume, id); the
 * same id on shared storage and an SD card is two different files.
 */
class LibrarySnapshot private constructor(
    private val volumes: Array<String>,
    private val ids: LongArray,
    private val sizes: LongArray,
    private val modified: LongArray,
    private val kinds: ByteArray,
) {
    val size: Int get() = ids.size
    val totalBytes: Long = sizes.sum()

    class Entry(
        val id: Long,
        val volume: String,
        val sizeBytes: Long,
        val modifiedSeconds: Long,
        val kind: MediaKind,
    )

    fun entryAt(index: Int): Entry = Entry(
        id = ids[index],
        volume = volumes[index],
        sizeBytes = sizes[index],
        modifiedSeconds = modified[index],
        kind = MediaKind.entries[kinds[index].toInt()],
    )

    /**
     * What changed between [previous] and this snapshot. A row counts as
     * changed when its size, modification time or kind differs.
     */
    data class Delta(
        val addedOrChangedKeys: Set<String>,
        val removedKeys: Set<String>,
        val unchanged: Int,
    ) {
        val hasChanges: Boolean get() = addedOrChangedKeys.isNotEmpty() || removedKeys.isNotEmpty()
    }

    private fun keyAt(index: Int): String = "${volumes[index]}:${ids[index]}"

    private fun compareAt(other: LibrarySnapshot, i: Int, j: Int): Int {
        val volumeOrder = volumes[i].compareTo(other.volumes[j])
        return if (volumeOrder != 0) volumeOrder else ids[i].compareTo(other.ids[j])
    }

    fun deltaFrom(previous: LibrarySnapshot): Delta {
        val addedOrChanged = HashSet<String>()
        val removed = HashSet<String>()
        var unchanged = 0
        var i = 0
        var j = 0
        while (i < ids.size && j < previous.ids.size) {
            val order = compareAt(previous, i, j)
            when {
                order < 0 -> {
                    addedOrChanged += keyAt(i)
                    i++
                }

                order > 0 -> {
                    removed += previous.keyAt(j)
                    j++
                }

                else -> {
                    val same = sizes[i] == previous.sizes[j] &&
                        modified[i] == previous.modified[j] &&
                        kinds[i] == previous.kinds[j]
                    if (same) unchanged++ else addedOrChanged += keyAt(i)
                    i++
                    j++
                }
            }
        }
        while (i < ids.size) {
            addedOrChanged += keyAt(i)
            i++
        }
        while (j < previous.ids.size) {
            removed += previous.keyAt(j)
            j++
        }
        return Delta(addedOrChanged, removed, unchanged)
    }

    companion object {
        val EMPTY = LibrarySnapshot(emptyArray(), LongArray(0), LongArray(0), LongArray(0), ByteArray(0))

        fun from(candidates: List<MediaCandidate>): LibrarySnapshot {
            if (candidates.isEmpty()) return EMPTY
            val sorted = candidates.sortedWith(
                compareBy<MediaCandidate> { it.volume }.thenBy { it.id },
            )
            return LibrarySnapshot(
                volumes = Array(sorted.size) { sorted[it].volume },
                ids = LongArray(sorted.size) { sorted[it].id },
                sizes = LongArray(sorted.size) { sorted[it].sizeBytes },
                modified = LongArray(sorted.size) { sorted[it].dateModifiedSeconds },
                kinds = ByteArray(sorted.size) { sorted[it].kind.ordinal.toByte() },
            )
        }
    }
}
