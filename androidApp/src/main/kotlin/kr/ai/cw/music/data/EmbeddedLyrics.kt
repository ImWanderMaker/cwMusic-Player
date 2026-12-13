package kr.ai.cw.music.data

import android.content.Context
import android.net.Uri
import java.io.File
import java.nio.charset.Charset
import kr.ai.cw.music.shared.model.LyricLine
import kr.ai.cw.music.shared.model.Lyrics

/**
 * Embedded lyrics from a downloaded original's own tags
 * (spec 4.3/9.9: offline shows embedded lyrics; no separate
 * cover/lyrics files are fetched). Parses, conservatively and
 * with bounded reads:
 * - MP3 ID3v2 USLT (plain, or LRC text) and SYLT (synced)
 * - FLAC Vorbis comment LYRICS / UNSYNCEDLYRICS (plain or LRC)
 * - Ogg Vorbis/Opus comment packets with the same keys
 * - MP4/M4A ©lyr atom (plain or LRC)
 * Anything unrecognised returns null; the caller falls through
 * to the next lyrics source. Tag bytes are never modified.
 */
object EmbeddedLyrics {

    private const val MAX_TAG_BYTES = 4 * 1024 * 1024

    /** [uri] is a local file/content URI of a manual download. */
    fun read(context: Context, uri: String): Lyrics? {
        val bytes = try {
            val parsed = Uri.parse(uri)
            if (parsed.scheme == "file") {
                val file = File(parsed.path ?: return null)
                if (!file.isFile) return null
                file.inputStream().use { readBounded(it) }
            } else {
                context.applicationContext.contentResolver
                    .openInputStream(parsed)?.use { readBounded(it) }
                    ?: return null
            }
        } catch (e: Exception) {
            return null
        }
        return parse(bytes)
    }

    private fun readBounded(input: java.io.InputStream): ByteArray {
        // MP4 ©lyr can sit after the audio data (moov at end), so a
        // head-only read can miss it; the bound keeps memory sane
        // and such files simply fall through to other sources.
        val buffer = ByteArray(MAX_TAG_BYTES)
        var total = 0
        while (total < buffer.size) {
            val read = input.read(buffer, total, buffer.size - total)
            if (read < 0) break
            total += read
        }
        return buffer.copyOf(total)
    }

    fun parse(bytes: ByteArray): Lyrics? {
        if (bytes.size < 4) return null
        return when {
            startsWith(bytes, "ID3") -> parseId3v2(bytes)
            startsWith(bytes, "fLaC") -> parseFlac(bytes)
            startsWith(bytes, "OggS") -> parseOggComments(bytes)
            bytes.size > 8 && ascii(bytes, 4, 4) == "ftyp" ->
                parseMp4(bytes)
            else -> null
        }
    }

    private fun startsWith(bytes: ByteArray, prefix: String): Boolean =
        bytes.size >= prefix.length &&
            ascii(bytes, 0, prefix.length) == prefix

    private fun ascii(bytes: ByteArray, offset: Int, length: Int): String {
        if (offset + length > bytes.size) return ""
        return String(bytes, offset, length, Charsets.US_ASCII)
    }

    private fun u32be(bytes: ByteArray, offset: Int): Long {
        if (offset + 4 > bytes.size) return -1L
        return ((bytes[offset].toLong() and 0xFF) shl 24) or
            ((bytes[offset + 1].toLong() and 0xFF) shl 16) or
            ((bytes[offset + 2].toLong() and 0xFF) shl 8) or
            (bytes[offset + 3].toLong() and 0xFF)
    }

    private fun u32le(bytes: ByteArray, offset: Int): Long {
        if (offset + 4 > bytes.size) return -1L
        return (bytes[offset].toLong() and 0xFF) or
            ((bytes[offset + 1].toLong() and 0xFF) shl 8) or
            ((bytes[offset + 2].toLong() and 0xFF) shl 16) or
            ((bytes[offset + 3].toLong() and 0xFF) shl 24)
    }

    /** Plain text, or LRC text when timestamps are present. */
    private fun textToLyrics(text: String): Lyrics? {
        val cleaned = text.replace("\u0000", "").trim()
        if (cleaned.isEmpty()) return null
        val synced = parseLrc(cleaned)
        if (synced.isNotEmpty()) return Lyrics(synced, synced = true)
        val lines = cleaned.lines().map { LyricLine(null, it) }
        return if (lines.any { it.text.isNotBlank() }) {
            Lyrics(lines, synced = false)
        } else {
            null
        }
    }

