package app.samlist.data.remote

import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DriveRestClientTest {
    private val requests = mutableListOf<String>()
    private val answers = ArrayDeque<Pair<Int, String>>()
    private val client = DriveRestClient(
        OkHttpClient.Builder().addInterceptor { chain ->
            requests += "${chain.request().method} ${chain.request().url}"
            val (code, body) = answers.removeFirst()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("x")
                .body(body.toResponseBody("application/json".toMediaType())).build()
        }.build()
    )
    private val rateLimited = 403 to """{"error":{"errors":[{"domain":"usageLimits","reason":"userRateLimitExceeded"}]}}"""
    private val forbidden = 403 to """{"error":{"errors":[{"reason":"insufficientFilePermissions"}]}}"""

    @Test
    fun `too many requests is retried, and never taken for a finished delete`() = runTest {
        answers += listOf(rateLimited, 200 to "{}")
        client.trashFile("t", "f1")
        assertEquals(2, requests.size)

        answers += listOf(rateLimited, rateLimited, rateLimited)
        assertTrue(runCatching { client.trashFile("t", "f1") }.isFailure)
    }

    @Test
    fun `a file that is not ours to delete counts as deleted`() = runTest {
        answers += forbidden
        client.trashFile("t", "f1")
    }

    @Test
    fun `a move is not attempted without knowing where the file is`() = runTest {
        answers += forbidden
        assertTrue(runCatching { client.moveFileParents("t", "f1", "new", null, null) }.isFailure)
        assertEquals(1, requests.size)
    }

    @Test
    fun `titles keep their characters in Drive`() {
        for (title in listOf("Mat/dryck: v. 51?", "notes.md", "Inköp 🛒")) {
            assertEquals(title, DriveRestClient.stripMarkdownExtension(DriveRestClient.toMarkdownFilename(title)))
        }
    }

    @Test
    fun `deleting a list takes along the second file an older version made of it, but not a copy made in Drive`() = runTest {
        fun file(id: String, created: String) = """{"id":"$id","createdTime":"$created","properties":{"samlist_note_id":"n1"}}"""
        answers += 200 to file("f1", "2026-12-27T22:20:26.962Z")
        answers += 200 to """{"files":[${file("f0", "2026-12-27T22:20:25.666Z")},${file("copy", "2026-12-29T10:00:00.000Z")}]}"""
        answers += 200 to file("f0", "2026-12-27T22:20:25.666Z")
        client.trashFile("t", "f1")
        assertEquals(listOf("f1", "f0"), requests.filter { it.startsWith("PATCH") }.map { it.substringAfter("/files/").substringBefore("?") })
    }
}
