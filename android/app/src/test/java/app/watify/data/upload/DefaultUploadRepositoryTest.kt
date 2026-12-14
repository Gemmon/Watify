package app.watify.data.upload

import app.watify.core.ApiFailure
import app.watify.core.ApiResult
import app.watify.core.network.createApi
import app.watify.data.recordings.Recording
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartReader
import okhttp3.OkHttpClient
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.time.Instant
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** RP5–RP9 w docs/mobile-spec.md (createApi bez tokenu). */
class DefaultUploadRepositoryTest {
    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.close()
    }

    private fun repo(client: OkHttpClient = OkHttpClient()): DefaultUploadRepository =
        DefaultUploadRepository(createApi(server.url("/").toString(), client).recordings)

    private fun take(): RecordedRequest = requireNotNull(server.takeRequest(5, TimeUnit.SECONDS)) { "brak żądania" }

    private data class Part(val headers: Map<String, String>, val bytes: ByteArray) {
        fun header(name: String): String? = headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value
    }

    /** Rozbiera treść multipart/form-data na części; klucz = nazwa z Content-Disposition. */
    private fun parseMultipart(req: RecordedRequest): Map<String, Part> {
        val contentType = requireNotNull(req.headers["Content-Type"]) { "brak Content-Type" }
        val mediaType = contentType.toMediaType()
        assertEquals("multipart", mediaType.type)
        assertEquals("form-data", mediaType.subtype)
        val boundary = requireNotNull(mediaType.parameter("boundary")) { "brak boundary" }
        val body = requireNotNull(req.body) { "brak treści" }
        val parts = mutableMapOf<String, Part>()
        MultipartReader(Buffer().write(body), boundary).use { reader ->
            while (true) {
                val part = reader.nextPart() ?: break
                val headers = part.headers.names().associateWith { part.headers[it]!! }
                val bytes = part.body.readByteArray()
                val disposition = requireNotNull(part.headers["Content-Disposition"]) { "brak Content-Disposition" }
                val name = Regex("""name="([^"]*)"""").find(disposition.replace("filename=", "filename_="))!!.groupValues[1]
                parts[name] = Part(headers, bytes)
            }
        }
        return parts
    }

    private fun filenameOf(part: Part): String? =
        part.header("Content-Disposition")?.let { Regex("""filename="([^"]*)"""").find(it)?.groupValues?.get(1) }

    private fun recordingJson(title: String = "Demo") =
        """{"id":"$REC_ID","title":"$title","content_type":"audio/mpeg","size_bytes":3,""" +
            """"duration_seconds":1.5,"owner":{"id":"$OWNER_ID","display_name":"Ala"},""" +
            """"rating_average":null,"rating_count":0,"like_count":0,"comment_count":0,"my_rating":null,"liked_by_me":null,"visibility":"public","created_at":"2026-11-20T10:15:30Z"}"""

    private fun json(code: Int, body: String): MockResponse =
        MockResponse.Builder().code(code).addHeader("Content-Type", "application/json").body(body).build()

    /** Źródło rejestrujące wywołania open() i zamknięcie strumienia. */
    private class RecordingSource(private val bytes: ByteArray) : UploadSource {
        val openCount = AtomicInteger(0)
        val closed = AtomicBoolean(false)
        override fun open(): InputStream {
            openCount.incrementAndGet()
            return object : ByteArrayInputStream(bytes) {
                override fun close() {
                    closed.set(true)
                    super.close()
                }
            }
        }
    }

    @Test
    fun `RP5 upload wysyła multipart z tytułem i plikiem i mapuje wynik`() = runTest {
        server.enqueue(json(201, recordingJson()))
        val bytes = byteArrayOf(0x49, 0x44, 0x33)
        val source = RecordingSource(bytes)

        val result = repo().upload("Demo", PickedFile("a.mp3", 3, "audio/mpeg", source))

        val req = take()
        assertEquals("POST", req.method)
        assertEquals("/recordings", req.url.encodedPath)
        assertNotNull("brak nagłówka Content-Length", req.headers["Content-Length"])
        val parts = parseMultipart(req)

        val title = requireNotNull(parts["title"]) { "brak części title" }
        assertEquals("Demo", String(title.bytes, Charsets.UTF_8))

        val file = requireNotNull(parts["file"]) { "brak części file" }
        assertEquals("a.mp3", filenameOf(file))
        assertEquals("audio/mpeg", file.header("Content-Type")?.toMediaType()?.let { "${it.type}/${it.subtype}" })
        assertArrayEquals(bytes, file.bytes)

        assertEquals(
            ApiResult.Success(
                Recording(
                    id = REC_ID, title = "Demo", authorName = "Ala", durationSeconds = 1.5, sizeBytes = 3,
                    createdAtMillis = Instant.parse("2026-11-20T10:15:30Z").toEpochMilli(), ownerId = OWNER_ID,
                ),
            ),
            result,
        )
    }

    @Test
    fun `RP6 brak mimeType daje application octet-stream`() = runTest {
        server.enqueue(json(201, recordingJson()))
        val bytes = byteArrayOf(1, 2, 3)

        repo().upload("Demo", PickedFile("a.bin", 3, null, RecordingSource(bytes)))

        val file = requireNotNull(parseMultipart(take())["file"]) { "brak części file" }
        assertEquals(
            "application/octet-stream",
            file.header("Content-Type")?.toMediaType()?.let { "${it.type}/${it.subtype}" },
        )
        assertArrayEquals(bytes, file.bytes)
    }

    @Test
    fun `RP7 source open wołane dopiero przy wysyłaniu treści i strumień zamknięty`() = runTest {
        server.enqueue(json(201, recordingJson()))
        val bytes = byteArrayOf(7, 8, 9)
        val source = RecordingSource(bytes)
        val openCountBeforeBodyWrite = AtomicInteger(-1)
        // Interceptor sieciowy działa tuż przed zapisaniem treści żądania na połączenie.
        val client = OkHttpClient.Builder()
            .addNetworkInterceptor(
                Interceptor { chain ->
                    openCountBeforeBodyWrite.set(source.openCount.get())
                    chain.proceed(chain.request())
                },
            )
            .build()

        val result = repo(client).upload("Demo", PickedFile("a.mp3", 3, "audio/mpeg", source))

        assertEquals("open() wywołane przed wysyłaniem treści", 0, openCountBeforeBodyWrite.get())
        assertTrue("open() nie zostało wywołane", source.openCount.get() >= 1)
        assertTrue("strumień nie został zamknięty", source.closed.get())
        assertArrayEquals(bytes, requireNotNull(parseMultipart(take())["file"]).bytes)
        assertTrue(result is ApiResult.Success)
    }

    @Test
    fun `RP8 upload 413 zwraca Failure z treścią`() = runTest {
        val body = """{"detail":"File too large"}"""
        server.enqueue(json(413, body))

        val result = repo().upload("Demo", PickedFile("a.mp3", 3, "audio/mpeg", RecordingSource(byteArrayOf(1, 2, 3))))

        assertEquals(ApiResult.Failure(ApiFailure.Http(413, body)), result)
    }

    @Test
    fun `RP8 upload 415 zwraca Failure z treścią`() = runTest {
        val body = """{"detail":"Unsupported media type"}"""
        server.enqueue(json(415, body))

        val result = repo().upload("Demo", PickedFile("a.txt", 3, "text/plain", RecordingSource(byteArrayOf(1, 2, 3))))

        assertEquals(ApiResult.Failure(ApiFailure.Http(415, body)), result)
    }

    @Test
    fun `RP9 nieznany rozmiar wysyła bez Content-Length chunked i mapuje wynik`() = runTest {
        server.enqueue(json(201, recordingJson()))
        val bytes = ByteArray(10_000) { (it % 251).toByte() }

        val result = repo().upload("Demo", PickedFile("a.mp3", null, "audio/mpeg", RecordingSource(bytes)))

        val req = take()
        assertEquals("POST", req.method)
        assertEquals("/recordings", req.url.encodedPath)
        assertNull("nagłówek Content-Length obecny mimo nieznanego rozmiaru", req.headers["Content-Length"])
        assertEquals("chunked", req.headers["Transfer-Encoding"]?.lowercase())

        val file = requireNotNull(parseMultipart(req)["file"]) { "brak części file" }
        assertArrayEquals(bytes, file.bytes)

        assertEquals(
            ApiResult.Success(
                Recording(
                    id = REC_ID, title = "Demo", authorName = "Ala", durationSeconds = 1.5, sizeBytes = 3,
                    createdAtMillis = Instant.parse("2026-11-20T10:15:30Z").toEpochMilli(), ownerId = OWNER_ID,
                ),
            ),
            result,
        )
    }

    private companion object {
        const val REC_ID = "33333333-3333-3333-3333-333333333333"
        const val OWNER_ID = "22222222-2222-2222-2222-222222222222"
    }
}
