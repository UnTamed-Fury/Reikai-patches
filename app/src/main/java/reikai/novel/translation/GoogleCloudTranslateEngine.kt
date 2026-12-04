package reikai.novel.translation

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Google Cloud Translation (Basic v2). Each text is asked for with `format=text`, whose default is
 * HTML, so the answer is not entity-escaped.
 */
class GoogleCloudTranslateEngine(
    private val http: TranslationHttp,
    private val json: Json,
    private val apiKey: String,
    private val endpoint: String = ENDPOINT,
) : TranslationEngine {

    override val key: String = "google-cloud"

    override suspend fun translate(texts: List<String>, from: String, to: String): List<String> =
        http.translate(texts) { batch ->
            val fields = textTranslateFields(batch, from, to)
            val request = Request.Builder()
                .url("$endpoint?key=$apiKey")
                .post(json.encodeToString(JsonObject(fields)).toRequestBody(JSON))
                .build()
            val answer = json.decodeFromString(Response.serializer(), http.send(request)).data.translations
            if (answer.size != batch.size) {
                throw TranslationError.BadAnswer("Google answered ${answer.size} of ${batch.size}")
            }
            answer.map { it.translatedText }
        }

    @Serializable
    private data class Response(val data: Data)

    @Serializable
    private data class Data(val translations: List<Translation>)

    @Serializable
    private data class Translation(val translatedText: String)

    private companion object {
        val JSON = "application/json".toMediaType()
        const val ENDPOINT = "https://translation.googleapis.com/language/translate/v2"
    }
}
