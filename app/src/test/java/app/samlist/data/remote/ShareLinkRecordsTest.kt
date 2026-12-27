package app.samlist.data.remote

import app.samlist.data.sync.ShareContent
import app.samlist.data.sync.ShareSnapshotMerger
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Runs the SAME case files as the Web check (`cd web && npm test`, `src/app/utils/parity.spec.ts`),
 * so Android and Web merges cannot drift apart.
 */
class ShareLinkRecordsTest {

    private fun casesFile(name: String): File {
        val candidates = listOf(File("../web/scripts/$name"), File("web/scripts/$name"))
        return candidates.first { it.exists() }
    }

    private fun loadCases(name: String) =
        Json.parseToJsonElement(casesFile(name).readText()).jsonArray.map { it.jsonObject }

    private fun content(o: JsonObject) =
        ShareContent(o["title"]!!.jsonPrimitive.content, o["rawMarkdown"]!!.jsonPrimitive.content)

    @Test
    fun recordMergeMatchesSharedCases() {
        for (c in loadCases("share-link-records.parity.cases.json")) {
            val a = ShareLinkRecords.parse(c["a"].toString())
            val b = ShareLinkRecords.parse(c["b"].toString())
            val now = c["now"]!!.jsonPrimitive.long
            val expected = ShareLinkRecords.parse(c["expected"].toString())
            assertEquals(
                c["name"]!!.jsonPrimitive.content,
                expected.normalized(),
                ShareLinkRecords.merge(a, b, now)
                    .let { if ("dropDuplicates" in c) ShareLinkRecords.dropDuplicateOwned(it, now).first else it }
                    .normalized()
            )
        }
    }

    @Test
    fun aLinkTakenOverFromAnIndexStaysOnThisDeviceAndGivesWayToARealOne() {
        fun link(room: String, token: String, at: Long) = ShareLinkRecords.Owned(room, "k", token, "f", "n", at)
        fun set(vararg owned: ShareLinkRecords.Owned) = ShareLinkRecords.RecordSet(owned = owned.toList())
        assertTrue(ShareLinkRecords.parse(ShareLinkRecords.serialize(set(link("A", "", 9)))).isEmpty)
        assertEquals("t", ShareLinkRecords.merge(set(link("A", "", 9)), set(link("A", "t", 5)), 10).owned.single().ownerToken)
        val (kept, dropped) = ShareLinkRecords.dropDuplicateOwned(set(link("A", "", 9), link("B", "t", 5)), 10)
        assertEquals(listOf("B"), kept.owned.map { it.roomId })
        assertEquals(listOf("A"), dropped.map { it.roomId })
    }

    @Test
    fun snapshotMergeMatchesSharedCases() {
        for (c in loadCases("share-merge.parity.cases.json").filter { it["base"] is JsonObject }) {
            val merged = ShareSnapshotMerger.merge(
                content(c["base"]!!.jsonObject),
                content(c["local"]!!.jsonObject),
                content(c["remote"]!!.jsonObject)
            )
            assertEquals(c["name"]!!.jsonPrimitive.content, content(c["expected"]!!.jsonObject), merged)
        }
    }

    @Test
    fun parsesWebFormatAndRoundTrips() {
        // Web writes pretty-printed JSON with explicit nulls
        val fromWeb = """
            {
              "v": 1,
              "owned": [{ "roomId": "R9", "key": "k", "ownerToken": "t", "driveFileId": null, "noteId": "dbx-1", "changedAt": 5 }],
              "joined": [{ "roomId": "J1", "key": "jk", "revoked": true, "changedAt": 6 }],
              "removed": { "R8": 7 }
            }
        """.trimIndent()
        val parsed = ShareLinkRecords.parse(fromWeb)
        assertEquals("R9", parsed.owned.single().roomId)
        assertNull(parsed.owned.single().driveFileId)
        assertTrue(parsed.joined.single().revoked)
        assertEquals(7L, parsed.removed["R8"])
        assertEquals(parsed.normalized(), ShareLinkRecords.parse(ShareLinkRecords.serialize(parsed)).normalized())
    }

    @Test
    fun garbageFileIsTreatedAsEmpty() {
        assertTrue(ShareLinkRecords.parse("not json").isEmpty)
        assertTrue(ShareLinkRecords.parse(null).isEmpty)
    }

    @Test
    fun watcherIgnoresOwnUpdatesAndParsesRevocation() {
        val own = Json.parseToJsonElement("""{"type":"snapshot_updated","clientId":"me","version":3}""").jsonObject
        val other = Json.parseToJsonElement("""{"type":"snapshot_updated","clientId":"you","version":4,"by":"Ana"}""").jsonObject
        val revoked = Json.parseToJsonElement("""{"type":"revoked","roomId":"x"}""").jsonObject
        assertNull(ShareRoomWatcher.parseEventObject(own, "me"))
        assertEquals(ShareRoomEvent.SnapshotUpdated(4, "Ana"), ShareRoomWatcher.parseEventObject(other, "me"))
        assertEquals(ShareRoomEvent.Revoked, ShareRoomWatcher.parseEventObject(revoked, "me"))
    }
}
