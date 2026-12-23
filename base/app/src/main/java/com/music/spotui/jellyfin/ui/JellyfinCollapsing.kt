package com.music.spotui.jellyfin.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import app.myspoti.engine.R
import com.music.spotui.di.Graph
import com.music.spotui.di.LocalPlayer
import com.music.spotui.di.SongPlayer
import com.music.spotui.ui.components.pressable
import com.music.spotui.ui.theme.AppBackground
import kotlin.math.roundToInt

private val BarHeight = 56.dp
private val PlaySize = 56.dp

/**
 * How far a page's header has scrolled under its top bar. The header is the first item of [list];
 * it says where its title ends and where its play button is ([collapsingHeader], [titleAnchor],
 * [CollapsingPlay]).
 */
internal class CollapseState(val list: LazyListState) {
    var header: LayoutCoordinates? = null
    var titleBottom by mutableFloatStateOf(Float.MAX_VALUE)
    var playTop by mutableFloatStateOf(Float.MAX_VALUE)
    /** The header is off the screen altogether. */
    val past: Boolean get() = list.firstVisibleItemIndex > 0
    val scroll: Float get() = list.firstVisibleItemScrollOffset.toFloat()
    var barPx = 0f
    var playHalf = 0f
    /** The play button has reached the bar: the page draws it over the bar (the header's own, under it, is hidden). */
    val pinned: Boolean get() = past || playTop - scroll <= barPx
    /** Where it is drawn then: with the header until it is half over the bar's edge, where it stays. */
    val pinnedTop: Float get() = (barPx - playHalf).let { if (past) it else maxOf(it, playTop - scroll) }
    /** 0 the bar is clear, 1 it is filled with the title in it. */
    fun bar(fade: Float): Float = if (past) 1f else ((scroll - (titleBottom - barPx - fade)) / fade).coerceIn(0f, 1f)

    fun topOf(c: LayoutCoordinates): Float? = header?.takeIf { it.isAttached && c.isAttached }?.localPositionOf(c, Offset.Zero)?.y
}

@Composable
internal fun rememberCollapse(): CollapseState {
    val list = rememberLazyListState()
    val density = LocalDensity.current
    val status = WindowInsets.statusBars.getTop(density)
    return remember(list) { CollapseState(list) }.apply {
        barPx = status + with(density) { BarHeight.toPx() }
        playHalf = with(density) { PlaySize.toPx() } / 2
    }
}

/** On the header's root (a parent is placed before its children, which measure against it). */
internal fun Modifier.collapsingHeader(s: CollapseState) = onPlaced { s.header = it }

/** On the header's title: the bar takes the name over as it goes under it. */
internal fun Modifier.titleAnchor(s: CollapseState) = onPlaced { c -> s.topOf(c)?.let { s.titleBottom = it + c.size.height } }

/** A cover that stays in place and shrinks as the page scrolls, then fades. */
internal fun Modifier.shrinking(s: CollapseState) = graphicsLayer {
    val gone = if (s.past) 1f else (s.scroll / size.height).coerceIn(0f, 1f)
    val scale = (1f - gone).coerceAtLeast(0.4f)
    scaleX = scale; scaleY = scale
    transformOrigin = TransformOrigin(0.5f, 1f)
    alpha = 1f - ((gone - 0.4f) / 0.35f).coerceIn(0f, 1f)
}

/** A picture filling the top: it goes up at half the page's speed (clip its parent). */
internal fun Modifier.parallax(s: CollapseState) = graphicsLayer { if (!s.past) translationY = s.scroll / 2 }

/** The play button in the header's row: hidden once [CollapsingPage] holds one at the bar. */
@Composable
internal fun CollapsingPlay(s: CollapseState, uri: String, onPlay: () -> Unit) {
    Box(Modifier.onPlaced { c -> s.topOf(c)?.let { s.playTop = it } }.graphicsLayer { alpha = if (s.pinned) 0f else 1f }) {
        ContextPlay(uri, onPlay)
    }
}

/**
 * A page whose header folds into a bar, as the official album, playlist and artist pages: the bar
 * fills with the page's colour and its name once the header's title is under it, and the play
 * button stops half over the bar's edge.
 */
@Composable
internal fun CollapsingPage(
    s: CollapseState, nav: NavController, title: String, tint: Color, uri: String, onPlay: () -> Unit,
    trailing: @Composable BoxScope.() -> Unit = {}, content: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    val fade = with(density) { 28.dp.toPx() }
    val pinned by remember(s) { derivedStateOf { s.pinned } }
    val filled by remember(s, fade) { derivedStateOf { s.bar(fade) > 0.5f } }
    val barColor = lerp(tint, Color.Black, 0.45f)
    Box(Modifier.fillMaxSize().background(AppBackground)) {
        content()
        Box(
            Modifier.fillMaxWidth().graphicsLayer { alpha = s.bar(fade) }.background(barColor)
                // Filled, it takes the touches: a row under it does not play.
                .then(if (filled) Modifier.pointerInput(Unit) {} else Modifier)
                .statusBarsPadding().height(BarHeight),
        ) {
            Text(title, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                // Once the bar hides the header's own title: never the two at once.
                modifier = Modifier.align(Alignment.CenterStart).padding(start = 60.dp, end = 88.dp)
                    .graphicsLayer { alpha = ((s.bar(fade) - 0.7f) / 0.3f).coerceIn(0f, 1f) })
        }
        if (pinned) Box(Modifier.align(Alignment.TopEnd).offset { IntOffset(0, s.pinnedTop.roundToInt()) }.padding(end = 16.dp)) {
            ContextPlay(uri, onPlay)
        }
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.statusBarsPadding().padding(start = 12.dp, top = 8.dp).size(40.dp).pressable { nav.navigateUp() }
                .drawBehind { drawCircle(Color.Black.copy(alpha = 0.35f * (1f - s.bar(fade)))) },
        ) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.accessibility_navigate_back), tint = Color.White) }
        trailing()
    }
}

// ── The play and shuffle buttons of a page, which know what plays ──

/** The player's list is the one of [uri] (playing or paused). */
@Composable
private fun isCurrent(uri: String): Boolean = LocalPlayer.active.value && uri.isNotBlank() && SongPlayer.nowPlaying.value.contextUri == uri

/** The green button of a page: pause while its list plays, resume when paused, else [onPlay] starts it. */
@Composable
internal fun ContextPlay(uri: String, onPlay: () -> Unit) {
    val playing = isCurrent(uri) && Graph.currentSongState.playingState.value
    PlayCircle(PlaySize, playing) {
        val current = LocalPlayer.active.value && uri.isNotBlank() && LocalPlayer.contextUri == uri
        // A list played to its end has nothing to resume: it starts again.
        val length = LocalPlayer.current()?.durationMs ?: 0L
        val ended = !LocalPlayer.isPlaying() && !LocalPlayer.hasNext() && length > 0 && LocalPlayer.position() >= length - 1_000
        when {
            !current || ended -> onPlay()
            LocalPlayer.isPlaying() -> SongPlayer.pause()
            else -> SongPlayer.play()
        }
    }
}

/** Shuffle: green while the page's list plays shuffled (a tap turns it on or off), else [onStart] plays it shuffled. */
@Composable
internal fun ContextShuffle(uri: String, onStart: () -> Unit) {
    val current = isCurrent(uri)
    ShuffleButton(on = current && LocalPlayer.shuffled) {
        if (LocalPlayer.active.value && LocalPlayer.contextUri == uri) {
            val on = !LocalPlayer.shuffled
            SongPlayer.setShuffle(on); Graph.currentSongState.shuffle.value = on
        } else onStart()
    }
}
