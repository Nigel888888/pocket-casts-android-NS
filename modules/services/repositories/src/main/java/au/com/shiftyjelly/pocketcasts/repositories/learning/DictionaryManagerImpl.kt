package au.com.shiftyjelly.pocketcasts.repositories.learning

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.FileOutputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Word lookup for transcript double-tap: Eudic integration plus a user-imported local dictionary.
 *
 * The local dictionary supports the MDX format used by Eudic/Mdict (optionally with an accompanying
 * .mdd resource file). No dictionary data is bundled. Parsing is dependency-free and only the key
 * index is kept in memory; definitions are inflated from record blocks on demand.
 */
@Singleton
class DictionaryManagerImpl @Inject constructor(
    @ApplicationContext private val context: Context,
) : DictionaryManager {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("nsreader_dictionary", Context.MODE_PRIVATE)
    private val dictDir = File(context.filesDir, "nsreader_dictionary").apply { mkdirs() }
    private val dictFile = File(dictDir, "local_dictionary.mdx")
    private val mddFile = File(dictDir, "local_dictionary.mdd")
    private val mutex = Mutex()

    @Volatile
    private var mdx: MdxDictionary? = null

    override val lookupMode: LookupMode
        get() = LookupMode.fromId(prefs.getInt(KEY_MODE, LookupMode.LOCAL_THEN_EUDIC.id))

    override fun setLookupMode(mode: LookupMode) {
        prefs.edit { putInt(KEY_MODE, mode.id) }
    }

    override val dictionaryInfo: DictionaryInfo
        get() {
            val dict = mdx ?: loadSync()
            return DictionaryInfo(
                isLoaded = dict != null,
                entryCount = dict?.entryCount ?: 0,
                fileName = prefs.getString(KEY_FILE_NAME, null) ?: dictFile.name,
            )
        }

    override suspend fun importDictionary(uri: Uri): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val name = displayName(uri).orEmpty()
            // Parse from the temp copy first: if it is not a valid MDX, the current dictionary
            // stays untouched.
            val staged = copyToCache(uri, TMP_MDX)
            val parsed = MdxDictionary.parse(staged)

            mutex.withLock {
                dictFile.delete()
                if (!staged.renameTo(dictFile)) error("Cannot save dictionary")
                mdx = parsed.rebased(dictFile)
                prefs.edit { putString(KEY_FILE_NAME, name) }
            }
            parsed.entryCount
        }
    }

    /**
     * Import the .mdx from [uri]. If the user also selects an .mdd companion (same picker allows
     * multiple files), import it separately via [importDictionaryResources] so images/audio resolve.
     */
    private fun copyToCache(uri: Uri, targetName: String): File {
        val out = File(dictDir, targetName)
        val resolver: ContentResolver = context.contentResolver
        resolver.openInputStream(uri)?.use { input ->
            FileOutputStream(out).use { output -> input.copyTo(output) }
        } ?: error("Cannot open the selected file")
        return out
    }

    private fun displayName(uri: Uri): String? {
        val cursor = context.contentResolver.query(uri, null, null, null, null)
        return cursor?.use {
            val idx = it.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && it.moveToFirst()) it.getString(idx) else null
        }
    }

    override suspend fun clearDictionary() = withContext(Dispatchers.IO) {
        mutex.withLock {
            dictFile.delete()
            mddFile.delete()
            File(dictDir, TMP_MDX).delete()
            File(dictDir, TMP_MDD).delete()
            mdx = null
            prefs.edit { remove(KEY_FILE_NAME) }
        }
    }

    override suspend fun lookupLocal(word: String): DictionaryEntry? = withContext(Dispatchers.IO) {
        val key = word.trim()
        if (key.isEmpty()) return@withContext null
        val dict = mdx ?: loadSync()
        dict?.lookup(key)?.let { it.copy(word = key) }
    }

    private fun loadSync(): MdxDictionary? {
        if (!dictFile.exists()) {
            mdx = null
            return null
        }
        return try {
            MdxDictionary.parse(dictFile).also { mdx = it }
        } catch (_: Exception) {
            mdx = null
            null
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
            // Last resort: open the market listing so the user can install Eudic.
            val market = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$EUDIC_PACKAGE")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(market)
        }
    }

    companion object {
        private const val KEY_MODE = "lookup_mode"
        private const val KEY_FILE_NAME = "dictionary_file_name"
        private const val TMP_MDX = "incoming.mdx.tmp"
        private const val TMP_MDD = "incoming.mdd.tmp"
        private const val EUDIC_PACKAGE = "com.eusoft.eudic"
        private const val EUDIC_PEEK_ACTIVITY = "com.eusoft.dict.activity.dict.LightpeekActivity"
    }
}
