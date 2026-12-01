package com.music.spotui.jellyfin.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.myspoti.engine.R
import com.music.spotui.jellyfin.JellyfinAlbum
import com.music.spotui.jellyfin.JellyfinArtist
import com.music.spotui.jellyfin.JellyfinPref
import com.music.spotui.jellyfin.JellyfinTrack
import com.music.spotui.ui.components.pressable
import com.music.spotui.ui.theme.AppMuted
import com.music.spotui.ui.theme.AppText
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

/** One recent search: what was opened from the results (an artist, album, song or genre). */
internal data class RecentSearch(
    val kind: String, val id: String, val name: String, val subtitle: String,
    val imageItemId: String = "", val imageTag: String = "",
    /** A song's album and length (to play it again), a genre's server ids. */
    val albumId: String = "", val durationMs: Long = 0, val extra: String = "",
)

/**
 * Recent searches, as the official app keeps them: what was opened from the results, newest
 * first, 30 at most, kept on the phone per Jellyfin user.
 */
internal object SearchHistory {
    private const val PREFS = "jellyfin_search_history"
    private const val MAX = 30

    var version by mutableIntStateOf(0)
        private set

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun key() = "recent_" + JellyfinPref.userId

    fun all(c: Context = com.music.spotui.di.Graph.app): List<RecentSearch> {
        @Suppress("UNUSED_VARIABLE") val v = version
        val raw = prefs(c).getString(key(), null) ?: return emptyList()
        return runCatching {
            (Json.parseToJsonElement(raw) as JsonArray).mapNotNull { e ->
                val o = e as? JsonObject ?: return@mapNotNull null
                fun s(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
                RecentSearch(s("k"), s("id"), s("n"), s("s"), s("ii"), s("it"), s("al"), (o["d"] as? JsonPrimitive)?.longOrNull ?: 0, s("x"))
            }
        }.getOrDefault(emptyList())
    }

    private fun save(c: Context, list: List<RecentSearch>) {
        val arr = JsonArray(list.take(MAX).map { r ->
            buildJsonObject {
                put("k", JsonPrimitive(r.kind)); put("id", JsonPrimitive(r.id)); put("n", JsonPrimitive(r.name))
                put("s", JsonPrimitive(r.subtitle)); put("ii", JsonPrimitive(r.imageItemId)); put("it", JsonPrimitive(r.imageTag))
                put("al", JsonPrimitive(r.albumId)); put("d", JsonPrimitive(r.durationMs)); put("x", JsonPrimitive(r.extra))
            }
        })
        prefs(c).edit().putString(key(), arr.toString()).apply()
        version++
    }

    fun add(r: RecentSearch, c: Context = com.music.spotui.di.Graph.app) =
        save(c, listOf(r) + all(c).filterNot { it.kind == r.kind && it.id == r.id })

    fun remove(r: RecentSearch, c: Context = com.music.spotui.di.Graph.app) =
        save(c, all(c).filterNot { it.kind == r.kind && it.id == r.id })

    fun clear(c: Context = com.music.spotui.di.Graph.app) = save(c, emptyList())

    fun of(a: JellyfinArtist) = RecentSearch("artist", a.id, a.name, "", a.id, a.imageTag)
    fun of(a: JellyfinAlbum) = RecentSearch("album", a.id, a.name, a.artist, a.id, a.imageTag)
    fun of(t: JellyfinTrack) = RecentSearch("song", t.id, t.title, t.artist, t.imageItemId, t.imageTag, t.albumId, t.durationMs, t.artistId)
    fun genre(name: String, ids: String) = RecentSearch("genre", "g:" + name.lowercase(), name, "", extra = ids)

    /** A recent song as a song again (to play it). */
    fun track(r: RecentSearch) = JellyfinTrack(r.id, r.name, r.subtitle, "", r.albumId, r.durationMs, 0, r.imageItemId, r.imageTag, artistId = r.extra)
}

/** A row of Recent searches: its picture (round for an artist, a # for a genre), name, kind, and ✕. */
@Composable
internal fun RecentRow(r: RecentSearch, onRemove: () -> Unit, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().pressable(0.98f, onClick = onClick).padding(start = 16.dp, end = 4.dp, top = 7.dp, bottom = 7.dp),
    ) {
        val url = com.music.spotui.jellyfin.JellyfinApi.imageUrl(r.imageItemId, r.imageTag, 160)
        when (r.kind) {
            "artist" -> Cover(com.music.spotui.jellyfin.ArtistPictures.of(r.id) ?: url, 56.dp, CircleShape)
            "genre" -> Box(Modifier.size(56.dp).clip(RoundedCornerShape(4.dp)).background(tileColor(r.name)), contentAlignment = Alignment.Center) {
                Text("#", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
            }
            else -> Cover(url, 56.dp)
        }
        Column(Modifier.padding(start = 12.dp).weight(1f)) {
            Text(r.name, color = AppText, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val kind = stringResource(when (r.kind) {
                "artist" -> R.string.jellyfin_artist
                "album" -> R.string.jellyfin_album
                "song" -> R.string.jellyfin_song
                else -> R.string.jellyfin_genre
            })
            Text(listOf(kind, r.subtitle).filter { it.isNotBlank() }.joinToString(" • "), color = AppMuted, fontSize = 13.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 3.dp))
        }
        Box(Modifier.size(44.dp).pressable(0.9f, onClick = onRemove), contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.Close, stringResource(R.string.jellyfin_remove), tint = AppMuted, modifier = Modifier.size(20.dp))
        }
    }
}

