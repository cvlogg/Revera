package com.music.spotui.jellyfin.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.navigation.NavController
import app.myspoti.engine.R
import com.music.spotui.jellyfin.JellyfinAlbum
import com.music.spotui.jellyfin.JellyfinApi
import com.music.spotui.jellyfin.JellyfinArtist
import com.music.spotui.jellyfin.JellyfinPlayback
import com.music.spotui.jellyfin.JellyfinPlaylist
import com.music.spotui.jellyfin.JellyfinPref
import com.music.spotui.jellyfin.LibraryFolder
import com.music.spotui.jellyfin.LibraryPins
import com.music.spotui.jellyfin.LibraryStore
import com.music.spotui.jellyfin.LocalProfile
import com.music.spotui.ui.components.pressable
import com.music.spotui.ui.navigation.TabReselect
import com.music.spotui.ui.theme.AppAccent
import com.music.spotui.ui.theme.AppBackground
import com.music.spotui.ui.theme.AppMuted
import com.music.spotui.ui.theme.AppText
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

private enum class LibChip { PLAYLISTS, ALBUMS, ARTISTS, DOWNLOADED }

private class Shelf(val playlists: List<JellyfinPlaylist>, val artists: List<JellyfinArtist>, val albums: List<JellyfinAlbum>,
    /** Read from the downloads (the Downloaded chip, or no connection). */
    val downloaded: Boolean = false)

/** The downloaded playlists and albums, as kept on the phone (readable offline). */
private fun downloadedShelf(): Shelf {
    val c = com.music.spotui.jellyfin.JellyfinDownloads.collections()
    val dl = com.music.spotui.jellyfin.JellyfinDownloads
    return Shelf(
        c.filter { it.key.startsWith("playlist:") }.map { JellyfinPlaylist(it.key.removePrefix("playlist:"), it.name, "", it.trackIds.size) },
        emptyList(),
        c.filter { it.key.startsWith("album:") }.map { col ->
            val first = dl.track(col.coverTrackId)
            JellyfinAlbum(col.key.removePrefix("album:"), col.name, col.subtitle, 0, first?.imageTag.orEmpty(), artistId = first?.artistId.orEmpty())
        },
        downloaded = true,
    )
}

/** One row (or card) of Your Library: a playlist, album, artist or folder. */
private class Entry(
    val key: String, val name: String, val subtitle: String, val creator: String, val created: Long,
    val playlist: JellyfinPlaylist? = null, val album: JellyfinAlbum? = null, val artist: JellyfinArtist? = null,
    val folder: LibraryFolder? = null,
)

private fun epoch(iso: String): Long = runCatching { java.time.Instant.parse(iso).toEpochMilli() }
    .recoverCatching { java.time.OffsetDateTime.parse(iso).toInstant().toEpochMilli() }.getOrDefault(0L)

/** The sorts of the official library: Recents, Recently added, Alphabetical, Creator. */
private val Sorts = listOf("recents" to R.string.jellyfin_sort_recents, "added" to R.string.jellyfin_sort_added,
    "alpha" to R.string.jellyfin_sort_alpha, "creator" to R.string.jellyfin_sort_creator)

/**
 * Your Library, as the official one: Liked Songs on top, the pinned items, then playlists,
 * folders, artists followed and albums saved in the chosen sort (Recents, Recently added,
 * Alphabetical, Creator), as a list or a grid; the chips narrow it, the magnifier finds in it, the
 * + makes a playlist or a folder, and holding an item opens its menu (pin, folder, edit…).
 */
