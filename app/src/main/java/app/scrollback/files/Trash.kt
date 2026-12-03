// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Pourya FA
package app.scrollback.files

import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.MediaStore
import app.scrollback.data.db.AppDatabase
import app.scrollback.data.db.TrashEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/**
 * Device Trash (0.16). Deleting a local file moves it into a hidden `.ScrollbackTrash/<slot>/` folder on the
 * same storage (a rename, so no copying); Restore moves it back and [purgeExpired] deletes it for good after
 * [KEEP_MS]. Server files are not trashed: they are deleted on the server as before.
 */
class Trash(private val context: Context, db: AppDatabase) {
    private val dao = db.trash()
    private val mediaDao = db.media()
    private val resolver = context.contentResolver

    fun entries() = dao.observe()

    /** Moves [node] (RAW, SAF, or a MediaStore row with all-files access) to the Trash. False means nothing was changed. */
    suspend fun put(node: FileNode, mediaId: Long? = null): Boolean = withContext(Dispatchers.IO) {
        val n = if (node.kind == NodeKind.MEDIA) mediaFile(node)?.let { FileNode.raw(it) } ?: return@withContext false else node
        val now = System.currentTimeMillis()
        val slot = "$now-${UUID.randomUUID().toString().take(8)}"
        val entry = runCatching {
            when (n.kind) {
                NodeKind.RAW -> putRaw(n, slot, now)
                NodeKind.SAF -> putSaf(n, slot, now)
                else -> null
            }
        }.getOrNull() ?: return@withContext false
        dao.insert(entry.copy(mediaId = mediaId))
        mediaId?.let { mediaDao.setMissing(listOf(it), true) }
        true
    }

    /** Moves the item back to its folder (renamed "name (1)" if that name is taken). */
    suspend fun restore(e: TrashEntity): Boolean = withContext(Dispatchers.IO) {
        val name = runCatching { if (e.kind == NodeKind.RAW.name) restoreRaw(e) else restoreSaf(e) }.getOrNull() ?: return@withContext false
        dao.delete(e.id)
        // A renamed restore is a new file to the feed; the next scan picks it up.
        if (name == e.name) e.mediaId?.let { mediaDao.setMissing(listOf(it), false) }
        true
    }

    suspend fun deleteForever(e: TrashEntity) = withContext(Dispatchers.IO) {
        runCatching {
            if (e.kind == NodeKind.RAW.name) File(e.slotId).deleteRecursively()
            else e.treeUri?.let { DocumentsContract.deleteDocument(resolver, doc(it, e.slotId)) }
        }
        dao.delete(e.id)
    }

    suspend fun purgeExpired(now: Long = System.currentTimeMillis()) {
        dao.olderThan(now - KEEP_MS).forEach { deleteForever(it) }
    }

    // ---- RAW (java.io.File) ----

    private fun putRaw(n: FileNode, slot: String, now: Long): TrashEntity? {
        val f = File(n.id)
        val root = context.getSystemService(StorageManager::class.java).getStorageVolume(f)?.directory ?: return null
        val trash = File(root, DIR)
        val dir = File(trash, slot)
        if (!dir.mkdirs()) return null
        runCatching { File(trash, ".nomedia").createNewFile() }
        val target = File(dir, f.name)
        if (!f.renameTo(target)) { dir.delete(); return null }
        rescan(f, target)
        return TrashEntity(
            name = f.name, isDir = n.isDir, size = n.size, deletedAt = now, kind = NodeKind.RAW.name, treeUri = null,
            originalParent = f.parent ?: return null, slotId = dir.absolutePath, itemId = target.absolutePath,
        )
    }

    private fun restoreRaw(e: TrashEntity): String? {
        val src = File(e.itemId)
        if (!src.exists()) return null
        val parent = File(e.originalParent).apply { mkdirs() }
        val name = FileNames.unique(e.name, e.isDir) { File(parent, it).exists() }
        val target = File(parent, name)
        if (!src.renameTo(target)) return null
        File(e.slotId).delete()
        rescan(src, target)
        return name
    }

    /** Tells MediaStore [from] moved to [to] (children too), so Videos/Images and other apps drop the old paths. */
    private fun rescan(from: File, to: File) {
        val moved = to.walk().map { it.absolutePath }.toList()
        val old = moved.map { from.absolutePath + it.removePrefix(to.absolutePath) }
        MediaScannerConnection.scanFile(context, (old + moved).toTypedArray(), null, null)
    }

