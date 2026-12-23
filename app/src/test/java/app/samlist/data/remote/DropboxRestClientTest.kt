package app.samlist.data.remote

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Dropbox client against a small in-memory Dropbox (files only, answering inside OkHttp). */
class DropboxRestClientTest {

    private class FakeDropbox : Interceptor {
        /** Lower-cased path -> (id, display path, content) */
        val files = linkedMapOf<String, Triple<String, String, String>>()
        var failWith: Pair<String, Int>? = null
        private var nextId = 1
        /** Runs once, right before the next upload is carried out */
        var beforeUpload: (() -> Unit)? = null

        override fun intercept(chain: Interceptor.Chain): Response {
            val req = chain.request()
            val endpoint = req.url.encodedPath.removePrefix("/2/")
            val body = Buffer().also { req.body?.writeTo(it) }.readUtf8()
            val arg = (req.header("Dropbox-API-Arg") ?: body.takeIf { it.startsWith("{") })
                ?.let { Json.parseToJsonElement(it).jsonObject } ?: JsonObject(emptyMap())
            fun str(k: String) = (arg[k] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull.orEmpty()
            fun reply(code: Int, text: String) = Response.Builder()
                .request(req).protocol(Protocol.HTTP_1_1).code(code).message("x")
                .body(text.toResponseBody("application/json".toMediaType())).build()
            failWith?.let { (path, code) -> if (endpoint == path) return reply(code, "{}") }
            fun find(p: String) = if (p.startsWith("id:")) files.values.firstOrNull { it.first == p } else files[p.lowercase()]
            fun meta(f: Triple<String, String, String>) =
                """{".tag":"file","id":"${f.first}","name":"${f.second.substringAfterLast('/')}","path_lower":"${f.second.lowercase()}","path_display":"${f.second}","content_hash":"h${f.third.hashCode()}","rev":"r${(f.second + f.third).hashCode()}"}"""
            fun free(path: String): String = generateSequence(1) { it + 1 }
                .map { path.removeSuffix(".md") + " ($it).md" }.first { it.lowercase() !in files }
            return when (endpoint) {
                "files/create_folder_v2" -> reply(409, """{"error_summary":"path/conflict/folder/"}""")
                "files/get_metadata" -> find(str("path"))?.let { reply(200, meta(it)) }
                    ?: reply(409, """{"error_summary":"path/not_found/.."}""")
                "files/upload" -> {
                    beforeUpload?.also { beforeUpload = null }?.invoke()
                    var path = str("path")
                    if (path.startsWith("id:")) {
                        path = find(path)?.second ?: return reply(409, """{"error_summary":"path/not_found/"}""")
                    }
                    val replaces = (arg["mode"] as? JsonObject)?.get("update")?.jsonPrimitive?.contentOrNull
                    if (replaces != null && replaces != files[path.lowercase()]?.let { "r${(it.second + it.third).hashCode()}" }) {
                        return reply(409, """{"error_summary":"path/conflict/file/"}""")
                    }
                    if (str("mode") == "add" && path.lowercase() in files && arg["autorename"]?.jsonPrimitive?.booleanOrNull == true) {
                        path = free(path)
                    }
                    val f = Triple(files[path.lowercase()]?.first ?: "id:${nextId++}", path, body)
                    files[path.lowercase()] = f
                    reply(200, meta(f))
                }
                "files/move_v2" -> {
                    val f = find(str("from_path")) ?: return reply(409, """{"error_summary":"from_lookup/not_found/"}""")
                    var to = str("to_path")
                    // As the real API: a change of upper/lower case only is refused
                    if (to.equals(f.second, ignoreCase = true)) return reply(409, """{"error_summary":"to/conflict/"}""")
                    if (to.lowercase() in files) {
                        if (arg["autorename"]?.jsonPrimitive?.booleanOrNull != true) return reply(409, """{"error_summary":"to/conflict/"}""")
                        to = free(to)
                    }
                    files.remove(f.second.lowercase())
                    files[to.lowercase()] = f.copy(second = to)
                    reply(200, """{"metadata":${meta(f.copy(second = to))}}""")
                }
                "files/delete_v2" -> {
                    val f = find(str("path")) ?: return reply(409, """{"error_summary":"path_lookup/not_found/"}""")
                    files.remove(f.second.lowercase())
                    reply(200, """{"metadata":${meta(f)}}""")
                }
                else -> reply(200, "{}")
            }
        }
    }

