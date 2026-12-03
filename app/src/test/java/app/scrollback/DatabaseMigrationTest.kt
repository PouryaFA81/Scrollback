// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Pourya FA
package app.scrollback

import androidx.sqlite.db.SupportSQLiteDatabase
import app.scrollback.data.db.AppDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy

class DatabaseMigrationTest {
    @Test fun migration3To4ClearsLastPositionMsWithoutTouchingHistory() {
        val migration = AppDatabase.MIGRATION_3_4
        assertEquals(3, migration.startVersion)
        assertEquals(4, migration.endVersion)

        val executedSql = mutableListOf<String>()
        val db = Proxy.newProxyInstance(
            SupportSQLiteDatabase::class.java.classLoader,
            arrayOf(SupportSQLiteDatabase::class.java),
        ) { _, method, args ->
            if (method.name == "execSQL" && args != null && args.isNotEmpty()) {
                executedSql += args[0] as String
                null
            } else {
                when (method.returnType) {
                    Boolean::class.javaPrimitiveType -> false
                    Int::class.javaPrimitiveType -> 0
                    Long::class.javaPrimitiveType -> 0L
                    else -> null
                }
            }
        } as SupportSQLiteDatabase

        migration.migrate(db)

        assertEquals(1, executedSql.size)
        val sql = executedSql.single()
        assertTrue(sql.contains("UPDATE media SET lastPositionMs = 0"))
        assertFalse(sql.contains("lastWatchedAt"))
        assertFalse(sql.contains("watchCount"))
    }

    @Test fun migration4To5CreatesTrashTableMatchingTheSchema() {
        val migration = AppDatabase.MIGRATION_4_5
        assertEquals(4, migration.startVersion)
        assertEquals(5, migration.endVersion)
        // Room validates the table on open; the exported schema must hold exactly this statement.
        val schema = java.io.File("schemas/app.scrollback.data.db.AppDatabase/5.json").readText()
        val expected = AppDatabase.MIGRATION_4_5_SQL.replace("IF NOT EXISTS `trash`", "IF NOT EXISTS `\${TABLE_NAME}`")
        assertTrue(schema.contains(expected.replace("\"", "\\\"")))
    }

    @Test fun trashDaysLeftCountsDownFromThirty() {
        val day = 24L * 60 * 60 * 1000
        assertEquals(30, app.scrollback.files.Trash.daysLeft(0, 0))
        assertEquals(30, app.scrollback.files.Trash.daysLeft(0, 1))
        assertEquals(1, app.scrollback.files.Trash.daysLeft(0, 29 * day + 1))
        assertEquals(0, app.scrollback.files.Trash.daysLeft(0, 30 * day))
        assertEquals(0, app.scrollback.files.Trash.daysLeft(0, 40 * day))
    }
}
