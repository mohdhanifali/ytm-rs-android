package io.github.mohdhanifali.ytmrs

import android.annotation.SuppressLint
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver

@Composable
internal fun NowPlaying(
    videoId: String,
    title: String,
    onPrevious: (() -> Unit)?,
    onNext: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    val activity = LocalContext.current as ComponentActivity
    val dismiss by rememberUpdatedState(onDismiss)
    var musicMode by remember { mutableStateOf(false) }
    var loadFailed by remember(videoId, musicMode) { mutableStateOf(false) }
    var loading by remember(videoId, musicMode) { mutableStateOf(true) }

    // End the foreground player session when this app leaves the foreground.
    DisposableEffect(activity) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) dismiss()
        }
        activity.lifecycle.addObserver(observer)
        onDispose { activity.lifecycle.removeObserver(observer) }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.fillMaxWidth().then(if (musicMode) Modifier.fillMaxHeight(0.92f) else Modifier)
                .padding(horizontal = 12.dp),
            shape = MaterialTheme.shapes.large,
        ) {
            Column(Modifier.padding(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(if (musicMode) R.string.youtube_music_title else R.string.now_playing),
                    modifier = Modifier.padding(horizontal = 16.dp),
                    style = MaterialTheme.typography.titleLarge,
                )
                Text(title, modifier = Modifier.padding(horizontal = 16.dp))
                if (loading) {
                    Text(stringResource(R.string.player_loading), modifier = Modifier.padding(horizontal = 16.dp))
                }
                key(videoId, musicMode) {
                    AndroidView(
                        modifier = Modifier.fillMaxWidth().then(if (musicMode) Modifier.weight(1f) else Modifier.height(240.dp)),
                        factory = { context ->
                            WebView(context).apply {
                                val embed = playerUrl(videoId, musicMode)
                                configurePlayer(
                                    webView = this,
                                    destination = embed,
                                    musicMode = musicMode,
                                    onPageFinished = { loading = false },
                                    onLoadFailed = { loadFailed = true; loading = false },
                                )
                                val referrer = "https://${context.packageName}/"
                                if (musicMode) loadUrl(embed) else loadUrl(embed, mapOf("Referer" to referrer))
                            }
                        },
                        onRelease = { it.destroy() },
                    )
                }
                if (loadFailed) {
                    Text(
                        stringResource(R.string.player_load_failed),
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                }
                Row {
                    TextButton(enabled = onPrevious != null, onClick = { onPrevious?.invoke() }) {
                        Text(stringResource(R.string.previous_song))
                    }
                    TextButton(enabled = onNext != null, onClick = { onNext?.invoke() }) {
                        Text(stringResource(R.string.next_song))
                    }
                }
                TextButton(onClick = { musicMode = !musicMode }) {
                    Text(stringResource(if (musicMode) R.string.switch_to_video else R.string.open_music_inside))
                }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.close_player)) }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
private fun configurePlayer(
    webView: WebView,
    destination: String,
    musicMode: Boolean,
    onPageFinished: () -> Unit,
    onLoadFailed: () -> Unit,
) {
    webView.settings.apply {
        javaScriptEnabled = true
        domStorageEnabled = true
        allowFileAccess = false
        allowContentAccess = false
        // Opening a result or using Previous/Next is the playback gesture.
        mediaPlaybackRequiresUserGesture = false
    }
    webView.webViewClient = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val url = request.url
            if (!request.isForMainFrame) return false
            if (!musicMode) return url.toString() != destination
            return url.scheme != "https" || url.host != "music.youtube.com"
        }

        override fun onPageFinished(view: WebView, url: String) {
            onPageFinished()
        }

        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
            if (request.isForMainFrame) onLoadFailed()
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (request.isForMainFrame) {
                onLoadFailed()
            }
        }
    }
}

private fun playerUrl(videoId: String, musicMode: Boolean): String {
    require(Regex("[A-Za-z0-9_-]{11}").matches(videoId))
    if (musicMode) return "https://music.youtube.com/watch?v=$videoId"
    return "https://www.youtube.com/embed/$videoId?playsinline=1&controls=1&autoplay=1"
}
