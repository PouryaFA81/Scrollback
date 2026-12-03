// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Pourya FA
package app.scrollback

import app.scrollback.files.FileBackend
import app.scrollback.files.FileCopier
import app.scrollback.files.FileNode
import app.scrollback.files.RawFileBackend
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.OutputStream

class FileCopierTest {
    @get:Rule val tmp = TemporaryFolder()
    private val raw = RawFileBackend()

    private fun node(f: File) = FileNode.raw(f)
    private fun dirs(): Pair<File, File> = tmp.newFolder("src") to tmp.newFolder("dst")

    @Test fun copiesFoldersWithProgressAndFreeNames() = runBlocking {
        val (src, dst) = dirs()
        File(src, "a/b").mkdirs()
        File(src, "a/b/x.bin").writeBytes(ByteArray(700_000) { it.toByte() })
        File(src, "a/y.txt").writeText("hi")
        File(dst, "a").mkdirs() // name clash
        val seen = mutableListOf<Long>()
        val c = FileCopier({ raw })
        val total = c.totalSize(listOf(node(File(src, "a"))))
        assertEquals(700_002L, total)
        assertTrue(c.copy(node(File(src, "a")), node(dst), total) { seen += it.doneBytes })
        assertEquals(700_002L, seen.last())
        assertTrue(seen.zipWithNext().all { (p, n) -> n >= p })
        assertEquals("hi", File(dst, "a (1)/y.txt").readText())
        assertEquals(700_000L, File(dst, "a (1)/b/x.bin").length())
    }

    @Test fun cancelRemovesTheHalfWrittenCopyAndKeepsTheSource() {
        val (src, dst) = dirs()
        val big = File(src, "big.bin").apply { writeBytes(ByteArray(3_000_000)) }
        val job = Job()
        val c = FileCopier({ raw })
        val r = runCatching {
            runBlocking(job) { c.copy(node(big), node(dst), big.length()) { p -> if (p.doneBytes > 500_000) job.cancel() } }
        }
        assertTrue(r.exceptionOrNull() is CancellationException)
        assertEquals(emptyList<String>(), dst.list()!!.toList())
        assertEquals(3_000_000L, big.length())
    }

    @Test fun failedWriteLeavesNoPartialFile() = runBlocking {
        val (src, dst) = dirs()
        val f = File(src, "f.bin").apply { writeBytes(ByteArray(600_000)) }
        val failing = object : FileBackend by raw {
            override fun createFile(parent: FileNode, name: String, mime: String): Pair<FileNode, OutputStream>? {
                val (n, real) = raw.createFile(parent, name, mime)!!
                var left = 300_000
                return n to object : OutputStream() {
                    override fun write(b: Int) = real.write(b)
                    override fun write(b: ByteArray, off: Int, len: Int) {
                        left -= len; if (left < 0) throw java.io.IOException("disk full"); real.write(b, off, len)
                    }
                    override fun close() = real.close()
                }
            }
        }
        assertFalse(FileCopier({ failing }).copy(node(f), node(dst), f.length()) {})
        assertEquals(0, dst.list()!!.size)
        assertTrue(f.exists())
    }

    @Test fun shortCopyIsNotVerified() = runBlocking {
        val (src, dst) = dirs()
        val f = File(src, "f.bin").apply { writeBytes(ByteArray(1000)) }
        // A server that reports a different size than what was written must fail verification.
        val lying = object : FileBackend by raw {
            override fun list(dir: FileNode): List<FileNode> = raw.list(dir).map { if (dir.id == dst.absolutePath) it.copy(size = it.size - 1) else it }
        }
        assertFalse(FileCopier({ lying }).copy(node(f), node(dst), 1000) {})
        assertEquals(0, dst.list()!!.size)
        assertTrue(f.exists())
    }
}
