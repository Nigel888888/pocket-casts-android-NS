package au.com.shiftyjelly.pocketcasts.models.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import au.com.shiftyjelly.pocketcasts.models.entity.VocabularyItem
import kotlinx.coroutines.flow.Flow

@Dao
abstract class VocabularyDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun insert(item: VocabularyItem)

    @Update
    abstract suspend fun update(item: VocabularyItem)

    @Query("DELETE FROM vocabulary_items WHERE uuid = :uuid")
    abstract suspend fun delete(uuid: String)

    @Query("SELECT * FROM vocabulary_items WHERE uuid = :uuid")
    abstract suspend fun findByUuid(uuid: String): VocabularyItem?

    @Query("SELECT * FROM vocabulary_items WHERE LOWER(word) = LOWER(:word) LIMIT 1")
    abstract suspend fun findByWord(word: String): VocabularyItem?

    @Query("SELECT * FROM vocabulary_items ORDER BY created_at DESC")
    abstract fun observeAll(): Flow<List<VocabularyItem>>

    @Query("SELECT * FROM vocabulary_items WHERE starred = 1 ORDER BY created_at DESC")
    abstract fun observeStarred(): Flow<List<VocabularyItem>>

    @Query(
        "SELECT * FROM vocabulary_items WHERE due_at <= :now ORDER BY due_at ASC",
    )
    abstract suspend fun findDue(now: Long): List<VocabularyItem>

    @Query("SELECT COUNT(*) FROM vocabulary_items WHERE due_at <= :now")
    abstract fun observeDueCount(now: Long): Flow<Int>

    @Query(
        """SELECT * FROM vocabulary_items
           WHERE (:onlyStarred = 0 OR starred = 1)
             AND (:query = '' OR LOWER(word) LIKE '%' || LOWER(:query) || '%'
                  OR LOWER(definition) LIKE '%' || LOWER(:query) || '%'
                  OR LOWER(example_sentence) LIKE '%' || LOWER(:query) || '%')
           ORDER BY created_at DESC""",
    )
    abstract fun search(query: String, onlyStarred: Boolean): Flow<List<VocabularyItem>>

    @Query("UPDATE vocabulary_items SET starred = :starred WHERE uuid = :uuid")
    abstract suspend fun updateStarred(uuid: String, starred: Boolean)

    @Query(
        """UPDATE vocabulary_items
           SET due_at = :dueAt, interval_days = :intervalDays, repetitions = :repetitions, ease_factor = :easeFactor
           WHERE uuid = :uuid""",
    )
    abstract suspend fun updateSchedule(
        uuid: String,
        dueAt: Long,
        intervalDays: Int,
        repetitions: Int,
        easeFactor: Float,
    )

    @Query("UPDATE vocabulary_items SET ai_explanation = :explanation, translation = :translation WHERE uuid = :uuid")
    abstract suspend fun updateAiExplanation(uuid: String, explanation: String, translation: String)

    @Query("DELETE FROM vocabulary_items")
    abstract suspend fun deleteAll()
}
