package com.music.spotui.jellyfin

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

/** A downloaded album, playlist or Liked Songs: what the Downloaded filter lists, offline too. */
data class DownloadedCollection(val key: String, val name: String, val subtitle: String, val trackIds: List<String>, val coverTrackId: String)

/**
 * Downloads, as the official app's: an album, a playlist or Liked Songs kept on the phone to play
 * with no connection. The original files (gapless) and covers, in the app's private storage; an
 * index of the songs and collections beside them, readable offline. A collection stays in step
 * ([sync]): songs added to it on the server are downloaded when it is opened or the app comes to
 * the front ([syncAll]), songs taken out are deleted (unless another downloaded collection holds them).
 */
object JellyfinDownloads {
    private const val DIR = "jellyfin_downloads"

    /** Bumped at each change: pages read the state again. */
    var version by mutableIntStateOf(0)
        private set

    /** Collections downloading now: key → (songs done, songs in all). */
    val progress = mutableStateMapOf<String, Pair<Int, Int>>()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var worker: Job? = null
    private val http by lazy { OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build() }
    private val lock = Any()

    private val tracks = LinkedHashMap<String, JellyfinTrack>()
    private val collections = LinkedHashMap<String, DownloadedCollection>()
    /** Whose index is in memory (a user has their own folder): another sign-in reads theirs. */
    @Volatile private var loadedFor: String? = null

    private fun app() = com.music.spotui.di.Graph.app
    private fun dir(): File = File(app().filesDir, DIR + "/" + JellyfinPref.userId.ifBlank { "none" }).apply { mkdirs() }
    private fun audioFile(id: String) = File(dir(), "$id.audio")
    private fun coverFile(imageItemId: String) = File(dir(), "cover_$imageItemId.jpg")
    private fun indexFile() = File(dir(), "index.json")

    // ---- the index ----

