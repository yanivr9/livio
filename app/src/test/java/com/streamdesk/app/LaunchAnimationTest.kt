package com.streamdesk.app

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * The loading screen's logo switches on like an old TV, then a glow breathes behind it. The text and bar are there
 * from the first frame. With -Dqashots=<folder>, frames through the switch-on are saved as launch-anim-<ms>.png.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-port-xxhdpi")
class LaunchAnimationTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun logoSwitchesOnThenGlows() {
        compose.mainClock.autoAdvance = false
        compose.setContent { StreamDeskTheme(alwaysDark = true) { LaunchScreen() } }
        val dir = System.getProperty("qashots")?.let(::File)?.also { it.mkdirs() }
        var at = 0L
        for (ms in listOf(0L, 120, 240, 330, 420, 520, 650, 800, 1100, 1800)) {
            compose.mainClock.advanceTimeBy(ms - at)
            at = ms
            assertEquals(1, compose.onAllNodesWithText("Loading your channels…").fetchSemanticsNodes().size)
            dir?.let { d ->
                // Drawn straight from the window: the glow never stops moving, so the test's own capture would wait forever
                val v = compose.activity.window.decorView
                val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
                v.draw(android.graphics.Canvas(b))
                File(d, "launch-anim-%04d.png".format(ms)).outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
        }
    }
}
