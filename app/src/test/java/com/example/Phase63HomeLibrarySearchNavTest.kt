package com.example

import android.app.Application
import android.content.ComponentName
import android.os.Binder
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import com.example.core.LocalSearchEngine
import com.example.domain.model.GamingProfile
import com.example.domain.model.Playlist
import com.example.domain.model.ThemePreference
import com.example.domain.model.Track
import com.example.domain.model.VideoCollection
import com.example.domain.model.VideoItem
import com.example.presentation.LibrarySortOrder
import com.example.presentation.LibrarySourceFilter
import com.example.presentation.MainViewModel
import com.example.service.AuroraPlaybackService
import com.example.ui.adapter.HomeGroupCardAdapter
import com.example.ui.adapter.HomeVideoCardAdapter
import com.example.ui.adapter.LibraryGroupItem
import com.example.ui.adapter.RecentCardAdapter
import com.example.ui.glass.GlassCard
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import kotlin.system.measureNanoTime

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase63HomeLibrarySearchNavTest {

    private lateinit var app: AuroraApplication

    @Before
    fun setup() {
        app = ApplicationProvider.getApplicationContext<Application>() as AuroraApplication
        Shadows.shadowOf(app).setComponentNameAndServiceForBindService(
            ComponentName(app as Application, AuroraPlaybackService::class.java),
            Binder()
        )
        runBlocking {
            app.preferences.setThemePreference(ThemePreference.DARK)
            app.preferences.setGamingProfile(GamingProfile.OFF)
            app.preferences.clearSearchHistory()
            app.preferences.setLibrarySortOrder(LibrarySortOrder.RECENT.name)
            app.preferences.setLibraryAlbumsGrid(true)
            app.preferences.setLibraryArtistsGrid(false)
        }
    }

    private fun makeTrack(
        id: Long,
        title: String,
        artist: String = "Artista $id",
        album: String = "Álbum $id",
        albumId: Long = id,
        durationMs: Long = 180_000L,
        dateAddedSec: Long = id,
        folderPath: String = "/Music/General",
        folderName: String = "General",
        isSaf: Boolean = false
    ) = Track(
        id = id,
        contentUri = "content://media/external/audio/media/$id",
        title = title,
        artist = artist,
        album = album,
        albumId = albumId,
        durationMs = durationMs,
        folderPath = folderPath,
        folderName = folderName,
        genre = "Electronic",
        dateAddedSec = dateAddedSec,
        mimeType = "audio/mpeg",
        sizeBytes = 4_000_000L,
        isSafSource = isSaf
    )

    private fun makeVideo(
        id: Long,
        title: String,
        folderName: String = "Movies"
    ) = VideoItem(
        id = id,
        contentUri = "content://media/external/video/media/$id",
        title = title,
        displayName = "$title.mp4",
        folderPath = "/storage/$folderName",
        folderName = folderName,
        durationMs = 120_000L,
        width = 1920,
        height = 1080,
        sizeBytes = 20_000_000L,
        dateAddedSec = id,
        mimeType = "video/mp4"
    )

    @Test
    fun `repeating home and grid cards decouple from GlassCard with zero elevation`() {
        val themed = ContextThemeWrapper(app, R.style.Theme_AuroraMusic)
        val inflater = LayoutInflater.from(themed)

        val recentCard = inflater.inflate(R.layout.item_recent_card, null, false)
        val homeVideoCard = inflater.inflate(R.layout.item_home_video_card, null, false)
        val groupGridCard = inflater.inflate(R.layout.item_group_grid, null, false)
        val historyRow = inflater.inflate(R.layout.item_search_history, null, false)

        assertFalse("item_recent_card must not inherit GlassCard", recentCard is GlassCard)
        assertFalse("item_home_video_card must not inherit GlassCard", homeVideoCard is GlassCard)
        assertFalse("item_group_grid must not inherit GlassCard", groupGridCard is GlassCard)
        assertFalse("item_search_history must not inherit GlassCard", historyRow is GlassCard)

        assertEquals(0f, recentCard.elevation, 0.01f)
        assertEquals(0f, homeVideoCard.elevation, 0.01f)
        assertEquals(0f, groupGridCard.elevation, 0.01f)
        assertEquals(0f, historyRow.elevation, 0.01f)

        // Ensure adapters safely bind non-GlassCard roots without ClassCastException
        val cache = app.artworkCache
        val track = makeTrack(1L, "Luz Polar")
        val rv = androidx.recyclerview.widget.RecyclerView(themed).apply {
            layoutManager = androidx.recyclerview.widget.LinearLayoutManager(themed)
        }
        val recentAdapter = RecentCardAdapter(cache) { _, _ -> }.apply { submitList(listOf(track)) }
        val rHolder = recentAdapter.onCreateViewHolder(rv, 0)
        recentAdapter.onBindViewHolder(rHolder, 0)

        val groupAdapter = HomeGroupCardAdapter(cache) {}.apply {
            submitList(listOf(LibraryGroupItem("g1", "Luz", "1", R.drawable.ic_album, tracks = listOf(track))))
        }
        val gHolder = groupAdapter.onCreateViewHolder(rv, 0)
        groupAdapter.onBindViewHolder(gHolder, 0)

        val videoAdapter = HomeVideoCardAdapter(cache) { _, _ -> }.apply {
            submitList(listOf(makeVideo(10L, "Concierto Aurora")))
        }
        val vHolder = videoAdapter.onCreateViewHolder(rv, 0)
        videoAdapter.onBindViewHolder(vHolder, 0)

        val homeView = inflater.inflate(R.layout.fragment_home, null, false)
        assertFalse(homeView.findViewById<View>(R.id.btn_home_open_music) is GlassCard)
        assertFalse(homeView.findViewById<View>(R.id.btn_home_open_videos) is GlassCard)
        assertFalse(homeView.findViewById<View>(R.id.btn_home_personalize) is GlassCard)
        assertTrue(homeView.findViewById<View>(R.id.btn_home_open_music) is LinearLayout)
        assertTrue(homeView.findViewById<View>(R.id.home_continue_card) is GlassCard)
        assertNotNull(homeView.findViewById<View>(R.id.home_quick_chips_scroll))
        assertNotNull(homeView.findViewById<View>(R.id.chip_home_songs))
        assertNotNull(homeView.findViewById<View>(R.id.chip_home_albums))
        assertNotNull(homeView.findViewById<View>(R.id.chip_home_artists))
        assertNotNull(homeView.findViewById<View>(R.id.chip_home_folders))
        assertNotNull(homeView.findViewById<View>(R.id.chip_home_playlists))
        assertNotNull(homeView.findViewById<View>(R.id.chip_home_videos))
        assertNotNull(homeView.findViewById<View>(R.id.rv_home_favorites))
    }

    @Test
    fun `homonymous albums with distinct albumIds never collapse in grouping or artist counts`() {
        val tracks = listOf(
            makeTrack(1L, "Intro A", artist = "Banda Norte", album = "Horizonte", albumId = 100L),
            makeTrack(2L, "Tema A", artist = "Banda Norte", album = "Horizonte", albumId = 100L),
            makeTrack(3L, "Intro B", artist = "Banda Norte", album = "Horizonte", albumId = 200L),
            makeTrack(4L, "Intro C", artist = "Solista Sur", album = "Horizonte", albumId = 300L),
            makeTrack(5L, "Sin Meta", artist = "", album = "", albumId = 400L)
        )

        val albums = LocalSearchEngine.groupAlbums(tracks)
        assertEquals(4, albums.size)
        assertEquals(listOf(100L, 200L, 300L, 400L).sorted(), albums.map { it.id }.sorted())
        assertEquals(2, albums.first { it.id == 100L }.tracks.size)
        assertEquals(1, albums.first { it.id == 200L }.tracks.size)
        assertEquals("Álbum desconocido", albums.first { it.id == 400L }.name)
        assertEquals("Artista desconocido", albums.first { it.id == 400L }.artist)

        val artists = LocalSearchEngine.groupArtists(tracks)
        val bandaNorte = artists.first { it.name == "Banda Norte" }
        assertEquals("Same artist with two homonymous albumIds must report 2 albums", 2, bandaNorte.albumCount)
        assertEquals(3, bandaNorte.tracks.size)
    }

    @Test
    fun `search engine handles accents, partial, case, exact prioritization, and folders`() {
        val tracks = listOf(
            makeTrack(1L, "Mi canción favorita", artist = "Los Niños", album = "España", albumId = 1L),
            makeTrack(2L, "Canción", artist = "Ana", album = "Acústico", albumId = 2L),
            makeTrack(3L, "Canción del alba", artist = "Carlos", album = "Mañana", albumId = 3L),
            makeTrack(4L, "Otro tema", artist = "Canción", album = "Jazz", albumId = 4L, folderPath = "/Music/Canción", folderName = "Canción")
        )
        val videos = listOf(makeVideo(10L, "Canción en vivo", folderName = "Conciertos"))
        val playlists = listOf(Playlist(id = 7L, name = "Canción para viajar", createdAtMs = 1L, tracks = tracks))
        val vcols = listOf(VideoCollection(id = 9L, name = "Canción acústica HD", createdAtMs = 1L, videos = videos))

        val results = LocalSearchEngine.search(
            query = "cancion",
            tracks = tracks,
            videos = videos,
            artists = LocalSearchEngine.groupArtists(tracks),
            albums = LocalSearchEngine.groupAlbums(tracks),
            folders = LocalSearchEngine.groupFolders(tracks),
            playlists = playlists,
            videoCollections = vcols
        )

        assertEquals(4, results.totalTracks)
        assertEquals("Exact title match must rank first", "Canción", results.tracks.first().title)
        assertEquals("Prefix title match must rank second", "Canción del alba", results.tracks[1].title)
        assertEquals(1, results.totalVideos)
        assertEquals(1, results.totalArtists)
        assertEquals(1, results.totalFolders)
        assertEquals(1, results.totalPlaylists)
        assertEquals(1, results.totalVideoCollections)

        // Accent + case folding for ñ/Ñ
        val ninoRes = LocalSearchEngine.search(
            query = "NINO",
            tracks = tracks,
            videos = emptyList(),
            artists = LocalSearchEngine.groupArtists(tracks),
            albums = LocalSearchEngine.groupAlbums(tracks),
            folders = LocalSearchEngine.groupFolders(tracks),
            playlists = emptyList(),
            videoCollections = emptyList()
        )
        assertEquals(1, ninoRes.totalTracks)
        assertEquals(1L, ninoRes.tracks.first().id)

        // Empty query returns empty SearchResults
        val emptyRes = LocalSearchEngine.search(
            query = "   ",
            tracks = tracks,
            videos = videos,
            artists = emptyList(),
            albums = emptyList(),
            folders = emptyList(),
            playlists = emptyList(),
            videoCollections = emptyList()
        )
        assertTrue(emptyRes.isEmpty)
    }

    @Test
    fun `search history enforces dedupe, newest-first ordering, max 15 cap, single delete and clear`() {
        var history = emptyList<String>()
        for (i in 1..18) {
            history = LocalSearchEngine.mergeSearchHistory(history, "búsqueda $i")
        }
        assertEquals(15, history.size)
        assertEquals("búsqueda 18", history.first())
        assertEquals("búsqueda 4", history.last())

        // Duplicate with different case & accent moves to front without growing size
        history = LocalSearchEngine.mergeSearchHistory(history, "BUSQUEDA 10")
        assertEquals(15, history.size)
        assertEquals("BUSQUEDA 10", history.first())
        assertEquals(1, history.count { LocalSearchEngine.normalize(it) == "busqueda 10" })

        // Individual remove
        history = LocalSearchEngine.removeFromSearchHistory(history, "busqueda 18")
        assertEquals(14, history.size)

        // DataStore persistence
        runBlocking {
            app.preferences.addSearchHistory("Canción Polar")
            app.preferences.addSearchHistory("cancion polar")
            app.preferences.addSearchHistory("Synthwave")
            val snap = app.preferences.getSnapshot()
            assertEquals(listOf("Synthwave", "cancion polar"), snap.searchHistory)

            app.preferences.removeSearchHistoryItem("cancion polar")
            assertEquals(listOf("Synthwave"), app.preferences.getSnapshot().searchHistory)

            app.preferences.clearSearchHistory()
            assertTrue(app.preferences.getSnapshot().searchHistory.isEmpty())
        }
    }

    @Test
    fun `library sort orders and source filters work deterministically and persist in DataStore`() {
        val vm = MainViewModel(app)
        val t1 = makeTrack(1L, "Zorro", artist = "Beta", album = "Uno", albumId = 1L, durationMs = 100_000L, dateAddedSec = 10L, isSaf = false)
        val t2 = makeTrack(2L, "Árbol", artist = "Alfa", album = "Dos", albumId = 2L, durationMs = 300_000L, dateAddedSec = 30L, isSaf = true)
        val t3 = makeTrack(3L, "Brisa", artist = "Gamma", album = "Tres", albumId = 3L, durationMs = 200_000L, dateAddedSec = 20L, isSaf = false)
        val all = listOf(t1, t2, t3)

        assertEquals(listOf(2L, 3L, 1L), vm.applyLibraryTransform(all, LibrarySortOrder.RECENT).map { it.id })
        assertEquals(listOf(2L, 3L, 1L), vm.applyLibraryTransform(all, LibrarySortOrder.TITLE_ASC).map { it.id })
        assertEquals(listOf(1L, 3L, 2L), vm.applyLibraryTransform(all, LibrarySortOrder.TITLE_DESC).map { it.id })
        assertEquals(listOf(2L, 1L, 3L), vm.applyLibraryTransform(all, LibrarySortOrder.ARTIST_ASC).map { it.id })
        assertEquals(listOf(2L, 3L, 1L), vm.applyLibraryTransform(all, LibrarySortOrder.DURATION_DESC).map { it.id })
        assertEquals(
            listOf(3L, 1L, 2L),
            vm.applyLibraryTransform(all, LibrarySortOrder.RECENT_PLAYED, recentOrder = listOf(t3, t1)).map { it.id }
        )
        assertEquals(listOf(2L), vm.applyLibraryTransform(all, sourceFilter = LibrarySourceFilter.SAF).map { it.id })
        assertEquals(listOf(3L, 1L), vm.applyLibraryTransform(all, sourceFilter = LibrarySourceFilter.MEDIASTORE).map { it.id })
        assertEquals(listOf(2L), vm.applyLibraryTransform(all, query = "arbol").map { it.id })

        runBlocking {
            app.preferences.setLibrarySortOrder(LibrarySortOrder.TITLE_DESC.name)
            app.preferences.setLibraryAlbumsGrid(false)
            app.preferences.setLibraryArtistsGrid(true)
            val snap = app.preferences.getSnapshot()
            assertEquals("TITLE_DESC", snap.librarySortOrder)
            assertFalse(snap.libraryAlbumsGrid)
            assertTrue(snap.libraryArtistsGrid)
        }
    }

    @Test
    fun `synthetic large library search benchmark (100, 1k, 5k, 10k tracks - JVM only)`() {
        val sizes = listOf(100, 1_000, 5_000, 10_000)
        for (size in sizes) {
            val tracks = List(size) { idx ->
                val n = idx + 1L
                val special = if (idx == size / 2) "Canción Épica Aurora" else "Pista Synthwave $n"
                makeTrack(
                    id = n,
                    title = special,
                    artist = "Artista ${idx % 80}",
                    album = "Álbum ${idx % 120}",
                    albumId = (idx % 120).toLong(),
                    folderPath = "/Music/Carpeta${idx % 20}",
                    folderName = "Carpeta${idx % 20}"
                )
            }
            val artists = LocalSearchEngine.groupArtists(tracks)
            val albums = LocalSearchEngine.groupAlbums(tracks)
            val folders = LocalSearchEngine.groupFolders(tracks)

            val elapsedNs = measureNanoTime {
                val res = LocalSearchEngine.search(
                    query = "cancion epica",
                    tracks = tracks,
                    videos = emptyList(),
                    artists = artists,
                    albums = albums,
                    folders = folders,
                    playlists = emptyList(),
                    videoCollections = emptyList()
                )
                assertEquals(1, res.totalTracks)
            }
            val elapsedMs = elapsedNs / 1_000_000.0
            println("PHASE63_SYNTHETIC_SEARCH_BENCH size=$size elapsed_ms=${"%.2f".format(elapsedMs)}")
            assertTrue("Synthetic search at $size tracks took too long: ${elapsedMs}ms", elapsedMs < 2_000.0)
        }
    }

    @Test
    fun `navigation tabs, search history panel, view toggle and activity recreation stay consistent`() {
        runBlocking {
            app.preferences.addSearchHistory("aurora")
            app.preferences.setGamingProfile(GamingProfile.EXTREME)
        }
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        ShadowLooper.idleMainLooper()

        // Honest Home empty state hides continue listening card
        val homeView = activity.supportFragmentManager.findFragmentByTag("HOME")!!.requireView()
        assertEquals(View.GONE, homeView.findViewById<View>(R.id.home_continue_card).visibility)
        assertEquals(View.GONE, homeView.findViewById<View>(R.id.home_quick_chips_scroll).visibility)

        // Library albums tab shows view toggle button
        activity.findViewById<View>(R.id.nav_library).performClick()
        ShadowLooper.idleMainLooper()
        val libView = activity.supportFragmentManager.findFragmentByTag("LIBRARY")!!.requireView()
        val viewToggle = libView.findViewById<View>(R.id.btn_library_view_toggle)
        assertEquals(View.GONE, viewToggle.visibility)
        libView.findViewById<View>(R.id.tab_albums).performClick()
        ShadowLooper.idleMainLooper()
        assertEquals(View.VISIBLE, viewToggle.visibility)
        viewToggle.performClick()
        ShadowLooper.idleMainLooper()

        // Search tab shows Folders chip and local Search History panel when query blank
        activity.findViewById<View>(R.id.nav_search).performClick()
        ShadowLooper.idleMainLooper()
        val searchView = activity.supportFragmentManager.findFragmentByTag("SEARCH")!!.requireView()
        assertNotNull(searchView.findViewById<View>(R.id.chip_search_folders))
        assertEquals(View.VISIBLE, searchView.findViewById<View>(R.id.search_history_section).visibility)
        searchView.findViewById<View>(R.id.btn_search_history_clear).performClick()
        ShadowLooper.idleMainLooper()
        assertEquals(View.GONE, searchView.findViewById<View>(R.id.search_history_section).visibility)
        assertEquals("", searchView.findViewById<EditText>(R.id.search_edit_text).text.toString())

        // Recreate Activity cleanly
        controller.recreate()
        ShadowLooper.idleMainLooper()
        assertNotNull(controller.get().findViewById<View>(R.id.nav_home))
        assertNotNull(controller.get().findViewById<TextView>(R.id.mini_title))
        controller.pause().stop().destroy()
    }
}
