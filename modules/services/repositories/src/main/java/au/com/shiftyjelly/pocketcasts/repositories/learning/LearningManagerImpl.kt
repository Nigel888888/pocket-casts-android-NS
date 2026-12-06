package au.com.shiftyjelly.pocketcasts.repositories.learning

import au.com.shiftyjelly.pocketcasts.models.db.dao.SavedQuoteDao
import au.com.shiftyjelly.pocketcasts.models.db.dao.VocabularyDao
import au.com.shiftyjelly.pocketcasts.models.entity.SavedQuote
import au.com.shiftyjelly.pocketcasts.models.entity.VocabularyItem
import java.util.Date
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first

@Singleton
class LearningManagerImpl @Inject constructor(
    private val vocabularyDao: VocabularyDao,
    private val savedQuoteDao: SavedQuoteDao,
    private val aiExplainClient: AiExplainClient,
) : LearningManager {

    override fun observeVocabulary(query: String, onlyStarred: Boolean): Flow<List<VocabularyItem>> =
        vocabularyDao.search(query, onlyStarred)

    override fun observeVocabularyStarred(): Flow<List<VocabularyItem>> = vocabularyDao.observeStarred()

    override fun observeDueCount(): Flow<Int> = vocabularyDao.observeDueCount(Date().time)

    override suspend fun saveWord(
        word: String,
        sourceEpisodeUuid: String,
        sourcePodcastUuid: String,
        sourceTitle: String,
        definition: String,
        phonetic: String,
        exampleSentence: String,
        allowDuplicate: Boolean,
    ): SaveResult {
        val trimmed = word.trim()
        if (trimmed.isEmpty()) return SaveResult.Failed
        if (!allowDuplicate) {
            findWord(trimmed)?.let { return SaveResult.Saved(it.uuid, false) }
        }
        val item = VocabularyItem(
            word = trimmed,
            definition = definition.trim(),
            phonetic = phonetic.trim(),
            exampleSentence = exampleSentence.trim(),
            sourceEpisodeUuid = sourceEpisodeUuid,
            sourcePodcastUuid = sourcePodcastUuid,
            sourceTitle = sourceTitle,
        )
        vocabularyDao.insert(item)
        return SaveResult.Saved(item.uuid, true)
    }

    override suspend fun updateWord(item: VocabularyItem) = vocabularyDao.update(item)

    override suspend fun deleteWord(uuid: String) = vocabularyDao.delete(uuid)

    override suspend fun setWordStarred(uuid: String, starred: Boolean) = vocabularyDao.updateStarred(uuid, starred)

    override suspend fun reviewWord(uuid: String, grade: ReviewGrade) {
        val item = vocabularyDao.findByUuid(uuid) ?: return
        val next = ReviewScheduler.schedule(
            repetitions = item.repetitions,
            easeFactor = item.easeFactor,
            intervalDays = item.intervalDays,
            grade = grade,
        )
        vocabularyDao.updateSchedule(
            uuid = uuid,
            dueAt = next.dueAt.time,
            intervalDays = next.intervalDays,
            repetitions = next.repetitions,
            easeFactor = next.easeFactor,
        )
    }

    override suspend fun findWord(word: String): VocabularyItem? = vocabularyDao.findByWord(word.trim())

    override suspend fun getWord(uuid: String): VocabularyItem? = vocabularyDao.findByUuid(uuid)

    override fun observeQuotes(query: String, onlyStarred: Boolean): Flow<List<SavedQuote>> =
        savedQuoteDao.search(query, onlyStarred)

    override fun observeQuotesStarred(): Flow<List<SavedQuote>> = savedQuoteDao.observeStarred()

    override suspend fun saveQuote(
        text: String,
        sourceEpisodeUuid: String,
        sourcePodcastUuid: String,
        sourceTitle: String,
        playbackPositionMs: Long,
        allowDuplicate: Boolean,
    ): SaveResult {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return SaveResult.Failed
        if (!allowDuplicate) {
            findQuote(trimmed)?.let { return SaveResult.Saved(it.uuid, false) }
        }
        val item = SavedQuote(
            text = trimmed,
            sourceEpisodeUuid = sourceEpisodeUuid,
            sourcePodcastUuid = sourcePodcastUuid,
            sourceTitle = sourceTitle,
            playbackPositionMs = playbackPositionMs,
        )
        savedQuoteDao.insert(item)
        return SaveResult.Saved(item.uuid, true)
    }

    override suspend fun updateQuote(item: SavedQuote) = savedQuoteDao.update(item)

    override suspend fun deleteQuote(uuid: String) = savedQuoteDao.delete(uuid)

    override suspend fun setQuoteStarred(uuid: String, starred: Boolean) = savedQuoteDao.updateStarred(uuid, starred)

    override suspend fun findQuote(text: String): SavedQuote? = savedQuoteDao.findByText(text.trim())

    override suspend fun getQuote(uuid: String): SavedQuote? = savedQuoteDao.findByUuid(uuid)

    override suspend fun exportVocabularyAnki(): String {
        val items = getAllWords()
        if (items.isEmpty()) return ""
        // Anki "Basic" note type: Front<TAB>Back<TAB>Source. Escape tabs/newlines/backslashes.
        return buildString {
            items.forEach { item ->
                val front = item.word
                val back = buildString {
                    if (item.phonetic.isNotBlank()) append('/').append(item.phonetic.trim('/')).append('/')
                    if (item.definition.isNotBlank()) {
                        if (isNotBlank()) append('\n')
                        append(item.definition)
                    }
                    if (item.translation.isNotBlank()) {
                        if (isNotBlank()) append('\n')
                        append(item.translation)
                    }
                    if (item.aiExplanation.isNotBlank()) {
                        if (isNotBlank()) append('\n')
                        append(item.aiExplanation)
                    }
                    if (item.exampleSentence.isNotBlank()) {
                        if (isNotBlank()) append('\n')
                        append("e.g. ").append(item.exampleSentence)
                    }
                }
                append(anki(front)).append('\t').append(anki(back)).append('\t').append(anki(item.sourceTitle)).append('\n')
            }
        }
    }

    override suspend fun exportVocabularyCsv(): String {
        val items = getAllWords()
        if (items.isEmpty()) return ""
        return buildString {
            append("word,definition,translation,example,source,starred\n")
            items.forEach { item ->
                append(csv(item.word)).append(',')
                    .append(csv(item.definition)).append(',')
                    .append(csv(item.translation)).append(',')
                    .append(csv(item.exampleSentence)).append(',')
                    .append(csv(item.sourceTitle)).append(',')
                    .append(if (item.starred) "1" else "0").append('\n')
            }
        }
    }

    override suspend fun exportQuotesPlain(): String {
        val items = getAllQuotes()
        if (items.isEmpty()) return ""
        return buildString {
            items.forEach { item ->
                append(item.text).append('\n')
                if (item.aiTranslation.isNotBlank() || item.translation.isNotBlank()) {
                    append("  — ").append(item.aiTranslation.ifBlank { item.translation }).append('\n')
                }
                if (item.sourceTitle.isNotBlank()) append("  [" + item.sourceTitle + "]\n")
                append('\n')
            }
        }
    }

    override suspend fun exportQuotesClippings(): String {
        val items = getAllQuotes()
        if (items.isEmpty()) return ""
        return buildString {
            items.forEach { item ->
                append("==========\n")
                append(item.sourceTitle.ifBlank { "Unknown Source" }).append('\n')
                append("- Your Highlight at location 0 | Added on ").append(item.createdAt).append("\n\n")
                append(item.text).append('\n')
                if (item.aiTranslation.isNotBlank()) append('\n').append(item.aiTranslation).append('\n')
                append("==========\n\n")
            }
        }
    }

    override suspend fun exportQuotesAnki(): String {
        val items = getAllQuotes()
        if (items.isEmpty()) return ""
        // Anki "Basic" note type: Front (sentence) <TAB> Back (AI Explain sections) <TAB> Source.
        return buildString {
            items.forEach { item ->
                val front = item.text
                val back = buildString {
                    if (item.aiParaphrase.isNotBlank()) {
                        append("Paraphrase: ").append(item.aiParaphrase)
                    }
                    if (item.aiTranslation.isNotBlank() || item.translation.isNotBlank()) {
                        if (isNotBlank()) append('\n')
                        append("Translation: ").append(item.aiTranslation.ifBlank { item.translation })
                    }
                    if (item.aiLanguagePoints.isNotBlank()) {
                        if (isNotBlank()) append('\n')
                        append("Language Points: ").append(item.aiLanguagePoints)
                    }
                }
                append(anki(front)).append('\t').append(anki(back)).append('\t').append(anki(item.sourceTitle)).append('\n')
            }
        }
    }

    private suspend fun getAllWords(): List<VocabularyItem> = vocabularyDao.observeAll().first()

    private suspend fun getAllQuotes(): List<SavedQuote> = savedQuoteDao.observeAll().first()

    override val aiEndpoint: String get() = aiExplainClient.endpoint
    override val aiModel: String get() = aiExplainClient.model
    override val hasAiKey: Boolean get() = aiExplainClient.hasKey
    override fun getAiKey(): String = aiExplainClient.getKey()
    override fun setAiConfig(endpoint: String, apiKey: String, model: String) =
        aiExplainClient.setConfig(endpoint, apiKey, model)

    override suspend fun explainWord(uuid: String): Result<AiExplanation> = runCatching {
        val item = vocabularyDao.findByUuid(uuid) ?: error("Word not found")
        val result = aiExplainClient.explainWord(item.word, item.exampleSentence)
        vocabularyDao.updateAiExplanation(uuid, result.paraphrase, result.translation)
        result
    }

    override suspend fun explainQuote(uuid: String): Result<AiExplanation> = runCatching {
        val item = savedQuoteDao.findByUuid(uuid) ?: error("Quote not found")
        val result = aiExplainClient.explainQuote(item.text)
        savedQuoteDao.updateAiExplanation(uuid, result.paraphrase, result.translation, result.languagePoints)
        result
    }

    private fun anki(value: String) = value.replace("\\", "\\\\").replace("\n", "<br>").replace("\t", " ")

    private fun csv(value: String): String {
        val escaped = value.replace("\"", "\"\"")
        return "\"$escaped\""
    }
}
