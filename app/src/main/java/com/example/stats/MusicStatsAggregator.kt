package com.example.stats

import com.example.data.local.ListeningEventEntity
import com.example.data.local.TrackStatsEntity
import com.example.domain.model.Track

enum class StatsPeriod(val label: String, val days: Int?) {
    LAST_7_DAYS("7 días", 7),
    LAST_30_DAYS("30 días", 30),
    LAST_90_DAYS("90 días", 90),
    ALL_TIME("Todo", null)
}

data class TrackRankingItem(
    val track: Track,
    val startedCount: Int,
    val completedCount: Int,
    val partialCount: Int,
    val listenedMs: Long,
    val lastPlayedAtMs: Long
)

data class ArtistRankingItem(
    val artistName: String,
    val playCount: Int,
    val listenedMs: Long,
    val trackCount: Int
)

data class AlbumRankingItem(
    val albumId: Long,
    val albumName: String,
    val artistName: String,
    val artworkUri: String?,
    val playCount: Int,
    val listenedMs: Long
)

data class DailyActivityPoint(
    val dayEpoch: Long,
    val listenedMs: Long,
    val startedCount: Int
)

data class MusicStatsSummary(
    val period: StatsPeriod,
    val totalStartedPlays: Int = 0,
    val totalCompletedPlays: Int = 0,
    val totalPartialPlays: Int = 0,
    val totalListeningMs: Long = 0L,
    val uniqueTracksPlayed: Int = 0,
    val favoritesCount: Int = 0,
    val topTracks: List<TrackRankingItem> = emptyList(),
    val topArtists: List<ArtistRankingItem> = emptyList(),
    val topAlbums: List<AlbumRankingItem> = emptyList(),
    val recentTracks: List<TrackRankingItem> = emptyList(),
    val dailyActivity: List<DailyActivityPoint> = emptyList(),
    val hasLegacyCountsOnly: Boolean = false,
    val hasReliableListeningTime: Boolean = false,
    val hasDailyHistory: Boolean = false
) {
    val hasAnyData: Boolean
        get() = totalStartedPlays > 0 ||
            totalListeningMs > 0L ||
            uniqueTracksPlayed > 0 ||
            favoritesCount > 0
}

object MusicStatsAggregator {

    const val MS_PER_DAY = 86_400_000L

    fun dayEpochForTimestamp(timestampMs: Long): Long {
        return timestampMs.coerceAtLeast(0L) / MS_PER_DAY
    }

