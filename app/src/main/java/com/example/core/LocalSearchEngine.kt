package com.example.core

import com.example.domain.model.AlbumGroup
import com.example.domain.model.ArtistGroup
import com.example.domain.model.FolderGroup
import com.example.domain.model.Playlist
import com.example.domain.model.Track
import com.example.domain.model.VideoCollection
import com.example.domain.model.VideoItem
import com.example.presentation.SearchResults
import java.text.Normalizer
import java.util.Locale

/**
 * Pure, offline local search and grouping engine optimized for low-RAM devices.
 * Performs accent-insensitive and case-insensitive matching with relevance ranking
 * and bounded category caps to keep RecyclerView diffs light on large libraries.
 */
object LocalSearchEngine {

    const val DEFAULT_MAX_HISTORY = 15
    const val DEFAULT_ALL_CATEGORY_CAP = 25
    const val DEFAULT_FILTERED_CAP = 200

    private val DIACRITICS_REGEX = Regex("\\p{InCombiningDiacriticalMarks}+")

    /**
     * Normalizes text for accent-insensitive, case-insensitive local matching.
     * Uses an ASCII fast-path to avoid Normalizer allocations on low-end CPUs.
     */
    fun normalize(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        var needsNfd = false
        for (i in 0 until trimmed.length) {
            if (trimmed[i].code >= 128) {
                needsNfd = true
                break
            }
        }
        val folded = if (needsNfd) {
            val nfd = Normalizer.normalize(trimmed, Normalizer.Form.NFD)
            DIACRITICS_REGEX.replace(nfd, "")
        } else {
            trimmed
        }
        return folded.lowercase(Locale.ROOT)
    }

    /**
     * Fast substring check against a pre-normalized query.
     */
    fun matches(candidate: String, normalizedQuery: String): Boolean {
        if (normalizedQuery.isEmpty()) return true
        if (candidate.isEmpty()) return false
        return normalize(candidate).contains(normalizedQuery)
    }

    /**
     * Scores a candidate item against an already-normalized query.
     * Returns -1 when there is no match, otherwise a positive relevance score.
     */
    fun scoreFields(
        normalizedQuery: String,
        primary: String,
        secondary1: String = "",
        secondary2: String = "",
        secondary3: String = ""
    ): Int {
        if (normalizedQuery.isEmpty()) return -1
        val p = normalize(primary)
        var best = -1
        if (p.isNotEmpty()) {
            best = when {
                p == normalizedQuery -> 300
                p.startsWith(normalizedQuery) -> 220
                containsWordPrefix(p, normalizedQuery) -> 170
                p.contains(normalizedQuery) -> 60
                else -> -1
            }
            if (best >= 220) return best
        }

        val s1Score = scoreSecondary(secondary1, normalizedQuery)
        if (s1Score > best) best = s1Score
        if (best >= 120) return best

        val s2Score = scoreSecondary(secondary2, normalizedQuery)
        if (s2Score > best) best = s2Score

        val s3Score = scoreSecondary(secondary3, normalizedQuery)
        if (s3Score > best) best = s3Score

        return best
    }

    private fun scoreSecondary(raw: String, normalizedQuery: String): Int {
        if (raw.isEmpty()) return -1
        val s = normalize(raw)
        return when {
            s == normalizedQuery -> 120
            s.startsWith(normalizedQuery) -> 85
            containsWordPrefix(s, normalizedQuery) -> 65
            s.contains(normalizedQuery) -> 35
            else -> -1
        }
    }

    private fun containsWordPrefix(normalizedText: String, normalizedQuery: String): Boolean {
        val len = normalizedText.length
        val qLen = normalizedQuery.length
        if (qLen > len) return false
        var idx = normalizedText.indexOf(normalizedQuery, 1)
        while (idx >= 0) {
            val prev = normalizedText[idx - 1]
            if (!prev.isLetterOrDigit()) return true
            idx = normalizedText.indexOf(normalizedQuery, idx + 1)
        }
        return false
    }

    fun search(
        query: String,
        tracks: List<Track>,
        videos: List<VideoItem>,
        artists: List<ArtistGroup>,
        albums: List<AlbumGroup>,
        folders: List<FolderGroup>,
        playlists: List<Playlist>,
        videoCollections: List<VideoCollection>,
        maxPerCategory: Int = DEFAULT_FILTERED_CAP
    ): SearchResults {
        val q = normalize(query)
        if (q.isEmpty()) return SearchResults()

        val matchedTracks = rankAndCap(
            items = tracks,
            cap = maxPerCategory,
            scoreFn = { t -> scoreFields(q, t.title, t.artist, t.album, t.folderName) },
            tieBreaker = { t -> normalize(t.title) }
        )
        val matchedVideos = rankAndCap(
            items = videos,
            cap = maxPerCategory,
            scoreFn = { v -> scoreFields(q, v.title, v.displayName, v.folderName) },
            tieBreaker = { v -> normalize(v.title) }
        )
        val matchedArtists = rankAndCap(
            items = artists,
            cap = maxPerCategory,
            scoreFn = { a -> scoreFields(q, a.name) },
            tieBreaker = { a -> normalize(a.name) }
        )
        val matchedAlbums = rankAndCap(
            items = albums,
            cap = maxPerCategory,
            scoreFn = { al -> scoreFields(q, al.name, al.artist) },
            tieBreaker = { al -> normalize(al.name) }
        )
        val matchedFolders = rankAndCap(
            items = folders,
            cap = maxPerCategory,
            scoreFn = { f -> scoreFields(q, f.name, f.path) },
            tieBreaker = { f -> normalize(f.name) }
        )
        val matchedPlaylists = rankAndCap(
            items = playlists,
            cap = maxPerCategory,
            scoreFn = { pl -> scoreFields(q, pl.name) },
            tieBreaker = { pl -> normalize(pl.name) }
        )
        val matchedVideoCollections = rankAndCap(
            items = videoCollections,
            cap = maxPerCategory,
            scoreFn = { c -> scoreFields(q, c.name) },
            tieBreaker = { c -> normalize(c.name) }
        )

        return SearchResults(
            tracks = matchedTracks.items,
            videos = matchedVideos.items,
            artists = matchedArtists.items,
            albums = matchedAlbums.items,
            folders = matchedFolders.items,
            playlists = matchedPlaylists.items,
            videoCollections = matchedVideoCollections.items,
            totalTracks = matchedTracks.totalMatches,
            totalVideos = matchedVideos.totalMatches,
            totalArtists = matchedArtists.totalMatches,
            totalAlbums = matchedAlbums.totalMatches,
            totalFolders = matchedFolders.totalMatches,
            totalPlaylists = matchedPlaylists.totalMatches,
            totalVideoCollections = matchedVideoCollections.totalMatches
        )
    }

