package inc.overtone.mobile

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.interaction.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.style.*
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import kotlin.math.*
import coil3.compose.AsyncImage
import java.io.File

private val sleeves = listOf(
    listOf(0xFF201125, 0xFFE14539, 0xFFFFC990),
    listOf(0xFF102327, 0xFF1F9990, 0xFFDCFF88),
    listOf(0xFF331A55, 0xFF7852D0, 0xFFE8CBFC),
    listOf(0xFF241716, 0xFFAB6F4A, 0xFFFFEAA8),
    listOf(0xFF19193C, 0xFF3A75C6, 0xFFB4E5FF),
    listOf(0xFF43162F, 0xFFEA5981, 0xFFFFDECA)
).map { swatch -> swatch.map { Color(it) } }

internal fun sleeveColor(track: Track): Color = sleeves[(track.album.ifBlank { track.title })
    .hashCode().and(Int.MAX_VALUE) % sleeves.size][1]

// Artwork for untagged files. Geometry and colors are stable across app restarts.
@Composable
fun Cover(track: Track?, modifier: Modifier, round: Int = 10) {
    val seed = (track?.album?.ifBlank { track.title } ?: "Overtone").hashCode().and(Int.MAX_VALUE)
    val colors = sleeves[seed % sleeves.size]
    Box(modifier.clip(RoundedCornerShape(round.dp)).background(colors.first())) {
        var ready by remember(track?.art) { mutableStateOf(false) }
        if (!ready) {
            Box(Modifier.fillMaxSize().drawWithCache {
                val w = size.width
                val field = Brush.linearGradient(colors, Offset(w * .85f, w * .12f), Offset(0f, w))
                val center = Offset(w * (.22f + seed % 56 / 100f), w * .48f)
                val disc = Brush.sweepGradient(listOf(colors[0], colors[1], colors[2], colors[0], colors[1], colors[0]), center)
                val count = if (w < 230) 18 else 38
                onDrawBehind {
                    drawRect(field)
                    drawCircle(disc, w * .61f, center)
                    repeat(count) { i ->
                        drawCircle(colors[2].copy(alpha = (1f - i.toFloat() / count) * .44f),
                            w * (.12f + i.toFloat() / count * .49f), center,
                            style = androidx.compose.ui.graphics.drawscope.Stroke(w * .003f))
                    }
                    drawCircle(colors[0], w * .12f, center)
                    drawCircle(colors[2], w * .015f, center)
                }
            })
        }
        if (track?.art != null) {
            AsyncImage(File(track.art), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop,
                onSuccess = { ready = true }, onError = { ready = false })
        }
    }
}
