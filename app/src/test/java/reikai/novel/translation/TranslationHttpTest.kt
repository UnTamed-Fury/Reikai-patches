package reikai.novel.translation

import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.test.runTest
import okhttp3.Headers
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.io.IOException

class TranslationHttpTest {

    private val server = FakeHttpServer()
    private val pauses = mutableListOf<Long>()

    @AfterEach
    fun stop() = server.close()

    private fun http() = TranslationHttp(server.client) { pauses += it }

    private fun request() = Request.Builder().url(server.url("/translate")).build()

    private fun enqueue(code: Int, body: String = "") = server.enqueue(code, body)

    @Test
    fun `a rejected key is reported at once, without a retry`() = runTest {
        enqueue(401)

        val error = runCatching { http().send(request()) }.exceptionOrNull()

        error.shouldBeInstanceOf<TranslationError.KeyRejected>()
        server.requestCount shouldBe 1
    }

    @ParameterizedTest
    @CsvSource("402", "456")
    fun `an exhausted quota is reported without a retry`(code: Int) = runTest {
        enqueue(code)

        val error = runCatching { http().send(request()) }.exceptionOrNull()

        error.shouldBeInstanceOf<TranslationError.Quota>()
        server.requestCount shouldBe 1
    }

    @Test
    fun `a rate limit is retried twice with backoff, then reported`() = runTest {
        repeat(3) { enqueue(429) }

        val error = runCatching { http().send(request()) }.exceptionOrNull()

        error.shouldBeInstanceOf<TranslationError.RateLimited>()
        server.requestCount shouldBe 3
        pauses shouldBe listOf(1000L, 3000L)
    }

    @Test
    fun `a server error is retried and the later success is returned`() = runTest {
        enqueue(503)
        enqueue(200, "answer")

        http().send(request()) shouldBe "answer"

        server.requestCount shouldBe 2
        pauses shouldBe listOf(1000L)
    }

    @Test
    fun `a bad request is not retried`() = runTest {
        enqueue(400)

        val error = runCatching { http().send(request()) }.exceptionOrNull()

        error.shouldBeInstanceOf<TranslationError.BadAnswer>()
        server.requestCount shouldBe 1
    }

    @Test
    fun `a server that cannot be reached is Unreachable`() = runTest {
        server.close()

        val error = runCatching { http().send(request()) }.exceptionOrNull()

        error.shouldBeInstanceOf<TranslationError.Unreachable>()
        error.cause.shouldBeInstanceOf<IOException>()
    }

    @Test
    fun `the backoff waits in virtual time`() = runTest {
        repeat(3) { enqueue(429) }
        val http = TranslationHttp(server.client)

        runCatching { http.send(request()) }

        testScheduler.currentTime shouldBe 4000
    }

    @ParameterizedTest
    @CsvSource(
        value = [
            "a,bc,def|5|a,bc;def",
            "abcdef,gh,ij|5|abcdef;gh,ij",
            "a,b|5|a,b",
            "a|5|a",
        ],
        delimiter = '|',
    )
    fun `texts are batched by length and an oversized text goes alone`(texts: String, max: Int, expected: String) {
        val batches = TranslationHttp.batches(texts.split(','), max)

        batches.map { it.joinToString(",") } shouldBe expected.split(';')
    }
}

/** In-process OkHttp interceptor stub replacing MockWebServer without an extra dependency. */
internal class FakeHttpServer {

    data class Recorded(val method: String, val target: String, val headers: Headers, val body: String)

    private val responses = ArrayDeque<Pair<Int, String>>()
    private val requests = ArrayDeque<Recorded>()
    private var closed = false

    var requestCount: Int = 0
        private set

    val client: OkHttpClient = OkHttpClient.Builder()
        .addInterceptor { chain ->
            if (closed) throw IOException("server closed")
            val req = chain.request()
            requestCount++
            val target = req.url.encodedPath + (req.url.encodedQuery?.let { "?$it" } ?: "")
            val body = req.body?.let { rb -> Buffer().also { rb.writeTo(it) }.readUtf8() } ?: ""
            val headers = req.headers.newBuilder().apply {
                if (req.header("Content-Type") == null) {
                    req.body?.contentType()?.let { set("Content-Type", it.toString()) }
                }
            }.build()
            requests.addLast(Recorded(req.method, target, headers, body))
            val (code, respBody) = responses.removeFirst()
            Response.Builder()
                .code(code)
                .protocol(Protocol.HTTP_1_1)
                .message("")
                .request(req)
                .body(respBody.toResponseBody("application/json".toMediaType()))
                .build()
        }
        .build()

    fun url(path: String): String = "http://localhost$path"

    fun enqueue(code: Int, body: String = "") {
        responses.addLast(code to body)
    }

    fun takeRequest(): Recorded = requests.removeFirst()

    fun close() {
        closed = true
    }
}
