package com.nexaplay.video.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        CachedVideoEntity::class,
        VideoPlaybackStateEntity::class,
        BookmarkEntity::class,
        HistoryEntryEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class ZynkDatabase : RoomDatabase() {
    abstract fun cachedVideoDao(): CachedVideoDao
    abstract fun playbackStateDao(): PlaybackStateDao
    abstract fun bookmarkDao(): BookmarkDao
    abstract fun historyDao(): HistoryDao

    companion object {
        private const val DB_NAME = "zynk_player.db"

        @Volatile
        private var INSTANCE: ZynkDatabase? = null

        @JvmStatic
        fun getInstance(context: Context): ZynkDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    ZynkDatabase::class.java,
                    DB_NAME
                )
                    .build()
                    .also { INSTANCE = it }
            }
        }

        @JvmStatic
        fun createInMemory(context: Context): ZynkDatabase {
            return Room.inMemoryDatabaseBuilder(
                context.applicationContext,
                ZynkDatabase::class.java
            )
                .allowMainThreadQueries()
                .build()
        }
    }
}
