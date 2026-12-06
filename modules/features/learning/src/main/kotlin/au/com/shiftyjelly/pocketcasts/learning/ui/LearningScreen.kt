package au.com.shiftyjelly.pocketcasts.learning.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.Button
import androidx.compose.material.Card
import androidx.compose.material.Divider
import androidx.compose.material.Icon
import androidx.compose.material.IconButton
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedButton
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.RadioButton
import androidx.compose.material.Tab
import androidx.compose.material.TabRow
import androidx.compose.material.Text
import androidx.compose.material.TextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import au.com.shiftyjelly.pocketcasts.learning.LearningTab
import au.com.shiftyjelly.pocketcasts.learning.LearningViewModel
import au.com.shiftyjelly.pocketcasts.learning.WordLookupUiState
import au.com.shiftyjelly.pocketcasts.localization.R as LR
import au.com.shiftyjelly.pocketcasts.models.entity.SavedQuote
import au.com.shiftyjelly.pocketcasts.models.entity.VocabularyItem
import au.com.shiftyjelly.pocketcasts.repositories.learning.LookupMode
import au.com.shiftyjelly.pocketcasts.repositories.learning.ReviewGrade

@Composable
fun LearningScreen(
    viewModel: LearningViewModel,
    onImportDictionary: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val tab by viewModel.tab.collectAsStateWithLifecycle()
    val query by viewModel.query.collectAsStateWithLifecycle()
    val starredOnly by viewModel.onlyStarred.collectAsStateWithLifecycle()
    val words by viewModel.words.collectAsStateWithLifecycle(emptyList())
    val quotes by viewModel.quotes.collectAsStateWithLifecycle(emptyList())
    val dueCount by viewModel.dueCount.collectAsStateWithLifecycle(0)
    val selectedWordUuid by viewModel.selectedWordUuid.collectAsStateWithLifecycle()
    val selectedQuoteUuid by viewModel.selectedQuoteUuid.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    val lookupState by viewModel.lookup.collectAsStateWithLifecycle()

    val exportText by viewModel.message.collectAsStateWithLifecycle()
    if (exportText != null) {
        ExportDialog(text = exportText.orEmpty(), onDismiss = viewModel::consumeMessage)
    }

    when {
        selectedWordUuid != null -> {
            WordDetail(
                uuid = selectedWordUuid.orEmpty(),
                viewModel = viewModel,
                busy = busy,
                modifier = modifier,
            )
        }
        selectedQuoteUuid != null -> {
            QuoteDetail(
                uuid = selectedQuoteUuid.orEmpty(),
                viewModel = viewModel,
                busy = busy,
                modifier = modifier,
            )
        }
        else -> {
            Column(modifier = modifier.fillMaxSize()) {
                TabRow(selectedTabIndex = tab.ordinal) {
                    Tab(
                        selected = tab == LearningTab.Vocabulary,
                        onClick = { viewModel.selectTab(LearningTab.Vocabulary) },
                        text = { Text(stringResource(LR.string.learning_words)) },
                    )
                    Tab(
                        selected = tab == LearningTab.Lookup,
                        onClick = {
                            viewModel.refreshLookupMeta()
                            viewModel.selectTab(LearningTab.Lookup)
                        },
                        text = { Text(stringResource(LR.string.learning_lookup)) },
                    )
                    Tab(
                        selected = tab == LearningTab.Quotes,
                        onClick = { viewModel.selectTab(LearningTab.Quotes) },
                        text = { Text(stringResource(LR.string.learning_quotes)) },
                    )
                    Tab(
                        selected = tab == LearningTab.Review,
                        onClick = { viewModel.selectTab(LearningTab.Review) },
                        text = { Text(stringResource(LR.string.learning_review) + if (dueCount > 0) " ($dueCount)" else "") },
                    )
                    Tab(
                        selected = tab == LearningTab.Settings,
                        onClick = { viewModel.selectTab(LearningTab.Settings) },
                        text = { Text(stringResource(LR.string.settings)) },
                    )
                }
                when (tab) {
                    LearningTab.Vocabulary -> VocabularyList(
                        query = query,
                        starredOnly = starredOnly,
                        words = words,
                        onQuery = viewModel::setQuery,
                        onToggleStarred = viewModel::toggleStarredFilter,
                        onOpen = viewModel::openWord,
                        onExport = viewModel::exportVocabulary,
                    )
                    LearningTab.Lookup -> LookupPanel(
                        state = lookupState,
                        viewModel = viewModel,
                        onImportDictionary = onImportDictionary,
                    )
                    LearningTab.Quotes -> QuotesList(
                        query = query,
                        starredOnly = starredOnly,
                        quotes = quotes,
                        onQuery = viewModel::setQuery,
                        onToggleStarred = viewModel::toggleStarredFilter,
                        onOpen = viewModel::openQuote,
                        onExport = viewModel::exportQuotes,
                    )
                    LearningTab.Review -> ReviewPlaceholder(
                        dueCount = dueCount,
                        onStart = { if (words.isNotEmpty()) viewModel.openWord(words.first().uuid) },
                    )
                    LearningTab.Settings -> AiSettings(viewModel)
                }
            }
        }
    }
}

