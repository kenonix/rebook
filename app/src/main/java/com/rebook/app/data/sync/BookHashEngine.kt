package com.rebook.app.data.sync

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.io.RandomAccessFile
import java.security.MessageDigest

data class BookFileHashes(
    val fileSize: Long,
    val quickHash: String,
    val contentHash: String
)

/**
 * Content-addressable book hashing engine shared by:
 * - LibraryRepository (import/rescan deduplication & move relinking)
 * - BookIntegrityChecker (auto-relinking moved files without losing annotations/progress)
 * - SftpSyncManager (3-way move detection & hash-based sync without duplication)
 *
 * Uses Rust + Rayon zero-copy FD batch hashing when available, with an identical
 * pure-Kotlin SHA-256 fallback producing byte-for-byte matching hashes.
 */
object BookHashEngine {
    const val QUICK_HASH_CHUNK_LEN: Int = 65_536 // 64 KiB head + 64 KiB tail

    private val HEX_CHARS = "0123456789abcdef".toCharArray()

    private fun bytesToHex(bytes: ByteArray): String {
        val out = CharArray(bytes.size * 2)
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            out[i * 2] = HEX_CHARS[v ushr 4]
            out[i * 2 + 1] = HEX_CHARS[v and 0x0F]
        }
        return String(out)
    }

    /**
     * Computes canonical `quickHash` from `(fileSize, head, tail)`:
     * `SHA256("q1:<fileSize>:" || head || tail)`
     * Matches Rust `compute_quick_hash_from_slices` byte-for-byte.
     */
    fun computeQuickHashFromHeadAndTail(
        fileSize: Long,
        head: ByteArray,
        tail: ByteArray = ByteArray(0)
    ): String {
        val md = MessageDigest.getInstance("SHA-256")
        md.update("q1:$fileSize:".toByteArray(Charsets.US_ASCII))
        md.update(head)
        if (tail.isNotEmpty()) {
            md.update(tail)
        }
        return bytesToHex(md.digest())
    }

    fun computeFullSha256(bytes: ByteArray): String {
        val md = MessageDigest.getInstance("SHA-256")
        md.update(bytes)
        return bytesToHex(md.digest())
    }

    /**
     * Single-pass streaming hash over any InputStream (computes both full SHA-256 and quickHash).
     */
    fun computeFromStream(input: InputStream): BookFileHashes? {
        val fullMd = MessageDigest.getInstance("SHA-256")
        val headLimit = QUICK_HASH_CHUNK_LEN * 2
        val headBuf = ByteArray(headLimit)
        var headLen = 0
        val tailRing = ByteArray(QUICK_HASH_CHUNK_LEN)
        var tailPos = 0
        var totalSize = 0L
        val buf = ByteArray(65_536)

        while (true) {
            val n = input.read(buf)
            if (n <= 0) break
            fullMd.update(buf, 0, n)

            if (headLen < headLimit) {
                val take = minOf(headLimit - headLen, n)
                System.arraycopy(buf, 0, headBuf, headLen, take)
                headLen += take
            }

            if (n >= QUICK_HASH_CHUNK_LEN) {
                System.arraycopy(buf, n - QUICK_HASH_CHUNK_LEN, tailRing, 0, QUICK_HASH_CHUNK_LEN)
                tailPos = 0
            } else {
                val firstPart = minOf(QUICK_HASH_CHUNK_LEN - tailPos, n)
                System.arraycopy(buf, 0, tailRing, tailPos, firstPart)
                val rem = n - firstPart
                if (rem > 0) {
                    System.arraycopy(buf, firstPart, tailRing, 0, rem)
                }
                tailPos = (tailPos + n) % QUICK_HASH_CHUNK_LEN
            }

            totalSize += n.toLong()
        }

        if (totalSize <= 0L) return null
        val contentHash = bytesToHex(fullMd.digest())
        val quickHash = if (totalSize <= headLimit.toLong()) {
            computeQuickHashFromHeadAndTail(totalSize, headBuf.copyOf(totalSize.toInt()))
        } else {
            val orderedTail = ByteArray(QUICK_HASH_CHUNK_LEN)
            val firstLen = QUICK_HASH_CHUNK_LEN - tailPos
            System.arraycopy(tailRing, tailPos, orderedTail, 0, firstLen)
            if (tailPos > 0) {
                System.arraycopy(tailRing, 0, orderedTail, firstLen, tailPos)
            }
            computeQuickHashFromHeadAndTail(totalSize, headBuf.copyOf(QUICK_HASH_CHUNK_LEN), orderedTail)
        }
        return BookFileHashes(fileSize = totalSize, quickHash = quickHash, contentHash = contentHash)
    }

    /**
     * Computes hashes for a local disk [File].
     * When [computeFullHash] is false and file > 128 KiB, performs only 2 seeks (head 64 KiB + tail 64 KiB).
     */
    fun computeForFile(file: File, computeFullHash: Boolean = true): BookFileHashes? {
        if (!file.isFile) return null
        val nativeRes = runCatching {
            uniffi.rebook_core.hashBooksBatchNative(
                listOf(
                    uniffi.rebook_core.NativeHashTask(
                        taskId = 1L,
                        fd = -1,
                        filePath = file.absolutePath,
                        computeFullHash = computeFullHash
                    )
                )
            ).firstOrNull()
        }.getOrNull()
        val qh = nativeRes?.quickHash
        if (nativeRes != null && nativeRes.fileSize > 0UL && !qh.isNullOrBlank()) {
            return BookFileHashes(
                fileSize = nativeRes.fileSize.toLong(),
                quickHash = qh,
                contentHash = nativeRes.contentHash.orEmpty()
            )
        }
        return computeForFileKotlin(file, computeFullHash)
    }

    private fun computeForFileKotlin(file: File, computeFullHash: Boolean): BookFileHashes? {
        if (!file.isFile) return null
        val size = file.length()
        if (size <= 0L) return null
        if (!computeFullHash && size > QUICK_HASH_CHUNK_LEN * 2L) {
            return runCatching {
                RandomAccessFile(file, "r").use { raf ->
                    val head = ByteArray(QUICK_HASH_CHUNK_LEN)
                    raf.seek(0L)
                    raf.readFully(head)
                    val tail = ByteArray(QUICK_HASH_CHUNK_LEN)
                    raf.seek(size - QUICK_HASH_CHUNK_LEN.toLong())
                    raf.readFully(tail)
                    BookFileHashes(
                        fileSize = size,
                        quickHash = computeQuickHashFromHeadAndTail(size, head, tail),
                        contentHash = ""
                    )
                }
            }.getOrNull()
        }
        return runCatching {
            FileInputStream(file).use { fis -> computeFromStream(fis) }
        }.getOrNull()
    }

    fun computeForUri(
        context: Context,
        sourceUri: String,
        computeFullHash: Boolean = true
    ): BookFileHashes? {
        if (sourceUri.isBlank()) return null
        if (!sourceUri.startsWith("content://")) {
            val path = if (sourceUri.startsWith("file://")) Uri.parse(sourceUri).path.orEmpty() else sourceUri
            return if (path.isNotBlank()) computeForFile(File(path), computeFullHash) else null
        }

        val pfd = runCatching {
            context.contentResolver.openFileDescriptor(Uri.parse(sourceUri), "r")
        }.getOrNull()
        if (pfd != null) {
            val detachedFd = pfd.detachFd()
            val nativeRes = runCatching {
                uniffi.rebook_core.hashBooksBatchNative(
                    listOf(
                        uniffi.rebook_core.NativeHashTask(
                            taskId = 1L,
                            fd = detachedFd,
                            filePath = "",
                            computeFullHash = computeFullHash
                        )
                    )
                ).firstOrNull()
            }.getOrNull()
            val qh = nativeRes?.quickHash
            if (nativeRes != null && nativeRes.fileSize > 0UL && !qh.isNullOrBlank()) {
                return BookFileHashes(
                    fileSize = nativeRes.fileSize.toLong(),
                    quickHash = qh,
                    contentHash = nativeRes.contentHash.orEmpty()
                )
            }
            if (nativeRes == null) {
                runCatching { android.os.ParcelFileDescriptor.adoptFd(detachedFd).close() }
            }
        }

        return runCatching {
            context.contentResolver.openInputStream(Uri.parse(sourceUri))?.use { ins ->
                computeFromStream(ins)
            }
        }.getOrNull()
    }

    /**
     * Multi-threaded batch hashing via Rust + Rayon pinned to [workers] parallel threads
     * (32 FDs per chunk to stay well below Android FD limits), with parallel SAF FD opening,
     * live chunk progress callback, and automatic pure-Kotlin coroutine fallback.
     *
     * @param items list of (taskId, sourceUri)
     * @param workers parallel worker count (matches SFTP parallelWorkers setting, 1..16)
     */
    suspend fun computeBatch(
        context: Context,
        items: List<Pair<Long, String>>,
        computeFullHash: Boolean = true,
        workers: Int = 4,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }
    ): Map<Long, BookFileHashes> = withContext(Dispatchers.IO) {
        if (items.isEmpty()) return@withContext emptyMap()
        val effWorkers = workers.coerceIn(1, 16)
        val resultMap = HashMap<Long, BookFileHashes>(items.size)
        val total = items.size
        var completed = 0
        val chunkSize = 32

        for (chunk in items.chunked(chunkSize)) {
            val uriById = chunk.toMap()
            val openSem = Semaphore(effWorkers)

            // Open SAF file descriptors in parallel across [effWorkers] IO workers
            val openedTasks = coroutineScope {
                chunk.map { (id, src) ->
                    async(Dispatchers.IO) {
                        openSem.withPermit {
                            if (src.isBlank()) return@withPermit null
                            if (src.startsWith("content://")) {
                                val pfd = runCatching {
                                    context.contentResolver.openFileDescriptor(Uri.parse(src), "r")
                                }.getOrNull()
                                if (pfd != null) {
                                    uniffi.rebook_core.NativeHashTask(
                                        taskId = id,
                                        fd = pfd.detachFd(),
                                        filePath = "",
                                        computeFullHash = computeFullHash
                                    ) to null
                                } else {
                                    null to (id to src)
                                }
                            } else {
                                val path = if (src.startsWith("file://")) Uri.parse(src).path.orEmpty() else src
                                if (path.isNotBlank() && File(path).isFile) {
                                    uniffi.rebook_core.NativeHashTask(
                                        taskId = id,
                                        fd = -1,
                                        filePath = path,
                                        computeFullHash = computeFullHash
                                    ) to null
                                } else {
                                    null
                                }
                            }
                        }
                    }
                }.awaitAll().filterNotNull()
            }

            val nativeTasks = ArrayList<uniffi.rebook_core.NativeHashTask>(openedTasks.size)
            val fallbackItems = mutableListOf<Pair<Long, String>>()
            for ((nt, fb) in openedTasks) {
                if (nt != null) nativeTasks.add(nt)
                if (fb != null) fallbackItems.add(fb)
            }

            if (nativeTasks.isNotEmpty()) {
                val nativeResults = runCatching {
                    uniffi.rebook_core.hashBooksBatchWithThreadsNative(nativeTasks, effWorkers.toUInt())
                }.getOrNull()

                if (nativeResults != null) {
                    for (r in nativeResults) {
                        val qh = r.quickHash
                        if (r.fileSize > 0UL && !qh.isNullOrBlank()) {
                            resultMap[r.taskId] = BookFileHashes(
                                fileSize = r.fileSize.toLong(),
                                quickHash = qh,
                                contentHash = r.contentHash.orEmpty()
                            )
                        } else {
                            uriById[r.taskId]?.let { fallbackItems.add(r.taskId to it) }
                        }
                    }
                } else {
                    for (t in nativeTasks) {
                        if (t.fd >= 0) {
                            runCatching { android.os.ParcelFileDescriptor.adoptFd(t.fd).close() }
                        }
                        uriById[t.taskId]?.let { fallbackItems.add(t.taskId to it) }
                    }
                }
            }

            if (fallbackItems.isNotEmpty()) {
                val sem = Semaphore(effWorkers)
                val fb = coroutineScope {
                    fallbackItems.map { (id, src) ->
                        async(Dispatchers.IO) {
                            sem.withPermit {
                                val computed = if (!src.startsWith("content://")) {
                                    val path = if (src.startsWith("file://")) Uri.parse(src).path.orEmpty() else src
                                    if (path.isNotBlank()) computeForFileKotlin(File(path), computeFullHash) else null
                                } else {
                                    runCatching {
                                        context.contentResolver.openInputStream(Uri.parse(src))?.use { ins ->
                                            computeFromStream(ins)
                                        }
                                    }.getOrNull()
                                }
                                if (computed != null) id to computed else null
                            }
                        }
                    }.awaitAll().filterNotNull()
                }
                for ((id, h) in fb) {
                    resultMap[id] = h
                }
            }

            completed += chunk.size
            onProgress(completed.coerceAtMost(total), total)
        }

        resultMap
    }
}
