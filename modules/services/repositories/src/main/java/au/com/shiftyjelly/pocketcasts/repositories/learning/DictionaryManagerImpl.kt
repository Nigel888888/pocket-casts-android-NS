package au.com.shiftyjelly.pocketcasts.repositories.learning

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

@Singleton
class DictionaryManagerImpl @Inject constructor(
    @ApplicationContext private val context: Context,
) : DictionaryManager {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("nsreader_dictionary", Context.MODE_PRIVATE)
    private val dictFile = File(context.filesDir, "local_dictionary.tsv")
    private val mutex = Mutex()

    @Volatile
    private var cache: Map<String, DictionaryEntry>? = null

    override val lookupMode: LookupMode
        get() = LookupMode.fromId(prefs.getInt(KEY_MODE, LookupMode.LOCAL_THEN_EUDIC.id))

    override fun setLookupMode(mode: LookupMode) {
        prefs.edit { putInt(KEY_MODE, mode.id) }
    }

    override val dictionaryInfo: DictionaryInfo
        get() {
            val map = cache ?: loadSync()
            return DictionaryInfo(
                isLoaded = map.isNotEmpty(),
                entryCount = map.size,
                fileName = dictFile.name,
            )
        }

    override suspend fun importDictionary(uri: Uri): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val parsed = LinkedHashMap<String, DictionaryEntry>()
            context.contentResolver.openInputStream(uri)?.use { input ->
                BufferedReader(InputStreamReader(input, Charsets.UTF_8)).use { reader ->
                    reader.lineSequence().forEach { raw ->
                        val line = raw.trim().trimStart('\uFEFF')
                        if (line.isEmpty() || line.startsWith("#")) return@forEach
                        val entry = parseLine(line) ?: return@forEach
                        if (entry.word.isNotEmpty() && entry.meaning.isNotEmpty()) {
                            parsed[entry.word.lowercase(Locale.ROOT)] = entry
                        }
                    }
                }
            } ?: error("Cannot open the selected file")

            if (parsed.isEmpty()) error("No entries found. Expected one 'word<TAB>meaning' per line.")

            mutex.withLock {
                // Write atomically: temp then rename. Columns: word, meaning, phonetic (optional).
                val tmp = File(context.filesDir, "local_dictionary.tsv.tmp")
                tmp.bufferedWriter(Charsets.UTF_8).use { out ->
                    parsed.values.forEach { entry ->
                        out.write(entry.word)
                        out.write("\t")
                        out.write(entry.meaning.replace('\n', ' '))
                        out.write("\t")
                        out.write(entry.phonetic.replace('\n', ' '))
                        out.newLine()
                    }
                }
                if (dictFile.exists() && !dictFile.delete()) error("Cannot replace existing dictionary")
                if (!tmp.renameTo(dictFile)) error("Cannot save dictionary")
                cache = parsed
            }
            parsed.size
        }
    }

    override suspend fun clearDictionary() = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (dictFile.exists()) dictFile.delete()
            cache = emptyMap()
        }
    }

    override suspend fun lookupLocal(word: String): DictionaryEntry? = withContext(Dispatchers.IO) {
        val key = word.trim().lowercase(Locale.ROOT)
        if (key.isEmpty()) return@withContext null
        val map = cache ?: loadSync()
        map[key]?.let { it.copy(word = word.trim()) }
    }

    private fun loadSync(): Map<String, DictionaryEntry> {
        if (!dictFile.exists()) return emptyMap<String, DictionaryEntry>().also { cache = it }
        val map = HashMap<String, DictionaryEntry>()
        dictFile.bufferedReader(Charsets.UTF_8).use { reader ->
            reader.lineSequence().forEach { line ->
                val parts = line.split('\t', limit = 3)
                if (parts.size >= 2 && parts[0].isNotBlank()) {
                    map[parts[0].lowercase(Locale.ROOT)] = DictionaryEntry(
                        word = parts[0],
                        meaning = parts[1],
                        phonetic = parts.getOrNull(2).orEmpty(),
                    )
                }
            }
        }
        return map.also { cache = it }
    }

    /** Parse a TSV line (word, meaning, phonetic) or a JSON object with word/meaning/phonetic keys. */
    private fun parseLine(line: String): DictionaryEntry? {
        val tab = line.indexOf('\t')
        if (tab > 0) {
            val parts = line.split('\t', limit = 3)
            return DictionaryEntry(
                word = parts[0].trim(),
                meaning = parts[1].trim(),
                phonetic = parts.getOrNull(2)?.trim().orEmpty(),
            )
        }
        if (line.startsWith("{") && line.endsWith("}")) {
            val word = jsonValue(line, "word")
            val meaning = jsonValue(line, "meaning")
            if (word != null && meaning != null) {
                return DictionaryEntry(
                    word = word,
                    meaning = meaning,
                    phonetic = jsonValue(line, "phonetic") ?: jsonValue(line, "ipa").orEmpty(),
                )
            }
        }
        return null
    }

    private fun jsonValue(json: String, key: String): String? {
        val pattern = "\"$key\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"".toRegex()
        return pattern.find(json)?.groupValues?.get(1)
            ?.replace("\\\"", "\"")
            ?.replace("\\\\", "\\")
            ?.replace("\\n", "\n")
    }

    override fun isEudicInstalled(): Boolean = try {
        @Suppress("DEPRECATION")
        context.packageManager.getPackageInfo(EUDIC_PACKAGE, 0) != null
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    override fun openInEudic(word: String, usePeek: Boolean): Result<Unit> = runCatching {
        val target = word.trim()
        val launched = if (usePeek && isEudicInstalled()) {
            tryOpenPeek(target)
        } else {
            false
        }
        if (!launched) {
            openEudicApp(target)
        }
    }

    /** Eudic floating peek via ACTION_PROCESS_TEXT; does not leave the current app. */
    private fun tryOpenPeek(word: String): Boolean = try {
        val intent = Intent(Intent.ACTION_PROCESS_TEXT).apply {
            component = android.content.ComponentName(EUDIC_PACKAGE, EUDIC_PEEK_ACTIVITY)
            type = "text/plain"
            putExtra(Intent.EXTRA_PROCESS_TEXT, word)
            putExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, true)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        true
    } catch (_: Exception) {
        false
    }

    /** Open the Eudic app (or its-market fallback) on the word's entry. */
    private fun openEudicApp(word: String) {
        val encoded = Uri.encode(word)
        val schemeIntent = Intent(Intent.ACTION_VIEW, Uri.parse("eudic://dict/$encoded")).apply {
            setPackage(EUDIC_PACKAGE)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(schemeIntent)
        } catch (_: Exception) {
            // Last resort: open the market listing so the user can install Eudic.
            val market = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$EUDIC_PACKAGE")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(market)
        }
    }

    companion object {
        private const val KEY_MODE = "lookup_mode"
        private const val EUDIC_PACKAGE = "com.eusoft.eudic"
        private const val EUDIC_PEEK_ACTIVITY = "com.eusoft.dict.activity.dict.LightpeekActivity"
    }
}
