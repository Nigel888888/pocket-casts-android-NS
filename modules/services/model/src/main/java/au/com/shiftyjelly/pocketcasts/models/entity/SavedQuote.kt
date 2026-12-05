package au.com.shiftyjelly.pocketcasts.models.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Ignore
import androidx.room.Index
import androidx.room.PrimaryKey
import java.util.Date
import java.util.UUID

/**
 * A sentence or passage the user saved from a transcript ("good sentence collection").
 *
 * Local-only, matching [VocabularyItem]. The three AI explanation sections mirror the
 * Pico firmware: paraphrase, translation and language points.
 */
@Entity(
    tableName = "saved_quotes",
    indices = [
        Index(name = "saved_quotes_created_at", value = arrayOf("created_at")),
    ],
)
data class SavedQuote(
    @PrimaryKey(autoGenerate = false) @ColumnInfo(name = "uuid") val uuid: String = UUID.randomUUID().toString(),
    @ColumnInfo(name = "text") val text: String,
    @ColumnInfo(name = "translation") val translation: String = "",
    @ColumnInfo(name = "ai_paraphrase") val aiParaphrase: String = "",
    @ColumnInfo(name = "ai_translation") val aiTranslation: String = "",
    @ColumnInfo(name = "ai_language_points") val aiLanguagePoints: String = "",
    @ColumnInfo(name = "source_episode_uuid") val sourceEpisodeUuid: String = "",
    @ColumnInfo(name = "source_podcast_uuid") val sourcePodcastUuid: String = "",
    @ColumnInfo(name = "source_title") val sourceTitle: String = "",
    @ColumnInfo(name = "playback_position_ms") val playbackPositionMs: Long = -1L,
    @ColumnInfo(name = "created_at") val createdAt: Date = Date(),
    @ColumnInfo(name = "starred") val starred: Boolean = false,
) {
    constructor() : this(text = "")

    @Ignore
    val hasAiExplanation: Boolean
        get() = aiParaphrase.isNotBlank() || aiTranslation.isNotBlank() || aiLanguagePoints.isNotBlank()
}
