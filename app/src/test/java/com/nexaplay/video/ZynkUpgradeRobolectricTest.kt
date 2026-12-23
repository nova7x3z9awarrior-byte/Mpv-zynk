package com.nexaplay.video

import android.content.Context
import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import com.nexaplay.video.data.CachedVideoEntity
import com.nexaplay.video.data.ZynkDatabase
import com.nexaplay.video.data.ZynkMediaRepository
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.IvParameterSpec

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ZynkUpgradeRobolectricTest {

    @Test
    fun roomRepository_preventsHashCodeCollisionsAndPersistsLibraryHistoryBookmarks() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val db = ZynkDatabase.createInMemory(ctx)
        val prefs = ctx.getSharedPreferences("zynk_room_test_prefs", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()

        val repo = ZynkMediaRepository.createForTests(ctx, db, prefs)
        repo.ensureHydratedBlocking()

        // "Aa" and "BB" famously share the same Java String.hashCode() (2112)
        val pathA = "/storage/emulated/0/Movies/Aa"
        val pathB = "/storage/emulated/0/Movies/BB"
        assertEquals(pathA.hashCode(), pathB.hashCode())

        repo.savePosition(pathA, 42_000L)
        repo.savePosition(pathB, 99_500L)
        repo.addBookmark(pathA, 15_000L, "Scene One")
        repo.addHistory(pathA, "Aa")
        repo.addHistory(pathB, "BB")
        repo.replaceCachedVideos(
            listOf(
                CachedVideoEntity(
                    path = pathA,
                    title = "Aa",
                    folderName = "Movies",
                    duration = 120_000L,
                    size = 10_000_000L
                ),
                CachedVideoEntity(
                    path = pathB,
                    title = "BB",
                    folderName = "Movies",
                    duration = 240_000L,
                    size = 20_000_000L
                )
            )
        )
        repo.flushPendingForTests()

        assertEquals(42_000L, repo.getPosition(pathA))
        assertEquals(99_500L, repo.getPosition(pathB))
        assertEquals(1, repo.getBookmarks(pathA).size)
        assertEquals(0, repo.getBookmarks(pathB).size)
        assertEquals(listOf(pathB, pathA), repo.getHistoryPaths().toList())
        assertEquals(2, repo.getCachedVideosBlocking().size)

        db.close()
    }

    @Test
    fun thumbnailCache_scalesProportionallyAndEvictsOldestDiskEntries() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val landscape = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        val scaledLand = ThumbnailCache.scaleProportionally(landscape, ThumbnailCache.MAX_THUMB_DIM_PX)
        assertEquals(320, scaledLand.width)
        assertEquals(180, scaledLand.height)

        val portrait = Bitmap.createBitmap(1080, 1920, Bitmap.Config.ARGB_8888)
        val scaledPort = ThumbnailCache.scaleProportionally(portrait, ThumbnailCache.MAX_THUMB_DIM_PX)
        assertEquals(180, scaledPort.width)
        assertEquals(320, scaledPort.height)

        val k1 = ThumbnailCache.buildCacheKey("/a/video1.mp4", 1024L, 100L)
        val k2 = ThumbnailCache.buildCacheKey("/a/video2.mp4", 1024L, 100L)
        assertNotEquals(k1, k2)

        val tmpDir = kotlin.io.path.createTempDirectory("zynk_thumb_lru").toFile()
        try {
            val fOld = File(tmpDir, "old.jpg").apply {
                writeBytes(ByteArray(1200))
                setLastModified(1_000L)
            }
            val fNew = File(tmpDir, "new.jpg").apply {
                writeBytes(ByteArray(1200))
                setLastModified(5_000L)
            }
            ThumbnailCache.trimDiskCacheIfNeeded(tmpDir, 1500L)
            assertFalse(fOld.exists())
            assertTrue(fNew.exists())
        } finally {
            tmpDir.deleteRecursively()
        }

        // Smoke-check round-trip disk write/read on context cacheDir
        ThumbnailCache.putToDiskSync(ctx, k1, scaledLand)
        val decoded = ThumbnailCache.getFromDisk(ctx, k1)
        assertNotNull(decoded)
        ThumbnailCache.clearDiskCache(ctx)
    }

    @Test
    fun vaultCipherDataSource_streamsAndSeeksAcrossHeaderCtrAndGcmWithoutTempFiles() {
        val tmpDir = kotlin.io.path.createTempDirectory("zynk_vault_stream").toFile()
        try {
            val payload = ByteArray(100_000)
            SecureRandom().nextBytes(payload)

            // 1. HeaderSplitReader
            val headerLen = 4096
            val hdr = payload.copyOfRange(0, headerLen)
            val tailFile = File(tmpDir, "split.dat")
            FileOutputStream(tailFile).use { fos ->
                fos.write(ByteArray(128) { 0x5A }) // leading encrypted header blob
                fos.write(payload, headerLen, payload.size - headerLen)
            }
            val splitReader = VaultCipherDataSource.HeaderSplitReader(
                hdr, tailFile, 128L, (payload.size - headerLen).toLong()
            )
            assertEquals(payload.size.toLong(), splitReader.length())
            val crossBoundary = ByteArray(1024)
            val n1 = splitReader.readAt(3584L, crossBoundary, 0, crossBoundary.size)
            assertEquals(1024, n1)
            assertArrayEquals(payload.copyOfRange(3584, 3584 + 1024), crossBoundary)
            assertArrayEquals(payload, VaultCipherDataSource.readAllBytesForTest(splitReader))
            splitReader.close()

            // 2. CtrStreamReader
            val kg = KeyGenerator.getInstance("AES").apply { init(256) }
            val aesKey: SecretKey = kg.generateKey()
            val iv = ByteArray(16).also { SecureRandom().nextBytes(it) }
            val ctrCipher = Cipher.getInstance("AES/CTR/NoPadding").apply {
                init(Cipher.ENCRYPT_MODE, aesKey, IvParameterSpec(iv))
            }
            val ctrEncrypted = ctrCipher.doFinal(payload)
            val ctrFile = File(tmpDir, "ctr.nexa")
            FileOutputStream(ctrFile).use { fos ->
                fos.write(byteArrayOf('N'.code.toByte(), 'X'.code.toByte(), 'C'.code.toByte(), '1'.code.toByte()))
                fos.write(iv)
                fos.write(ctrEncrypted)
            }
            val ctrReader = VaultCipherDataSource.CtrStreamReader(ctrFile, aesKey, iv)
            assertEquals(payload.size.toLong(), ctrReader.length())
            val ctrSeekSlice = ByteArray(777)
            val n2 = ctrReader.readAt(12_347L, ctrSeekSlice, 0, ctrSeekSlice.size)
            assertEquals(777, n2)
            assertArrayEquals(payload.copyOfRange(12_347, 12_347 + 777), ctrSeekSlice)
            assertArrayEquals(payload, VaultCipherDataSource.readAllBytesForTest(ctrReader))
            ctrReader.close()

            // 3. ChunkedGcmReader
            val gcmFile = File(tmpDir, "v3.nexa")
            DataOutputStream(FileOutputStream(gcmFile)).use { dos ->
                dos.write(byteArrayOf('N'.code.toByte(), 'X'.code.toByte(), 'V'.code.toByte(), '3'.code.toByte()))
                var off = 0
                val chunkSz = 32_768
                while (off < payload.size) {
                    val len = minOf(chunkSz, payload.size - off)
                    val gcmCipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
                        init(Cipher.ENCRYPT_MODE, aesKey)
                    }
                    val gcmIv = gcmCipher.iv
                    val enc = gcmCipher.doFinal(payload, off, len)
                    dos.writeByte(gcmIv.size)
                    dos.write(gcmIv)
                    dos.writeInt(enc.size)
                    dos.write(enc)
                    off += len
                }
            }
            val gcmReader = VaultCipherDataSource.ChunkedGcmReader(gcmFile, aesKey)
            assertEquals(payload.size.toLong(), gcmReader.length())
            val gcmCross = ByteArray(2048)
            val n3 = gcmReader.readAt(32_000L, gcmCross, 0, gcmCross.size)
            assertEquals(2048, n3)
            assertArrayEquals(payload.copyOfRange(32_000, 32_000 + 2048), gcmCross)
            assertArrayEquals(payload, VaultCipherDataSource.readAllBytesForTest(gcmReader))
            gcmReader.close()

            assertEquals("Downloads", VaultManager.resolveVaultFolderName("", "/storage/emulated/0/Downloads/clip.mp4"))
            assertEquals("PrivateClips", VaultManager.resolveVaultFolderName("PrivateClips", "/storage/emulated/0/Downloads/clip.mp4"))
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun embeddedSubtitleExtractor_cachesExtractedTracksAndEmptyMarkersOnDisk() {
        val cacheDir = kotlin.io.path.createTempDirectory("zynk_sub_cache").toFile()
        try {
            val key = EmbeddedSubtitleExtractor.buildCacheKey("/movies/demo.mkv", 55_000L, 123_456L)
            val file = EmbeddedSubtitleExtractor.cacheFileForKey(cacheDir, key)

            val track = EmbeddedSubtitleExtractor.ExtractedTrack(0, 3).apply {
                language = "en"
                label = "English"
                mimeType = "application/x-subrip"
                addCue(SubtitleCueParser.Cue(1_000L, 3_000L, "Hello Zynk"))
            }
            assertTrue(EmbeddedSubtitleExtractor.writeCacheFile(file, listOf(track)))
            val loaded = EmbeddedSubtitleExtractor.readCacheFile(file)
            assertNotNull(loaded)
            assertEquals(1, loaded!!.size)
            assertEquals("Hello Zynk", loaded[0].findActiveText(2_000L))

            val emptyFile = EmbeddedSubtitleExtractor.cacheFileForKey(cacheDir, key + "_empty")
            assertTrue(EmbeddedSubtitleExtractor.writeCacheFile(emptyFile, emptyList()))
            val loadedEmpty = EmbeddedSubtitleExtractor.readCacheFile(emptyFile)
            assertNotNull(loadedEmpty)
            assertTrue(loadedEmpty!!.isEmpty())

            file.setLastModified(1_000L)
            emptyFile.setLastModified(5_000L)
            EmbeddedSubtitleExtractor.trimCacheIfNeeded(cacheDir, emptyFile.length())
            assertFalse(file.exists())
            assertTrue(emptyFile.exists())
        } finally {
            cacheDir.deleteRecursively()
        }
    }

    @Test
    fun playerTransformHelper_computesFitSizeAndMpvHwdecMapping() {
        assertEquals("mediacodec,mediacodec-copy,no", MediaProbeHelper.mpvHwdecValue(MediaProbeHelper.DECODER_AUTO))
        assertEquals("mediacodec", MediaProbeHelper.mpvHwdecValue(MediaProbeHelper.DECODER_HW))
        assertEquals("mediacodec-copy", MediaProbeHelper.mpvHwdecValue(MediaProbeHelper.DECODER_HW_PLUS))
        assertEquals("no", MediaProbeHelper.mpvHwdecValue(MediaProbeHelper.DECODER_SW))

        val fit = PlayerTransformHelper.computeTargetSize(1080, 2400, 1920, 1080, 1.0f, 0)
        assertEquals(1080, fit[0])
        assertEquals(608, fit[1])
    }

    @Test
    fun playStoreComplianceAndLightModeSheetFixes_arePresentInManifestAndSources() {
        val manifest = listOf(
            File("src/main/AndroidManifest.xml"),
            File("app/src/main/AndroidManifest.xml")
        ).first { it.exists() }.readText()
        assertTrue(manifest.contains("MANAGE_EXTERNAL_STORAGE"))
        assertFalse(manifest.contains("requestLegacyExternalStorage"))
        assertFalse(manifest.contains("android.permission.INTERNET"))

        val mainSrcCheck = listOf(
            File("src/main/java/com/nexaplay/video/MainActivity.java"),
            File("app/src/main/java/com/nexaplay/video/MainActivity.java")
        ).first { it.exists() }.readText()
        assertTrue(mainSrcCheck.contains("ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION"))
        assertTrue(mainSrcCheck.contains("isExternalStorageManager"))

        val srcFiles = listOf(
            File("src/main/java/com/nexaplay/video"),
            File("app/src/main/java/com/nexaplay/video")
        ).first { it.isDirectory }.walkTopDown().filter { it.isFile }.toList()

        val uiHelperSrc = srcFiles.first { it.name == "UiHelper.java" }.readText()
        assertTrue(uiHelperSrc.contains("showChoiceSheet("))
        assertTrue(uiHelperSrc.contains("applyTextColorRecursive("))

        val settingsSrc = srcFiles.first { it.name == "SettingsActivity.java" }.readText()
        assertTrue(settingsSrc.contains("UiHelper.showChoiceSheet("))

        val mainSrc = srcFiles.first { it.name == "MainActivity.java" }.readText()
        assertFalse(mainSrc.contains("0xFFF3F4F6"))
        assertTrue(mainSrc.contains("SortSheetHelper.show("))
        assertFalse(mainSrc.contains("UiHelper.addSheetRow(this, c, bs, R.drawable.ic_vault, \"Move to Private Folder\""))
    }

    @Test
    fun vaultManager_locksAndRemovesOriginalSinglePass_andRepositoryEvictsMovedPaths() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val db = ZynkDatabase.createInMemory(ctx)
        val prefs = ctx.getSharedPreferences("zynk_vault_test_prefs", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val repo = ZynkMediaRepository.createForTests(ctx, db, prefs)
        repo.ensureHydratedBlocking()

        val tmpDir = kotlin.io.path.createTempDirectory("zynk_vault_e2e").toFile()
        try {
            val folderDir = File(tmpDir, "SampleClips").apply { mkdirs() }
            val srcVideo = File(folderDir, "clip_test.mp4")
            val payload = ByteArray(150_000)
            SecureRandom().nextBytes(payload)
            srcVideo.writeBytes(payload)

            val otherVideo = File(folderDir, "keep_me.mp4")
            otherVideo.writeBytes(ByteArray(4096) { 0x2A })

            repo.replaceCachedVideos(
                listOf(
                    CachedVideoEntity(
                        path = srcVideo.absolutePath,
                        title = "clip_test.mp4",
                        folderName = "SampleClips",
                        duration = 12_000L,
                        size = payload.size.toLong()
                    ),
                    CachedVideoEntity(
                        path = otherVideo.absolutePath,
                        title = "keep_me.mp4",
                        folderName = "SampleClips",
                        duration = 5_000L,
                        size = 4096L
                    )
                )
            )
            repo.flushPendingForTests()
            assertEquals(2, repo.getCachedVideosBlocking().size)

            val kg = KeyGenerator.getInstance("AES").apply { init(256) }
            val vaultMgr = VaultManager.createForTests(ctx, kg.generateKey())
            val item = VideoItem().apply {
                title = "clip_test.mp4"
                path = srcVideo.absolutePath
                folderName = "SampleClips"
                duration = 12_000L
                size = payload.size.toLong()
            }
            val outcome = vaultMgr.lockVideoIntoVault(item)
            assertEquals(VaultManager.LockOutcome.Status.LOCKED_AND_REMOVED, outcome.status)
            assertFalse("Original file must be removed after locking", srcVideo.exists())
            assertEquals(1, vaultMgr.vaultVideos.size)

            val lockedItem = vaultMgr.vaultVideos[0]
            assertEquals("clip_test.mp4", lockedItem.title)
            val streamReader = vaultMgr.openStreamReader(lockedItem.vaultFileName)
            assertNotNull(streamReader)
            assertArrayEquals(payload, VaultCipherDataSource.readAllBytesForTest(streamReader!!))
            streamReader.close()

            repo.removeCachedVideosByPaths(listOf(srcVideo.absolutePath))
            repo.flushPendingForTests()
            val remainingCached = repo.getCachedVideosBlocking()
            assertEquals(1, remainingCached.size)
            assertEquals(otherVideo.absolutePath, remainingCached[0].path)

            assertTrue(vaultMgr.restoreFromVault(lockedItem))
            val restoreDir = File(
                android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_MOVIES),
                VaultManager.RESTORE_FOLDER_NAME
            )
            val restoredFile = File(restoreDir, "clip_test.mp4")
            assertTrue(restoredFile.exists())
            assertArrayEquals(payload, restoredFile.readBytes())
            assertFalse(srcVideo.exists())
            assertEquals(0, vaultMgr.vaultVideos.size)
        } finally {
            File(
                android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_MOVIES),
                VaultManager.RESTORE_FOLDER_NAME
            ).deleteRecursively()
            tmpDir.deleteRecursively()
            db.close()
        }
    }

    @Test
    fun selectionCheckboxAndMultilineRenameInput_renderAsDesigned() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val iv = android.widget.ImageView(ctx)

        UiHelper.bindSelectionCheckbox(iv, true, true, 0xFFFF4D1A.toInt())
        assertEquals(android.view.View.VISIBLE, iv.visibility)
        assertNotNull(iv.drawable)
        assertEquals(android.graphics.Color.WHITE, iv.imageTintList?.defaultColor)
        assertTrue(iv.paddingLeft > 0)

        UiHelper.bindSelectionCheckbox(iv, true, false, 0xFFFF4D1A.toInt())
        assertEquals(android.view.View.VISIBLE, iv.visibility)
        assertTrue(iv.drawable == null)
        assertEquals(0, iv.paddingLeft)

        val et = UiHelper.styledMultilineInput(ctx, "File name", "Very_Long_Sample_Video_Title_For_Full_Display_2026.mp4")
        assertTrue((et.inputType and android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE) != 0)
        assertEquals(10, et.maxLines)
        et.append("\nignored")
        assertFalse(et.text.toString().contains('\n'))

        val themedCtx = android.view.ContextThemeWrapper(ctx, R.style.AppTheme)
        val root = android.view.LayoutInflater.from(themedCtx).inflate(R.layout.activity_main, null)
        val labels = listOf(
            R.id.tvActionSelectAll to "All",
            R.id.tvActionCopy to "Copy",
            R.id.tvActionMove to "Move",
            R.id.tvActionRename to "Rename",
            R.id.tvActionVault to "Vault",
            R.id.tvActionDelete to "Delete"
        )
        for ((id, text) in labels) {
            val tv = root.findViewById<android.widget.TextView>(id)
            assertNotNull(tv)
            assertEquals(text, tv.text.toString())
        }
    }

    @Test
    fun memoryCachePreload_returnsFoldersImmediatelyOnMainThread() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val db = ZynkDatabase.createInMemory(ctx)
        val prefs = ctx.getSharedPreferences("zynk_preload_test_prefs", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        try {
            val repo = ZynkMediaRepository.createForTests(ctx, db, prefs)
            repo.ensureHydratedBlocking()
            assertNotNull(repo.getCachedVideosSnapshot())
            assertTrue(repo.getCachedVideosSnapshot()!!.isEmpty())

            repo.replaceCachedVideos(
                listOf(
                    CachedVideoEntity(
                        path = "/storage/emulated/0/Movies/sample.mp4",
                        title = "sample.mp4",
                        folderName = "Movies",
                        duration = 9_000L,
                        size = 2048L
                    )
                )
            )
            val snap = repo.getCachedVideosSnapshot()
            assertNotNull(snap)
            assertEquals(1, snap!!.size)
            assertEquals("Movies", snap[0].folderName)

            repo.removeCachedVideosByPaths(listOf("/storage/emulated/0/Movies/sample.mp4"))
            assertTrue(repo.getCachedVideosSnapshot()!!.isEmpty())
        } finally {
            db.close()
        }
    }

    @Test
    fun playerDoubleTapZonesAndIconSizing_matchSpec() {
        assertEquals(-1, PlayerActivity.resolveDoubleTapZone(100f, 900f))
        assertEquals(-1, PlayerActivity.resolveDoubleTapZone(299f, 900f))
        assertEquals(0, PlayerActivity.resolveDoubleTapZone(300f, 900f))
        assertEquals(0, PlayerActivity.resolveDoubleTapZone(450f, 900f))
        assertEquals(0, PlayerActivity.resolveDoubleTapZone(600f, 900f))
        assertEquals(1, PlayerActivity.resolveDoubleTapZone(601f, 900f))
        assertEquals(1, PlayerActivity.resolveDoubleTapZone(899f, 900f))

        val ctx = android.view.ContextThemeWrapper(
            ApplicationProvider.getApplicationContext(),
            R.style.AppTheme
        )
        val root = android.view.LayoutInflater.from(ctx).inflate(R.layout.activity_player, null)
        val floatAudio = root.findViewById<android.view.View>(R.id.btnFloatAudio)
        val screenshot = root.findViewById<android.view.View>(R.id.btnScreenshot)
        val mute = root.findViewById<android.view.View>(R.id.btnPlayerMute)
        val rotate = root.findViewById<android.view.View>(R.id.btnPlayerRotate)
        assertEquals(floatAudio.layoutParams.width, screenshot.layoutParams.width)
        assertEquals(floatAudio.layoutParams.width, mute.layoutParams.width)
        assertEquals(floatAudio.layoutParams.width, rotate.layoutParams.width)
        assertEquals(floatAudio.paddingLeft, screenshot.paddingLeft)
        assertEquals(floatAudio.paddingLeft, mute.paddingLeft)
        assertEquals(floatAudio.paddingLeft, rotate.paddingLeft)
    }

    @Test
    fun vaultNxc2_encryptsEntireMultiMegabyteFileAndRestoresExactBytes() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val tmpDir = kotlin.io.path.createTempDirectory("zynk_nxc2_full").toFile()
        try {
            val folderDir = File(tmpDir, "PrivateClipDir").apply { mkdirs() }
            val srcFile = File(folderDir, "full_enc_demo.mp4")
            val payloadSize = 1_500_000
            val payload = ByteArray(payloadSize) { idx -> ((idx * 31 + 17) and 0xFF).toByte() }
            srcFile.writeBytes(payload)

            val kg = KeyGenerator.getInstance("AES").apply { init(256) }
            val vaultMgr = VaultManager.createForTests(ctx, kg.generateKey())
            val item = VideoItem().apply {
                title = "full_enc_demo.mp4"
                path = srcFile.absolutePath
                folderName = "PrivateClipDir"
                duration = 25_000L
                size = payloadSize.toLong()
            }
            val outcome = vaultMgr.lockVideoIntoVault(item)
            assertEquals(VaultManager.LockOutcome.Status.LOCKED_AND_REMOVED, outcome.status)
            assertFalse(srcFile.exists())
            assertNotNull(outcome.vaultFileName)

            val encFile = File(File(ctx.filesDir, "vault"), outcome.vaultFileName!!)
            assertTrue(encFile.isFile)
            val encBytes = encFile.readBytes()
            assertEquals('N'.code.toByte(), encBytes[0])
            assertEquals('X'.code.toByte(), encBytes[1])
            assertEquals('C'.code.toByte(), encBytes[2])
            assertEquals('2'.code.toByte(), encBytes[3])

            // Verify start, middle, and tail of ciphertext do NOT leak raw plaintext slices
            val startPlain = payload.copyOfRange(0, 64)
            val midPlain = payload.copyOfRange(750_000, 750_064)
            val tailPlain = payload.copyOfRange(payloadSize - 64, payloadSize)
            assertFalse(containsSlice(encBytes, startPlain))
            assertFalse(containsSlice(encBytes, midPlain))
            assertFalse(containsSlice(encBytes, tailPlain))

            val reader = vaultMgr.openStreamReader(outcome.vaultFileName)
            assertNotNull(reader)
            assertEquals(payloadSize.toLong(), reader!!.length())
            val seekSlice = ByteArray(4096)
            val readMid = reader.readAt(1_048_570L, seekSlice, 0, seekSlice.size)
            assertEquals(4096, readMid)
            assertArrayEquals(payload.copyOfRange(1_048_570, 1_048_570 + 4096), seekSlice)
            assertArrayEquals(payload, VaultCipherDataSource.readAllBytesForTest(reader))
            reader.close()

            val lockedItem = vaultMgr.vaultVideos.first { it.vaultFileName == outcome.vaultFileName }
            val restoreRes = vaultMgr.restoreFromVaultDetailed(lockedItem)
            assertTrue(restoreRes.success)
            assertEquals("Zynk Vault", restoreRes.displayPath)
            val restoreDir = File(
                android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_MOVIES),
                VaultManager.RESTORE_FOLDER_NAME
            )
            val restoredFile = File(restoreDir, "full_enc_demo.mp4")
            assertTrue(restoredFile.exists())
            assertArrayEquals(payload, restoredFile.readBytes())
            assertFalse(srcFile.exists())

            val themedCtx = android.view.ContextThemeWrapper(ctx, R.style.AppTheme)
            val vaultRoot = android.view.LayoutInflater.from(themedCtx).inflate(R.layout.activity_vault, null)
            assertEquals(android.view.View.GONE, vaultRoot.findViewById<android.view.View>(R.id.btnVaultViewDropdown).visibility)
            assertTrue(vaultRoot.findViewById<android.view.View>(R.id.btnConfirmEncrypt) is androidx.appcompat.widget.AppCompatButton)
        } finally {
            File(
                android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_MOVIES),
                VaultManager.RESTORE_FOLDER_NAME
            ).deleteRecursively()
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun vaultPin_enforces10AttemptLockoutAndRecoverySecretReset() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        ctx.getSharedPreferences("nexa_vault_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        val kg = KeyGenerator.getInstance("AES").apply { init(256) }
        val vaultMgr = VaultManager.createForTests(ctx, kg.generateKey())

        assertEquals(10, VaultManager.MAX_PIN_ATTEMPTS)
        vaultMgr.setPin("2468")
        vaultMgr.setRecoverySecret("alpha-99")
        assertTrue(vaultMgr.hasRecoverySecret())

        for (attempt in 1..9) {
            val res = vaultMgr.checkPinWithLockout("0000")
            assertFalse(res.success)
            assertFalse("Attempt $attempt must not lock yet", res.lockedOut)
            assertEquals(10 - attempt, res.remainingAttempts)
        }
        val tenth = vaultMgr.checkPinWithLockout("0000")
        assertFalse(tenth.success)
        assertTrue("10th failed attempt must trigger lockout", tenth.lockedOut)
        assertTrue(tenth.lockoutRemainingMs > 0L)
        assertTrue(vaultMgr.lockoutRemainingMs > 0L)

        // Even the real PIN is blocked during cooldown
        val blockedCorrect = vaultMgr.checkPinWithLockout("2468")
        assertFalse(blockedCorrect.success)
        assertTrue(blockedCorrect.lockedOut)

        // Recovery password/PIN resets PIN and clears lockout
        assertFalse(vaultMgr.verifyRecoverySecret("wrong-secret"))
        assertTrue(vaultMgr.verifyRecoverySecret("alpha-99"))
        vaultMgr.setPin("1357")
        assertEquals(0, vaultMgr.failedPinAttempts)
        assertEquals(0L, vaultMgr.lockoutRemainingMs)
        assertTrue(vaultMgr.checkPinWithLockout("1357").success)
    }

    @Test
    fun prefsResetAll_preservesUserCollectionsAndFavoritesChipIsSecondLast() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        ctx.getSharedPreferences("nexa_cfg", Context.MODE_PRIVATE).edit().clear().commit()
        val pm = PrefsManager(ctx)

        // 1. Per-scope sort & view state
        pm.setSort("F:/Movies/Action", 2, false)
        pm.setSort("C:3", 4, true)
        assertEquals(2, pm.getSortMode("F:/Movies/Action"))
        assertFalse(pm.isSortAsc("F:/Movies/Action"))
        assertEquals(4, pm.getSortMode("C:3"))
        assertTrue(pm.isSortAsc("C:3"))

        // 2. Populate user collections & settings
        val favPath = "/storage/emulated/0/Movies/old_fav.mp4"
        pm.toggleFavorite(favPath)
        val plItem = VideoItem().apply {
            path = favPath
            title = "old_fav.mp4"
        }
        pm.addToPlaylist("Chill", arrayListOf(plItem))
        pm.addSafFolder("content://com.android.externalstorage/tree/primary%3AClips", "Clips")
        pm.excludeFolder("SecretTmp")
        pm.savePosition(favPath, 33_000L)
        pm.addBookmark(favPath, 12_000L, "Intro")

        pm.setDecoderMode(3)
        pm.setGridView(true)
        pm.setDefaultSpeed(1.5f)
        pm.setDarkMode(false)

        // 3. Reset Settings only -> settings revert, user data remains intact
        pm.resetAll()
        assertEquals(MediaProbeHelper.DECODER_HW, pm.decoderMode)
        assertFalse(pm.isGridView)
        assertEquals(1.0f, pm.defaultSpeed, 0.001f)
        assertEquals(PrefsManager.THEME_ADAPTIVE, pm.themeMode)

        assertTrue(pm.isFavorite(favPath))
        assertEquals(listOf(favPath), pm.getPlaylistPaths("Chill"))
        assertEquals(1, pm.safFolders.size)
        assertTrue(pm.isFolderExcluded("SecretTmp"))
        assertEquals(33_000L, pm.getPosition(favPath))
        assertEquals(1, pm.getBookmarks(favPath).size)

        // 4. Rename/move path migration preserves favorites, playlists, position, and bookmarks
        val newPath = "/storage/emulated/0/Movies/renamed_fav.mp4"
        FileManagerHelper.migrateVideoPrefsPath(pm, favPath, newPath)
        assertFalse(pm.isFavorite(favPath))
        assertTrue(pm.isFavorite(newPath))
        assertEquals(listOf(newPath), pm.getPlaylistPaths("Chill"))
        assertEquals(33_000L, pm.getPosition(newPath))
        assertEquals(1, pm.getBookmarks(newPath).size)

        // 5. Verify Favorites pill is second-last in activity_main.xml (right before chipContinue)
        val themedCtx = android.view.ContextThemeWrapper(ctx, R.style.AppTheme)
        val root = android.view.LayoutInflater.from(themedCtx).inflate(R.layout.activity_main, null)
        val chipFavorites = root.findViewById<android.view.View>(R.id.chipFavorites)
        assertNotNull(chipFavorites)
        val strip = chipFavorites.parent as android.view.ViewGroup
        val childCount = strip.childCount
        assertTrue(childCount >= 6)
        assertEquals(R.id.chipFavorites, strip.getChildAt(childCount - 2).id)
        assertEquals(R.id.chipContinue, strip.getChildAt(childCount - 1).id)
    }

    @Test
    fun folderNewBadgeThumbnailSizeVaultSelectAllAndPillDialogs_matchSpec() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        ctx.getSharedPreferences("nexa_cfg", Context.MODE_PRIVATE).edit().clear().commit()
        val pm = PrefsManager(ctx)
        val themedCtx = android.view.ContextThemeWrapper(ctx, R.style.AppTheme)

        // 1. Enlarged video item thumbnail (96dp x 56dp)
        val videoRow = android.view.LayoutInflater.from(themedCtx).inflate(R.layout.item_video, null)
        val thumbContainer = videoRow.findViewById<android.view.View>(R.id.thumbContainer)
        assertNotNull(thumbContainer)
        assertEquals(UiHelper.dp(ctx, 96f), thumbContainer.layoutParams.width)
        assertEquals(UiHelper.dp(ctx, 56f), thumbContainer.layoutParams.height)

        // 2. Vault header Select All icon exists and starts GONE
        val vaultRoot = android.view.LayoutInflater.from(themedCtx).inflate(R.layout.activity_vault, null)
        val btnSelectAll = vaultRoot.findViewById<android.view.View>(R.id.btnVaultSelectAll)
        assertNotNull(btnSelectAll)
        assertEquals(android.view.View.GONE, btnSelectAll.visibility)

        // 3. Folder new-file count badge shows count of new unwatched videos and hides after completion
        val nowSec = System.currentTimeMillis() / 1000L
        val v1 = VideoItem().apply {
            path = "/storage/emulated/0/Movies/new_one.mp4"
            title = "new_one.mp4"
            dateAdded = nowSec
            dateModified = nowSec
        }
        val v2 = VideoItem().apply {
            path = "/storage/emulated/0/Movies/new_two.mp4"
            title = "new_two.mp4"
            dateAdded = nowSec
            dateModified = nowSec
        }
        val vOld = VideoItem().apply {
            path = "/storage/emulated/0/Movies/old.mp4"
            title = "old.mp4"
            dateAdded = nowSec - 10L * 86400L
            dateModified = nowSec - 10L * 86400L
        }
        val folder = FolderItem("Movies").apply {
            pathOrUri = "/storage/emulated/0/Movies"
            videos.addAll(listOf(v1, v2, vOld))
        }
        val adapter = FolderAdapter(arrayListOf(folder), pm, false, null)
        val parent = android.widget.FrameLayout(themedCtx)
        val vh = adapter.onCreateViewHolder(parent, 0)
        adapter.onBindViewHolder(vh, 0)
        val tvBadge = vh.itemView.findViewById<android.widget.TextView>(R.id.tvFolderNewCount)
        assertNotNull(tvBadge)
        assertEquals(android.view.View.VISIBLE, tvBadge.visibility)
        assertEquals("2", tvBadge.text.toString())

        pm.markWatched(v1.path)
        pm.setCompleted(v2.path, true)
        adapter.submitList(arrayListOf(folder))
        adapter.onBindViewHolder(vh, 0)
        assertEquals(android.view.View.GONE, tvBadge.visibility)

        // 4. Pill-button confirmation dialog for Delete & Move to Vault
        val act = org.robolectric.Robolectric.buildActivity(androidx.appcompat.app.AppCompatActivity::class.java).create().get()
        act.setTheme(R.style.AppTheme)
        var confirmed = false
        val dlg = UiHelper.showConfirmPillDialog(
            act,
            pm,
            "Delete Permanently",
            "Delete demo.mp4 permanently?",
            "Delete",
            true
        ) { confirmed = true }
        val btnCancel = dlg.findViewById<android.widget.TextView>(android.R.id.button2)
        val btnConfirm = dlg.findViewById<android.widget.TextView>(android.R.id.button1)
        assertNotNull(btnCancel)
        assertNotNull(btnConfirm)
        assertEquals("Cancel", btnCancel!!.text.toString())
        assertEquals("Delete", btnConfirm!!.text.toString())
        btnConfirm.performClick()
        assertTrue(confirmed)
        assertFalse(dlg.isShowing)
    }

    @Test
    fun playerSeekBarPaddingTwoLineTitlesAndVaultMultiSelect_matchSpec() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val themedCtx = android.view.ContextThemeWrapper(ctx, R.style.AppTheme)

        // 1. Two-line video titles in item_video.xml
        val videoRow = android.view.LayoutInflater.from(themedCtx).inflate(R.layout.item_video, null)
        val tvTitle = videoRow.findViewById<android.widget.TextView>(R.id.tvVideoTitle)
        assertNotNull(tvTitle)
        assertEquals(2, tvTitle.maxLines)

        // 2. Player SeekBar thumb padding & unclipped container prevent start/end dot clipping
        val playerRoot = android.view.LayoutInflater.from(themedCtx).inflate(R.layout.activity_player, null)
        val seekBarRow = playerRoot.findViewById<android.view.ViewGroup>(R.id.seekBarRow)
        val seekBar = playerRoot.findViewById<android.widget.SeekBar>(R.id.seekBar)
        assertNotNull(seekBarRow)
        assertNotNull(seekBar)
        assertFalse(seekBarRow.clipChildren)
        assertFalse(seekBarRow.clipToPadding)
        assertTrue(seekBar.paddingStart >= UiHelper.dp(ctx, 11f))
        assertTrue(seekBar.paddingEnd >= UiHelper.dp(ctx, 11f))
        assertEquals(UiHelper.dp(ctx, 8f), seekBar.thumbOffset)

        // 3. Vault multi-select action bar & unique selectionKey for vault items
        val vaultRoot = android.view.LayoutInflater.from(themedCtx).inflate(R.layout.activity_vault, null)
        val actionBar = vaultRoot.findViewById<android.view.View>(R.id.vaultSelectionActionBar)
        assertNotNull(actionBar)
        assertEquals(android.view.View.GONE, actionBar.visibility)
        assertNotNull(vaultRoot.findViewById<android.view.View>(R.id.btnVaultBarSelectAll))
        assertNotNull(vaultRoot.findViewById<android.view.View>(R.id.btnVaultBarRestore))
        assertNotNull(vaultRoot.findViewById<android.view.View>(R.id.btnVaultBarDelete))
        assertEquals("All", vaultRoot.findViewById<android.widget.TextView>(R.id.tvVaultBarSelectAll).text.toString())
        assertEquals("Restore", vaultRoot.findViewById<android.widget.TextView>(R.id.tvVaultBarRestore).text.toString())
        assertEquals("Delete", vaultRoot.findViewById<android.widget.TextView>(R.id.tvVaultBarDelete).text.toString())

        val vaultItem = VideoItem().apply {
            isVaultItem = true
            vaultFileName = "vault_999.nxc"
            path = "/storage/emulated/0/Movies/dup.mp4"
        }
        assertEquals("vault_999.nxc", VideoAdapter.selectionKey(vaultItem))
        val normalItem = VideoItem().apply {
            isVaultItem = false
            path = "/storage/emulated/0/Movies/normal.mp4"
        }
        assertEquals("/storage/emulated/0/Movies/normal.mp4", VideoAdapter.selectionKey(normalItem))
    }

    @Test
    fun launcherSplashDialogsAndVaultPolish_matchSpec() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val pm = PrefsManager(ctx)
        val themedCtx = android.view.ContextThemeWrapper(ctx, R.style.AppTheme)

        fun readResFile(rel: String): String = listOf(File("src/main/$rel"), File("app/src/main/$rel")).first { it.exists() }.readText()

        // 1. Launcher background matches new logo background (#222222) and splash uses vector logo & card surface color
        val launcherBgXml = readResFile("res/drawable/ic_launcher_bg.xml")
        assertTrue(launcherBgXml.contains("#222222"))
        val launcherFgXml = readResFile("res/drawable/ic_launcher_fg.xml")
        assertTrue(launcherFgXml.contains("<vector"))
        assertTrue(launcherFgXml.contains("#FF5F2F"))

        val splashXml = readResFile("res/drawable/bg_launch_splash.xml")
        assertTrue(splashXml.contains("#222222"))
        assertTrue(splashXml.contains("@drawable/ic_launcher_splash_art"))

        val v31StylesXml = readResFile("res/values-v31/styles.xml")
        assertTrue(v31StylesXml.contains("@color/nexa_card_pressed"))
        assertTrue(v31StylesXml.contains("@drawable/ic_launcher_splash_art"))

        // 2. Dialog rounded drawable has NO stroke border
        val dialogBgXml = readResFile("res/drawable/bg_dialog_rounded.xml")
        assertFalse("Dialog background must not have edge stroke", dialogBgXml.contains("<stroke"))

        // 3. Centered reduced-size pill dialog layout & borderless themed progress dialogs
        val act = org.robolectric.Robolectric.buildActivity(androidx.appcompat.app.AppCompatActivity::class.java).create().get()
        act.setTheme(R.style.AppTheme)
        val moveDlg = UiHelper.showConfirmPillDialog(
            act,
            pm,
            "Move to Private Vault",
            "1 video will be moved to Private Vault, which is only accessible to you.",
            "Move",
            false
        ) {}
        val btnMove = moveDlg.findViewById<android.widget.TextView>(android.R.id.button1)!!
        val btnMoveCancel = moveDlg.findViewById<android.widget.TextView>(android.R.id.button2)!!
        assertEquals("Move", btnMove.text.toString())
        assertEquals("Cancel", btnMoveCancel.text.toString())
        assertEquals(android.view.Gravity.CENTER, btnMove.gravity and android.view.Gravity.CENTER)
        assertEquals(android.view.Gravity.CENTER, btnMoveCancel.gravity and android.view.Gravity.CENTER)
        val moveWin = moveDlg.window!!
        assertEquals(android.view.Gravity.CENTER, moveWin.attributes.gravity)
        assertTrue(moveWin.attributes.width <= UiHelper.dp(act, 380f))
        assertTrue(moveWin.decorView.background is android.graphics.drawable.GradientDrawable)
        moveDlg.dismiss()

        fun collectTexts(root: android.view.View): List<String> {
            val out = mutableListOf<String>()
            if (root is android.widget.TextView && root.visibility == android.view.View.VISIBLE) {
                val txt = root.text.toString()
                if (txt.isNotEmpty()) out.add(txt)
            }
            if (root is android.view.ViewGroup) {
                for (i in 0 until root.childCount) out.addAll(collectTexts(root.getChildAt(i)))
            }
            return out
        }

        val vaultProg = UiHelper.showProgressDialog(act, pm, "Moving to Vault", "Locking 1 video...")
        val progWin = vaultProg.window!!
        val vaultTexts = collectTexts(progWin.decorView)
        assertEquals(listOf("Moving to Vault", "Locking 1 video..."), vaultTexts)
        assertEquals(android.view.Gravity.CENTER, progWin.attributes.gravity)
        assertTrue(progWin.decorView.background is android.graphics.drawable.GradientDrawable)
        vaultProg.dismiss()

        val unlockProg = MainFileOpsHelper.showWaitDialog(act, pm, "Unlocking", "Restoring to Zynk Vault...")
        val unlockTexts = collectTexts(unlockProg.window!!.decorView)
        assertEquals(listOf("Unlocking", "Restoring to Zynk Vault..."), unlockTexts)
        assertEquals(android.view.Gravity.CENTER, unlockProg.window!!.attributes.gravity)
        unlockProg.dismiss()

        // 4. Verify folder delete label, warning strings, Vault thumbnails & recovery key UI polish in sources
        val srcDir = listOf(File("src/main/java/com/nexaplay/video"), File("app/src/main/java/com/nexaplay/video")).first { it.isDirectory }
        val mainSrc = File(srcDir, "MainActivity.java").readText()
        assertTrue(mainSrc.contains("\"Delete folder\""))
        assertFalse(mainSrc.contains("\"Delete files\""))
        assertTrue(mainSrc.contains("files will be permanently deleted from your device."))
        assertTrue(mainSrc.contains("will be moved to Private Vault, which is only accessible to you."))

        val adaptersSrc = File(srcDir, "Adapters.java").readText()
        assertTrue(adaptersSrc.contains("vaultThumbnailCacheKey("))
        assertTrue(adaptersSrc.contains("openMediaDataSource(item)"))

        val vaultSrc = File(srcDir, "VaultActivity.java").readText()
        assertTrue(vaultSrc.contains("addRecoveryInputRow("))
        assertTrue(vaultSrc.contains("R.drawable.ic_eye_outline"))
        assertTrue(vaultSrc.contains("boolean show = unlocked && inPickerFolders && openPickerFolder != null && !pickerFolderVideos.isEmpty();"))
    }

    @Test
    fun bookmarkRapidMutation_handlesQuickAddUpdateRemoveWithoutStaleOverwrite() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val db = ZynkDatabase.createInMemory(ctx)
        val prefs = ctx.getSharedPreferences("zynk_bm_race_prefs", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()

        val repo = ZynkMediaRepository.createForTests(ctx, db, prefs)
        val fired = java.util.concurrent.atomic.AtomicInteger(0)
        val listener = Runnable { fired.incrementAndGet() }
        repo.addHydrationListener(listener)
        repo.ensureHydratedBlocking()
        assertEquals(1, fired.get())
        repo.removeHydrationListener(listener)

        val videoPath = "/storage/emulated/0/Movies/race_test.mp4"
        repo.addBookmark(videoPath, 10_000L, "First")
        repo.addBookmark(videoPath, 25_000L, "Second")
        repo.updateBookmarkLabel(videoPath, 1, "Updated Second")
        repo.removeBookmark(videoPath, 0)
        repo.flushPendingForTests()

        val saved = repo.getBookmarks(videoPath)
        assertEquals(1, saved.size)
        assertEquals(25_000L, saved[0].positionMs)
        assertEquals("Updated Second", saved[0].label)

        db.close()
    }

    @Test
    fun companionSubtitleDeletionAndEmptyDirCleanup_workProperly() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val rootDir = kotlin.io.path.createTempDirectory("zynk_sub_clean_test").toFile()
        try {
            val emptyDir = File(rootDir, "EmptyFolder").apply { mkdirs() }
            val nonEmptyDir = File(rootDir, "KeepFolder").apply { mkdirs() }
            val videoFile = File(nonEmptyDir, "episode.mp4").apply { writeText("vid") }
            val srtFile = File(nonEmptyDir, "episode.srt").apply { writeText("1\n00:00:01,000 --> 00:00:02,000\nLine") }
            val vttFile = File(nonEmptyDir, "episode.vtt").apply { writeText("WEBVTT\n\n00:00:01.000 --> 00:00:02.000\nLine") }
            val keepFile = File(nonEmptyDir, "notes.txt").apply { writeText("keep") }

            val item = VideoItem().apply {
                title = "episode.mp4"
                path = videoFile.absolutePath
            }
            assertTrue(FileManagerHelper.deleteVideoFromDevice(ctx, item))
            assertFalse(videoFile.exists())
            assertFalse(srtFile.exists())
            assertFalse(vttFile.exists())
            assertTrue(keepFile.exists())

            MainFileOpsHelper.deleteEmptyDirs(listOf(emptyDir, nonEmptyDir))
            assertFalse(emptyDir.exists())
            assertTrue(nonEmptyDir.exists())
        } finally {
            rootDir.deleteRecursively()
        }
    }

    @Test
    fun securityPrivacyAndSubtitleLock_behaveAsDesigned() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val pm = PrefsManager(ctx)

        // 1. SubtitleOverlayView blocks interaction while Kid/Screen Lock is active
        val overlay = SubtitleOverlayView(ctx)
        overlay.visibility = android.view.View.VISIBLE
        overlay.setInteractionLocked(true)
        val down = android.view.MotionEvent.obtain(0L, 0L, android.view.MotionEvent.ACTION_DOWN, 10f, 10f, 0)
        assertFalse(overlay.onTouchEvent(down))
        down.recycle()

        // 2. EmbeddedSubtitleExtractor clamps overlapping sequential raw cue end timestamps
        val track = EmbeddedSubtitleExtractor.ExtractedTrack(0, 1)
        track.addSequentialRawCue(1_000L, 5_000L, "First")
        track.addSequentialRawCue(2_500L, 3_000L, "Second")
        val cues = track.getCuesSnapshot()
        assertEquals(2, cues.size)
        assertEquals(2_500L, cues[0].endMs)
        assertEquals("First", cues[0].text)
        assertEquals(2_500L, cues[1].startMs)

        // 3. Vault MediaSession metadata masks real filename & folder
        val session = PlayerMediaSessionHelper.createMediaSession(ctx, object : PlayerMediaSessionHelper.SessionActions {
            override fun onPlay() {}
            override fun onPause() {}
            override fun onSkipToNext() {}
            override fun onSkipToPrevious() {}
            override fun onFastForward() {}
            override fun onRewind() {}
            override fun onSeekTo(pos: Long) {}
        })
        assertNotNull(session)
        val vaultItem = VideoItem().apply {
            isVaultItem = true
            title = "SecretPersonalClip.mp4"
            folderName = "MySecretFolder"
            duration = 12_000L
        }
        val md = PlayerMediaSessionHelper.buildMediaMetadata(vaultItem, 12_000L)
        assertEquals("Private Video", md.getString(android.media.MediaMetadata.METADATA_KEY_TITLE))
        assertEquals("Private Vault", md.getString(android.media.MediaMetadata.METADATA_KEY_ARTIST))
        PlayerMediaSessionHelper.updateMediaSessionMetadata(session, vaultItem, 12_000L)
        session?.release()

        // 4. PrefsManager.resetAll preserves security/lock flags while resetting playback settings
        pm.raw().edit()
            .putBoolean("app_lock_enabled", true)
            .putBoolean("vault_bio_enabled", true)
            .putInt("seek_sec", 30)
            .commit()
        pm.resetAll()
        assertTrue(pm.raw().getBoolean("app_lock_enabled", false))
        assertTrue(pm.raw().getBoolean("vault_bio_enabled", false))
        assertEquals(10, pm.seekSec)

        // 5. NexaApp lock suppression toggle
        NexaApp.suppressNextBackgroundLock()
        NexaApp.clearBackgroundLockSuppression()
        assertTrue(NexaApp.getSessionGeneration() >= 0L)
    }

    @Test
    fun allFilesAccessDialogsAndPlaybackFallbackLogging_workAsDesigned() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val prefs = PrefsManager(ctx)
        prefs.clearPlaybackErrorLog()
        assertEquals("No playback errors recorded", prefs.playbackErrorLog)

        // 1. Rolling playback error log keeps newest first and caps at 12
        for (i in 1..15) {
            prefs.recordPlaybackError("ERR_$i test detail")
        }
        val logText = prefs.playbackErrorLog
        val lines = logText.split('\n')
        assertEquals(12, lines.size)
        assertTrue(lines[0].contains("ERR_15"))
        assertFalse(logText.contains("ERR_1 test"))
        prefs.clearPlaybackErrorLog()
        assertEquals("No playback errors recorded", prefs.playbackErrorLog)

        // 2. MediaStore URI resolution helper
        val validItem = VideoItem().apply {
            id = "12345"
            path = "/storage/emulated/0/Movies/sample.mp4"
            isVaultItem = false
        }
        val resolved = NexaPlaybackEngineHolder.resolveMediaStoreUri(validItem)
        assertNotNull(resolved)
        assertEquals("content://media/external/video/media/12345", resolved.toString())

        val contentItem = VideoItem().apply {
            id = "bad"
            path = "content://media/external/video/media/99"
            isVaultItem = false
        }
        assertEquals("content://media/external/video/media/99",
            NexaPlaybackEngineHolder.resolveMediaStoreUri(contentItem).toString())

        val vaultItem = VideoItem().apply {
            id = "12345"
            path = "zynk-vault://abc"
            isVaultItem = true
        }
        assertNull(NexaPlaybackEngineHolder.resolveMediaStoreUri(vaultItem))
        assertNull(NexaPlaybackEngineHolder.resolveMediaStoreUri(VideoItem().apply { id = "not_a_num" }))

        // 3. Error classification & label helper
        assertEquals("sample.mp4", PlayerActivity.safeMediaLabel("/storage/emulated/0/Movies/sample.mp4"))
        assertEquals("Cannot decrypt or play private video", PlayerActivity.classifyMpvErrorMessage(-1, "vault_fd"))
        assertEquals("Cannot read video from storage", PlayerActivity.classifyMpvErrorMessage(-1, "content_fd"))
        assertEquals("File not found or was moved", PlayerActivity.classifyMpvErrorMessage(-1, "missing_file"))
        assertEquals("Playback error — format or codec not supported", PlayerActivity.classifyMpvErrorMessage(-1, "file"))
        assertEquals("Playback error — cannot play this video", PlayerActivity.classifyMpvErrorMessage(0, "file"))

        // 4. All Files Access popup & Why dialog are centered, borderless, Zynk-branded, and wired
        val activity = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        var opened = false
        var dismissed = false
        val permDlg = UiHelper.showAllFilesAccessDialog(
            activity,
            prefs,
            { opened = true },
            { dismissed = true }
        )
        assertTrue(permDlg.isShowing)
        assertEquals(android.view.Gravity.CENTER, permDlg.window?.attributes?.gravity)
        val permBg = permDlg.window?.decorView?.background
        assertTrue(permBg is android.graphics.drawable.GradientDrawable)
        if (permBg is android.graphics.drawable.GradientDrawable) {
            assertEquals(NexaTheme.surfaceElevated(prefs.isDarkMode), permBg.color?.defaultColor)
        }
        val permTexts = collectTexts(permDlg.window?.decorView)
        assertTrue(permTexts.any { it.contains("To play video, audio & subtitle") })
        assertTrue(permTexts.none { it.contains("MX Player", ignoreCase = true) })
        permDlg.findViewById<android.view.View>(android.R.id.button1)?.performClick()
        assertTrue(opened)
        assertFalse(dismissed)

        val permDlg2 = UiHelper.showAllFilesAccessDialog(
            activity,
            prefs,
            { },
            { dismissed = true }
        )
        permDlg2.findViewById<android.view.View>(android.R.id.button2)?.performClick()
        assertTrue(dismissed)

        val whyDlg = UiHelper.showWhyAllFilesDialog(activity, prefs)
        assertTrue(whyDlg.isShowing)
        assertEquals(android.view.Gravity.CENTER, whyDlg.window?.attributes?.gravity)
        val whyTexts = collectTexts(whyDlg.window?.decorView)
        assertTrue(whyTexts.any { it.contains("Zynk Player") })
        assertTrue(whyTexts.none { it.contains("MX Player", ignoreCase = true) })
        whyDlg.dismiss()

        // 5. Layout & source sanity checks
        val mainXml = listOf(
            File("src/main/res/layout/activity_main.xml"),
            File("app/src/main/res/layout/activity_main.xml")
        ).first { it.exists() }.readText()
        assertTrue(mainXml.contains("permissionEmptyContainer"))
        assertTrue(mainXml.contains("Zynk Player requires"))
        assertFalse(mainXml.contains("MX Player"))

        val playerSrc = listOf(
            File("src/main/java/com/nexaplay/video/PlayerActivity.java"),
            File("app/src/main/java/com/nexaplay/video/PlayerActivity.java")
        ).first { it.exists() }.readText()
        assertTrue(playerSrc.contains("openFileDescriptor("))
        assertTrue(playerSrc.contains("HW_FALLBACK_WATCHDOG_MS"))
        assertTrue(playerSrc.contains("recordPlaybackError("))
        assertFalse(playerSrc.contains("org.videolan"))
        assertFalse(playerSrc.contains("androidx.media3"))
    }

    @Test
    fun eqQueueAndAdaptiveTheme_regressions() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val prefs = PrefsManager(ctx)

        // 1. Safe Equalizer wrappers never throw UnsatisfiedLinkError without libmpv.so
        val bands = NexaAudioFxHelper.safeEqBandCount()
        assertEquals(10, bands)
        assertTrue(NexaAudioFxHelper.safeEqBandFrequency(0) > 0f)
        assertTrue(NexaAudioFxHelper.safeEqBandFrequency(9) > 1000f)
        val presets = NexaAudioFxHelper.safeEqPresetCount()
        assertTrue(presets >= 10)
        assertTrue(NexaAudioFxHelper.safeEqPresetName(1).isNotBlank())
        val preOut = floatArrayOf(0f)
        val amps = NexaAudioFxHelper.safeEqPresetBands(1, bands, preOut)
        assertEquals(bands, amps.size)

        // 2. Adaptive theme is default and switches cleanly between Adaptive/Light/Dark
        prefs.raw().edit().remove("theme_mode").remove("theme_dark_v3").commit()
        assertEquals(PrefsManager.THEME_ADAPTIVE, prefs.themeMode)
        assertEquals(
            androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM,
            prefs.appCompatNightMode
        )

        prefs.setThemeMode(PrefsManager.THEME_LIGHT)
        assertEquals(PrefsManager.THEME_LIGHT, prefs.themeMode)
        assertFalse(prefs.isDarkMode)
        assertEquals(
            androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_NO,
            prefs.appCompatNightMode
        )

        prefs.setThemeMode(PrefsManager.THEME_DARK)
        assertEquals(PrefsManager.THEME_DARK, prefs.themeMode)
        assertTrue(prefs.isDarkMode)
        assertEquals(
            androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_YES,
            prefs.appCompatNightMode
        )

        prefs.resetAll()
        assertEquals(PrefsManager.THEME_ADAPTIVE, prefs.themeMode)
        assertEquals(
            androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM,
            prefs.appCompatNightMode
        )

        // 3. Adaptive mode follows system uiMode configuration
        val cfg = ctx.resources.configuration
        val origUiMode = cfg.uiMode
        try {
            cfg.uiMode = (cfg.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK.inv()) or
                android.content.res.Configuration.UI_MODE_NIGHT_YES
            assertTrue(prefs.isDarkMode)
            cfg.uiMode = (cfg.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK.inv()) or
                android.content.res.Configuration.UI_MODE_NIGHT_NO
            assertFalse(prefs.isDarkMode)
        } finally {
            cfg.uiMode = origUiMode
        }

        // 4. Me tab has no Dark Mode toggle; Settings uses App theme choice sheet; Queue uses RecyclerView
        val mainXml = listOf(
            File("src/main/res/layout/activity_main.xml"),
            File("app/src/main/res/layout/activity_main.xml")
        ).first { it.exists() }.readText()
        assertFalse(mainXml.contains("rowMeDarkMode"))
        assertFalse(mainXml.contains("meDarkModeSwitchHost"))

        val settingsSrc = listOf(
            File("src/main/java/com/nexaplay/video/SettingsActivity.java"),
            File("app/src/main/java/com/nexaplay/video/SettingsActivity.java")
        ).first { it.exists() }.readText()
        assertTrue(settingsSrc.contains("\"App theme\""))
        assertTrue(settingsSrc.contains("PrefsManager.THEME_NAMES"))

        val overlaySrc = listOf(
            File("src/main/java/com/nexaplay/video/PlayerOverlayHelper.java"),
            File("app/src/main/java/com/nexaplay/video/PlayerOverlayHelper.java")
        ).first { it.exists() }.readText()
        assertTrue(overlaySrc.contains("new RecyclerView(act)"))
        assertTrue(overlaySrc.contains("QueueEntry"))
    }

    @Test
    fun bottomSheetNavColorAndDoubleBackExit_matchSpec() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val themedCtx = android.view.ContextThemeWrapper(ctx, R.style.AppTheme)

        // 1. Sheet layouts use tight bottom padding so options sit directly above nav buttons
        val sheetView = android.view.LayoutInflater.from(themedCtx).inflate(R.layout.sheet_actions, null)
        assertEquals(UiHelper.dp(ctx, 6f), sheetView.paddingBottom)
        val sortView = android.view.LayoutInflater.from(themedCtx).inflate(R.layout.dialog_sort, null)
        assertEquals(UiHelper.dp(ctx, 8f), sortView.paddingBottom)

        // 2. UiHelper bottom sheet surface matches Dark/Light sheet color behind the nav bar
        val pm = PrefsManager(ctx)
        pm.setThemeMode(PrefsManager.THEME_DARK)
        val darkSheet = com.google.android.material.bottomsheet.BottomSheetDialog(themedCtx)
        darkSheet.setContentView(sheetView)
        UiHelper.setupBottomSheet(darkSheet)
        val darkBg = darkSheet.findViewById<android.view.View>(com.google.android.material.R.id.design_bottom_sheet)!!.background as android.graphics.drawable.GradientDrawable
        assertEquals(NexaTheme.surfaceElevated(true), darkBg.color!!.defaultColor)

        pm.setThemeMode(PrefsManager.THEME_LIGHT)
        val lightSheet = com.google.android.material.bottomsheet.BottomSheetDialog(themedCtx)
        lightSheet.setContentView(android.view.LayoutInflater.from(themedCtx).inflate(R.layout.sheet_actions, null))
        UiHelper.setupBottomSheet(lightSheet)
        val lightBg = lightSheet.findViewById<android.view.View>(com.google.android.material.R.id.design_bottom_sheet)!!.background as android.graphics.drawable.GradientDrawable
        assertEquals(NexaTheme.surfaceElevated(false), lightBg.color!!.defaultColor)

        val uiHelperSrc = listOf(
            File("src/main/java/com/nexaplay/video/UiHelper.java"),
            File("app/src/main/java/com/nexaplay/video/UiHelper.java")
        ).first { it.exists() }.readText()
        assertTrue(uiHelperSrc.contains("w.setNavigationBarColor(landscape ? Color.TRANSPARENT : sheetColor)"))
        assertTrue(uiHelperSrc.contains("v.setPadding(0, 0, 0, 0);"))
        assertTrue(uiHelperSrc.contains("zynk_sheet_nav_fill"))

        // 2b. Dispatched navigation-bar inset fills zynk_sheet_nav_fill in both Dark and Light modes
        val darkCont = darkSheet.findViewById<android.widget.FrameLayout>(com.google.android.material.R.id.container)!!
        val navInsets = androidx.core.view.WindowInsetsCompat.Builder()
            .setInsets(androidx.core.view.WindowInsetsCompat.Type.navigationBars(), androidx.core.graphics.Insets.of(0, 0, 0, 96))
            .build()
        androidx.core.view.ViewCompat.dispatchApplyWindowInsets(darkCont, navInsets)
        val darkFill = darkCont.findViewWithTag<android.view.View>("zynk_sheet_nav_fill")
        assertNotNull(darkFill)
        assertEquals(android.view.View.VISIBLE, darkFill.visibility)
        assertEquals(96, darkFill.layoutParams.height)
        assertEquals(NexaTheme.surfaceElevated(true), (darkFill.background as android.graphics.drawable.ColorDrawable).color)

        val lightCont = lightSheet.findViewById<android.widget.FrameLayout>(com.google.android.material.R.id.container)!!
        androidx.core.view.ViewCompat.dispatchApplyWindowInsets(lightCont, navInsets)
        val lightFill = lightCont.findViewWithTag<android.view.View>("zynk_sheet_nav_fill")
        assertNotNull(lightFill)
        assertEquals(android.view.View.VISIBLE, lightFill.visibility)
        assertEquals(NexaTheme.surfaceElevated(false), (lightFill.background as android.graphics.drawable.ColorDrawable).color)

        // 3. Double-back exit pill exists in activity_main.xml with sleek compact size, Zynk logo, and exact label
        val mainView = android.view.LayoutInflater.from(themedCtx).inflate(R.layout.activity_main, null)
        val exitPill = mainView.findViewById<android.view.View>(R.id.exitToastPill)
        val exitLogoBadge = mainView.findViewById<android.view.View>(R.id.exitToastLogoBadge)
        val exitLogo = mainView.findViewById<android.widget.ImageView>(R.id.ivExitToastLogo)
        val exitLabel = mainView.findViewById<android.widget.TextView>(R.id.tvExitToastLabel)
        val fastScroller = mainView.findViewById<SimpleFastScroller>(R.id.fastScroller)
        assertNotNull(exitPill)
        assertNotNull(exitLogoBadge)
        assertNotNull(exitLogo)
        assertNotNull(exitLabel)
        assertNotNull(fastScroller)
        assertEquals(UiHelper.dp(ctx, 16f), exitLogoBadge.layoutParams.width)
        assertEquals(UiHelper.dp(ctx, 16f), exitLogoBadge.layoutParams.height)
        assertEquals(UiHelper.dp(ctx, 11f), exitPill.paddingLeft)
        assertEquals(UiHelper.dp(ctx, 7f), exitPill.paddingTop)
        assertEquals(android.view.View.GONE, exitPill.visibility)
        assertEquals("Tap again to exit app", exitLabel.text.toString())

        // 4. First Back press on Home root shows the pill instead of immediately exiting
        pm.setThemeMode(PrefsManager.THEME_DARK)
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val act = controller.get()
        val actPill = act.findViewById<android.view.View>(R.id.exitToastPill)
        val actFastScroller = act.findViewById<SimpleFastScroller>(R.id.fastScroller)
        assertNotNull(actFastScroller)
        assertEquals(pm.accentColor, actFastScroller.currentAccentColor)
        assertEquals(android.view.View.GONE, actPill.visibility)
        act.onBackPressedDispatcher.onBackPressed()
        assertEquals(android.view.View.VISIBLE, actPill.visibility)
        // Second Back press within window dismisses pill and moves task to back
        act.onBackPressedDispatcher.onBackPressed()
        assertEquals(android.view.View.GONE, actPill.visibility)
        controller.destroy()
    }

    @Test
    fun auditFixesAndHomeViewPersistence_workEndToEnd() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val prefs = PrefsManager(ctx)

        // 1. VaultManager clock-tamper-resistant lockout uses elapsedRealtime
        val kg = javax.crypto.KeyGenerator.getInstance("AES").apply { init(256) }
        val vaultMgr = VaultManager.createForTests(ctx, kg.generateKey())
        vaultMgr.setPin("2468")
        var lastResult: VaultManager.PinCheckResult? = null
        repeat(VaultManager.MAX_PIN_ATTEMPTS) {
            lastResult = vaultMgr.checkPinWithLockout("0000")
        }
        assertTrue(lastResult!!.lockedOut)
        val vp = ctx.getSharedPreferences("nexa_vault_prefs", Context.MODE_PRIVATE)
        // Simulate attacker rolling wall clock forward by 1 day
        vp.edit().putLong("pin_lock_until_ms", 1L).commit()
        assertTrue(vaultMgr.lockoutRemainingMs > 0L)
        assertTrue(vaultMgr.checkPinWithLockout("2468").lockedOut)
        // Clear lockout after test
        vaultMgr.resetPinLockout()
        assertEquals(0L, vaultMgr.lockoutRemainingMs)

        // 2. VaultManager migrates legacy plaintext fast_ctr_key -> AES-GCM wrapped key and deletes plaintext
        val legacyRaw = ByteArray(32) { (it + 7).toByte() }
        val legacyB64 = android.util.Base64.encodeToString(legacyRaw, android.util.Base64.NO_WRAP)
        vp.edit()
            .putString("fast_ctr_key", legacyB64)
            .remove("fast_ctr_key_enc")
            .remove("fast_ctr_key_iv")
            .commit()
        val migratedKey = vaultMgr.getFastMasterKeyForTests()
        assertArrayEquals(legacyRaw, migratedKey.encoded)
        assertFalse(vp.contains("fast_ctr_key"))
        assertTrue(vp.contains("fast_ctr_key_enc"))
        assertTrue(vp.contains("fast_ctr_key_iv"))
        // Subsequent unwrap returns exact same key bytes
        assertArrayEquals(legacyRaw, vaultMgr.getFastMasterKeyForTests().encoded)

        // 3. PlayerActivity.isSafeExternalFilePath blocks private app filesDir / dataDir & traversal
        val vaultSecret = File(ctx.filesDir, "vault/v_1.nexa").absolutePath
        assertFalse(PlayerActivity.isSafeExternalFilePath(ctx, vaultSecret))
        assertFalse(PlayerActivity.isSafeExternalFilePath(ctx, ctx.filesDir.absolutePath + "/secret.mp4"))
        assertFalse(PlayerActivity.isSafeExternalFilePath(ctx, ctx.filesDir.parentFile!!.absolutePath + "/shared_prefs/nexa_vault_prefs.xml"))
        assertFalse(PlayerActivity.isSafeExternalFilePath(ctx, "/storage/emulated/0/Movies/../../../../../../" + ctx.filesDir.absolutePath.trimStart('/')))
        assertTrue(PlayerActivity.isSafeExternalFilePath(ctx, "/storage/emulated/0/Movies/demo.mp4"))

        // 4. PrefsManager clearLastCrash, clearWatchHistory, and Home view mode persistence
        prefs.raw().edit().putString("last_crash", "boom-test").commit()
        assertTrue(prefs.lastCrash.contains("boom-test"))
        prefs.recordPlaybackError("ERR_TEST sample")
        val settingsAct = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        assertTrue(settingsAct.buildDiagnosticLogText().contains("v" + BuildConfig.VERSION_NAME))
        settingsAct.clearAllDiagnosticLogs()
        assertEquals("No crashes recorded", prefs.lastCrash)
        assertEquals("No playback errors recorded", prefs.playbackErrorLog)

        // Thumbnail cache clearing
        val bmp = android.graphics.Bitmap.createBitmap(16, 16, android.graphics.Bitmap.Config.ARGB_8888)
        ThumbnailCache.putToDiskSync(ctx, "audit_test_key", bmp)
        assertTrue(ThumbnailCache.getDiskCacheSizeBytes(ctx) > 0L)
        ThumbnailCache.clearDiskCache(ctx)
        assertEquals(0L, ThumbnailCache.getDiskCacheSizeBytes(ctx))

        // Settings dialogs inflate & display cleanly
        settingsAct.showPrivacyAndLicensesDialog()
        settingsAct.showDiagnosticLogDialog()
        settingsAct.confirmClearThumbnailCache()
        settingsAct.confirmClearWatchHistory()

        // Home view mode persistence: 0 = Folders, 1 = All Videos
        prefs.setHomeViewMode(1)
        assertEquals(1, prefs.homeViewMode)
        val mainCtrl = Robolectric.buildActivity(MainActivity::class.java).setup()
        val mainAct = mainCtrl.get()
        val dropTv = mainAct.findViewById<android.widget.TextView>(R.id.tvAllFoldersDrop)
        assertEquals("All Videos", dropTv.text.toString())
        mainCtrl.destroy()

        prefs.setHomeViewMode(0)
        val mainCtrl2 = Robolectric.buildActivity(MainActivity::class.java).setup()
        val dropTv2 = mainCtrl2.get().findViewById<android.widget.TextView>(R.id.tvAllFoldersDrop)
        assertEquals("Folders", dropTv2.text.toString())
        mainCtrl2.destroy()

        // 5. XML security hardening & dead layout removal checks
        val filePathsXml = listOf(
            File("src/main/res/xml/file_paths.xml"),
            File("app/src/main/res/xml/file_paths.xml")
        ).first { it.exists() }.readText()
        assertFalse(filePathsXml.contains("<files-path"))

        val backupXml = listOf(
            File("src/main/res/xml/backup_rules.xml"),
            File("app/src/main/res/xml/backup_rules.xml")
        ).first { it.exists() }.readText()
        assertTrue(backupXml.contains("nexa_vault_prefs.xml"))
        assertTrue(backupXml.contains("vault/"))

        val dataExtractXml = listOf(
            File("src/main/res/xml/data_extraction_rules.xml"),
            File("app/src/main/res/xml/data_extraction_rules.xml")
        ).first { it.exists() }.readText()
        assertTrue(dataExtractXml.contains("nexa_vault_prefs.xml"))
        assertTrue(dataExtractXml.contains("vault/"))

        val deadLayouts = listOf("dialog_tracks.xml", "sheet_playback_tools.xml", "sheet_queue.xml", "sheet_speed.xml")
        for (layout in deadLayouts) {
            assertFalse(File("src/main/res/layout/$layout").exists())
            assertFalse(File("app/src/main/res/layout/$layout").exists())
        }

        val settingsSrc = listOf(
            File("src/main/java/com/nexaplay/video/SettingsActivity.java"),
            File("app/src/main/java/com/nexaplay/video/SettingsActivity.java")
        ).first { it.exists() }.readText()
        assertFalse(settingsSrc.contains("\"Zynk Player v3.0"))
        assertTrue(settingsSrc.contains("BuildConfig.VERSION_NAME"))
        assertTrue(settingsSrc.contains("confirmBiometricBeforeDisable"))

        val proguardTxt = listOf(
            File("proguard-rules.pro"),
            File("app/proguard-rules.pro")
        ).first { it.exists() }.readText()
        assertFalse(proguardTxt.contains("-keep class com.nexaplay.video.** { *; }"))
    }

    @Test
    fun neoXMpvIntegration_prefsDefaultsEngineHolderAndPlayerContracts_verified() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val prefs = PrefsManager(ctx)
        prefs.resetAll()

        // Default preferences match Neo-x: HW MediaCodec decoder, audiotrack+opensles, 150ms buffer, gpu-dumb-mode=yes (HDR toggle off), fuzzy sub-auto
        assertEquals(MediaProbeHelper.DECODER_HW, prefs.decoderMode)
        assertEquals(0, prefs.audioOutputMode)
        assertEquals(2, prefs.audioBufferMode)
        assertFalse(prefs.isHdrToneMappingEnabled)
        assertTrue(prefs.isPitchPreserveSpeed)
        assertTrue(prefs.isSubAutoLoad)
        assertEquals(2, prefs.subOutlineThickness)
        assertTrue(prefs.isSubShadowEnabled)

        assertEquals("audiotrack,opensles", NexaPlaybackEngineHolder.mpvAudioOutputValue(prefs.audioOutputMode))
        assertEquals("null", NexaPlaybackEngineHolder.get().lastAppliedVo)
        assertNull(NexaPlaybackEngineHolder.get().refreshHwdecCurrent())

        val opts = MpvPlaybackConfig.buildOptions(ctx, prefs)
        assertEquals("gpu", opts["vo"])
        assertEquals("android", opts["gpu-context"])
        assertEquals("opengl", opts["gpu-api"])
        assertEquals("yes", opts["opengl-es"])
        assertEquals("yes", opts["gpu-sw"])
        assertEquals("no", opts["gpu-debug"])
        assertEquals("yes", opts["gpu-dumb-mode"])
        assertEquals("no", opts["opengl-pbo"])
        assertFalse(opts.containsKey("tone-mapping"))
        assertFalse(opts.containsKey("gamut-mapping-mode"))
        assertFalse(opts.containsKey("fbo-format"))
        assertEquals("no", opts["interpolation"])
        assertEquals("bilinear", opts["scale"])
        assertEquals("bilinear", opts["cscale"])
        assertEquals("bilinear", opts["dscale"])
        assertEquals("vo", opts["framedrop"])
        assertEquals("audio", opts["video-sync"])
        assertEquals("30", opts["autosync"])
        assertEquals("yes", opts["correct-pts"])
        assertEquals("mediacodec", opts["hwdec"])
        assertEquals("all", opts["hwdec-codecs"])
        assertEquals("yes", opts["hwdec-software-fallback"])
        assertEquals("0", opts["vd-lavc-threads"])
        assertEquals("yes", opts["vd-lavc-fast"])
        assertEquals("nonref", opts["vd-lavc-framedrop"])
        assertEquals("nonref", opts["vd-lavc-skiploopfilter"])
        assertEquals("no", opts["hr-seek"])
        assertEquals("yes", opts["hr-seek-framedrop"])
        assertEquals("fast", opts["profile"])
        assertEquals("audiotrack,opensles", opts["ao"])
        assertEquals("0.15", opts["audio-buffer"])
        assertFalse(opts.containsKey("audio-channels"))
        assertFalse(opts.containsKey("audio-stream-silence"))
        assertFalse(opts.containsKey("audio-wait-open"))
        assertEquals("yes", opts["audio-pitch-correction"])
        assertEquals("200", opts["volume-max"])
        assertEquals("yes", opts["cache"])
        assertFalse(opts.containsKey("cache-pause-initial"))
        assertEquals("yes", opts["demuxer-seekable-cache"])
        assertEquals("yes", opts["keep-open"])
        assertEquals("no", opts["save-position-on-quit"])
        assertEquals("fuzzy", opts["sub-auto"])
        assertEquals("utf-8", opts["sub-codepage"])
        assertEquals("no", opts["blend-subtitles"])
        assertEquals("3", opts["sub-outline-size"])
        assertEquals("1", opts["sub-shadow-offset"])
        assertEquals("yes", opts["tls-verify"])
        assertEquals("no", opts["load-scripts"])

        val playerSrc = listOf(
            File("src/main/java/com/nexaplay/video/PlayerActivity.java"),
            File("app/src/main/java/com/nexaplay/video/PlayerActivity.java")
        ).first { it.exists() }.readText()
        assertTrue(playerSrc.contains("syncActiveDecoderFromMpv()"))
        assertTrue(playerSrc.contains("getValidMpvSurface()"))
        assertTrue(playerSrc.contains("pendingResumeOnSurfaceAttach"))
        assertTrue(playerSrc.contains("lastAttachedSurface"))
        assertTrue(playerSrc.contains("MPV_EVENT_START_FILE"))
        assertTrue(playerSrc.contains("holder.mpvLock"))
        assertTrue(playerSrc.contains("setOptionString(\"force-window\", \"yes\")"))
        assertTrue(playerSrc.contains("surfaceResumeRun"))
        assertTrue(playerSrc.contains("if (effW <= 0 || effH <= 0) return;"))
        assertTrue(playerSrc.indexOf("instance.setPropertyString(\"android-surface-size\"")
                < playerSrc.indexOf("instance.setOptionString(\"force-window\", \"yes\")"))
        assertFalse(playerSrc.contains("mpvSurfaceView.getHolder().getSurface().isValid()"))
        assertTrue(playerSrc.contains("sub-outline-size"))
        assertFalse(playerSrc.contains("sub-border-size"))
        assertFalse(playerSrc.contains("enabled ? \"0\" : \"0\""))
    }

    @Test
    fun mediaStoreCopyMoveFallback_andErrorHandlingContract() {
        val fmSrc = listOf(
            File("src/main/java/com/nexaplay/video/FileManagerHelper.java"),
            File("app/src/main/java/com/nexaplay/video/FileManagerHelper.java")
        ).first { it.exists() }.readText()
        assertTrue(fmSrc.contains("resolveMediaStoreRelativePath"))
        assertTrue(fmSrc.contains("copyViaMediaStore"))
        assertTrue(fmSrc.contains("MediaStore.MediaColumns.IS_PENDING"))
        assertTrue(fmSrc.contains("MediaStore.MediaColumns.RELATIVE_PATH"))
        assertTrue(fmSrc.contains("pendingDeleteUris"))
        assertTrue(fmSrc.contains("needsAllFilesAccess"))
        assertTrue(fmSrc.contains("lastError"))
        assertTrue(fmSrc.contains("\"media\".equals(srcUri.getAuthority())"))

        val mainSrc = listOf(
            File("src/main/java/com/nexaplay/video/MainActivity.java"),
            File("app/src/main/java/com/nexaplay/video/MainActivity.java")
        ).first { it.exists() }.readText()
        assertTrue(mainSrc.contains("transferMoveDeleteLauncher"))
        assertTrue(mainSrc.contains("requestTransferMoveSourceDelete"))
        assertTrue(mainSrc.contains("showTransferAllFilesAccessDialog"))
        assertTrue(mainSrc.contains("MediaStore.createDeleteRequest(getContentResolver(), mediaUris)"))
        assertTrue(mainSrc.contains("FileManagerHelper.isMediaStoreDirectory(target, null)"))
        assertFalse(mainSrc.contains("failed under Android scoped storage"))
    }

    @Test
    fun playbackAuditFixes_contractsAndEdgeCasesHold() {
        assertTrue(PlayerActivity.isLibassStyledSubtitle("anime.ass"))
        assertTrue(PlayerActivity.isLibassStyledSubtitle("dialogue.SSA"))
        assertFalse(PlayerActivity.isLibassStyledSubtitle("movie.srt"))
        assertFalse(PlayerActivity.isLibassStyledSubtitle("web.vtt"))
        assertFalse(PlayerActivity.isLibassStyledSubtitle(null))

        val mpvCfgSrc = listOf(
            File("src/main/java/com/nexaplay/video/MpvPlaybackConfig.java"),
            File("app/src/main/java/com/nexaplay/video/MpvPlaybackConfig.java")
        ).first { it.exists() }.readText()
        assertTrue(mpvCfgSrc.contains("opts.put(\"gpu-api\", \"opengl\")"))
        assertTrue(mpvCfgSrc.contains("opts.put(\"tls-verify\", \"yes\")"))
        assertTrue(mpvCfgSrc.contains("opts.put(\"load-scripts\", \"no\")"))

        val holderSrc = listOf(
            File("src/main/java/com/nexaplay/video/NexaPlaybackEngineHolder.java"),
            File("app/src/main/java/com/nexaplay/video/NexaPlaybackEngineHolder.java")
        ).first { it.exists() }.readText()
        assertTrue(holderSrc.contains("Utils.INSTANCE.copyAssets(appCtx)"))
        assertTrue(holderSrc.contains("public final Object mpvLock = new Object()"))
        assertTrue(holderSrc.contains("instance.setPropertyString(\"audio-buffer\""))
        assertTrue(holderSrc.contains("pauseForNoisyAudio"))
        assertTrue(holderSrc.contains("if (instance == null || !instance.isInitialized()) return out;"))

        val serviceSrc = listOf(
            File("src/main/java/com/nexaplay/video/NexaPlaybackService.java"),
            File("app/src/main/java/com/nexaplay/video/NexaPlaybackService.java")
        ).first { it.exists() }.readText()
        assertTrue(serviceSrc.contains("ACTION_AUDIO_BECOMING_NOISY"))
        assertTrue(serviceSrc.contains("pauseForNoisyAudio"))

        val playerSrc = listOf(
            File("src/main/java/com/nexaplay/video/PlayerActivity.java"),
            File("app/src/main/java/com/nexaplay/video/PlayerActivity.java")
        ).first { it.exists() }.readText()
        assertTrue(playerSrc.contains("removeActiveExternalMpvSubTrack()"))
        assertTrue(playerSrc.contains("\"sub-remove\""))
        assertTrue(playerSrc.contains("audioMutedForStartupRamp = false;"))
        assertTrue(playerSrc.contains("HW+ (Copy) active for Mirror Flip"))
        assertTrue(playerSrc.contains("IS_PENDING"))
        assertTrue(playerSrc.contains("bmp.recycle()"))
        assertTrue(playerSrc.contains("prefs.isHdrToneMappingEnabled()"))
    }

    @Test
    fun neoXEngineEnhancements_prewarmSurfaceQueuingMpvLockAndScrubTuning_verified() {
        val appSrc = listOf(
            File("src/main/java/com/nexaplay/video/NexaApp.java"),
            File("app/src/main/java/com/nexaplay/video/NexaApp.java")
        ).first { it.exists() }.readText()
        assertTrue(appSrc.contains("NexaPlaybackEngineHolder.prewarmAssetsAsync(this)"))

        assertEquals(85L, SeekCoordinator.SEEK_COOLDOWN_MS)
        assertEquals(220L, SeekCoordinator.STALE_GUARD_MS)

        val playerSrc = listOf(
            File("src/main/java/com/nexaplay/video/PlayerActivity.java"),
            File("app/src/main/java/com/nexaplay/video/PlayerActivity.java")
        ).first { it.exists() }.readText()
        assertTrue(playerSrc.contains("private static final long DRAG_SEEK_THROTTLE_MS = 85L;"))
        assertTrue(playerSrc.contains("boolean useExact = !fastSeek;"))
        assertFalse(playerSrc.contains("}, 600L);"))
        assertTrue(playerSrc.contains("applyInitialLaunchOrientation(getIntent())"))
        val seekIdx = playerSrc.indexOf("private void dispatchMpvSeek(")
        assertTrue(seekIdx >= 0)
        val seekSnippet = playerSrc.substring(seekIdx, minOf(playerSrc.length, seekIdx + 600))
        assertTrue(seekSnippet.contains("synchronized (NexaPlaybackEngineHolder.get().mpvLock)"))
        assertTrue(seekSnippet.contains("mpv.isInitialized()"))
    }

    private fun collectTexts(root: android.view.View?): List<String> {
        val out = mutableListOf<String>()
        if (root == null) return out
        if (root is android.widget.TextView && root.text != null) {
            out.add(root.text.toString())
        } else if (root is android.view.ViewGroup) {
            for (i in 0 until root.childCount) {
                out.addAll(collectTexts(root.getChildAt(i)))
            }
        }
        return out
    }

    private fun containsSlice(haystack: ByteArray, needle: ByteArray): Boolean {
        if (needle.isEmpty() || haystack.size < needle.size) return false
        outer@ for (i in 0..(haystack.size - needle.size)) {
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) continue@outer
            }
            return true
        }
        return false
    }

    @Test
    fun resumePillAndPrefsHydration_resolvesLastVideoAndNotifiesListeners() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val db = ZynkDatabase.createInMemory(ctx)
        val rawPrefs = ctx.getSharedPreferences("zynk_resume_hydration_prefs", Context.MODE_PRIVATE)
        rawPrefs.edit().clear().commit()

        val repo = ZynkMediaRepository.createForTests(ctx, db, rawPrefs)
        var listenerCalls = 0
        val listener = Runnable { listenerCalls++ }
        repo.addHydrationListener(listener)
        repo.ensureHydratedBlocking()
        assertTrue(repo.isHydrated())
        assertTrue(listenerCalls >= 1)
        repo.removeHydrationListener(listener)

        val pm = PrefsManager(ctx)
        pm.ensureRepoHydrated()
        val videoPath = "/storage/emulated/0/Movies/resume_clip.mkv"
        val item = VideoItem().apply {
            path = videoPath
            title = "resume_clip.mkv"
            duration = 600_000L
        }
        pm.addHistory(videoPath, item.title)
        pm.savePosition(videoPath, 180_000L)

        // Both direct video click (getPosition + computeResumeBackstepMs) and Resume pill (resolveResumeTarget) work
        assertEquals(180_000L, pm.getPosition(videoPath))
        assertTrue(PrefsManager.computeResumeBackstepMs(pm.getPosition(videoPath), item.duration) > 170_000L)
        val resolved = pm.resolveResumeTarget(null, arrayListOf(item))
        assertNotNull(resolved)
        assertEquals(videoPath, resolved!!.path)
    }

    @Test
    fun detailedVideoBadges_gridDurationAndTouchTargets_bindCorrectly() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val rawPrefs = ctx.getSharedPreferences("nexa_cfg", Context.MODE_PRIVATE)
        rawPrefs.edit().clear()
            .putBoolean("show_video_badges", true)
            .putBoolean("show_ext", true)
            .commit()
        val pm = PrefsManager(ctx)

        val item4k = VideoItem().apply {
            path = "/storage/emulated/0/Movies/uhd_demo.mkv"
            title = "uhd_demo.mkv"
            duration = 125_000L
            size = 50_000_000L
            width = 3840
            height = 2160
            hasSrt = true
            dateAdded = System.currentTimeMillis() / 1000L
        }
        pm.setCompleted(item4k.path, true)

        val themedCtx = android.view.ContextThemeWrapper(ctx, R.style.AppTheme)
        val adapter = VideoAdapter(
            arrayListOf(item4k),
            HashSet(),
            pm,
            false,
            true,
            object : VideoAdapter.OnVideoAction {
                override fun onPlay(pos: Int) {}
                override fun onMore(item: VideoItem, anchor: android.view.View) {}
                override fun onToggleSelect(item: VideoItem) {}
            }
        )
        val parent = android.widget.FrameLayout(themedCtx)
        val vh = adapter.onCreateViewHolder(parent, 0)
        adapter.onBindViewHolder(vh, 0)

        assertEquals(android.view.View.VISIBLE, vh.tvBadgeSrt.visibility)
        assertEquals(android.view.View.VISIBLE, vh.tvBadge4k.visibility)
        assertEquals(android.view.View.VISIBLE, vh.ivCompletedBadge.visibility)
        assertEquals(android.view.View.VISIBLE, vh.tvThumbDuration.visibility)
        assertEquals("02:05", vh.tvThumbDuration.text.toString())

        // Touch target >= 48dp for more options button in both list and grid layouts
        val min48 = UiHelper.dp(ctx, 48f)
        val listRow = android.view.LayoutInflater.from(themedCtx).inflate(R.layout.item_video, null)
        val listMore = listRow.findViewById<android.view.View>(R.id.btnMoreVideo)
        assertTrue(listMore.layoutParams.width >= min48)
        assertTrue(listMore.layoutParams.height >= min48)

        val gridRow = android.view.LayoutInflater.from(themedCtx).inflate(R.layout.item_video_grid, null)
        val gridMore = gridRow.findViewById<android.view.View>(R.id.btnMoreVideo)
        assertTrue(gridMore.layoutParams.width >= min48)
        assertTrue(gridMore.layoutParams.height >= min48)

        // When showVideoBadges is false, SRT/4K/Completed badges hide
        rawPrefs.edit().putBoolean("show_video_badges", false).commit()
        adapter.submitList(listOf(item4k))
        adapter.onBindViewHolder(vh, 0)
        assertEquals(android.view.View.GONE, vh.tvBadgeSrt.visibility)
        assertEquals(android.view.View.GONE, vh.tvBadge4k.visibility)
        assertEquals(android.view.View.GONE, vh.ivCompletedBadge.visibility)
    }

    @Test
    fun migrateVideoPrefsPath_preservesLegacyPrefsAndTrackSpecsBeforeRepoDeletion() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val rawPrefs = ctx.getSharedPreferences("nexa_cfg", Context.MODE_PRIVATE)
        rawPrefs.edit().clear().commit()
        val pm = PrefsManager(ctx)

        val oldPath = "/storage/emulated/0/Movies/old.clip.mkv"
        val newPath = "/storage/emulated/0/Movies/renamed.clip.mkv"
        // Simulate legacy SharedPreferences entries that weren't in Room stateMap yet
        rawPrefs.edit()
            .putLong("pos_" + oldPath.hashCode(), 42_000L)
            .putLong("lp_" + oldPath.hashCode(), 1_700_000_000L)
            .putString("aud_trk_" + oldPath.hashCode(), "id:2")
            .putString("sub_trk_" + oldPath.hashCode(), "EXT_FILE:/storage/emulated/0/Movies/old.clip.srt")
            .commit()

        FileManagerHelper.migrateVideoPrefsPath(pm, oldPath, newPath)
        assertEquals(42_000L, pm.getPosition(newPath))
        assertEquals(1_700_000_000L, pm.getLastPlayedEpoch(newPath))
        assertEquals("id:2", pm.getSavedAudioTrackSpec(newPath))
        assertEquals("EXT_FILE:/storage/emulated/0/Movies/old.clip.srt", pm.getSavedSubTrackSpec(newPath))
        assertEquals(0L, pm.getPosition(oldPath))
    }

    @Test
    fun hudLayoutPrefsAndPlayerXmlGroups_persistIndependentlyAndMeetTouchTargets() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val rawPrefs = ctx.getSharedPreferences("nexa_cfg", Context.MODE_PRIVATE)
        rawPrefs.edit().clear().commit()
        val pm = PrefsManager(ctx)

        // Independent transforms across all 10 control groups (including time_current vs time_total)
        pm.setControlTransform("top_title", 1.20f, 12, -8)
        pm.setControlTransform("top_left", 0.90f, -15, 6)
        pm.setControlTransform("top_right", 1.10f, 20, -4)
        pm.setControlTransform("float_6", 0.85f, -10, 14)
        pm.setControlTransform("seek_bar", 1.15f, 0, -12)
        pm.setControlTransform("time_current", 1.25f, 18, 9)
        pm.setControlTransform("time_total", 0.80f, -22, -16)
        pm.setControlTransform("lock_btn", 1.35f, 10, -20)
        pm.setControlTransform("aspect_btn", 0.95f, -8, 12)
        pm.setControlTransform("resume_pill", 1.12f, 24, -18)

        assertEquals(1.25f, pm.getControlScale("time_current"), 0.001f)
        assertEquals(18, pm.getControlOffsetX("time_current"))
        assertEquals(9, pm.getControlOffsetY("time_current"))

        assertEquals(0.80f, pm.getControlScale("time_total"), 0.001f)
        assertEquals(-22, pm.getControlOffsetX("time_total"))
        assertEquals(-16, pm.getControlOffsetY("time_total"))

        pm.resetControlTransform("time_current")
        assertEquals(1.0f, pm.getControlScale("time_current"), 0.001f)
        assertEquals(0, pm.getControlOffsetX("time_current"))
        assertEquals(0, pm.getControlOffsetY("time_current"))
        assertEquals(0.80f, pm.getControlScale("time_total"), 0.001f)

        pm.resetAllControlTransforms()
        for (id in PrefsManager.HUD_CONTROL_IDS) {
            assertEquals(1.0f, pm.getControlScale(id), 0.001f)
            assertEquals(0, pm.getControlOffsetX(id))
            assertEquals(0, pm.getControlOffsetY(id))
        }

        // Inflate activity_player.xml and verify all grouped containers, compact decoder wrap, & open lock icon
        val themedCtx = android.view.ContextThemeWrapper(ctx, R.style.PlayerTheme)
        val root = android.view.LayoutInflater.from(themedCtx).inflate(R.layout.activity_player, null)
        val decWrap = root.findViewById<android.view.View>(R.id.btnDecoderBadgeWrap)
        val decBadge = root.findViewById<android.widget.TextView>(R.id.tvDecoderBadge)
        val leftGroup = root.findViewById<android.view.ViewGroup>(R.id.topLeftActionsGroup)
        val rightGroup = root.findViewById<android.view.ViewGroup>(R.id.topRightActionsGroup)
        val floatGroup = root.findViewById<android.view.ViewGroup>(R.id.floatingActionsRow)
        val lockBtn = root.findViewById<android.widget.ImageView>(R.id.btnLockScreen)
        val aspectBtn = root.findViewById<android.widget.ImageView>(R.id.btnFullscreen)
        val startOverBtn = root.findViewById<android.view.View>(R.id.btnStartOver)
        val min48 = UiHelper.dp(ctx, 48f)

        assertNotNull(decWrap)
        assertTrue(decWrap.minimumWidth >= min48)
        assertTrue(decWrap.layoutParams.height >= min48)
        assertTrue(decBadge.layoutParams.height == android.view.ViewGroup.LayoutParams.WRAP_CONTENT)
        assertEquals(2, leftGroup.childCount)
        assertEquals(3, rightGroup.childCount)
        assertEquals(6, floatGroup.childCount)
        assertNotNull(lockBtn.drawable)
        assertNotNull(aspectBtn)
        assertNotNull(startOverBtn)
    }
}