    // -- ID3v2 ----------------------------------------------------

    private fun parseId3v2(bytes: ByteArray): Lyrics? {
        if (bytes.size < 10) return null
        val major = bytes[3].toInt() and 0xFF
        val tagSize = synchsafe(bytes, 6)
        val end = minOf(bytes.size, 10 + tagSize)
        var offset = 10
        // Skip extended header (v2.3/v2.4 flag 0x40) conservatively:
        // frame scan below tolerates garbage by stopping.
        var plain: String? = null
        while (offset + 10 <= end) {
            val id = ascii(bytes, offset, 4)
            if (!id.all { it.isLetterOrDigit() }) break
            val frameSize = if (major >= 4) {
                synchsafe(bytes, offset + 4)
            } else {
                u32be(bytes, offset + 4).toInt()
            }
            if (frameSize <= 0 || offset + 10 + frameSize > end + 10) break
            val bodyStart = offset + 10
            val bodyEnd = minOf(end, bodyStart + frameSize)
            when (id) {
                "USLT" -> plain = decodeUslt(bytes, bodyStart, bodyEnd)
                "SYLT" -> {
                    val synced = decodeSylt(bytes, bodyStart, bodyEnd)
                    if (synced != null) return synced
                }
            }
            offset = bodyStart + frameSize
        }
        return plain?.let { textToLyrics(it) }
    }

    private fun synchsafe(bytes: ByteArray, offset: Int): Int {
        if (offset + 4 > bytes.size) return 0
        return ((bytes[offset].toInt() and 0x7F) shl 21) or
            ((bytes[offset + 1].toInt() and 0x7F) shl 14) or
            ((bytes[offset + 2].toInt() and 0x7F) shl 7) or
            (bytes[offset + 3].toInt() and 0x7F)
    }

    private fun charsetFor(encoding: Int): Charset = when (encoding) {
        1 -> Charsets.UTF_16
        2 -> Charsets.UTF_16BE
        3 -> Charsets.UTF_8
        else -> Charsets.ISO_8859_1
    }

    /** USLT: encoding(1) language(3) descriptor(NUL-term) text. */
    private fun decodeUslt(
        bytes: ByteArray,
        start: Int,
        end: Int,
    ): String? {
        if (end - start < 5) return null
        val encoding = bytes[start].toInt() and 0xFF
        val charset = charsetFor(encoding)
        val descriptorEnd = findTerminator(bytes, start + 4, end, encoding)
            ?: return null
        val textStart = descriptorEnd +
            if (encoding == 1 || encoding == 2) 2 else 1
        if (textStart >= end) return null
        return String(bytes, textStart, end - textStart, charset)
    }

    /** SYLT: encoding, language, timestamp format, content type, descriptor, then text+u32 pairs. */
    private fun decodeSylt(
        bytes: ByteArray,
        start: Int,
        end: Int,
    ): Lyrics? {
        if (end - start < 7) return null
        val encoding = bytes[start].toInt() and 0xFF
        val timestampFormat = bytes[start + 4].toInt() and 0xFF
        // 2 = milliseconds; 1 = MPEG frames (not convertible here).
        if (timestampFormat != 2) return null
        val charset = charsetFor(encoding)
        val descriptorEnd = findTerminator(bytes, start + 6, end, encoding)
            ?: return null
        var offset = descriptorEnd +
            if (encoding == 1 || encoding == 2) 2 else 1
        val lines = mutableListOf<LyricLine>()
        while (offset < end) {
            val textEnd = findTerminator(bytes, offset, end, encoding)
                ?: break
            val text = String(
                bytes, offset, textEnd - offset, charset,
            ).trim()
            val stampOffset = textEnd +
                if (encoding == 1 || encoding == 2) 2 else 1
            if (stampOffset + 4 > end) break
            val stampMs = u32be(bytes, stampOffset)
            if (text.isNotEmpty()) {
                lines += LyricLine(stampMs, text)
            }
            offset = stampOffset + 4
        }
        return if (lines.isNotEmpty()) {
            Lyrics(lines.sortedBy { it.startMs ?: 0L }, synced = true)
        } else {
            null
        }
    }

    private fun findTerminator(
        bytes: ByteArray,
        start: Int,
        end: Int,
        encoding: Int,
    ): Int? {
        if (encoding == 1 || encoding == 2) {
            var i = start
            while (i + 1 < end) {
                if (bytes[i] == 0.toByte() &&
                    bytes[i + 1] == 0.toByte()
                ) {
                    return i
                }
                i += 2
            }
            return null
        }
        for (i in start until end) {
            if (bytes[i] == 0.toByte()) return i
        }
        return null
    }

