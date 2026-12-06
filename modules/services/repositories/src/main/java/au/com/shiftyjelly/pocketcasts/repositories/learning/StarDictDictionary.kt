package au.com.shiftyjelly.pocketcasts.repositories.learning

import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.GZIPInputStream

/**
 * Dependency-free reader for StarDict 2.4.2 dictionaries (Eudic/Kindle StarDict format).
 *
 * Layout:
 *   .ifo  - UTF-8 metadata (bookname, wordcount, sametypesequence, ...)
 *   .idx  - sorted entries: word (NUL terminated UTF-8) + uint32 BE offset + uint32 BE size
 *   .dict.dz - gzip-compressed record data; offset/size from .idx point into the *decompressed* stream
 *
 * Only the word -> (offset,size) index is kept in memory. Record payload is read on demand from a
 * decompressed cache file (created lazily on first lookup) so hex dictionaries do not blow up RAM.
 */
internal class StarDictDictionary private constructor(
    private val dictFile: File,
    private val cacheFile: File,
    private val bookName: String,
    private val wordToOffset: Map<String, Pair<Int, Int>>,
    private val isHtml: Boolean,
) : LocalDict {
    val displayName: String get() = bookName
    override val entryCount: Int get() = wordToOffset.size

    override fun lookup(word: String): DictionaryEntry? {
        val key = word.trim()
        val pos = wordToOffset[key.lowercase()] ?: return null
        val (offset, size) = pos
        val record = readRecord(offset, size) ?: return null
        val plain = if (isHtml) htmlToText(record) else textToPlain(record)
        val phonetic = extractPhonetic(record, plain)
        return DictionaryEntry(word = key, meaning = plain, phonetic = phonetic)
    }

    private fun readRecord(offset: Int, size: Int): String? {
        val file = ensureCache() ?: return null
        return try {
            RandomAccessFile(file, "r").use { raf ->
                if (offset < 0 || offset.toLong() + size > raf.length()) return null
                raf.seek(offset.toLong())
                val buf = ByteArray(size)
                raf.readFully(buf)
                String(buf, Charsets.UTF_8)
            }
        } catch (_: Exception) {
            null
        }
    }

    /** Decompress .dict.dz into a cache file once. Synchronized by caller via manager lock. */
    private fun ensureCache(): File? {
        if (cacheFile.exists() && cacheFile.length() > 0) return cacheFile
        val tmp = File(cacheFile.path + ".tmp")
        return try {
            val input = if (dictFile.name.endsWith(".dz")) {
                GZIPInputStream(BufferedInputStream(FileInputStream(dictFile)))
            } else {
                BufferedInputStream(FileInputStream(dictFile))
            }
            input.use { src ->
                tmp.outputStream().use { dst -> src.copyTo(dst) }
            }
            if (!tmp.renameTo(cacheFile)) {
                if (cacheFile.exists()) cacheFile.delete()
                tmp.renameTo(cacheFile)
            }
            cacheFile.takeIf { it.exists() }
        } catch (_: Exception) {
            tmp.delete()
            null
        }
    }

    companion object {
        /** Parse the .ifo + .idx. The .dict.dz is not decompressed until first lookup. */
        fun parse(base: File, cacheDir: File): StarDictDictionary {
            val ifo = File(base.path + ".ifo")
            val idx = File(base.path + ".idx")
            val dict = listOf(
                File(base.path + ".dict.dz"),
                File(base.path + ".dict"),
            ).firstOrNull { it.exists() } ?: error("StarDict data file not found")

            if (!ifo.exists() || !idx.exists()) error("StarDict ifo/idx not found")
            val props = ifo.readLines(Charsets.UTF_8)
                .filter { it.contains('=') }
                .associate { line ->
                    val i = line.indexOf('=')
                    line.substring(0, i).trim() to line.substring(i + 1).trim()
                }
            val bookName = props["bookname"] ?: base.name
            val isHtml = props["sametypesequence"].orEmpty().contains('h')

            val map = HashMap<String, Pair<Int, Int>>()
            FileInputStream(idx).use { input ->
                val data = input.readBytes()
                var pos = 0
                while (pos < data.size) {
                    var end = pos
                    while (end < data.size && data[end] != 0.toByte()) end++
                    if (end >= data.size) break
                    val word = String(data, pos, end - pos, Charsets.UTF_8)
                    pos = end + 1
                    if (pos + 8 > data.size) break
                    val offset = ByteBuffer.wrap(data, pos, 4).order(ByteOrder.BIG_ENDIAN).int
                    val size = ByteBuffer.wrap(data, pos + 4, 4).order(ByteOrder.BIG_ENDIAN).int
                    pos += 8
                    if (word.isNotEmpty()) map.putIfAbsent(word.lowercase(), offset to size)
                }
            }
            if (map.isEmpty()) error("No entries found in StarDict index")

            val cache = File(cacheDir, base.name + ".dict.cache")
            return StarDictDictionary(dict, cache, bookName, map, isHtml)
        }

        private val HTML_TAG = Regex("<[^>]+>")
        private fun htmlToText(html: String): String = html
            .replace(HTML_TAG, " ")
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace(Regex("[ \\t]{2,}"), " ")
            .trim()

        private fun textToPlain(text: String): String = text
            .replace('\r', ' ')
            .replace(Regex("[ \\t]{2,}"), " ")
            .trim()

        private val PHONETIC = Regex("[/\\[]([^\\[\\]/]{1,60})[/\\]]")
        private fun extractPhonetic(raw: String, plain: String): String {
            val inRaw = PHONETIC.find(raw)?.groupValues?.get(1)?.trim()
            if (!inRaw.isNullOrEmpty() && inRaw.any { it.code > 127 }) return inRaw
            return PHONETIC.find(plain)?.groupValues?.get(1)?.trim().orEmpty()
        }
    }
}
