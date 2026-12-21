package com.streamdesk.app

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlin.math.abs
import kotlin.math.roundToInt

/** How long a finger stays still on the tab bar before it counts as sliding (a quicker tap just opens the tab). */
internal const val SLIDE_AFTER_MS = 150L

/** One tab of [SlideTabBar]: [art] is its 3D picture (a drawable rendered in Blender), drawn instead of [icon]. */
data class SlideTab(val label: String, val icon: ImageVector, @param:androidx.annotation.DrawableRes val art: Int? = null)

/** Draws the tabs that aren't open in grey, so the open tab's colours stand out. */
private val GreyArt = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })

/**
 * The phone's tab bar, which a finger can slide along: the highlight follows the finger, the name of the tab under
 * it pops up above, and letting go opens that tab (a plain tap works as before).
 */
@Composable
fun SlideTabBar(
    tabs: List<SlideTab>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    /** True while a finger is on the bar, so the screen can move things out of the way of the floating name. */
    onSliding: (Boolean) -> Unit = {},
) {
    val sliding by rememberUpdatedState(onSliding)
    val haptics = LocalHapticFeedback.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val choose by rememberUpdatedState(onSelect)
    // While a finger is on the bar: where it is (0 = start, 1 = end of the bar, in screen order), else null
    var finger by remember { mutableStateOf<Float?>(null) }

    // The bar's background reaches under the phone's own navigation buttons; the tabs sit above them
    BoxWithConstraints(
        modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer).navigationBarsPadding().height(80.dp),
        contentAlignment = AbsoluteAlignment.TopLeft,
    ) {
            val n = tabs.size.coerceAtLeast(1)
            val slot = maxWidth / n
            val density = LocalDensity.current
            fun indexAt(fraction: Float): Int {
                val i = (fraction * n).toInt().coerceIn(0, n - 1)   // in screen order, left to right
                return if (rtl) n - 1 - i else i
            }
            val hovered = finger?.let { indexAt(it) }
            val shown = hovered ?: selected
            // The highlight's centre, as a fraction of the bar from the left: under the finger while sliding,
            // else (springing) under the open tab
            val visualIndex = if (rtl) n - 1 - shown else shown
            val target = finger ?: ((visualIndex + 0.5f) / n)
            val centre by animateFloatAsState(
                target,
                spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = if (finger != null) Spring.StiffnessHigh else Spring.StiffnessMediumLow),
                label = "tab highlight",
            )
            val pillWidth = 64.dp
            val pillX = with(density) { (maxWidth.toPx() * centre - pillWidth.toPx() / 2).roundToInt() }
            val scale by animateFloatAsState(if (finger != null) 1.12f else 1f, label = "tab highlight size")

            Box(
                Modifier
                    .fillMaxWidth()
                    .fillMaxHeight()
                    .pointerInput(n, rtl) {
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            val width = size.width.toFloat().coerceAtLeast(1f)
                            val slop = viewConfiguration.touchSlop
                            var at = (down.position.x / width).coerceIn(0f, 1f)
                            var last = indexAt(at)
                            var lastTime = down.uptimeMillis
                            // A quick tap just opens its tab. Only once the finger moves past the touch slop or
                            // stays down a moment does the bar start sliding: highlight under the finger, floating
                            // name, + button out of the way.
                            var slidingNow = false
                            fun startSliding() {
                                if (slidingNow) return
                                slidingNow = true
                                finger = at
                                sliding(true)
                            }
                            // Only a real lift opens a tab. A cancelled touch (the system or a parent took it) puts
                            // the bar back as it was, like Guitar Coach's tab bar does.
                            var chosen: Int? = null
                            try {
                                while (true) {
                                    val wait = SLIDE_AFTER_MS - (lastTime - down.uptimeMillis)
                                    val event = if (slidingNow || wait <= 0) awaitPointerEvent()
                                        else withTimeoutOrNull(wait) { awaitPointerEvent() }
                                    if (event == null) { startSliding(); continue }   // held still: show where it is
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    if (!change.pressed) {
                                        // Compose hands a cancelled touch over as a lift that is already consumed
                                        // (the same test as waitForUpOrCancellation)
                                        if (!change.isConsumed) chosen = indexAt((change.position.x / width).coerceIn(0f, 1f))
                                        break
                                    }
                                    at = (change.position.x / width).coerceIn(0f, 1f)
                                    lastTime = change.uptimeMillis
                                    if (!slidingNow && (abs(change.position.x - down.position.x) > slop ||
                                            change.uptimeMillis - down.uptimeMillis >= SLIDE_AFTER_MS)) startSliding()
                                    if (slidingNow) {
                                        finger = at
                                        val now = indexAt(at)
                                        if (now != last) { last = now; haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
                                    }
                                    change.consume()
                                }
                            } finally {
                                // Also when the gesture is cut off (the bar leaves the screen or restarts), so the
                                // highlight goes back and the + button shows again
                                finger = null
                                if (slidingNow) sliding(false)
                            }
                            chosen?.let { choose(it) }
                        }
                    },
                contentAlignment = AbsoluteAlignment.TopLeft,
            ) {
                // The highlight behind the icon
                Box(
                    Modifier
                        .absoluteOffset { IntOffset(pillX, 0) }
                        .padding(top = 12.dp)
                        .width(pillWidth)
                        .height(32.dp)
                        .graphicsLayer { scaleX = scale; scaleY = scale }
                        .clip(RoundedCornerShape(16.dp))
                        .background(Amber.copy(alpha = if (finger != null) 0.32f else 0.18f)),
                )
                Row(Modifier.fillMaxWidth().fillMaxHeight(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    tabs.forEachIndexed { i, tab ->
                        val on = i == shown
                        Column(
                            Modifier
                                .width(slot)
                                .fillMaxHeight()
                                .semantics(mergeDescendants = true) {
                                    role = Role.Tab
                                    this.selected = i == selected
                                    onClick { choose(i); true }
                                },
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Box(Modifier.padding(top = 12.dp).height(32.dp), contentAlignment = Alignment.Center) {
                                if (tab.art != null) {
                                    // The open tab's picture in colour and a little bigger; the others grey and faded
                                    val grow by animateFloatAsState(if (on) 1.15f else 1f, spring(dampingRatio = Spring.DampingRatioMediumBouncy), label = "tab art size")
                                    Image(
                                        painterResource(tab.art),
                                        contentDescription = null,
                                        colorFilter = if (on) null else GreyArt,
                                        alpha = if (on) 1f else 0.6f,
                                        modifier = Modifier.size(28.dp).graphicsLayer { scaleX = grow; scaleY = grow },
                                    )
                                } else {
                                    Icon(tab.icon, contentDescription = null, tint = if (on) Amber else MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            Text(
                                tab.label,
                                maxLines = 1,
                                softWrap = false,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (on) Amber else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 4.dp),
                            )
                        }
                    }
                }
            }
            // While sliding: the name of the tab under the finger, floating above the bar
            if (hovered != null) {
                val bubbleX = with(density) { (maxWidth.toPx() * centre).roundToInt() }
                Box(
                    Modifier
                        .zIndex(2f)
                        .absoluteOffset { IntOffset(bubbleX, -with(density) { 44.dp.roundToPx() }) }
                        .size(0.dp)
                        .wrapContentSize(unbounded = true),
                ) {
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = MaterialTheme.colorScheme.inverseSurface,
                        shadowElevation = 6.dp,
                    ) {
                        Text(
                            tabs[hovered].label,
                            color = MaterialTheme.colorScheme.inverseOnSurface,
                            style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                        )
                    }
                }
            }
        }
}
