package reikai.novel.translation

import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test

/** The engines' request and response shapes, pinned against their documented forms. */
class NetworkEngineTest {

    private val server = FakeHttpServer()
    private val http = TranslationHttp(server.client) { }
    private val json = Json { ignoreUnknownKeys = true }

    @AfterEach
    fun stop() = server.close()

    private fun enqueue(body: String, code: Int = 200) = server.enqueue(code, body)

    private fun sent() = server.takeRequest()

    private fun sentUserContent() = Json.parseToJsonElement(sent().body).jsonObject["messages"]!!.jsonArray[1]
        .jsonObject["content"]!!.jsonPrimitive.content

    @Test
    fun `the OpenAI-compatible engine sends a JSON array and reads one back`() = runTest {
        enqueue("""{"choices":[{"message":{"content":"[\"Hallo.\",\"Welt.\"]"}}]}""")
        val engine = OpenAiTranslateEngine(http, json, server.url("/v1"), "k", "gpt-x")

        engine.translate(listOf("Hello.", "World."), "en", "de") shouldBe listOf("Hallo.", "Welt.")

        val (method, path, headers, body) = sent()
        method shouldBe "POST"
        path shouldBe "/v1/chat/completions"
        headers["Authorization"] shouldBe "Bearer k"
        val prompt = "You translate fiction from en into de. The user message is a JSON array\\nof text units. " +
            "Answer with a JSON array of strings of exactly the same length and order, each\\n" +
            "the translation of its unit and nothing else: no numbering, notes, code fences or merged units.\\n" +
            "Keep names consistent and keep the tone of the original."
        body shouldBe """{"model":"gpt-x","messages":[{"role":"system","content":"$prompt"},""" +
            """{"role":"user","content":"[\"Hello.\",\"World.\"]"}]}"""
    }

    @Test
    fun `Gemini's text parts are read as the content`() = runTest {
        enqueue("""{"choices":[{"message":{"content":[{"type":"text","text":"[\"Hallo.\"]"}]}}]}""")

        OpenAiTranslateEngine(http, json, server.url("/v1beta/openai"), "k", "gemini")
            .translate(listOf("Hello."), "en", "de") shouldBe listOf("Hallo.")
    }

    @Test
    fun `a fenced answer is read`() = runTest {
        enqueue("""{"choices":[{"message":{"content":"```json\n[\"Hallo.\"]\n```"}}]}""")

        OpenAiTranslateEngine(http, json, server.url("/v1"), "k", "m")
            .translate(listOf("Hello."), "en", "de") shouldBe listOf("Hallo.")
    }

    @Test
    fun `a batch answered with the wrong count is asked again one unit at a time`() = runTest {
        enqueue("""{"choices":[{"message":{"content":"[\"Eins.\",\"Zwei.\",\"Drei.\"]"}}]}""")
        enqueue("""{"choices":[{"message":{"content":"[\"Uno.\"]"}}]}""")
        enqueue("""{"choices":[{"message":{"content":"[\"Dos.\"]"}}]}""")
        val engine = OpenAiTranslateEngine(http, json, server.url("/v1"), "k", "m")

        engine.translate(listOf("One.", "Two."), "en", "es") shouldBe listOf("Uno.", "Dos.")

        sentUserContent() shouldBe """["One.","Two."]"""
        sentUserContent() shouldBe """["One."]"""
        sentUserContent() shouldBe """["Two."]"""
    }

    @Test
    fun `a unit the engine still answers wrongly is a bad answer`() = runTest {
        enqueue("""{"choices":[{"message":{"content":"not json"}}]}""")
        enqueue("""{"choices":[{"message":{"content":"still not json"}}]}""")

        val error = runCatching {
            OpenAiTranslateEngine(http, json, server.url("/v1"), "k", "m")
                .translate(listOf("One."), "en", "es")
        }.exceptionOrNull()

        error.shouldBeInstanceOf<TranslationError.BadAnswer>()
    }

    @Test
    fun `the engine key names the model and the prompt version`() {
        OpenAiTranslateEngine(http, json, "https://x", "k", "gpt-4o").key shouldBe "openai:gpt-4o:v1"
    }

