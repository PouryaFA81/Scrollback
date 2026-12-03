// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Pourya FA
package app.scrollback

import app.scrollback.files.serverOp
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

class ServerOpTest {
    @Test fun returnsTheResultOnSuccess() = assertEquals("ok", serverOp { "ok" })

    @Test fun permissionDeniedBecomesNull() = assertNull(serverOp<String> { throw IOException("Permission denied") })

    @Test fun runtimeErrorsFromTheSmbLibraryBecomeNull() = assertNull(serverOp<String> { throw IllegalStateException("STATUS_ACCESS_DENIED") })

    @Test fun cancellationIsNotSwallowed() {
        try {
            serverOp<String> { throw CancellationException("stop") }
            fail("expected CancellationException")
        } catch (e: CancellationException) {
            assertEquals("stop", e.message)
        }
    }
}
