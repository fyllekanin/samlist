package app.samlist.data.remote

import app.samlist.data.sync.LivePeer
import app.samlist.ui.editor.everyoneWatching
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ShareRoomWatcherTest {
    private val watcher = ShareRoomWatcher(OkHttpClient(), "me")

    @Test
    fun `reads who else has the list open`() {
        val text = """{"type":"peers","peers":[{"id":"a","name":"Guest","editing":true,"focusIndex":null,"focusLine":null},{"id":"b","name":"Anna","editing":false}]}"""
        assertEquals(listOf(LivePeer("a", "Guest", true), LivePeer("b", "Anna", false)), watcher.parsePeers(text))
        assertEquals(emptyList<LivePeer>(), watcher.parsePeers("""{"type":"peers","peers":[]}"""))
    }

    @Test
    fun `other messages say nothing about who is there`() {
        assertNull(watcher.parsePeers("""{"type":"snapshot_updated","version":2}"""))
        assertNull(watcher.parsePeers("nonsense"))
    }

    @Test
    fun `someone in both rooms counts once`() {
        val anna = LivePeer("a", "Anna", false)
        assertEquals(listOf(anna, LivePeer("c", "Eva", false)), everyoneWatching(listOf(LivePeer("x", "Anna", true), LivePeer("c", "Eva", false)), listOf(anna)))
    }
}
