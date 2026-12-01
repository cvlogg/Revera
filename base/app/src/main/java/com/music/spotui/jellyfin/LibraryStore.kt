package com.music.spotui.jellyfin

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

/** A folder of playlists in Your Library (kept on the phone: Jellyfin has none). */
data class LibraryFolder(val id: String, val name: String, val playlistIds: List<String>, val created: Long)

/**
 * What Your Library keeps on the phone, per Jellyfin user: when each item was last opened (the
 * Recents sort), the folders of playlists, and how it is shown (sort, grid or list).
 */
object LibraryStore {
    private const val PREFS = "jellyfin_library_store"

    var version by mutableIntStateOf(0)
        private set

    private fun prefs(c: Context = com.music.spotui.di.Graph.app) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun k(name: String) = name + "_" + JellyfinPref.userId

    // ---- recents ----

    /** [key] ("playlist:<id>", "album:<id>", "artist:<id>", "folder:<id>", "liked") was opened now. */
    fun opened(key: String) {
        val all = openedAll().toMutableMap()
        all[key] = System.currentTimeMillis()
        // The 500 newest are enough to sort a library.
        val kept = all.entries.sortedByDescending { it.value }.take(500)
        prefs().edit().putString(k("recents"), kept.joinToString("\n") { "${it.key}=${it.value}" }).apply()
        version++
    }

    fun openedAll(): Map<String, Long> {
        @Suppress("UNUSED_VARIABLE") val v = version
        return prefs().getString(k("recents"), "").orEmpty().lineSequence().mapNotNull { line ->
            val at = line.lastIndexOf('=')
            if (at <= 0) null else line.substring(0, at) to (line.substring(at + 1).toLongOrNull() ?: return@mapNotNull null)
        }.toMap()
    }

    // ---- folders ----

    fun folders(): List<LibraryFolder> {
        @Suppress("UNUSED_VARIABLE") val v = version
        val raw = prefs().getString(k("folders"), null) ?: return emptyList()
        return runCatching {
            (Json.parseToJsonElement(raw) as JsonArray).mapNotNull { e ->
                val o = e as? JsonObject ?: return@mapNotNull null
                fun s(key: String) = (o[key] as? JsonPrimitive)?.contentOrNull.orEmpty()
                LibraryFolder(s("id"), s("name"), (o["p"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty(),
                    (o["c"] as? JsonPrimitive)?.longOrNull ?: 0L)
            }
        }.getOrDefault(emptyList())
    }

    private fun saveFolders(list: List<LibraryFolder>) {
        val arr = JsonArray(list.map { f ->
            buildJsonObject {
                put("id", JsonPrimitive(f.id)); put("name", JsonPrimitive(f.name)); put("c", JsonPrimitive(f.created))
                put("p", JsonArray(f.playlistIds.map { JsonPrimitive(it) }))
            }
        })
        prefs().edit().putString(k("folders"), arr.toString()).apply()
        version++
    }

    fun folder(id: String): LibraryFolder? = folders().firstOrNull { it.id == id }

    /** The folder holding [playlistId], if one does. */
    fun folderOf(playlistId: String): LibraryFolder? = folders().firstOrNull { playlistId in it.playlistIds }

    fun createFolder(name: String): LibraryFolder {
        val f = LibraryFolder(java.util.UUID.randomUUID().toString(), name.trim(), emptyList(), System.currentTimeMillis())
        saveFolders(folders() + f)
        return f
    }

    fun renameFolder(id: String, name: String) = saveFolders(folders().map { if (it.id == id) it.copy(name = name.trim()) else it })

    /** The folder goes; its playlists come back to the top of Your Library. */
    fun deleteFolder(id: String) = saveFolders(folders().filterNot { it.id == id })

    /** Moves [playlistId] into [folderId] (out of any other), or out of every folder with null. */
    fun move(playlistId: String, folderId: String?) = saveFolders(folders().map { f ->
        val without = f.playlistIds - playlistId
        if (f.id == folderId) f.copy(playlistIds = without + playlistId) else f.copy(playlistIds = without)
    })

    // ---- how it is shown ----

    var sort: String
        get() { @Suppress("UNUSED_VARIABLE") val v = version; return prefs().getString(k("sort"), "recents") ?: "recents" }
        set(value) { prefs().edit().putString(k("sort"), value).apply(); version++ }

    var grid: Boolean
        get() { @Suppress("UNUSED_VARIABLE") val v = version; return prefs().getBoolean(k("grid"), false) }
        set(value) { prefs().edit().putBoolean(k("grid"), value).apply(); version++ }
}
