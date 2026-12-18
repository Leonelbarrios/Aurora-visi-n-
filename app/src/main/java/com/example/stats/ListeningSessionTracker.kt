package com.example.stats

/**
 * Pure Kotlin listening event emitted by [ListeningSessionTracker] when safe to persist to Room.
 * Never emitted per-second; deltas are accumulated in memory and flushed on:
 * - Track transition / stop / pause / ended / disconnect
 * - Periodic flush every [FLUSH_INTERVAL_MS] (default 20 s) while playing
 */
data class ListeningDelta(
    val trackUri: String,
    val timestampMs: Long,
    val listenedMs: Long,
    val isStarted: Boolean,
    val isCompleted: Boolean,
    val isPartial: Boolean
) {
    val isMeaningful: Boolean
        get() = isStarted || isCompleted || isPartial || listenedMs >= 1_000L
}

/**
 * Real-time playback listening tracker with monotonic clock injection for deterministic tests.
 * Guarantees:
 * - Pauses, buffering, seek jumps, and focus loss do NOT accumulate listening time.
 * - Repeated Media3 callbacks for the same state are deduplicated cleanly.
 * - Distinguishes started, completed (>= 80% real playback or STATE_ENDED), and partial (>= 5s without completion).
 */
class ListeningSessionTracker(
    private val monotonicClockMs: () -> Long = { System.nanoTime() / 1_000_000L },
    private val wallClockMs: () -> Long = { System.currentTimeMillis() },
    private val onEmitDelta: (ListeningDelta) -> Unit
) {
    private var activeUri: String? = null
    private var activeDurationMs: Long = 0L
    private var isPlaying: Boolean = false
    private var isBuffering: Boolean = false

    private var segmentStartMonoMs: Long = 0L
    private var sessionTotalListenedMs: Long = 0L
    private var pendingFlushMs: Long = 0L
    private var lastFlushMonoMs: Long = 0L

    private var startEmitted: Boolean = false
    private var completionEmitted: Boolean = false
    private var partialEmitted: Boolean = false

    private fun isAccumulating(): Boolean = activeUri != null && isPlaying && !isBuffering

    fun onTrackSelected(uri: String?, durationMs: Long, playing: Boolean, buffering: Boolean) {
        val nowMono = monotonicClockMs()
        val normalizedUri = uri?.takeIf { it.isNotBlank() }

        if (normalizedUri == activeUri) {
            if (durationMs > 0L) activeDurationMs = durationMs
            updatePlaybackFlags(playing = playing, buffering = buffering, nowMono = nowMono)
            return
        }

        // Flush and finalize previous track session before switching
        finalizeCurrentSession(nowMono = nowMono, reachedEnd = false)

        activeUri = normalizedUri
        activeDurationMs = durationMs.coerceAtLeast(0L)
        isPlaying = playing
        isBuffering = buffering
        sessionTotalListenedMs = 0L
        pendingFlushMs = 0L
        lastFlushMonoMs = nowMono
        startEmitted = false
        completionEmitted = false
        partialEmitted = false

        if (isAccumulating()) {
            segmentStartMonoMs = nowMono
            emitStartOnce()
        } else {
            segmentStartMonoMs = 0L
        }
    }

    fun onIsPlayingChanged(playing: Boolean) {
        updatePlaybackFlags(playing = playing, buffering = isBuffering, nowMono = monotonicClockMs())
    }

    fun onBufferingChanged(buffering: Boolean) {
        updatePlaybackFlags(playing = isPlaying, buffering = buffering, nowMono = monotonicClockMs())
    }

    fun onDurationKnown(durationMs: Long) {
        if (durationMs > 0L) {
            activeDurationMs = durationMs
        }
    }

    /**
     * Seeking must NOT add fake listening time. We close the current continuous segment
     * cleanly before the jump and restart counting from now if still playing.
     */
    fun onSeek() {
        val nowMono = monotonicClockMs()
        if (isAccumulating()) {
            captureSegment(nowMono)
            segmentStartMonoMs = nowMono
        }
    }

    fun onTrackEnded() {
        finalizeCurrentSession(nowMono = monotonicClockMs(), reachedEnd = true)
    }

    fun onHeartbeatTick() {
        val nowMono = monotonicClockMs()
        if (!isAccumulating()) return
        captureSegment(nowMono)
        segmentStartMonoMs = nowMono

        val completedNow = checkCompletionThreshold()
        if (completedNow || (nowMono - lastFlushMonoMs) >= FLUSH_INTERVAL_MS) {
            flushPending(nowMono = nowMono, isCompleted = completedNow, isPartial = false)
        }
    }

    fun onStopOrDisconnect() {
        finalizeCurrentSession(nowMono = monotonicClockMs(), reachedEnd = false)
    }

    private fun updatePlaybackFlags(playing: Boolean, buffering: Boolean, nowMono: Long) {
        val wasAccumulating = isAccumulating()
        if (wasAccumulating && (!playing || buffering)) {
            captureSegment(nowMono)
            segmentStartMonoMs = 0L
            isPlaying = playing
            isBuffering = buffering
            val completedNow = checkCompletionThreshold()
            flushPending(nowMono = nowMono, isCompleted = completedNow, isPartial = false)
            return
        }

        isPlaying = playing
        isBuffering = buffering
        val nowAccumulating = isAccumulating()
        if (!wasAccumulating && nowAccumulating) {
            segmentStartMonoMs = nowMono
            if (lastFlushMonoMs == 0L) lastFlushMonoMs = nowMono
            emitStartOnce()
        }
    }

    private fun finalizeCurrentSession(nowMono: Long, reachedEnd: Boolean) {
        val uri = activeUri ?: return
        if (isAccumulating()) {
            captureSegment(nowMono)
        }
        segmentStartMonoMs = 0L

        val completedNow = if (!completionEmitted) {
            (reachedEnd && (startEmitted || sessionTotalListenedMs >= MIN_ENDED_LISTEN_MS)) ||
                checkCompletionThreshold()
        } else {
            false
        }
        val partialNow = !completionEmitted &&
            !completedNow &&
            !partialEmitted &&
            sessionTotalListenedMs >= MIN_PARTIAL_MS

        if (completedNow) completionEmitted = true
        if (partialNow) partialEmitted = true

        val delta = ListeningDelta(
            trackUri = uri,
            timestampMs = wallClockMs(),
            listenedMs = pendingFlushMs.coerceAtLeast(0L),
            isStarted = false,
            isCompleted = completedNow,
            isPartial = partialNow
        )
        pendingFlushMs = 0L
        lastFlushMonoMs = nowMono
        if (delta.isMeaningful) {
            onEmitDelta(delta)
        }

        if (reachedEnd) {
            isPlaying = false
            isBuffering = false
            // Reset so replaying the same track later counts cleanly as a new session
            sessionTotalListenedMs = 0L
            startEmitted = false
            completionEmitted = false
            partialEmitted = false
        }
    }

    private fun emitStartOnce() {
        val uri = activeUri ?: return
        if (startEmitted) return
        startEmitted = true
        onEmitDelta(
            ListeningDelta(
                trackUri = uri,
                timestampMs = wallClockMs(),
                listenedMs = 0L,
                isStarted = true,
                isCompleted = false,
                isPartial = false
            )
        )
    }

    private fun captureSegment(nowMono: Long) {
        if (segmentStartMonoMs <= 0L) return
        val delta = (nowMono - segmentStartMonoMs).coerceIn(0L, MAX_SINGLE_SEGMENT_MS)
        if (delta > 0L) {
            sessionTotalListenedMs += delta
            pendingFlushMs += delta
        }
    }

    private fun checkCompletionThreshold(): Boolean {
        if (completionEmitted) return false
        val dur = activeDurationMs
        if (dur <= 0L) return false
        val requiredMs = maxOf(MIN_COMPLETE_MS, (dur * COMPLETION_RATIO).toLong())
        if (sessionTotalListenedMs >= requiredMs) {
            completionEmitted = true
            return true
        }
        return false
    }

    private fun flushPending(nowMono: Long, isCompleted: Boolean, isPartial: Boolean) {
        val uri = activeUri ?: return
        val deltaMs = pendingFlushMs
        if (deltaMs < 1_000L && !isCompleted && !isPartial) return
        pendingFlushMs = 0L
        lastFlushMonoMs = nowMono
        onEmitDelta(
            ListeningDelta(
                trackUri = uri,
                timestampMs = wallClockMs(),
                listenedMs = deltaMs,
                isStarted = false,
                isCompleted = isCompleted,
                isPartial = isPartial
            )
        )
    }

    companion object {
        const val FLUSH_INTERVAL_MS = 20_000L
        const val MIN_PARTIAL_MS = 5_000L
        const val MIN_COMPLETE_MS = 10_000L
        const val MIN_ENDED_LISTEN_MS = 2_000L
        const val COMPLETION_RATIO = 0.80
        // Cap single delta against suspended device clock anomalies
        const val MAX_SINGLE_SEGMENT_MS = 6 * 60 * 60 * 1_000L
    }
}
