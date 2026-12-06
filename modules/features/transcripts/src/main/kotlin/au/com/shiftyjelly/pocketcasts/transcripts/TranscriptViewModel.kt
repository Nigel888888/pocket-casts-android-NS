package au.com.shiftyjelly.pocketcasts.transcripts

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import au.com.shiftyjelly.pocketcasts.analytics.AnalyticsTracker
import au.com.shiftyjelly.pocketcasts.analytics.SourceView
import au.com.shiftyjelly.pocketcasts.models.entity.Bookmark
import au.com.shiftyjelly.pocketcasts.models.to.Transcript
import au.com.shiftyjelly.pocketcasts.models.to.TranscriptEntry
import au.com.shiftyjelly.pocketcasts.payment.BillingCycle
import au.com.shiftyjelly.pocketcasts.payment.PaymentClient
import au.com.shiftyjelly.pocketcasts.payment.SubscriptionOffer
import au.com.shiftyjelly.pocketcasts.payment.SubscriptionTier
import au.com.shiftyjelly.pocketcasts.payment.getOrNull
import au.com.shiftyjelly.pocketcasts.repositories.bookmark.BookmarkManager
import au.com.shiftyjelly.pocketcasts.repositories.chat.ChatManager
import au.com.shiftyjelly.pocketcasts.repositories.fingerprint.ChapterSeekResult
import au.com.shiftyjelly.pocketcasts.repositories.fingerprint.FingerprintTimingManager
import au.com.shiftyjelly.pocketcasts.repositories.learning.DictionaryInfo
import au.com.shiftyjelly.pocketcasts.repositories.learning.DictionaryManager
import au.com.shiftyjelly.pocketcasts.repositories.learning.DictionaryMeta
import au.com.shiftyjelly.pocketcasts.repositories.learning.LearningManager
import au.com.shiftyjelly.pocketcasts.repositories.learning.LookupMode
import au.com.shiftyjelly.pocketcasts.repositories.learning.SaveResult
import au.com.shiftyjelly.pocketcasts.repositories.playback.PlaybackManager
import au.com.shiftyjelly.pocketcasts.repositories.podcast.EpisodeManager
import au.com.shiftyjelly.pocketcasts.repositories.transcript.BookmarkTranscript
import au.com.shiftyjelly.pocketcasts.repositories.transcript.TranscriptManager
import au.com.shiftyjelly.pocketcasts.repositories.user.UserManager
import au.com.shiftyjelly.pocketcasts.sharing.SharingRequest
import au.com.shiftyjelly.pocketcasts.utils.featureflag.Feature
import au.com.shiftyjelly.pocketcasts.utils.featureflag.FeatureFlag
import au.com.shiftyjelly.pocketcasts.utils.search.SearchCoordinates
import au.com.shiftyjelly.pocketcasts.utils.search.SearchMatches
import au.com.shiftyjelly.pocketcasts.utils.search.kmpSearch
import com.automattic.eventhorizon.BookmarkSourceType
import com.automattic.eventhorizon.EventHorizon
import com.automattic.eventhorizon.GeneratedChaptersDownloadTriggerType
import com.automattic.eventhorizon.SyncedTranscriptsAutoScrollResumedEvent
import com.automattic.eventhorizon.SyncedTranscriptsSeekFailedEvent
import com.automattic.eventhorizon.SyncedTranscriptsSeekUsedEvent
import com.automattic.eventhorizon.Trackable
import com.automattic.eventhorizon.TranscriptErrorEvent
import com.automattic.eventhorizon.TranscriptGeneratedPaywallShownEvent
import com.automattic.eventhorizon.TranscriptSearchNextResultEvent
import com.automattic.eventhorizon.TranscriptSearchPreviousResultEvent
import com.automattic.eventhorizon.TranscriptSearchShownEvent
import com.automattic.eventhorizon.TranscriptShownEvent
import com.automattic.eventhorizon.TranscriptSourceType
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.reactive.asFlow
import au.com.shiftyjelly.pocketcasts.localization.R as LR

