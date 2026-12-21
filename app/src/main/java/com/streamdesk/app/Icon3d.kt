package com.streamdesk.app

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/**
 * One of Livio's icons: a glossy 3D picture rendered in Blender (design/blender/render_assets.py), drawn as it is,
 * never tinted. [dim] fades it, for a button that can't be pressed yet.
 * Arrows and lists that point one way (back, the › chevron, playlists, sound) are mirrored when the screen reads
 * right to left, as the flat icons they replace were.
 */
@Composable
fun Icon3d(
    @DrawableRes art: Int,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    size: Dp = 24.dp,
    dim: Boolean = false,
) {
    val flip = art in mirrored() && LocalLayoutDirection.current == LayoutDirection.Rtl
    Image(
        painterResource(art),
        contentDescription,
        modifier
            .size(size)
            .alpha(if (dim) 0.4f else 1f)
            .then(if (flip) Modifier.graphicsLayer { scaleX = -1f } else Modifier),
    )
}

private fun mirrored() = setOf(
    R.drawable.ic3d_arrow_back,
    R.drawable.ic3d_chevron,
    R.drawable.ic3d_playlist_play,
    R.drawable.ic3d_playlist_add,
    R.drawable.ic3d_view_list,
    R.drawable.ic3d_volume,
)