@Composable
private fun SearchAndFilter(
    query: String,
    starredOnly: Boolean,
    onQuery: (String) -> Unit,
    onToggleStarred: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(12.dp)) {
        TextField(
            value = query,
            onValueChange = onQuery,
            placeholder = { Text(stringResource(LR.string.search)) },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(8.dp))
        IconButton(onClick = onToggleStarred) {
            Icon(
                imageVector = if (starredOnly) Icons.Filled.Star else Icons.Outlined.StarBorder,
                contentDescription = "Starred only",
                tint = if (starredOnly) Color(0xFFFFC107) else MaterialTheme.colors.onSurface,
            )
        }
    }
}

@Composable
private fun VocabularyList(
    query: String,
    starredOnly: Boolean,
    words: List<VocabularyItem>,
    onQuery: (String) -> Unit,
    onToggleStarred: () -> Unit,
    onOpen: (String) -> Unit,
    onExport: () -> Unit,
) {
    Column {
        SearchAndFilter(query, starredOnly, onQuery, onToggleStarred)
        Row(modifier = Modifier.padding(horizontal = 12.dp)) {
            Button(onClick = onExport) { Text(stringResource(LR.string.learning_export)) }
        }
        Spacer(Modifier.height(8.dp))
        LazyColumn(modifier = Modifier.fillMaxSize()) {
            items(words, key = { it.uuid }) { item ->
                WordRow(item = item, onClick = { onOpen(item.uuid) })
                Divider()
            }
        }
    }
}

@Composable
private fun WordRow(item: VocabularyItem, onClick: () -> Unit) {
    // NSReader: keep the list minimal — only the word itself. Definition/phonetic/source
    // remain available in the detail page.
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 14.dp, horizontal = 16.dp),
    ) {
        Text(item.word, fontWeight = FontWeight.Bold, fontSize = 18.sp)
    }
}

@Composable
private fun QuotesList(
    query: String,
    starredOnly: Boolean,
    quotes: List<SavedQuote>,
    onQuery: (String) -> Unit,
    onToggleStarred: () -> Unit,
    onOpen: (String) -> Unit,
    onExport: () -> Unit,
) {
    Column {
        SearchAndFilter(query, starredOnly, onQuery, onToggleStarred)
        Row(modifier = Modifier.padding(horizontal = 12.dp)) {
            Button(onClick = onExport) { Text(stringResource(LR.string.learning_export)) }
        }
        Spacer(Modifier.height(8.dp))
        LazyColumn(modifier = Modifier.fillMaxSize()) {
            items(quotes, key = { it.uuid }) { item ->
                QuoteRow(item = item, onClick = { onOpen(item.uuid) })
                Divider()
            }
        }
    }
}

