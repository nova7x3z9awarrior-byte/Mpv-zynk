package com.nexaplay.video.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface CachedVideoDao {
    @Query("SELECT * FROM cached_videos ORDER BY dateAdded DESC")
    fun observeAll(): Flow<List<CachedVideoEntity>>

    @Query("SELECT * FROM cached_videos ORDER BY dateAdded DESC")
    suspend fun getAllSuspend(): List<CachedVideoEntity>

    @Query("SELECT * FROM cached_videos ORDER BY dateAdded DESC")
    fun getAllBlocking(): List<CachedVideoEntity>

    @Query("SELECT COUNT(*) FROM cached_videos")
    fun countBlocking(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAllSuspend(items: List<CachedVideoEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsertAllBlocking(items: List<CachedVideoEntity>)

    @Query("DELETE FROM cached_videos WHERE path IN (:paths)")
    fun deleteByPathsBlocking(paths: List<String>)

    @Query("DELETE FROM cached_videos")
    fun clearBlocking()

    @Transaction
    fun replaceAllBlocking(items: List<CachedVideoEntity>) {
        clearBlocking()
        if (items.isNotEmpty()) {
            upsertAllBlocking(items)
        }
    }
}

@Dao
interface PlaybackStateDao {
    @Query("SELECT * FROM video_playback_state")
    fun observeAll(): Flow<List<VideoPlaybackStateEntity>>

    @Query("SELECT * FROM video_playback_state")
    fun getAllBlocking(): List<VideoPlaybackStateEntity>

    @Query("SELECT * FROM video_playback_state WHERE path = :path LIMIT 1")
    suspend fun getByPathSuspend(path: String): VideoPlaybackStateEntity?

    @Query("SELECT * FROM video_playback_state WHERE path = :path LIMIT 1")
    fun getByPathBlocking(path: String): VideoPlaybackStateEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSuspend(state: VideoPlaybackStateEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsertBlocking(state: VideoPlaybackStateEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsertAllBlocking(states: List<VideoPlaybackStateEntity>)

    @Query("SELECT path FROM video_playback_state WHERE watched = 1")
    fun getWatchedPathsBlocking(): List<String>

    @Query("SELECT path FROM video_playback_state WHERE completed = 1")
    fun getCompletedPathsBlocking(): List<String>

    @Query("DELETE FROM video_playback_state WHERE path = :path")
    fun deleteByPathBlocking(path: String)

    @Query("DELETE FROM video_playback_state")
    fun clearBlocking()
}

@Dao
interface BookmarkDao {
    @Query("SELECT * FROM video_bookmarks WHERE videoPath = :videoPath ORDER BY createdAt ASC, id ASC")
    fun observeByPath(videoPath: String): Flow<List<BookmarkEntity>>

    @Query("SELECT * FROM video_bookmarks WHERE videoPath = :videoPath ORDER BY createdAt ASC, id ASC")
    suspend fun getByPathSuspend(videoPath: String): List<BookmarkEntity>

    @Query("SELECT * FROM video_bookmarks WHERE videoPath = :videoPath ORDER BY createdAt ASC, id ASC")
    fun getByPathBlocking(videoPath: String): List<BookmarkEntity>

    @Query("SELECT * FROM video_bookmarks ORDER BY createdAt ASC, id ASC")
    fun getAllBlocking(): List<BookmarkEntity>

    @Query("UPDATE video_bookmarks SET videoPath = :newPath WHERE videoPath = :oldPath")
    fun migratePathBlocking(oldPath: String, newPath: String)

    @Insert
    fun insertBlocking(entity: BookmarkEntity): Long

    @Insert
    fun insertAllBlocking(entities: List<BookmarkEntity>)

    @Query("UPDATE video_bookmarks SET label = :label WHERE id = :id")
    fun updateLabelBlocking(id: Long, label: String)

    @Query("DELETE FROM video_bookmarks WHERE id = :id")
    fun deleteByIdBlocking(id: Long)

    @Query("DELETE FROM video_bookmarks")
    fun clearBlocking()
}

@Dao
interface HistoryDao {
    @Query("SELECT * FROM playback_history ORDER BY playedAt DESC LIMIT :limit")
    fun observeRecent(limit: Int = 60): Flow<List<HistoryEntryEntity>>

    @Query("SELECT * FROM playback_history ORDER BY playedAt DESC LIMIT :limit")
    suspend fun getRecentSuspend(limit: Int = 60): List<HistoryEntryEntity>

    @Query("SELECT * FROM playback_history ORDER BY playedAt DESC LIMIT :limit")
    fun getRecentBlocking(limit: Int = 60): List<HistoryEntryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsertBlocking(entry: HistoryEntryEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsertAllBlocking(entries: List<HistoryEntryEntity>)

    @Query("UPDATE playback_history SET path = :newPath WHERE path = :oldPath")
    fun migratePathBlocking(oldPath: String, newPath: String)

    @Query("DELETE FROM playback_history WHERE path NOT IN (SELECT path FROM playback_history ORDER BY playedAt DESC LIMIT 60)")
    fun trimTo60Blocking()

    @Query("DELETE FROM playback_history")
    fun clearBlocking()
}
