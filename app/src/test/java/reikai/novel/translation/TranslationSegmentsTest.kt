package reikai.novel.translation

import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.Test
import java.util.Locale

/**
 * The kernel's guarantees, as [docs/dev/plans/novel-translation.md] states them: one unit per stretch
 * of prose, nothing but prose sent, a stretch answered in part kept whole, and every rebuild traceable
 * to its original.
 */
class TranslationSegmentsTest {

    private val english = Locale.ENGLISH

    private fun prepare(html: String, target: Locale = english) = TranslationSegments.prepare(html, english, target)

    /** Rebuilds with [answers] keyed by source text; a source missing from it goes unanswered. */
    private fun TranslationSegments.rebuildWith(answers: Map<String, String>): String =
        rebuild(units.map { answers[it] })

    @Test
    fun `a paragraph is one unit, rebuilt inside a span that names its original`() {
        val segments = prepare("<p>Good morning.</p>")

        segments.units shouldBe listOf("Good morning.")
        segments.originals shouldBe listOf("Good morning.")
        segments.rebuildWith(mapOf("Good morning." to "Bonjour.")) shouldBe
            "<p><span data-rk-src=\"0\">Bonjour.</span></p>"
    }

    @Test
    fun `two paragraphs are two units and keep their block tags`() {
        val segments = prepare("<p>One.</p><p>Two.</p>")

        segments.units shouldBe listOf("One.", "Two.")
        segments.rebuildWith(mapOf("One." to "Eins.", "Two." to "Zwei.")) shouldBe
            "<p><span data-rk-src=\"0\">Eins.</span></p><p><span data-rk-src=\"1\">Zwei.</span></p>"
    }

    @Test
    fun `a break splits a paragraph into two stretches`() {
        val segments = prepare("<p>Line one.<br>Line two.</p>")

        segments.units shouldBe listOf("Line one.", "Line two.")
        segments.rebuildWith(mapOf("Line one." to "Rad eins.", "Line two." to "Rad zwei.")) shouldBe
            "<p><span data-rk-src=\"0\">Rad eins.</span><br><span data-rk-src=\"1\">Rad zwei.</span></p>"
    }

    @Test
    fun `an inline image splits a stretch and stays where it was`() {
        val segments = prepare("<p>Before <img src=\"a.png\"> after.</p>")

        segments.units shouldBe listOf("Before", "after.")
        segments.rebuildWith(mapOf("Before" to "Vor", "after." to "danach.")) shouldBe
            "<p><span data-rk-src=\"0\">Vor</span> <img src=\"a.png\"> <span data-rk-src=\"1\">danach.</span></p>"
    }

    @Test
    fun `a letterless paragraph is neither sent nor wrapped`() {
        val html = "<p>* * *</p><p>Text.</p><p>123</p>"

        val segments = prepare(html)

        segments.units shouldBe listOf("Text.")
        segments.rebuildWith(mapOf("Text." to "Texte.")) shouldBe
            "<p>* * *</p><p><span data-rk-src=\"0\">Texte.</span></p><p>123</p>"
    }

    @Test
    fun `formatting inside a stretch is flattened`() {
        val segments = prepare("<p><em>Good</em> morning, <a href=\"x\">friend</a>.</p>")

        segments.units shouldBe listOf("Good morning, friend.")
        segments.rebuildWith(mapOf("Good morning, friend." to "Bonjour l'ami.")) shouldBe
            "<p><span data-rk-src=\"0\">Bonjour l'ami.</span></p>"
    }

    @Test
    fun `the wrappers around a whole stretch are kept`() {
        val segments = prepare("<p><a href=\"x\"><em>Good morning.</em></a></p>")

        segments.units shouldBe listOf("Good morning.")
        segments.rebuildWith(mapOf("Good morning." to "Bonjour.")) shouldBe
            "<p><a href=\"x\"><em><span data-rk-src=\"0\">Bonjour.</span></em></a></p>"
    }