    fun compute(
        period: StatsPeriod,
        allTracks: List<Track>,
        allStats: List<TrackStatsEntity>,
        events: List<ListeningEventEntity>,
        nowMs: Long = System.currentTimeMillis()
    ): MusicStatsSummary {
        val tracksByUri = allTracks.associateBy { it.contentUri }
        val favoritesCount = allStats.count { it.isFavorite }

        val minDayEpoch = period.days?.let { days ->
            dayEpochForTimestamp(nowMs) - (days - 1).toLong()
        }

        val scopedEvents = if (minDayEpoch != null) {
            events.filter { it.dayEpoch >= minDayEpoch }
        } else {
            events
        }

        val useAllTimeFallback = period == StatsPeriod.ALL_TIME && scopedEvents.isEmpty() && allStats.any { it.playCount > 0 }

        data class Acc(
            var started: Int = 0,
            var completed: Int = 0,
            var partial: Int = 0,
            var listenedMs: Long = 0L,
            var lastPlayedAtMs: Long = 0L
        )

        val perTrack = LinkedHashMap<String, Acc>()
        var totalStarted = 0
        var totalCompleted = 0
        var totalPartial = 0
        var totalListenedMs = 0L
        val dailyMap = LinkedHashMap<Long, Pair<Long, Int>>() // dayEpoch -> (listenedMs, startedCount)

        if (period == StatsPeriod.ALL_TIME && allStats.isNotEmpty() && scopedEvents.isEmpty()) {
            // Honest legacy read-only view: keep historical playCount without fabricating duration or daily charts
            for (row in allStats) {
                if (row.playCount <= 0 && row.totalListeningMs <= 0L) continue
                val acc = perTrack.getOrPut(row.trackUri) { Acc() }
                acc.started += row.playCount
                acc.completed += row.completedCount
                acc.partial += row.partialCount
                acc.listenedMs += row.totalListeningMs
                if (row.lastPlayedAtMs > acc.lastPlayedAtMs) acc.lastPlayedAtMs = row.lastPlayedAtMs
                totalStarted += row.playCount
                totalCompleted += row.completedCount
                totalPartial += row.partialCount
                totalListenedMs += row.totalListeningMs
            }
        } else {
            for (ev in scopedEvents) {
                val acc = perTrack.getOrPut(ev.trackUri) { Acc() }
                if (ev.isStarted) {
                    acc.started++
                    totalStarted++
                }
                if (ev.isCompleted) {
                    acc.completed++
                    totalCompleted++
                }
                if (ev.isPartial) {
                    acc.partial++
                    totalPartial++
                }
                if (ev.listenedMs > 0L) {
                    acc.listenedMs += ev.listenedMs
                    totalListenedMs += ev.listenedMs
                }
                if (ev.playedAtMs > acc.lastPlayedAtMs) {
                    acc.lastPlayedAtMs = ev.playedAtMs
                }

                val prev = dailyMap[ev.dayEpoch] ?: (0L to 0)
                dailyMap[ev.dayEpoch] = (prev.first + ev.listenedMs.coerceAtLeast(0L)) to
                    (prev.second + if (ev.isStarted) 1 else 0)
            }

            // Include legacy ALL_TIME playCount rows that pre-date listening_events without inventing duration
            if (period == StatsPeriod.ALL_TIME) {
                for (row in allStats) {
                    if (row.trackUri !in perTrack && (row.playCount > 0 || row.totalListeningMs > 0L)) {
                        perTrack[row.trackUri] = Acc(
                            started = row.playCount,
                            completed = row.completedCount,
                            partial = row.partialCount,
                            listenedMs = row.totalListeningMs,
                            lastPlayedAtMs = row.lastPlayedAtMs
                        )
                        totalStarted += row.playCount
                        totalCompleted += row.completedCount
                        totalPartial += row.partialCount
                        totalListenedMs += row.totalListeningMs
                    }
                }
            }
        }

        val trackItems = perTrack.entries.mapNotNull { (uri, acc) ->
            val track = tracksByUri[uri] ?: return@mapNotNull null
            TrackRankingItem(
                track = track,
                startedCount = acc.started,
                completedCount = acc.completed,
                partialCount = acc.partial,
                listenedMs = acc.listenedMs,
                lastPlayedAtMs = acc.lastPlayedAtMs
            )
        }

        val topTracks = trackItems.sortedWith(
            compareByDescending<TrackRankingItem> { it.listenedMs }
                .thenByDescending { it.startedCount }
                .thenByDescending { it.lastPlayedAtMs }
        ).take(15)

        val recentTracks = trackItems
            .filter { it.lastPlayedAtMs > 0L }
            .sortedByDescending { it.lastPlayedAtMs }
            .take(12)

        val topArtists = trackItems
            .groupBy { it.track.artist.ifBlank { "Artista desconocido" } }
            .map { (artist, items) ->
                ArtistRankingItem(
                    artistName = artist,
                    playCount = items.sumOf { it.startedCount },
                    listenedMs = items.sumOf { it.listenedMs },
                    trackCount = items.size
                )
            }
            .sortedWith(compareByDescending<ArtistRankingItem> { it.listenedMs }.thenByDescending { it.playCount })
            .take(10)

        // Group albums safely by (albumId, album) to avoid merging homonymous albums
        val topAlbums = trackItems
            .groupBy { it.track.albumId to it.track.album.ifBlank { "Álbum desconocido" } }
            .map { (key, items) ->
                val first = items.first().track
                AlbumRankingItem(
                    albumId = key.first,
                    albumName = key.second,
                    artistName = first.artist.ifBlank { "Artista desconocido" },
                    artworkUri = items.firstNotNullOfOrNull { it.track.artworkUri },
                    playCount = items.sumOf { it.startedCount },
                    listenedMs = items.sumOf { it.listenedMs }
                )
            }
            .sortedWith(compareByDescending<AlbumRankingItem> { it.listenedMs }.thenByDescending { it.playCount })
            .take(10)

        val dailyPoints = dailyMap.entries
            .sortedBy { it.key }
            .map { (epoch, pair) ->
                DailyActivityPoint(
                    dayEpoch = epoch,
                    listenedMs = pair.first,
                    startedCount = pair.second
                )
            }

        val hasLegacyOnly = useAllTimeFallback ||
            (totalStarted > 0 && totalListenedMs == 0L && scopedEvents.isEmpty())

        return MusicStatsSummary(
            period = period,
            totalStartedPlays = totalStarted,
            totalCompletedPlays = totalCompleted,
            totalPartialPlays = totalPartial,
            totalListeningMs = totalListenedMs,
            uniqueTracksPlayed = perTrack.size,
            favoritesCount = favoritesCount,
            topTracks = topTracks,
            topArtists = topArtists,
            topAlbums = topAlbums,
            recentTracks = recentTracks,
            dailyActivity = dailyPoints,
            hasLegacyCountsOnly = hasLegacyOnly,
            hasReliableListeningTime = totalListenedMs > 0L,
            hasDailyHistory = dailyPoints.any { it.listenedMs > 0L || it.startedCount > 0 }
        )
    }
}
