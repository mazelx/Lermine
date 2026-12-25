package fr.famille.lermine.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// Darker than the icon's #1E9E57 so white text on it stays readable (4.9:1).
val Prairie = Color(0xFF178049)
val Cream = Color(0xFFFFF8EC)
val Ink = Color(0xFF2B2B2B)
val Night = Color(0xFF1C2635)
val NightText = Color(0xFFE8E4DA)
val NightMuted = Color(0xFF8C96A6)

private val colors = lightColorScheme(
    primary = Prairie,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFCDEFD9),
    onPrimaryContainer = Color(0xFF00391C),
    secondary = Color(0xFF3D7EA6),
    secondaryContainer = Color(0xFFD3E8F5),
    background = Cream,
    surface = Color.White,
    onBackground = Ink,
    onSurface = Ink,
)

@Composable
fun LermineTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = colors, content = content)
}

val PauseIcon: ImageVector = ImageVector.Builder(
    name = "Pause", defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f,
).apply {
    path(fill = SolidColor(Color.Black)) {
        moveTo(6f, 5f); lineTo(10f, 5f); lineTo(10f, 19f); lineTo(6f, 19f); close()
        moveTo(14f, 5f); lineTo(18f, 5f); lineTo(18f, 19f); lineTo(14f, 19f); close()
    }
}.build()

private object ImageCache {
    private val cache = object : LruCache<String, ImageBitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 2
    }

    fun get(key: String): ImageBitmap? = cache.get(key)

    fun load(file: File, key: String, downsample: Int): ImageBitmap? {
        if (!file.exists()) return null
        val options = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.RGB_565
            inSampleSize = downsample
        }
        val bitmap = BitmapFactory.decodeFile(file.path, options)?.asImageBitmap() ?: return null
        cache.put(key, bitmap)
        return bitmap
    }
}

private val placeholderColors = listOf(
    Color(0xFFFFC98B), Color(0xFFA8D8EA), Color(0xFFC3E6B4), Color(0xFFF7C9D4), Color(0xFFD9C8F0),
)

@Composable
fun LocalImage(file: File?, seed: String, modifier: Modifier, downsample: Int = 1) {
    val key = file?.let { "${it.path}@$downsample" }
    val bitmap by produceState(initialValue = key?.let { ImageCache.get(it) }, key) {
        if (value == null && file != null && key != null) {
            value = withContext(Dispatchers.IO) { ImageCache.load(file, key, downsample) }
        }
    }
    val b = bitmap
    if (b != null) {
        Image(b, contentDescription = null, modifier = modifier, contentScale = ContentScale.Crop)
    } else {
        val color = placeholderColors[Math.floorMod(seed.hashCode(), placeholderColors.size)]
        Box(modifier.background(color), contentAlignment = Alignment.Center) {
            Text("🎧", fontSize = 40.sp)
        }
    }
}

fun formatSize(bytes: Long): String = when {
    bytes >= 1_000_000_000 -> String.format(Locale.FRANCE, "%.1f Go", bytes / 1e9)
    bytes >= 1_000_000 -> String.format(Locale.FRANCE, "%.0f Mo", bytes / 1e6)
    else -> String.format(Locale.FRANCE, "%.0f Ko", bytes / 1e3)
}

fun formatTime(ms: Long): String {
    val total = ms / 1000
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) String.format(Locale.FRANCE, "%d:%02d:%02d", h, m, s)
    else String.format(Locale.FRANCE, "%d:%02d", m, s)
}

fun formatDate(ms: Long): String =
    if (ms <= 0) "" else SimpleDateFormat("d MMM yyyy", Locale.FRANCE).format(Date(ms))
