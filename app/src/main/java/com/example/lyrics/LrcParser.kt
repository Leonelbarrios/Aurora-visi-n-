package com.example.lyrics

import java.nio.charset.Charset
import java.nio.charset.StandardCharsets

enum class LyricsSourceType(val displayLabel: String) {
    EXTERNAL_LRC("Archivo .lrc externo"),
    MANUAL_LRC("Archivo .lrc seleccionado"),
    EMBEDDED_USLT("Etiqueta incrustada USLT"),
    EMBEDDED_TEXT("Etiqueta incrustada de texto"),
    PLAIN_FILE("Archivo de texto local"),
    NONE("Sin letras")
}

data class LyricsMetadata(
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val by: String? = null,
    val offsetMs: Long = 0L
)

data class LyricsLine(
    val timeMs: Long?,
    val text: String
)

data class LyricsDocument(
    val sourceType: LyricsSourceType,
    val sourceLabel: String,
    val isSynced: Boolean,
    val metadata: LyricsMetadata = LyricsMetadata(),
    val lines: List<LyricsLine> = emptyList(),
    val errorNote: String? = null
) {
    val isEmpty: Boolean get() = lines.isEmpty()

    companion object {
        fun empty(note: String? = null): LyricsDocument = LyricsDocument(
            sourceType = LyricsSourceType.NONE,
            sourceLabel = LyricsSourceType.NONE.displayLabel,
            isSynced = false,
            errorNote = note
        )
    }
}

/**
 * Pure Kotlin offline LRC & plain lyrics parser.
 * Supports:
 * - [mm:ss], [mm:ss.xx], [mm:ss.xxx], [mm:ss:xx]
 * - Multiple timestamps per line (e.g. [00:10.00][01:02.50]Coro)
 * - Metadata tags: [ti:], [ar:], [al:], [by:], [offset:]
 * - Empty instrumental lines, BOM stripping, malformed line tolerance
 * - O(log N) active line lookup via binary search
 */
object LrcParser {

    const val MAX_LYRICS_BYTES = 256 * 1024 // 256 KB RAM cap for Galaxy A10 safety
    private const val MAX_LINES = 4_000

    private val timestampRegex = Regex("\\[(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?]")
    private val metaTagRegex = Regex("^\\[([a-zA-Z]{2,8}):(.*)]$")

    fun decodeTextSafely(bytes: ByteArray): String {
        if (bytes.isEmpty()) return ""
        val capped = if (bytes.size > MAX_LYRICS_BYTES) bytes.copyOf(MAX_LYRICS_BYTES) else bytes
        return when {
            capped.size >= 3 &&
                capped[0] == 0xEF.toByte() &&
                capped[1] == 0xBB.toByte() &&
                capped[2] == 0xBF.toByte() -> String(capped, 3, capped.size - 3, StandardCharsets.UTF_8)
            capped.size >= 2 &&
                capped[0] == 0xFF.toByte() &&
                capped[1] == 0xFE.toByte() -> String(capped, 2, capped.size - 2, StandardCharsets.UTF_16LE)
            capped.size >= 2 &&
                capped[0] == 0xFE.toByte() &&
                capped[1] == 0xFF.toByte() -> String(capped, 2, capped.size - 2, StandardCharsets.UTF_16BE)
            else -> {
                val utf8 = String(capped, StandardCharsets.UTF_8)
                // Simple replacement-char heuristic to rescue legacy ISO-8859-1 .lrc files
                if (utf8.count { it == '\uFFFD' } > 2) {
                    String(capped, Charset.forName("ISO-8859-1"))
                } else {
                    utf8
                }
            }
        }
    }

