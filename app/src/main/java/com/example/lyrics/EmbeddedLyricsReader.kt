package com.example.lyrics

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets

data class EmbeddedLyricsResult(
    val sourceType: LyricsSourceType,
    val text: String
)

/**
 * Lightweight, bounded-memory reader for embedded offline lyrics inside audio headers:
 * - ID3v2.3 / ID3v2.4 `USLT` (and ID3v2.2 `ULT`) frames in MP3 / ID3-tagged streams
 * - FLAC Vorbis Comment `LYRICS` / `UNSYNCEDLYRICS` metadata blocks
 * - MP4/M4A `©lyr` atom (bounded prefix scan)
 *
 * Never loads full audio files into RAM (hard capped at [MAX_HEADER_SCAN_BYTES]).
 */
object EmbeddedLyricsReader {

    private const val MAX_HEADER_SCAN_BYTES = 512 * 1024 // 512 KB cap for 2 GB RAM devices

    fun readFromStream(stream: InputStream): EmbeddedLyricsResult? {
        val header = readBounded(stream, MAX_HEADER_SCAN_BYTES)
        if (header.size < 10) return null
        return readFromBytes(header)
    }

    fun readFromBytes(data: ByteArray): EmbeddedLyricsResult? {
        if (data.size < 10) return null
        return when {
            // ID3v2 ("ID3")
            data[0] == 'I'.code.toByte() &&
                data[1] == 'D'.code.toByte() &&
                data[2] == '3'.code.toByte() -> parseId3v2Uslt(data)

            // FLAC ("fLaC")
            data.size >= 8 &&
                data[0] == 'f'.code.toByte() &&
                data[1] == 'L'.code.toByte() &&
                data[2] == 'a'.code.toByte() &&
                data[3] == 'C'.code.toByte() -> parseFlacVorbisLyrics(data)

            // MP4/M4A ("ftyp" at offset 4)
            data.size >= 12 &&
                data[4] == 'f'.code.toByte() &&
                data[5] == 't'.code.toByte() &&
                data[6] == 'y'.code.toByte() &&
                data[7] == 'p'.code.toByte() -> parseMp4LyricsAtom(data)

            else -> null
        }
    }

    private fun parseId3v2Uslt(data: ByteArray): EmbeddedLyricsResult? {
        val majorVersion = data[3].toInt() and 0xFF
        val flags = data[5].toInt() and 0xFF
        val tagSize = readSynchsafeInt(data, 6)
        if (tagSize <= 0) return null
        val tagEnd = (10L + tagSize.toLong()).coerceAtMost(data.size.toLong()).toInt()
        var pos = 10

        // Skip optional extended header
        if ((flags and 0x40) != 0 && majorVersion >= 3 && pos + 4 <= tagEnd) {
            val extSize = if (majorVersion == 4) readSynchsafeInt(data, pos) else readBigEndianInt(data, pos)
            if (extSize >= 0) {
                pos += if (majorVersion == 4) extSize else extSize + 4
            }
        }

        while (pos < tagEnd) {
            if (majorVersion == 2) {
                if (pos + 6 > tagEnd) break
                val frameId = String(data, pos, 3, StandardCharsets.ISO_8859_1)
                if (frameId == "\u0000\u0000\u0000") break
                val frameSize = ((data[pos + 3].toInt() and 0xFF) shl 16) or
                    ((data[pos + 4].toInt() and 0xFF) shl 8) or
                    (data[pos + 5].toInt() and 0xFF)
                pos += 6
                if (frameSize <= 0 || pos + frameSize > tagEnd) break
                if (frameId == "ULT") {
                    val text = decodeUsltPayload(data, pos, frameSize)
                    if (!text.isNullOrBlank()) {
                        return EmbeddedLyricsResult(LyricsSourceType.EMBEDDED_USLT, text)
                    }
                }
                pos += frameSize
            } else {
                if (pos + 10 > tagEnd) break
                val frameId = String(data, pos, 4, StandardCharsets.ISO_8859_1)
                if (frameId.all { it == '\u0000' }) break
                val frameSize = if (majorVersion == 4) {
                    readSynchsafeInt(data, pos + 4)
                } else {
                    readBigEndianInt(data, pos + 4)
                }
                val frameFlags = ((data[pos + 8].toInt() and 0xFF) shl 8) or (data[pos + 9].toInt() and 0xFF)
                pos += 10
                if (frameSize <= 0 || pos + frameSize > tagEnd) break
                if (frameId == "USLT") {
                    val isUnsync = majorVersion == 4 && (frameFlags and 0x02) != 0
                    val isCompressedOrEncrypted = (frameFlags and 0x0C) != 0
                    if (!isCompressedOrEncrypted) {
                        val rawPayload = if (isUnsync) {
                            removeUnsynchronization(data, pos, frameSize)
                        } else {
                            data.copyOfRange(pos, pos + frameSize)
                        }
                        val text = decodeUsltPayload(rawPayload, 0, rawPayload.size)
                        if (!text.isNullOrBlank()) {
                            return EmbeddedLyricsResult(LyricsSourceType.EMBEDDED_USLT, text)
                        }
                    }
                }
                pos += frameSize
            }
        }
        return null
    }