    @Test
    fun `a letterless mark is not sent and comes back after the translation`() {
        val segments = prepare("<p>Hello<sup>1</sup> world.</p>")

        segments.units shouldBe listOf("Hello world.")
        segments.rebuildWith(mapOf("Hello world." to "Hallo Welt.")) shouldBe
            "<p><span data-rk-src=\"0\">Hallo Welt.</span><sup>1</sup></p>"
    }

    @Test
    fun `an empty anchor comes back after the translation`() {
        val segments = prepare("<p><a id=\"top\"></a>Text.</p>")

        segments.units shouldBe listOf("Text.")
        segments.rebuildWith(mapOf("Text." to "Texte.")) shouldBe
            "<p><span data-rk-src=\"0\">Texte.</span><a id=\"top\"></a></p>"
    }

    @Test
    fun `ruby sends its base text and comes back with its reading`() {
        val segments = prepare("<p><ruby>漢字<rt>かんじ</rt></ruby>を読む。</p>")

        segments.units shouldBe listOf("漢字を読む。")
        segments.rebuildWith(mapOf("漢字を読む。" to "汉字を読む。")) shouldBe
            "<p><span data-rk-src=\"0\">汉字を読む。</span><ruby>漢字<rt>かんじ</rt></ruby></p>"
    }

    @Test
    fun `code, pre, script and style text is never sent`() {
        val html = "<p>Run <code>ls -la</code> now.</p><pre>literal text</pre>" +
            "<script>var name = \"x\";</script><style>.a { color: red }</style><p>End.</p>"

        val segments = prepare(html)

        segments.units shouldBe listOf("Run now.", "End.")
        segments.rebuildWith(mapOf("Run now." to "Jetzt ausführen.", "End." to "Ende.")).let { rebuilt ->
            rebuilt shouldContain "<span data-rk-src=\"0\">Jetzt ausführen.</span><code>ls -la</code>"
            rebuilt shouldContain "<pre>literal text</pre>"
            rebuilt shouldContain "<script>var name = \"x\";</script>"
            rebuilt shouldContain "<style>.a { color: red }</style>"
            rebuilt shouldContain "<span data-rk-src=\"1\">Ende.</span>"
        }
    }

    @Test
    fun `the same text is asked for once and rebuilds every stretch`() {
        val segments = prepare("<p>Same.</p><p>Different.</p><p>Same.</p>")

        segments.units shouldBe listOf("Same.", "Different.")
        segments.rebuildWith(mapOf("Same." to "Gleich.", "Different." to "Anders.")) shouldBe
            "<p><span data-rk-src=\"0\">Gleich.</span></p><p><span data-rk-src=\"1\">Anders.</span></p>" +
            "<p><span data-rk-src=\"2\">Gleich.</span></p>"
    }

    @Test
    fun `a stretch with an unanswered piece keeps its original whole`() {
        val first = "Sentence number one. ".repeat(50).trim()
        val second = "The last sentence stands on its own."
        val segments = prepare("<p>$first $second</p>")
        segments.units.size shouldBe 2

        val rebuilt = segments.rebuild(listOf(null, "Die letzte steht allein."))

        rebuilt shouldBe "<p>$first $second</p>"
    }

    @Test
    fun `a blank answer counts as unanswered`() {
        val segments = prepare("<p>Text.</p>")

        segments.rebuild(listOf("   ")) shouldBe "<p>Text.</p>"
    }

    @Test
    fun `a long stretch is cut at sentence ends and the pieces are joined with a space`() {
        val sentences = (1..40).joinToString(" ") { "Sentence number $it follows." }
        val segments = prepare("<p>$sentences</p>")

        val pieces = segments.units
        pieces.size shouldBe 2
        pieces.all { it.length <= TranslationSegments.MAX_UNIT_LENGTH } shouldBe true
        pieces.joinToString(" ") shouldBe sentences

        segments.rebuildWith(pieces.withIndex().associate { it.value to "T${it.index}." }) shouldBe
            "<p><span data-rk-src=\"0\">T0. T1.</span></p>"
    }