@HiltViewModel(assistedFactory = TranscriptViewModel.Factory::class)
class TranscriptViewModel @AssistedInject constructor(
    @Assisted private val source: Source,
    @ApplicationContext private val context: Context,
    private val transcriptManager: TranscriptManager,
    private val episodeManager: EpisodeManager,
    private val userManager: UserManager,
    private val paymentClient: PaymentClient,
    private val eventHorizon: EventHorizon,
    private val sharingClient: TranscriptSharingClient,
    private val bookmarkManager: BookmarkManager,
    private val learningManager: LearningManager,
    private val dictionaryManager: DictionaryManager,
    private val chatManager: ChatManager,
    val fingerprintTimingManager: FingerprintTimingManager,
    val playbackManager: PlaybackManager,
) : ViewModel() {

    private val _uiState = MutableStateFlow(UiState.Empty)
    val uiState = _uiState.asStateFlow()

    private val _messages = Channel<TranscriptMessage>(Channel.BUFFERED)
    val messages = _messages.receiveAsFlow()

    init {
        viewModelScope.launch {
            val subscriptionPlans = paymentClient.loadSubscriptionPlans().getOrNull()
            val trialOffer = subscriptionPlans?.findOfferPlan(SubscriptionTier.Plus, BillingCycle.Monthly, SubscriptionOffer.Trial)
            _uiState.update { state ->
                state.copy(isFreeTrialAvailable = trialOffer != null)
            }
        }
        viewModelScope.launch {
            userManager.getSignInState().asFlow().collect { signInState ->
                _uiState.update { state ->
                    state.copy(isPlusUser = signInState.isSignedInAsPlusOrPatron)
                }
            }
        }
        viewModelScope.launch {
            playbackManager.userSeeks.collect { activeTapResolve?.cancel() }
        }
        observePlaybackState()
    }

    private var episodeUuid: String? = null
    private var podcastUuid: String? = null

    private var loadTranscriptJob: Job? = null
    private var searchJob: Job? = null

    fun loadTranscript(episodeUuid: String) {
        loadTranscriptJob?.cancel()
        syncedStateJob?.cancel()
        syncedPlaybackJob?.cancel()
        loadTranscriptJob = viewModelScope.launch {
            searchJob?.cancelAndJoin()

            _uiState.update { state ->
                state.copy(
                    transcriptState = TranscriptState.Loading,
                    searchState = SearchState.Empty,
                    syncedState = FingerprintTimingManager.State.Idle,
                )
            }

            updateEpisodeMetadata(episodeUuid)
            val transcriptState = when (val transcript = transcriptManager.loadTranscript(episodeUuid)) {
                is Transcript.Text -> if (transcript.entries.isNotEmpty()) {
                    TranscriptState.Loaded(transcript)
                } else {
                    track { source, podcastUuid, episodeUuid ->
                        TranscriptErrorEvent(
                            podcastUuid = podcastUuid,
                            episodeUuid = episodeUuid,
                            source = source,
                        )
                    }
                    TranscriptState.NoContent
                }

                is Transcript.Web -> {
                    TranscriptState.Loaded(transcript)
                }

                null -> {
                    track { source, podcastUuid, episodeUuid ->
                        TranscriptErrorEvent(
                            podcastUuid = podcastUuid,
                            episodeUuid = episodeUuid,
                            source = source,
                        )
                    }
                    TranscriptState.Failure
                }
            }
            _uiState.update { state -> state.copy(transcriptState = transcriptState) }

            if (transcriptState is TranscriptState.Loaded && transcriptState.transcript is Transcript.Text) {
                observeSyncedState()
                // Playback can start after the transcript is shown, for example from the episode details toolbar.
                observePlaybackForSyncing(episodeUuid)
            }

            if (transcriptState is TranscriptState.Loaded) {
                trackTranscriptShown(transcriptState.transcript, episodeUuid)
            }
        }
    }

    private var syncedStateJob: Job? = null
    private var syncedPlaybackJob: Job? = null

    private fun observeSyncedState() {
        syncedStateJob?.cancel()
        syncedStateJob = viewModelScope.launch {
            fingerprintTimingManager.stateFlow.collect { syncedState ->
                _uiState.update { state -> state.copy(syncedState = syncedState) }
            }
        }
    }

    private fun observePlaybackForSyncing(episodeUuid: String) {
        syncedPlaybackJob?.cancel()
        syncedPlaybackJob = viewModelScope.launch {
            playbackManager.playbackStateFlow
                .map { it.episodeUuid }
                .distinctUntilChanged()
                .collect { playingEpisodeUuid ->
                    if (playingEpisodeUuid == episodeUuid) {
                        fingerprintTimingManager.onTranscriptShown(episodeUuid)
                    }
                }
        }
    }

    private var currentPlaybackPositionMs: Int = 0

    private fun observePlaybackState() {
        viewModelScope.launch {
            playbackManager.playbackStateFlow.collect { playbackState ->
                currentPlaybackPositionMs = playbackState.positionMs
                _uiState.update { state ->
                    state.copy(playingEpisodeUuid = playbackState.episodeUuid.ifEmpty { null })
                }
            }
        }
    }

    sealed interface TapSeekResult {
        data class Seeked(val positionMs: Int) : TapSeekResult
        data object Resolving : TapSeekResult
        data object Unavailable : TapSeekResult
    }

    /**
     * Seeks playback to the tapped transcript [entry]. Seeks immediately when the mapping is dense
     * around the entry; otherwise reports [TapSeekResult.Resolving] and the caller follows up with
     * [resolveAndSeekToEntry]. The caller uses the returned position to drive the highlight
     * directly rather than re-deriving it from the (lossy) playback position.
     */
    fun seekToTranscriptEntry(entry: TranscriptEntry): TapSeekResult {
        val textEntry = entry as? TranscriptEntry.Text ?: return TapSeekResult.Unavailable
        if (textEntry.startTimeMs < 0) return TapSeekResult.Unavailable
        val currentState = _uiState.value
        if (!currentState.isTapToSeekAvailable) return TapSeekResult.Unavailable

        val episodeUuid = currentState.transcriptEpisodeUuid ?: return TapSeekResult.Unavailable
        // NSReader: prefer the accurate fingerprint mapping when a synced transcript is active;
        // otherwise seek straight to the cue timestamp. This makes author-provided VTT/SRT
        // captions tappable too — tap-to-seek is no longer limited to generated transcripts.
        val densePlayback = if (currentState.isSyncedActive) {
            fingerprintTimingManager.densePlaybackTime(episodeUuid, textEntry.startTimeMs.milliseconds)
        } else {
            null
        }
        val seekTimeMs = (densePlayback?.inWholeMilliseconds ?: textEntry.startTimeMs).toInt()
        performTapSeek(seekTimeMs)
        return TapSeekResult.Seeked(seekTimeMs)
    }

    private var activeTapResolve: Job? = null

    /**
     * Bounded on-demand resolve for entries outside the dense mapping, mirroring generated chapter
     * seeks. Returns the playback position (ms) sought to, or `null` when the resolve failed
     * (which tracks a seek failure). Last tap wins.
     */
    suspend fun resolveAndSeekToEntry(entry: TranscriptEntry): Int? {
        val textEntry = entry as? TranscriptEntry.Text ?: return null
        val currentState = _uiState.value
        val episodeUuid = currentState.transcriptEpisodeUuid ?: return null

        val myJob = currentCoroutineContext().job
        activeTapResolve?.takeIf { it !== myJob }?.cancel()
        activeTapResolve = myJob
        try {
            val episode = episodeManager.findByUuid(episodeUuid)
            if (episode == null) {
                trackSeekFailed("episode_not_found", currentState.syncedState)
                return null
            }
            val result = fingerprintTimingManager.resolvePlaybackTime(episode, textEntry.startTimeMs.milliseconds, GeneratedChaptersDownloadTriggerType.TranscriptView)
            return when (result) {
                is ChapterSeekResult.Resolved -> {
                    // Resolving can take seconds; drop the seek if the episode changed meanwhile.
                    if (playbackManager.getCurrentEpisode()?.uuid != episodeUuid) return null
                    val seekTimeMs = result.playbackTime.inWholeMilliseconds.toInt()
                    performTapSeek(seekTimeMs)
                    seekTimeMs
                }

                is ChapterSeekResult.Unresolved -> {
                    trackSeekFailed(result.reason, currentState.syncedState)
                    null
                }
            }
        } finally {
            if (activeTapResolve === myJob) activeTapResolve = null
        }
    }

    private fun performTapSeek(seekTimeMs: Int) {
        val fromPositionSeconds = currentPlaybackPositionMs / 1000L
        playbackManager.seekToTimeMs(seekTimeMs)
        track { source, podcastUuid, episodeUuid ->
            SyncedTranscriptsSeekUsedEvent(
                fromPositionSeconds = fromPositionSeconds,
                toPositionSeconds = seekTimeMs / 1000L,
                podcastUuid = podcastUuid,
                episodeUuid = episodeUuid,
                source = source,
            )
        }
    }

    private fun trackSeekFailed(reason: String, syncedState: FingerprintTimingManager.State) {
        track { source, podcastUuid, episodeUuid ->
            SyncedTranscriptsSeekFailedEvent(
                reason = reason,
                syncedState = syncedState.analyticsName(),
                podcastUuid = podcastUuid,
                episodeUuid = episodeUuid,
                source = source,
            )
        }
        notifyTapToSeekUnavailable(syncedState)
    }

    // Prompt to download only when it could help, not if already downloaded or sync is unavailable.
    private fun notifyTapToSeekUnavailable(syncedState: FingerprintTimingManager.State) {
        if (syncedState is FingerprintTimingManager.State.Unavailable) return
        val uuid = episodeUuid ?: return
        viewModelScope.launch {
            val episode = episodeManager.findByUuid(uuid)
            if (episode?.isDownloaded == true) return@launch
            _messages.send(TranscriptMessage.TapToSeekStreamingUnavailable)
        }
    }

    override fun onCleared() {
        super.onCleared()
        loadTranscriptJob?.cancel()
        syncedStateJob?.cancel()
        syncedPlaybackJob?.cancel()
    }

    fun reloadTranscript() {
        if (loadTranscriptJob?.isActive == true) {
            return
        }

        episodeUuid?.let { uuid ->
            transcriptManager.resetInvalidTranscripts(uuid)
            loadTranscript(uuid)
        }
    }

    fun openSearch() {
        track { source, podcastUuid, episodeUuid ->
            TranscriptSearchShownEvent(
                podcastUuid = podcastUuid,
                episodeUuid = episodeUuid,
                source = source,
            )
        }
        _uiState.update { state ->
            state.copy(searchState = state.searchState.copy(isSearchOpen = true))
        }
    }

    fun hideSearch() {
        viewModelScope.launch {
            searchJob?.cancelAndJoin()
            _uiState.update { state ->
                state.copy(searchState = SearchState.Empty)
            }
        }
    }

    fun searchInTranscript(searchTerm: String) {
        _uiState.update { state ->
            state.copy(searchState = state.searchState.copy(searchTerm = searchTerm))
        }

        val loadedTranscript = uiState.value.transcriptState as? TranscriptState.Loaded ?: return
        val transcript = loadedTranscript.transcript as? Transcript.Text ?: return

        searchJob?.cancel()
        searchJob = viewModelScope.launch(Dispatchers.Default) {
            delay(300)

            val textLines = transcript.entries.map { entry ->
                when (entry) {
                    is TranscriptEntry.Speaker -> entry.name
                    is TranscriptEntry.Text -> entry.value
                }
            }
            val matchingCoordinates = textLines.kmpSearch(searchTerm)
            val firstCooridantes = matchingCoordinates.entries.firstOrNull()?.let { (line, matches) ->
                matches.firstOrNull()?.let { match -> SearchCoordinates(line, match) }
            }
            val searchMatches = SearchMatches(
                selectedCoordinate = firstCooridantes,
                matchingCoordinates = matchingCoordinates,
            )

            _uiState.update { state ->
                val searchState = state.searchState.copy(
                    isSearchOpen = true,
                    matches = searchMatches,
                )
                state.copy(searchState = searchState)
            }
        }
    }

    fun clearSearch() {
        viewModelScope.launch {
            searchJob?.cancelAndJoin()
            _uiState.update { state ->
                val isSearchOpen = state.searchState.isSearchOpen
                state.copy(searchState = SearchState.Empty.copy(isSearchOpen = isSearchOpen))
            }
        }
    }

    fun selectPreviousSearchMatch() {
        track { source, podcastUuid, episodeUuid ->
            TranscriptSearchPreviousResultEvent(
                podcastUuid = podcastUuid,
                episodeUuid = episodeUuid,
                source = source,
            )
        }
        _uiState.update { state ->
            val previousMatches = state.searchState.matches.previous()
            state.copy(searchState = state.searchState.copy(matches = previousMatches))
        }
    }

    fun selectNextSearchMatch() {
        track { source, podcastUuid, episodeUuid ->
            TranscriptSearchNextResultEvent(
                podcastUuid = podcastUuid,
                episodeUuid = episodeUuid,
                source = source,
            )
        }
        _uiState.update { state ->
            val nextMatches = state.searchState.matches.next()
            state.copy(searchState = state.searchState.copy(matches = nextMatches))
        }
    }

    fun shareTranscript() {
        val transcriptState = uiState.value.transcriptState as? TranscriptState.Loaded ?: return
        val transcript = transcriptState.transcript as? Transcript.Text ?: return

        viewModelScope.launch(Dispatchers.Default) {
            val text = transcript.buildString()
            if (text.isBlank()) return@launch

            val episode = episodeManager.findByUuid(transcript.episodeUuid)

            val sourceView = when (source) {
                Source.Episode -> SourceView.EPISODE_DETAILS
                Source.Player -> SourceView.PLAYER
            }

            val request = SharingRequest
                .transcript(
                    podcastUuid = episode?.podcastUuid.orEmpty(),
                    episodeUuid = transcript.episodeUuid,
                    episodeTitle = episode?.title.orEmpty(),
                    transcript = text,
                    source = sourceView,
                )
                .build()

            sharingClient.shareTranscript(request)
        }
    }

    /** NSReader: export the full transcript as plain text via the system share sheet. */
    fun exportTranscriptText() {
        val transcriptState = uiState.value.transcriptState as? TranscriptState.Loaded ?: return
        val transcript = transcriptState.transcript as? Transcript.Text ?: return
        viewModelScope.launch(Dispatchers.Default) {
            val text = transcript.buildString()
            if (text.isBlank()) return@launch
            val episode = episodeManager.findByUuid(transcript.episodeUuid)
            val title = episode?.title?.takeIf { it.isNotBlank() } ?: "transcript"
            val intent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(android.content.Intent.EXTRA_SUBJECT, title)
                putExtra(android.content.Intent.EXTRA_TEXT, text)
            }
            val chooser = android.content.Intent.createChooser(intent, context.getString(LR.string.transcript_export))
            chooser.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                context.startActivity(chooser)
            } catch (_: Exception) {
                _messages.send(TranscriptMessage.ExportFailed)
            }
        }
    }

    fun createBookmarkFromSelection(selectedText: String) {
        val transcript = (uiState.value.transcriptState as? TranscriptState.Loaded)?.transcript as? Transcript.Text ?: return
        viewModelScope.launch {
            val result = buildBookmarkFromSelection(transcript, selectedText)
            if (result == null) {
                _messages.send(TranscriptMessage.BookmarkFailed)
            } else {
                val (bookmark, isNew) = result
                _messages.send(TranscriptMessage.OpenBookmarkEditor(bookmark.uuid, isNewBookmark = isNew, fromEpisode = source == Source.Episode))
            }
        }
    }

    /**
     * Save selected transcript text to the vocabulary book. The whole selected line is used as
     * the example sentence so the word is learned in context.
     */
    fun saveWordFromSelection(selectedText: String) {
        val uuid = episodeUuid ?: return
        viewModelScope.launch {
            val episode = episodeManager.findByUuid(uuid)
            val trimmed = selectedText.trim()
            // A single word is preferred; if the user selected a whole line, take the first token.
            val word = if (trimmed.isEmpty()) {
                return@launch
            } else if (trimmed.any { it.isWhitespace() }) {
                trimmed.split(Regex("\\s+")).first().trim(' ', '.', ',', '!', '?', '"', '\'')
            } else {
                trimmed.trim(' ', '.', ',', '!', '?', '"', '\'')
            }
            if (word.isEmpty()) return@launch
            val entry = dictionaryManager.lookupLocal(word)
            val result = learningManager.saveWord(
                word = word,
                sourceEpisodeUuid = uuid,
                sourcePodcastUuid = podcastUuid.orEmpty(),
                sourceTitle = episode?.title.orEmpty(),
                definition = entry?.meaning.orEmpty(),
                phonetic = entry?.phonetic.orEmpty(),
                exampleSentence = trimmed,
            )
            when (result) {
                is SaveResult.Saved -> _messages.send(
                    if (result.isNew) TranscriptMessage.WordSaved else TranscriptMessage.AlreadySaved,
                )
                SaveResult.Failed -> _messages.send(TranscriptMessage.LearningFailed)
            }
        }
    }

    /** Save selected transcript text to the good-sentence collection. */
    fun saveQuoteFromSelection(selectedText: String) {
        val uuid = episodeUuid ?: return
        viewModelScope.launch {
            val episode = episodeManager.findByUuid(uuid)
            val result = learningManager.saveQuote(
                text = selectedText.trim(),
                sourceEpisodeUuid = uuid,
                sourcePodcastUuid = podcastUuid.orEmpty(),
                sourceTitle = episode?.title.orEmpty(),
            )
            when (result) {
                is SaveResult.Saved -> _messages.send(
                    if (result.isNew) TranscriptMessage.QuoteSaved else TranscriptMessage.AlreadySaved,
                )
                SaveResult.Failed -> _messages.send(TranscriptMessage.LearningFailed)
            }
        }
    }

    // region NSReader: word lookup panel

    private val _lookupState = MutableStateFlow(LookupUiState())
    val lookupState = _lookupState.asStateFlow()

    /** Open the lookup panel for a word (double-tap). */
    fun openWordLookup(word: String) {
        val trimmed = word.trim().trim(' ', '.', ',', '!', '?', '"', '\'')
        if (trimmed.isEmpty()) return
        _uiState.update { it.copy(lookupWord = trimmed) }
        _lookupState.value = LookupUiState(
            word = trimmed,
            mode = dictionaryManager.lookupMode,
            isEudicInstalled = dictionaryManager.isEudicInstalled(),
            dictionaryInfo = dictionaryManager.dictionaryInfo,
            dictionaries = dictionaryManager.dictionaries,
            activeDictionaryId = dictionaryManager.activeDictionaryId,
        )
        viewModelScope.launch {
            val entry = dictionaryManager.lookupLocal(trimmed)
            val meaning = entry?.meaning.orEmpty()
            _lookupState.update { it.copy(localMeaning = meaning, phonetic = entry?.phonetic.orEmpty()) }
            // NSReader: looking up a word automatically records it into the vocabulary list
            // so it is available for review in Words, with definition + phonetic.
            val uuid = episodeUuid.orEmpty()
            val episode = uuid.takeIf { it.isNotBlank() }?.let { episodeManager.findByUuid(it) }
            learningManager.saveWord(
                word = trimmed,
                sourceEpisodeUuid = uuid,
                sourcePodcastUuid = (episode?.podcastUuid ?: podcastUuid).orEmpty(),
                sourceTitle = episode?.title.orEmpty(),
                definition = meaning,
                phonetic = entry?.phonetic.orEmpty(),
                exampleSentence = "",
            )
            // Auto-resolve according to the chosen mode.
            when (dictionaryManager.lookupMode) {
                LookupMode.EUDIC_PEEK -> openInEudic(usePeek = true)
                LookupMode.EUDIC_APP -> openInEudic(usePeek = false)
                LookupMode.LOCAL_THEN_EUDIC -> {
                    if (meaning.isBlank() && dictionaryManager.isEudicInstalled()) {
                        openInEudic(usePeek = true)
                    }
                }
                LookupMode.LOCAL_ONLY -> Unit
            }
        }
    }

    fun closeWordLookup() {
        _uiState.update { it.copy(lookupWord = null) }
        _lookupState.value = LookupUiState(
            mode = dictionaryManager.lookupMode,
            isEudicInstalled = dictionaryManager.isEudicInstalled(),
            dictionaryInfo = dictionaryManager.dictionaryInfo,
            dictionaries = dictionaryManager.dictionaries,
            activeDictionaryId = dictionaryManager.activeDictionaryId,
        )
    }

    // region NSReader: AI tool panel (long-press -> AI Explain)

    /** Open the AI-tool panel for the selected transcript sentence. */
    fun openAiTool(sentence: String) {
        val trimmed = sentence.trim()
        if (trimmed.isEmpty()) return
        _uiState.update { it.copy(aiToolSentence = trimmed, lookupWord = null) }
    }

    fun closeAiTool() {
        _uiState.update { it.copy(aiToolSentence = null) }
    }

    /**
     * Save the sentence to Quotes and store the user-pasted AI-tool answer in its
     * paraphrase field (shown as the AI explanation in the quote detail page).
     */
    fun saveAiToolAnswer(answer: String) {
        val sentence = _uiState.value.aiToolSentence ?: return
        val trimmedAnswer = answer.trim()
        if (trimmedAnswer.isEmpty()) return
        val uuid = episodeUuid.orEmpty()
        viewModelScope.launch {
            val episode = uuid.takeIf { it.isNotBlank() }?.let { episodeManager.findByUuid(it) }
            // Reuse an existing quote with the same text, otherwise create one.
            val result = learningManager.saveQuote(
                text = sentence,
                sourceEpisodeUuid = uuid,
                sourcePodcastUuid = (episode?.podcastUuid ?: podcastUuid).orEmpty(),
                sourceTitle = episode?.title.orEmpty(),
            )
            val quoteUuid = when (result) {
                is SaveResult.Saved -> result.uuid
                SaveResult.Failed -> {
                    _messages.send(TranscriptMessage.LearningFailed)
                    return@launch
                }
            }
            val quote = learningManager.getQuote(quoteUuid)
            if (quote != null) {
                learningManager.updateQuote(quote.copy(aiParaphrase = trimmedAnswer))
            }
            _uiState.update { it.copy(aiToolSentence = null) }
            _messages.send(TranscriptMessage.AiToolSaved)
        }
    }

    // endregion

    /** Switch the active local dictionary and re-run the current lookup. */
    fun selectDictionary(id: String) {
        dictionaryManager.setActiveDictionary(id)
        viewModelScope.launch {
            val entry = dictionaryManager.lookupLocal(_lookupState.value.word)
            _lookupState.update {
                it.copy(
                    dictionaries = dictionaryManager.dictionaries,
                    activeDictionaryId = dictionaryManager.activeDictionaryId,
                    dictionaryInfo = dictionaryManager.dictionaryInfo,
                    localMeaning = entry?.meaning.orEmpty(),
                    phonetic = entry?.phonetic.orEmpty(),
                )
            }
        }
    }

    fun removeDictionary(id: String) {
        viewModelScope.launch {
            dictionaryManager.removeDictionary(id)
            _lookupState.update {
                it.copy(
                    dictionaries = dictionaryManager.dictionaries,
                    activeDictionaryId = dictionaryManager.activeDictionaryId,
                    dictionaryInfo = dictionaryManager.dictionaryInfo,
                )
            }
        }
    }

    fun lookupInEudic(usePeek: Boolean) {
        openInEudic(usePeek)
    }

    private fun openInEudic(usePeek: Boolean) {
        viewModelScope.launch {
            val result = dictionaryManager.openInEudic(_lookupState.value.word, usePeek)
            if (result.isFailure) {
                _messages.send(TranscriptMessage.EudicUnavailable)
            }
        }
    }

    fun setLookupMode(mode: LookupMode) {
        dictionaryManager.setLookupMode(mode)
        _lookupState.update { it.copy(mode = mode) }
    }

    fun importDictionary(uri: android.net.Uri) {
        viewModelScope.launch {
            _lookupState.update { it.copy(busy = true) }
            val result = dictionaryManager.importDictionary(uri)
            _lookupState.update {
                it.copy(
                    busy = false,
                    dictionaryInfo = dictionaryManager.dictionaryInfo,
                    dictionaries = dictionaryManager.dictionaries,
                    activeDictionaryId = dictionaryManager.activeDictionaryId,
                )
            }
            result.fold(
                onSuccess = { count ->
                    _messages.send(TranscriptMessage.DictionaryImported(count))
                    val word = _lookupState.value.word
                    if (word.isNotBlank()) {
                        val entry = dictionaryManager.lookupLocal(word)
                        _lookupState.update {
                            it.copy(localMeaning = entry?.meaning.orEmpty(), phonetic = entry?.phonetic.orEmpty())
                        }
                    }
                },
                onFailure = { error -> _messages.send(TranscriptMessage.DictionaryImportFailed(error.message.orEmpty())) },
            )
        }
    }

    fun clearDictionary() {
        viewModelScope.launch {
            dictionaryManager.clearDictionary()
            _lookupState.update {
                it.copy(
                    dictionaryInfo = dictionaryManager.dictionaryInfo,
                    dictionaries = dictionaryManager.dictionaries,
                    activeDictionaryId = dictionaryManager.activeDictionaryId,
                    localMeaning = "",
                    phonetic = "",
                )
            }
        }
    }

    /** Save the looked-up word into the vocabulary list. */
    fun saveLookupWord() {
        val word = _lookupState.value.word
        val uuid = episodeUuid ?: return
        viewModelScope.launch {
            val episode = episodeManager.findByUuid(uuid)
            val entry = dictionaryManager.lookupLocal(word)
            val result = learningManager.saveWord(
                word = word,
                sourceEpisodeUuid = uuid,
                sourcePodcastUuid = podcastUuid.orEmpty(),
                sourceTitle = episode?.title.orEmpty(),
                definition = _lookupState.value.localMeaning.ifBlank { entry?.meaning.orEmpty() },
                phonetic = entry?.phonetic.orEmpty(),
                exampleSentence = _lookupState.value.localMeaning,
            )
            when (result) {
                is SaveResult.Saved -> _messages.send(
                    if (result.isNew) TranscriptMessage.WordSaved else TranscriptMessage.AlreadySaved,
                )
                SaveResult.Failed -> _messages.send(TranscriptMessage.LearningFailed)
            }
        }
    }

    // endregion

    private suspend fun buildBookmarkFromSelection(transcript: Transcript.Text, selectedText: String): Pair<Bookmark, Boolean>? {
        if (!transcript.isGenerated) return null
        val model = BookmarkTranscript.from(transcript)
        val span = model.selectionDisplaySpan(selectedText) ?: return null
        val passage = model.passage(span)
        if (passage.text.isEmpty()) return null
        val referenceTimeMs = model.referenceTimeMsAt(span.start) ?: return null
        val episode = episodeManager.findByUuid(transcript.episodeUuid) ?: return null

        val playbackMs = fingerprintTimingManager.playbackTimeMs(forReferenceTime = referenceTimeMs / 1000.0) ?: return null
        val timeSecs = playbackMs / 1000
        val referenceTimeSecs = (referenceTimeMs / 1000).toInt()

        val isNew = bookmarkManager.findByEpisodeTime(episode, timeSecs) == null
        val bookmark = bookmarkManager.add(
            episode = episode,
            timeSecs = timeSecs,
            title = context.getString(LR.string.bookmark),
            creationSource = BookmarkSourceType.Transcript,
            passage = passage.text,
            passageLocation = passage.location,
            referenceTime = referenceTimeSecs,
        )
        return bookmark to isNew
    }

    private suspend fun trackTranscriptShown(transcript: Transcript, episodeUuid: String) {
        val isPaywallVisible = !_uiState.value.isPlusUser && transcript.isGenerated
        if (isPaywallVisible) {
            track { source, podcastUuid, episodeUuid ->
                TranscriptGeneratedPaywallShownEvent(
                    podcastUuid = podcastUuid,
                    episodeUuid = episodeUuid,
                    source = source,
                )
            }
        } else {
            val hasEpisodeChat = if (FeatureFlag.isEnabled(Feature.EPISODE_CHAT)) {
                try {
                    chatManager.hasChatWithMessages(episodeUuid)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null
                }
            } else {
                null
            }
            track { source, podcastUuid, episodeUuid ->
                TranscriptShownEvent(
                    type = transcript.type.analyticsValue,
                    showAsWebpage = transcript is Transcript.Web,
                    podcastUuid = podcastUuid,
                    episodeUuid = episodeUuid,
                    source = source,
                    hasEpisodeChat = hasEpisodeChat,
                )
            }
        }
    }

    fun trackAutoScrollResumed(manualScrollDurationMs: Long?) {
        track { source, podcastUuid, episodeUuid ->
            SyncedTranscriptsAutoScrollResumedEvent(
                manualScrollDurationMs = manualScrollDurationMs,
                podcastUuid = podcastUuid,
                episodeUuid = episodeUuid,
                source = source,
            )
        }
    }

    fun track(event: (TranscriptSourceType, podcastUuid: String, episodeUuid: String) -> Trackable) {
        val podcastUuid = podcastUuid ?: AnalyticsTracker.INVALID_OR_NULL_VALUE
        val episodeUuid = episodeUuid ?: AnalyticsTracker.INVALID_OR_NULL_VALUE
        val event = event(source.analyticsValue, podcastUuid, episodeUuid)
        eventHorizon.track(event)
    }

    private fun FingerprintTimingManager.State.analyticsName() = when (this) {
        FingerprintTimingManager.State.Idle -> "idle"
        FingerprintTimingManager.State.Preparing -> "preparing"
        is FingerprintTimingManager.State.Active -> "active"
        is FingerprintTimingManager.State.Failed -> "failed"
        is FingerprintTimingManager.State.Unavailable -> "unavailable"
    }

    private suspend fun updateEpisodeMetadata(episodeUuid: String) {
        if (this.episodeUuid != episodeUuid) {
            this.episodeUuid = episodeUuid
            this.podcastUuid = episodeManager.findByUuid(episodeUuid)?.podcastUuid
        }
    }

    enum class Source(
        val analyticsValue: TranscriptSourceType,
    ) {
        Episode(
            analyticsValue = TranscriptSourceType.Episode,
        ),
        Player(
            analyticsValue = TranscriptSourceType.Player,
        ),
    }

    @AssistedFactory
    interface Factory {
        fun create(source: Source): TranscriptViewModel
    }
}

