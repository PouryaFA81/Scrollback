// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Pourya FA
package app.scrollback.files

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.IOException
import java.io.InputStream

/** Where a paste is: the item being copied and bytes done/total over the whole paste (total 0 = unknown). */
data class PasteProgress(val name: String, val doneBytes: Long, val totalBytes: Long)

/**
 * Copies files and folders between any two [FileBackend]s (device, granted folder, SFTP/SMB).
 * - Cancelling the coroutine stops between 256 KB blocks and removes the half-written copy.
 * - Every file is checked after writing (the destination must list with the size that was written), so a
 *   Move can delete the source only after a verified copy.
 */
class FileCopier(
    private val backendFor: (FileNode) -> FileBackend,
    private val openInput: (FileNode) -> InputStream? = { backendFor(it).openInput(it) },
) {
    private var done = 0L
    private var total = 0L
    private var report: (PasteProgress) -> Unit = {}

    /** Sum of file sizes below [nodes], for the progress bar. */
    fun totalSize(nodes: List<FileNode>): Long = nodes.sumOf { n ->
        if (n.isDir) runCatching { totalSize(backendFor(n).list(n)) }.getOrDefault(0L) else n.size
    }

    /** Copies [src] into [destDir] under a free name. True only when everything was written and verified. */
    suspend fun copy(src: FileNode, destDir: FileNode, totalBytes: Long, onProgress: (PasteProgress) -> Unit): Boolean {
        total = totalBytes; report = onProgress
        return copyNode(src, destDir)
    }

    private suspend fun copyNode(src: FileNode, destDir: FileNode): Boolean {
        currentCoroutineContext().ensureActive()
        val db = backendFor(destDir)
        val existing = db.list(destDir).map { it.name.lowercase() }.toSet()
        val name = FileNames.unique(src.name, src.isDir) { it.lowercase() in existing }
        if (src.isDir) {
            val newDir = db.createDir(destDir, name) ?: return false
            val ok = try {
                backendFor(src).list(src).all { copyNode(it, newDir) }
            } catch (e: Throwable) { db.delete(newDir); throw e }
            if (!ok) db.delete(newDir)
            return ok
        }
        val input = openInput(src) ?: return false
        val created = runCatching { db.createFile(destDir, name, src.mime.ifBlank { Mime.guess(name) }) }.getOrNull()
        if (created == null) { input.close(); return false }
        val (node, out) = created
        var written = 0L
        val ok = try {
            input.use { i -> out.use { o ->
                val buf = ByteArray(256 * 1024)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = i.read(buf)
                    if (n < 0) break
                    o.write(buf, 0, n)
                    written += n; done += n
                    report(PasteProgress(src.name, done, total))
                }
            } }
            verified(db, destDir, name, written)
        } catch (e: Throwable) {
            runCatching { db.delete(node) }
            if (e is kotlin.coroutines.cancellation.CancellationException) throw e
            if (e is IOException || e is RuntimeException) return false
            throw e
        }
        if (!ok) runCatching { db.delete(node) }
        return ok
    }

    private fun verified(db: FileBackend, dir: FileNode, name: String, written: Long): Boolean =
        runCatching { db.list(dir).firstOrNull { it.name == name }?.size == written }.getOrDefault(false)
}
