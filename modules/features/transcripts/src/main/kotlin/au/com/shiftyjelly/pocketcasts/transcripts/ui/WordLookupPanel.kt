package au.com.shiftyjelly.pocketcasts.transcripts.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.Button
import androidx.compose.material.Card
import androidx.compose.material.Icon
import androidx.compose.material.IconButton
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedButton
import androidx.compose.material.Text
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import au.com.shiftyjelly.pocketcasts.localization.R as LR
import au.com.shiftyjelly.pocketcasts.repositories.learning.LookupMode
import au.com.shiftyjelly.pocketcasts.transcripts.LookupUiState

/**
 * NSReader word-lookup panel. Shown when the user double-taps a word in the transcript.
 * Presents the local dictionary meaning and actions for Eudic / vocabulary / dictionary import.
 */
@Composable
internal fun WordLookupPanel(
    state: LookupUiState,
    theme: TranscriptTheme,
    onDismiss: () -> Unit,
    onLookupEudic: (Boolean) -> Unit,
    onSaveWord: () -> Unit,
    onSetMode: (LookupMode) -> Unit,
    onImportDictionary: () -> Unit,
    onClearDictionary: () -> Unit,
    onSelectDictionary: (String) -> Unit,
    onRemoveDictionary: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .background(Color(0x99000000))
            .clickable(enabled = true, onClick = onDismiss),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Card(
            shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
            backgroundColor = theme.background,
            modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = true, onClick = {}),
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
            ) {
                var settingsExpanded by remember { mutableStateOf(false) }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = state.word,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold,
                        color = theme.primaryText,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Filled.Close, contentDescription = stringResource(LR.string.learning_close), tint = theme.primaryText)
                    }
                }

                Spacer(Modifier.height(8.dp))

                // Local meaning
                val meaning = state.localMeaning
                if (state.phonetic.isNotBlank()) {
                    Text(
                        text = state.phonetic,
                        fontSize = 14.sp,
                        color = theme.secondaryText,
                        modifier = Modifier.padding(bottom = 4.dp),
                    )
                }
                if (meaning.isNotBlank()) {
                    Text(
                        text = stringResource(LR.string.lookup_local_meaning),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = theme.secondaryText,
                    )
                    Text(
                        text = meaning,
                        fontSize = 15.sp,
                        color = theme.primaryText,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                } else {
                    Text(
                        text = stringResource(LR.string.lookup_no_local_entry),
                        fontSize = 13.sp,
                        color = theme.secondaryText,
                    )
                }

                Spacer(Modifier.height(16.dp))

                // Actions
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(onClick = { onLookupEudic(true) }, modifier = Modifier.weight(1f)) {
                        Text(stringResource(LR.string.lookup_eudic_peek))
                    }
                    OutlinedButton(onClick = { onLookupEudic(false) }, modifier = Modifier.weight(1f)) {
                        Text(stringResource(LR.string.lookup_eudic_open))
                    }
                }
                Spacer(Modifier.height(8.dp))
                Button(onClick = onSaveWord, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(LR.string.learning_save_word))
                }

                Spacer(Modifier.height(16.dp))

                // Collapsible settings: lookup mode + local dictionary management.
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { settingsExpanded = !settingsExpanded }
                        .padding(vertical = 6.dp),
                ) {
                    Text(
                        text = stringResource(LR.string.lookup_settings_title),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = theme.primaryText,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(
                        imageVector = if (settingsExpanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                        contentDescription = null,
                        tint = theme.secondaryText,
                    )
                }

                if (settingsExpanded) {
                    // Lookup mode
                    Text(
                        text = stringResource(LR.string.lookup_mode_title),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = theme.primaryText,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                    val modes = listOf(
                        LookupMode.LOCAL_THEN_EUDIC to LR.string.lookup_mode_local_then_eudic,
                        LookupMode.EUDIC_PEEK to LR.string.lookup_mode_eudic_peek,
                        LookupMode.EUDIC_APP to LR.string.lookup_mode_eudic_app,
                        LookupMode.LOCAL_ONLY to LR.string.lookup_mode_local_only,
                    )
                    modes.forEach { (mode, labelRes) ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSetMode(mode) }
                                .padding(vertical = 6.dp),
                        ) {
                            androidx.compose.material.RadioButton(
                                selected = state.mode == mode,
                                onClick = { onSetMode(mode) },
                            )
                            Text(stringResource(labelRes), fontSize = 14.sp, color = theme.primaryText)
                        }
                    }

                    Spacer(Modifier.height(12.dp))

                    // Dictionary management
                    Text(
                        text = stringResource(LR.string.lookup_dictionary),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = theme.primaryText,
                    )
                    Text(
                        text = stringResource(
                            LR.string.lookup_dictionary_status,
                            state.dictionaryInfo.entryCount,
                        ),
                        fontSize = 13.sp,
                        color = theme.secondaryText,
                        modifier = Modifier.padding(top = 4.dp),
                    )

                    if (state.dictionaries.isNotEmpty()) {
                        Text(
                            text = stringResource(LR.string.lookup_select_dictionary),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = theme.secondaryText,
                            modifier = Modifier.padding(top = 10.dp),
                        )
                        state.dictionaries.forEach { dict ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onSelectDictionary(dict.id) }
                                    .padding(vertical = 6.dp),
                            ) {
                                androidx.compose.material.RadioButton(
                                    selected = dict.id == state.activeDictionaryId,
                                    onClick = { onSelectDictionary(dict.id) },
                                )
                                Text(
                                    text = dict.displayName,
                                    fontSize = 13.sp,
                                    color = theme.primaryText,
                                    modifier = Modifier.weight(1f),
                                )
                                IconButton(onClick = { onRemoveDictionary(dict.id) }) {
                                    Icon(Icons.Filled.Close, contentDescription = stringResource(LR.string.lookup_remove_dictionary), tint = theme.secondaryText)
                                }
                            }
                        }
                    } else {
                        Text(
                            text = stringResource(LR.string.lookup_no_dictionary),
                            fontSize = 12.sp,
                            color = theme.secondaryText,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }

                    Text(
                        text = stringResource(LR.string.lookup_dictionary_hint),
                        fontSize = 12.sp,
                        color = theme.secondaryText,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(onClick = onImportDictionary, modifier = Modifier.weight(1f)) {
                            Text(stringResource(LR.string.lookup_import_dictionary))
                        }
                        OutlinedButton(onClick = onClearDictionary, enabled = state.dictionaryInfo.isLoaded, modifier = Modifier.weight(1f)) {
                            Text(stringResource(LR.string.lookup_clear_dictionary))
                        }
                    }
                }
            }
        }
    }
}