sealed interface TranscriptMessage {
    data object TapToSeekStreamingUnavailable : TranscriptMessage
    data object BookmarkFailed : TranscriptMessage
    data object WordSaved : TranscriptMessage
    data object QuoteSaved : TranscriptMessage
    data object AlreadySaved : TranscriptMessage
    data object LearningFailed : TranscriptMessage
    data object EudicUnavailable : TranscriptMessage
    data object AiToolSaved : TranscriptMessage
    data object ExportFailed : TranscriptMessage
    data class DictionaryImported(val count: Int) : TranscriptMessage
    data class DictionaryImportFailed(val reason: String) : TranscriptMessage
    data class OpenBookmarkEditor(val bookmarkUuid: String, val isNewBookmark: Boolean, val fromEpisode: Boolean) : TranscriptMessage
}

/** State for the NSReader word-lookup panel. */
data class LookupUiState(
    val word: String = "",
    val localMeaning: String = "",
    val phonetic: String = "",
    val mode: LookupMode = LookupMode.LOCAL_THEN_EUDIC,
    val isEudicInstalled: Boolean = false,
    val dictionaryInfo: DictionaryInfo = DictionaryInfo(false, 0, ""),
    val dictionaries: List<DictionaryMeta> = emptyList(),
    val activeDictionaryId: String? = null,
    val busy: Boolean = false,
)

