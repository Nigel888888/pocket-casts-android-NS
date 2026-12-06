package au.com.shiftyjelly.pocketcasts.repositories.learning

import android.net.Uri

/** How the transcript double-tap word lookup is resolved. */
enum class LookupMode(val id: Int) {
    /** Prefer the imported local dictionary; fall back to Eudic when the word is absent. */
    LOCAL_THEN_EUDIC(0),
    /** Always open the Eudic floating peek window (does not leave the app). */
    EUDIC_PEEK(1),
    /** Always open the Eudic app on the word's entry. */
    EUDIC_APP(2),
    /** Only use the imported local dictionary; show "not found" when absent. */
    LOCAL_ONLY(3),
    ;

    companion object {
        fun fromId(id: Int): LookupMode = entries.firstOrNull { it.id == id } ?: LOCAL_THEN_EUDIC
    }
}

/** A local dictionary lookup result. */
data class DictionaryEntry(
    val word: String,
    val meaning: String,
    val phonetic: String = "",
)

/** Common surface implemented by every local dictionary reader (StarDict or MDX). */
internal interface LocalDict {
    val entryCount: Int
    fun lookup(word: String): DictionaryEntry?
}

/** Status of the currently active local dictionary. */
data class DictionaryInfo(
    val isLoaded: Boolean,
    val entryCount: Int,
    val fileName: String,
)

/** One imported dictionary in the local library. */
data class DictionaryMeta(
    val id: String,
    val displayName: String,
    val entryCount: Int,
)

/**
 * Word lookup for transcript double-tap: Eudic integration and user-imported local dictionaries.
 *
 * Multiple MDX dictionaries can be imported; one is active at a time for local lookups. No
 * dictionary data is bundled — the user imports their own files.
 */
interface DictionaryManager {
    val lookupMode: LookupMode
    fun setLookupMode(mode: LookupMode)

    val dictionaryInfo: DictionaryInfo

    /** All imported local dictionaries, most recently imported first. */
    val dictionaries: List<DictionaryMeta>

    /** Id of the currently active dictionary, or null when none is imported. */
    val activeDictionaryId: String?
    fun setActiveDictionary(id: String)

    /** Import an .mdx dictionary. Returns the number of entries imported. */
    suspend fun importDictionary(uri: Uri): Result<Int>

    /** Remove one imported dictionary by id. */
    suspend fun removeDictionary(id: String)

    /** Remove all imported dictionaries. */
    suspend fun clearDictionary()

    /** Exact lookup in the active local dictionary. */
    suspend fun lookupLocal(word: String): DictionaryEntry?

    /**
     * Open the word in Eudic.
     * @param usePeek true for the floating peek window, false to open the full app.
     */
    fun openInEudic(word: String, usePeek: Boolean): Result<Unit>

    /** Whether the Eudic app package is installed on this device. */
    fun isEudicInstalled(): Boolean
}