    // -- FLAC / Vorbis comments -----------------------------------

    private fun parseFlac(bytes: ByteArray): Lyrics? {
        var offset = 4
        while (offset + 4 <= bytes.size) {
            val header = bytes[offset].toInt() and 0xFF
            val isLast = header and 0x80 != 0
            val type = header and 0x7F
            val length = ((bytes[offset + 1].toInt() and 0xFF) shl 16) or
                ((bytes[offset + 2].toInt() and 0xFF) shl 8) or
                (bytes[offset + 3].toInt() and 0xFF)
            val bodyStart = offset + 4
            val bodyEnd = minOf(bytes.size, bodyStart + length)
            if (type == 4) {
                return parseVorbisComment(bytes, bodyStart, bodyEnd)
                    ?.let { textToLyrics(it) }
            }
            if (isLast) break
            offset = bodyStart + length
        }
        return null
    }

    /** Vendor string + count + length-prefixed KEY=value entries. */
    private fun parseVorbisComment(
        bytes: ByteArray,
        start: Int,
        end: Int,
    ): String? {
        var offset = start
        val vendorLength = u32le(bytes, offset).toInt()
        if (vendorLength < 0) return null
        offset += 4 + vendorLength
        val count = u32le(bytes, offset).toInt()
        if (count < 0 || count > 10_000) return null
        offset += 4
        repeat(count) {
            val length = u32le(bytes, offset).toInt()
            if (length < 0 || offset + 4 + length > end) return null
            val entry = String(
                bytes, offset + 4, length, Charsets.UTF_8,
            )
            val separator = entry.indexOf('=')
            if (separator > 0) {
                val key = entry.substring(0, separator).uppercase()
                if (key == "LYRICS" || key == "UNSYNCEDLYRICS" ||
                    key == "SYNCEDLYRICS"
                ) {
                    return entry.substring(separator + 1)
                }
            }
            offset += 4 + length
        }
        return null
    }

    /** Ogg: scan the first pages for a Vorbis/Opus comment packet. */
    private fun parseOggComments(bytes: ByteArray): Lyrics? {
        val markers = listOf("\u0003vorbis", "OpusTags")
        for (marker in markers) {
            val markerBytes = marker.toByteArray(Charsets.US_ASCII)
            val index = indexOf(bytes, markerBytes)
            if (index >= 0) {
                val commentStart = index + markerBytes.size
                // The comment body may be split across pages; the
                // bounded scan below only succeeds when it fits in
                // the bytes already read contiguously.
                parseVorbisComment(bytes, commentStart, bytes.size)
                    ?.let { return textToLyrics(it) }
            }
        }
        return null
    }

    private fun indexOf(bytes: ByteArray, needle: ByteArray): Int {
        if (needle.isEmpty() || bytes.size < needle.size) return -1
        outer@ for (i in 0..bytes.size - needle.size) {
            for (j in needle.indices) {
                if (bytes[i + j] != needle[j]) continue@outer
            }
            return i
        }
        return -1
    }

    // -- MP4 ©lyr --------------------------------------------------

    private fun parseMp4(bytes: ByteArray): Lyrics? {
        // © is 0xA9 in the atom type bytes: "\xA9lyr" then a data
        // atom (size + "data" + type flags + locale + text).
        val atom = byteArrayOf(0xA9.toByte(), 'l'.code.toByte(),
            'y'.code.toByte(), 'r'.code.toByte())
        var searchFrom = 0
        while (true) {
            val index = indexOf(
                bytes.copyOfRange(searchFrom, bytes.size), atom,
            )
            if (index < 0) return null
            val atomStart = searchFrom + index
            val dataStart = atomStart + 4
            if (dataStart + 16 <= bytes.size &&
                ascii(bytes, dataStart + 4, 4) == "data"
            ) {
                val dataSize = u32be(bytes, dataStart).toInt()
                val textStart = dataStart + 16
                val textEnd = if (dataSize > 16) {
                    minOf(bytes.size, dataStart + dataSize)
                } else {
                    bytes.size
                }
                if (textStart < textEnd) {
                    val text = String(
                        bytes, textStart, textEnd - textStart,
                        Charsets.UTF_8,
                    )
                    textToLyrics(text)?.let { return it }
                }
            }
            searchFrom = atomStart + 4
            if (searchFrom >= bytes.size) return null
        }
    }
}
