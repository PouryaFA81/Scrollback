// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Pourya FA
package app.scrollback

import app.scrollback.core.FirstFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FirstFrameTest {
    @Test fun onlyTheCurrentItemsFrameCounts() {
        assertEquals(7L, FirstFrame.readyId("7", 7L))
        assertNull(FirstFrame.readyId("6", 7L)) // stale frame of the previous video
        assertNull(FirstFrame.readyId(null, 7L)) // nothing loaded
        assertNull(FirstFrame.readyId("7", null))
        assertNull(FirstFrame.readyId("x", 7L))
    }
}