    /**
     * USLT payload layout:
     * byte 0: text encoding (0=ISO-8859-1, 1=UTF-16 with BOM, 2=UTF-16BE, 3=UTF-8)
     * bytes 1..3: 3-byte language code
     * bytes 4..N: null-terminated content descriptor
     * bytes N+1..end: lyrics text
     */
    private fun decodeUsltPayload(data: ByteArray, offset: Int, length: Int): String? {
        if (length <= 4) return null
        val encoding = data[offset].toInt() and 0xFF
        val start = offset + 4
        val end = offset + length

        val (charset, nullSize) = when (encoding) {
            0 -> Charset.forName("ISO-8859-1") to 1
            1 -> StandardCharsets.UTF_16 to 2
            2 -> StandardCharsets.UTF_16BE to 2
            3 -> StandardCharsets.UTF_8 to 1
            else -> StandardCharsets.UTF_8 to 1
        }

        // Skip null-terminated content descriptor
        var textStart = start
        if (nullSize == 2) {
            while (textStart + 1 < end) {
                if (data[textStart] == 0.toByte() && data[textStart + 1] == 0.toByte()) {
                    textStart += 2
                    break
                }
                textStart += 2
            }
        } else {
            while (textStart < end) {
                if (data[textStart] == 0.toByte()) {
                    textStart += 1
                    break
                }
                textStart += 1
            }
        }

        if (textStart >= end) return null
        val textBytesLen = end - textStart
        val decoded = runCatching {
            if (encoding == 1 && textBytesLen >= 2) {
                val b0 = data[textStart].toInt() and 0xFF
                val b1 = data[textStart + 1].toInt() and 0xFF
                when {
                    b0 == 0xFF && b1 == 0xFE -> String(data, textStart + 2, textBytesLen - 2, StandardCharsets.UTF_16LE)
                    b0 == 0xFE && b1 == 0xFF -> String(data, textStart + 2, textBytesLen - 2, StandardCharsets.UTF_16BE)
                    else -> String(data, textStart, textBytesLen, StandardCharsets.UTF_16LE)
                }
            } else {
                String(data, textStart, textBytesLen, charset)
            }
        }.getOrNull() ?: return null

        return decoded.trimEnd('\u0000').trim().takeIf { it.isNotEmpty() }
    }

    private fun parseFlacVorbisLyrics(data: ByteArray): EmbeddedLyricsResult? {
        var pos = 4
        while (pos + 4 <= data.size) {
            val headerByte = data[pos].toInt() and 0xFF
            val isLast = (headerByte and 0x80) != 0
            val blockType = headerByte and 0x7F
            val blockLen = ((data[pos + 1].toInt() and 0xFF) shl 16) or
                ((data[pos + 2].toInt() and 0xFF) shl 8) or
                (data[pos + 3].toInt() and 0xFF)
            pos += 4
            if (blockLen < 0 || pos + blockLen > data.size) break
            if (blockType == 4) { // VORBIS_COMMENT
                val blockEnd = pos + blockLen
                var cPos = pos
                if (cPos + 4 > blockEnd) return null
                val vendorLen = readLittleEndianInt(data, cPos)
                cPos += 4 + vendorLen.coerceAtLeast(0)
                if (cPos + 4 > blockEnd) return null
                val commentCount = readLittleEndianInt(data, cPos)
                cPos += 4
                for (i in 0 until commentCount.coerceIn(0, 512)) {
                    if (cPos + 4 > blockEnd) break
                    val len = readLittleEndianInt(data, cPos)
                    cPos += 4
                    if (len <= 0 || cPos + len > blockEnd) break
                    val entry = String(data, cPos, len, StandardCharsets.UTF_8)
                    cPos += len
                    val eqIdx = entry.indexOf('=')
                    if (eqIdx > 0) {
                        val key = entry.substring(0, eqIdx).uppercase()
                        if (key == "LYRICS" || key == "UNSYNCEDLYRICS" || key == "UNSYNCED LYRICS") {
                            val value = entry.substring(eqIdx + 1).trim()
                            if (value.isNotEmpty()) {
                                return EmbeddedLyricsResult(LyricsSourceType.EMBEDDED_TEXT, value)
                            }
                        }
                    }
                }
                return null
            }
            pos += blockLen
            if (isLast) break
        }
        return null
    }

