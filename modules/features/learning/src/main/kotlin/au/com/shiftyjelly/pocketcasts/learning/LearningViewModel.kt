package au.com.shiftyjelly.pocketcasts.learning

import android.content.Context
import android.net.Uri
import android.speech.tts.TextToSpeech
import android.widget.Toast
import java.util.Locale
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import au.com.shiftyjelly.pocketcasts.repositories.learning.DictionaryManager
import au.com.shiftyjelly.pocketcasts.repositories.learning.DictionaryEntry
import au.com.shiftyjelly.pocketcasts.repositories.learning.DictionaryMeta
import au.com.shiftyjelly.pocketcasts.repositories.learning.LearningManager
import au.com.shiftyjelly.pocketcasts.repositories.learning.LookupMode
import au.com.shiftyjelly.pocketcasts.repositories.learning.ReviewGrade
import au.com.shiftyjelly.pocketcasts.repositories.learning.SaveResult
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
    Lookup,
    Quotes,
    Review,
    Settings,
}

/** Snapshot shown by the in-app word lookup panel. */
data class WordLookupUiState(
    val query: String = "",
    val result: DictionaryEntry? = null,
    val mode: LookupMode = LookupMode.LOCAL_THEN_EUDIC,
    val eudicInstalled: Boolean = false,
    val entryCount: Int = 0,
    val dictionaries: List<DictionaryMeta> = emptyList(),
    val activeDictionaryId: String? = null,
    val busy: Boolean = false,
)

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
@HiltViewModel
class LearningViewModel @Inject constructor(
    private val learningManager: LearningManager,
    private val dictionaryManager: DictionaryManager,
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

    private val _lookup = MutableStateFlow(WordLookupUiState())
    val lookup = _lookup.asStateFlow()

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

    // region NSReader: in-app word lookup

    fun refreshLookupMeta() {
        _lookup.value = _lookup.value.copy(
            mode = dictionaryManager.lookupMode,
            eudicInstalled = dictionaryManager.isEudicInstalled(),
            entryCount = dictionaryManager.dictionaryInfo.entryCount,
            dictionaries = dictionaryManager.dictionaries,
            activeDictionaryId = dictionaryManager.activeDictionaryId,
        )
    }

    fun selectDictionary(id: String) {
        dictionaryManager.setActiveDictionary(id)
        refreshLookupMeta()
        // Re-run the current query against the newly selected dictionary.
        val word = _lookup.value.query.trim()
        if (word.isNotEmpty()) {
            viewModelScope.launch {
                _lookup.value = _lookup.value.copy(result = dictionaryManager.lookupLocal(word))
            }
        }
    }

    fun removeDictionary(id: String) {
        viewModelScope.launch {
            dictionaryManager.removeDictionary(id)
            refreshLookupMeta()
            toast("Dictionary removed")
        }
    }

    fun setLookupQuery(value: String) {
        _lookup.value = _lookup.value.copy(query = value)
    }

    fun performLookup() {
        refreshLookupMeta()
        val word = _lookup.value.query.trim()
        if (word.isEmpty()) return
        viewModelScope.launch {
            _lookup.value = _lookup.value.copy(busy = true)
            val result = dictionaryManager.lookupLocal(word)
            _lookup.value = _lookup.value.copy(result = result, busy = false)
            // NSReader: looking up a word automatically records it into the vocabulary list
            // (with definition + phonetic from the active dictionary) so it can be reviewed later.
            val headword = result?.word?.trim()?.takeIf { it.isNotEmpty() } ?: word
            learningManager.saveWord(
                word = headword,
                sourceEpisodeUuid = "",
                sourcePodcastUuid = "",
                sourceTitle = "",
                definition = result?.meaning.orEmpty(),
                phonetic = result?.phonetic.orEmpty(),
                exampleSentence = "",
            )
        }
        if (_lookup.value.mode == LookupMode.EUDIC_PEEK || _lookup.value.mode == LookupMode.EUDIC_APP) {
            openLookupInEudic(usePeek = _lookup.value.mode == LookupMode.EUDIC_PEEK)
        }
    }

    fun openLookupInEudic(usePeek: Boolean) {
        val word = _lookup.value.query.trim().ifEmpty { return }
        val result = dictionaryManager.openInEudic(word, usePeek)
        if (result.isFailure) {
            toast("Eudic is not installed")
        }
    }

    fun setLookupMode(mode: LookupMode) {
        dictionaryManager.setLookupMode(mode)
        _lookup.value = _lookup.value.copy(mode = mode)
    }

    fun importDictionary(uri: Uri) {
        viewModelScope.launch {
            _lookup.value = _lookup.value.copy(busy = true)
            val result = dictionaryManager.importDictionary(uri)
            result.fold(
                onSuccess = { count -> toast("Imported $count entries") },
                onFailure = { toast("Import failed: ${it.message ?: "unknown error"}") },
            )
            refreshLookupMeta()
            _lookup.value = _lookup.value.copy(busy = false)
        }
    }

    fun clearDictionary() {
        viewModelScope.launch {
            dictionaryManager.clearDictionary()
            refreshLookupMeta()
            _lookup.value = _lookup.value.copy(result = null)
        }
    }

    /** Save the current lookup result into the vocabulary list, with definition + phonetic. */
    fun saveLookupResult() {
        val word = _lookup.value.result?.word?.trim()?.takeIf { it.isNotEmpty() }
            ?: _lookup.value.query.trim()
        if (word.isEmpty()) return
        viewModelScope.launch {
            val definition = _lookup.value.result?.meaning.orEmpty()
            val phonetic = _lookup.value.result?.phonetic.orEmpty()
            val result = learningManager.saveWord(
                word = word,
                sourceEpisodeUuid = "",
                sourcePodcastUuid = "",
                sourceTitle = "",
                definition = definition,
                phonetic = phonetic,
                exampleSentence = "",
            )
            when (result) {
                is SaveResult.Saved -> toast(if (result.isNew) "Word saved" else "Already saved")
                SaveResult.Failed -> toast("Could not save")
            }
        }
    }

    // endregion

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

    fun exportVocabulary() {
        viewModelScope.launch {
            val text = learningManager.exportVocabularyAnki()
            if (text.isBlank()) {
                toast("Nothing to export")
            } else {
                _message.value = text
            }
        }
    }

    fun exportQuotes() {
        viewModelScope.launch {
            val text = learningManager.exportQuotesAnki()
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

    private var textToSpeech: TextToSpeech? = null

    /** Pronounce a word using the device's built-in TTS (no network required). */
    fun speakWord(word: String) {
        val target = word.trim().ifEmpty { return }
        if (textToSpeech == null) {
            textToSpeech = TextToSpeech(context) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    textToSpeech?.setLanguage(Locale.US)
                }
            }
        }
        textToSpeech?.speak(target, TextToSpeech.QUEUE_FLUSH, null, "nsreader_word_${target.hashCode()}")
    }

    override fun onCleared() {
        textToSpeech?.shutdown()
        textToSpeech = null
        super.onCleared()
    }

    private fun toast(text: String) {
        Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
    }
}
