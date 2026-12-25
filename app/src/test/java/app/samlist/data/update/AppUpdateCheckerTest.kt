package app.samlist.data.update

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateCheckerTest {

    @Test
    fun `detects newer semantic versions cleanly`() {
        assertTrue(AppUpdateChecker.isNewerVersion("v0.9.0", "0.8.0"))
        assertTrue(AppUpdateChecker.isNewerVersion("v1.0.0", "0.9.5"))
        assertTrue(AppUpdateChecker.isNewerVersion("v0.8.1", "0.8.0"))
        assertFalse(AppUpdateChecker.isNewerVersion("v0.8.0", "0.8.0"))
        assertFalse(AppUpdateChecker.isNewerVersion("v0.7.9", "0.8.0"))
    }

    @Test
    fun `only an APK from outside Google Play is offered updates from GitHub`() {
        val play = "com.android.vending"
        val byHand = "com.google.android.packageinstaller"

        assertTrue(AppUpdateChecker.offersGitHubUpdates(playBuild = false, installer = byHand))
        assertTrue(AppUpdateChecker.offersGitHubUpdates(playBuild = false, installer = null))
        assertFalse(AppUpdateChecker.offersGitHubUpdates(playBuild = false, installer = play))
        // The Play build stays quiet also when a phone-to-phone copy installed it
        for (installer in listOf(play, byHand, null)) {
            assertFalse(AppUpdateChecker.offersGitHubUpdates(playBuild = true, installer = installer))
        }
    }
}