    /**
     * Best-effort scan for MP4 `©lyr` atom (`0xA9 'l' 'y' 'r'`) followed by a `data` box
     * inside the bounded header prefix. Returns null safely if absent or located past the cap.
     */
    private fun parseMp4LyricsAtom(data: ByteArray): EmbeddedLyricsResult? {
        val marker = byteArrayOf(0xA9.toByte(), 'l'.code.toByte(), 'y'.code.toByte(), 'r'.code.toByte())
        var i = 8
        while (i + 24 <= data.size) {
            if (data[i] == marker[0] &&
                data[i + 1] == marker[1] &&
                data[i + 2] == marker[2] &&
                data[i + 3] == marker[3]
            ) {
                val boxSize = readBigEndianInt(data, i - 4)
                val boxEnd = (i - 4 + boxSize).coerceAtMost(data.size)
                val dataHeaderPos = i + 4
                if (boxSize >= 24 && dataHeaderPos + 16 <= boxEnd) {
                    val dataTag = String(data, dataHeaderPos + 4, 4, StandardCharsets.ISO_8859_1)
                    if (dataTag == "data") {
                        val dataSize = readBigEndianInt(data, dataHeaderPos)
                        val textStart = dataHeaderPos + 16 // 4 size + 4 'data' + 4 type + 4 locale
                        val textEnd = (dataHeaderPos + dataSize).coerceAtMost(boxEnd)
                        if (textEnd > textStart) {
                            val text = String(data, textStart, textEnd - textStart, StandardCharsets.UTF_8)
                                .trimEnd('\u0000')
                                .trim()
                            if (text.isNotEmpty()) {
                                return EmbeddedLyricsResult(LyricsSourceType.EMBEDDED_TEXT, text)
                            }
                        }
                    }
                }
            }
            i++
        }
        return null
    }

    private fun readBounded(stream: InputStream, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream(minOf(maxBytes, 32 * 1024))
        val buffer = ByteArray(8 * 1024)
        var total = 0
        while (total < maxBytes) {
            val toRead = minOf(buffer.size, maxBytes - total)
            val read = stream.read(buffer, 0, toRead)
            if (read <= 0) break
            out.write(buffer, 0, read)
            total += read
        }
        return out.toByteArray()
    }

    private fun readSynchsafeInt(data: ByteArray, offset: Int): Int {
        return ((data[offset].toInt() and 0x7F) shl 21) or
            ((data[offset + 1].toInt() and 0x7F) shl 14) or
            ((data[offset + 2].toInt() and 0x7F) shl 7) or
            (data[offset + 3].toInt() and 0x7F)
    }

    private fun readBigEndianInt(data: ByteArray, offset: Int): Int {
        return ((data[offset].toInt() and 0xFF) shl 24) or
            ((data[offset + 1].toInt() and 0xFF) shl 16) or
            ((data[offset + 2].toInt() and 0xFF) shl 8) or
            (data[offset + 3].toInt() and 0xFF)
    }

    private fun readLittleEndianInt(data: ByteArray, offset: Int): Int {
        return (data[offset].toInt() and 0xFF) or
            ((data[offset + 1].toInt() and 0xFF) shl 8) or
            ((data[offset + 2].toInt() and 0xFF) shl 16) or
            ((data[offset + 3].toInt() and 0xFF) shl 24)
    }

    private fun removeUnsynchronization(data: ByteArray, offset: Int, length: Int): ByteArray {
        val out = ByteArrayOutputStream(length)
        var i = 0
        while (i < length) {
            val b = data[offset + i]
            out.write(b.toInt())
            if (b == 0xFF.toByte() && i + 1 < length && data[offset + i + 1] == 0x00.toByte()) {
                i++
            }
            i++
        }
        return out.toByteArray()
    }
}