/** What "Top result" shows: the best match of a search. */
internal sealed class TopResult {
    class Artist(val a: JellyfinArtist) : TopResult()
    class Album(val a: JellyfinAlbum) : TopResult()
    class Song(val t: JellyfinTrack) : TopResult()
}

/**
 * The best match, as the official app picks it: an artist named as typed (or starting so), else
 * an album, else a song so named; else the first artist, album or song found.
 */
internal fun topResult(query: String, artists: List<JellyfinArtist>, albums: List<JellyfinAlbum>, tracks: List<JellyfinTrack>): TopResult? {
    fun norm(s: String) = s.lowercase().filter { it.isLetterOrDigit() }
    val q = norm(query)
    fun exact(name: String) = norm(name) == q
    fun starts(name: String) = norm(name).startsWith(q)
    artists.firstOrNull { exact(it.name) }?.let { return TopResult.Artist(it) }
    albums.firstOrNull { exact(it.name) }?.let { return TopResult.Album(it) }
    tracks.firstOrNull { exact(it.title) }?.let { return TopResult.Song(it) }
    artists.firstOrNull { starts(it.name) }?.let { return TopResult.Artist(it) }
    albums.firstOrNull { starts(it.name) }?.let { return TopResult.Album(it) }
    tracks.firstOrNull { starts(it.title) }?.let { return TopResult.Song(it) }
    return artists.firstOrNull()?.let { TopResult.Artist(it) } ?: albums.firstOrNull()?.let { TopResult.Album(it) }
        ?: tracks.firstOrNull()?.let { TopResult.Song(it) }
}

/** The "Top result" card: a grey card with the picture, the name in large, and what it is. */
@Composable
internal fun TopResultCard(top: TopResult, onClick: () -> Unit) {
    val (url, name, kind, round) = when (top) {
        is TopResult.Artist -> listOf(artistImage(top.a, 300), top.a.name, stringResource(R.string.jellyfin_artist), "r")
        is TopResult.Album -> listOf(albumCover(top.a, 300), top.a.name,
            listOf(stringResource(R.string.jellyfin_album), top.a.artist).filter { it.isNotBlank() }.joinToString(" • "), "")
        is TopResult.Song -> listOf(trackCover(top.t, 300), top.t.title,
            listOf(stringResource(R.string.jellyfin_song), top.t.artist).filter { it.isNotBlank() }.joinToString(" • "), "")
    }
    Column(
        Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Color(0xFF1F1F1F))
            .pressable(0.98f, onClick = onClick).padding(16.dp),
    ) {
        Cover(url, 92.dp, if (round.isNotEmpty()) CircleShape else RoundedCornerShape(4.dp))
        Text(name, color = AppText, fontSize = 28.sp, fontWeight = FontWeight.Bold, lineHeight = 32.sp, maxLines = 2,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 16.dp))
        Text(kind, color = AppText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 10.dp).clip(RoundedCornerShape(50)).background(Color.Black.copy(alpha = 0.45f))
                .padding(horizontal = 12.dp, vertical = 5.dp))
    }
}