    fun parse(
        rawText: String,
        sourceType: LyricsSourceType,
        sourceLabel: String
    ): LyricsDocument {
        if (rawText.isBlank()) {
            return LyricsDocument(
                sourceType = sourceType,
                sourceLabel = sourceLabel,
                isSynced = false,
                lines = emptyList(),
                errorNote = "El archivo de letras está vacío."
            )
        }

        val cleaned = rawText
            .removePrefix("\uFEFF")
            .replace("\r\n", "\n")
            .replace('\r', '\n')

        var title: String? = null
        var artist: String? = null
        var album: String? = null
        var by: String? = null
        var offsetMs = 0L

        val timedLines = ArrayList<LyricsLine>(64)
        val plainLines = ArrayList<LyricsLine>(64)
        var malformedCount = 0

        for (rawLine in cleaned.split('\n')) {
            if (timedLines.size >= MAX_LINES && plainLines.size >= MAX_LINES) break
            val line = rawLine.trim()
            if (line.isEmpty()) {
                if (plainLines.isNotEmpty() && plainLines.last().text.isNotEmpty()) {
                    plainLines.add(LyricsLine(null, ""))
                }
                continue
            }

            val tsMatches = timestampRegex.findAll(line).toList()
            if (tsMatches.isNotEmpty() && tsMatches.first().range.first == 0) {
                var endOfPrefix = 0
                val timestamps = ArrayList<Long>(tsMatches.size)
                var validPrefix = true
                for (m in tsMatches) {
                    if (m.range.first != endOfPrefix) {
                        // Allow only timestamps grouped consecutively at the start of the line
                        if (line.substring(endOfPrefix, m.range.first).isNotBlank()) {
                            break
                        }
                    }
                    val parsedMs = parseTimestampMs(
                        minutesStr = m.groupValues[1],
                        secondsStr = m.groupValues[2],
                        fractionStr = m.groupValues[3]
                    )
                    if (parsedMs != null) {
                        timestamps.add(parsedMs)
                    } else {
                        validPrefix = false
                    }
                    endOfPrefix = m.range.last + 1
                }

                if (timestamps.isEmpty()) {
                    if (!validPrefix) malformedCount++
                    continue
                }

                val body = sanitizeLineText(line.substring(endOfPrefix))
                for (ts in timestamps) {
                    if (timedLines.size < MAX_LINES) {
                        timedLines.add(LyricsLine(timeMs = ts, text = body))
                    }
                }
                continue
            }

            val metaMatch = metaTagRegex.matchEntire(line)
            if (metaMatch != null) {
                val tag = metaMatch.groupValues[1].lowercase()
                val value = sanitizeLineText(metaMatch.groupValues[2])
                when (tag) {
                    "ti" -> if (value.isNotEmpty()) title = value
                    "ar" -> if (value.isNotEmpty()) artist = value
                    "al" -> if (value.isNotEmpty()) album = value
                    "by" -> if (value.isNotEmpty()) by = value
                    "offset" -> value.toLongOrNull()?.let { offsetMs = it.coerceIn(-60_000L, 60_000L) }
                    "length", "re", "ve", "id", "la" -> Unit
                    else -> {
                        // Unknown bracket tag — ignore safely without polluting lyrics body
                        malformedCount++
                    }
                }
                continue
            }

            // Detect broken timestamp prefix like "[ab:cd]Text"
            if (line.startsWith("[") && line.contains("]") && line.indexOf(']') <= 14) {
                val inside = line.substring(1, line.indexOf(']'))
                if (inside.contains(':')) {
                    malformedCount++
                    val after = sanitizeLineText(line.substring(line.indexOf(']') + 1))
                    if (after.isNotEmpty()) {
                        plainLines.add(LyricsLine(null, after))
                    }
                    continue
                }
            }

            plainLines.add(LyricsLine(null, sanitizeLineText(line)))
        }

        val metadata = LyricsMetadata(
            title = title,
            artist = artist,
            album = album,
            by = by,
            offsetMs = offsetMs
        )

        return if (timedLines.isNotEmpty()) {
            // Stable sort preserves author order when two lines share the exact same timestamp
            timedLines.sortWith(compareBy { it.timeMs ?: Long.MAX_VALUE })
            // Trim trailing pure-empty lines
            while (timedLines.isNotEmpty() && timedLines.last().text.isEmpty() && timedLines.size > 1) {
                timedLines.removeAt(timedLines.lastIndex)
            }
            LyricsDocument(
                sourceType = sourceType,
                sourceLabel = sourceLabel,
                isSynced = true,
                metadata = metadata,
                lines = timedLines,
                errorNote = if (malformedCount > 0) "$malformedCount línea(s) con formato inválido omitida(s)." else null
            )
        } else {
            while (plainLines.isNotEmpty() && plainLines.last().text.isEmpty()) {
                plainLines.removeAt(plainLines.lastIndex)
            }
            LyricsDocument(
                sourceType = sourceType,
                sourceLabel = sourceLabel,
                isSynced = false,
                metadata = metadata,
                lines = plainLines,
                errorNote = if (plainLines.isEmpty() && malformedCount > 0) {
                    "Formato LRC inválido o sin texto legible."
                } else {
                    null
                }
            )
        }
    }

    /**
     * Returns index of active synced lyric line for [positionMs], or -1 if unsynced / before first cue.
     * Offset follows standard LRC semantics: positive offset displays lyrics earlier.
     */
    fun findActiveLineIndex(
        lines: List<LyricsLine>,
        positionMs: Long,
        offsetMs: Long = 0L
    ): Int {
        if (lines.isEmpty()) return -1
        val adjustedPos = (positionMs.coerceAtLeast(0L) + offsetMs).coerceAtLeast(0L)
        val firstTime = lines.first().timeMs ?: return -1
        if (adjustedPos < firstTime) return -1

        var low = 0
        var high = lines.lastIndex
        var result = -1
        while (low <= high) {
            val mid = (low + high) ushr 1
            val t = lines[mid].timeMs ?: Long.MAX_VALUE
            if (t <= adjustedPos) {
                result = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return result
    }

    private fun parseTimestampMs(
        minutesStr: String,
        secondsStr: String,
        fractionStr: String
    ): Long? {
        val mins = minutesStr.toLongOrNull() ?: return null
        val secs = secondsStr.toLongOrNull() ?: return null
        if (mins < 0 || secs < 0 || secs >= 60) return null
        val millis = when (fractionStr.length) {
            0 -> 0L
            1 -> (fractionStr.toLongOrNull() ?: return null) * 100L
            2 -> (fractionStr.toLongOrNull() ?: return null) * 10L
            else -> fractionStr.take(3).toLongOrNull() ?: return null
        }
        return (mins * 60_000L) + (secs * 1_000L) + millis
    }

    private fun sanitizeLineText(raw: String): String {
        return raw.replace(Regex("[\\p{Cntrl}&&[^\t]]"), " ")
            .replace('\t', ' ')
            .trim()
    }
}
