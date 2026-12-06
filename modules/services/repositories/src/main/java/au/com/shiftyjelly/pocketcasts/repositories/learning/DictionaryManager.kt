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

/** Status of the user-imported local dictionary. */
data class DictionaryInfo(
    val isLoaded: Boolean,
    val entryCount: Int,
    val fileName: String,
)

/**
 * Word lookup for transcript double-tap: Eudic integration and a lightweight user-imported
 * local dictionary. No dictionary data is bundled — the user imports their own word list.
 */
interface DictionaryManager {
    val lookupMode: LookupMode
    fun setLookupMode(mode: LookupMode)

    val dictionaryInfo: DictionaryInfo

    /** Import a UTF-8 TSV/JSON word list (one "word<TAB>meaning" per line). Returns entry count. */
    suspend fun importDictionary(uri: Uri): Result<Int>

    /** Remove the imported local dictionary. */
    suspend fun clearDictionary()

    /** Exact lookup in the local dictionary. */
    suspend fun lookupLocal(word: String): DictionaryEntry?

    /**
     * Open the word in Eudic.
     * @param usePeek true for the floating peek window, false to open the full app.
     */
    fun openInEudic(word: String, usePeek: Boolean): Result<Unit>

    /** Whether the Eudic app package is installed on this device. */
    fun isEudicInstalled(): Boolean
}