@Composable
private fun QuoteRow(item: SavedQuote, onClick: () -> Unit) {
    // NSReader: keep the list minimal — only the sentence itself. Translation/AI explanation/
    // source remain available in the detail page.
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 14.dp, horizontal = 16.dp),
    ) {
        Text(item.text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun LookupPanel(
    state: WordLookupUiState,
    viewModel: LearningViewModel,
    onImportDictionary: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        var settingsExpanded by remember { mutableStateOf(false) }
        Text(stringResource(LR.string.learning_lookup), fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(12.dp))

        OutlinedTextField(
            value = state.query,
            onValueChange = viewModel::setLookupQuery,
            label = { Text(stringResource(LR.string.learning_lookup_hint)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Button(onClick = viewModel::performLookup, enabled = !state.busy, modifier = Modifier.weight(1f)) {
                Text(stringResource(LR.string.learning_lookup_action))
            }
            OutlinedButton(onClick = { viewModel.speakWord(state.query) }, enabled = state.query.isNotBlank(), modifier = Modifier.weight(1f)) {
                Text(stringResource(LR.string.learning_speak))
            }
        }

        Spacer(Modifier.height(16.dp))
        val result = state.result
        if (result != null) {
            Card(shape = RoundedCornerShape(8.dp), backgroundColor = MaterialTheme.colors.surface, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text(result.word, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    if (result.phonetic.isNotBlank()) {
                        Text(result.phonetic, fontSize = 14.sp, color = MaterialTheme.colors.onSurface.copy(alpha = 0.7f))
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(result.meaning, fontSize = 15.sp)
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = viewModel::saveLookupResult) {
                            Text(stringResource(LR.string.learning_add_to_words))
                        }
                        OutlinedButton(onClick = { viewModel.speakWord(result.word) }) {
                            Text(stringResource(LR.string.learning_speak))
                        }
                    }
                }
            }
        } else if (state.query.isNotBlank()) {
            Text(stringResource(LR.string.learning_lookup_no_result), fontSize = 13.sp, color = MaterialTheme.colors.onSurface.copy(alpha = 0.6f))
        }

        Spacer(Modifier.height(16.dp))
        Text(stringResource(LR.string.lookup_eudic_open), fontWeight = FontWeight.Bold)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
            OutlinedButton(onClick = { viewModel.openLookupInEudic(true) }, enabled = state.query.isNotBlank(), modifier = Modifier.weight(1f)) {
                Text(stringResource(LR.string.lookup_eudic_peek))
            }
            OutlinedButton(onClick = { viewModel.openLookupInEudic(false) }, enabled = state.query.isNotBlank(), modifier = Modifier.weight(1f)) {
                Text(stringResource(LR.string.lookup_eudic_open))
            }
        }

        Spacer(Modifier.height(16.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().clickable { settingsExpanded = !settingsExpanded }.padding(vertical = 6.dp),
        ) {
            Text(stringResource(LR.string.lookup_settings_title), fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Icon(
                imageVector = if (settingsExpanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                contentDescription = null,
            )
        }

        if (settingsExpanded) {
            Text(stringResource(LR.string.lookup_mode_title), fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 4.dp))
            listOf(
                LookupMode.LOCAL_THEN_EUDIC to LR.string.lookup_mode_local_then_eudic,
                LookupMode.EUDIC_PEEK to LR.string.lookup_mode_eudic_peek,
                LookupMode.EUDIC_APP to LR.string.lookup_mode_eudic_app,
                LookupMode.LOCAL_ONLY to LR.string.lookup_mode_local_only,
            ).forEach { (mode, labelRes) ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().clickable { viewModel.setLookupMode(mode) }.padding(vertical = 6.dp),
                ) {
                    RadioButton(selected = state.mode == mode, onClick = { viewModel.setLookupMode(mode) })
                    Text(stringResource(labelRes), fontSize = 14.sp)
                }
            }

            Spacer(Modifier.height(16.dp))
            Text(stringResource(LR.string.lookup_dictionary), fontWeight = FontWeight.Bold)
            Text(
                stringResource(LR.string.lookup_dictionary_status, state.entryCount),
                fontSize = 13.sp,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.6f),
                modifier = Modifier.padding(top = 4.dp),
            )
            if (state.dictionaries.isNotEmpty()) {
                Text(stringResource(LR.string.lookup_select_dictionary), fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 10.dp))
                state.dictionaries.forEach { dict ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().clickable { viewModel.selectDictionary(dict.id) }.padding(vertical = 6.dp),
                    ) {
                        RadioButton(selected = dict.id == state.activeDictionaryId, onClick = { viewModel.selectDictionary(dict.id) })
                        Text(dict.displayName, fontSize = 13.sp, modifier = Modifier.weight(1f))
                        IconButton(onClick = { viewModel.removeDictionary(dict.id) }) {
                            Icon(Icons.Filled.Close, contentDescription = stringResource(LR.string.lookup_remove_dictionary))
                        }
                    }
                }
            } else {
                Text(stringResource(LR.string.lookup_no_dictionary), fontSize = 12.sp, color = MaterialTheme.colors.onSurface.copy(alpha = 0.5f), modifier = Modifier.padding(top = 4.dp))
            }
            Text(
                stringResource(LR.string.lookup_dictionary_hint),
                fontSize = 12.sp,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.5f),
                modifier = Modifier.padding(top = 4.dp),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                OutlinedButton(onClick = { onImportDictionary?.invoke() }, modifier = Modifier.weight(1f)) {
                    Text(stringResource(LR.string.lookup_import_dictionary))
                }
                OutlinedButton(onClick = viewModel::clearDictionary, enabled = state.entryCount > 0, modifier = Modifier.weight(1f)) {
                    Text(stringResource(LR.string.lookup_clear_dictionary))
                }
            }
        }
    }
}

