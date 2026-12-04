package reikai.novel.translation

import eu.kanade.tachiyomi.network.await
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

/**
 * The one HTTP layer every network engine goes through: one status-to-error rule, one retry rule
 * (429 and 5xx, backoff, at most two retries) and one request-size batcher.
 */
class TranslationHttp(
    private val client: OkHttpClient,
    /** Injected so a test runs the backoff without waiting. */
    private val pause: suspend (Long) -> Unit = { delay(it) },
) {

    /** Sends [request], retrying what the rule says to retry. The body text, on success. */
    suspend fun send(request: Request): String {
        var retries = 0
        while (true) {
            val response = try {
                client.newCall(request).await()
            } catch (e: IOException) {
                throw TranslationError.Unreachable(e)
            }
            val error = TranslationError.of(response.code)
            if (error == null) return response.use { it.body.string() }
            response.close()
            if (!isRetryable(error) || retries == BACKOFF_MS.size) throw error
            pause(BACKOFF_MS[retries])
            retries++
        }
    }

    /** Sends [texts] in batches a request can carry; [send] answers one batch in its order. */
    suspend fun translate(texts: List<String>, send: suspend (List<String>) -> List<String>): List<String> =
        batches(texts).flatMap { send(it) }

    private fun isRetryable(error: TranslationError): Boolean =
        error is TranslationError.RateLimited || error is TranslationError.Failed

    companion object {
        /** Longest request body the batcher fills to, in characters. */
        const val MAX_BATCH_CHARS = 5000

        val BACKOFF_MS = listOf(1000L, 3000L)

        /** Greedy by total length; a text over the limit goes alone, since it cannot be cut here. */
        fun batches(texts: List<String>, maxChars: Int = MAX_BATCH_CHARS): List<List<String>> {
            val batches = mutableListOf<List<String>>()
            var current = mutableListOf<String>()
            var chars = 0
            for (text in texts) {
                val oversized = text.length > maxChars
                if (current.isNotEmpty() && (chars + text.length > maxChars || oversized)) {
                    batches += current
                    current = mutableListOf()
                    chars = 0
                }
                current += text
                chars += text.length
                if (oversized) {
                    batches += current
                    current = mutableListOf()
                    chars = 0
                }
            }
            if (current.isNotEmpty()) batches += current
            return batches
        }
    }
}

/** Shared `q`/`target`/`format=text` JSON body fields used by Google Cloud and LibreTranslate. */
internal fun textTranslateFields(
    batch: List<String>,
    from: String,
    to: String,
): MutableMap<String, JsonElement> = mutableMapOf<String, JsonElement>(
    "q" to JsonArray(batch.map { JsonPrimitive(it) }),
    "target" to JsonPrimitive(to),
    "format" to JsonPrimitive("text"),
).apply {
    if (!TranslationEngine.detectsSource(from)) put("source", JsonPrimitive(from))
}
