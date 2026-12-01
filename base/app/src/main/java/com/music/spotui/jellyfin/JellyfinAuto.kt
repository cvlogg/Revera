package com.music.spotui.jellyfin

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.support.v4.media.MediaBrowserCompat.MediaItem
import android.support.v4.media.MediaDescriptionCompat
import app.myspoti.engine.R
import com.music.spotui.di.ArtworkProvider
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

/**
 * Android Auto, for the Jellyfin library: Home (recently played and added albums), Library
 * (Liked Songs, playlists, albums, artists), Downloads, and search (voice too). Every list is the
 * server's, except Downloads and a downloaded list with no connection.
 *
 * Ids: "j:liked", "j:playlists", "j:pl:<id>", "j:albums", "j:al:<id>", "j:artists", "j:ar:<id>",
 * "j:dl:<key>"; a song is "jf|<list id>|<index>", a radio "jfradio|<artist id>|<name>".
 */
object JellyfinAuto {
    private const val MAX = 300
    private const val STYLE_LIST = 1
    private const val STYLE_GRID = 2
    private const val KEY_BROWSABLE = "android.media.browse.CONTENT_STYLE_BROWSABLE_HINT"
    private const val KEY_PLAYABLE = "android.media.browse.CONTENT_STYLE_PLAYABLE_HINT"
    private const val KEY_GROUP = "android.media.browse.CONTENT_STYLE_GROUP_TITLE_HINT"