    /** MediaStore row → its file (needs all-files access, which is when the app deletes MediaStore rows itself). */
    private fun mediaFile(node: FileNode): File? = runCatching {
        @Suppress("DEPRECATION") val col = MediaStore.MediaColumns.DATA
        resolver.query(node.uri, arrayOf(col), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0)?.let(::File) else null }
    }.getOrNull()

    // ---- SAF (document tree) ----

    private fun doc(tree: String, id: String): Uri = DocumentsContract.buildDocumentUriUsingTree(Uri.parse(tree), id)

    private fun putSaf(n: FileNode, slot: String, now: Long): TrashEntity? {
        val tree = n.treeUri ?: return null
        val item = doc(tree, n.id)
        val path = DocumentsContract.findDocumentPath(resolver, item)?.path ?: return null
        if (path.size < 2) return null
        val parentId = path[path.size - 2]
        val trashId = childId(tree, path.first(), DIR) ?: DocumentsContract.createDocument(resolver, doc(tree, path.first()), Document.MIME_TYPE_DIR, DIR)
            ?.let { uri -> DocumentsContract.getDocumentId(uri).also { runCatching { DocumentsContract.createDocument(resolver, uri, "application/octet-stream", ".nomedia") } } }
            ?: return null
        val slotUri = DocumentsContract.createDocument(resolver, doc(tree, trashId), Document.MIME_TYPE_DIR, slot) ?: return null
        val moved = runCatching { DocumentsContract.moveDocument(resolver, item, doc(tree, parentId), slotUri) }.getOrNull()
        if (moved == null) { runCatching { DocumentsContract.deleteDocument(resolver, slotUri) }; return null }
        return TrashEntity(
            name = n.name, isDir = n.isDir, size = n.size, deletedAt = now, kind = NodeKind.SAF.name, treeUri = tree,
            originalParent = parentId, slotId = DocumentsContract.getDocumentId(slotUri), itemId = DocumentsContract.getDocumentId(moved),
        )
    }

    private fun restoreSaf(e: TrashEntity): String? {
        val tree = e.treeUri ?: return null
        val rootId = DocumentsContract.getTreeDocumentId(Uri.parse(tree))
        // The original folder may be gone; then the file goes back to the top of the granted folder.
        val parentId = if (exists(tree, e.originalParent)) e.originalParent else rootId
        val taken = names(tree, parentId)
        val name = FileNames.unique(e.name, e.isDir) { it.lowercase() in taken }
        var item = doc(tree, e.itemId)
        if (name != e.name) item = DocumentsContract.renameDocument(resolver, item, name) ?: return null
        DocumentsContract.moveDocument(resolver, item, doc(tree, e.slotId), doc(tree, parentId)) ?: return null
        runCatching { DocumentsContract.deleteDocument(resolver, doc(tree, e.slotId)) }
        return name
    }

    private fun exists(tree: String, id: String): Boolean = runCatching {
        resolver.query(doc(tree, id), arrayOf(Document.COLUMN_DOCUMENT_ID), null, null, null)?.use { it.moveToFirst() } ?: false
    }.getOrDefault(false)

    /** Child names, including hidden ones (the file browser hides dot names). */
    private fun children(tree: String, dirId: String): List<Pair<String, String>> {
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(Uri.parse(tree), dirId)
        val out = mutableListOf<Pair<String, String>>()
        resolver.query(uri, arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { c ->
            while (c.moveToNext()) out += (c.getString(0) ?: continue) to (c.getString(1) ?: continue)
        }
        return out
    }

    private fun childId(tree: String, dirId: String, name: String) = children(tree, dirId).firstOrNull { it.second == name }?.first
    private fun names(tree: String, dirId: String) = children(tree, dirId).map { it.second.lowercase() }.toSet()

    companion object {
        const val DIR = ".ScrollbackTrash"
        const val KEEP_DAYS = 30
        const val KEEP_MS = KEEP_DAYS * 24L * 60 * 60 * 1000

        /** Days left before the purge, rounded up (30 right after deleting), never below 0. */
        fun daysLeft(deletedAt: Long, now: Long): Int {
            val day = 24L * 60 * 60 * 1000
            return ((deletedAt + KEEP_MS - now).coerceAtLeast(0) + day - 1).div(day).toInt()
        }
    }
}
