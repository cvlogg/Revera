package com.music.spotui.jellyfin.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowCircleDown
import androidx.compose.material.icons.outlined.ArrowCircleDown
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.myspoti.engine.R
import com.music.spotui.jellyfin.JellyfinDownloads
import com.music.spotui.jellyfin.JellyfinTrack
import com.music.spotui.ui.components.pressable
import com.music.spotui.ui.theme.AppAccent
import com.music.spotui.ui.theme.AppMuted
import com.music.spotui.ui.theme.AppText

/**
 * The download button of an album, a playlist or Liked Songs, as the official one: an outlined
 * arrow in a circle; a ring filling while the songs come; a green filled arrow once downloaded
 * (a tap then asks to remove the download).
 */
@Composable
internal fun DownloadButton(key: String, name: String, subtitle: String, tracks: List<JellyfinTrack>?) {
    @Suppress("UNUSED_VARIABLE") val v = JellyfinDownloads.version
    val downloaded = JellyfinDownloads.isCollection(key)
    val progress = JellyfinDownloads.progress[key]
    var removing by remember { mutableStateOf(false) }
    if (removing) RemoveDownloadDialog(onDismiss = { removing = false }) { removing = false; JellyfinDownloads.remove(key) }
    val label = stringResource(if (downloaded) R.string.jellyfin_remove_download else R.string.jellyfin_download)
    Box(Modifier.size(44.dp).pressable(0.9f) {
        when {
            downloaded -> removing = true
            !tracks.isNullOrEmpty() -> { JellyfinDownloads.download(key, name, subtitle, tracks); toast(str(R.string.jellyfin_downloading, name)) }
        }
    }, contentAlignment = Alignment.CenterStart) {
        when {
            downloaded && progress != null -> DownloadRing(progress, 28.dp)
            downloaded -> Icon(Icons.Filled.ArrowCircleDown, label, tint = AppAccent, modifier = Modifier.size(28.dp))
            else -> Icon(Icons.Outlined.ArrowCircleDown, label, tint = AppMuted, modifier = Modifier.size(28.dp))
        }
    }
}

/** A ring filling as the songs of a collection come, a small arrow inside. */
@Composable
private fun DownloadRing(progress: Pair<Int, Int>, size: Dp) {
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        val (done, all) = progress
        CircularProgressIndicator(
            progress = { if (all == 0) 0f else done.toFloat() / all },
            color = AppAccent, trackColor = Color(0xFF3E3E3E), strokeWidth = 2.5.dp, modifier = Modifier.size(size - 2.dp),
        )
        Icon(Icons.Filled.ArrowCircleDown, null, tint = AppAccent, modifier = Modifier.size(size * 0.5f))
    }
}

/** "Remove from Downloads?", as the official app asks. */
@Composable
internal fun RemoveDownloadDialog(onDismiss: () -> Unit, onRemove: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF282828), titleContentColor = AppText, textContentColor = AppMuted,
        title = { Text(stringResource(R.string.jellyfin_remove_download_q), fontWeight = FontWeight.Bold) },
        text = { Text(stringResource(R.string.jellyfin_remove_download_detail)) },
        confirmButton = { TextButton(onClick = onRemove) { Text(stringResource(R.string.jellyfin_remove), color = AppAccent) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.jellyfin_cancel), color = AppText) } },
    )
}

/** The small green arrow before a downloaded song's artist, as the official rows. */
@Composable
internal fun DownloadedMark(trackId: String) {
    @Suppress("UNUSED_VARIABLE") val v = JellyfinDownloads.version
    if (JellyfinDownloads.isDownloaded(trackId)) Icon(Icons.Filled.ArrowCircleDown, stringResource(R.string.jellyfin_downloaded),
        tint = AppAccent, modifier = Modifier.size(14.dp))
}

private fun toast(text: String) =
    android.widget.Toast.makeText(com.music.spotui.di.Graph.app, text, android.widget.Toast.LENGTH_SHORT).show()

private fun str(id: Int, vararg args: Any) = com.music.spotui.di.Graph.app.getString(id, *args)
