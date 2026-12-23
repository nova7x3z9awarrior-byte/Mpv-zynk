package com.nexaplay.video.data

import android.content.Context
import android.content.SharedPreferences
import android.os.Looper
import com.nexaplay.video.BookmarkItem
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

class ZynkMediaRepository private constructor(
    private val appContext: Context,
    private val db: ZynkDatabase,
    private val prefs: SharedPreferences
) {
    private val ioExecutor: ExecutorService = Executors.newSingleThreadExecutor { r ->
        Thread(r, "zynk-room-io").apply { isDaemon = true }
    }

    private val stateMap = ConcurrentHashMap<String, VideoPlaybackStateEntity>()
    private val historyList = CopyOnWriteArrayList<HistoryEntryEntity>()
    private val bookmarksMap = ConcurrentHashMap<String, ArrayList<BookmarkEntity>>()
    private val bookmarkLocks = ConcurrentHashMap<String, Any>()
    private val bookmarkSeqs = ConcurrentHashMap<String, AtomicLong>()
    private val hydrationListeners = CopyOnWriteArrayList<Runnable>()
    private val hydrationLock = Any()

    @Volatile
    private var cachedVideosList: List<CachedVideoEntity> = emptyList()

    @Volatile
    private var cachedVideosReady = false

    @Volatile
    private var hydrated = false

    init {
        ioExecutor.execute { ensureHydratedBlocking() }
    }

    fun warmupAsync() {
        ioExecutor.execute { ensureHydratedBlocking() }
    }

    fun isHydrated(): Boolean = hydrated

    fun ensureHydratedBlocking() {
        if (hydrated) return
        synchronized(hydrationLock) {
            if (hydrated) return
            migrateLegacyDataIfNeeded()
            if (!cachedVideosReady) {
                cachedVideosList = db.cachedVideoDao().getAllBlocking()
                cachedVideosReady = true
            }
            val states = db.playbackStateDao().getAllBlocking()
            for (s in states) {
                stateMap.putIfAbsent(s.path, s)
            }
            val history = db.historyDao().getRecentBlocking(60)
            if (history.isNotEmpty()) {
                val existingPaths = HashSet<String>(historyList.size)
                for (h in historyList) existingPaths.add(h.path)
                val mergedHistory = ArrayList<HistoryEntryEntity>(historyList.size + history.size)
                mergedHistory.addAll(historyList)
                for (h in history) {
                    if (existingPaths.add(h.path)) {
                        mergedHistory.add(h)
                    }
                }
                while (mergedHistory.size > 60) {
                    mergedHistory.removeAt(mergedHistory.size - 1)
                }
                historyList.clear()
                historyList.addAll(mergedHistory)
            }
            val allBookmarks = db.bookmarkDao().getAllBlocking()
            val dbBookmarksByPath = HashMap<String, ArrayList<BookmarkEntity>>()
            for (bm in allBookmarks) {
                dbBookmarksByPath.getOrPut(bm.videoPath) { ArrayList() }.add(bm)
            }
            for ((path, dbList) in dbBookmarksByPath) {
                val lock = bookmarkLock(path)
                synchronized(lock) {
                    val existing = bookmarksMap[path]
                    if (existing == null || existing.isEmpty()) {
                        bookmarksMap[path] = dbList
                    }
                }
            }
            hydrated = true
            notifyHydrationListeners()
        }
    }

    fun addHydrationListener(listener: Runnable) {
        if (hydrated) return
        hydrationListeners.addIfAbsent(listener)
        if (hydrated && hydrationListeners.remove(listener)) {
            listener.run()
        }
    }

    fun removeHydrationListener(listener: Runnable) {
        hydrationListeners.remove(listener)
    }

    private fun notifyHydrationListeners() {
        val snapshot = hydrationListeners.toTypedArray()
        hydrationListeners.clear()
        for (listener in snapshot) {
            try {
                listener.run()
            } catch (_: Exception) {}
        }
    }

    private fun bookmarkLock(path: String): Any = bookmarkLocks.getOrPut(path) { Any() }

    private fun bookmarkSeq(path: String): AtomicLong = bookmarkSeqs.getOrPut(path) { AtomicLong(0L) }

    private fun ensureHydratedIfOffMainThread() {
        if (!hydrated && Looper.myLooper() != Looper.getMainLooper()) {
            ensureHydratedBlocking()
        }
    }

    private fun migrateLegacyDataIfNeeded() {
        if (prefs.getBoolean(KEY_ROOM_MIGRATED, false)) return

        // 1. Import JSON library cache into Room if DB table is empty
        val cachedVideos = if (db.cachedVideoDao().countBlocking() == 0) {
            loadLegacyJsonCache()
        } else {
            db.cachedVideoDao().getAllBlocking()
        }
        if (cachedVideos.isNotEmpty() && db.cachedVideoDao().countBlocking() == 0) {
            db.cachedVideoDao().replaceAllBlocking(cachedVideos)
        }

        // 2. Collect every known path so legacy hashCode() keys map back to full paths
        val knownPaths = LinkedHashSet<String>()
        for (cv in cachedVideos) {
            knownPaths.add(cv.path)
        }
        val watchedSet = prefs.getStringSet("watched", emptySet()) ?: emptySet()
        val completedSet = prefs.getStringSet("completed_paths", emptySet()) ?: emptySet()
        knownPaths.addAll(watchedSet)
        knownPaths.addAll(completedSet)

        val historyRaw = prefs.getString("history", "") ?: ""
        val legacyHistoryPaths = historyRaw.split("||").filter { it.isNotEmpty() }
        knownPaths.addAll(legacyHistoryPaths)

        try {
            val playlistsObj = JSONObject(prefs.getString("playlists", "{}") ?: "{}")
            val it = playlistsObj.keys()
            while (it.hasNext()) {
                val arr = playlistsObj.optJSONArray(it.next()) ?: continue
                for (i in 0 until arr.length()) {
                    val p = arr.optString(i, "")
                    if (p.isNotEmpty()) knownPaths.add(p)
                }
            }
        } catch (_: Exception) {}

        try {
            val folderObj = JSONObject(prefs.getString("folder_last_video", "{}") ?: "{}")
            val it = folderObj.keys()
            while (it.hasNext()) {
                val p = folderObj.optString(it.next(), "")
                if (p.isNotEmpty()) knownPaths.add(p)
            }
        } catch (_: Exception) {}

        // 3. Migrate per-video playback state
        val migratedStates = ArrayList<VideoPlaybackStateEntity>()
        val migratedBookmarks = ArrayList<BookmarkEntity>()
        val migratedBookmarkPaths = HashSet<String>()

        for (path in knownPaths) {
            val h = path.hashCode()
            val pos = prefs.getLong("pos_$h", 0L)
            val lp = prefs.getLong("lp_$h", 0L)
            val fdec = prefs.getInt("fdec_$h", -1)
            val aud = prefs.getString("aud_trk_$h", null)
            val sub = prefs.getString("sub_trk_$h", null)
            val watched = watchedSet.contains(path) || completedSet.contains(path)
            val completed = completedSet.contains(path)

            if (pos > 0L || lp > 0L || fdec >= 0 || !aud.isNullOrEmpty() || !sub.isNullOrEmpty() || watched || completed) {
                migratedStates.add(
                    VideoPlaybackStateEntity(
                        path = path,
                        positionMs = pos,
                        lastPlayedEpoch = lp,
                        watched = watched,
                        completed = completed,
                        decoderOverride = fdec,
                        audioTrackSpec = aud,
                        subTrackSpec = sub
                    )
                )
            }

            val bmRaw = prefs.getString("bm_$h", null)
            if (!bmRaw.isNullOrEmpty() && bmRaw != "[]" && migratedBookmarkPaths.add(path)) {
                try {
                    val arr = JSONArray(bmRaw)
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        migratedBookmarks.add(
                            BookmarkEntity(
                                videoPath = path,
                                positionMs = obj.optLong("pos", 0L),
                                label = obj.optString("lbl", "Bookmark").ifBlank { "Bookmark" },
                                createdAt = obj.optLong("at", System.currentTimeMillis())
                            )
                        )
                    }
                } catch (_: Exception) {}
            }
        }

        if (migratedStates.isNotEmpty()) {
            db.playbackStateDao().upsertAllBlocking(migratedStates)
        }
        if (migratedBookmarks.isNotEmpty()) {
            db.bookmarkDao().insertAllBlocking(migratedBookmarks)
        }

        // 4. Migrate playback history preserving recency order
        if (legacyHistoryPaths.isNotEmpty()) {
            val baseTime = System.currentTimeMillis()
            val historyEntities = ArrayList<HistoryEntryEntity>()
            for ((idx, p) in legacyHistoryPaths.take(60).withIndex()) {
                val lp = prefs.getLong("lp_${p.hashCode()}", 0L)
                val ts = if (lp > 0L) lp else (baseTime - idx * 1000L)
                val title = File(p).name.ifEmpty { "Video" }
                historyEntities.add(HistoryEntryEntity(path = p, title = title, playedAt = ts))
            }
            db.historyDao().upsertAllBlocking(historyEntities)
        }

        prefs.edit().putBoolean(KEY_ROOM_MIGRATED, true).apply()
    }

    private fun loadLegacyJsonCache(): List<CachedVideoEntity> {
        var file = File(appContext.filesDir, "library_cache_v2.json")
        if (!file.isFile) {
            val legacy = File(appContext.filesDir, "library_cache.json")
            if (!legacy.isFile) return emptyList()
            file = legacy
        }
        val out = ArrayList<CachedVideoEntity>()
        try {
            val fileLen = file.length()
            if (fileLen <= 0L || fileLen > 25L * 1024L * 1024L) return emptyList()
            FileInputStream(file).use { fis ->
                val data = ByteArray(fileLen.toInt())
                var r = 0
                while (r < data.size) {
                    val n = fis.read(data, r, data.size - r)
                    if (n < 0) break
                    r += n
                }
                val arr = JSONArray(String(data, 0, r, Charsets.UTF_8))
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val path = o.optString("p", "")
                    if (path.isEmpty() || o.optBoolean("ao", false)) continue
                    out.add(
                        CachedVideoEntity(
                            path = path,
                            mediaId = o.optString("id", "").ifEmpty { null },
                            title = o.optString("t", File(path).name),
                            folderName = o.optString("f", "Storage"),
                            duration = o.optLong("d", 0L),
                            size = o.optLong("s", 0L),
                            dateAdded = o.optLong("da", 0L),
                            dateModified = o.optLong("dm", o.optLong("da", 0L)),
                            width = o.optInt("w", 0),
                            height = o.optInt("h", 0),
                            mimeType = o.optString("mt", "").ifEmpty { null },
                            isAudioOnly = false,
                            hasSrt = o.optBoolean("srt", false),
                            safTreeUri = o.optString("saf", "").ifEmpty { null }
                        )
                    )
                }
            }
        } catch (_: Exception) {}
        return out
    }

    // --- Library Cache ---
    fun getCachedVideosSnapshot(): List<CachedVideoEntity>? {
        return if (cachedVideosReady) cachedVideosList else null
    }

    fun getCachedVideosBlocking(): List<CachedVideoEntity> {
        ensureHydratedBlocking()
        return cachedVideosList
    }

    fun replaceCachedVideos(items: List<CachedVideoEntity>) {
        val copy = ArrayList(items)
        cachedVideosList = copy
        cachedVideosReady = true
        ioExecutor.execute {
            ensureHydratedBlocking()
            db.cachedVideoDao().replaceAllBlocking(copy)
        }
    }

    fun removeCachedVideosByPaths(paths: Collection<String>) {
        if (paths.isEmpty()) return
        val copy = paths.filter { it.isNotEmpty() }
        if (copy.isEmpty()) return
        if (cachedVideosReady) {
            val removeSet = copy.toHashSet()
            cachedVideosList = cachedVideosList.filter { it.path !in removeSet }
        }
        ioExecutor.execute {
            ensureHydratedBlocking()
            copy.chunked(400).forEach { chunk ->
                db.cachedVideoDao().deleteByPathsBlocking(chunk)
            }
        }
    }

    // --- Playback State ---
    private fun getStateSnapshot(path: String): VideoPlaybackStateEntity? {
        ensureHydratedIfOffMainThread()
        return stateMap[path]
    }

    private fun updateState(path: String, transform: (VideoPlaybackStateEntity) -> VideoPlaybackStateEntity) {
        val current = stateMap[path] ?: VideoPlaybackStateEntity(path = path)
        val updated = transform(current)
        stateMap[path] = updated
        ioExecutor.execute {
            ensureHydratedBlocking()
            val existing = db.playbackStateDao().getByPathBlocking(path) ?: current
            val merged = transform(existing)
            stateMap[path] = merged
            db.playbackStateDao().upsertBlocking(merged)
        }
    }

    fun savePosition(path: String, posMs: Long) {
        updateState(path) { cur ->
            val clearCompleted = posMs > 3000L
            cur.copy(
                positionMs = posMs,
                completed = if (clearCompleted) false else cur.completed
            )
        }
    }

    fun getPosition(path: String): Long? = getStateSnapshot(path)?.positionMs

    fun saveLastPlayedEpoch(path: String, epochMs: Long) {
        updateState(path) { it.copy(lastPlayedEpoch = epochMs) }
    }

    fun getLastPlayedEpoch(path: String): Long? = getStateSnapshot(path)?.lastPlayedEpoch

    fun markWatched(path: String) {
        updateState(path) { it.copy(watched = true) }
    }

    fun isWatched(path: String): Boolean? = getStateSnapshot(path)?.watched

    fun getWatchedSnapshot(): Set<String> {
        ensureHydratedIfOffMainThread()
        val out = HashSet<String>()
        for ((k, v) in stateMap) {
            if (v.watched) out.add(k)
        }
        return out
    }

    fun setCompleted(path: String, completed: Boolean) {
        updateState(path) { cur ->
            cur.copy(
                completed = completed,
                watched = if (completed) true else cur.watched
            )
        }
    }

    fun isCompleted(path: String): Boolean? = getStateSnapshot(path)?.completed

    fun getCompletedSnapshot(): Set<String> {
        ensureHydratedIfOffMainThread()
        val out = HashSet<String>()
        for ((k, v) in stateMap) {
            if (v.completed) out.add(k)
        }
        return out
    }

    fun getFileDecoderMode(path: String): Int? = getStateSnapshot(path)?.decoderOverride

    fun setFileDecoderMode(path: String, mode: Int) {
        updateState(path) { it.copy(decoderOverride = mode) }
    }

    fun getSavedAudioTrackSpec(path: String): String? = getStateSnapshot(path)?.audioTrackSpec

    fun saveAudioTrackSpec(path: String, spec: String?) {
        updateState(path) { it.copy(audioTrackSpec = if (spec.isNullOrEmpty()) null else spec) }
    }

    fun getSavedSubTrackSpec(path: String): String? = getStateSnapshot(path)?.subTrackSpec

    fun saveSubTrackSpec(path: String, spec: String?) {
        updateState(path) { it.copy(subTrackSpec = if (spec.isNullOrEmpty()) null else spec) }
    }

    // --- History ---
    fun addHistory(path: String, title: String) {
        val now = System.currentTimeMillis()
        val entry = HistoryEntryEntity(path = path, title = title, playedAt = now)
        historyList.removeAll { it.path == path }
        historyList.add(0, entry)
        while (historyList.size > 60) {
            historyList.removeAt(historyList.size - 1)
        }
        updateState(path) { it.copy(lastPlayedEpoch = now, title = title) }
        ioExecutor.execute {
            ensureHydratedBlocking()
            db.historyDao().upsertBlocking(entry)
            db.historyDao().trimTo60Blocking()
        }
    }

    fun getHistoryPaths(): Array<String> {
        ensureHydratedIfOffMainThread()
        return historyList.map { it.path }.toTypedArray()
    }

    // --- Bookmarks ---
    fun getBookmarks(path: String): ArrayList<BookmarkItem> {
        ensureHydratedIfOffMainThread()
        val lock = bookmarkLock(path)
        val snapshot: List<BookmarkEntity> = synchronized(lock) {
            val cached = bookmarksMap[path]
            if (cached != null) {
                ArrayList(cached)
            } else if (Looper.myLooper() != Looper.getMainLooper()) {
                val dbRows = db.bookmarkDao().getByPathBlocking(path)
                val copy = ArrayList(dbRows)
                bookmarksMap[path] = copy
                ArrayList(copy)
            } else {
                emptyList()
            }
        }
        if (snapshot.isEmpty() && !hydrated && Looper.myLooper() == Looper.getMainLooper()) {
            // Warm asynchronously; registered hydration listeners will refresh open UI once DB finishes
            ioExecutor.execute {
                ensureHydratedBlocking()
            }
        }
        val out = ArrayList<BookmarkItem>(snapshot.size)
        for (e in snapshot) {
            out.add(BookmarkItem(e.positionMs, e.label, e.createdAt))
        }
        return out
    }

    fun addBookmark(path: String, posMs: Long, label: String?) {
        val clean = if (label.isNullOrBlank()) "Bookmark" else label.trim()
        val lock = bookmarkLock(path)
        val seq = bookmarkSeq(path)
        val mySeq = seq.incrementAndGet()
        val entity: BookmarkEntity
        synchronized(lock) {
            val list = bookmarksMap.getOrPut(path) { ArrayList() }
            val lastCreated = list.maxOfOrNull { it.createdAt } ?: 0L
            val createdAt = maxOf(System.currentTimeMillis(), lastCreated + 1L)
            entity = BookmarkEntity(
                videoPath = path,
                positionMs = posMs.coerceAtLeast(0L),
                label = clean,
                createdAt = createdAt
            )
            list.add(entity)
        }
        ioExecutor.execute {
            ensureHydratedBlocking()
            db.bookmarkDao().insertBlocking(entity)
            if (seq.get() == mySeq) {
                val updated = db.bookmarkDao().getByPathBlocking(path)
                synchronized(lock) {
                    if (seq.get() == mySeq) {
                        bookmarksMap[path] = ArrayList(updated)
                    }
                }
            }
        }
    }

    fun updateBookmarkLabel(path: String, idx: Int, label: String?) {
        val clean = if (label.isNullOrBlank()) "Bookmark" else label.trim()
        val lock = bookmarkLock(path)
        val seq = bookmarkSeq(path)
        val mySeq = seq.incrementAndGet()
        val targetEntity: BookmarkEntity? = synchronized(lock) {
            val list = bookmarksMap[path]
            if (list != null && idx in list.indices) {
                val cur = list[idx]
                list[idx] = cur.copy(label = clean)
                cur
            } else null
        }
        ioExecutor.execute {
            ensureHydratedBlocking()
            val dbRows = db.bookmarkDao().getByPathBlocking(path)
            val rowId = resolveBookmarkRowId(dbRows, targetEntity, idx)
            if (rowId > 0L) {
                db.bookmarkDao().updateLabelBlocking(rowId, clean)
            }
            if (seq.get() == mySeq) {
                val updated = db.bookmarkDao().getByPathBlocking(path)
                synchronized(lock) {
                    if (seq.get() == mySeq) {
                        bookmarksMap[path] = ArrayList(updated)
                    }
                }
            }
        }
    }

    fun removeBookmark(path: String, idx: Int) {
        val lock = bookmarkLock(path)
        val seq = bookmarkSeq(path)
        val mySeq = seq.incrementAndGet()
        val targetEntity: BookmarkEntity? = synchronized(lock) {
            val list = bookmarksMap[path]
            if (list != null && idx in list.indices) list.removeAt(idx) else null
        }
        ioExecutor.execute {
            ensureHydratedBlocking()
            val dbRows = db.bookmarkDao().getByPathBlocking(path)
            val rowId = resolveBookmarkRowId(dbRows, targetEntity, idx)
            if (rowId > 0L) {
                db.bookmarkDao().deleteByIdBlocking(rowId)
            }
            if (seq.get() == mySeq) {
                val updated = db.bookmarkDao().getByPathBlocking(path)
                synchronized(lock) {
                    if (seq.get() == mySeq) {
                        bookmarksMap[path] = ArrayList(updated)
                    }
                }
            }
        }
    }

    private fun resolveBookmarkRowId(
        dbRows: List<BookmarkEntity>,
        target: BookmarkEntity?,
        fallbackIdx: Int
    ): Long {
        if (target != null) {
            if (target.id > 0L) return target.id
            val exact = dbRows.firstOrNull {
                it.createdAt == target.createdAt &&
                    it.positionMs == target.positionMs &&
                    it.label == target.label
            }
            if (exact != null && exact.id > 0L) return exact.id
            val byTimestampAndPos = dbRows.firstOrNull {
                it.createdAt == target.createdAt && it.positionMs == target.positionMs
            }
            if (byTimestampAndPos != null && byTimestampAndPos.id > 0L) return byTimestampAndPos.id
        }
        return dbRows.getOrNull(fallbackIdx)?.id ?: -1L
    }

    fun migrateVideoPath(oldPath: String, newPath: String) {
        if (oldPath.isEmpty() || newPath.isEmpty() || oldPath == newPath) return
        val existingState = stateMap.remove(oldPath)
        if (existingState != null) {
            stateMap[newPath] = existingState.copy(path = newPath)
        }
        val oldBookmarks = bookmarksMap.remove(oldPath)
        if (oldBookmarks != null && oldBookmarks.isNotEmpty()) {
            val migrated = ArrayList<BookmarkEntity>(oldBookmarks.size)
            for (b in oldBookmarks) migrated.add(b.copy(videoPath = newPath))
            bookmarksMap[newPath] = migrated
        }
        for (i in historyList.indices) {
            val h = historyList[i]
            if (h.path == oldPath) {
                historyList[i] = h.copy(path = newPath)
            }
        }
        ioExecutor.execute {
            ensureHydratedBlocking()
            val dbState = db.playbackStateDao().getByPathBlocking(oldPath)
            if (dbState != null) {
                db.playbackStateDao().upsertBlocking(dbState.copy(path = newPath))
                db.playbackStateDao().deleteByPathBlocking(oldPath)
            }
            db.bookmarkDao().migratePathBlocking(oldPath, newPath)
            db.historyDao().migratePathBlocking(oldPath, newPath)
        }
    }

    fun clearPlaybackData() {
        stateMap.clear()
        historyList.clear()
        bookmarksMap.clear()
        ioExecutor.execute {
            db.cachedVideoDao().clearBlocking()
            db.playbackStateDao().clearBlocking()
            db.bookmarkDao().clearBlocking()
            db.historyDao().clearBlocking()
        }
    }

    fun clearHistoryOnly() {
        historyList.clear()
        ioExecutor.execute {
            db.historyDao().clearBlocking()
        }
    }

    fun flushPendingForTests() {
        val latch = CountDownLatch(1)
        ioExecutor.execute { latch.countDown() }
        latch.await(5, TimeUnit.SECONDS)
    }

    companion object {
        private const val KEY_ROOM_MIGRATED = "room_migrated_v1"

        @Volatile
        private var INSTANCE: ZynkMediaRepository? = null

        @JvmStatic
        fun getInstance(context: Context): ZynkMediaRepository {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: ZynkMediaRepository(
                    context.applicationContext,
                    ZynkDatabase.getInstance(context),
                    context.applicationContext.getSharedPreferences("nexa_cfg", Context.MODE_PRIVATE)
                ).also { INSTANCE = it }
            }
        }

        @JvmStatic
        fun createForTests(context: Context, db: ZynkDatabase, prefs: SharedPreferences): ZynkMediaRepository {
            return ZynkMediaRepository(context.applicationContext, db, prefs)
        }
    }
}