@Composable
fun JellyfinLibraryScreen(nav: NavController) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var chip by rememberSaveable { mutableStateOf<LibChip?>(null) }
    var refresh by rememberSaveable { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refresh++ }
    val list = rememberLazyListState()
    LaunchedEffect(Unit) { TabReselect.library.collect { list.animateScrollToItem(0) } }
    val lib = JellyfinPref.libraryId
    var creating by remember { mutableStateOf(false) }
    var newPlaylist by remember { mutableStateOf(false) }
    var newFolder by remember { mutableStateOf(false) }
    var sorting by remember { mutableStateOf(false) }
    var finding by rememberSaveable { mutableStateOf(false) }
    var find by rememberSaveable { mutableStateOf("") }
    if (newPlaylist) NewPlaylistDialog(onDismiss = { newPlaylist = false }) { id, name -> newPlaylist = false; JellyfinRoutes.playlist(nav, id, name) }
    if (newFolder) NameDialog(stringResource(R.string.jellyfin_name_your_folder), stringResource(R.string.jellyfin_new_folder),
        stringResource(R.string.jellyfin_create), onDismiss = { newFolder = false }) { name -> newFolder = false; LibraryStore.createFolder(name) }
    if (creating) CreateSheet(onDismiss = { creating = false }, onPlaylist = { newPlaylist = true }, onFolder = { newFolder = true })
    if (sorting) LibrarySortSheet(onDismiss = { sorting = false })

    val shelf = load(chip, refresh, lib, PlaylistChanges.version, if (chip == LibChip.DOWNLOADED) com.music.spotui.jellyfin.JellyfinDownloads.version else 0) {
        coroutineScope {
            when (chip) {
                LibChip.DOWNLOADED -> downloadedShelf()
                LibChip.PLAYLISTS -> Shelf(JellyfinApi.playlists(), emptyList(), emptyList())
                LibChip.ARTISTS -> Shelf(emptyList(), JellyfinApi.artists(limit = 1000), emptyList())
                LibChip.ALBUMS -> Shelf(emptyList(), emptyList(), JellyfinApi.albums(lib).first)
                null -> try { coroutineScope {
                    val pl = async { runCatching { JellyfinApi.playlists() }.getOrDefault(emptyList()) }
                    val ar = async { runCatching { JellyfinApi.artists(favorites = true, limit = 500) }.getOrDefault(emptyList()) }
                    val al = async { JellyfinApi.albumsBy("SortName", 500, favorites = true) }
                    val liked = al.await()
                    val artists = ar.await()
                    if (liked.isEmpty() && artists.isEmpty()) Shelf(pl.await(), emptyList(), JellyfinApi.albums(lib).first)
                    else Shelf(pl.await(), artists, liked)
                } } catch (e: java.io.IOException) {
                    // No connection: what is downloaded.
                    if (com.music.spotui.jellyfin.JellyfinDownloads.collections().isEmpty()) throw e
                    downloadedShelf()
                }
            }
        }
    }
    val owner = LocalProfile.name
    val playlistLabel = stringResource(R.string.jellyfin_playlist)
    val albumLabel = stringResource(R.string.jellyfin_album)
    val artistLabel = stringResource(R.string.jellyfin_artist)
    val folderLabel = stringResource(R.string.jellyfin_folder)
    val sort = LibraryStore.sort
    val grid = LibraryStore.grid
    val folders = LibraryStore.folders()
    val pins = LibraryPins.all()
    val recents = LibraryStore.openedAll()

    Box(Modifier.fillMaxSize().background(AppBackground)) {
        LazyColumn(state = list, modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = com.music.spotui.ui.components.bottomBarsSpace())) {
            item(key = "head") {
                Row(Modifier.fillMaxWidth().statusBarsPadding().padding(start = 16.dp, end = 8.dp, top = 20.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Avatar(34.dp) { JellyfinRoutes.list(nav, "account") }
                    Text(stringResource(R.string.jellyfin_your_library), color = AppText, fontSize = 24.sp, fontWeight = FontWeight.Bold,
                        letterSpacing = (-0.4).sp, modifier = Modifier.padding(start = 12.dp).weight(1f))
                    HeaderButton(Icons.Filled.Search, stringResource(R.string.jellyfin_search_library)) { finding = !finding; if (!finding) find = "" }
                    HeaderButton(Icons.Filled.Add, stringResource(R.string.jellyfin_create_playlist)) { creating = true }
                }
            }
            if (finding) item(key = "find") {
                FindField(find, { find = it }, stringResource(R.string.jellyfin_search_library), Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
            }
            item(key = "chips") {
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for ((c, label) in listOf(LibChip.PLAYLISTS to R.string.jellyfin_playlists, LibChip.ALBUMS to R.string.jellyfin_albums,
                        LibChip.ARTISTS to R.string.jellyfin_artists, LibChip.DOWNLOADED to R.string.jellyfin_downloaded)) {
                        Chip(stringResource(label), chip == c) { chip = if (chip == c) null else c }
                    }
                }
            }
            item(key = "sortbar") {
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.pressable(0.96f) { sorting = true }.padding(vertical = 8.dp)) {
                        Icon(Icons.Filled.SwapVert, null, tint = AppText, modifier = Modifier.size(18.dp))
                        Text(stringResource(Sorts.firstOrNull { it.first == sort }?.second ?: R.string.jellyfin_sort_recents), color = AppText,
                            fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 6.dp))
                    }
                    Spacer(Modifier.weight(1f))
                    HeaderButton(if (grid) Icons.AutoMirrored.Filled.ViewList else Icons.Filled.GridView,
                        stringResource(if (grid) R.string.jellyfin_list_view else R.string.jellyfin_grid_view), size = 20.dp) { LibraryStore.grid = !grid }
                }
            }
            val s = shelf.value
            when {
                s == null && shelf.failed -> item { Problem() }
                s == null -> item { if (grid) SkeletonGrid() else SkeletonRows(cover = 64.dp) }
                else -> {
                    val inFolders = folders.flatMap { it.playlistIds }.toSet()
                    val all = buildList {
                        if (chip == null || chip == LibChip.PLAYLISTS || s.downloaded) {
                            if (!s.downloaded) folders.forEach { f -> add(Entry("folder:" + f.id, f.name, context.resources.getQuantityString(
                                R.plurals.jellyfin_playlists_count, f.playlistIds.size, f.playlistIds.size), "", f.created, folder = f)) }
                            s.playlists.filter { chip == LibChip.PLAYLISTS || s.downloaded || it.id !in inFolders }.forEach { p ->
                                add(Entry("playlist:" + p.id, p.name, listOf(playlistLabel, owner).filter { it.isNotBlank() }.joinToString(" • "),
                                    owner, epoch(p.created), playlist = p))
                            }
                        }
                        s.artists.forEach { a -> add(Entry("artist:" + a.id, a.name, artistLabel, a.name, epoch(a.created), artist = a)) }
                        s.albums.forEach { a -> add(Entry("album:" + a.id, a.name, listOf(albumLabel, a.artist).filter { it.isNotBlank() }.joinToString(" • "),
                            a.artist, epoch(a.created), album = a)) }
                    }.filter { find.isBlank() || it.name.contains(find.trim(), true) || it.creator.contains(find.trim(), true) }
                    val sorted = when (sort) {
                        "added" -> all.sortedByDescending { it.created }
                        "alpha" -> all.sortedBy { it.name.lowercase() }
                        "creator" -> all.sortedWith(compareBy({ it.creator.lowercase() }, { it.name.lowercase() }))
                        else -> all.sortedWith(compareByDescending<Entry> { recents[it.key] ?: 0L }.thenByDescending { it.created })
                    }
                    // Pinned first, newest pin first, as the official library.
                    val pinned = sorted.filter { it.key in pins }.sortedBy { pins.indexOf(it.key) }
                    val rest = sorted.filterNot { it.key in pins }
                    val showLiked = (if (s.downloaded) com.music.spotui.jellyfin.JellyfinDownloads.isCollection("liked") else (chip == null || chip == LibChip.PLAYLISTS)) &&
                        (find.isBlank() || context.getString(R.string.jellyfin_liked_songs).contains(find.trim(), true))
                    if (grid) item(key = "grid") {
                        LibraryGrid(showLiked, pinned, rest, pins.toSet(), nav)
                    } else {
                        if (showLiked) item(key = "liked") { LikedRow(nav) }
                        items(pinned.size, key = { "pin-" + pinned[it].key }) { i -> EntryRow(pinned[i], true, nav) }
                        items(rest.size, key = { rest[it].key }) { i -> EntryRow(rest[i], false, nav) }
                    }
                    if (all.isEmpty() && !showLiked) item { Problem(stringResource(R.string.jellyfin_nothing_here)) }
                }
            }
        }
    }
}

