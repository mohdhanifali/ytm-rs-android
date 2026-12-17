package io.github.mohdhanifali.ytmrs

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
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
import org.json.JSONException
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.TimeUnit
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

private const val ORIGIN = "https://music.youtube.com"

private val searchHttp = OkHttpClient.Builder()
    .fastFallback(true)
    .followRedirects(false)
    .callTimeout(14, TimeUnit.SECONDS)
    .connectTimeout(5, TimeUnit.SECONDS)
    .readTimeout(10, TimeUnit.SECONDS)
    .build()

internal object RustSearch {
    init { System.loadLibrary("ytmrs_search") }
    external fun parse(response: String): String?
}

private data class Song(val id: String, val title: String, val subtitle: String)

private fun readQueue(saved: String): List<Song> {
    val rows = try {
        JSONArray(saved)
    } catch (_: JSONException) {
        return emptyList()
    }
    return (0 until rows.length()).mapNotNull { index ->
        val row = rows.optJSONObject(index) ?: return@mapNotNull null
        val id = row.optString("id")
        val title = row.optString("title")
        if (!Regex("[A-Za-z0-9_-]{11}").matches(id) || title.isBlank()) {
            return@mapNotNull null
        }
        Song(id, title, row.optString("subtitle"))
    }.distinctBy(Song::id)
}

private fun searchSongs(query: String): List<Song> {
    val version = "1.20261006.10.00"
    val client = JSONObject()
        .put("clientName", "WEB_REMIX").put("clientVersion", version)
        .put("hl", "en").put("gl", "MY")
    val body = JSONObject().put("context", JSONObject().put("client", client))
        .put("query", query).put("params", "EgWKAQIIAWoKEAkQBRAKEAMQBA%3D%3D")
    val request = Request.Builder()
        .url("$ORIGIN/youtubei/v1/search?prettyPrint=false")
        .header("Origin", ORIGIN)
        .header("X-YouTube-Client-Name", "67")
        .header("X-YouTube-Client-Version", version)
        .post(body.toString().toRequestBody("application/json".toMediaType()))
        .build()
    return searchHttp.newCall(request).execute().use { response ->
        if (!response.isSuccessful) throw IOException("YouTube Music search failed: HTTP ${response.code}")
        val payload = response.body?.string() ?: throw IOException("Empty search response")
        val parsed = JSONArray(RustSearch.parse(payload) ?: throw IOException("Invalid search response"))
        List(parsed.length()) { index ->
            val row = parsed.getJSONObject(index)
            Song(row.getString("id"), row.getString("title"), row.getString("subtitle"))
        }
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
    val queuePreferences = remember(context) {
        context.getSharedPreferences("play_queue", Context.MODE_PRIVATE)
    }
    var queue by remember(queuePreferences) {
        mutableStateOf(readQueue(queuePreferences.getString("songs", "[]") ?: "[]"))
    }

    fun saveQueue(updated: List<Song>) {
        queue = updated
        val rows = JSONArray()
        updated.forEach { song ->
            rows.put(JSONObject().put("id", song.id).put("title", song.title).put("subtitle", song.subtitle))
        }
        queuePreferences.edit().putString("songs", rows.toString()).apply()
    }

    fun moveQueuedSong(from: Int, to: Int) {
        val updated = queue.toMutableList()
        updated.add(to, updated.removeAt(from))
        saveQueue(updated)
    }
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

    fun play(song: Song) {
        onOpenPlayer()
        selectedSong = song
    }

    selectedSong?.let { song ->
        val index = queue.indexOfFirst { it.id == song.id }
        val previous = if (index > 0) queue[index - 1] else null
        val next = queue.getOrNull(index + 1)
        NowPlaying(
            videoId = song.id,
            title = song.title,
            onPrevious = previous?.let { { play(it) } },
            onNext = next?.let { { play(it) } },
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
                    } catch (_: InterruptedIOException) {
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
        if (queue.isNotEmpty()) {
            item { Text(stringResource(R.string.play_queue), style = MaterialTheme.typography.titleMedium) }
            itemsIndexed(queue, key = { _, song -> "queue-${song.id}" }) { index, song ->
                Column {
                    TextButton(onClick = { play(song) }) { Text(song.title) }
                    Row {
                        TextButton(enabled = index > 0, onClick = { moveQueuedSong(index, index - 1) }) {
                            Text(stringResource(R.string.move_up))
                        }
                        TextButton(enabled = index < queue.lastIndex, onClick = { moveQueuedSong(index, index + 1) }) {
                            Text(stringResource(R.string.move_down))
                        }
                        TextButton(onClick = { saveQueue(queue.filterNot { it.id == song.id }) }) {
                            Text(stringResource(R.string.remove_song))
                        }
                    }
                }
            }
        }
        items(songs, key = { "search-${it.id}" }) { song ->
            val queued = queue.any { it.id == song.id }
            Row(Modifier.fillMaxWidth()) {
                TextButton(onClick = { play(song) }, modifier = Modifier.weight(1f)) {
                    Text(listOf(song.title, song.subtitle).filter(String::isNotBlank).joinToString("\n"))
                }
                TextButton(enabled = !queued, onClick = { saveQueue(queue + song) }) {
                    Text(stringResource(if (queued) R.string.queued else R.string.add_to_queue))
                }
            }
        }
    }
}
