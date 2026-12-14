package app.watify.ui.upload

import app.watify.data.upload.PickedFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** Rules U1 and U2. */
class UploadValidationTest {
    private fun file(type: String?, size: Long? = 1000) = PickedFile("content://x", "x", size, type)

    @Test
    fun `accepted types of audio`() {
        for (type in listOf("audio/mpeg", "audio/flac", "audio/x-wav", "application/ogg", "video/mp4", "video/webm")) {
            assertNull(type, UploadValidation.validateAudio(file(type)))
        }
        for (type in listOf("image/png", "application/pdf", "video/x-matroska")) {
            assertNotNull(type, UploadValidation.validateAudio(file(type)))
        }
    }

    @Test
    fun `audio is needed and has 1 byte to 200 MiB`() {
        val max = 200L * 1024 * 1024
        assertNotNull(UploadValidation.validateAudio(null))
        assertNotNull(UploadValidation.validateAudio(file("audio/mpeg", 0)))
        assertNull(UploadValidation.validateAudio(file("audio/mpeg", 1)))
        assertNull(UploadValidation.validateAudio(file("audio/mpeg", max)))
        assertNotNull(UploadValidation.validateAudio(file("audio/mpeg", max + 1)))
    }

    @Test
    fun `a cover is optional, of three types and at most 10 MiB`() {
        val max = 10L * 1024 * 1024
        assertNull(UploadValidation.validateCover(null))
        for (type in listOf("image/jpeg", "image/png", "image/webp")) {
            assertNull(type, UploadValidation.validateCover(file(type, max)))
        }
        assertNotNull(UploadValidation.validateCover(file("image/gif")))
        assertNotNull(UploadValidation.validateCover(file("image/png", max + 1)))
    }

    @Test
    fun `a title has 1 to 200 characters and a description up to 5000`() {
        assertNotNull(UploadValidation.validateTitle(""))
        assertNotNull(UploadValidation.validateTitle("  "))
        assertNull(UploadValidation.validateTitle("x".repeat(200)))
        assertNotNull(UploadValidation.validateTitle("x".repeat(201)))
        assertNull(UploadValidation.validateDescription(""))
        assertNull(UploadValidation.validateDescription("x".repeat(5000)))
        assertNotNull(UploadValidation.validateDescription("x".repeat(5001)))
    }

    @Test
    fun `tags are split by commas and a repeated one counts once`() {
        assertEquals(listOf("lo-fi", "night drive"), UploadValidation.parseTags(" lo-fi, night drive ,, lo-fi"))
        assertEquals(emptyList<String>(), UploadValidation.parseTags(" , "))
    }

    @Test
    fun `at most 10 tags of 40 characters`() {
        fun tags(count: Int) = (1..count).joinToString(",") { "tag$it" }
        assertNull(UploadValidation.validateTags(""))
        assertNull(UploadValidation.validateTags(tags(10)))
        assertNotNull(UploadValidation.validateTags(tags(11)))
        assertNull("the same tag counts once", UploadValidation.validateTags(tags(10) + ",tag1"))
        assertNull(UploadValidation.validateTags("x".repeat(40)))
        assertNotNull(UploadValidation.validateTags("x".repeat(41)))
    }

    @Test
    fun `a file name without its extension is a title`() {
        assertEquals("My song", UploadValidation.titleFromFileName("My song.mp3"))
        assertEquals("v1.2 final", UploadValidation.titleFromFileName("v1.2 final.flac"))
        assertEquals("demo", UploadValidation.titleFromFileName("demo"))
    }
}
