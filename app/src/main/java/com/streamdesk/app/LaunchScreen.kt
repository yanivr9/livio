package com.streamdesk.app

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * What the app shows from its first frame until the channels are ready: the logo, the name and a moving bar. On a TV
 * box the home screen can take seconds to appear, and the window behind it is plain dark, so without this the screen
 * looks black.
 *
 * The logo switches on like an old TV: a bright line opens into the picture. Then a warm orange glow breathes behind
 * it while the channels load.
 */
@Composable
fun LaunchScreen(modifier: Modifier = Modifier) {
    // The switch-on plays once, over SWITCH_ON_MS; everything below is worked out from how far along it is
    val on = remember { Animatable(0f) }
    LaunchedEffect(Unit) { on.animateTo(1f, tween(SWITCH_ON_MS, easing = LinearEasing)) }
    val p = on.value
    val breathing = rememberInfiniteTransition(label = "glow")
    val breath by breathing.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1400), RepeatMode.Reverse), label = "breath",
    )
    // 0 – 0.25: a white line draws across the dark screen; 0.25 – 0.5: it opens up into the picture, overbright;
    // 0.5 – 0.7: the picture settles; from 0.55 the glow fades in, then breathes
    val line = ease(p, 0f, 0.25f)
    val lineFade = 1f - ease(p, 0.25f, 0.42f)
    val open = ease(p, 0.25f, 0.5f)
    val settle = ease(p, 0.5f, 0.7f)
    val scaleY = if (p < 0.5f) 0.02f + open * 1.06f else 1.08f - settle * 0.08f
    val brightness = if (p < 0.5f) 4f - open * 2.4f else 1.6f - settle * 0.6f
    val glow = ease(p, 0.55f, 1f) * (0.55f + 0.45f * breath)

    Box(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                Modifier.size(104.dp).drawBehind {
                    // The orange glow behind the logo tile
                    val r = size.minDimension * (0.95f + 0.08f * breath)
                    drawCircle(
                        Brush.radialGradient(
                            0f to Amber.copy(alpha = 0.55f * glow),
                            0.45f to Amber.copy(alpha = 0.18f * glow),
                            1f to Color.Transparent,
                            center = center, radius = r,
                        ),
                        radius = r,
                    )
                },
                contentAlignment = Alignment.Center,
            ) {
                AppLogo(
                    104.dp,
                    picture = Modifier.graphicsLayer { this.scaleY = scaleY; alpha = if (p < 0.25f) 0f else 1f },
                    colorFilter = if (brightness > 1.001f) ColorFilter.colorMatrix(ColorMatrix().apply { setToScale(brightness, brightness, brightness, 1f) }) else null,
                ) {
                    // The switch-on line, with a soft halo, across the middle of the screen
                    if (lineFade > 0f && line > 0f) Box(
                        Modifier.fillMaxSize().drawBehind {
                            val w = size.width * 0.8f * line
                            val y = size.height / 2
                            drawRect(Color.White.copy(alpha = 0.35f * lineFade), Offset((size.width - w) / 2, y - 3.dp.toPx()), Size(w, 6.dp.toPx()))
                            drawRect(Color.White.copy(alpha = lineFade), Offset((size.width - w) / 2, y - 1.dp.toPx()), Size(w, 2.dp.toPx()))
                        },
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            BrandName(style = MaterialTheme.typography.displaySmall, color = MaterialTheme.colorScheme.onBackground)
            Text(t("Live TV, everywhere"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(20.dp))
            LinearProgressIndicator(modifier = Modifier.width(200.dp), color = Color(0xFFFF9F1C), trackColor = MaterialTheme.colorScheme.surfaceVariant)
            Spacer(Modifier.height(12.dp))
            Text(t("Loading your channels…"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** How long the logo takes to switch on. */
const val SWITCH_ON_MS = 1100

/** How far [t] is between [from] and [to], eased in and out (0 before, 1 after). */
private fun ease(t: Float, from: Float, to: Float): Float {
    val u = ((t - from) / (to - from)).coerceIn(0f, 1f)
    return u * u * (3 - 2 * u)
}

/** The app's name as it appears in the app: "Livio", with the last "o" in orange. */
@Composable
fun BrandName(
    style: androidx.compose.ui.text.TextStyle,
    color: Color = androidx.compose.ui.graphics.Color.Unspecified,
    modifier: Modifier = Modifier,
) {
    Text(
        androidx.compose.ui.text.buildAnnotatedString {
            append("Livi")
            pushStyle(androidx.compose.ui.text.SpanStyle(color = Amber))
            append("o")
            pop()
        },
        style = style,
        fontWeight = FontWeight.Bold,
        color = color,
        modifier = modifier,
    )
}

/**
 * The app's logo on its own dark tile (like the phone's app icon), so it reads on light and dark screens alike.
 * [picture] and [colorFilter] change the drawing alone (the loading screen squashes and brightens it as it switches on),
 * and [overlay] draws on top of it, inside the tile.
 */
@Composable
fun AppLogo(
    size: Dp,
    modifier: Modifier = Modifier,
    picture: Modifier = Modifier,
    colorFilter: ColorFilter? = null,
    overlay: @Composable BoxScope.() -> Unit = {},
) {
    Box(
        modifier
            .size(size)
            .clip(androidx.compose.foundation.shape.RoundedCornerShape(size * 0.27f))
            .background(Color(0xFF1D2327)),
        contentAlignment = Alignment.Center,
    ) {
        // The drawing fills the middle of a bigger canvas (it was made for the splash screen), so it is drawn larger
        Image(painterResource(R.drawable.splash_icon), contentDescription = null, modifier = picture.requiredSize(size * 1.62f), colorFilter = colorFilter)
        overlay()
    }
}