    @Test
    fun `pieces of a translation into an unspaced language are joined with nothing`() {
        val sentences = (1..40).joinToString(" ") { "Sentence number $it follows." }
        val segments = prepare("<p>$sentences</p>", target = Locale.JAPANESE)

        val rebuilt = segments.rebuild(segments.units.mapIndexed { index, _ -> "文$index。" })

        rebuilt shouldBe "<p><span data-rk-src=\"0\">文0。文1。</span></p>"
    }

    @Test
    fun `a sentence longer than the limit stays one piece`() {
        val long = "a".repeat(1500) + ". Short one."

        val segments = prepare("<p>$long</p>")

        segments.units shouldBe listOf("a".repeat(1500) + ".", "Short one.")
    }

    @Test
    fun `originals carry each stretch's source text whatever the answers`() {
        val segments = prepare("<p>One <b>two</b>.</p><p>Three.</p>")

        segments.rebuildWith(mapOf("One two." to "Uno dos.", "Three." to "Tres."))

        segments.originals shouldBe listOf("One two.", "Three.")
    }

    @Test
    fun `a blank line between two texts splits them`() {
        val segments = prepare("First paragraph.\n\nSecond paragraph.")

        segments.units shouldBe listOf("First paragraph.", "Second paragraph.")
        segments.rebuildWith(mapOf("First paragraph." to "Premier.", "Second paragraph." to "Second.")) shouldBe
            "<span data-rk-src=\"0\">Premier.</span>\n\n<span data-rk-src=\"1\">Second.</span>"
    }

    @Test
    fun `text nested in blocks and table cells is found`() {
        val segments = prepare("<div><section><p>Deep.</p></section><table><tr><td>Cell.</td></tr></table></div>")

        segments.units shouldBe listOf("Deep.", "Cell.")
    }

    @Test
    fun `whitespace inside a stretch is collapsed`() {
        val segments = prepare("<p>  Hello\n\t there,  <i>you</i>  </p>")

        segments.units shouldBe listOf("Hello there, you")
    }

    @Test
    fun `a paragraph with only an image or whitespace is left untouched`() {
        val html = "<p> <img src=\"a.png\"> </p><p>   </p>"

        val segments = prepare(html)

        segments.units shouldBe emptyList()
        segments.rebuild(emptyList()) shouldBe html
    }

    @Test
    fun `a break inside formatting contributes a space`() {
        val segments = prepare("<p><em>a<br>b</em></p>")

        segments.units shouldBe listOf("a b")
        segments.rebuildWith(mapOf("a b" to "x y")) shouldBe
            "<p><em><span data-rk-src=\"0\">x y</span></em></p>"
    }

    @Test
    fun `a plain-text chapter's paragraphs are translated like any other`() {
        val html = "<div data-reikai-plain-text=\"1\"><p>Line one.<br>Line two.</p><p>Next.</p></div>"
        val segments = prepare(html)

        segments.units shouldBe listOf("Line one.", "Line two.", "Next.")
        val rebuilt = segments.rebuildWith(
            mapOf("Line one." to "Zeile eins.", "Line two." to "Zeile zwei.", "Next." to "Weiter."),
        )
        rebuilt shouldContain "<div data-reikai-plain-text=\"1\"><p><span data-rk-src=\"0\">Zeile eins.</span><br>" +
            "<span data-rk-src=\"1\">Zeile zwei.</span></p><p><span data-rk-src=\"2\">Weiter.</span></p></div>"
    }

    @Test
    fun `a translation's markup is escaped`() {
        val segments = prepare("<p>Text.</p>")

        val rebuilt = segments.rebuild(listOf("<b>Bold</b> & co"))

        rebuilt shouldBe "<p><span data-rk-src=\"0\">&lt;b&gt;Bold&lt;/b&gt; &amp; co</span></p>"
        rebuilt shouldNotContain "<b>"
    }
}