@Composable
private fun HeaderButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, size: Dp = 28.dp, onClick: () -> Unit) {
    Box(Modifier.size(44.dp).pressable(0.9f, onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, label, tint = AppText, modifier = Modifier.size(size))
    }
}

/** Liked Songs, always first (pinned, as the official library). */
@Composable
private fun LikedRow(nav: NavController) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().pressable(0.98f) { LibraryStore.opened("liked"); JellyfinRoutes.list(nav, "liked") }
            .padding(horizontal = 16.dp, vertical = 7.dp),
    ) {
        Box(Modifier.size(64.dp).clip(RoundedCornerShape(4.dp))) { LikedArt(64.dp) }
        Column(Modifier.padding(start = 12.dp)) {
            Text(stringResource(R.string.jellyfin_liked_songs), color = AppText, fontSize = 16.sp)
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 3.dp)) {
                Icon(MenuIcons.pinFilled, null, tint = AppAccent, modifier = Modifier.size(14.dp).padding(end = 2.dp))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.jellyfin_playlist), color = AppMuted, fontSize = 13.sp)
            }
        }
    }
}

/** An entry's picture, at [size]: a playlist's cover (or a note), an album's, an artist's (round), a folder's glyph. */
@Composable
private fun EntryArt(e: Entry, size: Dp) {
    when {
        e.folder != null -> Box(Modifier.size(size).clip(RoundedCornerShape(4.dp)).background(Color(0xFF282828)), contentAlignment = Alignment.Center) {
            Icon(Icons.Outlined.Folder, null, tint = AppMuted, modifier = Modifier.size(size * 0.45f))
        }
        e.playlist != null -> (com.music.spotui.jellyfin.ArtistPictures.of(e.playlist.id) ?: downloadedArt("playlist:" + e.playlist.id) ?: playlistCoverUrl(e.playlist, 300)).let { if (it.isBlank()) EmptyPlaylistArt(size) else Cover(it, size) }
        e.artist != null -> Cover(artistImage(e.artist, 300), size, CircleShape)
        e.album != null -> Cover(downloadedArt("album:" + e.album.id) ?: albumCover(e.album, 300), size)
    }
}

