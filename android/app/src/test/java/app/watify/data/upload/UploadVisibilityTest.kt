package app.watify.data.upload

import app.watify.core.ApiResult
import app.watify.core.network.createApi
import app.watify.data.recordings.Visibility
import app.watify.fakes.ContentFixtures
import app.watify.fakes.Fixtures
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartReader
import okhttp3.OkHttpClient
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.util.concurrent.TimeUnit

/** RP31 w docs/mobile-spec.md — część multipart `visibility` (createApi bez tokenu). */
class UploadVisibilityTest {
    private lateinit var server: MockWebServer
    private lateinit var repo: DefaultUploadRepository

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        repo = DefaultUploadRepository(createApi(server.url("/").toString(), OkHttpClient()).recordings)
    }

    @After
    fun tearDown() {
        server.close()
    }

    private fun take(): RecordedRequest = requireNotNull(server.takeRequest(5, TimeUnit.SECONDS)) { "brak żądania" }

    private class Part(val headers: Map<String, String>, val bytes: ByteArray) {
        fun header(name: String): String? = headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value
        val text: String get() = String(bytes, Charsets.UTF_8)
    }

    /** Części multipart/form-data; klucz = `name` z Content-Disposition. */
    private fun parseMultipart(req: RecordedRequest): Map<String, Part> {
        val mediaType = requireNotNull(req.headers["Content-Type"]) { "brak Content-Type" }.toMediaType()
        assertEquals("multipart", mediaType.type)
        assertEquals("form-data", mediaType.subtype)
        val boundary = requireNotNull(mediaType.parameter("boundary")) { "brak boundary" }
        val parts = mutableMapOf<String, Part>()
        MultipartReader(Buffer().write(requireNotNull(req.body) { "brak treści" }), boundary).use { reader ->
            while (true) {
                val part = reader.nextPart() ?: break
                val headers = part.headers.names().associateWith { part.headers[it]!! }
                val disposition = requireNotNull(part.headers["Content-Disposition"]) { "brak Content-Disposition" }
                val name = Regex("""(?:^|;)\s*name="([^"]*)"""").find(disposition)!!.groupValues[1]
                parts[name] = Part(headers, part.body.readByteArray())
            }
        }
        return parts
    }

    private fun filenameOf(part: Part): String? =
        part.header("Content-Disposition")?.let { Regex("""filename="([^"]*)"""").find(it)?.groupValues?.get(1) }

    private val bytes = byteArrayOf(0x49, 0x44, 0x33)
    private fun file() = PickedFile("a.mp3", 3, "audio/mpeg") { ByteArrayInputStream(bytes) }

    private fun assertOtherPartsLikeRp5(parts: Map<String, Part>) {
        assertEquals("Demo", requireNotNull(parts["title"]) { "brak części title" }.text)
        val file = requireNotNull(parts["file"]) { "brak części file" }
        assertEquals("a.mp3", filenameOf(file))
        assertEquals("audio/mpeg", file.header("Content-Type")?.toMediaType()?.let { "${it.type}/${it.subtype}" })
        assertArrayEquals(bytes, file.bytes)
    }

    @Test
    fun `RP31 upload bez visibility wysyła część visibility public`() = runTest {
        server.enqueue(Fixtures.json(201, ContentFixtures.recordingOut(visibility = "public")))

        val result = repo.upload("Demo", file())

        val req = take()
        assertEquals("POST", req.method)
        assertEquals("/recordings", req.url.encodedPath)
        assertNotNull("brak nagłówka Content-Length", req.headers["Content-Length"])
        val parts = parseMultipart(req)
        assertEquals("public", requireNotNull(parts["visibility"]) { "brak części visibility" }.text)
        assertOtherPartsLikeRp5(parts)
        assertEquals(Visibility.Public, (result as ApiResult.Success).value.visibility)
    }

    @Test
    fun `RP31 upload z Visibility Unlisted wysyła część visibility unlisted`() = runTest {
        server.enqueue(Fixtures.json(201, ContentFixtures.recordingOut(visibility = "unlisted")))

        val result = repo.upload("Demo", file(), Visibility.Unlisted)

        val req = take()
        assertEquals("POST", req.method)
        val parts = parseMultipart(req)
        assertEquals("unlisted", requireNotNull(parts["visibility"]) { "brak części visibility" }.text)
        assertOtherPartsLikeRp5(parts)
        assertEquals(Visibility.Unlisted, (result as ApiResult.Success).value.visibility)
    }

    @Test
    fun `RP31 upload z Visibility Public wysyła część visibility public`() = runTest {
        server.enqueue(Fixtures.json(201, ContentFixtures.recordingOut(visibility = "public")))

        repo.upload("Demo", file(), Visibility.Public)

        val parts = parseMultipart(take())
        assertEquals("public", requireNotNull(parts["visibility"]) { "brak części visibility" }.text)
    }
}
