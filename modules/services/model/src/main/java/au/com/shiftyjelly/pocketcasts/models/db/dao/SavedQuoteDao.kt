package au.com.shiftyjelly.pocketcasts.models.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import au.com.shiftyjelly.pocketcasts.models.entity.SavedQuote
import kotlinx.coroutines.flow.Flow

@Dao
abstract class SavedQuoteDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun insert(item: SavedQuote)

    @Update
    abstract suspend fun update(item: SavedQuote)

    @Query("DELETE FROM saved_quotes WHERE uuid = :uuid")
    abstract suspend fun delete(uuid: String)

    @Query("SELECT * FROM saved_quotes WHERE uuid = :uuid")
    abstract suspend fun findByUuid(uuid: String): SavedQuote?

    @Query("SELECT * FROM saved_quotes WHERE text = :text LIMIT 1")
    abstract suspend fun findByText(text: String): SavedQuote?

    @Query("SELECT * FROM saved_quotes ORDER BY created_at DESC")
    abstract fun observeAll(): Flow<List<SavedQuote>>

    @Query("SELECT * FROM saved_quotes WHERE starred = 1 ORDER BY created_at DESC")
    abstract fun observeStarred(): Flow<List<SavedQuote>>

    @Query(
        """SELECT * FROM saved_quotes
           WHERE (:onlyStarred = 0 OR starred = 1)
             AND (:query = '' OR LOWER(text) LIKE '%' || LOWER(:query) || '%'
                  OR LOWER(ai_translation) LIKE '%' || LOWER(:query) || '%')
           ORDER BY created_at DESC""",
    )
    abstract fun search(query: String, onlyStarred: Boolean): Flow<List<SavedQuote>>

    @Query("UPDATE saved_quotes SET starred = :starred WHERE uuid = :uuid")
    abstract suspend fun updateStarred(uuid: String, starred: Boolean)

    @Query(
        """UPDATE saved_quotes
           SET ai_paraphrase = :paraphrase, ai_translation = :translation, ai_language_points = :languagePoints
           WHERE uuid = :uuid""",
    )
    abstract suspend fun updateAiExplanation(uuid: String, paraphrase: String, translation: String, languagePoints: String)

    @Query("DELETE FROM saved_quotes")
    abstract suspend fun deleteAll()
}