/** The kept cover of a downloaded collection (shows offline), null when not downloaded. */
private fun downloadedArt(key: String): String? {
    val dl = com.music.spotui.jellyfin.JellyfinDownloads
    val c = dl.collections().firstOrNull { it.key == key } ?: return null
    return dl.track(c.coverTrackId)?.let { dl.coverUri(it) }?.toString()
}

private fun open(e: Entry, nav: NavController) {
    LibraryStore.opened(e.key)
    when {
        e.folder != null -> JellyfinRoutes.list(nav, "folder:" + e.folder.id)
        e.playlist != null -> JellyfinRoutes.playlist(nav, e.playlist.id, e.playlist.name)
        e.artist != null -> JellyfinRoutes.artist(nav, e.artist.id)
        e.album != null -> JellyfinRoutes.album(nav, e.album.id)
    }
}

/** The menu of an entry, as each kind's: an album's, an artist's, a playlist's, a folder's. */
@Composable
private fun EntryMenu(e: Entry, nav: NavController, onDismiss: () -> Unit) {
    when {
        e.album != null -> AlbumMenu(e.album, nav, pinKey = e.key, onDismiss = onDismiss)
        e.artist != null -> ArtistMenu(e.artist, onDismiss)
        e.playlist != null -> PlaylistLibraryMenu(e.playlist, nav, onDismiss)
        e.folder != null -> FolderMenu(e.folder, onDismiss)
    }
}

