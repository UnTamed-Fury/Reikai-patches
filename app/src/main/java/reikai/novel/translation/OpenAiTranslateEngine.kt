package reikai.novel.translation

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Any OpenAI-compatible chat API: OpenAI, DeepSeek, NVIDIA NIM, Ollama, OpenRouter, and Gemini
 * through its `v1beta/openai/` base. Units go out as a JSON array with a versioned prompt and must
 * come back as an array of the same length, or the batch is asked again one unit at a time.
 */
class OpenAiTranslateEngine(
    private val http: TranslationHttp,
    private val json: Json,
    private val baseUrl: String,
    private val apiKey: String,
    private val model: String,
    private val systemPrompt: String = DEFAULT_SYSTEM_PROMPT,
) : TranslationEngine {

    override val key: String = "openai:$model:v$PROMPT_VERSION"

    override suspend fun translate(texts: List<String>, from: String, to: String): List<String> =
        http.translate(texts) { batch ->
            val answered = ask(batch, from, to)
            if (answered.size == batch.size) {
                answered
            } else {
                batch.map { ask(listOf(it), from, to).singleOrNull() ?: throw TranslationError.BadAnswer(UNANSWERED) }
            }
        }

    /** One chat completion; the content read as a JSON array of strings. */
    private suspend fun ask(batch: List<String>, from: String, to: String): List<String> {
        val source = if (TranslationEngine.detectsSource(from)) "the language it is written in" else from
        val prompt = systemPrompt.replace(SOURCE_PLACEHOLDER, source).replace(TARGET_PLACEHOLDER, to)
        val body = ChatRequest(
            model = model,
            messages = listOf(
                Message("system", prompt),
                Message("user", json.encodeToString(JsonArray(batch.map { JsonPrimitive(it) }))),
            ),
        )
        val request = Request.Builder()
            .url(baseUrl.trimEnd('/') + "/chat/completions")
            .header("Authorization", "Bearer $apiKey")
            .post(json.encodeToString(ChatRequest.serializer(), body).toRequestBody(JSON))
            .build()
        val content = json.parseToJsonElement(http.send(request)).content()
        return parseUnits(content) ?: throw TranslationError.BadAnswer(NOT_AN_ARRAY)
    }

    /** Gemini answers the content as text parts where OpenAI answers a string. */
    private fun JsonElement.content(): String {
        val message = jsonObject["choices"]?.jsonArray?.firstOrNull()?.jsonObject?.get("message")?.jsonObject
            ?: throw TranslationError.BadAnswer(NO_MESSAGE)
        return when (val content = message["content"]) {
            is JsonPrimitive -> content.jsonPrimitive.content
            is JsonArray ->
                content.jsonArray
                    .mapNotNull { it.jsonObject["text"]?.jsonPrimitive?.contentOrNull }
                    .joinToString("")
            else -> throw TranslationError.BadAnswer(NO_MESSAGE)
        }
    }

    /** A model may fence its JSON, so what runs from the first `[` to the last `]` is read. */
    private fun parseUnits(content: String): List<String>? {
        val start = content.indexOf('[')
        val end = content.lastIndexOf(']')
        if (start < 0 || end < start) return null
        return runCatching {
            Json.parseToJsonElement(content.substring(start, end + 1)).jsonArray.map { it.jsonPrimitive.content }
        }.getOrNull()
    }

    @Serializable
    private data class ChatRequest(
        val model: String,
        val messages: List<Message>,
    )

    @Serializable
    private data class Message(val role: String, val content: String)

    private companion object {
        val JSON: MediaType = "application/json".toMediaType()
        const val PROMPT_VERSION = 1
        const val SOURCE_PLACEHOLDER = "{SOURCE_LANG}"
        const val TARGET_PLACEHOLDER = "{TARGET_LANG}"
        const val NOT_AN_ARRAY = "The engine did not answer a JSON array"
        const val NO_MESSAGE = "The engine answered no message"
        const val UNANSWERED = "The engine left a unit unanswered"

        /** Changes to it change what the cache holds, so the prompt version moves with it. */
        val DEFAULT_SYSTEM_PROMPT = """
            You translate fiction from {SOURCE_LANG} into {TARGET_LANG}. The user message is a JSON array
            of text units. Answer with a JSON array of strings of exactly the same length and order, each
            the translation of its unit and nothing else: no numbering, notes, code fences or merged units.
            Keep names consistent and keep the tone of the original.
        """.trimIndent()
    }
}
