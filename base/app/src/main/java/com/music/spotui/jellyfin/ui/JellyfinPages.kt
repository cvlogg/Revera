package com.music.spotui.jellyfin.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.AddCircleOutline
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import app.myspoti.engine.R
import com.music.spotui.jellyfin.JellyfinAlbum
import com.music.spotui.jellyfin.JellyfinApi
import com.music.spotui.jellyfin.JellyfinArtist
import com.music.spotui.jellyfin.JellyfinPlayback
import com.music.spotui.jellyfin.JellyfinTrack
import com.music.spotui.ui.components.pressable
import com.music.spotui.ui.theme.AppAccent
import com.music.spotui.ui.theme.AppBackground
import com.music.spotui.ui.theme.AppMuted
import com.music.spotui.ui.theme.AppText
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/** The colour a cover gives, for a page's gradient (grey until it is read). */
@Composable
internal fun coverTint(url: String): Color {
    val context = LocalContext.current
    var tint by remember(url) { mutableStateOf(com.music.spotui.di.Palette.cachedFirst(url) ?: Color(0xFF404040)) }
    LaunchedEffect(url) { if (url.isNotBlank()) com.music.spotui.di.Palette().extractFirstColorFromImageUrl(context, url) { tint = it } }
    return tint
}

/** A list page's top: the cover on its colour, the name, the lines under it, then the actions row. */
@Composable
internal fun CollectionHeader(
    fold: CollapseState, uri: String,
    cover: @Composable () -> Unit, tint: Color, title: String, lines: @Composable () -> Unit,
    actions: @Composable () -> Unit, onPlay: () -> Unit, onShuffle: () -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().collapsingHeader(fold).background(Brush.verticalGradient(listOf(tint, AppBackground)))
            .statusBarsPadding().padding(horizontal = 16.dp),
    ) {
        Spacer(Modifier.height(56.dp))
        Box(Modifier.align(Alignment.CenterHorizontally).shrinking(fold)) { cover() }
        Text(title, color = AppText, fontSize = 24.sp, fontWeight = FontWeight.Bold, maxLines = 3, overflow = TextOverflow.Ellipsis,
            lineHeight = 28.sp, modifier = Modifier.padding(top = 18.dp).titleAnchor(fold))
        lines()
        Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            actions()
            Spacer(Modifier.weight(1f))
            ContextShuffle(uri, onShuffle)
            Spacer(Modifier.width(20.dp))
            CollapsingPlay(fold, uri, onPlay)
        }
    }
}

@Composable
private fun ActionIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, tint: Color = AppMuted, onClick: () -> Unit) {
    Box(Modifier.size(44.dp).pressable(0.9f, onClick = onClick), contentAlignment = Alignment.CenterStart) {
        Icon(icon, label, tint = tint, modifier = Modifier.size(28.dp))
    }
}

private class AlbumPage(val album: JellyfinAlbum, val tracks: List<JellyfinTrack>, val artist: JellyfinArtist?,
    val more: List<JellyfinAlbum> = emptyList(), val similar: List<JellyfinAlbum> = emptyList())

/** "May 10, 1994" (the phone's language and form), else the year; null when unknown. */
internal fun releaseDateText(date: String, year: Int): String? {
    val parsed = runCatching { java.time.LocalDate.parse(date.take(10)) }.getOrNull()
    if (parsed != null) return parsed.format(java.time.format.DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.LONG))
    return year.takeIf { it > 0 }?.toString()
}