@Composable
private fun EntryRow(e: Entry, pinned: Boolean, nav: NavController) {
    var menu by remember { mutableStateOf(false) }
    if (menu) EntryMenu(e, nav) { menu = false }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().tapOrHold({ open(e, nav) }, { menu = true }, 0.98f).padding(horizontal = 16.dp, vertical = 7.dp),
    ) {
        EntryArt(e, 64.dp)
        Column(Modifier.padding(start = 12.dp).weight(1f)) {
            Text(e.name, color = AppText, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 3.dp)) {
                if (pinned) {
                    Icon(MenuIcons.pinFilled, null, tint = AppAccent, modifier = Modifier.size(14.dp).padding(end = 2.dp))
                    Spacer(Modifier.width(4.dp))
                }
                Text(e.subtitle, color = AppMuted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** The grid view: three cards a row (Liked Songs, the pinned, the rest). */
@Composable
private fun LibraryGrid(showLiked: Boolean, pinned: List<Entry>, rest: List<Entry>, pins: Set<String>, nav: NavController) {
    val cells: List<@Composable (Dp) -> Unit> = buildList {
        if (showLiked) add { size: Dp ->
            GridCard(size, { Box(Modifier.size(size).clip(RoundedCornerShape(4.dp))) { LikedArt(size) } },
                stringResource(R.string.jellyfin_liked_songs), stringResource(R.string.jellyfin_playlist), true, null) {
                LibraryStore.opened("liked"); JellyfinRoutes.list(nav, "liked")
            }
        }
        (pinned + rest).forEach { e ->
            add { size: Dp ->
                var menu by remember { mutableStateOf(false) }
                if (menu) EntryMenu(e, nav) { menu = false }
                GridCard(size, { EntryArt(e, size) }, e.name, e.subtitle, e.key in pins, { menu = true }) { open(e, nav) }
            }
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        val size = (maxWidth - 24.dp) / 3
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            cells.chunked(3).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { cell -> Box(Modifier.width(size)) { cell(size) } }
                }
            }
        }
    }
}

@Composable
private fun GridCard(size: Dp, art: @Composable () -> Unit, name: String, subtitle: String, pinned: Boolean,
    onLongClick: (() -> Unit)?, onClick: () -> Unit) {
    Column(Modifier.width(size).tapOrHold(onClick, onLongClick, 0.96f)) {
        art()
        Text(name, color = AppText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (pinned) { Icon(MenuIcons.pinFilled, null, tint = AppAccent, modifier = Modifier.size(11.dp)); Spacer(Modifier.width(3.dp)) }
            Text(subtitle, color = AppMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Sheets
// ---------------------------------------------------------------------------------------------

/** The +: a playlist or a folder, each with its line, as the official sheet. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun CreateSheet(onDismiss: () -> Unit, onPlaylist: () -> Unit, onFolder: () -> Unit) {
    com.music.spotui.ui.components.LookSheet(onDismissRequest = onDismiss, containerColor = MenuBackground) {
        Column(Modifier.navigationBarsPadding().padding(bottom = 12.dp)) {
            @Composable
            fun Option(icon: androidx.compose.ui.graphics.vector.ImageVector, title: Int, detail: Int, action: () -> Unit) = Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().pressable(0.98f) { onDismiss(); action() }.padding(horizontal = 16.dp, vertical = 10.dp),
            ) {
                Box(Modifier.size(56.dp).clip(CircleShape).background(Color(0xFF3E3E3E)), contentAlignment = Alignment.Center) {
                    Icon(icon, null, tint = AppText, modifier = Modifier.size(26.dp))
                }
                Column(Modifier.padding(start = 14.dp)) {
                    Text(stringResource(title), color = AppText, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Text(stringResource(detail), color = AppMuted, fontSize = 13.sp)
                }
            }
            Option(Icons.Outlined.MusicNote, R.string.jellyfin_playlist, R.string.jellyfin_playlist_detail, onPlaylist)
            Option(Icons.Outlined.Folder, R.string.jellyfin_folder, R.string.jellyfin_folder_detail, onFolder)
        }
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun LibrarySortSheet(onDismiss: () -> Unit) {
    com.music.spotui.ui.components.LookSheet(onDismissRequest = onDismiss, containerColor = MenuBackground) {
        Column(Modifier.navigationBarsPadding().padding(bottom = 12.dp)) {
            Text(stringResource(R.string.jellyfin_sort_by), color = AppText, fontSize = 17.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            for ((key, label) in Sorts) SheetItem(Icons.Filled.SwapVert, stringResource(label), selected = LibraryStore.sort == key) {
                LibraryStore.sort = key; onDismiss()
            }
        }
    }
}

/**
 * A playlist's menu in Your Library: Pin / Unpin, Move to folder (or out of one), Edit playlist,
 * Add to Queue, Delete playlist.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun PlaylistLibraryMenu(p: JellyfinPlaylist, nav: NavController, onDismiss: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val app = com.music.spotui.di.Graph.app
    var moving by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    if (moving) { FolderPicker(p, onDismiss = { moving = false; onDismiss() }); return }
    if (deleting) { DeletePlaylistDialog(p, onDismiss = { deleting = false; onDismiss() }) { deleting = false; onDismiss() }; return }
    val key = "playlist:" + p.id
    val pinned = LibraryPins.isPinned(key)
    com.music.spotui.ui.components.LookSheet(onDismissRequest = onDismiss, containerColor = MenuBackground) {
        Column(Modifier.navigationBarsPadding().padding(bottom = 8.dp)) {
            Row(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                playlistCoverUrl(p, 160).let { if (it.isBlank()) EmptyPlaylistArt(48.dp) else Cover(it, 48.dp, RoundedCornerShape(2.dp)) }
                Column(Modifier.padding(start = 13.dp)) {
                    Text(p.name, color = AppText, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(LocalProfile.name, color = AppMuted, fontSize = 14.sp, maxLines = 1, modifier = Modifier.padding(top = 3.dp))
                }
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.12f)))
            MenuRow(MenuIcons.pin, stringResource(if (pinned) R.string.jellyfin_unpin_playlist else R.string.jellyfin_pin_playlist)) {
                onDismiss(); LibraryPins.set(context, key, !pinned)
            }
            MenuRow(Icons.Outlined.Folder, stringResource(R.string.jellyfin_move_to_folder)) { moving = true }
            MenuRow(Icons.Filled.Edit, stringResource(R.string.jellyfin_edit_playlist)) { onDismiss(); JellyfinRoutes.editPlaylist(nav, p.id) }
            MenuRow(MenuIcons.addQueue, stringResource(R.string.jellyfin_add_to_queue_menu)) {
                onDismiss()
                scope.launch {
                    runCatching { JellyfinApi.playlistTracks(p.id) }.getOrNull()?.let { tracks ->
                        tracks.forEach { JellyfinPlayback.enqueue(it, next = false) }
                        android.widget.Toast.makeText(app, app.getString(R.string.jellyfin_added_to_queue, p.name), android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
            }
            MenuRow(Icons.Outlined.Delete, stringResource(R.string.jellyfin_delete_playlist)) { deleting = true }
        }
    }
}

/** "Move to folder": the folders, a new one, or out of the one it is in. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun FolderPicker(p: JellyfinPlaylist, onDismiss: () -> Unit) {
    var naming by remember { mutableStateOf(false) }
    if (naming) {
        NameDialog(stringResource(R.string.jellyfin_name_your_folder), stringResource(R.string.jellyfin_new_folder), stringResource(R.string.jellyfin_create),
            onDismiss = { naming = false }) { name -> val f = LibraryStore.createFolder(name); LibraryStore.move(p.id, f.id); onDismiss() }
        return
    }
    val current = LibraryStore.folderOf(p.id)
    com.music.spotui.ui.components.LookSheet(onDismissRequest = onDismiss, containerColor = MenuBackground) {
        Column(Modifier.navigationBarsPadding().padding(bottom = 8.dp)) {
            Text(stringResource(R.string.jellyfin_move_to_folder), color = AppText, fontSize = 17.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            MenuRow(Icons.Filled.Add, stringResource(R.string.jellyfin_new_folder)) { naming = true }
            if (current != null) MenuRow(MenuIcons.removeCircle, stringResource(R.string.jellyfin_remove_from_folder, current.name)) {
                LibraryStore.move(p.id, null); onDismiss()
            }
            LibraryStore.folders().filter { it.id != current?.id }.forEach { f ->
                MenuRow(Icons.Outlined.Folder, f.name) { LibraryStore.move(p.id, f.id); onDismiss() }
            }
        }
    }
}

/** A folder's menu: Pin / Unpin, Rename, Delete (its playlists come back to the top of the library). */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun FolderMenu(f: LibraryFolder, onDismiss: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    if (renaming) {
        NameDialog(stringResource(R.string.jellyfin_rename_folder), f.name, stringResource(R.string.jellyfin_save),
            onDismiss = { renaming = false; onDismiss() }) { name -> LibraryStore.renameFolder(f.id, name); onDismiss() }
        return
    }
    if (deleting) {
        AlertDialog(
            onDismissRequest = { deleting = false; onDismiss() },
            containerColor = Color(0xFF282828), titleContentColor = AppText, textContentColor = AppMuted,
            title = { Text(stringResource(R.string.jellyfin_delete_folder_q), fontWeight = FontWeight.Bold) },
            text = { Text(stringResource(R.string.jellyfin_delete_folder_detail, f.name)) },
            confirmButton = {
                TextButton(onClick = { LibraryStore.deleteFolder(f.id); LibraryPins.set(context, "folder:" + f.id, false); onDismiss() }) {
                    Text(stringResource(R.string.jellyfin_delete), color = AppAccent)
                }
            },
            dismissButton = { TextButton(onClick = { deleting = false; onDismiss() }) { Text(stringResource(R.string.jellyfin_cancel), color = AppText) } },
        )
        return
    }
    val key = "folder:" + f.id
    val pinned = LibraryPins.isPinned(key)
    com.music.spotui.ui.components.LookSheet(onDismissRequest = onDismiss, containerColor = MenuBackground) {
        Column(Modifier.navigationBarsPadding().padding(bottom = 8.dp)) {
            Row(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(48.dp).clip(RoundedCornerShape(2.dp)).background(Color(0xFF3E3E3E)), contentAlignment = Alignment.Center) {
                    Icon(Icons.Outlined.Folder, null, tint = AppMuted)
                }
                Text(f.name, color = AppText, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 13.dp))
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.12f)))
            MenuRow(MenuIcons.pin, stringResource(if (pinned) R.string.jellyfin_unpin_folder else R.string.jellyfin_pin_folder)) {
                onDismiss(); LibraryPins.set(context, key, !pinned)
            }
            MenuRow(Icons.Filled.Edit, stringResource(R.string.jellyfin_rename_folder)) { renaming = true }
            MenuRow(Icons.Outlined.Delete, stringResource(R.string.jellyfin_delete_folder)) { deleting = true }
        }
    }
}

/** "Give your folder a name" (or a new name): full screen, the name ready to type over, Cancel and [action]. */
@Composable
internal fun NameDialog(title: String, initial: String, action: String, onDismiss: () -> Unit, onDone: (String) -> Unit) {
    var name by remember { mutableStateOf(TextFieldValue(initial, TextRange(0, initial.length))) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Column(
            Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF5A5A5A), Color(0xFF121212))))
                .statusBarsPadding().navigationBarsPadding().imePadding().padding(horizontal = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
        ) {
            Text(title, color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            BasicTextField(
                value = name, onValueChange = { name = it }, singleLine = true,
                textStyle = TextStyle(color = Color.White, fontSize = 34.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center),
                cursorBrush = SolidColor(AppAccent), modifier = Modifier.fillMaxWidth().padding(top = 36.dp).focusRequester(focus),
            )
            Box(Modifier.fillMaxWidth().padding(top = 8.dp).height(1.dp).background(AppMuted))
            Row(Modifier.padding(top = 40.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Pill(stringResource(R.string.jellyfin_cancel), outlined = true, onClick = onDismiss)
                Pill(action, enabled = name.text.isNotBlank()) { onDone(name.text.trim()) }
            }
        }
    }
}