@Composable
private fun WordDetail(uuid: String, viewModel: LearningViewModel, busy: Boolean, modifier: Modifier) {
    // Render from the already-observed, filtered word list so paging follows the visible order.
    val words by viewModel.words.collectAsStateWithLifecycle(emptyList())
    val index = words.indexOfFirst { it.uuid == uuid }
    val item = words.getOrNull(index)
    Column(modifier = modifier.fillMaxSize().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(LR.string.learning_word_detail), fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            if (index >= 0) {
                Text("${index + 1}/${words.size}", fontSize = 13.sp, color = MaterialTheme.colors.onSurface.copy(alpha = 0.6f))
            }
            IconButton(onClick = viewModel::closeWord) { Text("✕") }
        }
        if (item == null) {
            Text(stringResource(LR.string.learning_not_found))
            return@Column
        }

        // NSReader: page between words without leaving the detail page.
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
            OutlinedButton(
                onClick = { if (index > 0) viewModel.openWord(words[index - 1].uuid) },
                enabled = index > 0,
                modifier = Modifier.weight(1f),
            ) { Text(stringResource(LR.string.learning_previous_word)) }
            OutlinedButton(
                onClick = { if (index in words.indices && index < words.lastIndex) viewModel.openWord(words[index + 1].uuid) },
                enabled = index in words.indices && index < words.lastIndex,
                modifier = Modifier.weight(1f),
            ) { Text(stringResource(LR.string.learning_next_word)) }
        }

        Column(modifier = Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(item.word, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(12.dp))
                OutlinedButton(onClick = { viewModel.speakWord(item.word) }) {
                    Text(stringResource(LR.string.learning_speak))
                }
            }
            if (item.phonetic.isNotBlank()) {
                Text(item.phonetic, fontSize = 16.sp, color = MaterialTheme.colors.onSurface.copy(alpha = 0.7f))
            }
            Spacer(Modifier.height(12.dp))
            if (item.definition.isNotBlank()) {
                Section(stringResource(LR.string.learning_definition), item.definition)
            }
            if (item.translation.isNotBlank()) {
                Section(stringResource(LR.string.learning_translation), item.translation)
            }
            if (item.exampleSentence.isNotBlank()) {
                Section(stringResource(LR.string.learning_example), item.exampleSentence)
            }
            if (item.aiExplanation.isNotBlank()) {
                Section(stringResource(LR.string.learning_ai_explain), item.aiExplanation)
            }
            Spacer(Modifier.height(16.dp))
            Row {
                Button(onClick = { viewModel.explainWord(uuid) }, enabled = !busy) {
                    Text(if (busy) "..." else stringResource(LR.string.learning_ai_explain))
                }
                Spacer(Modifier.width(8.dp))
                IconButton(onClick = { viewModel.setWordStarred(uuid, !item.starred) }) {
                    Icon(
                        if (item.starred) Icons.Filled.Star else Icons.Outlined.StarBorder,
                        contentDescription = "Star",
                    )
                }
                IconButton(onClick = { viewModel.deleteWord(uuid) }) {
                    Icon(Icons.Default.Delete, contentDescription = "Delete")
                }
            }
            Spacer(Modifier.height(24.dp))
            Text(stringResource(LR.string.learning_review), fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                OutlinedButton(onClick = { viewModel.reviewWord(uuid, ReviewGrade.Again) }) { Text(stringResource(LR.string.learning_again)) }
                OutlinedButton(onClick = { viewModel.reviewWord(uuid, ReviewGrade.Hard) }) { Text(stringResource(LR.string.learning_hard)) }
                OutlinedButton(onClick = { viewModel.reviewWord(uuid, ReviewGrade.Good) }) { Text(stringResource(LR.string.learning_good)) }
                OutlinedButton(onClick = { viewModel.reviewWord(uuid, ReviewGrade.Easy) }) { Text(stringResource(LR.string.learning_easy)) }
            }
        }
    }
}

