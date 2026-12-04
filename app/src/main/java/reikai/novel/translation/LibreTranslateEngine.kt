package reikai.novel.translation

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Any LibreTranslate instance, with its key when the instance asks for one. A list sent as `q` is
 * answered as a list; some instances answer one text as a plain string.
 */
class LibreTranslateEngine(
    private val http: TranslationHttp,
    private val json: Json,
    private val baseUrl: String,
    private val apiKey: String = "",
) : TranslationEngine {

    override val key: String = "libre"

    override suspend fun translate(texts: List<String>, from: String, to: String): List<String> =
        http.translate(texts) { batch ->
            val fields = textTranslateFields(batch, from, to)
            if (apiKey.isNotEmpty()) fields["api_key"] = JsonPrimitive(apiKey)
            val request = Request.Builder()
                .url(baseUrl.trimEnd('/') + "/translate")
                .post(json.encodeToString(JsonObject(fields)).toRequestBody(JSON))
                .build()
            val answer = json.parseToJsonElement(http.send(request)).translatedTexts()
            if (answer.size != batch.size) {
                throw TranslationError.BadAnswer("LibreTranslate answered ${answer.size} of ${batch.size}")
            }
            answer
        }

    private fun JsonElement.translatedTexts(): List<String> {
        val translated = (this as? JsonObject)?.get("translatedText")
            ?: throw TranslationError.BadAnswer("LibreTranslate answered no translatedText")
        return when (translated) {
            is JsonArray -> translated.jsonArray.map { it.jsonPrimitive.content }
            is JsonPrimitive -> listOf(translated.content)
            else -> throw TranslationError.BadAnswer("LibreTranslate answered no translatedText")
        }
    }

    private companion object {
        val JSON = "application/json".toMediaType()
    }
}
