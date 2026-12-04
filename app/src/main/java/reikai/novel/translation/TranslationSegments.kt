package reikai.novel.translation

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import reikai.domain.novel.text.TextSegments
import java.util.Locale

/**
 * Cuts a chapter into the prose an engine translates and rebuilds it from the answers, the one way
 * text reaches an engine (docs/dev/plans/novel-translation.md, "The kernel"). A stretch of inline text
 * between block edges, breaks, pictures, rules and blank lines is one unit, cut into sentence groups
 * past [MAX_UNIT_LENGTH]. Formatting inside a stretch is flattened, since no engine keeps a marker;
 * the elements that alone wrap the whole stretch are kept, and letterless marks (a footnote's `sup`,
 * code, a ruby reading) come back after the text. Each rebuild is wrapped in `<span data-rk-src="N">`.
 */
class TranslationSegments private constructor(
    private val body: Element,
    private val stretches: List<Stretch>,
    private val joiner: String,
    /** The distinct texts an engine is asked for, in order of first appearance. */
    val units: List<String>,
) {

    /** Each stretch's source text, by the index its `data-rk-src` carries. */
    val originals: List<String> = stretches.map { it.text }

    /**
     * Puts the answers back. [answers] has one entry per [units]; a null or blank entry leaves that
     * stretch's original markup whole, so a partial run never shows half a paragraph.
     */
    fun rebuild(answers: List<String?>): String {
        stretches.forEachIndexed { index, stretch ->
            val pieces = stretch.pieceIndices.map { i -> answers.getOrNull(i)?.trim()?.takeIf(String::isNotEmpty) }
            if (pieces.any { it == null }) return@forEachIndexed
            val span = Element("span").attr(SRC_ATTR, index.toString()).text(pieces.joinToString(joiner))
            val kept = stretch.wrappers + stretch.marks
            // The whitespace at a stretch's edges separates it from what follows, an image say.
            val first = stretch.nodes.first()
            if (stretch.startsWithSpace) first.before(TextNode(" "))
            if (stretch.wrappers.isEmpty()) {
                first.before(span)
            } else {
                stretch.wrappers.last().empty()
                stretch.wrappers.last().appendChild(span)
            }
            if (stretch.endsInSpace) first.before(TextNode(" "))
            var cursor: Node = span
            for (mark in stretch.marks) {
                cursor.after(mark)
                cursor = mark
            }
            stretch.nodes.filterNot { it in kept }.forEach(Node::remove)
        }
        return body.html()
    }

    private class Stretch(
        /** Every node from the first with prose to the last, marks and inner whitespace included. */
        val nodes: List<Node>,
        val text: String,
        val pieceIndices: List<Int>,
        /** The elements that alone held the prose, outermost first; the translation goes inside the last. */
        val wrappers: List<Element>,
        /** Elements copied back after the translation, in document order. */
        val marks: List<Element>,
        val startsWithSpace: Boolean,
        val endsInSpace: Boolean,
    )

    private class Prose {
        val text = StringBuilder()
        val marks = mutableListOf<Element>()
    }

    companion object {
        /** Longest text sent as one piece; a longer stretch is cut into sentence groups. */
        const val MAX_UNIT_LENGTH = 1000

        const val SRC_ATTR = "data-rk-src"

        /** Bumped whenever [prepare] changes what a unit holds, since the cache keys on it. */
        const val VERSION = 1

        private val UNSPACED_TARGETS = setOf(
            "ja", "zh", "th", "lo", "km", "my", "jpn", "zho", "tha", "lao", "khm", "mya",
        )

        private val BLOCK_EDGES = setOf(
            "address", "article", "aside", "audio", "blockquote", "br", "button", "canvas", "caption", "dd",
            "details", "dialog", "div", "dl", "dt", "embed", "fieldset", "figcaption", "figure", "footer",
            "form", "frame", "frameset", "h1", "h2", "h3", "h4", "h5", "h6", "header", "hr", "iframe", "img",
            "input", "li", "main", "map", "math", "menu", "nav", "noscript", "object", "ol", "p", "picture",
            "pre", "script", "section", "select", "source", "style", "summary", "svg", "table", "tbody", "td",
            "template", "textarea", "tfoot", "th", "thead", "tr", "track", "ul", "video",
        )

        /** Block edges that hold nothing to translate, so the walk never goes into them. */
        private val LEAF_BLOCKS = setOf(
            "audio", "br", "button", "canvas", "embed", "frame", "frameset", "hr", "iframe", "img", "input",
            "map", "math", "noscript", "object", "picture", "pre", "script", "select", "source", "style", "svg",
            "template", "textarea", "track", "video",
        )

        /** Elements whose text is content rather than prose: kept as they are, never sent. */
        private val KEPT_UNTRANSLATED = setOf("code", "kbd", "samp", "var", "img")

        private val READINGS = setOf("rt", "rp")

        private val BLANK_LINE = Regex("[\\r\\n][\\t \\u00a0]*[\\r\\n]")
        private val WHITESPACE = Regex("[\\s\\u00a0\\u2007\\u202f\\u2028\\u2029]+")

        fun prepare(html: String, source: Locale, target: Locale): TranslationSegments {
            val doc = Jsoup.parseBodyFragment(html)
            // Reflowing would merge the lines a text renderer keeps, as in the reader's own sanitizer.
            doc.outputSettings().prettyPrint(false)
            val units = LinkedHashMap<String, Int>()
            val stretches = mutableListOf<Stretch>()
            findStretches(doc.body(), source, units, stretches)
            return TranslationSegments(doc.body(), stretches, joinerFor(target), units.keys.toList())
        }

        /** Pieces of one translation go back together with nothing between them in an unspaced script. */
        private fun joinerFor(target: Locale): String {
            val unspaced = target.language.lowercase() in UNSPACED_TARGETS ||
                target.isO3Language.lowercase() in UNSPACED_TARGETS
            return if (unspaced) "" else " "
        }

        private fun findStretches(
            container: Element,
            source: Locale,
            units: MutableMap<String, Int>,
            out: MutableList<Stretch>,
        ) {
            val open = mutableListOf<Node>()
            fun close() {
                addStretch(open.toList(), source, units, out)
                open.clear()
            }
            for (child in container.childNodes().toList()) {
                val element = child as? Element
                if (element != null && element.tagName() in BLOCK_EDGES) {
                    close()
                    if (element.tagName() !in LEAF_BLOCKS) findStretches(element, source, units, out)
                    continue
                }
                if (child is TextNode) {
                    // A blank line is a paragraph where a source sent no tags; each side is its own stretch.
                    // splitText keeps the head on the receiver and returns the tail.
                    var text: TextNode = child
                    while (true) {
                        val breakAt = BLANK_LINE.find(text.wholeText)?.range ?: break
                        val tail = text.splitText(breakAt.first)
                        val rest = tail.splitText(breakAt.last + 1 - breakAt.first)
                        if (text.wholeText.isNotBlank()) open.add(text)
                        close()
                        text = rest
                    }
                    // Whitespace past the last lettered node only joins a stretch already open.
                    if (text.wholeText.isNotBlank() || open.isNotEmpty()) open.add(text)
                    continue
                }
                // Letterless nodes join a stretch so they come back after its text; on their own they stay put.
                open.add(child)
            }
            close()
        }

        private fun addStretch(
            nodes: List<Node>,
            source: Locale,
            units: MutableMap<String, Int>,
            out: MutableList<Stretch>,
        ) {
            if (nodes.isEmpty()) return
            val prose = Prose()
            nodes.forEach { read(it, prose) }
            val collapsed = WHITESPACE.replace(prose.text, " ")
            val text = collapsed.trim()
            if (text.none { Character.isLetter(it.code) }) return
            val pieces = splitIntoPieces(text, source)
            // Every element that alone holds the prose below it is kept, down to the innermost.
            val wrappers = mutableListOf<Element>()
            var holder = nodes.filter(::hasProse).singleOrNull() as? Element
            while (holder != null && holder.tagName() != "ruby" && holder.tagName() !in KEPT_UNTRANSLATED) {
                wrappers.add(holder)
                holder = holder.childNodes().filter(::hasProse).singleOrNull() as? Element
            }
            out += Stretch(
                nodes,
                text,
                pieces.map { units.getOrPut(it) { units.size } },
                wrappers,
                prose.marks,
                startsWithSpace = collapsed.startsWith(' '),
                endsInSpace = collapsed.endsWith(' '),
            )
        }

        private fun splitIntoPieces(text: String, source: Locale): List<String> {
            if (text.length <= MAX_UNIT_LENGTH) return listOf(text)
            val pieces = mutableListOf<String>()
            var from = 0
            for ((start, end) in TextSegments.sentences(text, 0, text.length, source)) {
                // A sentence past the limit on its own stays whole: an engine takes it or the stretch fails.
                if (end - from > MAX_UNIT_LENGTH && start > from) {
                    pieces += text.substring(from, start).trim()
                    from = start
                }
            }
            pieces += text.substring(from).trim()
            return pieces
        }

        private fun read(node: Node, prose: Prose) {
            when (node) {
                is TextNode -> prose.text.append(node.wholeText)
                is Element -> when (node.tagName()) {
                    "br", "hr" -> prose.text.append(' ')
                    "ruby" -> {
                        prose.marks.add(node)
                        rubyBase(node).forEach { read(it, prose) }
                    }
                    // Code and the like are content, and so is anything letterless (a footnote number).
                    in KEPT_UNTRANSLATED -> prose.marks.add(node)
                    else -> {
                        if (hasProse(node)) node.childNodes().forEach { read(it, prose) } else prose.marks.add(node)
                    }
                }
            }
        }

        private fun hasProse(node: Node): Boolean = when (node) {
            is TextNode -> node.wholeText.any { Character.isLetter(it.code) }
            is Element -> when (node.tagName()) {
                "ruby" -> rubyBase(node).any(::hasProse)
                else -> node.childNodes().any(::hasProse)
            }
            else -> false
        }

        /** A ruby's base text: its children other than the reading, which is not sent. */
        private fun rubyBase(ruby: Element): List<Node> =
            ruby.childNodes().filterNot { it is Element && it.tagName() in READINGS }
    }
}
