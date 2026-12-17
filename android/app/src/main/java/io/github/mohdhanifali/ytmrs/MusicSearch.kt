package io.github.mohdhanifali.ytmrs

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

private const val ORIGIN = "https://music.youtube.com"

internal object RustSearch {
    init { System.loadLibrary("ytmrs_search") }
    external fun parse(response: String): String?
}

private data class Song(val id: String, val title: String, val subtitle: String)

private fun searchSongs(query: String): List<Song> {
    val version = "1.20261006.10.00"
    val client = JSONObject()
        .put("clientName", "WEB_REMIX").put("clientVersion", version)
        .put("hl", "en").put("gl", "MY")
    val body = JSONObject().put("context", JSONObject().put("client", client))
        .put("query", query).put("params", "EgWKAQIIAWoKEAkQBRAKEAMQBA%3D%3D")
    val connection = URL("$ORIGIN/youtubei/v1/search?prettyPrint=false").openConnection() as HttpURLConnection
    try {
        connection.instanceFollowRedirects = false
        connection.connectTimeout = 8000
        connection.readTimeout = 10000
        connection.requestMethod = "POST"
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "application/json")
        connection.setRequestProperty("Origin", ORIGIN)
        connection.setRequestProperty("X-YouTube-Client-Name", "67")
        connection.setRequestProperty("X-YouTube-Client-Version", version)
        connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
        if (connection.responseCode != 200) throw IOException("YouTube Music search failed")
        val response = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        val parsed = JSONArray(RustSearch.parse(response) ?: throw IOException("Invalid search response"))
        return List(parsed.length()) { index ->
            val row = parsed.getJSONObject(index)
            Song(row.getString("id"), row.getString("title"), row.getString("subtitle"))
        }
    } finally {
        connection.disconnect()
    }
}

@Composable
internal fun MusicSearch(onOpenPlayer: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var searched by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var searchError by remember { mutableStateOf<Int?>(null) }
    var selectedSong by remember { mutableStateOf<Song?>(null) }
    var songs by remember { mutableStateOf(emptyList<Song>()) }

    fun open(path: String, key: String, value: String) {
        val uri = Uri.parse(ORIGIN).buildUpon().appendPath(path).appendQueryParameter(key, value).build()
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, uri))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, R.string.no_browser, Toast.LENGTH_SHORT).show()
        }
    }

    selectedSong?.let { song ->
        NowPlaying(
            videoId = song.id,
            title = song.title,
            onOpenYouTubeMusic = {
                selectedSong = null
                open("watch", "v", song.id)
            },
            onDismiss = { selectedSong = null },
        )
    }

    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                enabled = !loading,
                label = { Text(stringResource(R.string.search_music)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        item {
            Button(enabled = query.isNotBlank() && !loading, onClick = {
                val submitted = query.trim()
                searched = true
                searchError = null
                loading = true
                songs = emptyList()
                scope.launch {
                    // Keep the blocking request separate so the UI deadline also covers DNS stalls.
                    val request = scope.async(Dispatchers.IO) { runCatching { searchSongs(submitted) } }
                    try {
                        songs = withTimeout(15_000L) { request.await().getOrThrow() }
                    } catch (_: TimeoutCancellationException) {
                        searchError = R.string.search_timeout
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        searchError = R.string.search_failed
                    } finally {
                        request.cancel()
                        loading = false
                    }
                }
            }) { Text(stringResource(R.string.search)) }
        }
        item {
            val error = searchError
            when {
                loading -> Text(stringResource(R.string.searching))
                error != null -> Text(stringResource(error))
                searched && songs.isEmpty() -> Text(stringResource(R.string.no_results))
            }
            if (query.isNotBlank()) {
                TextButton(onClick = { open("search", "q", query.trim()) }) {
                    Text(stringResource(R.string.open_search))
                }
            }
        }
        items(songs, key = { it.id }) { song ->
            TextButton(onClick = {
                onOpenPlayer()
                selectedSong = song
            }) {
                Text(listOf(song.title, song.subtitle).filter(String::isNotBlank).joinToString("\n"))
            }
        }
    }
}
