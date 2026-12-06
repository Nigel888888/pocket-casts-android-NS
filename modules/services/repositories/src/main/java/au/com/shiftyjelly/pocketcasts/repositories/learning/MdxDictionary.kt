package au.com.shiftyjelly.pocketcasts.repositories.learning

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.Charset
import java.util.zip.Inflater
import java.util.zip.InflaterInputStream
import java.io.ByteArrayInputStream

/**
 * Lightweight, dependency-free reader for the common (non-encrypted) MDX 2.0 dictionary format
 * used by Eudic/Mdict. Only the key index is held in memory; record blocks are inflated on demand
 * so a large dictionary does not blow up the app's heap.
 *
 * Supported: compression type 0 (none) and 1 (raw zlib/deflate); UTF-16 and UTF-8 encodings.
 * Encrypted dictionaries and LZO/zstd/bzip2 compression are intentionally rejected with a clear
 * error rather than silently producing wrong results.
 */
internal class MdxDictionary private constructor(
    private val file: File,
    private val encoding: Charset,
    private val compressionType: Int,
    private val keys: List<String>,
    private val keyToIndex: Map<String, Int>,
    /** number of keys (== number of records) in each block pair */
    private val keysPerBlock: IntArray,
    /** file offset of each record block's compressed payload */
    private val recordOffsets: LongArray,
    /** (compressedSize, compressionId) for each record block */
    private val recordBlocks: Array<IntArray>,
) : LocalDict {
    override val entryCount: Int get() = keys.size

    /** Rebind the parsed index to a new path (e.g. after a temp file is renamed into place). */
    internal fun rebased(newFile: File): MdxDictionary = MdxDictionary(
        file = newFile,
        encoding = encoding,
        compressionType = compressionType,
        keys = keys,
        keyToIndex = keyToIndex,
        keysPerBlock = keysPerBlock,
        recordOffsets = recordOffsets,
        recordBlocks = recordBlocks,
    )

    override fun lookup(word: String): DictionaryEntry? {
        val key = word.trim()
        val index = keyToIndex[key.lowercase()] ?: return null
        val record = recordAt(index) ?: return null
        val plain = htmlToText(record)
        val phonetic = extractPhonetic(record, plain)
        return DictionaryEntry(word = key, meaning = plain, phonetic = phonetic)
    }

    private fun recordAt(index: Int): String? {
        var block = 0
        var base = 0
        while (block < keysPerBlock.size && index >= base + keysPerBlock[block]) {
            base += keysPerBlock[block]
            block++
        }
        if (block >= recordOffsets.size) return null
        val recordIndex = index - base
        val (size, compId) = recordBlocks[block][0] to recordBlocks[block][1]
        return try {
            RandomAccessFile(file, "r").use { raf ->
                raf.seek(recordOffsets[block])
                val payload = ByteArray(size)
                raf.readFully(payload)
                val inflated = inflateIfNeeded(payload, compId, size)
                val text = String(inflated, encoding)
                val records = text.split('\u0000')
                records.getOrNull(recordIndex)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun inflateIfNeeded(payload: ByteArray, compId: Int, expectedSize: Int): ByteArray {
        // MDX block compression ids match the header's CompressionType for unencrypted files.
        val useZlib = when (compId) {
            0 -> false
            1 -> true
            // Some dictionaries store -1/0x80000000 to mean "use header type".
            -1, Int.MIN_VALUE -> compressionType == 1
            else -> compressionType == 1
        }
        if (!useZlib) return payload
        return try {
            InflaterInputStream(ByteArrayInputStream(payload)).use { it.readBytes() }
        } catch (_: Exception) {
            // Raw deflate fallback (MDX uses zlib stream, but be tolerant).
            val inflater = Inflater()
            try {
                inflater.setInput(payload)
                val out = ByteArray(maxOf(expectedSize, 4096))
                val count = inflater.inflate(out)
                if (count > 0) out.copyOf(count) else payload
            } finally {
                inflater.end()
            }
        }
    }

    companion object {
        private val UTF16 = Charset.forName("UTF-16LE")
        private val UTF8 = Charsets.UTF_8

        /** Parse [file] into an in-memory key index. Throws with a human-readable message on failure. */
        fun parse(file: File): MdxDictionary {
            if (!file.exists()) error("Dictionary file not found")
            RandomAccessFile(file, "r").use { raf ->
                val headerSize = readIntBE(raf)
                if (headerSize <= 0 || headerSize > 8 * 1024 * 1024) error("Invalid MDX header")
                val headerBytes = ByteArray(headerSize)
                raf.readFully(headerBytes)
                val header = String(headerBytes, UTF16)

                if (header.contains("<EncryptedKey", ignoreCase = true) ||
                    header.contains("<RegisterBy", ignoreCase = true) &&
                    header.contains("encrypt", ignoreCase = true)
                ) {
                    error("Encrypted MDX dictionaries are not supported")
                }

                val compressionType = regexInt(header, "CompressionType") ?: 0
                if (compressionType !in setOf(0, 1)) {
                    error("Unsupported MDX compression type $compressionType (only none/zlib supported)")
                }
                val encoding = when {
                    header.contains("UTF-8", ignoreCase = true) ||
                        header.contains("UTF8", ignoreCase = true) -> UTF8
                    else -> UTF16
                }
                val keyInfoDecompSize = regexInt(header, "KeyBlockInfoDecompSize") ?: 0

                // Key block info block: first 4 bytes = (size | encryption flag).
                val rawInfoSize = readIntBE(raf)
                val infoSize = rawInfoSize and 0x0FFFFFFF
                if (infoSize <= 0 || infoSize > 64 * 1024 * 1024) error("Invalid key block info size")
                val infoPayload = ByteArray(infoSize)
                raf.readFully(infoPayload)
                val keyInfo: ByteArray
                if (compressionType == 1 && keyInfoDecompSize > 0) {
                    keyInfo = inflateRaw(infoPayload, keyInfoDecompSize)
                } else if (compressionType == 1) {
                    keyInfo = inflateRaw(infoPayload, -1)
                } else {
                    keyInfo = infoPayload
                }

                val info = ByteBuffer.wrap(keyInfo).order(ByteOrder.BIG_ENDIAN)
                val blockCount = info.int
                val entryCount = info.int
                if (blockCount <= 0 || entryCount <= 0 || blockCount > 100_000 || entryCount > 5_000_000) {
                    error("Invalid MDX block/entry counts")
                }
                info.int // keyBlockInfo size
                info.int // key block total size
                val firstKeySize = info.int
                val lastKeySize = info.int
                if (firstKeySize < 0 || firstKeySize > 4096 || lastKeySize < 0 || lastKeySize > 4096) {
                    error("Invalid MDX key sizes")
                }
                info.position(info.position() + firstKeySize + lastKeySize)

                data class Block(val compSize: Int, val compId: Int)
                val keyBlocks = ArrayList<Block>(blockCount)
                repeat(blockCount) {
                    val lastKeyLen = info.short.toInt() and 0xFFFF
                    info.position(info.position() + lastKeyLen)
                    val compSize = info.int
                    val compId = info.int
                    if (compSize <= 0) error("Invalid key block size")
                    keyBlocks.add(Block(compSize, compId))
                }

                val keys = ArrayList<String>(entryCount)
                // Exact per-block key counts: MDX pairs key block i with record block i, so we
                // must know precisely how many keys each block contributed (blocks are not even).
                val parsedKeysPerBlock = IntArray(blockCount)
                keyBlocks.forEachIndexed { blockIndex, block ->
                    val payload = ByteArray(block.compSize)
                    raf.readFully(payload)
                    val inflated = if (block.compId == 0) payload else inflateRaw(payload, -1)
                    val text = String(inflated, encoding)
                    var count = 0
                    text.split('\u0000').forEach { k ->
                        if (k.isNotEmpty()) {
                            keys.add(k)
                            count++
                        }
                    }
                    parsedKeysPerBlock[blockIndex] = count
                }
                if (keys.isEmpty()) error("No entries found in MDX key blocks")

                val keyToIndex = HashMap<String, Int>(keys.size * 2)
                keys.forEachIndexed { idx, key ->
                    keyToIndex.putIfAbsent(key.lowercase(), idx)
                }

                // Record blocks: 8-byte header (compSize, compId) followed by payload.
                val recordOffsets = LongArray(blockCount)
                val recordBlocks = Array(blockCount) { IntArray(2) }
                repeat(blockCount) { i ->
                    val compSize = readIntBE(raf)
                    val compId = readIntBE(raf)
                    if (compSize <= 0 || compSize > 512 * 1024 * 1024) error("Invalid record block size")
                    recordBlocks[i][0] = compSize
                    recordBlocks[i][1] = compId
                    recordOffsets[i] = raf.filePointer
                    raf.seek(raf.filePointer + compSize)
                }

                return MdxDictionary(
                    file = file,
                    encoding = encoding,
                    compressionType = compressionType,
                    keys = keys,
                    keyToIndex = keyToIndex,
                    keysPerBlock = parsedKeysPerBlock,
                    recordOffsets = recordOffsets,
                    recordBlocks = recordBlocks,
                )
            }
        }

        private fun readIntBE(raf: RandomAccessFile): Int {
            val b = ByteArray(4)
            raf.readFully(b)
            return ByteBuffer.wrap(b).order(ByteOrder.BIG_ENDIAN).int
        }

        private fun inflateRaw(payload: ByteArray, expectedSize: Int): ByteArray {
            return try {
                InflaterInputStream(ByteArrayInputStream(payload)).use { it.readBytes() }
            } catch (_: Exception) {
                val inflater = Inflater()
                try {
                    inflater.setInput(payload)
                    val out = ByteArray(if (expectedSize > 0) expectedSize else maxOf(payload.size * 4, 4096))
                    val count = inflater.inflate(out)
                    if (count > 0) out.copyOf(count) else error("Cannot inflate MDX block")
                } finally {
                    inflater.end()
                }
            }
        }

        private fun regexInt(header: String, tag: String): Int? {
            val m = Regex("<$tag[^>]*>\\s*(\\d+)\\s*</$tag>", RegexOption.IGNORE_CASE).find(header)
            return m?.groupValues?.get(1)?.toIntOrNull()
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

        private val PHONETIC = Regex("[/\\[]([^\\[\\]/]{1,60})[/\\]]")
        private fun extractPhonetic(raw: String, plain: String): String {
            // Prefer an IPA-looking token in the raw markup, otherwise from the plain text.
            val inRaw = PHONETIC.find(raw)?.groupValues?.get(1)?.trim()
            if (!inRaw.isNullOrEmpty() && inRaw.any { it.code > 127 }) return inRaw
            return PHONETIC.find(plain)?.groupValues?.get(1)?.trim().orEmpty()
        }
    }
}
