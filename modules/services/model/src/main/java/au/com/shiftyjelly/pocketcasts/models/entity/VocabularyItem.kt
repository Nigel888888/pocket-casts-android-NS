package au.com.shiftyjelly.pocketcasts.models.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import java.util.Date
import java.util.UUID

/**
 * A word or phrase the user saved from a transcript for language learning.
 *
 * This is a local-only entity: it is deliberately not part of Pocket Casts account sync.
 * The FSRS-like fields support a minimal spaced-repetition review flow.
 */
@Entity(
    tableName = "vocabulary_items",
    indices = [
        Index(name = "vocabulary_word", value = arrayOf("word")),
        Index(name = "vocabulary_created_at", value = arrayOf("created_at")),
    ],
)
data class VocabularyItem(
    @PrimaryKey(autoGenerate = false) @ColumnInfo(name = "uuid") val uuid: String = UUID.randomUUID().toString(),
    @ColumnInfo(name = "word") val word: String,
    @ColumnInfo(name = "definition") val definition: String = "",
    @ColumnInfo(name = "phonetic") val phonetic: String = "",
    @ColumnInfo(name = "example_sentence") val exampleSentence: String = "",
    @ColumnInfo(name = "translation") val translation: String = "",
    @ColumnInfo(name = "ai_explanation") val aiExplanation: String = "",
    @ColumnInfo(name = "source_episode_uuid") val sourceEpisodeUuid: String = "",
    @ColumnInfo(name = "source_podcast_uuid") val sourcePodcastUuid: String = "",
    @ColumnInfo(name = "source_title") val sourceTitle: String = "",
    @ColumnInfo(name = "created_at") val createdAt: Date = Date(),
    @ColumnInfo(name = "starred") val starred: Boolean = false,
    @ColumnInfo(name = "due_at") val dueAt: Date = Date(),
    @ColumnInfo(name = "interval_days") val intervalDays: Int = 0,
    @ColumnInfo(name = "repetitions") val repetitions: Int = 0,
    @ColumnInfo(name = "ease_factor") val easeFactor: Float = 2.5f,
) {
    constructor() : this(word = "")
}
