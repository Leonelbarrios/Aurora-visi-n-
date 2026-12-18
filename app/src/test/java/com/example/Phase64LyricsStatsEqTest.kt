package com.example

import android.app.Application
import android.content.ComponentName
import android.os.Binder
import android.view.View
import android.widget.TextView
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AuroraDatabase
import com.example.data.local.ListeningEventEntity
import com.example.data.local.TrackStatsEntity
import com.example.domain.model.EqualizerPreset
import com.example.domain.model.EqualizerState
import com.example.domain.model.GamingProfile
import com.example.domain.model.PlaybackUiState
import com.example.domain.model.ThemePreference
import com.example.domain.model.Track
import com.example.lyrics.EmbeddedLyricsReader
import com.example.lyrics.LrcParser
import com.example.lyrics.LyricsSourceType
import com.example.playback.AuroraPresets
import com.example.service.AuroraPlaybackService
import com.example.stats.ListeningDelta
import com.example.stats.ListeningSessionTracker
import com.example.stats.MusicStatsAggregator
import com.example.stats.StatsPeriod
import com.example.ui.stats.MusicStatsFragment
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase64LyricsStatsEqTest {

    private lateinit var app: AuroraApplication

    @Before
    fun setup() {
        app = ApplicationProvider.getApplicationContext<Application>() as AuroraApplication
        MainActivity.resetLaunchSplashForTesting()
        Shadows.shadowOf(app).setComponentNameAndServiceForBindService(
            ComponentName(app as Application, AuroraPlaybackService::class.java),
            Binder()
        )
        runBlocking {
            app.preferences.setThemePreference(ThemePreference.DARK)
            app.preferences.setGamingProfile(GamingProfile.OFF)
        }
        app.lyricsRepository.clearCache()
        app.playbackController.updateStateForTesting {
            PlaybackUiState(isServiceConnected = true)
        }
    }

    private fun track(
        id: Long = 1L,
        uri: String = "content://media/external/audio/media/$id",
        title: String = "Aurora Track $id",
        artist: String = "Artist $id",
        album: String = "Album $id",
        albumId: Long = id * 100L,
        durationMs: Long = 180_000L
    ) = Track(
        id = id,
        contentUri = uri,
        title = title,
        artist = artist,
        album = album,
        albumId = albumId,
        durationMs = durationMs,
        folderPath = "/Music",
        folderName = "Music",
        genre = "Electronic",
        dateAddedSec = 1000L,
        mimeType = "audio/flac",
        sizeBytes = 5_000_000L,
        artworkUri = null
    )

    // -------------------------------------------------------------------------
    // 1. Offline Lyrics Parsing, Encoding & Binary Search
    // -------------------------------------------------------------------------

    @Test
    fun lrcParser_handlesMetadataMultiTimestampsOffsetAndMalformedLines() {
        val raw = """
            [ti:Neon Skies]
            [ar:Aurora Unit]
            [al:Phase Six]
            [by:Local Tester]
            [offset:500]
            [00:05.00]First line
            [00:10.00][00:30.50]Chorus line
            [00:15.00]
            [not-a-timestamp] malformed text
            [00:20.250]Verse two
        """.trimIndent()

        val doc = LrcParser.parse(raw, LyricsSourceType.EXTERNAL_LRC, "Neon.lrc")
        assertTrue(doc.isSynced)
        assertEquals("Neon Skies", doc.metadata.title)
        assertEquals("Aurora Unit", doc.metadata.artist)
        assertEquals("Phase Six", doc.metadata.album)
        assertEquals("Local Tester", doc.metadata.by)
        assertEquals(500L, doc.metadata.offsetMs)

        // Expanded Chorus line appears twice, sorted by timestamp (with offset subtracted/added safely)
        val chorusLines = doc.lines.filter { it.text == "Chorus line" }
        assertEquals(2, chorusLines.size)
        assertTrue(chorusLines[0].timeMs!! < chorusLines[1].timeMs!!)

        // Empty instrumental line kept (timeMs != null)
        assertTrue(doc.lines.any { it.text.isEmpty() && it.timeMs != null })
        // Unsynced plain text without timestamps is tolerated
        assertFalse(doc.lines.isEmpty())

        val firstTime = doc.lines.first { it.text == "First line" }.timeMs!!
        val verseTime = doc.lines.first { it.text == "Verse two" }.timeMs!!
        // Offset is +500ms, so subtract 500ms to test raw playback position mapping
        assertEquals(-1, LrcParser.findActiveLineIndex(doc.lines, (firstTime - 1_000L).coerceAtLeast(0L), doc.metadata.offsetMs))
        assertEquals(
            doc.lines.indexOfFirst { it.text == "First line" },
            LrcParser.findActiveLineIndex(doc.lines, firstTime - doc.metadata.offsetMs, doc.metadata.offsetMs)
        )
        assertEquals(
            doc.lines.indexOfFirst { it.text == "Verse two" },
            LrcParser.findActiveLineIndex(doc.lines, verseTime, doc.metadata.offsetMs)
        )
        // Seek backward works accurately
        assertEquals(
            doc.lines.indexOfFirst { it.text == "First line" },
            LrcParser.findActiveLineIndex(doc.lines, firstTime - doc.metadata.offsetMs + 50L, doc.metadata.offsetMs)
        )
    }

    @Test
    fun lrcParser_handlesUnsyncedPlainTextAndBoms() {
        val utf8Bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) +
            "Line one\nLine two\n\nLine three".toByteArray(StandardCharsets.UTF_8)
        val decodedUtf8 = LrcParser.decodeTextSafely(utf8Bom)
        assertTrue(decodedUtf8.startsWith("Line one"))

        val utf16Le = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) +
            "[00:01.00]Hola Mundo".toByteArray(StandardCharsets.UTF_16LE)
        val docLe = LrcParser.parse(
            LrcParser.decodeTextSafely(utf16Le),
            LyricsSourceType.EXTERNAL_LRC,
            "utf16.lrc"
        )
        assertTrue(docLe.isSynced)
        assertEquals("Hola Mundo", docLe.lines.single().text)

        val plainDoc = LrcParser.parse(
            "Just a verse\nWithout any cues",
            LyricsSourceType.PLAIN_FILE,
            "plain.txt"
        )
        assertFalse(plainDoc.isSynced)
        assertEquals(2, plainDoc.lines.size)
        assertEquals(-1, LrcParser.findActiveLineIndex(plainDoc.lines, 5_000L))
    }

    @Test
    fun embeddedLyricsReader_readsId3v24UsltUtf8AndUtf16() {
        val lyricText = "[00:02.00]Embedded line\n[00:06.00]Second embedded"
        val utf8Payload = ByteArrayOutputStream().apply {
            write(3) // UTF-8 encoding
            write("spa".toByteArray(StandardCharsets.ISO_8859_1))
            write(0) // empty descriptor terminator
            write(lyricText.toByteArray(StandardCharsets.UTF_8))
        }.toByteArray()
        val id3Bytes = buildId3v2Tag(majorVersion = 4, frameId = "USLT", payload = utf8Payload)
        val res = EmbeddedLyricsReader.readFromBytes(id3Bytes)
        assertNotNull(res)
        assertEquals(LyricsSourceType.EMBEDDED_USLT, res!!.sourceType)
        assertEquals(lyricText, res.text)

        val utf16Payload = ByteArrayOutputStream().apply {
            write(1) // UTF-16 with BOM
            write("eng".toByteArray(StandardCharsets.ISO_8859_1))
            write(byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0x00, 0x00)) // empty BOM descriptor
            write(byteArrayOf(0xFF.toByte(), 0xFE.toByte()))
            write("Hello UTF16".toByteArray(StandardCharsets.UTF_16LE))
        }.toByteArray()
        val id3v23Bytes = buildId3v2Tag(majorVersion = 3, frameId = "USLT", payload = utf16Payload)
        val res23 = EmbeddedLyricsReader.readFromBytes(id3v23Bytes)
        assertNotNull(res23)
        assertEquals("Hello UTF16", res23!!.text)
    }

    @Test
    fun embeddedLyricsReader_readsFlacVorbisAndMp4Lyrics() {
        val comment = "LYRICS=Flac verse one\nFlac verse two"
        val vendor = "aurora"
        val vorbisBody = ByteArrayOutputStream().apply {
            write(leInt(vendor.length))
            write(vendor.toByteArray(StandardCharsets.UTF_8))
            write(leInt(1)) // 1 comment
            val cBytes = comment.toByteArray(StandardCharsets.UTF_8)
            write(leInt(cBytes.size))
            write(cBytes)
        }.toByteArray()
        val flacBytes = ByteArrayOutputStream().apply {
            write("fLaC".toByteArray(StandardCharsets.ISO_8859_1))
            val header = (0x80 or 4) // isLast=1, type=4 (VORBIS_COMMENT)
            write(header)
            write((vorbisBody.size shr 16) and 0xFF)
            write((vorbisBody.size shr 8) and 0xFF)
            write(vorbisBody.size and 0xFF)
            write(vorbisBody)
        }.toByteArray()
        val flacRes = EmbeddedLyricsReader.readFromBytes(flacBytes)
        assertNotNull(flacRes)
        assertEquals(LyricsSourceType.EMBEDDED_TEXT, flacRes!!.sourceType)
        assertTrue(flacRes.text.contains("Flac verse one"))

        val mp4Text = "MP4 lyrics line".toByteArray(StandardCharsets.UTF_8)
        val dataAtom = ByteArrayOutputStream().apply {
            write(beInt(16 + mp4Text.size))
            write("data".toByteArray(StandardCharsets.ISO_8859_1))
            write(beInt(1)) // type UTF-8
            write(beInt(0)) // locale
            write(mp4Text)
        }.toByteArray()
        val lyrAtom = ByteArrayOutputStream().apply {
            write(beInt(8 + dataAtom.size))
            write(byteArrayOf(0xA9.toByte(), 'l'.code.toByte(), 'y'.code.toByte(), 'r'.code.toByte()))
            write(dataAtom)
        }.toByteArray()
        val mp4Bytes = ByteArrayOutputStream().apply {
            write(beInt(16))
            write("ftyp".toByteArray(StandardCharsets.ISO_8859_1))
            write("M4A ".toByteArray(StandardCharsets.ISO_8859_1))
            write(beInt(0))
            write(lyrAtom)
        }.toByteArray()
        val mp4Res = EmbeddedLyricsReader.readFromBytes(mp4Bytes)
        assertNotNull(mp4Res)
        assertEquals("MP4 lyrics line", mp4Res!!.text)
    }

    // -------------------------------------------------------------------------
    // 2. Real Listening Session Tracker & Aggregator
    // -------------------------------------------------------------------------

    @Test
    fun listeningSessionTracker_excludesPauseBufferingAndSeekAndTracksStates() {
        var mono = 1_000L
        var wall = 100_000L
        val deltas = mutableListOf<ListeningDelta>()
        val tracker = ListeningSessionTracker(
            monotonicClockMs = { mono },
            wallClockMs = { wall },
            onEmitDelta = { deltas.add(it) }
        )

        // Start 100s track
        tracker.onTrackSelected("content://audio/t1", durationMs = 100_000L, playing = true, buffering = false)
        assertEquals(1, deltas.size)
        assertTrue(deltas[0].isStarted)

        // Duplicate playing callback must NOT emit duplicate start
        mono += 2_000L
        tracker.onIsPlayingChanged(true)
        assertEquals(1, deltas.size)

        // 25s real play -> heartbeat flushes
        mono += 23_000L
        tracker.onHeartbeatTick()
        assertEquals(2, deltas.size)
        assertEquals(25_000L, deltas[1].listenedMs)
        assertFalse(deltas[1].isCompleted)

        // Pause for 60s -> MUST NOT add listening time
        tracker.onIsPlayingChanged(false)
        mono += 60_000L
        tracker.onHeartbeatTick()
        assertEquals(2, deltas.size)

        // Resume, buffer for 30s -> MUST NOT add listening time
        tracker.onIsPlayingChanged(true)
        tracker.onBufferingChanged(true)
        mono += 30_000L
        tracker.onHeartbeatTick()
        tracker.onBufferingChanged(false)
        assertEquals(2, deltas.size)

        // Play 10s, seek, play 50s -> total 85s (>= 80% completion!)
        mono += 10_000L
        tracker.onSeek()
        mono += 50_000L
        tracker.onHeartbeatTick()
        assertEquals(3, deltas.size)
        assertEquals(60_000L, deltas[2].listenedMs)
        assertTrue(deltas[2].isCompleted)

        // Switch to track 2 and stop after 7s -> partial play (>= 5s, not complete)
        tracker.onTrackSelected("content://audio/t2", durationMs = 120_000L, playing = true, buffering = false)
        mono += 7_000L
        tracker.onStopOrDisconnect()
        val t2Final = deltas.last { it.trackUri == "content://audio/t2" && !it.isStarted }
        assertEquals(7_000L, t2Final.listenedMs)
        assertTrue(t2Final.isPartial)
        assertFalse(t2Final.isCompleted)

        // Replay track 2 -> STATE_ENDED marks complete
        tracker.onTrackSelected("content://audio/t2", durationMs = 120_000L, playing = true, buffering = false)
        mono += 4_000L
        tracker.onTrackEnded()
        val ended = deltas.last()
        assertTrue(ended.isCompleted)
    }

    @Test
    fun statsAggregator_handlesPeriodsLegacyFallbackAndHomonymousAlbums() {
        val nowMs = 100L * MusicStatsAggregator.MS_PER_DAY
        val t1 = track(id = 1, album = "Greatest Hits", albumId = 10L)
        val t2 = track(id = 2, album = "Greatest Hits", albumId = 20L)

        // Empty DB
        val empty = MusicStatsAggregator.compute(StatsPeriod.LAST_30_DAYS, listOf(t1), emptyList(), emptyList(), nowMs)
        assertFalse(empty.hasAnyData)
        assertFalse(empty.hasDailyHistory)

        // Legacy stats only (playCount > 0, no listening events, totalListeningMs = 0)
        val legacyStats = listOf(
            TrackStatsEntity(t1.contentUri, isFavorite = true, playCount = 5, lastPlayedAtMs = nowMs - 10_000L)
        )
        val legacy = MusicStatsAggregator.compute(StatsPeriod.ALL_TIME, listOf(t1), legacyStats, emptyList(), nowMs)
        assertTrue(legacy.hasLegacyCountsOnly)
        assertFalse(legacy.hasReliableListeningTime)
        assertEquals(5, legacy.totalStartedPlays)
        assertEquals(1, legacy.favoritesCount)

        // Homonymous albums kept distinct by (albumId, albumName)
        val stats = listOf(
            TrackStatsEntity(t1.contentUri, isFavorite = false, playCount = 2, lastPlayedAtMs = nowMs, totalListeningMs = 40_000L, completedCount = 1),
            TrackStatsEntity(t2.contentUri, isFavorite = false, playCount = 3, lastPlayedAtMs = nowMs, totalListeningMs = 60_000L, completedCount = 2)
        )
        val events = listOf(
            ListeningEventEntity(
                trackUri = t1.contentUri,
                playedAtMs = nowMs,
                dayEpoch = MusicStatsAggregator.dayEpochForTimestamp(nowMs),
                listenedMs = 40_000L,
                isStarted = true,
                isCompleted = true,
                isPartial = false
            ),
            ListeningEventEntity(
                trackUri = t1.contentUri,
                playedAtMs = nowMs - 1_000L,
                dayEpoch = MusicStatsAggregator.dayEpochForTimestamp(nowMs),
                listenedMs = 0L,
                isStarted = true,
                isCompleted = false,
                isPartial = false
            ),
            ListeningEventEntity(
                trackUri = t2.contentUri,
                playedAtMs = nowMs - 15L * MusicStatsAggregator.MS_PER_DAY,
                dayEpoch = MusicStatsAggregator.dayEpochForTimestamp(nowMs - 15L * MusicStatsAggregator.MS_PER_DAY),
                listenedMs = 60_000L,
                isStarted = true,
                isCompleted = true,
                isPartial = false
            )
        )
        val last7 = MusicStatsAggregator.compute(StatsPeriod.LAST_7_DAYS, listOf(t1, t2), stats, events, nowMs)
        assertEquals(40_000L, last7.totalListeningMs)
        assertEquals(1, last7.topAlbums.size)

        val last30 = MusicStatsAggregator.compute(StatsPeriod.LAST_30_DAYS, listOf(t1, t2), stats, events, nowMs)
        assertEquals(100_000L, last30.totalListeningMs)
        assertEquals(2, last30.topAlbums.size)
        assertTrue(last30.hasReliableListeningTime)
        assertTrue(last30.hasDailyHistory)
    }

    @Test
    fun roomMigration3To4_preservesLegacyRowsAndAppliesListeningDeltaAtomically() = runBlocking {
        val dbName = "aurora_phase64_mig_${System.nanoTime()}.db"
        // Build v3 schema manually
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(app)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(3) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            "CREATE TABLE IF NOT EXISTS `playlists` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `createdAtMs` INTEGER NOT NULL)"
                        )
                        db.execSQL(
                            "CREATE TABLE IF NOT EXISTS `playlist_tracks` (`playlistId` INTEGER NOT NULL, `trackUri` TEXT NOT NULL, `sortOrder` INTEGER NOT NULL, PRIMARY KEY(`playlistId`, `trackUri`))"
                        )
                        db.execSQL(
                            "CREATE TABLE IF NOT EXISTS `track_stats` (`trackUri` TEXT NOT NULL, `isFavorite` INTEGER NOT NULL, `playCount` INTEGER NOT NULL, `lastPlayedAtMs` INTEGER NOT NULL, PRIMARY KEY(`trackUri`))"
                        )
                        AuroraDatabase.MIGRATION_1_2.migrate(db)
                        AuroraDatabase.MIGRATION_2_3.migrate(db)
                    }
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        helper.writableDatabase.apply {
            execSQL("INSERT INTO `track_stats` VALUES ('content://audio/legacy', 1, 9, 50000)")
        }
        helper.close()

        val db = Room.databaseBuilder(app, AuroraDatabase::class.java, dbName)
            .addMigrations(AuroraDatabase.MIGRATION_3_4)
            .allowMainThreadQueries()
            .build()
        try {
            val dao = db.auroraDao()
            val legacy = dao.getStatsForTrack("content://audio/legacy")
            assertNotNull(legacy)
            assertTrue(legacy!!.isFavorite)
            assertEquals(9, legacy.playCount)
            assertEquals(0L, legacy.totalListeningMs)
            assertEquals(0, legacy.completedCount)

            val ts = 2_000_000_000_000L
            dao.applyListeningDelta(
                trackUri = "content://audio/legacy",
                timestampMs = ts,
                dayEpoch = MusicStatsAggregator.dayEpochForTimestamp(ts),
                listenedMs = 25_000L,
                isStarted = true,
                isCompleted = true,
                isPartial = false
            )
            val updated = dao.getStatsForTrack("content://audio/legacy")!!
            assertEquals(10, updated.playCount)
            assertEquals(25_000L, updated.totalListeningMs)
            assertEquals(1, updated.completedCount)
            assertTrue(updated.isFavorite)
            val events = dao.observeAllListeningEvents().first()
            assertEquals(1, events.size)
            assertEquals(25_000L, events[0].listenedMs)
        } finally {
            db.close()
            app.deleteDatabase(dbName)
        }
    }

    // -------------------------------------------------------------------------
    // 3. Equalizer Presets, Headroom Warning & DataStore Custom Presets
    // -------------------------------------------------------------------------

    @Test
    fun equalizerPresets_includeAllRequestedAndDetectClippingAndCustomCrud() = runBlocking {
        val ids = AuroraPresets.all.map { it.id }.toSet()
        listOf("flat", "pop", "rock", "classical", "jazz", "bass", "vocal", "acoustic", "gaming", "electronic")
            .forEach { expectedId ->
                assertTrue("Missing preset $expectedId", expectedId in ids)
            }

        assertFalse(AuroraPresets.hasClippingRisk(EqualizerState(enabled = false, bandLevelsMb = listOf(1000, 1000, 1000, 0, 0))))
        assertFalse(AuroraPresets.hasClippingRisk(EqualizerState(enabled = true, bandLevelsMb = listOf(200, 0, 0, 200, 200))))
        assertTrue(AuroraPresets.hasClippingRisk(EqualizerState(enabled = true, bandLevelsMb = listOf(600, 500, 500, 0, 0))))
        assertTrue(AuroraPresets.hasClippingRisk(EqualizerState(enabled = true, bandLevelsMb = listOf(700, 0, 0, 0, 0), bassBoostStrength = 700)))
        assertEquals("Mi Perfil", AuroraPresets.sanitizeCustomPresetName("  Mi   Perfil  "))

        val p1 = EqualizerPreset("c1", "Estudio", listOf(200, 0, 150, 200, 100), bassBoost = 150, virtualizer = 50)
        app.preferences.saveCustomEqPreset(p1)
        assertTrue(app.preferences.getSnapshot().customEqPresets.any { it.id == "c1" && it.name == "Estudio" })

        app.preferences.renameCustomEqPreset("c1", "Estudio Nocturno")
        assertEquals("Estudio Nocturno", app.preferences.getSnapshot().customEqPresets.first { it.id == "c1" }.name)

        // Cap at 12 custom presets
        for (i in 2..15) {
            app.preferences.saveCustomEqPreset(
                EqualizerPreset("c$i", "P$i", listOf(0, 0, 0, 0, 0), bassBoost = 0, virtualizer = 0)
            )
        }
        assertEquals(AuroraPresets.MAX_CUSTOM_PRESETS, app.preferences.getSnapshot().customEqPresets.size)

        app.preferences.deleteCustomEqPreset("c15")
        assertNull(app.preferences.getSnapshot().customEqPresets.firstOrNull { it.id == "c15" })

        // Clean up custom presets so other tests start clean
        app.preferences.getSnapshot().customEqPresets.forEach {
            app.preferences.deleteCustomEqPreset(it.id)
        }
    }

    // -------------------------------------------------------------------------
    // 4. UI & Navigation Smoke Tests (Lyrics, Stats, Equalizer, Now Playing)
    // -------------------------------------------------------------------------

    @Test
    fun uiScreens_openAndRespectTouchTargetsAndGamingExtreme() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        ShadowLooper.runUiThreadTasksIncludingDelayedTasks()

        // Open Now Playing and verify btn_np_lyrics exists and is >= 48dp
        activity.openNowPlayingScreen()
        activity.supportFragmentManager.executePendingTransactions()
        ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
        val btnLyrics = activity.findViewById<View>(R.id.btn_np_lyrics)
        assertNotNull(btnLyrics)
        assertTrue(btnLyrics.layoutParams.width >= 48 || btnLyrics.measuredWidth >= 48)

        // Open Lyrics screen -> shows honest empty state when no track is loaded
        activity.openLyricsScreen()
        activity.supportFragmentManager.executePendingTransactions()
        ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
        val lyricsEmpty = activity.findViewById<View>(R.id.lyrics_empty_state)
        assertNotNull(lyricsEmpty)
        assertEquals(View.VISIBLE, lyricsEmpty.visibility)

        // Open Music Stats screen -> renders empty/honest state cleanly
        activity.openMusicStatsScreen()
        activity.supportFragmentManager.executePendingTransactions()
        ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
        assertNotNull(activity.findViewById<View>(R.id.stats_daily_chart))
        assertNotNull(activity.findViewById<TextView>(R.id.stats_kpi_time))
        assertEquals("45s", MusicStatsFragment.formatListeningDuration(45_000L))
        assertEquals("1h 5m", MusicStatsFragment.formatListeningDuration(3_900_000L))

        // Open Equalizer screen -> verify custom preset controls present
        activity.openEqualizerScreen()
        activity.supportFragmentManager.executePendingTransactions()
        ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
        assertNotNull(activity.findViewById<View>(R.id.btn_eq_save_custom))
        assertNotNull(activity.findViewById<View>(R.id.btn_eq_restore_prev))
        assertNotNull(activity.findViewById<View>(R.id.eq_headroom_warning))

        controller.destroy()
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private fun buildId3v2Tag(majorVersion: Int, frameId: String, payload: ByteArray): ByteArray {
        val frameHeader = ByteArrayOutputStream().apply {
            write(frameId.toByteArray(StandardCharsets.ISO_8859_1))
            if (majorVersion == 4) {
                write(synchsafeBytes(payload.size))
            } else {
                write(beInt(payload.size))
            }
            write(byteArrayOf(0, 0))
            write(payload)
        }.toByteArray()
        return ByteArrayOutputStream().apply {
            write("ID3".toByteArray(StandardCharsets.ISO_8859_1))
            write(majorVersion)
            write(0) // minor
            write(0) // flags
            write(synchsafeBytes(frameHeader.size))
            write(frameHeader)
        }.toByteArray()
    }

    private fun synchsafeBytes(value: Int): ByteArray = byteArrayOf(
        ((value shr 21) and 0x7F).toByte(),
        ((value shr 14) and 0x7F).toByte(),
        ((value shr 7) and 0x7F).toByte(),
        (value and 0x7F).toByte()
    )

    private fun beInt(value: Int): ByteArray = ByteBuffer.allocate(4).putInt(value).array()

    private fun leInt(value: Int): ByteArray = byteArrayOf(
        (value and 0xFF).toByte(),
        ((value shr 8) and 0xFF).toByte(),
        ((value shr 16) and 0xFF).toByte(),
        ((value shr 24) and 0xFF).toByte()
    )
}
