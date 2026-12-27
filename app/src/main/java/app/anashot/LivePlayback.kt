package app.anashot

import android.util.Log
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.*
import java.util.concurrent.atomic.AtomicLong

private fun PlaybackException.failure(): Failure {
    val http = generateSequence<Throwable>(this) { it.cause }
        .filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()
    return classifyFailure(
        http?.responseCode,
        errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW,
        errorCode in 2000..2008
    )
}

/** Each session is confined to the main thread. A manual choice cancels the whole old retry loop. */
@UnstableApi
internal class LivePlayback(
    private val player: ExoPlayer,
    private val queue: PlaybackQueue,
    private val onAttempt: (Selection, Failure?) -> Unit,
    private val onRecover: (Failure) -> Unit
) {
    suspend fun run() {
        var failure: Failure? = null
        while (true) {
            val choice = withTimeoutOrNull(30_000) {
                queue.next(failure) { broadcast ->
                    providerCall(18_000) { broadcast.source.provider.resolve(broadcast.ref).take(32) }.orEmpty()
                }
            } ?: return
            onAttempt(choice, failure)
            val issue = try {
                playUntilError(choice)
            } catch (_: IllegalArgumentException) {
                Failure.UNPLAYABLE
            }
            currentCoroutineContext().ensureActive()
            if (BuildConfig.LAB) Log.i("AnaShotPlayer", "recover $issue")
            yield()
            player.stop()
            failure = issue
            onRecover(issue)
            if (failure == Failure.TEMPORARY) delay(1_000)
            yield()
        }
    }

    private suspend fun playUntilError(choice: Selection): Failure = coroutineScope {
        val totalBytes = AtomicLong(0L)
        val lastTransferMs = AtomicLong(0L)
        val transferListener = object : TransferListener {
            override fun onTransferInitializing(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit
            override fun onTransferStart(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit
            override fun onBytesTransferred(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean, bytesTransferred: Int) {
                if (bytesTransferred > 0) {
                    totalBytes.addAndGet(bytesTransferred.toLong())
                    lastTransferMs.set(System.currentTimeMillis())
                }
            }
            override fun onTransferEnd(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit
        }
        val media = networkSource(choice.stream, transferListener)
        val result = CompletableDeferred<Failure>()
        var renderedReady = false
        var stall: Job? = null
        var stable: Job? = null
        val listener = object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                result.complete(error.failure())
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                stable?.cancel()
                if (isPlaying) {
                    renderedReady = true
                    if (BuildConfig.LAB) {
                        val entry = choice.broadcast.source.entry
                        Log.i("AnaShotPlayer", "playing ${entry.id}@${entry.version}")
                    }
                    stable = launch {
                        delay(30_000)
                        queue.stablePlayback()
                    }
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                stall?.cancel()
                when (playbackState) {
                    Player.STATE_READY -> renderedReady = true
                    Player.STATE_BUFFERING -> stall = launch {
                        if (renderedReady) {
                            delay(REBUFFER_STALL_MS)
                            result.complete(Failure.TEMPORARY)
                        } else {
                            // Fail fast (8s) when the server sends 0 bytes, but allow up to 18s
                            // when bytes are actively flowing (e.g., 15+ MB 4K initial segment).
                            delay(INITIAL_DEAD_STALL_MS)
                            if (totalBytes.get() <= 0L) {
                                result.complete(Failure.TEMPORARY)
                            } else {
                                delay(INITIAL_ACTIVE_STALL_MS - INITIAL_DEAD_STALL_MS)
                                result.complete(Failure.TEMPORARY)
                            }
                        }
                    }
                    Player.STATE_ENDED -> result.complete(Failure.UNPLAYABLE)
                }
            }
        }
        player.addListener(listener)
        try {
            player.setMediaSource(media)
            player.prepare()
            result.await()
        } finally {
            player.removeListener(listener)
            stall?.cancel()
            stable?.cancel()
        }
    }

    companion object {
        private const val INITIAL_DEAD_STALL_MS = 8_000L
        private const val INITIAL_ACTIVE_STALL_MS = 18_000L
        private const val REBUFFER_STALL_MS = 15_000L
    }
}