    private val fake = FakeDropbox()
    private val client = DropboxRestClient(OkHttpClient.Builder().addInterceptor(fake).build())

    @Test
    fun `a list moved while it is being saved stays one file`() = runTest {
        val file = client.createMarkdownFile("T", "n1", "Milk", "one", null, null)
        fake.beforeUpload = {
            val (key, f) = fake.files.entries.first { it.value.first == file.id }
            fake.files.remove(key)
            fake.files["/samlist/trip/milk.md"] = f.copy(second = "/Samlist/Trip/Milk.md")
        }
        client.updateMarkdownFile("T", file.id, "Milk", "two", null)
        assertEquals(listOf("two"), fake.files.values.map { it.third })
        assertEquals("/Samlist/Trip/Milk.md", fake.files.values.single().second)
    }

    @Test
    fun `an edit another device saves at the same moment is not replaced`() = runTest {
        val file = client.createMarkdownFile("T", "n1", "Milk", "one", null, null)
        fake.beforeUpload = { fake.files["/samlist/milk.md"] = fake.files["/samlist/milk.md"]!!.copy(third = "theirs") }
        val refused = runCatching { client.updateMarkdownFile("T", file.id, "Milk", "mine", file.md5Checksum) }
        assertEquals(409, (refused.exceptionOrNull() as DriveApiException).statusCode)
        assertEquals("theirs", fake.files.values.single().third)
    }

    @Test
    fun `titles with non-ASCII letters and emoji can be uploaded`() = runTest {
        client.createMarkdownFile("t", "n1", "Inköpslista 🛒", "Mjölk", null, null)
        assertEquals("Mjölk", fake.files.values.single().third)
        assertEquals("/Samlist/Inköpslista 🛒.md", fake.files.values.single().second)
    }

    @Test
    fun `two lists with the same title get a file each`() = runTest {
        val a = client.createMarkdownFile("t", "n1", "Groceries", "first", null, null)
        val b = client.createMarkdownFile("t", "n2", "Groceries", "second", null, null)
        assertNotEquals(a.id, b.id)
        assertEquals(listOf("first", "second"), fake.files.values.map { it.third })
    }

    @Test
    fun `changing only upper and lower case in a title renames the file`() = runTest {
        val f = client.createMarkdownFile("t", "n1", "groceries", "x", null, null)
        val renamed = client.updateMarkdownFile("t", f.id, "Groceries", "y", null)
        assertEquals(f.id, renamed.id)
        assertEquals("Groceries.md", renamed.name)
        assertEquals(listOf("/Samlist/Groceries.md" to "y"), fake.files.values.map { it.second to it.third })
    }

    @Test
    fun `characters a file name cannot have come back in the title`() = runTest {
        val f = client.createMarkdownFile("t", "n1", "Mat/dryck: v. 51?", "x", null, null)
        assertEquals("/Samlist/Mat／dryck： v. 51？.md", fake.files.values.single().second)
        assertEquals("Mat/dryck: v. 51?.md", client.getFileMetadata("t", f.id)?.name)
    }

    @Test
    fun `a failed lookup is an error, not a missing file`() = runTest {
        val f = client.createMarkdownFile("t", "n1", "Groceries", "x", null, null)
        fake.failWith = "files/get_metadata" to 503
        val err = runCatching { client.getFileMetadata("t", f.id) }.exceptionOrNull()
        assertEquals(503, (err as? DriveApiException)?.statusCode)
        fake.failWith = null
        assertNull(client.getFileMetadata("t", "id:gone"))
    }

    @Test
    fun `a failed delete is reported, deleting something already gone is fine`() = runTest {
        val f = client.createMarkdownFile("t", "n1", "Groceries", "x", null, null)
        fake.failWith = "files/delete_v2" to 503
        assertTrue(runCatching { client.trashFile("t", f.id) }.isFailure)
        fake.failWith = null
        client.trashFile("t", f.id)
        client.trashFile("t", f.id)
        assertTrue(fake.files.isEmpty())
    }
}
