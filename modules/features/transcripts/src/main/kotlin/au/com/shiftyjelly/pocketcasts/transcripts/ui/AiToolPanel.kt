package au.com.shiftyjelly.pocketcasts.transcripts.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.Button
import androidx.compose.material.Card
import androidx.compose.material.Icon
import androidx.compose.material.IconButton
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedButton
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Text
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import au.com.shiftyjelly.pocketcasts.localization.R as LR

/**
 * NSReader AI-tool panel. Shown when the user picks "AI Explain" from the transcript
 * text-selection menu. It never performs AI inference itself: it copies the selected
 * sentence, lets the user open a device-installed AI tool (Qwen / Bigme GPT / ...) via
 * the system share sheet, and stores the pasted answer into Quotes as the sentence's
 * AI explanation.
 */
@Composable
internal fun AiToolPanel(
    sentence: String,
    onDismiss: () -> Unit,
    onSave: (answer: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var answer by remember { mutableStateOf("") }

    Box(
        modifier = modifier
            .background(Color(0x99000000))
            .clickable(onClick = onDismiss),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Card(
            shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
            backgroundColor = MaterialTheme.colors.surface,
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = {}),
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = stringResource(LR.string.ai_tool_title),
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Filled.Close, contentDescription = stringResource(LR.string.learning_close))
                    }
                }

                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(LR.string.ai_tool_sentence_label),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.6f),
                )
                Text(
                    text = sentence,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(top = 4.dp),
                )

                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = { copySentence(context, sentence) },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(stringResource(LR.string.ai_tool_copy))
                    }
                    OutlinedButton(
                        onClick = { openAiTool(context, sentence) },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(stringResource(LR.string.ai_tool_open))
                    }
                }

                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(LR.string.ai_tool_hint),
                    fontSize = 12.sp,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.6f),
                )

                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = answer,
                    onValueChange = { answer = it },
                    label = { Text(stringResource(LR.string.ai_tool_answer_hint)) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 100.dp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Default),
                    maxLines = 8,
                )

                Spacer(Modifier.height(12.dp))
                Button(
                    onClick = { if (answer.isNotBlank()) onSave(answer) },
                    enabled = answer.isNotBlank(),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(LR.string.ai_tool_save))
                }
            }
        }
    }
}

private fun copySentence(context: Context, sentence: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    if (clipboard != null) {
        clipboard.setPrimaryClip(ClipData.newPlainText("sentence", sentence))
        Toast.makeText(context, LR.string.ai_tool_copied, Toast.LENGTH_SHORT).show()
    }
}

private fun openAiTool(context: Context, sentence: String) {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, sentence)
    }
    val chooser = Intent.createChooser(intent, context.getString(LR.string.ai_tool_open))
    chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(chooser)
    } catch (_: Exception) {
        Toast.makeText(context, LR.string.ai_tool_no_app, Toast.LENGTH_SHORT).show()
    }
}