    /** The songs of each list browsed, with where they play from: a tap plays the list from it. */
    private val lists = java.util.Collections.synchronizedMap(object : LinkedHashMap<String, Pair<List<JellyfinTrack>, JellyfinPlayback.From>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<List<JellyfinTrack>, JellyfinPlayback.From>>) = size > 30
    })

    suspend fun children(context: Context, parentId: String): List<MediaItem> {
        val dl = JellyfinDownloads
        return when {
            parentId == "root" -> listOf(
                tab(context, "home", R.string.aa_home, "aa_ic_home", STYLE_GRID),
                tab(context, "library", R.string.aa_library, "aa_ic_library", STYLE_LIST),
                tab(context, "downloads", R.string.aa_downloads, "aa_ic_downloads", STYLE_LIST),
            )
            parentId == "library" -> listOf(
                browsable("j:liked", context.getString(R.string.jellyfin_liked_songs), resource(context, "aa_ic_liked"), grid = false),
                browsable("j:playlists", context.getString(R.string.aa_playlists), resource(context, "aa_ic_playlists"), grid = false),
                browsable("j:albums", context.getString(R.string.aa_albums), resource(context, "aa_ic_albums"), grid = false),
                browsable("j:artists", context.getString(R.string.aa_artists), resource(context, "aa_ic_artists"), grid = false),
            )
            parentId == "downloads" -> dl.collections().map { c ->
                val name = if (c.key == "liked") context.getString(R.string.jellyfin_liked_songs) else c.name
                browsable("j:dl:" + c.key, name, dl.track(c.coverTrackId)?.let(::cover), subtitle = c.subtitle, grid = false)
            }
            parentId.startsWith("j:dl:") -> {
                val key = parentId.removePrefix("j:dl:")
                val c = dl.collections().firstOrNull { it.key == key }
                songs(parentId, dl.tracksOf(key), from(key, c?.name.orEmpty()))
            }
            !JellyfinPref.signedIn -> emptyList()
            parentId == "home" -> kotlinx.coroutines.coroutineScope {
                val recent = async { runCatching { JellyfinApi.recentlyPlayedAlbums(10) }.getOrDefault(emptyList()) }
                val added = async { runCatching { JellyfinApi.albumsBy("DateCreated", 10) }.getOrDefault(emptyList()) }
                val played = context.getString(R.string.aa_recent)
                val newest = context.getString(R.string.jellyfin_recently_added)
                recent.await().map { album(it, played) } + added.await().map { album(it, newest) }
            }
            parentId == "j:liked" -> offlineOr(parentId, "liked") { JellyfinApi.favoriteTracks() }
                .let { songs(parentId, it, JellyfinPlayback.From.liked(context.getString(R.string.jellyfin_liked_songs))) }
            parentId == "j:playlists" -> JellyfinApi.playlists().take(MAX).map { p ->
                browsable("j:pl:${p.id}", p.name, art(ArtistPictures.of(p.id) ?: JellyfinApi.imageUrl(p.id, p.imageTag, 300)), grid = false)
            }
            parentId.startsWith("j:pl:") -> {
                val id = parentId.removePrefix("j:pl:")
                val name = runCatching { JellyfinApi.playlist(id)?.name }.getOrNull()
                    ?: dl.collections().firstOrNull { it.key == "playlist:$id" }?.name.orEmpty()
                songs(parentId, offlineOr(parentId, "playlist:$id") { JellyfinApi.playlistTracks(id) }, JellyfinPlayback.From.playlist(id, name))
            }
            parentId == "j:albums" -> {
                val saved = JellyfinApi.albumsBy("SortName", MAX, favorites = true)
                saved.ifEmpty { JellyfinApi.albums(JellyfinPref.libraryId).first }.take(MAX).map { album(it, null) }
            }
            parentId.startsWith("j:al:") -> {
                val id = parentId.removePrefix("j:al:")
                val a = runCatching { JellyfinApi.album(id) }.getOrNull()
                val tracks = offlineOr(parentId, "album:$id") { JellyfinApi.albumTracks(id) }
                songs(parentId, tracks, a?.let { JellyfinPlayback.From.album(it) }
                    ?: JellyfinPlayback.From("jellyfin:album:$id", tracks.firstOrNull()?.album.orEmpty()))
            }
            parentId == "j:artists" -> {
                val followed = JellyfinApi.artists(favorites = true, limit = MAX)
                followed.ifEmpty { JellyfinApi.artists(limit = MAX) }.map { a ->
                    browsable("j:ar:${a.id}", a.name, art(ArtistPictures.of(a.id) ?: JellyfinApi.imageUrl(a.id, a.imageTag, 300)))
                }
            }
            parentId.startsWith("j:ar:") -> {
                val id = parentId.removePrefix("j:ar:")
                val artist = runCatching { JellyfinApi.artist(id) }.getOrNull()
                val name = artist?.name.orEmpty()
                val top = runCatching { JellyfinApi.artistTopTracks(id, 10) }.getOrDefault(emptyList())
                listOf(radio(context, id, name)) +
                    songs(parentId, top, JellyfinPlayback.From.artist(id, name), context.getString(R.string.aa_songs)) +
                    runCatching { JellyfinApi.artistAlbums(id) }.getOrDefault(emptyList()).take(20).map { album(it, context.getString(R.string.aa_albums)) }
            }
            else -> emptyList()
        }
    }

    /** The server's list; with no connection, the download of it (else the failure). */
    private suspend fun offlineOr(listId: String, key: String, load: suspend () -> List<JellyfinTrack>): List<JellyfinTrack> =
        runCatching { load() }.getOrElse { e -> if (JellyfinDownloads.isCollection(key)) JellyfinDownloads.tracksOf(key) else throw e }

    private fun from(key: String, name: String): JellyfinPlayback.From = when {
        key == "liked" -> JellyfinPlayback.From.liked(Graph().getString(R.string.jellyfin_liked_songs))
        key.startsWith("album:") -> JellyfinPlayback.From("jellyfin:album:" + key.removePrefix("album:"), name)
        key.startsWith("playlist:") -> JellyfinPlayback.From.playlist(key.removePrefix("playlist:"), name)
        else -> JellyfinPlayback.From.list("downloads", name)
    }

    private fun Graph() = com.music.spotui.di.Graph.app

    suspend fun search(query: String): List<MediaItem> {
        if (!JellyfinPref.signedIn || query.isBlank()) return emptyList()
        val context = Graph()
        return kotlinx.coroutines.coroutineScope {
            val tracks = async { runCatching { JellyfinApi.searchTracks(JellyfinPref.libraryId, query, 10) }.getOrDefault(emptyList()) }
            val albums = async { runCatching { JellyfinApi.albums(JellyfinPref.libraryId, search = query).first.take(8) }.getOrDefault(emptyList()) }
            val artists = async { runCatching { JellyfinApi.artists(search = query, limit = 8) }.getOrDefault(emptyList()) }
            songs("search:$query", tracks.await(), JellyfinPlayback.From.search(query), context.getString(R.string.aa_songs)) +
                albums.await().map { album(it, context.getString(R.string.aa_albums)) } +
                artists.await().map { a ->
                    browsable("j:ar:${a.id}", a.name, art(ArtistPictures.of(a.id) ?: JellyfinApi.imageUrl(a.id, a.imageTag, 300)),
                        group = context.getString(R.string.aa_artists))
                }
        }
    }

    /** Voice ("play X"): the songs matching, the first one first. */
    suspend fun playFromSearch(query: String): Boolean {
        if (!JellyfinPref.signedIn) return false
        // An empty query ("play music"): the library shuffled.
        val tracks = runCatching {
            if (query.isBlank()) JellyfinApi.randomTracks(JellyfinPref.libraryId) else JellyfinApi.searchTracks(JellyfinPref.libraryId, query, 20)
        }.getOrDefault(emptyList())
        if (tracks.isEmpty()) return false
        main { JellyfinPlayback.play(tracks, 0, JellyfinPlayback.From.search(query)) }
        return true
    }

    /** A tap on a song or a radio; false for an id that is not Jellyfin's. */
    fun play(mediaId: String): Boolean {
        val parts = mediaId.split("|", limit = 3)
        if (parts.size < 3) return false
        when (parts[0]) {
            "jf" -> {
                val (tracks, from) = lists[parts[1]] ?: return true
                val i = parts[2].toIntOrNull() ?: 0
                main { JellyfinPlayback.play(tracks, i, from) }
            }
            "jfradio" -> scope.launch {
                val mix = runCatching { JellyfinApi.instantMix(parts[1], 50) }.getOrDefault(emptyList())
                if (mix.isNotEmpty()) main { JellyfinPlayback.play(mix, 0, JellyfinPlayback.From("jellyfin:artistradio:${parts[1]}", parts[2])) }
            }
            else -> return false
        }
        return true
    }

    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)

    private fun main(block: () -> Unit) { android.os.Handler(android.os.Looper.getMainLooper()).post(block) }

    // ── Items ──

    private fun songs(listId: String, tracks: List<JellyfinTrack>, from: JellyfinPlayback.From, group: String? = null): List<MediaItem> {
        val shown = tracks.take(MAX)
        lists[listId] = shown to from
        return shown.mapIndexed { i, t ->
            val d = MediaDescriptionCompat.Builder().setMediaId("jf|$listId|$i").setTitle(t.title).setSubtitle(t.artist)
                .setIconUri(cover(t)).setExtras(hints(STYLE_LIST, group)).build()
            MediaItem(d, MediaItem.FLAG_PLAYABLE)
        }
    }

    private fun album(a: JellyfinAlbum, group: String?): MediaItem =
        browsable("j:al:${a.id}", a.name, art(JellyfinApi.imageUrl(a.id, a.imageTag, 300)), subtitle = a.artist, group = group)

    private fun radio(context: Context, artistId: String, name: String): MediaItem {
        val d = MediaDescriptionCompat.Builder().setMediaId("jfradio|$artistId|$name")
            .setTitle(context.getString(R.string.aa_start_radio)).setSubtitle(name)
            .setIconUri(resource(context, "aa_ic_radio")).setExtras(hints(STYLE_LIST, null)).build()
        return MediaItem(d, MediaItem.FLAG_PLAYABLE)
    }

    /** A song's cover for the car: the kept copy of a downloaded one (offline), else the server's. */
    private fun cover(t: JellyfinTrack): Uri? =
        (if (JellyfinDownloads.isDownloaded(t.id)) JellyfinDownloads.playerCover(t)?.toString() else null)?.let(ArtworkProvider::uriFor)
            ?: art(JellyfinApi.trackImageUrl(t, 300))

    private fun art(url: String?): Uri? = ArtworkProvider.uriFor(url?.takeIf { it.isNotBlank() })

    private fun tab(context: Context, id: String, title: Int, icon: String, style: Int): MediaItem {
        val d = MediaDescriptionCompat.Builder().setMediaId(id).setTitle(context.getString(title))
            .setIconUri(resource(context, icon)).setExtras(hints(style, null)).build()
        return MediaItem(d, MediaItem.FLAG_BROWSABLE)
    }

    private fun resource(context: Context, name: String): Uri = Uri.parse("android.resource://${context.packageName}/drawable/$name")

    private fun hints(style: Int, group: String?) = Bundle().apply {
        putInt(KEY_BROWSABLE, style)
        putInt(KEY_PLAYABLE, STYLE_LIST)
        if (group != null) putString(KEY_GROUP, group)
    }

    private fun browsable(id: String, title: String, icon: Uri?, subtitle: String = "", grid: Boolean = true, group: String? = null): MediaItem {
        val d = MediaDescriptionCompat.Builder().setMediaId(id).setTitle(title).setSubtitle(subtitle)
            .setIconUri(icon).setExtras(hints(if (grid) STYLE_GRID else STYLE_LIST, group)).build()
        return MediaItem(d, MediaItem.FLAG_BROWSABLE)
    }
}
