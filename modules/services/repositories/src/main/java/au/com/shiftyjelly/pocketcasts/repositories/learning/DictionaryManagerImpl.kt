package au.com.shiftyjelly.pocketcasts.repositories.learning

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.AssetManager
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Word lookup for transcript double-tap: Eudic integration plus local dictionaries.
 *
 * Bundled StarDict dictionaries are copied from assets on first launch; user-imported MDX files
 * are added on demand. One dictionary is active at a time. Parsed indexes are cached in memory;
 * record payloads are read lazily so the dictionaries do not inflate the app heap.
 */
@Singleton
class DictionaryManagerImpl @Inject constructor(
    @ApplicationContext private val context: Context,
) : DictionaryManager {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("nsreader_dictionary", Context.MODE_PRIVATE)
    private val dictDir = File(context.filesDir, "nsreader_dictionary").apply { mkdirs() }
    private val starDir = File(dictDir, "stardict").apply { mkdirs() }
    private val mutex = Mutex()

    /** Parsed dictionary cache keyed by id. */
    private val cache = HashMap<String, LocalDict>()

    override val lookupMode: LookupMode
        get() = LookupMode.fromId(prefs.getInt(KEY_MODE, LookupMode.LOCAL_THEN_EUDIC.id))

    override fun setLookupMode(mode: LookupMode) {
        prefs.edit { putInt(KEY_MODE, mode.id) }
    }

    override val dictionaries: List<DictionaryMeta>
        get() = readOrder().mapNotNull { id ->
            val name = prefs.getString(nameKey(id), null) ?: return@mapNotNull null
            DictionaryMeta(id = id, displayName = name, entryCount = prefs.getInt(countKey(id), 0))
        }

    override val activeDictionaryId: String?
        get() {
            val id = prefs.getString(KEY_ACTIVE, null) ?: return null
            return id.takeIf { exists(id) }
        }

    override fun setActiveDictionary(id: String) {
        if (exists(id)) prefs.edit { putString(KEY_ACTIVE, id) }
    }

    override val dictionaryInfo: DictionaryInfo
        get() {
            val id = activeDictionaryId ?: return DictionaryInfo(false, 0, "")
            val name = prefs.getString(nameKey(id), id) ?: id
            return DictionaryInfo(true, prefs.getInt(countKey(id), 0), name)
        }

    private fun exists(id: String): Boolean {
        if (id.startsWith(BUILTIN_PREFIX)) {
            val key = id.removePrefix(BUILTIN_PREFIX)
            return File(starDir, "$key.idx").exists() && File(starDir, "$key.dict.dz").exists()
        }
        return File(dictDir, "$id.mdx").exists()
    }

    private fun readOrder(): List<String> =
        prefs.getString(KEY_ORDER, null)?.split(',').orEmpty().filter { it.isNotBlank() }

    /** Register all bundled StarDict dictionaries from assets on first launch. */
    private fun installBundledDictionaries() {
        if (prefs.getBoolean(KEY_BUNDLED_INSTALLED, false)) return
        val assets: AssetManager = context.assets
        val bundled = try {
            assets.list("stardict")?.filter { it.endsWith(".ifo") }.orEmpty()
        } catch (_: Exception) {
            emptyList()
        }
        for (ifoName in bundled) {
            val key = ifoName.removeSuffix(".ifo")
            val files = listOf("$key.ifo", "$key.idx", "$key.dict.dz", "$key.dict")
            var ok = true
            for (f in files) {
                try {
                    assets.open("stardict/$f").use { input ->
                        FileOutputStream(File(starDir, f)).use { output -> input.copyTo(output) }
                    }
                } catch (_: Exception) {
                    if (f != "$key.dict") ok = false // .dict (uncompressed) is optional
                }
            }
            if (!ok) {
                files.forEach { File(starDir, it).delete() }
                continue
            }
            val bookName = File(starDir, "$key.ifo").readLines(Charsets.UTF_8)
                .firstOrNull { it.startsWith("bookname=") }
                ?.removePrefix("bookname=")?.trim()?.takeIf { it.isNotBlank() }
                ?: key
            val wordCount = File(starDir, "$key.ifo").readLines(Charsets.UTF_8)
                .firstOrNull { it.startsWith("wordcount=") }
                ?.removePrefix("wordcount=")?.trim()?.toIntOrNull() ?: 0
            val id = BUILTIN_PREFIX + key
            val order = readOrder().toMutableList()
            if (!order.contains(id)) order.add(id)
            prefs.edit {
                putString(KEY_ORDER, order.joinToString(","))
                putString(nameKey(id), bookName)
                putInt(countKey(id), wordCount)
            }
        }
        if (prefs.getString(KEY_ACTIVE, null).isNullOrBlank() && readOrder().isNotEmpty()) {
            // Default to Collins5 if present, else the first bundled dictionary.
            val preferred = readOrder().firstOrNull { it.contains("collins", ignoreCase = true) }
                ?: readOrder().first()
            prefs.edit { putString(KEY_ACTIVE, preferred) }
        }
        prefs.edit { putBoolean(KEY_BUNDLED_INSTALLED, true) }
    }

    init {
        installBundledDictionaries()
    }

    override suspend fun importDictionary(uri: Uri): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val name = displayName(uri)?.takeIf { it.isNotBlank() }
                ?: "dictionary-${System.currentTimeMillis()}.mdx"
            val staged = File(dictDir, "incoming-${UUID.randomUUID()}.mdx.tmp")
            try {
                copyToCache(uri, staged)
                val parsed = MdxDictionary.parse(staged)
                val id = "dict_${UUID.randomUUID().toString().replace("-", "")}"
                mutex.withLock {
                    val final = File(dictDir, "$id.mdx")
                    if (!staged.renameTo(final)) error("Cannot save dictionary")
                    cache[id] = parsed.rebased(final)
                    val order = readOrder().toMutableList()
                    order.add(0, id)
                    prefs.edit {
                        putString(KEY_ORDER, order.joinToString(","))
                        putString(nameKey(id), name)
                        putInt(countKey(id), parsed.entryCount)
                        putString(KEY_ACTIVE, id)
                    }
                }
                parsed.entryCount
            } finally {
                staged.delete()
            }
        }
    }

    override suspend fun removeDictionary(id: String) = withContext(Dispatchers.IO) {
        mutex.withLock {
            cache.remove(id)
            if (id.startsWith(BUILTIN_PREFIX)) {
                val key = id.removePrefix(BUILTIN_PREFIX)
                listOf(".ifo", ".idx", ".dict.dz", ".dict", ".dict.cache").forEach { ext ->
                    File(starDir, "$key$ext").delete()
                }
            } else {
                File(dictDir, "$id.mdx").delete()
            }
            val order = readOrder().filterNot { it == id }
            prefs.edit {
                putString(KEY_ORDER, order.joinToString(","))
                remove(nameKey(id))
                remove(countKey(id))
            }
            if (activeDictionaryId == id) {
                prefs.edit { putString(KEY_ACTIVE, order.firstOrNull()) }
            }
        }
    }

    override suspend fun clearDictionary() = withContext(Dispatchers.IO) {
        mutex.withLock {
            readOrder().forEach { id ->
                cache.remove(id)
                if (id.startsWith(BUILTIN_PREFIX)) {
                    val key = id.removePrefix(BUILTIN_PREFIX)
                    listOf(".ifo", ".idx", ".dict.dz", ".dict", ".dict.cache").forEach { ext ->
                        File(starDir, "$key$ext").delete()
                    }
                } else {
                    File(dictDir, "$id.mdx").delete()
                }
            }
            prefs.edit {
                remove(KEY_ORDER)
                remove(KEY_ACTIVE)
                putBoolean(KEY_BUNDLED_INSTALLED, true) // don't reinstall after explicit clear
            }
        }
    }

    override suspend fun lookupLocal(word: String): DictionaryEntry? = withContext(Dispatchers.IO) {
        val key = word.trim()
        if (key.isEmpty()) return@withContext null
        val id = activeDictionaryId ?: return@withContext null
        val dict = mutex.withLock {
            cache[id] ?: loadSync(id)?.also { cache[id] = it }
        }
        dict?.lookup(key)?.let { it.copy(word = key) }
    }

    private fun loadSync(id: String): LocalDict? {
        return try {
            if (id.startsWith(BUILTIN_PREFIX)) {
                val key = id.removePrefix(BUILTIN_PREFIX)
                StarDictDictionary.parse(File(starDir, key), starDir)
            } else {
                val file = File(dictDir, "$id.mdx")
                if (file.exists()) MdxDictionary.parse(file) else null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun copyToCache(uri: Uri, out: File) {
        context.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(out).use { output -> input.copyTo(output) }
        } ?: error("Cannot open the selected file")
    }

    private fun displayName(uri: Uri): String? {
        val cursor = context.contentResolver.query(uri, null, null, null, null)
        return cursor?.use {
            val idx = it.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && it.moveToFirst()) it.getString(idx) else null
        }
    }

    override fun isEudicInstalled(): Boolean = try {
        @Suppress("DEPRECATION")
        context.packageManager.getPackageInfo(EUDIC_PACKAGE, 0) != null
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    override fun openInEudic(word: String, usePeek: Boolean): Result<Unit> = runCatching {
        val target = word.trim()
        val launched = if (usePeek && isEudicInstalled()) tryOpenPeek(target) else false
        if (!launched) openEudicApp(target)
    }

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

    private fun openEudicApp(word: String) {
        val encoded = Uri.encode(word)
        val schemeIntent = Intent(Intent.ACTION_VIEW, Uri.parse("eudic://dict/$encoded")).apply {
            setPackage(EUDIC_PACKAGE)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(schemeIntent)
        } catch (_: Exception) {
            val market = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$EUDIC_PACKAGE")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(market)
        }
    }

    companion object {
        private const val KEY_MODE = "lookup_mode"
        private const val KEY_ORDER = "dictionary_order"
        private const val KEY_ACTIVE = "dictionary_active"
        private const val KEY_BUNDLED_INSTALLED = "bundled_installed"
        private const val BUILTIN_PREFIX = "builtin_"
        private const val EUDIC_PACKAGE = "com.eusoft.eudic"
        private const val EUDIC_PEEK_ACTIVITY = "com.eusoft.dict.activity.dict.LightpeekActivity"

        private fun nameKey(id: String) = "dict_name_$id"
        private fun countKey(id: String) = "dict_count_$id"
    }
}
