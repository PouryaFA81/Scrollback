// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Pourya FA
package app.scrollback.core

/** The feed shows a page's video only after the first frame of *that* item (not a stale one). */
object FirstFrame {
    /** Item id to mark ready, or null when the rendered frame belongs to another (or no) item. */
    fun readyId(renderedMediaId: String?, currentId: Long?): Long? {
        val id = renderedMediaId?.toLongOrNull() ?: return null
        return id.takeIf { it == currentId }
    }
}
