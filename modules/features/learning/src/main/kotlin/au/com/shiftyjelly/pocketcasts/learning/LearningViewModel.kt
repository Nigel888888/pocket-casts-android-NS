package au.com.shiftyjelly.pocketcasts.learning

import android.content.Context
import android.widget.Toast
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import au.com.shiftyjelly.pocketcasts.models.entity.SavedQuote
import au.com.shiftyjelly.pocketcasts.models.entity.VocabularyItem
import au.com.shiftyjelly.pocketcasts.repositories.learning.LearningManager
import au.com.shiftyjelly.pocketcasts.repositories.learning.ReviewGrade
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.launch

enum class LearningTab {
    Vocabulary,
    Quotes,
    Review,
    Settings,
}

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
@HiltViewModel
class LearningViewModel @Inject constructor(
    private val learningManager: LearningManager,
    @ApplicationContext private val context: Context,
) : ViewModel() {

    private val _tab = MutableStateFlow(LearningTab.Vocabulary)
    val tab = _tab.asStateFlow()

    private val _query = MutableStateFlow("")
    val query = _query.asStateFlow()

    private val _onlyStarred = MutableStateFlow(false)
    val onlyStarred = _onlyStarred.asStateFlow()

    private val _selectedWordUuid = MutableStateFlow<String?>(null)
    val selectedWordUuid = _selectedWordUuid.asStateFlow()

    private val _selectedQuoteUuid = MutableStateFlow<String?>(null)
    val selectedQuoteUuid = _selectedQuoteUuid.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy = _busy.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message = _message.asStateFlow()

    private data class Filter(val query: String, val starredOnly: Boolean)

    private val filter = combine(_query, _onlyStarred) { q, starred -> Filter(q, starred) }
        .debounce(150)
        .distinctUntilChanged()
    val words = filter.flatMapLatest { learningManager.observeVocabulary(it.query, it.starredOnly) }
    val quotes = filter.flatMapLatest { learningManager.observeQuotes(it.query, it.starredOnly) }
    val dueCount = learningManager.observeDueCount()

    fun selectTab(tab: LearningTab) {
        _tab.value = tab
        _selectedWordUuid.value = null
        _selectedQuoteUuid.value = null
    }

    fun setQuery(value: String) {
        _query.value = value
    }

    fun toggleStarredFilter() {
        _onlyStarred.value = !_onlyStarred.value
    }

    fun openWord(uuid: String) { _selectedWordUuid.value = uuid }
    fun closeWord() { _selectedWordUuid.value = null }
    fun openQuote(uuid: String) { _selectedQuoteUuid.value = uuid }
    fun closeQuote() { _selectedQuoteUuid.value = null }

    fun setWordStarred(uuid: String, starred: Boolean) {
        viewModelScope.launch { learningManager.setWordStarred(uuid, starred) }
    }

    fun setQuoteStarred(uuid: String, starred: Boolean) {
        viewModelScope.launch { learningManager.setQuoteStarred(uuid, starred) }
    }

    fun deleteWord(uuid: String) {
        viewModelScope.launch {
            learningManager.deleteWord(uuid)
            closeWord()
            toast("Deleted")
        }
    }

    fun deleteQuote(uuid: String) {
        viewModelScope.launch {
            learningManager.deleteQuote(uuid)
            closeQuote()
            toast("Deleted")
        }
    }

    fun reviewWord(uuid: String, grade: ReviewGrade) {
        viewModelScope.launch {
            learningManager.reviewWord(uuid, grade)
            _selectedWordUuid.value = null
        }
    }

    fun explainWord(uuid: String) {
        viewModelScope.launch {
            if (!learningManager.hasAiKey) {
                toast("Please configure AI API key in Settings first")
                return@launch
            }
            _busy.value = true
            val result = learningManager.explainWord(uuid)
            _busy.value = false
            result.fold(
                onSuccess = { toast("AI explanation saved") },
                onFailure = { toast("AI failed: ${it.message ?: "unknown error"}") },
            )
        }
    }

    fun explainQuote(uuid: String) {
        viewModelScope.launch {
            if (!learningManager.hasAiKey) {
                toast("Please configure AI API key in Settings first")
                return@launch
            }
            _busy.value = true
            val result = learningManager.explainQuote(uuid)
            _busy.value = false
            result.fold(
                onSuccess = { toast("AI explanation saved") },
                onFailure = { toast("AI failed: ${it.message ?: "unknown error"}") },
            )
        }
    }

    fun exportVocabulary(anki: Boolean) {
        viewModelScope.launch {
            val text = if (anki) learningManager.exportVocabularyAnki() else learningManager.exportVocabularyCsv()
            if (text.isBlank()) {
                toast("Nothing to export")
            } else {
                _message.value = text
            }
        }
    }

    fun exportQuotes(clippings: Boolean) {
        viewModelScope.launch {
            val text = if (clippings) learningManager.exportQuotesClippings() else learningManager.exportQuotesPlain()
            if (text.isBlank()) {
                toast("Nothing to export")
            } else {
                _message.value = text
            }
        }
    }

    fun consumeMessage() { _message.value = null }

    fun saveAiConfig(endpoint: String, apiKey: String, model: String) {
        learningManager.setAiConfig(endpoint, apiKey, model)
        toast("AI settings saved")
    }

    val aiEndpoint get() = learningManager.aiEndpoint
    val aiModel get() = learningManager.aiModel

    private fun toast(text: String) {
        Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
    }
}
