package reikai.novel.translation

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.FormBody
import okhttp3.Request

/**
 * DeepL's API, free or pro. Each text is asked for as plain text, so no answer arrives escaped.
 * Request and response are pinned by `DeepLTranslateEngineTest` against the documented shapes.
 */
class DeepLTranslateEngine(
    private val http: TranslationHttp,
    private val json: Json,
    private val apiKey: String,
    private val free: Boolean,
    private val endpoint: String = if (free) FREE_URL else PRO_URL,
) : TranslationEngine {

    override val key: String = "deepl"

    override suspend fun translate(texts: List<String>, from: String, to: String): List<String> =
        http.translate(texts) { batch ->
            val form = FormBody.Builder().add("target_lang", to.uppercase())
            if (!TranslationEngine.detectsSource(from)) form.add("source_lang", from.uppercase())
            batch.forEach { form.add("text", it) }
            val request = Request.Builder()
                .url(endpoint)
                .header("Authorization", "DeepL-Auth-Key $apiKey")
                .post(form.build())
                .build()
            val answer = json.decodeFromString(Response.serializer(), http.send(request)).translations
            if (answer.size != batch.size) {
                throw TranslationError.BadAnswer("DeepL answered ${answer.size} of ${batch.size}")
            }
            answer.map { it.text }
        }

    @Serializable
    private data class Response(val translations: List<Translation>)

    @Serializable
    private data class Translation(val text: String)

    private companion object {
        const val PRO_URL = "https://api.deepl.com/v2/translate"
        const val FREE_URL = "https://api-free.deepl.com/v2/translate"
    }
}
