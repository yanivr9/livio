package com.streamdesk.app

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** The phone's tab bar: a finger slid along it shows the tab under it, and letting go opens that tab. */
@RunWith(AndroidJUnit4::class) @GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-port-xxhdpi")
class SlideTabBarTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun slideFromSportToAll() {
        shadowOf(context.packageManager).setSystemFeature(PackageManager.FEATURE_TOUCHSCREEN, true)
        seedChannels(context)
        PhoneView.setGrid(context, false)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            compose.mainClock.autoAdvance = false
            fun idle() { shadowOf(android.os.Looper.getMainLooper()).idle(); compose.mainClock.advanceTimeBy(600); shadowOf(android.os.Looper.getMainLooper()).idle() }
            fun shot(name: String) {
                idle()
                System.getProperty("qashots")?.let(::File)?.let { dir ->
                    scenario.onActivity { a ->
                        val v = a.window.decorView
                        val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
                        v.draw(android.graphics.Canvas(b))
                        File(dir, "tabbar-$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    }
                }
            }
            repeat(6) { idle() }
            // The Sport tab (the first) and the All tab (the last) are tabs a test can tap
            val sport = compose.onAllNodes(hasText("Sport") and hasClickAction())[0]
            val all = compose.onAllNodes(hasText("All") and hasClickAction())[0]
            val from = sport.fetchSemanticsNode().boundsInRoot.center
            val to = all.fetchSemanticsNode().boundsInRoot.center
            compose.onRoot().performTouchInput { down(from); moveTo(androidx.compose.ui.geometry.Offset((from.x + to.x) / 2, from.y)) }
            shot("1-sliding")
            compose.onRoot().performTouchInput { moveTo(to); up() }
            shot("2-all")
            // The All tab is open: its title shows
            assertTrue(compose.onAllNodesWithText("All channels").fetchSemanticsNodes().isNotEmpty() ||
                compose.onAllNodes(hasText("All") and hasClickAction().not()).fetchSemanticsNodes().isNotEmpty())
            idle()
        }
    }

    @Test
    fun cancelledSlideKeepsTheTabAndBringsBackThePlusButton() {
        shadowOf(context.packageManager).setSystemFeature(PackageManager.FEATURE_TOUCHSCREEN, true)
        seedChannels(context)
        PhoneView.setGrid(context, false)
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.mainClock.autoAdvance = false
            fun idle() { shadowOf(android.os.Looper.getMainLooper()).idle(); compose.mainClock.advanceTimeBy(600); shadowOf(android.os.Looper.getMainLooper()).idle() }
            fun plusShown() = compose.onAllNodes(hasContentDescription("Add playlist")).fetchSemanticsNodes().isNotEmpty()
            repeat(6) { idle() }
            assertTrue("+ button before sliding", plusShown())
            val sport = compose.onAllNodes(hasText("Sport") and hasClickAction())[0]
            val all = compose.onAllNodes(hasText("All") and hasClickAction())[0]
            val from = sport.fetchSemanticsNode().boundsInRoot.center
            val to = all.fetchSemanticsNode().boundsInRoot.center
            val titleBefore = compose.onAllNodesWithText("All channels").fetchSemanticsNodes().size
            compose.onRoot().performTouchInput { down(from); moveTo(to) }
            idle()
            // While sliding the + button makes way for the tab name
            assertTrue("+ button hidden while sliding", !plusShown())
            // The system takes the touch (ACTION_CANCEL): no tab opens, and the + button comes back
            compose.onRoot().performTouchInput { cancel() }
            idle()
            assertTrue("+ button back after a cancelled slide", plusShown())
            assertTrue("All tab not opened by a cancelled slide",
                compose.onAllNodesWithText("All channels").fetchSemanticsNodes().size == titleBefore)
            idle()
        }
    }
}
