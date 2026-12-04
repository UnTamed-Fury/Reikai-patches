package reikai.novel.translation

/**
 * A per-entry list of source term to chosen spelling, applied the same way whatever the engine
 * (docs/dev/plans/novel-translation.md, "Glossary"). Before translating, a term is replaced by its
 * spelling, longest first and at word boundaries in a spaced script; after, a case variant of a
 * spelling goes back to it exactly, only where a swap happened and no more times than it swapped,
 * so an ordinary word elsewhere is never rewritten.
 */
class TranslationGlossary(entries: List<Pair<String, String>>) {

    /** A term under two characters would rewrite fragments of other words. */
    private val terms = entries
        .filter { (term, spelling) -> term.length >= MIN_TERM_LENGTH && spelling.isNotEmpty() }
        .distinct()
        .sortedByDescending { it.first.length }

    fun isEmpty(): Boolean = terms.isEmpty()

    /** The text an engine sees, and what was swapped for putting the spellings back afterwards. */
    fun apply(text: String, spaced: Boolean): Swapped {
        val swaps = LinkedHashMap<String, Int>()
        var swapped = text
        for ((term, spelling) in terms) {
            val regex = if (spaced) {
                Regex("(?<![\\p{L}\\p{N}])${Regex.escape(term)}(?![\\p{L}\\p{N}])")
            } else {
                Regex(Regex.escape(term))
            }
            var count = 0
            swapped = regex.replace(swapped) { match ->
                // A term that is its own spelling fixes nothing, so it is not a swap.
                if (match.value == spelling) {
                    match.value
                } else {
                    count++
                    spelling
                }
            }
            if (count > 0) swaps[spelling] = (swaps[spelling] ?: 0) + count
        }
        return Swapped(swapped, swaps, spaced)
    }

    private companion object {
        const val MIN_TERM_LENGTH = 2
    }
}

/** [text] as sent, with what [TranslationGlossary.apply] swapped, for [restore]. */
class Swapped(val text: String, private val swaps: Map<String, Int>, private val spaced: Boolean) {

    /** Restores each swapped spelling's case variants to it, each no more times than it swapped. */
    fun restore(answer: String): String {
        var restored = answer
        for ((spelling, budget) in swaps) {
            val pattern = if (spaced) {
                "(?i)(?<![\\p{L}\\p{N}])${Regex.escape(spelling)}(?![\\p{L}\\p{N}])"
            } else {
                "(?i)${Regex.escape(spelling)}"
            }
            var left = budget
            restored = Regex(pattern).replace(restored) { match ->
                if (match.value == spelling || left == 0) {
                    match.value
                } else {
                    left--
                    spelling
                }
            }
        }
        return restored
    }
}
