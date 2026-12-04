package reikai.novel.translation

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class TranslationGlossaryTest {

    @Test
    fun `a term is swapped at word boundaries in a spaced script`() {
        val glossary = TranslationGlossary(listOf("Will" to "Wil"))

        val swapped = glossary.apply("Willow met Will and Willa.", spaced = true)

        swapped.text shouldBe "Willow met Wil and Willa."
    }

    @Test
    fun `the longest term is swapped first`() {
        val glossary = TranslationGlossary(listOf("Will" to "Wil", "Will Smith" to "W. Smith"))

        glossary.apply("Will Smith came. Will left.", spaced = true).text shouldBe "W. Smith came. Wil left."
    }

    @Test
    fun `a one-character term is ignored`() {
        TranslationGlossary(listOf("I" to "Yo", "a" to "un")).apply("I am a reader.", spaced = true).text shouldBe
            "I am a reader."
    }

    @Test
    fun `an unspaced script swaps without word boundaries`() {
        val glossary = TranslationGlossary(listOf("東京" to "东京"))

        glossary.apply("東京都へ行く。", spaced = false).text shouldBe "东京都へ行く。"
    }

    @Test
    fun `a case variant of a spelling is restored, no more times than it swapped`() {
        val glossary = TranslationGlossary(listOf("Will" to "Wil"))
        val swapped = glossary.apply("Will is here. Willa too.", spaced = true)

        swapped.restore("wil is here. WIL too.") shouldBe "Wil is here. WIL too."
    }

    @Test
    fun `an exact spelling in the answer does not spend the budget`() {
        val glossary = TranslationGlossary(listOf("Will" to "Wil"))
        val swapped = glossary.apply("Will is here. Will too.", spaced = true)

        swapped.restore("Wil is here. wil too.") shouldBe "Wil is here. Wil too."
    }

    @Test
    fun `a unit where nothing was swapped is left as the engine answered`() {
        val glossary = TranslationGlossary(listOf("Will" to "Wil"))
        val swapped = glossary.apply("the will to live", spaced = true)

        swapped.restore("the WIL to live") shouldBe "the WIL to live"
    }

    @Test
    fun `a term that is its own spelling is not a swap`() {
        val swapped = TranslationGlossary(listOf("Rose" to "Rose")).apply("A rose by any name.", spaced = true)

        swapped.restore("A ROSE by any name.") shouldBe "A ROSE by any name."
    }

    @Test
    fun `an unspaced script restores case variants without boundaries`() {
        val glossary = TranslationGlossary(listOf("キム" to "Kim"))
        val swapped = glossary.apply("キムは行った。", spaced = false)

        swapped.restore("kimは行った。") shouldBe "Kimは行った。"
    }
}
