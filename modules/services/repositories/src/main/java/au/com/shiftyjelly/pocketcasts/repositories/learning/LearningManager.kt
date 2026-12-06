package au.com.shiftyjelly.pocketcasts.repositories.learning

import au.com.shiftyjelly.pocketcasts.models.entity.SavedQuote
import au.com.shiftyjelly.pocketcasts.models.entity.VocabularyItem
import kotlinx.coroutines.flow.Flow

/** Result of saving a selected transcript text to one of the learning collections. */
sealed interface SaveResult {
    data class Saved(val uuid: String, val isNew: Boolean) : SaveResult
    data object Failed : SaveResult
}

/** Grade for a spaced-repetition review, aligned with the four Pico review buttons. */
enum class ReviewGrade {
    Again,
    Hard,
    Good,
    Easy,
}

interface LearningManager {
    // Vocabulary
    fun observeVocabulary(query: String, onlyStarred: Boolean): Flow<List<VocabularyItem>>
    fun observeVocabularyStarred(): Flow<List<VocabularyItem>>
    fun observeDueCount(): Flow<Int>
    suspend fun saveWord(
        word: String,
        sourceEpisodeUuid: String,
        sourcePodcastUuid: String,
        sourceTitle: String,
        definition: String = "",
        phonetic: String = "",
        exampleSentence: String = "",
        allowDuplicate: Boolean = false,
    ): SaveResult
    suspend fun updateWord(item: VocabularyItem)
    suspend fun deleteWord(uuid: String)
    suspend fun setWordStarred(uuid: String, starred: Boolean)
    suspend fun reviewWord(uuid: String, grade: ReviewGrade)
    suspend fun findWord(word: String): VocabularyItem?
    suspend fun getWord(uuid: String): VocabularyItem?
    suspend fun explainWord(uuid: String): Result<AiExplanation>

    // Quotes
    fun observeQuotes(query: String, onlyStarred: Boolean): Flow<List<SavedQuote>>
    fun observeQuotesStarred(): Flow<List<SavedQuote>>
    suspend fun saveQuote(
        text: String,
        sourceEpisodeUuid: String,
        sourcePodcastUuid: String,
        sourceTitle: String,
        playbackPositionMs: Long = -1L,
        allowDuplicate: Boolean = false,
    ): SaveResult
    suspend fun updateQuote(item: SavedQuote)
    suspend fun deleteQuote(uuid: String)
    suspend fun setQuoteStarred(uuid: String, starred: Boolean)
    suspend fun findQuote(text: String): SavedQuote?
    suspend fun getQuote(uuid: String): SavedQuote?
    suspend fun explainQuote(uuid: String): Result<AiExplanation>

    // Export
    suspend fun exportVocabularyAnki(): String
    suspend fun exportVocabularyCsv(): String
    suspend fun exportQuotesPlain(): String
    suspend fun exportQuotesClippings(): String
    suspend fun exportQuotesAnki(): String

    // AI explanation configuration (values are stored in private prefs, never in source)
    val aiEndpoint: String
    val aiModel: String
    val hasAiKey: Boolean
    fun getAiKey(): String
    fun setAiConfig(endpoint: String, apiKey: String, model: String)
}
