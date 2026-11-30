// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Pourya FA
package app.scrollback.core.crash

import android.content.Context
import android.os.Build
import app.scrollback.BuildConfigInfo
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Installs a process-wide uncaught exception handler that writes sanitized crash logs locally
 * via [CrashLogStore], then delegates to the previous default handler.
 */
object CrashReporter {
    private val installed = AtomicBoolean(false)
    private val handling = AtomicBoolean(false)

    fun install(context: Context, store: CrashLogStore) {
        if (!installed.compareAndSet(false, true)) return
        val appContext = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        val meta = CrashMeta(
            appVersion = BuildConfigInfo.versionName(appContext),
            androidRelease = Build.VERSION.RELEASE ?: "unknown",
            sdkInt = Build.VERSION.SDK_INT,
            device = listOfNotNull(Build.MANUFACTURER, Build.MODEL)
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinct()
                .joinToString(" ")
                .ifBlank { "unknown" },
        )
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            if (handling.compareAndSet(false, true)) {
                try {
                    store.record(meta = meta, threadName = thread.name, throwable = throwable)
                } finally {
                    handling.set(false)
                }
            }
            previous?.uncaughtException(thread, throwable)
        }
    }
}
