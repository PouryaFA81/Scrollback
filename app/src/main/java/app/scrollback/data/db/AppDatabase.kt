// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Pourya FA
package app.scrollback.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        SourceEntity::class,
        MediaEntity::class,
        TagEntity::class,
        MediaTagRef::class,
        PlaylistEntity::class,
        PlaylistEntry::class,
        SyncTombstone::class,
        TrashEntity::class,
    ],
    version = 5,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun sources(): SourceDao
    abstract fun media(): MediaDao
    abstract fun tags(): TagDao
    abstract fun playlists(): PlaylistDao
    abstract fun trash(): TrashDao

    companion object {
        fun build(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, "scrollback.db")
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
                .build()

        /** v0.3: remote sources (accounts, previews, offline copies), sync clocks, music tags. */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                MIGRATION_1_2_SQL.forEach(db::execSQL)
            }
        }

        /** v0.14: disc numbers (for matching the same song on several music servers). */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE media ADD COLUMN discNo INTEGER NOT NULL DEFAULT 0")
            }
        }

        /** Clear stored playback positions while keeping watch history (lastWatchedAt, watchCount). */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("UPDATE media SET lastPositionMs = 0 WHERE lastPositionMs != 0")
            }
        }

        /** v0.16: Trash for deleted local files (restore within 30 days). */
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(MIGRATION_4_5_SQL)
            }
        }

        const val MIGRATION_4_5_SQL = "CREATE TABLE IF NOT EXISTS `trash` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, " +
            "`isDir` INTEGER NOT NULL, `size` INTEGER NOT NULL, `deletedAt` INTEGER NOT NULL, `kind` TEXT NOT NULL, `treeUri` TEXT, " +
            "`originalParent` TEXT NOT NULL, `slotId` TEXT NOT NULL, `itemId` TEXT NOT NULL, `mediaId` INTEGER)"

        val MIGRATION_1_2_SQL = listOf(
            "ALTER TABLE sources ADD COLUMN accountId TEXT",
            "ALTER TABLE media ADD COLUMN thumbUri TEXT",
            "ALTER TABLE media ADD COLUMN localUri TEXT",
            "ALTER TABLE media ADD COLUMN metaUpdatedAt INTEGER NOT NULL DEFAULT 0",
            "ALTER TABLE media ADD COLUMN artist TEXT",
            "ALTER TABLE media ADD COLUMN album TEXT",
            "ALTER TABLE media ADD COLUMN title TEXT",
            "ALTER TABLE media ADD COLUMN trackNo INTEGER NOT NULL DEFAULT 0",
            "ALTER TABLE media ADD COLUMN remoteId TEXT",
            "CREATE INDEX IF NOT EXISTS `index_media_artist` ON `media` (`artist`)",
            "CREATE INDEX IF NOT EXISTS `index_media_album` ON `media` (`album`)",
            "ALTER TABLE playlists ADD COLUMN uuid TEXT NOT NULL DEFAULT ''",
            "ALTER TABLE playlists ADD COLUMN updatedAt INTEGER NOT NULL DEFAULT 0",
            "CREATE TABLE IF NOT EXISTS `sync_tombstones` (`key` TEXT NOT NULL, `deletedAt` INTEGER NOT NULL, PRIMARY KEY(`key`))",
            // Existing likes/notes count as edited when they were made (or at upgrade time).
            "UPDATE media SET metaUpdatedAt = MAX(likedAt, lastWatchedAt) WHERE liked = 1 OR note != '' OR lastWatchedAt > 0",
        )
    }
}
