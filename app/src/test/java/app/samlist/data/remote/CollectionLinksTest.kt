package app.samlist.data.remote

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Collection links: the index and the records must be read, merged and written exactly like the Web does.
 * Cases live in `web/scripts/collection-links.parity.cases.json` and also run against the Web implementation
 * (`cd web && npm test`, `src/app/utils/parity.spec.ts`).
 */
class CollectionLinksTest {

    private val name = "collection-links.parity.cases.json"
    private val cases: JsonObject by lazy {
        val file = listOf(File("../web/scripts/$name"), File("web/scripts/$name")).first { it.exists() }
        Json.parseToJsonElement(file.readText()).jsonObject
    }

    /** A case's index, read the way the app reads one from the relay */
    private fun manifest(obj: JsonObject): CollectionLinks.Manifest =
        CollectionLinks.parseManifest(CollectionLinks.MANIFEST_MARKER + JsonObject(obj + ("v" to Json.parseToJsonElement("1"))).toString())

    @Test
    fun mergesIndexesLikeTheWeb() {
        val list = cases["manifestMerge"]!!.jsonArray.map { it.jsonObject }
        assertTrue(list.isNotEmpty())
        for (c in list) {
            val label = c["name"]!!.jsonPrimitive.content
            val baseColor = c["baseColor"]!!.let { if (it is JsonNull) null else it.jsonPrimitive.content }
            val merged = CollectionLinks.mergeManifests(
                manifest(c["local"]!!.jsonObject),
                manifest(c["remote"]!!.jsonObject),
                baseColor,
                c["now"]!!.jsonPrimitive.longOrNull!!
            )
            assertEquals(
                label,
                CollectionLinks.serializeManifest(manifest(c["expected"]!!.jsonObject)),
                CollectionLinks.serializeManifest(merged)
            )
        }
    }

    @Test
    fun waitsForALinkOnItsWayLikeTheWeb() {
        for (c in cases["linkOnItsWay"]!!.jsonArray.map { it.jsonObject }) {
            val fileId = c["fileId"]!!.let { if (it is JsonNull) null else it.jsonPrimitive.content }
            val waits = CollectionLinks.linkOnItsWay(manifest(c["manifest"]!!.jsonObject), fileId, c["now"]!!.jsonPrimitive.longOrNull!!)
            assertEquals(c["name"]!!.jsonPrimitive.content, c["expected"]!!.jsonPrimitive.content, waits.toString())
        }
    }

    @Test
    fun findsAListsLinkLikeTheWeb() {
        fun JsonObject.textOrNull(name: String) = getValue(name).let { if (it is JsonNull) null else it.jsonPrimitive.content }
        for (c in cases["linkOfFile"]!!.jsonArray.map { it.jsonObject }) {
            val found = CollectionLinks.linkOfFile(manifest(c["manifest"]!!.jsonObject), c.textOrNull("fileId"))?.roomId
            assertEquals(c.textOrNull("name"), c.textOrNull("expected"), found)
        }
    }

    @Test
    fun writesTheSameIndexTextAsTheWeb() {
        for (c in cases["manifestText"]!!.jsonArray.map { it.jsonObject }) {
            val label = c["name"]!!.jsonPrimitive.content
            val text = c["text"]!!.jsonPrimitive.content
            assertEquals(label, text, CollectionLinks.serializeManifest(manifest(c["manifest"]!!.jsonObject)))
            assertEquals(label, text, CollectionLinks.serializeManifest(CollectionLinks.parseManifest(text)))
        }
    }

    @Test
    fun mergesRecordsLikeTheWeb() {
        for (c in cases["recordMerge"]!!.jsonArray.map { it.jsonObject }) {
            val label = c["name"]!!.jsonPrimitive.content
            val merged = CollectionLinks.mergeRecords(
                CollectionLinks.parseRecords(c["a"].toString()),
                CollectionLinks.parseRecords(c["b"].toString()),
                c["now"]!!.jsonPrimitive.longOrNull!!
            )
            assertEquals(
                label,
                CollectionLinks.serializeRecords(CollectionLinks.parseRecords(c["expected"].toString())),
                CollectionLinks.serializeRecords(merged)
            )
        }
    }

    @Test
    fun parsesCollectionLinks() {
        val room = "AbCdEfGhIjKlMnOpQrStUvWx"
        val key = "k".repeat(43)
        assertEquals(CollectionLinks.ParsedLink(room, key), CollectionLinks.parseUrl("https://samlist.app/c/$room#$key"))
        assertEquals(CollectionLinks.ParsedLink(room, key), CollectionLinks.parseUrl(CollectionLinks.buildUrl(room, key)))
        assertNull(CollectionLinks.parseUrl("https://samlist.app/s/$room#$key"))
        assertTrue(CollectionLinks.isManifest(CollectionLinks.serializeManifest(CollectionLinks.Manifest())))
    }
}