    private data class RankedResult<T>(
        val items: List<T>,
        val totalMatches: Int
    )

    private inline fun <T> rankAndCap(
        items: List<T>,
        cap: Int,
        scoreFn: (T) -> Int,
        crossinline tieBreaker: (T) -> String
    ): RankedResult<T> {
        if (items.isEmpty()) return RankedResult(emptyList(), 0)
        val scored = ArrayList<ScoredItem<T>>(minOf(items.size, 64))
        for (item in items) {
            val score = scoreFn(item)
            if (score >= 0) {
                scored.add(ScoredItem(item, score))
            }
        }
        if (scored.isEmpty()) return RankedResult(emptyList(), 0)
        scored.sortWith { a, b ->
            val cmp = b.score.compareTo(a.score)
            if (cmp != 0) cmp else tieBreaker(a.item).compareTo(tieBreaker(b.item))
        }
        val total = scored.size
        val limit = if (cap > 0) minOf(total, cap) else total
        val result = ArrayList<T>(limit)
        for (i in 0 until limit) {
            result.add(scored[i].item)
        }
        return RankedResult(result, total)
    }

    private class ScoredItem<T>(val item: T, val score: Int)

    /**
     * Groups tracks into distinct albums using (albumId, normalized album name) so
     * homonymous albums with different IDs are never collapsed together.
     */
    fun groupAlbums(tracks: List<Track>): List<AlbumGroup> {
        if (tracks.isEmpty()) return emptyList()
        return tracks.groupBy { it.albumId to it.album }
            .entries
            .sortedWith(
                compareBy(
                    { normalize(it.key.second) },
                    { normalize(it.value.firstOrNull()?.artist.orEmpty()) },
                    { it.key.first }
                )
            )
            .map { (key, list) ->
                val first = list.first()
                AlbumGroup(
                    id = key.first,
                    name = key.second.ifBlank { "Álbum desconocido" },
                    artist = first.artist.ifBlank { "Artista desconocido" },
                    artworkUri = list.firstNotNullOfOrNull { it.artworkUri },
                    tracks = list
                )
            }
    }

    /**
     * Groups tracks by artist while counting distinct (albumId, album) pairs so
     * homonymous albums under the same artist remain accurately counted.
     */
    fun groupArtists(tracks: List<Track>): List<ArtistGroup> {
        if (tracks.isEmpty()) return emptyList()
        return tracks.groupBy { it.artist }
            .entries
            .sortedBy { normalize(it.key) }
            .map { (name, list) ->
                ArtistGroup(
                    name = name.ifBlank { "Artista desconocido" },
                    albumCount = list.map { it.albumId to it.album }.distinct().size,
                    tracks = list
                )
            }
    }

    /**
     * Groups tracks by folder path deterministically.
     */
    fun groupFolders(tracks: List<Track>): List<FolderGroup> {
        if (tracks.isEmpty()) return emptyList()
        return tracks.groupBy { it.folderPath }
            .entries
            .sortedBy { normalize(it.value.firstOrNull()?.folderName.orEmpty()) }
            .map { (path, list) ->
                val first = list.first()
                FolderGroup(
                    name = first.folderName.ifBlank { "Carpeta local" },
                    path = path,
                    isSafTree = first.isSafSource,
                    treeUri = if (first.isSafSource) path else null,
                    tracks = list
                )
            }
    }

    /**
     * Adds a trimmed query to the front of local search history, deduplicating
     * case- and accent-insensitively and capping at [maxItems].
     */
    fun mergeSearchHistory(
        existing: List<String>,
        rawQuery: String,
        maxItems: Int = DEFAULT_MAX_HISTORY
    ): List<String> {
        val trimmed = rawQuery.trim()
        if (trimmed.isEmpty()) return existing.take(maxItems)
        val normNew = normalize(trimmed)
        val out = ArrayList<String>(minOf(existing.size + 1, maxItems))
        out.add(trimmed)
        for (item in existing) {
            if (out.size >= maxItems) break
            if (normalize(item) != normNew) {
                out.add(item)
            }
        }
        return out
    }

    fun removeFromSearchHistory(existing: List<String>, rawQuery: String): List<String> {
        val normTarget = normalize(rawQuery)
        return existing.filterNot { normalize(it) == normTarget }
    }
}