/** An album: its cover, name, artist (to their page), year, like, queue, shuffle, play, and its songs. */
@Composable
fun JellyfinAlbumScreen(nav: NavController, id: String) {
    LaunchedEffect(id) { com.music.spotui.jellyfin.LibraryStore.opened("album:$id") }
    val scope = rememberCoroutineScope()
    val app = com.music.spotui.di.Graph.app
    val page = load(id) {
        coroutineScope {
            val album = async { runCatching { JellyfinApi.album(id) } }
            val tracks = async { runCatching { JellyfinApi.albumTracks(id) } }
            val found = album.await().getOrNull()
            // Offline: a downloaded album from what was kept of it.
            if (found == null && com.music.spotui.jellyfin.JellyfinDownloads.isCollection("album:$id")) {
                val kept = com.music.spotui.jellyfin.JellyfinDownloads.tracksOf("album:$id")
                val first = kept.firstOrNull()
                return@coroutineScope AlbumPage(JellyfinAlbum(id, first?.album.orEmpty(), first?.artist.orEmpty(), 0, first?.imageTag.orEmpty(),
                    artistId = first?.artistId.orEmpty()), kept, null)
            }
            val a = found ?: throw (album.await().exceptionOrNull() ?: java.io.IOException("No album"))
            val albumTracks = tracks.await().getOrThrow()
            val artist = a.artistId.takeIf { it.isNotBlank() }?.let { runCatching { JellyfinApi.artist(it) }.getOrNull() }
            val more = a.artistId.takeIf { it.isNotBlank() }?.let { aid ->
                async { runCatching { JellyfinApi.artistAlbums(aid) }.getOrDefault(emptyList()).filter { it.id != id }.take(12) }
            }
            val similar = async { runCatching { JellyfinApi.similarAlbums(id) }.getOrDefault(emptyList()) }
            // A downloaded album stays in step with the server's.
            if (com.music.spotui.jellyfin.JellyfinDownloads.isCollection("album:$id"))
                com.music.spotui.jellyfin.JellyfinDownloads.sync("album:$id", a.name, a.artist, albumTracks)
            AlbumPage(a, albumTracks, artist, more?.await().orEmpty(), similar.await())
        }
    }
    Box(Modifier.fillMaxSize().background(AppBackground)) {
        val p = page.value
        if (p == null) BackButton(nav)
        when {
            p == null && page.failed -> Column(Modifier.statusBarsPadding().padding(top = 64.dp)) { Problem() }
            p == null -> SkeletonCollection(rowCover = null)
            else -> {
                val a = p.album
                val cover = albumCover(a, 600)
                var liked by remember(a.id) { mutableStateOf(a.favorite) }
                var addingAll by remember { mutableStateOf(false) }
                var albumMenu by remember { mutableStateOf(false) }
                if (addingAll) AddToPlaylistSheet(p.tracks) { addingAll = false }
                if (albumMenu) AlbumMenu(a, nav) { albumMenu = false }
                val fold = rememberCollapse()
                val from = JellyfinPlayback.From.album(a)
                val tint = coverTint(cover)
                val play = { JellyfinPlayback.play(p.tracks, 0, from) }
                CollapsingPage(fold, nav, a.name, tint, from.uri, play) { LazyColumn(Modifier.fillMaxSize(), fold.list, contentPadding = PaddingValues(bottom = com.music.spotui.ui.components.bottomBarsSpace())) {
                    item(key = "head") {
                        CollectionHeader(fold, from.uri,
                            cover = { Cover(cover, 240.dp) }, tint = tint, title = a.name,
                            lines = {
                                if (a.artist.isNotBlank()) Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(top = 10.dp).pressable(0.97f) { JellyfinRoutes.artist(nav, a.artistId) },
                                ) {
                                    p.artist?.let { Cover(artistImage(it, 100), 24.dp, CircleShape); Spacer(Modifier.width(8.dp)) }
                                    Text(a.artist, color = AppText, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                Text(listOf(stringResource(R.string.jellyfin_album), a.year.takeIf { it > 0 }?.toString().orEmpty())
                                    .filter { it.isNotBlank() }.joinToString(" • "), color = AppMuted, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
                            },
                            actions = {
                                ActionIcon(if (liked) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                                    stringResource(if (liked) R.string.jellyfin_unlike else R.string.jellyfin_like), if (liked) AppAccent else AppMuted) {
                                    val on = !liked; liked = on
                                    scope.launch { runCatching { JellyfinApi.setFavorite(a.id, on) }.onFailure { liked = !on } }
                                }
                                ActionIcon(Icons.Filled.AddCircleOutline, stringResource(R.string.jellyfin_add_to_playlist)) { addingAll = true }
                                DownloadButton("album:${a.id}", a.name, a.artist, p.tracks)
                                ActionIcon(Icons.Filled.MoreVert, stringResource(R.string.jellyfin_more)) { albumMenu = true }
                            },
                            onPlay = play,
                            onShuffle = { if (p.tracks.isNotEmpty()) JellyfinPlayback.play(p.tracks, p.tracks.indices.random(), from, shuffle = true) },
                        )
                    }
                    // Disc headers when the songs span several discs ("Disc 1", "Disc 2"), as the official page.
                    val discs = p.tracks.map { (it.trackNo / 1000).coerceAtLeast(1) }.distinct()
                    p.tracks.forEachIndexed { i, t ->
                        val disc = (t.trackNo / 1000).coerceAtLeast(1)
                        if (discs.size > 1 && (i == 0 || (p.tracks[i - 1].trackNo / 1000).coerceAtLeast(1) != disc)) item(key = "disc$disc") {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 6.dp)) {
                                Icon(MenuIcons.album, null, tint = AppMuted, modifier = Modifier.size(20.dp))
                                Text(stringResource(R.string.jellyfin_disc, disc), color = AppMuted, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(start = 10.dp))
                            }
                        }
                        item(key = t.id + "#" + i) {
                            TrackRow(t, nav, showCover = false) { JellyfinPlayback.play(p.tracks, i, from) }
                        }
                    }
                    if (p.tracks.isNotEmpty()) item(key = "foot") {
                        val minutes = p.tracks.sumOf { it.durationMs } / 60_000
                        Column(Modifier.padding(16.dp)) {
                            releaseDateText(a.releaseDate, a.year)?.let { Text(it, color = AppText, fontSize = 14.sp) }
                            Text(listOf(LocalContext.current.resources.getQuantityString(R.plurals.jellyfin_songs_plural, p.tracks.size, p.tracks.size),
                                if (minutes >= 60) stringResource(R.string.jellyfin_hours_minutes, minutes / 60, minutes % 60) else stringResource(R.string.jellyfin_minutes, minutes))
                                .joinToString(" • "), color = AppMuted, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
                        }
                    }
                    if (p.more.isNotEmpty()) {
                        item(key = "more-title") { SectionTitle(stringResource(R.string.jellyfin_more_by, a.artist)) { JellyfinRoutes.artist(nav, a.artistId) } }
                        item(key = "more") { AlbumShelf(p.more, nav) { al -> al.year.takeIf { it > 0 }?.toString().orEmpty() } }
                    }
                    if (p.similar.isNotEmpty()) {
                        item(key = "similar-title") { SectionTitle(stringResource(R.string.jellyfin_you_might_like)) }
                        item(key = "similar") { AlbumShelf(p.similar, nav) }
                    }
                } }
            }
        }
    }
}

/** A page of songs under a header: Liked Songs, a playlist, the most played. */
@Composable
internal fun TrackListPage(nav: NavController, title: String, page: Loaded<List<JellyfinTrack>>, from: JellyfinPlayback.From, cover: @Composable () -> Unit, coverUrl: String = "",
    /** The collection's download key ("liked"): its download button. */
    downloadKey: String? = null) {
    val tracks = page.value
    val fold = rememberCollapse()
    val tint = if (coverUrl.isNotBlank()) coverTint(coverUrl) else Color(0xFF3B2A6B)
    val play: () -> Unit = { tracks?.let { JellyfinPlayback.play(it, 0, from) } }
    CollapsingPage(fold, nav, title, tint, from.uri, play) {
        LazyColumn(Modifier.fillMaxSize(), fold.list, contentPadding = PaddingValues(bottom = com.music.spotui.ui.components.bottomBarsSpace())) {
            item(key = "head") {
                CollectionHeader(fold, from.uri,
                    cover = cover, tint = tint, title = title,
                    lines = {
                        tracks?.let {
                            Text(LocalContext.current.resources.getQuantityString(R.plurals.jellyfin_songs_plural, it.size, it.size),
                                color = AppMuted, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
                        }
                    },
                    actions = { if (downloadKey != null) DownloadButton(downloadKey, title, "", tracks) },
                    onPlay = play,
                    onShuffle = { tracks?.takeIf { it.isNotEmpty() }?.let { JellyfinPlayback.play(it, it.indices.random(), from, shuffle = true) } },
                )
            }
            when {
                tracks == null && page.failed -> item { Problem() }
                tracks == null -> item { SkeletonRows() }
                tracks.isEmpty() -> item { Problem(stringResource(R.string.jellyfin_nothing_here)) }
                else -> items(tracks.size, key = { tracks[it].id + "#" + it }) { i ->
                    TrackRow(tracks[i], nav) { JellyfinPlayback.play(tracks, i, from) }
                }
            }
        }
    }
}

/** A genre: its colour and name, a shuffle of its songs, and its albums. */
@Composable
fun JellyfinGenreScreen(nav: NavController, id: String, name: String) {
    val scope = rememberCoroutineScope()
    // Every server genre naming it, read from the whole genre list: the tile it was opened from
    // may know only those of a sample (an album tagged "Crust Punk, Sludge Metal" was left out).
    var ids by remember(id) { mutableStateOf(id) }
    val page = load(id, name) {
        ids = runCatching { JellyfinApi.genreIdsNamed(name) }.getOrDefault("").ifBlank { id }
        JellyfinApi.albumsBy("SortName", 500, genreId = ids)
    }
    val shuffle: () -> Unit = {
        scope.launch { runCatching { JellyfinApi.randomTracks(com.music.spotui.jellyfin.JellyfinPref.libraryId, genreId = ids) }
            .getOrNull()?.takeIf { it.isNotEmpty() }?.let { JellyfinPlayback.play(it, 0, JellyfinPlayback.From.genre(id, name)) } }
    }
    AlbumGridPage(nav, name, tileColor(name), page, uri = JellyfinPlayback.From.genre(id, name).uri, onPlay = shuffle)
}

/** A page of albums two by two under a coloured header (a genre, a decade, a whole list). */
@Composable
internal fun AlbumGridPage(nav: NavController, title: String, color: Color, page: Loaded<List<JellyfinAlbum>>, uri: String = "", onPlay: (() -> Unit)? = null) {
    Box(Modifier.fillMaxSize().background(AppBackground)) {
        val albums = page.value
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = com.music.spotui.ui.components.bottomBarsSpace())) {
            item(key = "head") { ColorHeader(title, color, uri, onPlay) }
            when {
                albums == null && page.failed -> item { Problem() }
                albums == null -> item { SkeletonGrid() }
                albums.isEmpty() -> item { Problem(stringResource(R.string.jellyfin_nothing_here)) }
                else -> items((albums.size + 1) / 2, key = { "row$it" }) { r ->
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                        for (a in albums.drop(r * 2).take(2)) {
                            Box(Modifier.weight(1f)) {
                                androidx.compose.foundation.layout.BoxWithConstraints {
                                    var menu by remember { mutableStateOf(false) }
                                    if (menu) AlbumMenu(a, nav) { menu = false }
                                    CoverCard(albumCover(a), a.name, a.artist, maxWidth - 7.dp, onLongClick = { menu = true }) { JellyfinRoutes.album(nav, a.id) }
                                }
                            }
                        }
                        if (albums.drop(r * 2).size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
        BackButton(nav)
    }
}

/** A coloured header with a big title, and a play button when the page has one. */
@Composable
internal fun ColorHeader(title: String, color: Color, uri: String = "", onPlay: (() -> Unit)? = null) {
    Column(Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(color, AppBackground))).statusBarsPadding()
        .padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(72.dp))
        Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.padding(bottom = 16.dp)) {
            Text(title, color = Color.White, fontSize = 34.sp, fontWeight = FontWeight.ExtraBold, lineHeight = 38.sp,
                letterSpacing = (-0.6).sp, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            if (onPlay != null) ContextPlay(uri, onPlay)
        }
    }
}
