package com.streamdesk.app

import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.SportsSoccer
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** The slide-along tab bar on its own: what it reports, when it switches, the floating name, quick taps. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-port-xxhdpi")
class SlideTabBarUnitTest {
    @get:Rule val compose = createComposeRule()

    private val tabs = listOf(
        SlideTab("Sport", Icons.Default.SportsSoccer),
        SlideTab("Israeli TV", Icons.Default.Tv),
        SlideTab("Favorites", Icons.Default.Star),
        SlideTab("All", Icons.Default.Apps),
    )
    private val selections = mutableListOf<Int>()
    private val sliding = mutableListOf<Boolean>()

    private fun showBar(selected: Int = 3, direction: LayoutDirection = LayoutDirection.Ltr) {
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides direction) {
                MaterialTheme(colorScheme = darkColorScheme()) {
                    var sel by remember { mutableIntStateOf(selected) }
                    Box(Modifier.fillMaxSize()) {
                        SlideTabBar(
                            tabs, sel,
                            onSelect = { selections += it; sel = it },
                            modifier = Modifier.align(Alignment.BottomCenter),
                            onSliding = { sliding += it },
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun centre(label: String): Offset = compose.onAllNodes(hasText(label) and hasClickAction())[0].fetchSemanticsNode().boundsInRoot.center
    /** The tab's own label is one node (merged into the tab); the floating name while sliding is a second one. */
    private fun shown(label: String) = compose.onAllNodesWithText(label).fetchSemanticsNodes().size

    /** The screenshot's state: on All, finger held over Israeli TV. The open tab must not change until the finger lifts. */
    @Test
    fun holdingOverATabShowsItsNameAndOpensItOnlyOnRelease() {
        showBar(selected = 3)
        val from = centre("All")
        val to = centre("Israeli TV")
        compose.onRoot().performTouchInput { down(from); moveTo(Offset((from.x + to.x) / 2, from.y)); moveTo(to) }
        compose.waitForIdle()
        assertEquals("nothing opens while the finger is down", emptyList<Int>(), selections)
        assertEquals(listOf(true), sliding)
        assertEquals("the floating name shows next to the tab's own label", 2, shown("Israeli TV"))

        compose.onRoot().performTouchInput { up() }
        compose.waitForIdle()
        assertEquals(listOf(1), selections)
        assertEquals(false, sliding.last())
        assertEquals("the floating name is gone once the finger lifts", 1, shown("Israeli TV"))
    }

    /** The system takes the touch (ACTION_CANCEL: screen off, a call screen): no tab opens, everything goes back. */
    @Test
    fun aCancelledSlideDoesNotOpenTheTabUnderTheFinger() {
        showBar(selected = 3)
        val from = centre("All")
        val to = centre("Israeli TV")
        compose.onRoot().performTouchInput { down(from); moveTo(to); cancel() }
        compose.waitForIdle()
        assertEquals("the floating name is gone after a cancel", 1, shown("Israeli TV"))
        assertEquals("the + button comes back after a cancel", false, sliding.last())
        assertEquals("a cancelled slide must not switch tabs", emptyList<Int>(), selections)
    }

    /** A quick tap opens its tab without the floating name and without moving the + button. */
    @Test
    fun aQuickTapOpensTheTabWithoutSliding() {
        showBar(selected = 3)
        compose.mainClock.autoAdvance = false
        compose.onRoot().performTouchInput { down(centre("Israeli TV")) }
        compose.mainClock.advanceTimeBy(50)
        assertEquals("no floating name during a quick tap", 1, shown("Israeli TV"))
        compose.onRoot().performTouchInput { up() }
        compose.mainClock.advanceTimeBy(600)
        assertEquals(listOf(1), selections)
        assertEquals("the + button never made way", emptyList<Boolean>(), sliding)
        compose.mainClock.autoAdvance = true
    }

    /** A finger held still on a tab shows its name after a moment, and opens it on lift. */
    @Test
    fun holdingStillShowsTheNameAfterAMoment() {
        showBar(selected = 3)
        compose.mainClock.autoAdvance = false
        compose.onRoot().performTouchInput { down(centre("Favorites")) }
        compose.mainClock.advanceTimeBy(SLIDE_AFTER_MS + 100)
        assertEquals("the floating name shows once the finger stays", 2, shown("Favorites"))
        assertEquals(listOf(true), sliding)
        compose.onRoot().performTouchInput { up() }
        compose.mainClock.advanceTimeBy(600)
        assertEquals(listOf(2), selections)
        assertEquals(false, sliding.last())
        compose.mainClock.autoAdvance = true
    }

    @Test
    fun slidingPastTheEndsPicksTheEndTabs() {
        showBar(selected = 1)
        val y = centre("Sport").y
        compose.onRoot().performTouchInput { down(Offset(centre("Israeli TV").x, y)); moveTo(Offset(-50f, y)); up() }
        compose.waitForIdle()
        compose.onRoot().performTouchInput { down(Offset(centre("Sport").x, y)); moveTo(Offset(width + 50f, y)); up() }
        compose.waitForIdle()
        assertEquals(listOf(0, 3), selections)
    }

    /** In Hebrew the bar runs right to left: lifting over a label must open that label's tab. */
    @Test
    fun rightToLeftOpensTheTabUnderTheFinger() {
        showBar(selected = 3, direction = LayoutDirection.Rtl)
        val all = centre("All")
        val sport = centre("Sport")
        assertTrue("in RTL Sport is on the right", sport.x > all.x)
        compose.onRoot().performTouchInput { down(all); moveTo(centre("Israeli TV")); up() }
        compose.waitForIdle()
        compose.onRoot().performTouchInput { down(centre("Favorites")); moveTo(sport); up() }
        compose.waitForIdle()
        assertEquals(listOf(1, 0), selections)
    }
}

/** The All tab's category counts, with the numbers from a user's screenshot (277 = All channels, 7 categories). */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class CategoryCountTest {
    private fun ch(i: Int, group: String) = Channel("http://h/$i", "ch$i", group)

    /** The category rows add up to "All channels", channels without a group included (as "Other", last). */
    @Test
    fun categoryCountsAddUpToAllChannels() {
        val sizes = linkedMapOf("Hebrew" to 124, "Hebrew - Cellcom TV" to 12, "Hebrew - FreeTV" to 15, "Hebrew - HOT" to 40,
            "Hebrew - Partner TV" to 5, "Hebrew - Sport" to 51, "" to 30)
        var i = 0
        val channels = sizes.flatMap { (g, n) -> List(n) { ch(i++, g) } }
        val list = Categories.build(channels, emptySet())
        assertEquals(277, list[0].count)
        assertEquals(7, list.count { it.kind == CategoryKind.Local && it.key != Category.ALL })   // the "MY CATEGORIES · 7" number
        assertEquals(277, list.drop(1).sumOf { it.count })
        assertEquals("Other", list.last().name)   // the 7th row, below the fold, has no star
        assertEquals(false, list.last().canStar)
    }
}

private fun seedHebrewGroups(context: Context) {
    ChannelStore.resetForTests()
    FavoriteCategories.reset()
    context.getSharedPreferences("categories", Context.MODE_PRIVATE).edit().clear().commit()
    val src = "http://test.invalid/player_api.php?username=u&password=p"
    val list = listOf(
        "Hebrew - Sport" to listOf("IL: Sport 5 FHD", "IL: Sport 1 FHD", "IL: ONE 1 FHD"),
        "Hebrew - HOT" to listOf("IL: HOT Cinema", "IL: HOT 3"),
        "Hebrew" to listOf("IL: Kan11 FHD", "IL: Channel 12 FHD", "IL: Channel 13 FHD"),
        "Hebrew - FreeTV" to listOf("IL: Channel 14 HD", "IL: Knesset"),
    )
    var id = 100
    val channels = JSONArray()
    list.forEach { (g, names) -> names.forEach { n -> channels.put(Channel("http://test.invalid/live/u/p/${id++}.ts", n, g, source = src).toJson()) } }
    File(context.filesDir, "channels.json").writeText(channels.toString())
    val source = PlaylistSource(src, "Test account", channelCount = channels.length(), updatedAt = System.currentTimeMillis(), updateHours = 0)
    File(context.filesDir, "playlists.json").writeText(JSONArray().put(source.toJson()).toString())
    File(context.filesDir, "recent.json").delete()
}

/** The whole phone screen: on All, a finger held on Israeli TV (the state of a user's screenshot), and the category list. */
@RunWith(AndroidJUnit4::class) @GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-port-xxhdpi")
class AllTabScreenTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun launch(body: (idle: () -> Unit) -> Unit) {
        shadowOf(context.packageManager).setSystemFeature(PackageManager.FEATURE_TOUCHSCREEN, true)
        seedHebrewGroups(context)
        PhoneView.setGrid(context, false)
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.mainClock.autoAdvance = false
            val idle = { shadowOf(android.os.Looper.getMainLooper()).idle(); compose.mainClock.advanceTimeBy(1_000); shadowOf(android.os.Looper.getMainLooper()).idle() }
            repeat(4) { idle() }
            body(idle)
        }
    }

    private fun title(name: String) = compose.onAllNodes(hasText(name) and hasClickAction().not()).fetchSemanticsNodes().size

    @Test
    fun theHeadingStaysOnAllUntilTheFingerLifts() = launch { idle ->
        compose.tab("All").performClick(); idle(); idle()
        assertEquals(1, title("All"))
        val from = compose.tab("All").fetchSemanticsNode().boundsInRoot.center
        val to = compose.tab("Israeli TV").fetchSemanticsNode().boundsInRoot.center
        compose.onRoot().performTouchInput { down(from); moveTo(to) }
        idle()
        // Exactly the screenshot: the All page, the floating "Israeli TV", and no + button
        assertEquals(1, title("All"))
        assertTrue(compose.onAllNodesWithText("Israeli TV").fetchSemanticsNodes().size >= 2)
        assertEquals(0, compose.onAllNodes(hasContentDescription("Add playlist")).fetchSemanticsNodes().size)
        compose.onRoot().performTouchInput { up() }
        idle(); idle()
        assertEquals(0, title("All"))
        assertEquals(1, title("Israeli TV"))
        assertEquals(1, compose.onAllNodes(hasContentDescription("Add playlist")).fetchSemanticsNodes().size)
    }

    /** With a starred category, "My categories · N" counts only the rows under it, not the starred one above. */
    @Test
    fun myCategoriesCountMatchesTheRowsBelowIt() = launch { idle ->
        compose.tab("All").performClick(); idle(); idle()
        compose.onAllNodesWithText("MY CATEGORIES · 4").fetchSemanticsNodes().let { assertEquals(1, it.size) }
        compose.onAllNodesWithContentDescription("Add category to favorites")[0].performClick(); idle(); idle()
        assertEquals(1, compose.onAllNodesWithText("★ FAVORITE CATEGORIES").fetchSemanticsNodes().size)
        // 1 starred row above, 3 rows under "My categories"
        val saysFour = compose.onAllNodesWithText("MY CATEGORIES · 4").fetchSemanticsNodes().size
        assertEquals("heading no longer says · 4: $saysFour", 0, saysFour)
        assertEquals(1, compose.onAllNodesWithText("MY CATEGORIES · 3").fetchSemanticsNodes().size)
    }

    /** Categories are always a list, so the list/grid button only shows over channels. */
    @Test
    fun theGridButtonShowsOnlyOverChannels() = launch { idle ->
        fun gridButton() = compose.onAllNodes(hasContentDescription("Show as grid") or hasContentDescription("Show as list")).fetchSemanticsNodes().size
        compose.tab("All").performClick(); idle(); idle()
        assertEquals("no grid button over the categories", 0, gridButton())
        compose.tab("Israeli TV").performClick(); idle(); idle()
        assertEquals("grid button over the channels", 1, gridButton())
    }
}
