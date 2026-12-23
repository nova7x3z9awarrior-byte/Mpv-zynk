package com.nexaplay.video

import `is`.xyz.mpv.MPVNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PlaybackLogicUnitTest {

    @Test
    fun seekCoordinator_dispatchesImmediateSeekAndSuppressesReleaseDuplicate() {
        val coord = SeekCoordinator()
        val first = coord.requestSeek(300_000L, 600_000L, 1_000L, false)
        assertTrue(first.dispatchNow)
        assertEquals(300_000L, first.targetMs)
        assertEquals(0L, first.scheduleFlushDelayMs)

        // Single tap on SeekBar emits onStopTrackingTouch milliseconds later with same progress
        val release = coord.requestSeek(300_000L, 600_000L, 1_015L, true)
        assertFalse(release.dispatchNow)
        assertEquals(0L, release.scheduleFlushDelayMs)
    }

    @Test
    fun seekCoordinator_coalescesRapidRepeatedSeeksWithoutFlooding() {
        val coord = SeekCoordinator()
        val s1 = coord.requestSeek(300_000L, 600_000L, 1_000L, false)
        assertTrue(s1.dispatchNow)
        assertEquals(300_000L, s1.targetMs)

        val s2 = coord.requestSeek(210_000L, 600_000L, 1_030L, false)
        assertFalse(s2.dispatchNow)
        assertTrue(s2.scheduleFlushDelayMs > 0L)

        val s3 = coord.requestSeek(120_000L, 600_000L, 1_060L, true)
        assertFalse(s3.dispatchNow)
        assertEquals(0L, s3.scheduleFlushDelayMs)

        val flushed = coord.popPendingFlush(1_120L)
        assertTrue(flushed.dispatchNow)
        assertEquals(120_000L, flushed.targetMs)
    }

    @Test
    fun seekCoordinator_filtersStaleTimeChangedUntilDecoderConverges() {
        val coord = SeekCoordinator()
        coord.requestSeek(300_000L, 600_000L, 2_000L, false)

        assertTrue(coord.shouldIgnoreTimeChanged(120_000L, 2_120L))
        assertEquals(300_000L, coord.getAnchorTime(120_000L, 2_120L))

        assertFalse(coord.shouldIgnoreTimeChanged(300_400L, 2_180L))
        assertFalse(coord.shouldIgnoreTimeChanged(300_650L, 2_430L))
    }

    @Test
    fun resumeResolver_usesPerFolderHistoryInsideFolderAndGlobalAtHome() {
        val a1 = VideoItem().apply { path = "/storage/A/a1.mp4"; title = "a1"; folderName = "FolderA" }
        val a2 = VideoItem().apply { path = "/storage/A/a2.mp4"; title = "a2"; folderName = "FolderA" }
        val b1 = VideoItem().apply { path = "/storage/B/b1.mp4"; title = "b1"; folderName = "FolderB" }
        val c1 = VideoItem().apply { path = "/storage/C/c1.mp4"; title = "c1"; folderName = "FolderC" }

        val folderA = FolderItem("FolderA").apply { videos.addAll(listOf(a1, a2)) }
        val folderB = FolderItem("FolderB").apply { videos.addAll(listOf(b1)) }
        val folderC = FolderItem("FolderC").apply { videos.addAll(listOf(c1)) }
        val allVideos = listOf(a1, a2, b1, c1)
        val globalHistory = arrayOf(b1.path, a2.path)

        assertEquals(a2.path, PrefsManager.resolveResumeTarget(folderA, a2.path, globalHistory, allVideos)?.path)
        assertEquals(a2.path, PrefsManager.resolveResumeTarget(folderA, null, globalHistory, allVideos)?.path)
        assertEquals(b1.path, PrefsManager.resolveResumeTarget(folderB, b1.path, globalHistory, allVideos)?.path)
        assertNull(PrefsManager.resolveResumeTarget(folderC, null, globalHistory, allVideos))
        assertEquals(b1.path, PrefsManager.resolveResumeTarget(null, null, globalHistory, allVideos)?.path)
    }

    @Test
    fun decoderPolicy_picksHardwareFor1080pHevc10BitAndX264AndSwOnlyForTinySdClipsOrFilters() {
        val hevc1080 = MediaProbeHelper.ProbeInfo().apply {
            hasVideo = true
            width = 1920
            height = 1080
            videoMime = "video/hevc"
            videoProfile = android.media.MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10
        }
        assertEquals(
            MediaProbeHelper.DECODER_HW,
            MediaProbeHelper.resolveAutoDecoderDecision(MediaProbeHelper.DECODER_AUTO, hevc1080, 120_000L, false)
        )
        // Even a short 5s 1080p x265 HEVC clip stays on HW
        assertEquals(
            MediaProbeHelper.DECODER_HW,
            MediaProbeHelper.resolveAutoDecoderDecision(MediaProbeHelper.DECODER_AUTO, hevc1080, 5_000L, false)
        )

        val x264_1080 = MediaProbeHelper.ProbeInfo().apply {
            hasVideo = true
            width = 1920
            height = 1080
            videoMime = "video/avc"
        }
        assertEquals(
            MediaProbeHelper.DECODER_HW,
            MediaProbeHelper.resolveAutoDecoderDecision(MediaProbeHelper.DECODER_AUTO, x264_1080, 5_000L, false)
        )

        // Short SD non-HEVC clip uses SW to guarantee instant video frame display
        val sdClip = MediaProbeHelper.ProbeInfo().apply {
            hasVideo = true
            width = 854
            height = 480
            videoMime = "video/avc"
        }
        assertEquals(
            MediaProbeHelper.DECODER_SW,
            MediaProbeHelper.resolveAutoDecoderDecision(MediaProbeHelper.DECODER_AUTO, sdClip, 6_000L, false)
        )

        // Active color/deinterlace filters force SW so software pipeline applies cleanly
        assertEquals(
            MediaProbeHelper.DECODER_SW,
            MediaProbeHelper.resolveAutoDecoderDecision(MediaProbeHelper.DECODER_AUTO, x264_1080, 120_000L, true)
        )

        val audioOnly = MediaProbeHelper.ProbeInfo().apply {
            hasVideo = false
            hasAudio = true
        }
        assertEquals(
            MediaProbeHelper.DECODER_SW,
            MediaProbeHelper.resolveAutoDecoderDecision(MediaProbeHelper.DECODER_AUTO, audioOnly, 180_000L, false)
        )
    }

    @Test
    fun libraryScanner_sortsFiltersAndDeduplicatesCorrectly() {
        val v1 = VideoItem().apply { title = "Alpha.mp4"; path = "/v/alpha.mp4"; duration = 45_000L; size = 40_000_000L; dateAdded = 100L; dateModified = 200L; width = 1280; height = 720 }
        val v2 = VideoItem().apply { title = "Zeta_4K.mkv"; path = "/v/zeta.mkv"; duration = 1_800_000L; size = 900_000_000L; dateAdded = 300L; dateModified = 150L; width = 3840; height = 2160 }
        val v3 = VideoItem().apply { title = "MidClip.webm"; path = "/v/mid.webm"; duration = 220_000L; size = 120_000_000L; dateAdded = 250L; dateModified = 250L; width = 1920; height = 1080 }

        val list = arrayListOf(v2, v3, v1)
        MediaLibraryScanner.sortVideos(list, MediaLibraryScanner.SORT_NAME, true, null)
        assertEquals(listOf("Alpha.mp4", "MidClip.webm", "Zeta_4K.mkv"), list.map { it.title })

        MediaLibraryScanner.sortVideos(list, MediaLibraryScanner.SORT_DURATION, false, null)
        assertEquals(listOf("Zeta_4K.mkv", "MidClip.webm", "Alpha.mp4"), list.map { it.title })

        MediaLibraryScanner.sortVideos(list, MediaLibraryScanner.SORT_DATE_MOD, false, null)
        assertEquals(listOf("Zeta_4K.mkv", "MidClip.webm", "Alpha.mp4"), list.map { it.title })

        val spec4k = MediaLibraryScanner.FilterSpec().apply {
            resolutionBucket = MediaLibraryScanner.FILTER_RES_4K
            minSizeBytes = 200L * 1024 * 1024
        }
        val fourKFiltered = MediaLibraryScanner.filterVideos(list, "zeta", spec4k)
        assertEquals(listOf("Zeta_4K.mkv"), fourKFiltered.map { it.title })

        assertEquals("u:content://tree/doc/clip.mp4", MediaLibraryScanner.dedupKey("content://tree/doc/clip.mp4", "Clip.mp4", 1024L))
        assertEquals("ns:clip.mp4:1024", MediaLibraryScanner.dedupKey("", "Clip.mp4", 1024L))
    }

    @Test
    fun prefsHelpers_computeResumeBackstepAndSortScopeKeyAnd4KCheck() {
        assertEquals(0L, PrefsManager.computeResumeBackstepMs(2_500L, 120_000L))
        assertEquals(4_200L, PrefsManager.computeResumeBackstepMs(4_200L, 120_000L))
        assertEquals(25_000L, PrefsManager.computeResumeBackstepMs(30_000L, 120_000L))
        assertEquals(0L, PrefsManager.computeResumeBackstepMs(119_000L, 120_000L))

        assertEquals("__HOME__", PrefsManager.sortScopeKey(null, 0))
        assertEquals("F:Movies", PrefsManager.sortScopeKey(FolderItem("Movies"), 0))
        assertEquals("C:3", PrefsManager.sortScopeKey(null, 3))

        val landscape4k = VideoItem().apply { width = 3840; height = 2160 }
        val portrait4k = VideoItem().apply { width = 2160; height = 3840 }
        val hd1080 = VideoItem().apply { width = 1920; height = 1080 }
        assertTrue(landscape4k.is4K())
        assertTrue(portrait4k.is4K())
        assertFalse(hd1080.is4K())
    }

    @Test
    fun playlistHolder_movesAndRemovesItemsWhilePreservingCurrentIndex() {
        val i0 = VideoItem().apply { path = "p0"; title = "0" }
        val i1 = VideoItem().apply { path = "p1"; title = "1" }
        val i2 = VideoItem().apply { path = "p2"; title = "2" }
        PlaylistHolder.currentList = arrayListOf(i0, i1, i2)
        PlaylistHolder.currentIndex = 1 // i1

        assertTrue(PlaylistHolder.moveItem(2, 0)) // [i2, i0, i1]
        assertEquals(2, PlaylistHolder.currentIndex)
        assertEquals("p1", PlaylistHolder.currentList[PlaylistHolder.currentIndex].path)

        assertTrue(PlaylistHolder.removeItem(0)) // removes i2 -> [i0, i1]
        assertEquals(1, PlaylistHolder.currentIndex)
        assertEquals("p1", PlaylistHolder.currentList[PlaylistHolder.currentIndex].path)
    }

    @Test
    fun bookmarksJson_roundTripsCleanly() {
        val orig = listOf(
            BookmarkItem(12_500L, "Intro", 1000L),
            BookmarkItem(94_000L, "Action Scene", 2000L)
        )
        val json = PrefsManager.serializeBookmarksJson(orig)
        val parsed = PrefsManager.parseBookmarksJson(json)
        assertEquals(2, parsed.size)
        assertEquals(12_500L, parsed[0].positionMs)
        assertEquals("Intro", parsed[0].label)
        assertEquals(94_000L, parsed[1].positionMs)
        assertEquals("Action Scene", parsed[1].label)
    }

    @Test
    fun mainLayout_hasNoGrantPermissionButtonAndRetainsEmptyText() {
        val layoutFile = listOf(
            File("src/main/res/layout/activity_main.xml"),
            File("app/src/main/res/layout/activity_main.xml")
        ).first { it.exists() }
        val xml = layoutFile.readText()
        assertFalse(xml.contains("btnEmptyAction"))
        assertFalse(xml.contains("Grant Storage Permission"))
        assertTrue(xml.contains("tvEmpty"))
    }

    @Test
    fun stringsXml_hasZynkPlayerAppName() {
        val stringsFile = listOf(
            File("src/main/res/values/strings.xml"),
            File("app/src/main/res/values/strings.xml")
        ).first { it.exists() }
        val xml = stringsFile.readText()
        assertTrue(xml.contains("<string name=\"app_name\">Zynk Player</string>"))
    }

    @Test
    fun manifest_retainsMainActivityConfigChangesAndStaysStrictlyOffline() {
        val manifestFile = listOf(
            File("src/main/AndroidManifest.xml"),
            File("app/src/main/AndroidManifest.xml")
        ).first { it.exists() }
        val xml = manifestFile.readText()
        assertTrue(xml.contains(".MainActivity"))
        assertTrue(xml.contains("android:configChanges=\"orientation|screenSize|screenLayout|smallestScreenSize|keyboardHidden\""))
        assertTrue(xml.contains("READ_MEDIA_VIDEO"))
        assertFalse(xml.contains("READ_MEDIA_AUDIO"))
        assertFalse(xml.contains("android.permission.INTERNET"))
    }

    @Test
    fun playerLayoutAndDimens_keepZeroBottomInsetAndBalancedPanelProportions() {
        val landDimens = listOf(
            File("src/main/res/values-land/dimens.xml"),
            File("app/src/main/res/values-land/dimens.xml")
        ).first { it.exists() }.readText()
        assertTrue(landDimens.contains("<dimen name=\"player_bottom_controls_padding_bottom\">0dp</dimen>"))
        assertFalse(landDimens.contains("80dp"))

        val portDimens = listOf(
            File("src/main/res/values/dimens.xml"),
            File("app/src/main/res/values/dimens.xml")
        ).first { it.exists() }.readText()
        assertTrue(portDimens.contains("<dimen name=\"player_bottom_controls_padding_bottom\">0dp</dimen>"))
    }

    @Test
    fun subtitleCueParser_parsesSrtVttAssAndFindsActiveCues() {
        val srt = """
            1
            00:00:01,500 --> 00:00:04,000
            <i>Hello</i> world!

            2
            00:00:05,000 --> 00:00:08,250
            Line one
            Line two
        """.trimIndent()
        val srtCues = SubtitleCueParser.parseString(srt, false)
        assertEquals(2, srtCues.size)
        assertEquals("Hello world!", SubtitleCueParser.findActiveText(srtCues, 2_000L))
        assertNull(SubtitleCueParser.findActiveText(srtCues, 4_500L))
        assertEquals("Line one\nLine two", SubtitleCueParser.findActiveText(srtCues, 6_000L))

        val vtt = """
            WEBVTT

            00:10.500 --> 00:13.000
            <b>Quick</b> caption
        """.trimIndent()
        val vttCues = SubtitleCueParser.parseString(vtt, false)
        assertEquals(1, vttCues.size)
        assertEquals("Quick caption", SubtitleCueParser.findActiveText(vttCues, 11_000L))

        val ass = """
            [Script Info]
            Title: Test

            [Events]
            Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
            Dialogue: 0,0:00:02.00,0:00:05.50,Default,,0,0,0,,{\i1}First{\i0}\NSecond line
        """.trimIndent()
        val assCues = SubtitleCueParser.parseString(ass)
        assertEquals(1, assCues.size)
        assertEquals("First\nSecond line", SubtitleCueParser.findActiveText(assCues, 3_500L))
        assertNull(SubtitleCueParser.findActiveText(assCues, 6_000L))
    }

    @Test
    fun playerRebuild_verifiesResumeConstantsLayoutIdsWhiteSeekbarAndBgService() {
        assertEquals(0, PrefsManager.RESUME_ASK)
        assertEquals(1, PrefsManager.RESUME_ALWAYS)
        assertEquals(2, PrefsManager.RESUME_START_OVER)

        val playerXml = listOf(
            File("src/main/res/layout/activity_player.xml"),
            File("app/src/main/res/layout/activity_player.xml")
        ).first { it.exists() }.readText()
        assertTrue(playerXml.contains("topTitleRow"))
        assertTrue(playerXml.contains("tvDecoderBadge"))
        assertTrue(playerXml.contains("tvPlayerTitle"))
        assertTrue(playerXml.contains("floatingActionsRow"))
        assertTrue(playerXml.contains("bottomTransportRow"))
        assertTrue(playerXml.contains("btnPlayPause"))
        assertTrue(playerXml.contains("btnStartOver"))
        assertTrue(playerXml.contains("btnResumeSettings"))
        assertTrue(playerXml.contains("btnDismissStartOver"))

        val seekXml = listOf(
            File("src/main/res/drawable/seek_progress.xml"),
            File("app/src/main/res/drawable/seek_progress.xml")
        ).first { it.exists() }.readText()
        assertTrue(seekXml.contains("#FFFFFFFF"))
        assertFalse(seekXml.contains("#398BFF"))

        val manifestXml = listOf(
            File("src/main/AndroidManifest.xml"),
            File("app/src/main/AndroidManifest.xml")
        ).first { it.exists() }.readText()
        assertTrue(manifestXml.contains("NexaPlaybackService"))
        assertTrue(manifestXml.contains("mediaPlayback"))
        assertTrue(manifestXml.contains("FOREGROUND_SERVICE_MEDIA_PLAYBACK"))
    }

    @Test
    fun libraryScanner_hasLocalSubtitleUsesDirectoryCacheAccurately() {
        val tempDir = kotlin.io.path.createTempDirectory("nexa_scan_test").toFile()
        try {
            val movie = File(tempDir, "Sample_Movie.mkv").apply { writeText("") }
            val other = File(tempDir, "Other_Clip.mp4").apply { writeText("") }
            File(tempDir, "sample_movie.SRT").writeText("")

            val dirCache = HashMap<String, HashSet<String>>()
            assertTrue(MediaLibraryScanner.hasLocalSubtitle(movie.absolutePath, dirCache))
            assertFalse(MediaLibraryScanner.hasLocalSubtitle(other.absolutePath, dirCache))
            assertTrue(dirCache.containsKey(tempDir.absolutePath))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun playerLayout_placesStartOverAboveControlsAndAppliesHudOffsets() {
        val playerXml = listOf(
            File("src/main/res/layout/activity_player.xml"),
            File("app/src/main/res/layout/activity_player.xml")
        ).first { it.exists() }.readText()

        val controlsIdx = playerXml.indexOf("android:id=\"@+id/controlsOverlay\"")
        val startOverIdx = playerXml.indexOf("android:id=\"@+id/btnStartOver\"")
        assertTrue(controlsIdx >= 0)
        assertTrue(startOverIdx > controlsIdx)
        assertTrue(playerXml.contains("android:id=\"@+id/btnPlayPause\""))
        assertTrue(playerXml.contains("android:id=\"@+id/tvSpeedLabel\""))
        assertTrue(playerXml.contains("android:id=\"@+id/seekBarRow\""))
        assertTrue(playerXml.contains("android:id=\"@+id/bottomTransportRow\""))
        assertTrue(playerXml.contains("android:fontFamily=\"@font/inter\""))
    }

    @Test
    fun prefsAndDialogs_verifyUpdatedDefaultsAndPerVideoTrackMemory() {
        val prefsJava = listOf(
            File("src/main/java/com/nexaplay/video/PrefsManager.java"),
            File("app/src/main/java/com/nexaplay/video/PrefsManager.java")
        ).first { it.exists() }.readText()

        assertTrue(prefsJava.contains("p.getInt(\"sub_size\", 20)"))
        assertTrue(prefsJava.contains("p.getInt(\"sub_bg_opacity\", 0)"))
        assertTrue(prefsJava.contains("p.getInt(\"sub_outline\", 2)"))
        assertTrue(prefsJava.contains("p.getString(\"pref_audio_lang\", \"en\")"))
        assertTrue(prefsJava.contains("p.getString(\"pref_sub_lang\", \"en\")"))
        assertTrue(prefsJava.contains("getSavedAudioTrackSpec(String path)"))
        assertTrue(prefsJava.contains("saveAudioTrackSpec(String path, String spec)"))
        assertTrue(prefsJava.contains("getSavedSubTrackSpec(String path)"))
        assertTrue(prefsJava.contains("saveSubTrackSpec(String path, String spec)"))
        assertTrue(prefsJava.contains("isInitialScanDone()"))
        assertTrue(prefsJava.contains("setInitialScanDone(boolean done)"))

        val settingsJava = listOf(
            File("src/main/java/com/nexaplay/video/SettingsActivity.java"),
            File("app/src/main/java/com/nexaplay/video/SettingsActivity.java")
        ).first { it.exists() }.readText()
        assertTrue(settingsJava.contains("20sp (Default)"))
        assertFalse(settingsJava.contains("Player UI scale"))
        assertFalse(settingsJava.contains("showPlayerUiScaleSheet"))

        val overlayJava = listOf(
            File("src/main/java/com/nexaplay/video/PlayerOverlayHelper.java"),
            File("app/src/main/java/com/nexaplay/video/PlayerOverlayHelper.java")
        ).first { it.exists() }.readText()
        assertFalse(overlayJava.contains("Player UI\\nScale"))

        val itemVideoXml = listOf(
            File("src/main/res/layout/item_video.xml"),
            File("app/src/main/res/layout/item_video.xml")
        ).first { it.exists() }.readText()
        assertTrue(itemVideoXml.contains("videoRowRoot"))
        assertTrue(itemVideoXml.contains("android:paddingHorizontal=\"20dp\""))
        assertTrue(itemVideoXml.contains("@font/inter"))

        val playerJava = listOf(
            File("src/main/java/com/nexaplay/video/PlayerActivity.java"),
            File("app/src/main/java/com/nexaplay/video/PlayerActivity.java")
        ).first { it.exists() }.readText()
        assertTrue(playerJava.contains("dismissAllActiveDialogs();"))
        assertTrue(playerJava.contains("hudControlsShowing"))
        assertTrue(playerJava.contains("mpvSurfaceView"))
        assertTrue(playerJava.contains("loadMediaInMpv"))
        assertTrue(playerJava.contains("applyPreloadedSubtitlesIfNeeded"))
        assertFalse(playerJava.contains("postDelayed(pipDismissCleanupRun"))
    }

    @Test
    fun playerControlsCustomizationRemovalAndFixes_verifyCodeAndLayout() {
        val prefsJava = listOf(
            File("src/main/java/com/nexaplay/video/PrefsManager.java"),
            File("app/src/main/java/com/nexaplay/video/PrefsManager.java")
        ).first { it.exists() }.readText()
        assertFalse(prefsJava.contains("getHudTopToolsOffsetX"))
        assertFalse(prefsJava.contains("resetHudControlPositions"))

        val mainXml = listOf(
            File("src/main/res/layout/activity_main.xml"),
            File("app/src/main/res/layout/activity_main.xml")
        ).first { it.exists() }.readText()
        assertTrue(mainXml.contains("android:id=\"@+id/fabResumePill\""))
        assertTrue(mainXml.contains("android:id=\"@+id/ivResumePlay\""))
        assertTrue(mainXml.contains("android:layout_width=\"24dp\""))
        assertTrue(mainXml.contains("android:layout_height=\"24dp\""))

        val playerXml = listOf(
            File("src/main/res/layout/activity_player.xml"),
            File("app/src/main/res/layout/activity_player.xml")
        ).first { it.exists() }.readText()
        assertTrue(playerXml.contains("android:id=\"@+id/topActionsRow\""))
        assertTrue(playerXml.contains("android:id=\"@+id/tvDecoderBadge\""))
        assertTrue(playerXml.contains("android:id=\"@+id/btnFullscreen\""))

        val settingsJava = listOf(
            File("src/main/java/com/nexaplay/video/SettingsActivity.java"),
            File("app/src/main/java/com/nexaplay/video/SettingsActivity.java")
        ).first { it.exists() }.readText()
        assertFalse(settingsJava.contains("Player Controls Position"))
        assertFalse(settingsJava.contains("showHudPositionsSheet"))

        val overlayJava = listOf(
            File("src/main/java/com/nexaplay/video/PlayerOverlayHelper.java"),
            File("app/src/main/java/com/nexaplay/video/PlayerOverlayHelper.java")
        ).first { it.exists() }.readText()
        assertFalse(overlayJava.contains("Control\\nPositions"))
        assertFalse(overlayJava.contains("showCustomizeControlsLayoutSheet"))

        val dialogsJava = listOf(
            File("src/main/java/com/nexaplay/video/PlayerDialogsHelper.java"),
            File("app/src/main/java/com/nexaplay/video/PlayerDialogsHelper.java")
        ).first { it.exists() }.readText()
        assertFalse(dialogsJava.contains("showHudPositionsSheet"))
        assertFalse(dialogsJava.contains("showCustomizeControlsLayoutSheet"))

        val playerJava = listOf(
            File("src/main/java/com/nexaplay/video/PlayerActivity.java"),
            File("app/src/main/java/com/nexaplay/video/PlayerActivity.java")
        ).first { it.exists() }.readText()
        assertTrue(playerJava.contains("applyTransparentPlayerSystemBars()"))
        assertTrue(playerJava.contains("setNavigationBarContrastEnforced(false)"))
        assertTrue(playerJava.contains("attachMpvSurface("))
        assertTrue(playerJava.contains("PixelCopy.request(mpvSurfaceView"))
        assertTrue(playerJava.contains("!hudControlsShowing || controlsOverlay == null"))
        assertFalse(playerJava.contains("applyHudOffsets("))
        assertFalse(playerJava.contains("previewHudControlPositions("))

        val fgXml = listOf(
            File("src/main/res/drawable/ic_launcher_fg.xml"),
            File("app/src/main/res/drawable/ic_launcher_fg.xml")
        ).first { it.exists() }.readText()
        assertTrue(fgXml.contains("<vector"))
        assertTrue(fgXml.contains("#FF5F2F"))
        assertTrue(fgXml.contains("#FFFFFF"))

        val bgXml = listOf(
            File("src/main/res/drawable/ic_launcher_bg.xml"),
            File("app/src/main/res/drawable/ic_launcher_bg.xml")
        ).first { it.exists() }.readText()
        assertTrue(bgXml.contains("#222222"))
    }

    @Test
    fun embeddedSubtitleExtractor_maintainsSortedCuesDetectsBitmapAndIntegratesWithMpv() {
        val track = EmbeddedSubtitleExtractor.ExtractedTrack(0, 3)
        track.addCue(SubtitleCueParser.Cue(5_000L, 7_500L, "Second cue"))
        track.addCue(SubtitleCueParser.Cue(1_000L, 3_500L, "First cue"))
        assertEquals(2, track.getCueCount())
        assertEquals("First cue", track.findActiveText(2_000L))
        assertEquals("Second cue", track.findActiveText(6_000L))
        assertNull(track.findActiveText(4_000L))

        assertTrue(EmbeddedSubtitleExtractor.isBitmapSubtitleMime("application/pgs"))
        assertTrue(EmbeddedSubtitleExtractor.isBitmapSubtitleMime("application/vobsub"))
        assertFalse(EmbeddedSubtitleExtractor.isBitmapSubtitleMime("application/x-subrip"))
        assertFalse(EmbeddedSubtitleExtractor.isBitmapSubtitleMime("text/x-ssa"))

        val playerJava = listOf(
            File("src/main/java/com/nexaplay/video/PlayerActivity.java"),
            File("app/src/main/java/com/nexaplay/video/PlayerActivity.java")
        ).first { it.exists() }.readText()
        assertTrue(playerJava.contains("activateMpvEmbeddedSubTrack"))
        assertTrue(playerJava.contains("activateExternalSubtitleInMpv"))
        assertTrue(playerJava.contains("\"sub-text\""))
    }

    @Test
    fun universalDecoderFallbackChain_cyclesThroughMpvHwAndSwDecoders() {
        // Starting on MPV HW falls back to MPV HW+ -> MPV SW -> exhausted (-1)
        var mask = 1 shl MediaProbeHelper.SLOT_MPV_HW
        val s1 = MediaProbeHelper.nextFallbackSlot(MediaProbeHelper.SLOT_MPV_HW, mask)
        assertEquals(MediaProbeHelper.SLOT_MPV_HW_PLUS, s1)
        mask = mask or (1 shl s1)
        val s2 = MediaProbeHelper.nextFallbackSlot(s1, mask)
        assertEquals(MediaProbeHelper.SLOT_MPV_SW, s2)
        mask = mask or (1 shl s2)
        assertEquals(-1, MediaProbeHelper.nextFallbackSlot(s2, mask))

        // Starting on MPV HW+ falls back to MPV SW -> exhausted (-1)
        var hpMask = 1 shl MediaProbeHelper.SLOT_MPV_HW_PLUS
        val h1 = MediaProbeHelper.nextFallbackSlot(MediaProbeHelper.SLOT_MPV_HW_PLUS, hpMask)
        assertEquals(MediaProbeHelper.SLOT_MPV_SW, h1)
        hpMask = hpMask or (1 shl h1)
        assertEquals(-1, MediaProbeHelper.nextFallbackSlot(h1, hpMask))

        // Starting on MPV SW has no further fallback
        assertEquals(-1, MediaProbeHelper.nextFallbackSlot(MediaProbeHelper.SLOT_MPV_SW, 1 shl MediaProbeHelper.SLOT_MPV_SW))

        // Verify hwdec mapping and active hwdec detection
        assertEquals("mediacodec,mediacodec-copy,no", MediaProbeHelper.mpvHwdecValue(MediaProbeHelper.DECODER_AUTO))
        assertEquals("mediacodec", MediaProbeHelper.mpvHwdecValue(MediaProbeHelper.DECODER_HW))
        assertEquals("mediacodec-copy", MediaProbeHelper.mpvHwdecValue(MediaProbeHelper.DECODER_HW_PLUS))
        assertEquals("no", MediaProbeHelper.mpvHwdecValue(MediaProbeHelper.DECODER_SW))
        assertEquals(MediaProbeHelper.DECODER_SW, MediaProbeHelper.decoderModeFromHwdecCurrent("no", MediaProbeHelper.DECODER_AUTO))
        assertEquals(MediaProbeHelper.DECODER_HW_PLUS, MediaProbeHelper.decoderModeFromHwdecCurrent("mediacodec-copy", MediaProbeHelper.DECODER_AUTO))
        assertEquals(MediaProbeHelper.DECODER_HW, MediaProbeHelper.decoderModeFromHwdecCurrent("mediacodec", MediaProbeHelper.DECODER_AUTO))
        assertEquals(MediaProbeHelper.DECODER_SW, MediaProbeHelper.decoderModeFromHwdecCurrent("", MediaProbeHelper.DECODER_SW))

        // Verify HDR diagnostics wording reflects the toggle state
        val demoItem = VideoItem().apply {
            title = "demo.mp4"
            path = "/storage/emulated/0/Movies/demo.mp4"
            width = 1920
            height = 1080
        }
        val hdrOnDiag = MediaProbeHelper.buildDiagnosticsText(
            demoItem, null, null,
            MediaProbeHelper.DECODER_HW, MediaProbeHelper.DECODER_AUTO, 0, 1.0f, true
        )
        assertTrue(hdrOnDiag.contains("Mobius HDR tone-mapping"))
        val hdrOffDiag = MediaProbeHelper.buildDiagnosticsText(
            demoItem, null, null,
            MediaProbeHelper.DECODER_HW, MediaProbeHelper.DECODER_AUTO, 0, 1.0f, false
        )
        assertTrue(hdrOffDiag.contains("standard SDR / fast mode"))
    }

    @Test
    fun audioFocusToggleAndFallbackWatchdog_areWiredAcrossEnginesAndSettings() {
        val prefsJava = listOf(
            File("src/main/java/com/nexaplay/video/PrefsManager.java"),
            File("app/src/main/java/com/nexaplay/video/PrefsManager.java")
        ).first { it.exists() }.readText()
        assertTrue(prefsJava.contains("setAudioFocus(boolean v)"))

        val settingsJava = listOf(
            File("src/main/java/com/nexaplay/video/SettingsActivity.java"),
            File("app/src/main/java/com/nexaplay/video/SettingsActivity.java")
        ).first { it.exists() }.readText()
        assertTrue(settingsJava.contains("Pause other audio apps"))
        assertTrue(settingsJava.contains("prefs.setAudioFocus(v)"))

        val playerJava = listOf(
            File("src/main/java/com/nexaplay/video/PlayerActivity.java"),
            File("app/src/main/java/com/nexaplay/video/PlayerActivity.java")
        ).first { it.exists() }.readText()
        assertTrue(playerJava.contains("syncAudioFocusPolicy"))
        assertTrue(playerJava.contains("requestAudioFocusIfEnabled"))
        assertTrue(playerJava.contains("abandonManualAudioFocus"))
        assertTrue(playerJava.contains("triggerNextDecoderFallback"))
        assertTrue(playerJava.contains("mpv_no_vout"))
    }

    @Test
    fun sensitivityDefault_isNormal1xAndAudioDecoderFallbackIsWired() {
        val prefsJava = listOf(
            File("src/main/java/com/nexaplay/video/PrefsManager.java"),
            File("app/src/main/java/com/nexaplay/video/PrefsManager.java")
        ).first { it.exists() }.readText()
        assertTrue(prefsJava.contains("p.getFloat(\"v_sens\", 1.0f)"))

        val settingsJava = listOf(
            File("src/main/java/com/nexaplay/video/SettingsActivity.java"),
            File("app/src/main/java/com/nexaplay/video/SettingsActivity.java")
        ).first { it.exists() }.readText()
        assertTrue(settingsJava.contains("Normal (1x)"))

        val playerJava = listOf(
            File("src/main/java/com/nexaplay/video/PlayerActivity.java"),
            File("app/src/main/java/com/nexaplay/video/PlayerActivity.java")
        ).first { it.exists() }.readText()
        assertTrue(playerJava.contains("mpv_no_audio"))
        assertTrue(playerJava.contains("mpv_hw_log_error"))
        assertTrue(playerJava.contains("mpv_end_file_error"))
        assertTrue(playerJava.contains("checkAudioFallbackWatchdog"))
        assertTrue(playerJava.contains("audioFallbackWatchdogRun"))
    }

    @Test
    fun fileManagerHelper_sortOrdersSanitizationAndRealFileOperationsWork() {
        assertEquals(listOf("A to Z", "Z to A"), FileManagerHelper.orderLabelsFor(MediaLibraryScanner.SORT_NAME).toList())
        assertEquals(listOf("New to old", "Old to new"), FileManagerHelper.orderLabelsFor(MediaLibraryScanner.SORT_DATE_MOD).toList())
        assertEquals(listOf("Long to short", "Short to long"), FileManagerHelper.orderLabelsFor(MediaLibraryScanner.SORT_DURATION).toList())
        assertEquals(listOf("Large to small", "Small to large"), FileManagerHelper.orderLabelsFor(MediaLibraryScanner.SORT_SIZE).toList())

        assertTrue(FileManagerHelper.isFirstOrderSelected(MediaLibraryScanner.SORT_NAME, true))
        assertFalse(FileManagerHelper.isFirstOrderSelected(MediaLibraryScanner.SORT_DATE_MOD, true))
        assertFalse(FileManagerHelper.ascFromOrderChoice(MediaLibraryScanner.SORT_SIZE, true))
        assertTrue(FileManagerHelper.ascFromOrderChoice(MediaLibraryScanner.SORT_NAME, true))

        assertEquals("clip.mp4", FileManagerHelper.ensureExtensionIfMissing("orig.mp4", "clip"))
        assertEquals("clean_folder", FileManagerHelper.sanitizeFileName("  clean_folder/\\  "))

        val rootDir = kotlin.io.path.createTempDirectory("arch_fm_test").toFile()
        try {
            val srcDir = File(rootDir, "SourceFolder").apply { mkdirs() }
            val dstDir = File(rootDir, "DestFolder").apply { mkdirs() }
            assertTrue(FileManagerHelper.isSelfOrDescendantDir(srcDir, setOf(srcDir.canonicalPath)))
            assertTrue(FileManagerHelper.isSelfOrDescendantDir(File(srcDir, "Child"), setOf(srcDir.canonicalPath)))
            assertFalse(FileManagerHelper.isSelfOrDescendantDir(dstDir, setOf(srcDir.canonicalPath)))

            val vidFile = File(srcDir, "movie.mp4").apply { writeText("video_bytes") }
            val subFile = File(srcDir, "movie.srt").apply { writeText("1\n00:00:01,000 --> 00:00:02,000\nHi") }
            val item = VideoItem().apply {
                title = "movie.mp4"
                path = vidFile.absolutePath
            }

            assertTrue(FileManagerHelper.renameVideoOnDisk(null, item, "renamed_film", null))
            val renamedVid = File(srcDir, "renamed_film.mp4")
            val renamedSub = File(srcDir, "renamed_film.srt")
            assertTrue(renamedVid.exists())
            assertTrue(renamedSub.exists())
            assertFalse(vidFile.exists())
            assertFalse(subFile.exists())

            val movedItem = VideoItem().apply {
                title = renamedVid.name
                path = renamedVid.absolutePath
            }
            val copyRes = FileManagerHelper.copyOrMoveSelection(null, null, listOf(movedItem), dstDir, false, null)
            assertEquals(1, copyRes.succeeded)
            assertEquals(0, copyRes.failed)
            assertTrue(renamedVid.exists())
            assertTrue(File(dstDir, "renamed_film.mp4").exists())
            assertTrue(File(dstDir, "renamed_film.srt").exists())

            val secondTarget = File(rootDir, "MoveTarget").apply { mkdirs() }
            val moveRes = FileManagerHelper.copyOrMoveSelection(null, null, listOf(movedItem), secondTarget, true, null)
            assertEquals(1, moveRes.succeeded)
            assertFalse(renamedVid.exists())
            assertFalse(renamedSub.exists())
            assertTrue(File(secondTarget, "renamed_film.mp4").exists())
            assertTrue(File(secondTarget, "renamed_film.srt").exists())
        } finally {
            rootDir.deleteRecursively()
        }
    }

    @Test
    fun fileManagerHelper_mediaStoreRelativePathMimeAndErrors() {
        val fakeRoot = kotlin.io.path.createTempDirectory("zynk_ms_root").toFile()
        try {
            assertEquals("Movies/", FileManagerHelper.resolveMediaStoreRelativePath(File(fakeRoot, "Movies"), fakeRoot))
            assertEquals("Movies/Saved/Clips/", FileManagerHelper.resolveMediaStoreRelativePath(File(fakeRoot, "Movies/Saved/Clips"), fakeRoot))
            assertEquals("DCIM/Camera/", FileManagerHelper.resolveMediaStoreRelativePath(File(fakeRoot, "dcim/Camera"), fakeRoot))
            assertEquals("Download/Shows/", FileManagerHelper.resolveMediaStoreRelativePath(File(fakeRoot, "download/Shows"), fakeRoot))
            assertEquals("Pictures/", FileManagerHelper.resolveMediaStoreRelativePath(File(fakeRoot, "Pictures"), fakeRoot))

            assertEquals(null, FileManagerHelper.resolveMediaStoreRelativePath(fakeRoot, fakeRoot))
            assertEquals(null, FileManagerHelper.resolveMediaStoreRelativePath(File(fakeRoot, "MyCustomFolder"), fakeRoot))
            assertEquals(null, FileManagerHelper.resolveMediaStoreRelativePath(File(fakeRoot, "Android/data/com.example"), fakeRoot))
            assertFalse(FileManagerHelper.isMediaStoreDirectory(File(fakeRoot, "Custom"), fakeRoot))
            assertTrue(FileManagerHelper.isMediaStoreDirectory(File(fakeRoot, "Movies/NewFolder"), fakeRoot))

            assertEquals("video/mp4", FileManagerHelper.guessVideoMimeType("clip.MP4"))
            assertEquals("video/x-matroska", FileManagerHelper.guessVideoMimeType("movie.mkv"))
            assertEquals("video/webm", FileManagerHelper.guessVideoMimeType("sample.webm"))
            assertEquals("video/quicktime", FileManagerHelper.guessVideoMimeType("vid.mov"))
            assertEquals("video/x-msvideo", FileManagerHelper.guessVideoMimeType("old.avi"))
            assertEquals("video/mp2t", FileManagerHelper.guessVideoMimeType("stream.ts"))
            assertEquals("video/mp4", FileManagerHelper.guessVideoMimeType("noext"))

            assertTrue(FileManagerHelper.isPermissionError(SecurityException("denied")))
            assertTrue(FileManagerHelper.isPermissionError(java.io.IOException("open failed: EACCES (Permission denied)")))
            assertFalse(FileManagerHelper.isPermissionError(java.io.IOException("write failed: ENOSPC (No space left on device)")))
            assertTrue(FileManagerHelper.isNoSpaceError(java.io.IOException("ENOSPC (No space left on device)")))
            assertFalse(FileManagerHelper.isNoSpaceError(SecurityException("denied")))
        } finally {
            fakeRoot.deleteRecursively()
        }
    }

    @Test
    fun splashWordmarkFileManagerUiAndSortXml_verifyRequiredResourcesAndIds() {
        val v31Styles = listOf(
            File("src/main/res/values-v31/styles.xml"),
            File("app/src/main/res/values-v31/styles.xml")
        ).first { it.exists() }.readText()
        assertTrue(v31Styles.contains("ic_launcher_splash_art"))

        val launchBg = listOf(
            File("src/main/res/drawable/bg_launch_splash.xml"),
            File("app/src/main/res/drawable/bg_launch_splash.xml")
        ).first { it.exists() }.readText()
        assertTrue(launchBg.contains("ic_launcher_splash_art"))

        val splashArtXml = listOf(
            File("src/main/res/drawable/ic_launcher_splash_art.xml"),
            File("app/src/main/res/drawable/ic_launcher_splash_art.xml")
        ).firstOrNull { it.exists() }
        assertTrue(splashArtXml != null)
        assertTrue(splashArtXml!!.readText().contains("<vector"))
        val oldMdpiSplashExists = listOf(
            File("src/main/res/drawable/ic_launcher_splash_art.png"),
            File("app/src/main/res/drawable/ic_launcher_splash_art.png")
        ).any { it.exists() }
        assertFalse(oldMdpiSplashExists)

        val mainXml = listOf(
            File("src/main/res/layout/activity_main.xml"),
            File("app/src/main/res/layout/activity_main.xml")
        ).first { it.exists() }.readText()
        assertFalse(mainXml.contains("android:id=\"@+id/ivBrandLogo\""))
        assertTrue(mainXml.contains("android:text=\"All Folders\""))

        val mainJava = listOf(
            File("src/main/java/com/nexaplay/video/MainActivity.java"),
            File("app/src/main/java/com/nexaplay/video/MainActivity.java")
        ).first { it.exists() }.readText()
        assertTrue(mainJava.contains("headerTitleForCategory()"))
        assertTrue(mainJava.contains("isShowingFolderList()"))
        assertTrue(mainJava.contains("currentVideos.addAll(allVideos);"))

        assertTrue(mainXml.contains("btnBatchPlayAll"))
        assertTrue(mainXml.contains("btnBatchInfo"))
        assertTrue(mainXml.contains("btnActionSelectAll"))
        assertTrue(mainXml.contains("btnActionCopy"))
        assertTrue(mainXml.contains("btnActionMove"))
        assertTrue(mainXml.contains("btnActionRename"))
        assertTrue(mainXml.contains("btnActionVault"))
        assertTrue(mainXml.contains("btnActionDelete"))
        assertTrue(mainXml.contains("footerNavSpacer"))
        assertTrue(mainXml.contains("destinationPickerOverlay"))
        assertTrue(mainXml.contains("btnPickerCreate"))
        assertTrue(mainXml.contains("btnPickerConfirm"))

        val sortXml = listOf(
            File("src/main/res/layout/dialog_sort.xml"),
            File("app/src/main/res/layout/dialog_sort.xml")
        ).first { it.exists() }.readText()
        assertTrue(sortXml.contains("sortSheetRoot"))
        assertTrue(sortXml.contains("tvSortSheetTitle"))
        assertTrue(sortXml.contains("Sort by"))
        assertTrue(sortXml.contains("sortOptionsContainer"))
        assertTrue(sortXml.contains("btnSortDone"))
        assertTrue(sortXml.contains("@font/inter"))
        assertFalse(sortXml.contains("#151920"))

        val stylesXml = listOf(
            File("src/main/res/values/styles.xml"),
            File("app/src/main/res/values/styles.xml")
        ).first { it.exists() }.readText()
        assertTrue(stylesXml.contains("NexaBottomSheetTheme"))
        assertTrue(stylesXml.contains("enableEdgeToEdge"))

        val uiHelperJava = listOf(
            File("src/main/java/com/nexaplay/video/UiHelper.java"),
            File("app/src/main/java/com/nexaplay/video/UiHelper.java")
        ).first { it.exists() }.readText()
        assertTrue(uiHelperJava.contains("NexaTheme.topSheetShape(sheetColor, dp(ctx, 26))"))
        assertTrue(uiHelperJava.contains("setNavigationBarContrastEnforced(false)"))
    }

    @Test
    fun themePaletteAndAccents_matchHtmlDesignTokens() {
        assertEquals(0, PrefsManager.ACCENT_ORANGE)
        assertEquals(
            listOf(
                0xFFFF4D1A.toInt(),
                0xFF84E11E.toInt(),
                0xFF3B82F6.toInt(),
                0xFF06B6D4.toInt(),
                0xFFA855F7.toInt(),
                0xFFF43F5E.toInt()
            ),
            PrefsManager.ACCENT_COLORS.toList()
        )
        assertEquals(0xFF0F0F0F.toInt(), NexaTheme.bgPlain(true))
        assertEquals(0xFFF8F8F8.toInt(), NexaTheme.bgPlain(false))

        val settingsXml = listOf(
            File("src/main/res/layout/activity_settings.xml"),
            File("app/src/main/res/layout/activity_settings.xml")
        ).first { it.exists() }.readText()
        assertTrue(settingsXml.contains("etSearchSettings"))
        assertTrue(settingsXml.contains("btnResetSettings"))
        assertTrue(settingsXml.contains("settingsContainer"))

        val vaultXml = listOf(
            File("src/main/res/layout/activity_vault.xml"),
            File("app/src/main/res/layout/activity_vault.xml")
        ).first { it.exists() }.readText()
        assertTrue(vaultXml.contains("vaultHeroBadge"))
        assertTrue(vaultXml.contains("fabVaultAdd"))
        assertTrue(vaultXml.contains("pinBox1"))
    }

    @Test
    fun launcherSplashDialogAndVaultContracts_verified() {
        fun readMainFile(rel: String): String = listOf(
            File("src/main/$rel"),
            File("app/src/main/$rel")
        ).first { it.exists() }.readText()

        // 1. Launcher icon & splash screen match new vector logo & background color
        val bgXml = readMainFile("res/drawable/ic_launcher_bg.xml")
        assertTrue(bgXml.contains("#222222"))
        val fgXml = readMainFile("res/drawable/ic_launcher_fg.xml")
        assertTrue(fgXml.contains("<vector"))
        assertTrue(fgXml.contains("#FF5F2F"))
        val splashXml = readMainFile("res/drawable/bg_launch_splash.xml")
        assertTrue(splashXml.contains("#222222"))
        assertTrue(splashXml.contains("@drawable/ic_launcher_splash_art"))
        val v31Xml = readMainFile("res/values-v31/styles.xml")
        assertTrue(v31Xml.contains("@color/nexa_card_pressed"))
        assertTrue(v31Xml.contains("@drawable/ic_launcher_splash_art"))
        assertTrue(listOf(File("src/main/res/drawable/ic_launcher_splash_art.xml"), File("app/src/main/res/drawable/ic_launcher_splash_art.xml")).any { it.isFile })

        // 2. No dialog edge stroke & redesigned bottom-anchored pill dialogs
        val dlgBgXml = readMainFile("res/drawable/bg_dialog_rounded.xml")
        assertFalse(dlgBgXml.contains("<stroke"))
        val uiHelper = readMainFile("java/com/nexaplay/video/UiHelper.java")
        assertTrue(uiHelper.contains("w.setBackgroundDrawable(NexaTheme.roundedShape("))
        assertTrue(uiHelper.contains("w.setGravity(Gravity.CENTER);"))
        assertTrue(uiHelper.contains("static AlertDialog showProgressDialog("))
        assertTrue(uiHelper.contains("btnCancel.setGravity(Gravity.CENTER);"))
        assertTrue(uiHelper.contains("btnConfirm.setGravity(Gravity.CENTER);"))

        // 3. MainActivity folder delete label & exact confirmation messages
        val mainJava = readMainFile("java/com/nexaplay/video/MainActivity.java")
        assertTrue(mainJava.contains("\"Delete folder\""))
        assertFalse(mainJava.contains("\"Delete files\""))
        assertTrue(mainJava.contains("1 file will be permanently deleted from your device."))
        assertTrue(mainJava.contains("files will be permanently deleted from your device."))
        assertTrue(mainJava.contains("1 video will be moved to Private Vault, which is only accessible to you."))
        assertTrue(mainJava.contains("videos will be moved to Private Vault, which is only accessible to you."))

        // 4. Vault video thumbnails & clean Vault header (no top Select-All icon inside Vault) & recovery eye toggle
        val adaptersJava = readMainFile("java/com/nexaplay/video/Adapters.java")
        assertTrue(adaptersJava.contains("vaultThumbnailCacheKey("))
        assertTrue(adaptersJava.contains("openMediaDataSource(item)"))
        assertTrue(adaptersJava.contains("mmr.setDataSource(mds)"))

        val vaultJava = readMainFile("java/com/nexaplay/video/VaultActivity.java")
        assertTrue(vaultJava.contains("boolean show = unlocked && inPickerFolders && openPickerFolder != null && !pickerFolderVideos.isEmpty();"))
        assertTrue(vaultJava.contains("addRecoveryInputRow("))
        assertTrue(vaultJava.contains("R.drawable.ic_eye_outline"))
        assertTrue(vaultJava.contains("1 file will be permanently deleted from Private Vault."))
        assertTrue(vaultJava.contains("files will be permanently deleted from Private Vault."))
    }

    @Test
    fun mpvPlaybackConfig_matchesNeoXOptionsOnStandardDevices() {
        val standardCache = MpvPlaybackConfig.resolveCacheProfile(false, 6L * 1024 * 1024 * 1024, 512)
        assertEquals("standard", standardCache.tierLabel)
        assertEquals(41943040L, standardCache.demuxerMaxBytes)
        assertEquals(25165824L, standardCache.demuxerMaxBackBytes)
        assertEquals(25, standardCache.demuxerReadaheadSecs)

        val opts = MpvPlaybackConfig.buildOptions(
            MediaProbeHelper.DECODER_HW,
            0,
            true,
            false,
            true,
            "UTF-8",
            standardCache,
            "/tmp/mpv-shaders"
        )

        // Exact Neo-x OpenGL ES GPU defaults (fast startup, gpu-dumb-mode=yes by default)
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
        assertEquals("fast", opts["profile"])
        assertEquals("no", opts["force-window"])

        // When HDR tone-mapping is explicitly enabled, Mobius OpenGL ES shader path activates
        val hdrOpts = MpvPlaybackConfig.buildHdrToneMappingOptions(true)
        assertEquals("no", hdrOpts["gpu-dumb-mode"])
        assertEquals("mobius", hdrOpts["tone-mapping"])
        assertEquals("no", hdrOpts["hdr-compute-peak"])
        assertEquals("no", hdrOpts["target-colorspace-hint"])
        assertEquals("no", hdrOpts["dither-depth"])

        // Decoder & software fallback pipeline (exact Neo-x)
        assertEquals("mediacodec", opts["hwdec"])
        assertEquals("all", opts["hwdec-codecs"])
        assertEquals("yes", opts["hwdec-software-fallback"])
        assertEquals("0", opts["vd-lavc-threads"])
        assertEquals("yes", opts["vd-lavc-fast"])
        assertEquals("nonref", opts["vd-lavc-framedrop"])
        assertEquals("nonref", opts["vd-lavc-skiploopfilter"])

        // Seeking
        assertEquals("no", opts["hr-seek"])
        assertEquals("yes", opts["hr-seek-framedrop"])

        // AudioTrack / OpenSL ES output (exact Neo-x)
        assertEquals("audiotrack,opensles", opts["ao"])
        assertEquals("0.15", opts["audio-buffer"])
        assertFalse(opts.containsKey("audio-channels"))
        assertFalse(opts.containsKey("audio-stream-silence"))
        assertFalse(opts.containsKey("audio-wait-open"))
        assertEquals("0.05", MpvPlaybackConfig.mpvAudioBufferValue(0))
        assertEquals("0.03", MpvPlaybackConfig.mpvAudioBufferValue(1))
        assertEquals("0.15", MpvPlaybackConfig.mpvAudioBufferValue(2))
        assertEquals("yes", opts["audio-pitch-correction"])
        assertEquals("200", opts["volume-max"])

        // Cache & lifecycle
        assertEquals("yes", opts["cache"])
        assertFalse(opts.containsKey("cache-pause-initial"))
        assertEquals("yes", opts["demuxer-seekable-cache"])
        assertEquals("25", opts["demuxer-readahead-secs"])
        assertEquals("41943040", opts["demuxer-max-bytes"])
        assertEquals("25165824", opts["demuxer-max-back-bytes"])
        assertEquals("yes", opts["keep-open"])
        assertEquals("no", opts["save-position-on-quit"])

        // Subtitles (mpv-android-lib 0.2.2 / mpv 0.39+ uses sub-outline-size instead of sub-border-size)
        assertEquals("fuzzy", opts["sub-auto"])
        assertEquals("utf-8", opts["sub-codepage"])
        assertEquals("iso-8859-1", MpvPlaybackConfig.normalizeSubCodepage("ISO-8859-1"))
        assertEquals("cp1256", MpvPlaybackConfig.normalizeSubCodepage("Windows-1256"))
        assertEquals("no", opts["blend-subtitles"])
        assertEquals("3", opts["sub-outline-size"])
        assertEquals("1", opts["sub-shadow-offset"])
        assertEquals("yes", opts["tls-verify"])
        assertEquals("no", opts["load-scripts"])

        // profile=fast must precede explicit scaling/gpu-dumb-mode options
        val keys = opts.keys.toList()
        assertTrue(keys.indexOf("profile") < keys.indexOf("scale"))
        assertTrue(keys.indexOf("profile") < keys.indexOf("gpu-dumb-mode"))
    }

    @Test
    fun mpvPlaybackConfig_parsesMpvAndroidLibEndFileNodesCleanly() {
        val eofNode = MPVNode.MapNode(
            mapOf("reason" to MPVNode.StringNode("eof"))
        )
        val eofInfo = MpvPlaybackConfig.parseEndFileEvent(eofNode)
        assertTrue(eofInfo.isEof)
        assertFalse(eofInfo.isError)

        val errNode = MPVNode.MapNode(
            mapOf(
                "reason" to MPVNode.StringNode("error"),
                "file_error" to MPVNode.StringNode("loading failed")
            )
        )
        val errInfo = MpvPlaybackConfig.parseEndFileEvent(errNode)
        assertFalse(errInfo.isEof)
        assertTrue(errInfo.isError)
        assertEquals("loading failed", errInfo.errorMessage)

        val unknownInfo = MpvPlaybackConfig.parseEndFileEvent(null)
        assertFalse(unknownInfo.isEof)
        assertFalse(unknownInfo.isError)
    }

    @Test
    fun mpvPlaybackConfig_capsDemuxerCacheOnConstrainedRamDevices() {
        val lowFlag = MpvPlaybackConfig.resolveCacheProfile(true, 4L * 1024 * 1024 * 1024, 256)
        assertEquals("low_ram", lowFlag.tierLabel)
        assertEquals(MpvPlaybackConfig.LOW_RAM_DEMUXER_MAX_BYTES, lowFlag.demuxerMaxBytes)
        assertEquals(MpvPlaybackConfig.LOW_RAM_DEMUXER_MAX_BACK_BYTES, lowFlag.demuxerMaxBackBytes)
        assertEquals(MpvPlaybackConfig.LOW_RAM_DEMUXER_READAHEAD_SECS, lowFlag.demuxerReadaheadSecs)

        val lowRam2Gb = MpvPlaybackConfig.resolveCacheProfile(false, 2L * 1024 * 1024 * 1024, 256)
        assertEquals("low_ram", lowRam2Gb.tierLabel)

        val midRam3Gb = MpvPlaybackConfig.resolveCacheProfile(false, 3L * 1024 * 1024 * 1024, 256)
        assertEquals("mid_ram", midRam3Gb.tierLabel)
        assertEquals(MpvPlaybackConfig.MID_RAM_DEMUXER_MAX_BYTES, midRam3Gb.demuxerMaxBytes)
        assertEquals(MpvPlaybackConfig.MID_RAM_DEMUXER_MAX_BACK_BYTES, midRam3Gb.demuxerMaxBackBytes)
        assertEquals(MpvPlaybackConfig.MID_RAM_DEMUXER_READAHEAD_SECS, midRam3Gb.demuxerReadaheadSecs)

        val lowOpts = MpvPlaybackConfig.buildOptions(
            MediaProbeHelper.DECODER_AUTO, 0, true, false, false, "UTF-8", lowRam2Gb, null
        )
        assertEquals("mediacodec,mediacodec-copy,no", lowOpts["hwdec"])
        assertEquals("no", lowOpts["sub-auto"])
        assertEquals(MpvPlaybackConfig.LOW_RAM_DEMUXER_MAX_BYTES.toString(), lowOpts["demuxer-max-bytes"])
        assertEquals(MpvPlaybackConfig.LOW_RAM_DEMUXER_MAX_BACK_BYTES.toString(), lowOpts["demuxer-max-back-bytes"])
        assertEquals(MpvPlaybackConfig.LOW_RAM_DEMUXER_READAHEAD_SECS.toString(), lowOpts["demuxer-readahead-secs"])
    }

    @Test
    fun codecAndDecoderFallback_preservesHwDefaultAndAccurateSwReporting() {
        // Default Auto tries zero-copy MediaCodec HW first, copy fallback, then FFmpeg SW
        assertEquals("mediacodec,mediacodec-copy,no", MediaProbeHelper.mpvHwdecValue(MediaProbeHelper.DECODER_AUTO))
        assertEquals("mediacodec", MediaProbeHelper.mpvHwdecValue(MediaProbeHelper.DECODER_HW))

        // Live hwdec-current reporting reflects actual active pipeline without claiming multiple SW decoders
        assertEquals(MediaProbeHelper.DECODER_HW, MediaProbeHelper.decoderModeFromHwdecCurrent("mediacodec", MediaProbeHelper.DECODER_AUTO))
        assertEquals(MediaProbeHelper.DECODER_HW_PLUS, MediaProbeHelper.decoderModeFromHwdecCurrent("mediacodec-copy", MediaProbeHelper.DECODER_AUTO))
        assertEquals(MediaProbeHelper.DECODER_SW, MediaProbeHelper.decoderModeFromHwdecCurrent("no", MediaProbeHelper.DECODER_AUTO))
        assertEquals(MediaProbeHelper.DECODER_SW, MediaProbeHelper.decoderModeFromHwdecCurrent("none", MediaProbeHelper.DECODER_HW))

        // H.264 / HEVC / AV1 friendly names and modern codec identification
        assertEquals("H.264 / AVC", MediaProbeHelper.friendlyCodec("video/avc"))
        assertEquals("H.265 / HEVC", MediaProbeHelper.friendlyCodec("video/hevc"))
        assertEquals("AV1", MediaProbeHelper.friendlyCodec("video/av01"))
    }

    @Test
    fun seekCoordinator_handlesRepeatedRapidSeeksCleanly() {
        val sc = SeekCoordinator()
        val first = sc.requestSeek(10_000L, 120_000L, 1_000L, false)
        assertTrue(first.dispatchNow)
        assertEquals(10_000L, first.targetMs)

        // Rapid scrub updates within debounce window are coalesced instead of flooding demuxer
        val burst1 = sc.requestSeek(25_000L, 120_000L, 1_020L, false)
        assertFalse(burst1.dispatchNow)
        assertTrue(burst1.scheduleFlushDelayMs > 0L)

        val burst2 = sc.requestSeek(45_000L, 120_000L, 1_040L, false)
        assertFalse(burst2.dispatchNow)

        // Finger release within cooldown updates pending target, then flush delivers final seek
        val release = sc.requestSeek(60_000L, 120_000L, 1_055L, true)
        assertFalse(release.dispatchNow)
        val flushed = sc.popPendingFlush(1_200L)
        assertTrue(flushed.dispatchNow)
        assertEquals(60_000L, flushed.targetMs)

        // Cooldown is 85ms and stale-pos lock expires at 220ms
        val afterLock = sc.requestSeek(75_000L, 120_000L, 2_000L, false)
        assertTrue(afterLock.dispatchNow)
        assertTrue(sc.shouldIgnoreTimeChanged(10_000L, 2_150L))
        assertFalse(sc.shouldIgnoreTimeChanged(10_000L, 2_250L))
    }

    @Test
    fun resumeFallbackSeek_avoidsDoubleSeekWithinKeyframeTolerance() {
        // Sub-500ms never dispatches fallback seek
        assertFalse(PlayerActivity.shouldDispatchFallbackResumeSeek(false, 400L, 0.0))

        // Keyframe snapping within 15s of requested start skips second seek (prevents startup stutter)
        assertFalse(PlayerActivity.shouldDispatchFallbackResumeSeek(true, 127_000L, 121.5))
        assertFalse(PlayerActivity.shouldDispatchFallbackResumeSeek(true, 127_000L, 134.8))

        // Ignored start (stayed at 0s) or missing/large >15s discrepancy still dispatches fallback seek
        assertTrue(PlayerActivity.shouldDispatchFallbackResumeSeek(false, 127_000L, 127.0))
        assertTrue(PlayerActivity.shouldDispatchFallbackResumeSeek(true, 127_000L, null))
        assertTrue(PlayerActivity.shouldDispatchFallbackResumeSeek(true, 127_000L, Double.NaN))
        assertTrue(PlayerActivity.shouldDispatchFallbackResumeSeek(true, 127_000L, -1.0))
        assertTrue(PlayerActivity.shouldDispatchFallbackResumeSeek(true, 30_000L, 0.1))
        assertTrue(PlayerActivity.shouldDispatchFallbackResumeSeek(true, 127_000L, 100.0))
    }

    @Test
    fun resumeContracts_hardenedForPillDirectClickAndLifecycle() {
        fun readSrc(name: String): String = listOf(
            File("src/main/java/com/nexaplay/video/$name"),
            File("app/src/main/java/com/nexaplay/video/$name")
        ).first { it.exists() }.readText()

        val playerSrc = readSrc("PlayerActivity.java")
        assertTrue(playerSrc.contains("if (prefs != null && !prefs.isRepoHydrated())"))
        assertTrue(playerSrc.contains("playerBgExec.execute(pm::ensureRepoHydrated)"))
        assertTrue(playerSrc.contains("boolean allowResume = launchedFromResume || prefs.getResumeBehavior() != PrefsManager.RESUME_START_OVER;"))
        assertTrue(playerSrc.contains("launchedFromResume = false;"))
        assertTrue(playerSrc.contains("AUTO_SAVE_INTERVAL_MS = 5000L"))
        assertTrue(playerSrc.contains("if (!pendingResumeApplied && pendingResumeMs >= 2500L && ms < 1500L) return;"))
        assertTrue(playerSrc.contains("if (!pendingResumeApplied && pendingResumeMs > 0L) return;"))
        assertTrue(playerSrc.contains("if (!hasActivePlayer() || !hasStartedPlayback"))

        val mainSrc = readSrc("MainActivity.java")
        assertTrue(mainSrc.contains("prefs.addHydrationListener(repoHydrationListener)"))
        assertTrue(mainSrc.contains("prefs.removeHydrationListener(repoHydrationListener)"))
        assertTrue(mainSrc.contains("prefs.ensureRepoHydrated()"))

        val holderSrc = readSrc("NexaPlaybackEngineHolder.java")
        assertTrue(holderSrc.contains("if (!hasActiveSession || isEnded || keyPath == null || activeKeyPath == null) return false;"))
    }

    @Test
    fun auditFixes_renameDotsSafSubtitlesAndSecurityContractsHold() {
        // Rename preserves extension even when new title contains dots
        assertEquals("Movie.Part.1.2024.mp4", FileManagerHelper.ensureExtensionIfMissing("Movie.mp4", "Movie.Part.1.2024"))
        assertEquals("Movie.Part.1.mp4", FileManagerHelper.ensureExtensionIfMissing("Movie.mp4", "Movie.Part.1.mp4"))
        assertEquals("Episode.S01E02.mkv", FileManagerHelper.ensureExtensionIfMissing("Episode.mkv", "Episode.S01E02"))

        // SAF subtitle & primary docId resolution helpers
        val subStems = setOf("demo_film", "movie.en")
        assertTrue(MediaLibraryScanner.hasMatchingSafSubtitle("demo_film.mkv", subStems))
        assertTrue(MediaLibraryScanner.hasMatchingSafSubtitle("movie.mp4", subStems))
        assertFalse(MediaLibraryScanner.hasMatchingSafSubtitle("other.mp4", subStems))
        assertEquals("clip", MediaLibraryScanner.extractSubtitleStemLower("Clip.SRT"))
        assertEquals("clip.en", MediaLibraryScanner.extractSubtitleStemLower("Clip.en.ass"))
        assertNull(MediaLibraryScanner.extractSubtitleStemLower("Clip.mp4"))
        assertTrue(MediaLibraryScanner.resolveSafFilePathIfPrimary("primary:Movies/Clip.mp4")!!.endsWith("/Movies/Clip.mp4"))

        // SW audio decoder disables spdif passthrough
        val prefsStubOpts = MpvPlaybackConfig.buildOptions(
            MediaProbeHelper.DECODER_HW,
            0,
            2,
            false,
            true,
            true,
            true,
            "UTF-8",
            MpvPlaybackConfig.resolveCacheProfile(false, 4L * 1024L * 1024L * 1024L, 256),
            ""
        )
        assertEquals("", prefsStubOpts["audio-spdif"])

        fun readSrc(name: String): String = listOf(
            File("src/main/java/com/nexaplay/video/$name"),
            File("app/src/main/java/com/nexaplay/video/$name")
        ).first { it.exists() }.readText()

        val playerSrc = readSrc("PlayerActivity.java")
        assertTrue(playerSrc.contains("enforceSecurityGateIfNeeded("))
        assertTrue(playerSrc.contains("playerSecurityShield"))
        assertTrue(playerSrc.contains("suppressBgDetachForPicker"))
        assertTrue(playerSrc.contains("lastPickedExternalSubCues"))
        assertTrue(playerSrc.contains("audio-spdif"))

        val holderSrc = readSrc("NexaPlaybackEngineHolder.java")
        assertTrue(holderSrc.contains("activeVaultSessionGen"))
        assertTrue(holderSrc.contains("volatile boolean mpvInitialized"))

        val vaultSrc = readSrc("VaultManager.java")
        assertTrue(vaultSrc.contains(".restoring.tmp"))
        assertTrue(vaultSrc.contains("sanitizedRestoreFileName"))
    }

    @Test
    fun neoXPlaybackAlignment_pauseEventGuardAndCacheProfilesHold() {
        // Internal/transition pause events must never latch isPausedByUser = true
        assertFalse(PlayerActivity.shouldApplyPauseEvent(true, false, false, true, false, false, false, 1000L, 0L))
        assertFalse(PlayerActivity.shouldApplyPauseEvent(true, false, false, false, true, false, false, 1000L, 0L))
        assertFalse(PlayerActivity.shouldApplyPauseEvent(true, false, false, false, false, false, true, 1000L, 0L))
        assertFalse(PlayerActivity.shouldApplyPauseEvent(true, false, false, false, false, true, false, 1000L, 2500L))

        // Once guard expires and no internal transition is active, real pause=true applies
        assertTrue(PlayerActivity.shouldApplyPauseEvent(true, false, false, false, false, true, false, 3000L, 2500L))
        assertTrue(PlayerActivity.shouldApplyPauseEvent(true, false, false, false, false, false, false, 1000L, 0L))

        // Unpause event (value=false) always applies unless paused frame refresh is in flight
        assertTrue(PlayerActivity.shouldApplyPauseEvent(false, true, false, true, true, true, true, 1000L, 2500L))
        assertFalse(PlayerActivity.shouldApplyPauseEvent(false, true, true, false, false, false, false, 1000L, 0L))

        // Cache profiles match Neo-x tiers
        val fourGb = 4L * 1024L * 1024L * 1024L
        val compact = MpvPlaybackConfig.resolveCacheProfile(false, fourGb, 256, MpvPlaybackConfig.CACHE_PROFILE_COMPACT)
        assertEquals(MpvPlaybackConfig.LOW_RAM_DEMUXER_MAX_BYTES, compact.demuxerMaxBytes)
        assertEquals(MpvPlaybackConfig.LOW_RAM_DEMUXER_READAHEAD_SECS, compact.demuxerReadaheadSecs)

        val balanced = MpvPlaybackConfig.resolveCacheProfile(true, 1L * 1024L * 1024L * 1024L, 128, MpvPlaybackConfig.CACHE_PROFILE_BALANCED)
        assertEquals(MpvPlaybackConfig.NEO_X_DEMUXER_MAX_BYTES, balanced.demuxerMaxBytes)
        assertEquals(MpvPlaybackConfig.NEO_X_DEMUXER_READAHEAD_SECS, balanced.demuxerReadaheadSecs)

        val large = MpvPlaybackConfig.resolveCacheProfile(false, fourGb, 256, MpvPlaybackConfig.CACHE_PROFILE_LARGE)
        assertEquals(MpvPlaybackConfig.LARGE_DEMUXER_MAX_BYTES, large.demuxerMaxBytes)
        assertEquals(MpvPlaybackConfig.LARGE_DEMUXER_READAHEAD_SECS, large.demuxerReadaheadSecs)
    }

    @Test
    fun fourteenFixesAndDeadCodeCleanup_verified() {
        // 1. Subtitle cue parser preserves safe inline HTML styling & provides plain fallback
        val srt = """
            1
            00:00:01,000 --> 00:00:04,000
            <i>Whispering</i> <b>boldly</b> <font color="#FFAA00">gold</font> <script>alert(1)</script>
        """.trimIndent()
        val cues = SubtitleCueParser.parseString(srt, false)
        assertEquals(1, cues.size)
        assertEquals("Whispering boldly gold alert(1)", SubtitleCueParser.findActiveText(cues, 2000L))
        val styled = SubtitleCueParser.findActiveStyledHtml(cues, 2000L)
        assertTrue(styled != null && styled.contains("<i>Whispering</i>") && styled.contains("<b>boldly</b>"))
        assertFalse(styled!!.contains("<script>"))

        // 2. Subtitle font mapping for mpv
        assertEquals("Roboto", MpvPlaybackConfig.mpvSubFontName(0))
        assertEquals("Outfit Thin", MpvPlaybackConfig.mpvSubFontName(1))
        assertEquals("Plus Jakarta Sans", MpvPlaybackConfig.mpvSubFontName(2))
        assertEquals("sans-serif", MpvPlaybackConfig.mpvSubFontName(3))

        fun readSrc(rel: String): String = listOf(
            File("src/main/$rel"),
            File("app/src/main/$rel")
        ).first { it.exists() }.readText()

        // 3. XML touch targets (48dp) & clickable tvAbBadge & wrap_content btnFloatSpeed
        val playerXml = readSrc("res/layout/activity_player.xml")
        assertTrue(playerXml.contains("android:id=\"@+id/tvAbBadge\""))
        assertTrue(playerXml.contains("android:clickable=\"true\""))
        assertTrue(playerXml.contains("android:id=\"@+id/btnFloatSpeed\""))
        assertFalse(playerXml.contains("android:layout_width=\"38dp\""))
        assertFalse(playerXml.contains("android:layout_height=\"38dp\""))
        assertFalse(playerXml.contains("android:layout_width=\"36dp\""))

        // 4. Dead code removed & new contracts present in PlayerActivity / Holder / Helpers
        val playerSrc = readSrc("java/com/nexaplay/video/PlayerActivity.java")
        assertFalse(playerSrc.contains("pipDismissCleanupRun"))
        assertFalse(playerSrc.contains("applyControlCustomizations("))
        assertFalse(playerSrc.contains("sleepDeadlineElapsedMs"))
        assertTrue(playerSrc.contains("onServiceSleepTimerExpired("))
        assertTrue(playerSrc.contains("resolveAntiPopRampMs("))
        assertTrue(playerSrc.contains("savePersistentExternalAudio("))
        assertTrue(playerSrc.contains("EXT_FILE:"))
        assertTrue(playerSrc.contains("video-pan-x"))
        assertTrue(playerSrc.contains("video-pan-y"))
        assertTrue(playerSrc.contains("updateSpeedBadgeUi()"))
        assertTrue(playerSrc.contains("onQueueMoved("))
        assertTrue(playerSrc.contains("onSaveQueueAsPlaylistClicked("))

        val holderSrc = readSrc("java/com/nexaplay/video/NexaPlaybackEngineHolder.java")
        assertTrue(holderSrc.contains("onServiceSleepTimerExpired("))
        assertTrue(holderSrc.contains("boolean isNightMode"))
        assertTrue(holderSrc.contains("float panX"))
        assertTrue(holderSrc.contains("String activeExternalAudioPath"))

        val fxSrc = readSrc("java/com/nexaplay/video/NexaAudioFxHelper.java")
        assertFalse(fxSrc.contains("void release()"))
    }

    @Test
    fun hudLayoutCustomizerDecoderSheetAndResumeHardening_verified() {
        fun readSrc(rel: String): String = listOf(
            File("src/main/$rel"),
            File("app/src/main/$rel")
        ).first { it.exists() }.readText()

        val playerXml = readSrc("res/layout/activity_player.xml")
        assertTrue(playerXml.contains("android:id=\"@+id/btnDecoderBadgeWrap\""))
        assertTrue(playerXml.contains("android:id=\"@+id/topLeftActionsGroup\""))
        assertTrue(playerXml.contains("android:id=\"@+id/topRightActionsGroup\""))
        assertTrue(playerXml.contains("android:src=\"@drawable/ic_lock_open\""))
        assertTrue(playerXml.contains("android:id=\"@+id/tvCurrentTime\""))
        assertTrue(playerXml.contains("android:id=\"@+id/tvRemainingTime\""))

        val stylesXml = readSrc("res/values/styles.xml")
        assertTrue(stylesXml.contains("<item name=\"bottomSheetDialogTheme\">@style/NexaBottomSheetTheme</item>"))

        val uiHelperSrc = readSrc("java/com/nexaplay/video/UiHelper.java")
        assertTrue(uiHelperSrc.contains("rawLp.height = ViewGroup.LayoutParams.WRAP_CONTENT;"))

        val overlaySrc = readSrc("java/com/nexaplay/video/PlayerOverlayHelper.java")
        assertTrue(overlaySrc.contains("\"HUD\\nLayout\""))
        assertTrue(overlaySrc.contains("showHudLayoutCustomizerSheet"))
        assertTrue(overlaySrc.contains("Auto (Best)"))

        val dialogsSrc = readSrc("java/com/nexaplay/video/PlayerDialogsHelper.java")
        assertTrue(dialogsSrc.contains("showHudLayoutCustomizerSheet"))
        assertTrue(dialogsSrc.contains("\"time_current\""))
        assertTrue(dialogsSrc.contains("\"time_total\""))
        assertTrue(dialogsSrc.contains("\"lock_btn\""))
        assertTrue(dialogsSrc.contains("\"aspect_btn\""))
        assertTrue(dialogsSrc.contains("\"resume_pill\""))

        val playerSrc = readSrc("java/com/nexaplay/video/PlayerActivity.java")
        assertTrue(playerSrc.contains("R.drawable.ic_lock_open"))
        assertTrue(playerSrc.contains("applyHudTransforms()"))
        assertTrue(playerSrc.contains("if (h.attachedCallbacks != holderCallbacks)"))
        assertTrue(playerSrc.contains("boolean ownsHolder = (holder.attachedCallbacks == holderCallbacks);"))
        assertTrue(playerSrc.contains("Boolean.TRUE.equals(isMpvSeeking)"))
        assertTrue(playerSrc.contains("item.duration <= 0L || item.width <= 0 || item.height <= 0"))

        val mainSrc = readSrc("java/com/nexaplay/video/MainActivity.java")
        assertTrue(mainSrc.contains("lastResumeClickElapsedMs"))
    }
}


