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

    @Test fun recordListsNewestFirstAndRedactsExceptionMessages() {
        val store = CrashLogStore(File(tmp.root, "logs"))
        val cause = IllegalStateException("cannot play holiday clip.mp4 at primary:Movies/clip.mp4")
        val top = IllegalArgumentException("WebDAV error at /remote.php/dav/files/alice/video.mp4", cause)
        val first = store.record(meta, "main", IllegalStateException("first failure"), nowMillis = 1_700_000_001_000L)
        val second = store.record(meta, "worker-1", top, nowMillis = 1_700_000_002_000L)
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
        assertTrue(body.contains("java.lang.IllegalArgumentException: [redacted-message]"))
        assertTrue(body.contains("Caused by: java.lang.IllegalStateException: [redacted-message]"))
        assertTrue(body.contains("CrashLogTest"))
        assertFalse(body.contains("holiday clip.mp4"))
        assertFalse(body.contains("primary:Movies"))
        assertFalse(body.contains("alice"))
        assertFalse(body.contains("remote.php"))
    }

    @Test fun prunesOldestEntriesBeyondLimit() {
        val store = CrashLogStore(File(tmp.root, "logs"), maxEntries = 3)
        store.record(meta, "main", IllegalStateException("1"), nowMillis = 1_700_000_001_000L)
        store.record(meta, "main", IllegalArgumentException("2"), nowMillis = 1_700_000_002_000L)
        store.record(meta, "main", UnsupportedOperationException("3"), nowMillis = 1_700_000_003_000L)
        store.record(meta, "main", NoSuchElementException("4"), nowMillis = 1_700_000_004_000L)
        store.record(meta, "main", SecurityException("5"), nowMillis = 1_700_000_005_000L)

        val entries = store.listEntries()
        assertEquals(3, entries.size)
        assertTrue(entries[0].headline.contains("SecurityException"))
        assertTrue(entries[1].headline.contains("NoSuchElementException"))
        assertTrue(entries[2].headline.contains("UnsupportedOperationException"))
        assertEquals(3, store.count())
    }

    @Test fun truncatesOversizedEntries() {
        val store = CrashLogStore(File(tmp.root, "logs"), maxEntryChars = 300)
        val deep = RuntimeException("outer", IllegalStateException("middle", IllegalArgumentException("inner")))
        val file = store.record(meta, "main", deep, nowMillis = 1_700_000_001_000L)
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

        store.record(meta, "main", IllegalStateException("one"), nowMillis = 1_700_000_001_000L)
        store.record(meta, "main", IllegalArgumentException("two"), nowMillis = 1_700_000_002_000L)

        val exported = store.exportToFile(File(tmp.root, "share/out.txt"))
        assertNotNull(exported)
        val combined = exported!!.readText()
        assertTrue(combined.contains("IllegalStateException"))
        assertTrue(combined.contains("IllegalArgumentException"))

        store.clear()
        assertEquals(0, store.count())
        assertTrue(store.listEntries().isEmpty())
        assertEquals("", store.readAllCombined())
    }

    @Test fun sanitizerRedactsUrlsTokensPathsAndHosts() {
        val raw = """
            Timestamp: 2026-12-02T16:34:11Z
            java.net.UnknownHostException: Unable to resolve host "media.example.com": No address associated with hostname
            java.net.ConnectException: Failed to connect to media.example.com/192.0.2.10:443
            java.io.IOException: Failed at https://user:pass@example.com/dav/files/video.mp4?token=abc123&api_key=xyz999
            Header: Authorization: Bearer sample-bearer-token-12345
            File: /storage/emulated/0/Movies/private_clip.mp4 and content://com.android.providers.media/item/42
            	at app.scrollback.feature.feed.FeedScreenKt.play(FeedScreen.kt:120)
        """.trimIndent()

        val clean = CrashLogSanitizer.sanitize(raw)
        assertFalse(clean.contains("media.example.com"))
        assertFalse(clean.contains("example.com"))
        assertFalse(clean.contains("192.0.2.10"))
        assertFalse(clean.contains("abc123"))
        assertFalse(clean.contains("xyz999"))
        assertFalse(clean.contains("sample-bearer-token-12345"))
        assertFalse(clean.contains("private_clip.mp4"))
        assertFalse(clean.contains("com.android.providers.media"))
        assertTrue(clean.contains("Timestamp: 2026-12-02T16:34:11Z"))
        assertTrue(clean.contains("Unable to resolve host \"[redacted-host]\""))
        assertTrue(clean.contains("Failed to connect to [redacted-host]"))
        assertTrue(clean.contains("[redacted-url]"))
        assertTrue(clean.contains("[redacted-path]"))
        assertTrue(clean.contains("[redacted-uri]"))
        assertTrue(clean.contains("app.scrollback.feature.feed.FeedScreenKt.play(FeedScreen.kt:120)"))
    }

    @Test fun sanitizerRedactsAllIpv4IncludingCgnatAndIpv6() {
        val raw = """
            Doc v4: 192.0.2.1, 198.51.100.2, 203.0.113.3
            CGNAT: 100.64.0.1 and 100.127.255.254
            IPv6: 2001:db8::1, [2001:db8:85a3::8a2e:370:7334]:443, 2001:0db8:0000:0000:0000:0000:0000:0001, ::1
            Keep frame: (FeedScreen.kt:120)
        """.trimIndent()

        val clean = CrashLogSanitizer.sanitize(raw)
        assertFalse(clean.contains("192.0.2.1"))
        assertFalse(clean.contains("198.51.100.2"))
        assertFalse(clean.contains("203.0.113.3"))
        assertFalse(clean.contains("100.64.0.1"))
        assertFalse(clean.contains("100.127.255.254"))
        assertFalse(clean.contains("2001:db8::1"))
        assertFalse(clean.contains("8a2e"))
        assertFalse(clean.contains("2001:0db8"))
        assertFalse(clean.contains("::1"))
        assertTrue(clean.contains("[redacted-ip]"))
        assertTrue(clean.contains("(FeedScreen.kt:120)"))
    }
}
