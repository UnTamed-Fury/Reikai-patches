package reikai.novel.translation

/**
 * An engine a chapter's prose can go to. It sees plain text only, never markup, and is asked once
 * per batch (docs/dev/plans/novel-translation.md, "Engines").
 */
interface TranslationEngine {

    /** Names the engine with its settings, a cache key's engine part: the model and prompt version included. */
    val key: String

    /**
     * Translates [texts] from [from] to [to], answering as many texts in the same order. [from] is
     * an engine language code, or blank for the engine to detect. Throws [TranslationError].
     */
    suspend fun translate(texts: List<String>, from: String, to: String): List<String>

    companion object {
        /** True when the engine is left to detect the source: a blank, `auto`, or a source that says `all`. */
        fun detectsSource(from: String): Boolean = from.isBlank() || from == "auto" || from == "all"
    }
}

/** Why an engine could not answer. The reader shows the reason and keeps the original (plan: "The seam"). */
sealed class TranslationError(message: String, cause: Throwable? = null) : Exception(message, cause) {
    class KeyRejected : TranslationError("The engine rejected the key")

    class Quota : TranslationError("The engine's quota is used up")

    class RateLimited : TranslationError("The engine asked to slow down")

    /** A 5xx. Retryable: the engine is up and asked again before the reader sees it. */
    class Failed(val status: Int) : TranslationError("The engine failed with HTTP $status")

    class Unreachable(cause: Throwable) : TranslationError("The engine could not be reached", cause)

    /** The engine answered something that is not a translation of what was sent. */
    class BadAnswer(message: String) : TranslationError(message)

    /** The one status-to-error rule every HTTP engine goes through. Null when the status is a success. */
    companion object {
        fun of(status: Int): TranslationError? = when (status) {
            in 200..299 -> null
            401, 403 -> KeyRejected()
            402, 456 -> Quota()
            429 -> RateLimited()
            in 500..599 -> Failed(status)
            else -> BadAnswer("HTTP $status")
        }
    }
}
