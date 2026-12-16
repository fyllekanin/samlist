package app.samlist.data.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Test
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.AEADBadTagException

class ShareLinkClientTest {

    private fun randomKeyB64Url(): String {
        val bytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    @Test
    fun encryptAndDecryptSnapshotRoundTripsUnicodeMarkdown() {
        val key = randomKeyB64Url()
        val original = ShareSnapshotPayload(
            title = "Veckohandling 🛒 (ÅÄÖ)",
            rawMarkdown = "---\ntype: checklist\ncategory: grocery\n---\n- [ ] 2 liter mjölk\n- [x] Surdegsbröd\n",
            updatedAt = 1_765_890_000_000L,
            updatedBy = "Eric"
        )

        val (iv, ct) = ShareLinkClient.encryptSnapshot(key, original)
        assertNotEquals(original.rawMarkdown, ct)

        val decrypted = ShareLinkClient.decryptSnapshot(key, iv, ct)
        assertEquals(original, decrypted)
    }

    @Test
    fun decryptWithWrongKeyFailsAuthentication() {
        val keyA = randomKeyB64Url()
        val keyB = randomKeyB64Url()
        val payload = ShareSnapshotPayload(
            title = "Secret List",
            rawMarkdown = "- [ ] Top secret item",
            updatedAt = 1_765_890_000_000L,
            updatedBy = "Owner"
        )

        val (iv, ct) = ShareLinkClient.encryptSnapshot(keyA, payload)
        try {
            ShareLinkClient.decryptSnapshot(keyB, iv, ct)
            fail("Expected AEADBadTagException when decrypting with wrong key")
        } catch (_: AEADBadTagException) {
            // expected
        }
    }

    @Test
    fun parseShareLinkUrlHandlesWebAndAppSchemeAndRejectsInvalid() {
        val roomId = "AbCdEf0123456789_-XyZw"
        val key = randomKeyB64Url()

        val webUrl = ShareLinkClient.buildShareLinkUrl(roomId, key)
        val parsedWeb = ShareLinkClient.parseShareLinkUrl("  $webUrl  ")
        assertNotNull(parsedWeb)
        assertEquals(roomId, parsedWeb!!.roomId)
        assertEquals(key, parsedWeb.key)

        val appUrl = "app.samlist://s/$roomId#$key"
        val parsedApp = ShareLinkClient.parseShareLinkUrl(appUrl)
        assertNotNull(parsedApp)
        assertEquals(roomId, parsedApp!!.roomId)
        assertEquals(key, parsedApp.key)

        // Missing fragment key must be rejected
        assertNull(ShareLinkClient.parseShareLinkUrl("https://samlist.app/s/$roomId"))
        // Random URL must be rejected
        assertNull(ShareLinkClient.parseShareLinkUrl("https://samlist.app/privacy"))
        // Blank must be rejected
        assertNull(ShareLinkClient.parseShareLinkUrl("   "))
    }

    @Test
    fun writeTokenMatchesWebDerivationAndWorkerTokenFormat() {
        // Vector from Node: base64url(sha256("samlist-share-write:" + key)) — same as Web's ShareLinkService
        val key = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8"
        val token = ShareLinkClient.deriveWriteToken(key)
        assertEquals("13gA23VNosZTlTLAVlUCfT21c1L0GhsZxZmCTzRc0O0", token)
        // sync worker accepts tokens matching OWNER_TOKEN_REGEX
        assert(Regex("^[A-Za-z0-9_-]{16,128}$").matches(token))
    }

    @Test
    fun joinedNoteIdsAreRecognizedSoTheyNeverSyncToTheUsersCloud() {
        assert(ShareLinkClient.isJoinedNoteId("${ShareLinkClient.JOINED_NOTE_ID_PREFIX}abcDEF0123456789xyz"))
        assert(!ShareLinkClient.isJoinedNoteId("3f2b9c1e-uuid-note"))
        assert(!ShareLinkClient.isJoinedNoteId("dbx-AbC123"))
    }
}
