/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.jellyfin

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import com.music.spotui.jellyfin.ui.CollapseState
import com.music.spotui.jellyfin.ui.CollapsingPage
import com.music.spotui.jellyfin.ui.CollectionHeader
import com.music.spotui.jellyfin.ui.SkeletonArtist
import com.music.spotui.jellyfin.ui.SkeletonCollection
import com.music.spotui.jellyfin.ui.SkeletonHome
import com.music.spotui.jellyfin.ui.TrackRow
import com.music.spotui.jellyfin.ui.rememberCollapse
import com.music.spotui.ui.components.SwipeToAdd
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The Jellyfin pages with made-up data and no server: the header folding into its bar, the loading
 * shapes, the swipe to the queue, and downloads kept in step. Images: app/build/outputs/roborazzi/jf-*.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h914dp-xhdpi", application = Application::class)
class JellyfinPagesTest {
    @get:Rule val rule = createComposeRule()

    private fun track(id: String) = JellyfinTrack(id, "Song $id", "Some Artist", "Album", "al", 180_000, 1001, "", "")

    @Before fun app() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        com.music.spotui.di.Graph::class.java.getDeclaredField("app").apply { isAccessible = true }.set(com.music.spotui.di.Graph, app)
        JellyfinPref.init(app)
        JellyfinPref.signedIn(app, "http://127.0.0.1:1", "user-a", "A", "t")
    }

    private fun shoot(name: String) = rule.onRoot().captureRoboImage("build/outputs/roborazzi/jf-$name.png")

    @Test fun headerFoldsAndPlayStaysAtTheBar() {
        lateinit var fold: CollapseState
        var played = 0; var rowPlayed = 0
        rule.setContent {
            val nav = rememberNavController()
            fold = rememberCollapse()
            val tint = Color(0xFF7A2E2E)
            CollapsingPage(fold, nav, "An Album Name", tint, "jellyfin:album:x", { played++ }) {
                LazyColumn(Modifier.fillMaxSize(), fold.list) {
                    item {
                        CollectionHeader(fold, "jellyfin:album:x", cover = { Box(Modifier.size(240.dp).background(Color(0xFFB0A060))) }, tint = tint,
                            title = "An Album Name", lines = { Text("Some Artist", color = Color.White) }, actions = {}, onPlay = { played++ }, onShuffle = {})
                    }
                    items(30) { TrackRow(track("$it"), nav) { rowPlayed++ } }
                }
            }
        }
        for (dp in listOf(0, 270, 285, 330, 900)) {
            rule.runOnIdle { runBlocking { fold.list.scrollToItem(0, (dp * 2)) } }
            rule.waitForIdle()
            shoot("fold-$dp")
        }
        assertTrue(fold.pinned)
        // The button at the bar's edge plays the list; the bar itself lets no tap through to a row.
        rule.onRoot().performTouchInput { down(Offset(width - 88f, fold.barPx)); up() }
        rule.waitForIdle()
        assertEquals(1, played)
        rule.onRoot().performTouchInput { down(Offset(width / 2f, fold.barPx - 20f)); up() }
        rule.waitForIdle()
        assertEquals(0, rowPlayed)
        rule.runOnIdle { runBlocking { fold.list.scrollToItem(0) } }
        rule.waitForIdle()
        assertFalse(fold.pinned)
    }

    @Test fun skeletonsDraw() {
        rule.mainClock.autoAdvance = false
        val which = androidx.compose.runtime.mutableIntStateOf(0)
        rule.setContent {
            Box(Modifier.fillMaxSize().background(Color(0xFF121212))) {
                when (which.intValue) { 0 -> SkeletonCollection(50.dp); 1 -> SkeletonArtist(); else -> SkeletonHome() }
            }
        }
        for (i in 0..2) { which.intValue = i; rule.mainClock.advanceTimeBy(100); shoot("skeleton-$i") }
    }

    @Test fun swipeRightQueuesOnce() {
        var added = 0
        rule.setContent { SwipeToAdd("k", true, { added++ }, bothWays = false) { Box(Modifier.fillMaxSize()) { Text("row") } } }
        rule.onRoot().performTouchInput { swipe(Offset(100f, 200f), Offset(600f, 200f), 300) }
        rule.waitForIdle(); assertEquals(1, added)
        rule.onRoot().performTouchInput { swipe(Offset(600f, 200f), Offset(100f, 200f), 300) }
        rule.waitForIdle(); assertEquals(1, added)
        rule.onRoot().performTouchInput { swipe(Offset(100f, 200f), Offset(180f, 200f), 300) }
        rule.waitForIdle(); assertEquals(1, added)
    }

    @Test fun downloadsFollowTheServer() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        JellyfinPref.signedIn(app, "http://127.0.0.1:1", "user-a", "A", "t")
        val dl = JellyfinDownloads
        fun ids() = dl.collections().firstOrNull { it.key == "playlist:p" }?.trackIds
        dl.sync("playlist:p", "P", "", listOf(track("1")))
        assertEquals("not downloaded: a sync adds nothing", null, ids())
        dl.download("playlist:p", "P", "", listOf(track("1"), track("2")))
        dl.sync("playlist:p", "P", "", listOf(track("2"), track("3")))
        assertEquals(listOf("2", "3"), ids())
        assertEquals("a song taken out goes", null, dl.track("1"))
        dl.sync("playlist:p", "P", "", emptyList())
        assertEquals("an empty answer deletes nothing", listOf("2", "3"), ids())
        // Another user's downloads are their own.
        JellyfinPref.signedIn(app, "http://127.0.0.1:1", "user-b", "B", "t")
        assertEquals(null, ids())
        JellyfinPref.signedIn(app, "http://127.0.0.1:1", "user-a", "A", "t")
        assertEquals(listOf("2", "3"), ids())
    }
}
