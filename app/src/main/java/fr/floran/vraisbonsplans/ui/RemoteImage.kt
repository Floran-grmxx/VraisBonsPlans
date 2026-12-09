package fr.floran.vraisbonsplans.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

private val bitmapCache = LruCache<String, Bitmap>(60)

private const val TIMEOUT_MILLIS = 10_000
private const val MAXIMUM_DOWNLOAD_BYTES = 5 * 1024 * 1024
/** Thumbnails are small on screen: larger images are decoded at a reduced size to avoid OutOfMemory. */
private const val MAXIMUM_DECODED_SIDE_PIXELS = 512

/** Small image loader (no image library, per project conventions); shows a white box until loaded. */
@Composable
fun RemoteImage(url: String?, modifier: Modifier = Modifier) {
    var bitmap by remember(url) { mutableStateOf(url?.let { bitmapCache.get(it) }) }
    LaunchedEffect(url) {
        if (url == null || bitmap != null) return@LaunchedEffect
        bitmap = withContext(Dispatchers.IO) {
            runCatching { downloadThumbnail(url) }.getOrNull()
        }?.also { bitmapCache.put(url, it) }
    }
    val loaded = bitmap
    if (loaded != null) {
        Image(loaded.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Fit, modifier = modifier)
    } else {
        Box(modifier.background(Color.White))
    }
}

/** Downloads with timeouts and a size cap, then decodes at most [MAXIMUM_DECODED_SIDE_PIXELS] per side. */
private fun downloadThumbnail(url: String): Bitmap? {
    val connection = URL(url).openConnection() as HttpURLConnection
    val bytes = try {
        connection.connectTimeout = TIMEOUT_MILLIS
        connection.readTimeout = TIMEOUT_MILLIS
        connection.inputStream.use { input ->
            val buffer = ByteArrayOutputStream()
            val chunk = ByteArray(16 * 1024)
            while (true) {
                val read = input.read(chunk)
                if (read < 0) break
                buffer.write(chunk, 0, read)
                if (buffer.size() > MAXIMUM_DOWNLOAD_BYTES) return null
            }
            buffer.toByteArray()
        }
    } finally {
        connection.disconnect()
    }
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sampleSize = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / (sampleSize * 2) >= MAXIMUM_DECODED_SIDE_PIXELS) sampleSize *= 2
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sampleSize })
}
