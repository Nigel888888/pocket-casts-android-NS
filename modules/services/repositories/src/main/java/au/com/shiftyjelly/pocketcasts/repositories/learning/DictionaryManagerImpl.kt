package au.com.shiftyjelly.pocketcasts.repositories.learning

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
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
 * Word lookup for transcript double-tap: Eudic integration plus user-imported local dictionaries.
 *
 * Multiple MDX dictionaries can be imported; one is active at a time. Metadata lives in
 * SharedPreferences, each dictionary file lives in filesDir/nsreader_dictionary/<id>.mdx. Parsed
 * key indexes are cached in memory; record blocks are inflated on demand by [MdxDictionary].
 */
@Singleton
class DictionaryManagerImpl @Inject constructor(
    @ApplicationContext private val context: Context,
) : DictionaryManager {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("nsreader_dictionary", Context.MODE_PRIVATE)
    private val dictDir = File(context.filesDir, "nsreader_dictionary").apply { mkdirs() }
    private val mutex = Mutex()

    /** Parsed dictionary cache keyed by id. */
    private val cache = HashMap<String, MdxDictionary>()

    override val lookupMode: LookupMode
        get() = LookupMode.fromId(prefs.getInt(KEY_MODE, LookupMode.LOCAL_THEN_EUDIC.id))

    override fun setLookupMode(mode: LookupMode) {
        prefs.edit { putInt(KEY_MODE, mode.id) }
    }

    override val dictionaries: List<DictionaryMeta>
        get() = readOrder().mapNotNull { id ->
            val name = prefs.getString(nameKey(id), null) ?: return@mapNotNull null
            val count = prefs.getInt(countKey(id), 0)
            DictionaryMeta(id = id, displayName = name, entryCount = count)
        }

    override val activeDictionaryId: String?
        get() {
            val id = prefs.getString(KEY_ACTIVE, null) ?: return null
            return id.takeIf { dictFile(it).exists() }
        }

    override fun setActiveDictionary(id: String) {
        if (dictFile(id).exists()) prefs.edit { putString(KEY_ACTIVE, id) }
    }

    override val dictionaryInfo: DictionaryInfo
        get() {
            val id = activeDictionaryId
            if (id == null) return DictionaryInfo(false, 0, "")
            val name = prefs.getString(nameKey(id), id) ?: id
            return DictionaryInfo(true, prefs.getInt(countKey(id), 0), name)
        }

    private fun dictFile(id: String) = File(dictDir, "$id.mdx")

    private fun readOrder(): List<String> =
        prefs.getString(KEY_ORDER, null)?.split(',').orEmpty().filter { it.isNotBlank() }

    override suspend fun importDictionary(uri: Uri): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val name = displayName(uri)?.takeIf { it.isNotBlank() }
                ?: "dictionary-${System.currentTimeMillis()}.mdx"
            val staged = File(dictDir, "incoming-${UUID.randomUUID()}.mdx.tmp")
            try {
                copyToCache(uri, staged)
                // Validate by parsing before committing anything.
                val parsed = MdxDictionary.parse(staged)
                val id = "dict_${UUID.randomUUID().toString().replace("-", "")}"
                mutex.withLock {
                    val final = dictFile(id)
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
            dictFile(id).delete()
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
                dictFile(id).delete()
            }
            prefs.edit {
                remove(KEY_ORDER)
                remove(KEY_ACTIVE)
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

    private fun loadSync(id: String): MdxDictionary? {
        val file = dictFile(id)
        if (!file.exists()) return null
        return try {
            MdxDictionary.parse(file)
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
        private const val EUDIC_PACKAGE = "com.eusoft.eudic"
        private const val EUDIC_PEEK_ACTIVITY = "com.eusoft.dict.activity.dict.LightpeekActivity"

        private fun nameKey(id: String) = "dict_name_$id"
        private fun countKey(id: String) = "dict_count_$id"
    }
}