    private fun ensureLoaded() {
        if (loadedFor == JellyfinPref.userId) return
        synchronized(lock) {
            val user = JellyfinPref.userId
            if (loadedFor == user) return
            tracks.clear(); collections.clear()
            runCatching {
                val o = Json.parseToJsonElement(indexFile().readText()) as JsonObject
                (o["tracks"] as? JsonArray)?.forEach { e ->
                    val t = e as? JsonObject ?: return@forEach
                    fun s(k: String) = (t[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
                    val track = JellyfinTrack(s("id"), s("title"), s("artist"), s("album"), s("albumId"),
                        (t["d"] as? JsonPrimitive)?.longOrNull ?: 0, (t["n"] as? JsonPrimitive)?.intOrNull ?: 0,
                        s("ii"), s("it"), artistId = s("ai"))
                    tracks[track.id] = track
                }
                (o["collections"] as? JsonArray)?.forEach { e ->
                    val c = e as? JsonObject ?: return@forEach
                    fun s(k: String) = (c[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
                    collections[s("key")] = DownloadedCollection(s("key"), s("name"), s("sub"),
                        (c["ids"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty(), s("cover"))
                }
            }
            loadedFor = user
        }
    }

    private fun save() {
        synchronized(lock) {
            val o = buildJsonObject {
                put("tracks", JsonArray(tracks.values.map { t ->
                    buildJsonObject {
                        put("id", JsonPrimitive(t.id)); put("title", JsonPrimitive(t.title)); put("artist", JsonPrimitive(t.artist))
                        put("album", JsonPrimitive(t.album)); put("albumId", JsonPrimitive(t.albumId)); put("d", JsonPrimitive(t.durationMs))
                        put("n", JsonPrimitive(t.trackNo)); put("ii", JsonPrimitive(t.imageItemId)); put("it", JsonPrimitive(t.imageTag))
                        put("ai", JsonPrimitive(t.artistId))
                    }
                }))
                put("collections", JsonArray(collections.values.map { c ->
                    buildJsonObject {
                        put("key", JsonPrimitive(c.key)); put("name", JsonPrimitive(c.name)); put("sub", JsonPrimitive(c.subtitle))
                        put("cover", JsonPrimitive(c.coverTrackId)); put("ids", JsonArray(c.trackIds.map { JsonPrimitive(it) }))
                    }
                }))
            }
            val tmp = File(dir(), "index.json.tmp")
            tmp.writeText(o.toString())
            tmp.renameTo(indexFile())
        }
        version++
    }

    // ---- what pages ask ----

    fun isDownloaded(trackId: String): Boolean { @Suppress("UNUSED_VARIABLE") val v = version; ensureLoaded(); return audioFile(trackId).isFile && trackId in tracks }

    /** The downloaded file of [trackId], to play instead of the stream; null when not downloaded. */
    fun fileUri(trackId: String): Uri? = if (isDownloaded(trackId)) Uri.fromFile(audioFile(trackId)) else null

    /** The cover kept with a downloaded song, as a file address; null without. */
    fun coverUri(t: JellyfinTrack): Uri? = coverFile(t.imageItemId.ifBlank { t.id }).takeIf { it.isFile }?.let(Uri::fromFile)

    /**
     * The kept cover of a downloaded song, as a copy among the player's saved covers (the cache
     * folder Android Auto may read from), so it shows with no connection.
     */
    fun playerCover(t: JellyfinTrack): Uri? {
        val src = coverFile(t.imageItemId.ifBlank { t.id }).takeIf { it.isFile } ?: return null
        val url = JellyfinApi.trackImageUrl(t, 800)
        val dir = File(app().cacheDir, "jellyfin_covers").apply { mkdirs() }
        val name = java.security.MessageDigest.getInstance("SHA-1").digest(url.toByteArray()).joinToString("") { "%02x".format(it) }
        val f = File(dir, "$name.jpg")
        if (!f.isFile) runCatching { src.copyTo(f, overwrite = true) }.onFailure { return null }
        return Uri.fromFile(f)
    }

    /** [key] ("album:<id>", "playlist:<id>", "liked") is downloaded (all its songs may not be yet). */
    fun isCollection(key: String): Boolean { @Suppress("UNUSED_VARIABLE") val v = version; ensureLoaded(); return key in collections }

    fun collections(): List<DownloadedCollection> { @Suppress("UNUSED_VARIABLE") val v = version; ensureLoaded(); return collections.values.toList() }

    /** A downloaded collection's songs as kept (offline), in its order. */
    fun tracksOf(key: String): List<JellyfinTrack> { ensureLoaded(); return collections[key]?.trackIds?.mapNotNull { tracks[it] }.orEmpty() }

    fun track(id: String): JellyfinTrack? { ensureLoaded(); return tracks[id] }

    /** The space downloads take, in bytes. */
    fun bytesUsed(): Long = dir().listFiles()?.sumOf { it.length() } ?: 0L

    // ---- download and remove ----

    /**
     * Downloads [key] with [songs] (or brings it in step with them: new songs downloaded, songs gone
     * from it deleted when nothing else holds them).
     */
    fun download(key: String, name: String, subtitle: String, songs: List<JellyfinTrack>) {
        ensureLoaded()
        synchronized(lock) {
            songs.forEach { if (it.id !in tracks) tracks[it.id] = it.copy(entryId = "", playCount = 0, favorite = false) }
            val before = collections[key]?.trackIds.orEmpty()
            collections[key] = DownloadedCollection(key, name, subtitle, songs.map { it.id }.distinct(), songs.firstOrNull()?.id.orEmpty())
            val gone = before - songs.map { it.id }.toSet()
            gone.filter { id -> collections.values.none { id in it.trackIds } }.forEach { id -> tracks.remove(id); audioFile(id).delete() }
        }
        save()
        start()
    }

    /**
     * Brings the download of [key] in step with [songs], what the server lists now; nothing when it is
     * not downloaded (or no longer is). An empty answer is left aside: a library being scanned, or an
     * album the server lost, must not delete what is kept here.
     */
    fun sync(key: String, name: String, subtitle: String, songs: List<JellyfinTrack>) {
        ensureLoaded()
        if (songs.isEmpty()) return
        val now = synchronized(lock) { collections[key] } ?: return
        if (now.name == name && now.subtitle == subtitle && now.trackIds == songs.map { it.id }.distinct()) return
        download(key, name, subtitle, songs)
    }

    private var syncing: Job? = null
    private var syncedAt = 0L

    /** Every downloaded collection asked for again on the server: at most every quarter hour, as the app comes to the front. */
    fun syncAll() {
        if (!JellyfinPref.signedIn || syncing?.isActive == true) return
        val clock = android.os.SystemClock.elapsedRealtime()
        if (syncedAt != 0L && clock - syncedAt < 15 * 60_000L) return
        syncing = scope.launch {
            ensureLoaded()
            val user = JellyfinPref.userId
            var reached = true
            for (c in synchronized(lock) { collections.values.toList() }) {
                val id = c.key.substringAfter(':')
                runCatching {
                    val songs = when {
                        c.key == "liked" -> JellyfinApi.favoriteTracks()
                        c.key.startsWith("album:") -> JellyfinApi.albumTracks(id)
                        else -> JellyfinApi.playlistTracks(id)
                    }
                    // A playlist renamed on the server.
                    val name = if (c.key.startsWith("playlist:")) JellyfinApi.playlist(id)?.name?.ifBlank { null } ?: c.name else c.name
                    // Signed out meanwhile: this answer is another user's.
                    if (JellyfinPref.userId == user) sync(c.key, name, c.subtitle, songs)
                }.onFailure { if (it is java.io.IOException) reached = false }
            }
            // No connection: tried again the next time the app opens.
            if (reached) syncedAt = clock
            start()
        }
    }

    /** Removes the download of [key]; its songs no other downloaded collection holds are deleted. */
    fun remove(key: String) {
        ensureLoaded()
        synchronized(lock) {
            val c = collections.remove(key) ?: return
            c.trackIds.filter { id -> collections.values.none { id in it.trackIds } }.forEach { id -> tracks.remove(id); audioFile(id).delete() }
        }
        progress.remove(key)
        save()
    }

    fun removeAll() {
        worker?.cancel()
        synchronized(lock) { tracks.clear(); collections.clear() }
        progress.clear()
        dir().listFiles()?.forEach { it.delete() }
        save()
    }

    /** At start (and when the network comes back): what is still missing is downloaded. */
    fun resume() { if (JellyfinPref.signedIn) { ensureLoaded(); if (collections.isNotEmpty()) start() } }

    /** The download is allowed now: Wi-Fi, or mobile data when the user allows it. */
    private fun allowedNow(): Boolean = !com.music.spotui.data.DataSaver.metered || JellyfinPref.downloadOnMobile

    private fun start() {
        if (worker?.isActive == true) return
        worker = scope.launch {
            // A song that fails is passed over for the others and tried again in the next round, three
            // rounds in all (then at the next start): one song the server lost must not hold up the rest.
            val failed = HashSet<String>()
            var rounds = 0
            while (isActive) {
                val missing = synchronized(lock) {
                    collections.values.flatMap { it.trackIds }.distinct().filter { !audioFile(it).isFile }
                }
                // Each collection's count, for its button.
                synchronized(lock) {
                    collections.values.forEach { c ->
                        val done = c.trackIds.count { audioFile(it).isFile }
                        if (done < c.trackIds.size) progress[c.key] = done to c.trackIds.size else progress.remove(c.key)
                    }
                }
                if (missing.isEmpty()) break
                if (!allowedNow()) { delay(30_000); continue }
                val id = missing.firstOrNull { it !in failed }
                if (id == null) {
                    if (++rounds >= 3) break
                    failed.clear(); delay(30_000); continue
                }
                val t = synchronized(lock) { tracks[id] }
                if (t == null) { failed += id; continue }
                val ok = runCatching { fetch(t) }.getOrDefault(false)
                // Its download was removed while it came.
                if (ok) synchronized(lock) { if (collections.values.none { id in it.trackIds }) audioFile(id).delete() }
                else { failed += id; delay(1_000) }
                version++
            }
            // What could not be had keeps its ring: the button does not say all is downloaded.
            version++
        }
    }

    /** One song's original file and its cover, written beside the index. */
    private fun fetch(t: JellyfinTrack): Boolean {
        val url = JellyfinApi.originalUrl(t.id)
        val tmp = File(dir(), "${t.id}.part")
        http.newCall(Request.Builder().url(url).build()).execute().use { r ->
            if (!r.isSuccessful) return false
            val body = r.body ?: return false
            tmp.outputStream().use { out -> body.byteStream().copyTo(out) }
        }
        if (!tmp.renameTo(audioFile(t.id))) return false
        val cover = coverFile(t.imageItemId.ifBlank { t.id })
        if (!cover.isFile) runCatching {
            val (result, bytes) = JellyfinApi.fetchImage(JellyfinApi.trackImageUrl(t, 600))
            if (result == "ok" && bytes != null) cover.writeBytes(bytes)
        }
        return true
    }
}
