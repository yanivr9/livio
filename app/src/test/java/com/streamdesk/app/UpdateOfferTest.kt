package com.streamdesk.app

import android.content.Context
import android.content.pm.PackageManager
import android.os.Looper
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/** The new-version page is seen even by someone who goes straight to a channel, and doesn't nag. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-television")
class UpdateOfferTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val info = UpdateInfo(999, "9.99", "https://h/x.apk", "Better")
    private val title = "A new version is ready"

    @Before
    fun seed() {
        shadowOf(context.packageManager).setSystemFeature(PackageManager.FEATURE_TOUCHSCREEN, false)
        seedChannels(context)
        Updates.resetForTests(info)
    }

    @After
    fun clean() = Updates.resetForTests()

    private fun pass(ms: Long) {
        compose.mainClock.advanceTimeBy(ms)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
        compose.waitForIdle()
    }

    private fun waitForPage() = compose.waitUntil(20_000) {
        pass(500)
        compose.onAllNodesWithText(title).fetchSemanticsNodes().isNotEmpty()
    }

    @Test
    fun leavingAtOnceStillShowsItOnReturnAndOnlyOnce() {
        ActivityScenario.launch(MainActivity::class.java).use { s ->
            pass(500)
            s.moveToState(Lifecycle.State.CREATED)   // a channel was opened within the first seconds
            pass(10_000)
            assertTrue("not used up while nobody could see it", Updates.shouldOffer(info))
            s.moveToState(Lifecycle.State.RESUMED)
            waitForPage()
            compose.onNodeWithText("OK").performSemanticsAction(SemanticsActions.OnClick)
            compose.waitForIdle()
            s.moveToState(Lifecycle.State.CREATED)
            s.moveToState(Lifecycle.State.RESUMED)
            pass(10_000)
            compose.onAllNodesWithText(title).assertCountEquals(0)
        }
    }

    @Test
    fun offeredOnceADayAndAgainForANewerVersion() {
        val day = 24 * 60 * 60_000L
        assertTrue(Updates.shouldTell(info, now = 1_000))
        Updates.told(info, now = 1_000)
        assertFalse(Updates.shouldTell(info, now = 2_000))
        assertTrue("the page still follows the line over the picture", Updates.shouldOffer(info, now = 2_000))
        Updates.offered(info, now = 2_000)
        assertFalse(Updates.shouldOffer(info, now = 3_000))
        assertTrue(Updates.shouldOffer(info.copy(code = 1000), now = 3_000))
        assertTrue(Updates.shouldOffer(info, now = 2_000 + day))
    }
}