/** A folder of Your Library: its playlists (hold one for its menu), and the folder's own menu. */
@Composable
internal fun FolderPage(nav: NavController, id: String) {
    val folder = LibraryStore.folder(id)
    var menu by remember { mutableStateOf(false) }
    val lists = load(id, PlaylistChanges.version) { JellyfinApi.playlists() }
    Box(Modifier.fillMaxSize().background(AppBackground)) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = com.music.spotui.ui.components.bottomBarsSpace())) {
            item { ColorHeader(folder?.name.orEmpty(), Color(0xFF404040)) }
            item {
                Row(Modifier.padding(horizontal = 8.dp)) {
                    HeaderButton(androidx.compose.material.icons.Icons.Filled.MoreVert, stringResource(R.string.jellyfin_more), 24.dp) { menu = true }
                }
            }
            val shown = lists.value?.filter { folder != null && it.id in folder.playlistIds }
            when {
                folder == null -> item { Problem(stringResource(R.string.jellyfin_nothing_here)) }
                shown == null && lists.failed -> item { Problem() }
                shown == null -> item { SkeletonRows(cover = 64.dp) }
                shown.isEmpty() -> item { Problem(stringResource(R.string.jellyfin_folder_empty)) }
                else -> items(shown.size, key = { shown[it].id }) { i ->
                    val p = shown[i]
                    var plMenu by remember { mutableStateOf(false) }
                    if (plMenu) PlaylistLibraryMenu(p, nav) { plMenu = false }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().tapOrHold({ LibraryStore.opened("playlist:" + p.id); JellyfinRoutes.playlist(nav, p.id, p.name) },
                            { plMenu = true }, 0.98f).padding(horizontal = 16.dp, vertical = 7.dp),
                    ) {
                        playlistCoverUrl(p, 160).let { if (it.isBlank()) EmptyPlaylistArt(64.dp) else Cover(it, 64.dp) }
                        Column(Modifier.padding(start = 12.dp).weight(1f)) {
                            Text(p.name, color = AppText, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(stringResource(R.string.jellyfin_songs_count, p.songCount), color = AppMuted, fontSize = 13.sp, modifier = Modifier.padding(top = 3.dp))
                        }
                    }
                }
            }
        }
        BackButton(nav)
    }
    if (menu && folder != null) FolderMenu(folder) { menu = false; if (LibraryStore.folder(id) == null) nav.navigateUp() }
}