data class UiState(
    val transcriptState: TranscriptState,
    val searchState: SearchState,
    val isPlusUser: Boolean,
    val isFreeTrialAvailable: Boolean,
    val syncedState: FingerprintTimingManager.State = FingerprintTimingManager.State.Idle,
    val playingEpisodeUuid: String? = null,
    /** NSReader: non-null when the word-lookup panel is open (double-tap on a word). */
    val lookupWord: String? = null,
    /** NSReader: non-null when the AI-tool panel is open (long-press selection -> AI Explain). */
    val aiToolSentence: String? = null,
) {
    // NSReader: generated transcripts are available to everyone; no paywall is shown.
    val isPaywallVisible get() = false

    val isTextTranscriptLoaded get() = (transcriptState as? TranscriptState.Loaded)?.transcript is Transcript.Text

    val transcriptEpisodeUuid get() = (transcriptState as? TranscriptState.Loaded)?.transcript?.episodeUuid

    val isSyncedActive get() = syncedState is FingerprintTimingManager.State.Active &&
        transcriptEpisodeUuid != null &&
        transcriptEpisodeUuid == playingEpisodeUuid

    val isGeneratedTextTranscript get() = ((transcriptState as? TranscriptState.Loaded)?.transcript as? Transcript.Text)?.isGenerated == true

    // NSReader: any loaded text transcript (author-provided or generated) is tappable, and it
    // does not have to be the episode currently playing — tapping a line seeks playback to it.
    val isTapToSeekAvailable get() = isTextTranscriptLoaded &&
        !isPaywallVisible &&
        transcriptEpisodeUuid != null

    // Passages only exist against the generated transcript, which needs the fingerprint mapping
    // (playing + synced) to place the bookmark on the audio.
    val isBookmarkFromSelectionAvailable get() = isGeneratedTextTranscript && isSyncedActive

    companion object {
        val Empty = UiState(
            transcriptState = TranscriptState.Loading,
            searchState = SearchState.Empty,
            isPlusUser = false,
            isFreeTrialAvailable = false,
        )
    }
}

sealed interface TranscriptState {
    data object Loading : TranscriptState

    data class Loaded(
        val transcript: Transcript,
    ) : TranscriptState

    data object NoContent : TranscriptState

    data object Failure : TranscriptState
}

data class SearchState(
    val isSearchOpen: Boolean,
    val searchTerm: String,
    val matches: SearchMatches,
) {
    companion object {
        val Empty = SearchState(
            isSearchOpen = false,
            searchTerm = "",
            matches = SearchMatches(
                selectedCoordinate = null,
                matchingCoordinates = emptyMap(),
            ),
        )
    }
}
