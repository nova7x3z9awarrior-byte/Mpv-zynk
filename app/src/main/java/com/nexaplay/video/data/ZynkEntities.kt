package com.nexaplay.video.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "cached_videos")
data class CachedVideoEntity(
    @PrimaryKey val path: String,
    val mediaId: String? = null,
    val title: String,
    val folderName: String,
    val duration: Long = 0L,
    val size: Long = 0L,
    val dateAdded: Long = 0L,
    val dateModified: Long = 0L,
    val width: Int = 0,
    val height: Int = 0,
    val mimeType: String? = null,
    val isAudioOnly: Boolean = false,
    val hasSrt: Boolean = false,
    val safTreeUri: String? = null,
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "video_playback_state")
data class VideoPlaybackStateEntity(
    @PrimaryKey val path: String,
    val positionMs: Long = 0L,
    val lastPlayedEpoch: Long = 0L,
    val watched: Boolean = false,
    val completed: Boolean = false,
    val decoderOverride: Int = -1,
    val audioTrackSpec: String? = null,
    val subTrackSpec: String? = null,
    val title: String? = null
)

@Entity(
    tableName = "video_bookmarks",
    indices = [Index(value = ["videoPath"])]
)
data class BookmarkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val videoPath: String,
    val positionMs: Long,
    val label: String,
    val createdAt: Long
)

@Entity(tableName = "playback_history")
data class HistoryEntryEntity(
    @PrimaryKey val path: String,
    val title: String,
    val playedAt: Long
)
