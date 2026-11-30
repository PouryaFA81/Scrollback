// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Pourya FA
package app.scrollback

import app.scrollback.core.crash.CrashLogSanitizer
import app.scrollback.core.crash.CrashLogStore
import app.scrollback.core.crash.CrashMeta
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class CrashLogTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val meta = CrashMeta(
        appVersion = "0.15.0",
        androidRelease = "17",
        sdkInt = 37,
        device = "Example Phone",
    )

    @Test fun recordListsNewestFirstAndReadsBody() {
        val store = CrashLogStore(File(tmp.root, "logs"))
        val first = store.record(meta, "main", IllegalStateException("first failure"), nowMillis = 1_700_000_001_000L)
        val second = store.record(meta, "worker-1", IllegalArgumentException("second failure"), nowMillis = 1_700_000_002_000L)
        assertNotNull(first)
        assertNotNull(second)

        val entries = store.listEntries()
        assertEquals(2, entries.size)
        assertTrue(entries[0].headline.contains("IllegalArgumentException"))
        assertTrue(entries[1].headline.contains("IllegalStateException"))

        val body = store.readEntry(entries[0].id)
        assertNotNull(body)
        assertTrue(body!!.contains("App: Scrollback 0.15.0"))
        assertTrue(body.contains("Android: 17 (API 37)"))
        assertTrue(body.contains("Thread: worker-1"))
        assertTrue(body.contains("second failure"))
    }

    @Test fun prunesOldestEntriesBeyondLimit() {
        val store = CrashLogStore(File(tmp.root, "logs"), maxEntries = 3)
        for (i in 1..5) {
            store.record(meta, "main", RuntimeException("boom $i"), nowMillis = 1_700_000_000_000L + i * 1_000L)
        }
        val entries = store.listEntries()
        assertEquals(3, entries.size)
        assertTrue(entries[0].headline.contains("boom 5"))
        assertTrue(entries[2].headline.contains("boom 3"))
        assertEquals(3, store.count())
    }

    @Test fun truncatesOversizedEntries() {
        val store = CrashLogStore(File(tmp.root, "logs"), maxEntryChars = 300)
        val huge = IllegalStateException("x".repeat(2_000))
        val file = store.record(meta, "main", huge, nowMillis = 1_700_000_001_000L)
        assertNotNull(file)
        val text = store.readEntry(file!!.name)!!
        assertTrue(text.length <= 300)
        assertTrue(text.endsWith("[truncated]"))
    }

    @Test fun rejectsPathTraversalInReadEntry() {
        val dir = File(tmp.root, "logs").apply { mkdirs() }
        File(tmp.root, "secret.txt").writeText("do not read")
        val store = CrashLogStore(dir)
        assertNull(store.readEntry("../secret.txt"))
        assertNull(store.readEntry("crash-../secret.txt"))
        assertNull(store.readEntry("other.txt"))
    }

    @Test fun clearAndExportBehaveCorrectly() {
        val store = CrashLogStore(File(tmp.root, "logs"))
        assertNull(store.exportToFile(File(tmp.root, "share/out.txt")))

        store.record(meta, "main", RuntimeException("one"), nowMillis = 1_700_000_001_000L)
        store.record(meta, "main", RuntimeException("two"), nowMillis = 1_700_000_002_000L)

        val exported = store.exportToFile(File(tmp.root, "share/out.txt"))
        assertNotNull(exported)
        val combined = exported!!.readText()
        assertTrue(combined.contains("one"))
        assertTrue(combined.contains("two"))

        store.clear()
        assertEquals(0, store.count())
        assertTrue(store.listEntries().isEmpty())
        assertEquals("", store.readAllCombined())
    }

    @Test fun sanitizerRedactsPrivateDetailsButKeepsStackFrames() {
        val raw = """
            java.io.IOException: Failed at https://user:pass@example.com/dav/files/video.mp4?token=abc123&api_key=xyz999
            Header: Authorization: Bearer sample-bearer-token-12345
            Server: 192.168.1.42 and 10.0.0.8 and smb://172.16.0.5/media/clip.mkv
            File: /storage/emulated/0/Movies/private_clip.mp4 and content://com.android.providers.media/item/42
            	at app.scrollback.feature.feed.FeedScreenKt.play(FeedScreen.kt:120)
        """.trimIndent()

        val clean = CrashLogSanitizer.sanitize(raw)
        assertFalse(clean.contains("example.com"))
        assertFalse(clean.contains("abc123"))
        assertFalse(clean.contains("xyz999"))
        assertFalse(clean.contains("sample-bearer-token-12345"))
        assertFalse(clean.contains("192.168.1.42"))
        assertFalse(clean.contains("10.0.0.8"))
        assertFalse(clean.contains("172.16.0.5"))
        assertFalse(clean.contains("private_clip.mp4"))
        assertFalse(clean.contains("com.android.providers.media"))
        assertTrue(clean.contains("[redacted-url]"))
        assertTrue(clean.contains("[redacted-ip]"))
        assertTrue(clean.contains("[redacted-path]"))
        assertTrue(clean.contains("[redacted-uri]"))
        assertTrue(clean.contains("app.scrollback.feature.feed.FeedScreenKt.play(FeedScreen.kt:120)"))
    }
}