    @Test
    fun `DeepL receives a form with uppercase codes and reads the translations`() = runTest {
        enqueue(
            """{"translations":[{"detected_source_language":"EN","text":"Hallo."},""" +
                """{"detected_source_language":"EN","text":"Welt."}]}""",
        )
        val engine = DeepLTranslateEngine(http, json, "key", free = true, endpoint = server.url("/v2/translate"))

        engine.translate(listOf("Hello.", "World."), "en", "de") shouldBe listOf("Hallo.", "Welt.")

        val (method, path, headers, body) = sent()
        method shouldBe "POST"
        path shouldBe "/v2/translate"
        headers["Authorization"] shouldBe "DeepL-Auth-Key key"
        body shouldBe "target_lang=DE&source_lang=EN&text=Hello.&text=World."
    }

    @Test
    fun `DeepL is left to detect the source when it is unknown`() = runTest {
        enqueue("""{"translations":[{"detected_source_language":"EN","text":"Hallo."}]}""")

        DeepLTranslateEngine(http, json, "key", free = false, endpoint = server.url("/v2/translate"))
            .translate(listOf("Hello."), "all", "de") shouldBe listOf("Hallo.")

        sent().let {
            it.method shouldBe "POST"
            it.body shouldBe "target_lang=DE&text=Hello."
        }
    }

    @Test
    fun `Google Cloud is asked for plain text and reads the nested translations`() = runTest {
        enqueue(
            """{"data":{"translations":[{"translatedText":"Hallo.","detectedSourceLanguage":"en"},""" +
                """{"translatedText":"Welt."}]}}""",
        )
        val engine = GoogleCloudTranslateEngine(
            http,
            json,
            "gkey",
            endpoint = server.url("/language/translate/v2"),
        )

        engine.translate(listOf("Hello.", "World."), "en", "de") shouldBe listOf("Hallo.", "Welt.")

        val (method, path, headers, body) = sent()
        method shouldBe "POST"
        path shouldBe "/language/translate/v2?key=gkey"
        headers["Content-Type"] shouldBe "application/json; charset=utf-8"
        body shouldBe """{"q":["Hello.","World."],"target":"de","format":"text","source":"en"}"""
    }

    @Test
    fun `LibreTranslate sends a list and reads the list back, with the instance's key`() = runTest {
        enqueue("""{"translatedText":["Hallo.","Welt."]}""")
        val engine = LibreTranslateEngine(http, json, server.url("/"), "lkey")

        engine.translate(listOf("Hello.", "World."), "en", "de") shouldBe listOf("Hallo.", "Welt.")

        val (method, path, _, body) = sent()
        method shouldBe "POST"
        path shouldBe "/translate"
        body shouldBe """{"q":["Hello.","World."],"target":"de","format":"text","source":"en","api_key":"lkey"}"""
    }

    @Test
    fun `a LibreTranslate instance without a key is sent none and a plain string answer is read`() = runTest {
        enqueue("""{"translatedText":"Hallo."}""")

        LibreTranslateEngine(http, json, server.url("/libre"))
            .translate(listOf("Hello."), "", "de") shouldBe listOf("Hallo.")

        sent().let {
            it.method shouldBe "POST"
            it.body shouldBe """{"q":["Hello."],"target":"de","format":"text"}"""
        }
    }

    @Test
    fun `an engine answering fewer units than sent is a bad answer`() = runTest {
        enqueue("""{"translations":[{"text":"Hallo."}]}""")

        val error = runCatching {
            DeepLTranslateEngine(http, json, "key", free = true, endpoint = server.url("/v2/translate"))
                .translate(listOf("A.", "B."), "en", "de")
        }.exceptionOrNull()

        error.shouldBeInstanceOf<TranslationError.BadAnswer>()
    }

    @Test
    fun `an engine's rejected key surfaces as KeyRejected through the shared rule`() = runTest {
        enqueue("""{"message":"Invalid API key"}""", code = 403)

        val error = runCatching {
            DeepLTranslateEngine(http, json, "bad", free = true, endpoint = server.url("/v2/translate"))
                .translate(listOf("A."), "en", "de")
        }.exceptionOrNull()

        error.shouldBeInstanceOf<TranslationError.KeyRejected>()
    }
}
