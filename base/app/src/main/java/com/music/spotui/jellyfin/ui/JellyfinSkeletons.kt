package com.music.spotui.jellyfin.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// Grey shapes where a page's covers and texts will be, while it loads.

private val Bone = Color(0xFF2A2A2A)

@Composable
private fun Block(modifier: Modifier, shape: Shape = RoundedCornerShape(4.dp)) = Box(modifier.clip(shape).background(Bone))

/** A slow pulse over [content]. */
@Composable
private fun Pulse(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val alpha by rememberInfiniteTransition(label = "skeleton").animateFloat(1f, 0.5f,
        infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "skeleton")
    Column(modifier.fillMaxWidth().graphicsLayer { this.alpha = alpha }) { content() }
}

@Composable
private fun Rows(count: Int, cover: Dp?, round: Boolean = false) {
    repeat(count) { i ->
        Row(Modifier.padding(horizontal = 16.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
            if (cover != null) { Block(Modifier.size(cover), if (round) CircleShape else RoundedCornerShape(4.dp)); Spacer(Modifier.width(12.dp)) }
            Column(Modifier.height(44.dp), verticalArrangement = Arrangement.Center) {
                // Not all of one length, as real titles are.
                Block(Modifier.width((150 + (i * 47) % 90).dp).height(13.dp))
                Spacer(Modifier.height(9.dp))
                Block(Modifier.width((80 + (i * 31) % 60).dp).height(11.dp))
            }
        }
    }
}

/** A list of songs, playlists or albums. */
@Composable
internal fun SkeletonRows(count: Int = 8, cover: Dp? = 50.dp) = Pulse { Rows(count, cover) }

/** Tiles or covers two by two. */
@Composable
internal fun SkeletonGrid(rows: Int = 4, tile: Dp? = null) = Pulse(Modifier.padding(horizontal = 16.dp)) {
    repeat(rows) {
        Row(Modifier.padding(vertical = 7.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            repeat(2) {
                if (tile != null) Block(Modifier.weight(1f).height(tile))
                else Column(Modifier.weight(1f)) {
                    Block(Modifier.fillMaxWidth().aspectRatio(1f))
                    Block(Modifier.padding(top = 10.dp).width(110.dp).height(12.dp))
                }
            }
        }
    }
}

/** An album or a playlist: the cover, the name, the buttons, the songs. */
@Composable
internal fun SkeletonCollection(rowCover: Dp?) = Pulse(Modifier.statusBarsPadding()) {
    Box(Modifier.fillMaxWidth().padding(top = 56.dp), contentAlignment = Alignment.Center) { Block(Modifier.size(240.dp)) }
    Column(Modifier.padding(horizontal = 16.dp)) {
        Block(Modifier.padding(top = 22.dp).width(210.dp).height(22.dp))
        Block(Modifier.padding(top = 14.dp).width(130.dp).height(13.dp))
        Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            repeat(3) { Block(Modifier.padding(end = 16.dp).size(26.dp), CircleShape) }
            Spacer(Modifier.weight(1f))
            Block(Modifier.size(56.dp), CircleShape)
        }
    }
    Rows(6, rowCover)
}

/** An artist: the picture across the top, the name, the buttons, the songs. */
@Composable
internal fun SkeletonArtist() = Pulse {
    Box(Modifier.fillMaxWidth().height(340.dp).background(Color(0xFF1C1C1C)), contentAlignment = Alignment.BottomStart) {
        Block(Modifier.padding(start = 16.dp, bottom = 24.dp).width(220.dp).height(34.dp))
    }
    Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Block(Modifier.width(96.dp).height(34.dp), RoundedCornerShape(50))
        Spacer(Modifier.weight(1f))
        Block(Modifier.size(56.dp), CircleShape)
    }
    Rows(5, 50.dp)
}

/** Home under its chips: the shortcuts, then shelves. */
@Composable
internal fun SkeletonHome() = Pulse {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        repeat(4) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { repeat(2) { Block(Modifier.weight(1f).height(56.dp)) } }
        }
    }
    repeat(2) {
        Block(Modifier.padding(start = 16.dp, top = 24.dp, bottom = 14.dp).width(180.dp).height(20.dp))
        Row(Modifier.fillMaxWidth().clipToBounds().padding(start = 16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            repeat(2) { Column { Block(Modifier.size(150.dp)); Block(Modifier.padding(top = 10.dp).width(100.dp).height(12.dp)) } }
            Block(Modifier.weight(1f).height(150.dp))
        }
    }
}
