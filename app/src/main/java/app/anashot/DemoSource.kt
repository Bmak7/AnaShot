package app.anashot

import android.content.res.AssetManager
import android.net.Uri
import android.os.SystemClock
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import java.io.IOException

/**
 * A moving HLS window over two original, synchronized, silent sports simulations.
 * Segment numbers always advance. MPEG timestamps restart once per 16-second loop.
 */
@UnstableApi
internal class DemoSource(private val assets: AssetManager, private val camera: Camera) : DataSource {
    private var active: ByteArrayDataSource? = null
    private val listeners = mutableListOf<TransferListener>()

    private fun playlist(): ByteArray {
        val first = SystemClock.elapsedRealtime() / 2000L
        return buildString {
            appendLine("#EXTM3U")
            appendLine("#EXT-X-VERSION:3")
            appendLine("#EXT-X-TARGETDURATION:2")
            appendLine("#EXT-X-MEDIA-SEQUENCE:$first")
            appendLine("#EXT-X-DISCONTINUITY-SEQUENCE:${first / 8}")
            for (number in first until first + 6) {
                if (number != first && number % 8 == 0L) appendLine("#EXT-X-DISCONTINUITY")
                appendLine("#EXTINF:2.000,")
                appendLine("$number.ts")
            }
        }.toByteArray()
    }

    override fun open(dataSpec: DataSpec): Long {
        val name = dataSpec.uri.lastPathSegment
        val data = if (name == "live.m3u8") playlist() else {
            val index = name?.removeSuffix(".ts")?.toLongOrNull() ?: throw IOException("Unknown demo segment")
            assets.open("match/${camera.asset}${index % 8}.ts").use { it.readBytes() }
        }
        return ByteArrayDataSource(data).also { source ->
            listeners.forEach(source::addTransferListener)
            active = source
        }.open(dataSpec)
    }

    override fun getUri(): Uri? = active?.uri
    override fun addTransferListener(transferListener: TransferListener) { listeners.add(transferListener) }
    override fun read(buffer: ByteArray, offset: Int, length: Int) = checkNotNull(active).read(buffer, offset, length)
    override fun close() {
        active?.close()
        active = null
    }
}