@Composable
private fun QuoteDetail(uuid: String, viewModel: LearningViewModel, busy: Boolean, modifier: Modifier) {
    val quotes by viewModel.quotes.collectAsStateWithLifecycle(emptyList())
    val item = quotes.find { it.uuid == uuid }
    Column(modifier = modifier.fillMaxSize().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(LR.string.learning_quote_detail), fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            IconButton(onClick = viewModel::closeQuote) { Text("✕") }
        }
        if (item == null) {
            Text(stringResource(LR.string.learning_not_found))
            return@Column
        }
        Text(item.text, fontSize = 18.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(12.dp))
        if (item.aiParaphrase.isNotBlank()) Section("Paraphrase", item.aiParaphrase)
        if (item.aiTranslation.isNotBlank() || item.translation.isNotBlank()) {
            Section("Translation", item.aiTranslation.ifBlank { item.translation })
        }
        if (item.aiLanguagePoints.isNotBlank()) Section("Language Points", item.aiLanguagePoints)
        Spacer(Modifier.height(16.dp))
        Row {
            Button(onClick = { viewModel.explainQuote(uuid) }, enabled = !busy) {
                Text(if (busy) "..." else stringResource(LR.string.learning_ai_explain))
            }
            Spacer(Modifier.width(8.dp))
            IconButton(onClick = { viewModel.setQuoteStarred(uuid, !item.starred) }) {
                Icon(if (item.starred) Icons.Filled.Star else Icons.Outlined.StarBorder, contentDescription = "Star")
            }
            IconButton(onClick = { viewModel.deleteQuote(uuid) }) {
                Icon(Icons.Default.Delete, contentDescription = "Delete")
            }
        }
    }
}

@Composable
private fun Section(title: String, body: String) {
    Card(
        shape = RoundedCornerShape(8.dp),
        backgroundColor = MaterialTheme.colors.surface,
        elevation = 1.dp,
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
    ) {
        Column(Modifier.padding(12.dp)) {
            Text(title, fontWeight = FontWeight.Bold, fontSize = 14.sp)
            Spacer(Modifier.height(4.dp))
            Text(body, fontSize = 15.sp, lineHeight = 22.sp)
        }
    }
}

@Composable
private fun ReviewPlaceholder(dueCount: Int, onStart: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(stringResource(LR.string.learning_due_today, dueCount), fontSize = 20.sp)
        Spacer(Modifier.height(16.dp))
        Button(onClick = onStart, enabled = dueCount > 0) { Text(stringResource(LR.string.learning_start_review)) }
    }
}

@Composable
private fun AiSettings(viewModel: LearningViewModel) {
    var endpoint by remember { mutableStateOf(viewModel.aiEndpoint) }
    var model by remember { mutableStateOf(viewModel.aiModel) }
    var key by remember { mutableStateOf("") }
    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Text(stringResource(LR.string.learning_ai_settings), fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Text(
            stringResource(LR.string.learning_ai_settings_hint),
            fontSize = 13.sp,
            color = MaterialTheme.colors.onSurface.copy(alpha = 0.6f),
            modifier = Modifier.padding(top = 8.dp),
        )
        Spacer(Modifier.height(16.dp))
        OutlinedTextField(value = endpoint, onValueChange = { endpoint = it }, label = { Text("Endpoint") }, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(value = model, onValueChange = { model = it }, label = { Text("Model") }, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = key,
            onValueChange = { key = it },
            label = { Text("API Key") },
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(16.dp))
        Button(onClick = { viewModel.saveAiConfig(endpoint, key, model) }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(LR.string.learning_save))
        }
    }
}

@Composable
private fun ExportDialog(text: String, onDismiss: () -> Unit) {
    androidx.compose.material.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(LR.string.learning_export_result)) },
        text = {
            LazyColumn(modifier = Modifier.height(300.dp)) { item { Text(text, fontSize = 13.sp) } }
        },
        buttons = {
            Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.End) {
                Button(onClick = onDismiss) { Text(stringResource(LR.string.learning_close)) }
            }
        },
    )
}
