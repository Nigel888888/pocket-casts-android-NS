package au.com.shiftyjelly.pocketcasts.repositories.learning

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** Parsed result of an AI explanation, split into the three Pico sections. */
data class AiExplanation(
    val paraphrase: String,
    val translation: String,
    val languagePoints: String,
) {
    val isBlank: Boolean
        get() = paraphrase.isBlank() && translation.isBlank() && languagePoints.isBlank()
}

/**
 * Calls an OpenAI-compatible chat-completions endpoint (DeepSeek, OpenAI, local Ollama, ...).
 * Endpoint, model and API key are configured at runtime and stored in private preferences —
 * no credentials are compiled into the app or committed to the repository.
 */
@Singleton
class AiExplainClient @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("nsreader_ai_config", Context.MODE_PRIVATE)

    private val moshi: Moshi = Moshi.Builder().build()
    private val responseAdapter = moshi.adapter(ChatCompletionResponse::class.java)
    private val requestAdapter = moshi.adapter(ChatCompletionRequest::class.java)

    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .build()

    val endpoint: String get() = prefs.getString(KEY_ENDPOINT, DEFAULT_ENDPOINT) ?: DEFAULT_ENDPOINT
    val model: String get() = prefs.getString(KEY_MODEL, DEFAULT_MODEL) ?: DEFAULT_MODEL
    val hasKey: Boolean get() = getKey().isNotBlank()

    fun getKey(): String = prefs.getString(KEY_API_KEY, "").orEmpty()

    fun setConfig(endpoint: String, apiKey: String, model: String) {
        prefs.edit {
            putString(KEY_ENDPOINT, endpoint.trim().trimEnd('/'))
            putString(KEY_API_KEY, apiKey.trim())
            putString(KEY_MODEL, model.trim().ifBlank { DEFAULT_MODEL })
        }
    }

    suspend fun explainWord(word: String, sentence: String): AiExplanation = withContext(Dispatchers.IO) {
        val prompt = buildString {
            append("You are an English learning assistant. Respond strictly in three sections labeled EXACTLY as follows, each on its own line, with no markdown headings and no extra text.\n")
            append("PARAPHRASE:\n<plain English explanation of the word/phrase in context>\n")
            append("TRANSLATION:\n<Chinese translation of the word/phrase>\n")
            append("LANGUAGE POINTS:\n<only difficult idioms, collocations, phrasal verbs or grammar points; write in Chinese>\n\n")
            append("Word or phrase: ").append(word).append('\n')
            if (sentence.isNotBlank()) append("Example sentence: ").append(sentence).append('\n')
        }
        request(prompt)
    }

    suspend fun explainQuote(sentence: String): AiExplanation = withContext(Dispatchers.IO) {
        val prompt = buildString {
            append("You are an English learning assistant. Respond strictly in three sections labeled EXACTLY as follows, each on its own line, with no markdown headings and no extra text.\n")
            append("PARAPHRASE:\n<plain English paraphrase of the sentence>\n")
            append("TRANSLATION:\n<accurate Chinese translation considering the context>\n")
            append("LANGUAGE POINTS:\n<only difficult idioms, collocations, phrasal verbs or grammar points; write in Chinese>\n\n")
            append("Sentence: ").append(sentence).append('\n')
        }
        request(prompt)
    }

    private fun request(prompt: String): AiExplanation {
        val key = getKey()
        if (key.isBlank()) throw IllegalStateException("AI API key not configured")
        val url = endpoint.trim().trimEnd('/') + "/chat/completions"
        val body = ChatCompletionRequest(
            model = model,
            messages = listOf(
                ChatMessage(role = "system", content = "You are a helpful English-learning assistant."),
                ChatMessage(role = "user", content = prompt),
            ),
            temperature = 0.3,
        )
        val json = requestAdapter.toJson(body)
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $key")
            .header("Content-Type", "application/json")
            .post(json.toRequestBody(JSON_MEDIA))
            .build()
        val response = http.newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IOException("AI request failed: HTTP ${resp.code} ${resp.message}")
            }
            resp.body?.string().orEmpty()
        }
        val parsed = responseAdapter.fromJson(response)
            ?: throw IOException("Empty AI response")
        val content = parsed.choices?.firstOrNull()?.message?.content.orEmpty()
        if (content.isBlank()) throw IOException("AI returned empty content")
        return parseSections(content)
    }

    companion object {
        private const val KEY_ENDPOINT = "endpoint"
        private const val KEY_API_KEY = "api_key"
        private const val KEY_MODEL = "model"
        private const val DEFAULT_ENDPOINT = "https://api.deepseek.com/v1"
        private const val DEFAULT_MODEL = "deepseek-chat"
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

        fun parseSections(raw: String): AiExplanation {
            val paraphrase = StringBuilder()
            val translation = StringBuilder()
            val points = StringBuilder()
            var section = 0
            raw.lines().forEach { line ->
                val upper = line.trim().uppercase(Locale.ROOT)
                when {
                    upper.startsWith("PARAPHRASE:") -> {
                        section = 1
                        line.substringAfter(':').trim().let { if (it.isNotBlank()) paraphrase.appendLine(it) }
                    }
                    upper.startsWith("TRANSLATION:") -> {
                        section = 2
                        line.substringAfter(':').trim().let { if (it.isNotBlank()) translation.appendLine(it) }
                    }
                    upper.startsWith("LANGUAGE POINTS:") || upper.startsWith("LANGUAGE:") -> {
                        section = 3
                        line.substringAfter(':').trim().let { if (it.isNotBlank()) points.appendLine(it) }
                    }
                    else -> when (section) {
                        1 -> paraphrase.appendLine(line)
                        2 -> translation.appendLine(line)
                        3 -> points.appendLine(line)
                    }
                }
            }
            return AiExplanation(
                paraphrase = paraphrase.toString().trim(),
                translation = translation.toString().trim(),
                languagePoints = points.toString().trim(),
            )
        }
    }
}

@JsonClass(generateAdapter = true)
internal data class ChatCompletionRequest(
    val model: String,
    val messages: List<ChatMessage>,
    val temperature: Double,
)

@JsonClass(generateAdapter = true)
internal data class ChatMessage(
    val role: String,
    val content: String,
)

@JsonClass(generateAdapter = true)
internal data class ChatCompletionResponse(
    val choices: List<Choice>?,
) {
    @JsonClass(generateAdapter = true)
    data class Choice(
        val message: ChatMessage?,
    )
}
