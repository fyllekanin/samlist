package app.samlist.data.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class LivePresenceCryptoTest {

    @Test
    fun `AES-256-GCM encrypts and decrypts live op payload cleanly`() {
        val fileId = "1aBcDeFgHiJkLmNoPqRsTuVwXyZ"
        val payload = """{"op":"edit","index":2,"text":"Mjölk — 2 liter (Arla)"}"""

        val (iv, ct) = LivePresenceClient.encryptPayload(fileId, payload)
        assertNotEquals(payload, ct)

        val decrypted = LivePresenceClient.decryptPayload(fileId, iv, ct)
        assertEquals(payload, decrypted)
    }

    @Test
    fun `room hash is domain-separated and 32 hex chars`() {
        val fileId = "1aBcDeFgHiJkLmNoPqRsTuVwXyZ"
        val roomHash = LivePresenceClient.deriveRoomHash(fileId)
        assertEquals(32, roomHash.length)
        assertNotEquals(LivePresenceClient.sha256Hex(fileId).take(32), roomHash)
    }

    @Test(expected = Exception::class)
    fun `decryption fails with wrong driveFileId`() {
        val (iv, ct) = LivePresenceClient.encryptPayload("file-A", """{"op":"add","text":"Bröd"}""")
        LivePresenceClient.decryptPayload("file-B", iv, ct)
    }
}
